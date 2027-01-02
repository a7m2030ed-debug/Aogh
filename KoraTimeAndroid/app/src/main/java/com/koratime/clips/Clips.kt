package com.koratime.clips

import com.koratime.core.Perf
import com.koratime.core.ktJson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import android.content.Context
import android.content.MutableContextWrapper
import android.util.Xml
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.koratime.R
import com.koratime.core.AppText
import com.koratime.core.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap

/** مقطع قصير من قناة يوتيوب عربية رسمية: هدف أو لقاء تلفزيوني. */
data class Clip(
    val id: String,
    val title: String,
    val channel: String,
    val published: Date?,
    /** مقطع قصير طولي (Shorts)؛ غيره فيديو عرضي يتوسّط الشاشة. */
    val vertical: Boolean,
    /** ٠ الدوري السعودي والخمسة الكبرى، ١ لقطات النجوم خارجها، ٢ القنوات الرسمية الأجنبية. */
    val tier: Int = 0
) {
    val thumbnail: String get() = "https://i.ytimg.com/vi/$id/hqdefault.jpg"
    val watchUrl: String
        get() = if (vertical) "https://www.youtube.com/shorts/$id" else "https://www.youtube.com/watch?v=$id"
}

/**
 * قناة يوتيوب رسمية بالعربي. [shorts]: نقرأ قائمة مقاطعها القصيرة أيضاً، لا
 * آخر ما رفعته فقط. [checkEmbed]: القناة تمنع تشغيل بعض مقاطعها خارج يوتيوب،
 * فنسأل يوتيوب عن كل مقطع قبل عرضه.
 */
data class ClipSource(
    val id: String,
    val name: String,
    val shorts: Boolean = true,
    val checkEmbed: Boolean = false,
    /** قناة الدوري السعودي أو أحد أنديته: كل مقاطعها عن الدوري. */
    val saudi: Boolean = false,
    /** ناقل الدوريات الكبرى (بي إن): يُقبل ما لم يذكر دورياً أو بلداً آخر. */
    val broad: Boolean = false,
    /**
     * قناة رسمية لدوري كبير أو نادٍ منه بغير العربية: مقاطعها القصيرة كلها عنه،
     * تُقبل بلا شرط العنوان العربي وتأتي بعد العربية في اليوم نفسه.
     */
    val foreign: Boolean = false,
    /**
     * قناة من بلد فيه أندية بأسماء أندية روشن (الأهلي المصري، النصر والوحدة
     * الإماراتيان): اسم النادي وحده لا يكفي، يلزم ذكر الدوري أو المنتخب.
     */
    val strict: Boolean = false
)

/**
 * مصادر عربية أولاً، ثم المقاطع القصيرة للقنوات الرسمية للدوريات الكبرى وأنديتها. كل قناة تنشر خلاصة
 * RSS علنية فيها آخر ١٥ مقطعاً، وقائمة Shorts لها خلاصة مثلها، فلا مفتاح ولا
 * حساب.
 *
 * المطلوب أهداف ولقاءات تلفزيونية قصيرة، لا ملخصات ولا حلقات كاملة: نختار
 * بالعنوان، ونفضّل الـ Shorts لأنها لا تتجاوز ثلاث دقائق.
 */
object ClipSources {
    val channels = listOf(
        // قنوات تنقل الدوريات الكبرى والسعودي: يُقبل منها ما يخصّها فقط (بالعنوان)
        ClipSource("UCJUCcJUeh0Cz2xyKwkw5Q1w", "بي إن سبورت", checkEmbed = true, broad = true),
        ClipSource("UCj-2hfXdYPPNcLqcBeW3y8g", "رياضة ثمانية"),
        ClipSource("UCLo2xigvxv9ksxp78AyCBTw", "الرياضية السعودية"),
        ClipSource("UCGiyusn7vizuy25UE3kAPRQ", "صدى الملاعب"),
        ClipSource("UCdWP6ebWm71hPoCjh81wVeg", "MBC SPORTS"),
        ClipSource("UCPouLo2m3nmjg_GWLOgDTgQ", "العربية رياضة"),
        ClipSource("UCa-b46hreM_Qb21-bOjU6FA", "الشرق رياضة"),
        ClipSource("UCS_yHXNb5w5S74KQL_TK8Yw", "قنوات الكأس"),
        // الدوري السعودي وأنديته: كل ما تنشره عن الدوري
        ClipSource("UCqXAWrjSgLb0EPa_icPt-pw", "الدوري السعودي", saudi = true),
        ClipSource("UChM_8YeNCava2-OSbgbpe_w", "الهلال", saudi = true),
        ClipSource("UCHEQtltsiDd3p8ga-5nC-ow", "النصر", saudi = true),
        ClipSource("UCivJETAP4VD7rXRgjdpVwNw", "الاتحاد", saudi = true),
        ClipSource("UCg4uM3Tqu9y-VDQKev3g-7Q", "الأهلي", saudi = true),
        ClipSource("UC20Eyvj-SA7CtR4li0nxAcw", "الشباب", saudi = true),
        ClipSource("UC23pbkGY3zkouF1_sMywE2g", "الاتفاق", saudi = true),
        ClipSource("UCLdeZ4bHa8fuQz0qCN-W1kw", "القادسية", saudi = true),
        ClipSource("UCHtdbuvf7zgaJT89GQpGkYQ", "الفتح", saudi = true),
        ClipSource("UCZSnypUwEFZ6aCr2K44U1_w", "الخليج", saudi = true),
        ClipSource("UCun0mVLKedyCVN24SdTfdxA", "الوحدة", saudi = true),
        ClipSource("UCISV2XMN8GMzCoZSrfWGElw", "الرياض", saudi = true),
        ClipSource("UCGPXsf3HAz-D5Vk-JUpR6rQ", "الفيحاء", saudi = true),
        ClipSource("UCiVIPTOdvT9CIPqW6e_LMig", "الأخدود", saudi = true),
        ClipSource("UCx3V46LEB0htmQmYfyoV-JQ", "الخلود", checkEmbed = true, saudi = true),
        ClipSource("UCDoqZZGa5aS7dvwFaDg_lHA", "الحزم", saudi = true),
        ClipSource("UCT6TU59IfL2Er2-dEkZlNaQ", "ضمك", saudi = true),
        // مواقع وقنوات عربية أخرى: يُقبل منها السعودي والكبرى والنجوم فقط (بالعنوان)
        ClipSource("UC7N7DXktAhFpRpYb3B6Hnxg", "يلا كورة", strict = true),
        ClipSource("UCF8Fpc7bPHC8Jrflci-mUiQ", "أبوظبي الرياضية", strict = true),
        // القنوات الرسمية للدوريات الكبرى وأنديتها: مقاطعها القصيرة بعد العربية
        ClipSource("UCG5qGWdu8nIRZqJ_GgDwQ-w", "Premier League", foreign = true),
        ClipSource("UCTv-XvfzLX3i4IGWAm4sbmA", "LALIGA", foreign = true),
        ClipSource("UCBJeMCIeLQos7wacox4hmLQ", "Serie A", foreign = true),
        ClipSource("UCyGa1YEx9ST66rYrJTGIKOw", "UEFA", foreign = true),
        ClipSource("UCWV3obpZVGgJ3j9FVhEjF2Q", "Real Madrid", foreign = true),
        ClipSource("UC14UlmYlSNiQCBe9Eookf_A", "FC Barcelona", foreign = true),
        ClipSource("UCkzCjdRMrW2vXLx8mvPVLdQ", "Man City", foreign = true),
        ClipSource("UC9LQwHZoucFT94I2h6JOcjw", "Liverpool FC", foreign = true),
        ClipSource("UCpryVRk_VDudG8SHXgWcG0w", "Arsenal", foreign = true),
        ClipSource("UCU2PacFf99vhb3hNiYDmxww", "Chelsea FC", foreign = true),
        ClipSource("UCLzKhsxrExAC6yAdtZ-BOWw", "Juventus", foreign = true),
        ClipSource("UCKcx1uK38H4AOkmfv4ywlrg", "AC Milan", foreign = true),
        ClipSource("UCvXzEblUa0cfny4HAJ_ZOWw", "Inter", foreign = true),
        ClipSource("UCZkcxFIsqW5htimoUQKA0iA", "FC Bayern", foreign = true),
        ClipSource("UCK8rTVgp3-MebXkmeJcQb1Q", "Borussia Dortmund", foreign = true)
    )

    private val byName: Map<String, ClipSource> by lazy { channels.associateBy { it.name } }
    fun source(name: String): ClipSource? = byName[name]

    /** كلمة كاملة (تقبل «و/ب/ل/ال» قبلها): «ليل» لا تلتقط «ليلة»، و«ماني» لا تلتقط «ألماني». */
    private fun words(vararg list: String) =
        "(?<!\\p{L})(?:[وبل]|ال|لل)?(?:" + list.joinToString("|") + ")(?!\\p{L})"

    /** «ال» تسقط ألفها بعد اللام: «للهلال» لا تحوي «الهلال». */
    private fun al(vararg list: String) = "(?:ال|لل)(?:" + list.joinToString("|") + ")"

    private fun topic(vararg parts: String) = Regex(parts.joinToString("|"), RegexOption.IGNORE_CASE)

    /** الدوري السعودي ومسابقاته ومنتخبه: لا تلتبس بغيرها. */
    private val saudiStrong = topic(
        "روشن", "دوري السعودي", "دوري المحترفين السعودي", "سوبر السعودي", "كأس الملك", "كأس خادم الحرمين",
        "منتخب السعودي", "منتخبنا", "أخضر السعودي", "#الأخضر", "سالم الدوسري", "Saudi Pro League", "Roshn", "\\bRSL\\b"
    )

    /** أندية روشن التي تتكرر أسماؤها خارج السعودية (الأهلي المصري، الهلال السوداني…). */
    private val saudiClubs = topic(
        al("هلال", "نصر", "اتحاد", "أهلي", "اهلي", "اتفاق", "قادسية", "أخدود", "فيحاء", "خلود", "زعيم"), "ضمك"
    )

    /** الدوريات الخمسة الكبرى وأنديتها ولاعبوها ومدربوها والمسابقات الأوروبية. */
    private val bigFive = topic(
        "دوري الإنجليزي", "دوري الانجليزي", al("بريميرليغ", "بريميرليج", "بريمرليغ"), "بريميرليغ", "دوري الإسباني", "دوري الاسباني",
        al("ليغا", "ليجا"), "لاليغا", "لاليجا", "دوري الإيطالي", "دوري الايطالي", al("كالتشيو"), "دوري الألماني", "دوري الالماني",
        al("بوندسليغا", "بوندسليجا"), "بوندسليغا", "دوري الفرنسي", "ليغ 1", "ليغ1", "أبطال أوروبا", "ابطال اوروبا", "دوري الأوروبي",
        al("كلاسيكو"), "ديربي مدريد", "ديربي مانشستر", "كأس الاتحاد الإنجليزي", "كأس ملك إسبانيا", "سوبر الإسباني",
        // الأندية
        "ريال مدريد", al("ريال"), "برشلونة", al("بارسا", "برسا"), "أتلتيكو", "اتلتيكو", "مانشستر", "مان سيتي", al("سيتي", "يونايتد"),
        "ليفربول", "آرسنال", "أرسنال", "ارسنال", "تشيلسي", "توتنهام", "نيوكاسل", "أستون فيلا", "استون فيلا", "وست هام", "برايتون",
        "يوفنتوس", al("يوفي", "إنتر", "انتر"), "إنتر ميلان", "انتر ميلان", "ميلان", "نابولي", "لاتسيو", "أتالانتا", "فيورنتينا",
        "بايرن", "دورتموند", "ليفركوزن", "لايبزيغ", "باريس سان جيرمان", "سان جيرمان", "مارسيليا", "موناكو", "إشبيلية", "اشبيلية",
        "فياريال", "سوسيداد", "بيتيس", "بلباو", "فالنسيا", "جيرونا", words("روما", "ليل", "ليون", "باريس"),
        // لاعبون ومدربون: عناوين المقاطع القصيرة تذكر اللاعب وحده كثيراً
        "نيكو ويليامز", "أولمو", "غافي", "فيرمين", "أراوخو", "كوبارسي", "فالفيردي", "تشواميني", "كامافينغا", "رودريغو", "أرنولد",
        "غولر", "هويسن", "فودين", "غريليش", "دوكو", "مرموش", "ديكلان رايس", "مارتينيلي", "جيوكيريس", "غيوكيريس", "هافيرتز",
        "إيزاك", "إيكيتيكي", "سوبوسلاي", "ماك أليستر", "برونو فيرنانديز", "كونيا", "مبيومو", "شيشكو", "إنزو فيرنانديز", "كايسيدو",
        "كفاراتسخيليا", "فيتينيا", "باركولا", "دوناروما", "ثورام", "تشالهانوغلو", "باريلا", "لياو", "بوليسيتش", "فلاهوفيتش",
        "يلدز", "ماكتوميناي", "لوكاكو", "كيميتش", "أوليسيه", "نوير", "غيراسي", "لويس دياز", "مبابي", "هالاند", "فينيسيوس",
        "يامال", "بيلينغهام", "بيلينجهام", "هاري كين", words("كين"), "رافينيا", "ليفاندوفسكي", "مودريتش", "دي بروين",
        "أوديغارد", "ساكا", "بالمر", "فيرتز", "موسيالا", "حكيمي", "ديمبيلي", "غريزمان", "لاوتارو", "بيدري", "رودري",
        "فان دايك", "كورتوا", "غوارديولا", "جوارديولا", "أرتيتا", "سلوت", "فليك", "تشابي ألونسو", "إنريكي", "كونتي",
        "أليغري", "سيميوني", "كومباني", "ماريسكا", "أموريم", "أنشيلوتي",
        "Premier League", "LaLiga", "La Liga", "Serie A", "Bundesliga", "Ligue 1", "Champions League", "\\bUCL\\b",
        "Real Madrid", "Barcelona", "Man City", "Liverpool", "Arsenal", "Chelsea", "Bayern", "\\bPSG\\b", "Juventus", "\\bInter\\b", "Milan",
        "Mbapp", "Haaland", "Vinicius", "Yamal", "Bellingham", "Lewandowski", "De Bruyne"
    )

    /** نجوم يُتابَعون أينما لعبوا: ميسي في أمريكا، صلاح مع منتخبه… */
    private val stars = topic(
        "ميسي", "رونالدو", "كريستيانو", "نيمار", "بنزيما", "محرز", words("صلاح", "ماني"), "مبابي", "هالاند", "يامال",
        "فينيسيوس", "مرموش", "حكيمي", "Messi", "Ronaldo", "CR7", "Neymar", "Salah", "Benzema"
    )

    /** دوريات وبلدان أخرى: تُسقط المقطع ما لم يكن عن الدوري السعودي أو الكبرى أو نجم. */
    private val otherLeagues = topic(
        "مصري", words("مصر"), "زمالك", "بيراميدز", al("إسماعيلي", "اسماعيلي"), "سكندري", "مغربي", al("مغرب"), al("وداد", "رجاء", "ترجي"),
        "بطولة الاحترافية", "تونسي", "تونس", "جزائري", "جزائر", "قطري", words("قطر"), "دوري نجوم", "إماراتي", "اماراتي", "أدنوك",
        "عراقي", words("العراق"), "كويتي", words("الكويت"), "عماني", words("عمان"), "بحريني", words("البحرين"), "أردني",
        words("الأردن"), "سوداني", "ليبي", "سوري", "لبناني", "يمني", "تايلندي", "ياباني", "كوري", "صيني", "هندي", "أسترالي",
        "برازيلي", "أرجنتيني", "تركي", "برتغالي", "هولندي", "بلجيكي", "اسكتلندي", "أمريكي", "مكسيكي"
    )

    /**
     * موضوع المقطع: ٠ الدوري السعودي أو الخمسة الكبرى، ١ لقطة نجم من خارجها،
     * null لا يُعرض. قنوات الدوري السعودي وأنديته كل ما فيها سعودي.
     */
    fun tier(title: String, source: ClipSource): Int? {
        if (source.foreign) return 2
        if (source.saudi) return 0
        if (bigFive.containsMatchIn(title) || saudiStrong.containsMatchIn(title)) return 0
        val star = stars.containsMatchIn(title)
        // «الأهلي» مع «المصري» أو «الزمالك» ليس الأهلي السعودي
        if (otherLeagues.containsMatchIn(title)) return if (star) 1 else null
        if (!source.strict && saudiClubs.containsMatchIn(title)) return 0
        if (star) return 1
        return if (source.broad) 0 else null
    }

    /**
     * الترتيب: الأحدث أولاً بالأيام؛ وفي اليوم نفسه السعودي والخمسة الكبرى
     * قبل لقطات النجوم، ثم الأحدث.
     */
    fun order(now: Long = System.currentTimeMillis()): Comparator<Clip> =
        compareBy<Clip> { ((now - (it.published?.time ?: 0L)) / 86_400_000L).coerceAtLeast(0) }
            .thenBy { it.tier }
            .thenByDescending { it.published?.time ?: 0L }

    fun uploadsUrl(channelId: String) = "https://www.youtube.com/feeds/videos.xml?channel_id=$channelId"

    /** قائمة الفيديوهات العادية (بلا القصيرة ولا البثوث) التي يولّدها يوتيوب: UULF. */
    fun videosUrl(channelId: String) =
        "https://www.youtube.com/feeds/videos.xml?playlist_id=UULF${channelId.removePrefix("UC")}"

    /** قائمة الـ Shorts التي يولّدها يوتيوب لكل قناة: UUSH + المعرّف بلا UC. */
    fun shortsUrl(channelId: String) =
        "https://www.youtube.com/feeds/videos.xml?playlist_id=UUSH${channelId.removePrefix("UC")}"

    private val arabic = Regex("[\\u0600-\\u06FF]")

    /** هدف: تسجيل، أهداف مباراة، هزّ الشباك. */
    private val goal = Regex(
        "هدف|أهداف|اهداف|يسجل|يسجّل|سجّل|تسجيل|الشباك|شباك|يهز(?!م)|تهز(?!م)|ثنائية|ثلاثية|هاتريك|⚽",
        RegexOption.IGNORE_CASE
    )

    /** لقاء أو تصريح: «اقتباس»، «فلان: كلام»، يتحدث، بعد المباراة… */
    private val talk = Regex(
        "تصريح|يتحدث|يتحدّث|تتحدث|حديث|لقاء|مقابلة|حوار|بعد المباراة|بعد الفوز|بعد الانتصار|" +
            "في_90|في 90|برنامج_|«|^\\S+(?:\\s\\S+){0,2}\\s?:\\s|يرد|يعلق|يعلّق|رسالة",
        RegexOption.IGNORE_CASE
    )

    /**
     * ما لا نريده: ملخصات، مباريات وحلقات كاملة، بث مباشر، بودكاست، أرشيف،
     * تصديات، وكواليس الأندية (وصول، إحماء، تدريب).
     */
    private val unwanted = Regex(
        "ملخص|ملخّص|highlights?|المباراة كاملة|الحلقة كاملة|بث مباشر|البث|^\\W*مباشر|مباشر \\||مباشر -|🔴|\\blive\\b|حلقة|بودكاست|podcast|ذاكرة|أرشيف|" +
            "relembre|throwback|years ago|إحماء|الإحماء|وصول|مغادرة|تدريب|تصدي|كواليس|تخمين|قرعة|" +
            "تذاكر|تكريم|اختبار|تحدي|المنصة|خارج التغطية|المؤتمر الصحفي|حفل|الحصاد|نعود إلى|عام \\d{4}",
        RegexOption.IGNORE_CASE
    )

    /** أطول مقطع يُعرض: ٤ دقائق. خلاصات يوتيوب لا تذكر الطول، فالمشغّل يعرفه عند البدء. */
    const val MAX_SECONDS = 240

    /** رياضات غير كرة القدم في قنوات تبثّ أكثر من رياضة. */
    private val otherSports = Regex(
        "كرة السلة|الكرة الطائرة|كرة الطائرة|كرة اليد|التنس|كرة المضرب|ملاكمة|UFC|فورمولا|F1|سباقات|سباق السيارات|الهجن|" +
            "سباق الخيل|جولف|غولف|البادل|سباحة|كاراتيه|تايكوندو|جودو|مصارعة|الرياضات الإلكترونية|eSports|بلايستيشن|البولينج|الدراجات",
        RegexOption.IGNORE_CASE
    )

    /**
     * المقاطع القصيرة (Shorts) تُقبل كلها ما دام عنوانها عربياً وعن الكرة وليست
     * مما لا نريده — كانت تُشترط كلمة «هدف» أو «تصريح» فيضيع أغلبها. أما
     * الفيديو العادي فقد يطول، فيبقى للأهداف واللقاءات فقط.
     */
    fun isWanted(title: String, short: Boolean = false, foreign: Boolean = false): Boolean {
        // القنوات الرسمية الأجنبية: القصيرة فقط (الطويلة بثوث وبرامج بلغتها)
        if (foreign) return short
        if (!arabic.containsMatchIn(title) || unwanted.containsMatchIn(title) || otherSports.containsMatchIn(title)) return false
        return short || goal.containsMatchIn(title) || talk.containsMatchIn(title)
    }
}

/**
 * للفحص الآلي على المحاكي فقط، تضبطه وسائط التشغيل في MainActivity:
 * [reveal] يُظهر المشغّل كما هو بلا مصغّرة تغطّيه، و[testVideo] يشغّل فيديو
 * MP4 عادياً في نفس المشغّل بدل يوتيوب — ليُعرف هل الصورة تُرسم فعلاً.
 */
object ClipsDebug {
    var reveal = false
    var testVideo: String? = null
}

/** قارئ خلاصات يوتيوب (Atom). */
object YouTubeFeed {

    private fun dateFormat() = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }

    /** [shorts]: الخلاصة قائمة Shorts، فكل ما فيها قصير طولي. */
    fun parse(xml: String, shorts: Boolean = false, foreign: Boolean = false): List<Clip> {
        val clips = mutableListOf<Clip>()
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(StringReader(xml))

        var inEntry = false
        var inAuthor = false
        var id = ""
        var title = ""
        var channel = ""
        var published: Date? = null
        var isShort = false
        val format = dateFormat()

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> when (parser.name) {
                    "entry" -> {
                        inEntry = true
                        id = ""; title = ""; channel = ""; published = null; isShort = false
                    }
                    "author" -> inAuthor = true
                    "yt:videoId" -> if (inEntry) id = parser.nextText().trim()
                    "title" -> if (inEntry) title = parser.nextText().trim()
                    "name" -> if (inEntry && inAuthor) channel = parser.nextText().trim()
                    "published" -> if (inEntry) published = runCatching {
                        format.parse(parser.nextText().trim())
                    }.getOrNull()
                    "link" -> if (inEntry) {
                        val href = parser.getAttributeValue(null, "href").orEmpty()
                        if (href.contains("/shorts/")) isShort = true
                    }
                }

                XmlPullParser.END_TAG -> when (parser.name) {
                    "author" -> inAuthor = false
                    "entry" -> {
                        inEntry = false
                        val short = isShort || shorts
                        if (id.isNotEmpty() && ClipSources.isWanted(title, short, foreign)) {
                            clips += Clip(id, title, channel, published, vertical = short)
                        }
                    }
                }
            }
            event = parser.next()
        }
        return clips
    }
}

class ClipsViewModel : ViewModel() {

    var clips by mutableStateOf<List<Clip>>(emptyList())
        private set
    var isLoading by mutableStateOf(false)
        private set
    var errorMessage by mutableStateOf<String?>(null)
        private set

    /** المقطع الظاهر الآن، ليرجع المستخدم إليه إذا عاد للتبويب. */
    var page by mutableStateOf(0)

    /** مقاطع منع أصحابها تشغيلها خارج يوتيوب: تظهر بزرّ «فتح في يوتيوب». */
    val youtubeOnly = mutableStateMapOf<String, Boolean>()

    /** مقاطع لم تبدأ رغم محاولتين: تظهر بزرّ «أعد المحاولة» و«فتح في يوتيوب». */
    val stalled = mutableStateMapOf<String, Boolean>()

    private var loadedAt = 0L

    /**
     * مشغّل المقاطع يعيش مع النموذج لا مع التبويب: يُنشأ مع أول فتح للتبويب
     * — بالتوازي مع جلب القائمة — ويبقى جاهزاً، فالرجوع للتبويب لا يعيد
     * تحميل مشغّل يوتيوب من الصفر. السياق قابل للتبديل حتى لا يتعلّق بشاشة قديمة.
     */
    private val players = arrayOfNulls<ClipPlayerView>(2)

    /**
     * مشغّلان كما في يوتيوب نفسه: الظاهر يشغّل المقطع الحالي، والآخر تحته يجهّز
     * المقطع التالي (يحمّله بلا صوت ويقف عند أوّله). عند السحب للتالي يصير
     * المجهَّز هو الظاهر ويبدأ فوراً، بدل أن يبدأ كل مقطع تحميله من الصفر.
     */
    var active by mutableIntStateOf(0)

    fun players(context: Context): List<ClipPlayerView> = List(2) { index ->
        players[index]?.also { existing -> (existing.context as? MutableContextWrapper)?.baseContext = context }
            ?: ClipPlayerView(MutableContextWrapper(context)).also { players[index] = it }
    }

    /**
     * أول مقطع يُجهَّز صامتاً موقوفاً في المشغّل الظاهر قبل فتح التبويب،
     * فيبدأ فور الضغط بدل أن ينتظر تحميله من يوتيوب.
     */
    fun prepareFirst() {
        val id = clips.firstOrNull()?.id ?: return
        if (youtubeOnly[id] == true || stalled[id] == true) return
        // فُتح التبويب وبدأ مقطعٌ قبلها: لا نمسّ المشغّل الظاهر
        val player = players[active] ?: return
        if (player.currentVideo != null) return
        player.prepare(id)
    }

    override fun onCleared() {
        background.cancel()
        players.forEach { it?.release() }
        players.fill(null)
    }

    /** آخر قائمة جُلبت: تظهر فوراً عند فتح التبويب، والجديدة تُجلب خلفها. */
    private var savedFile: File? = null

    /** مقاطع أطول من ٤ دقائق عرفها المشغّل: لا تظهر بعد ذلك أبداً. */
    private val longIds = ConcurrentHashMap.newKeySet<String>()
    private var longFile: File? = null

    fun markLong(id: String) {
        if (!longIds.add(id)) return
        // تختفي من القائمة الآن، فيأخذ مكانَها المقطعُ التالي
        clips = clips.filterNot { it.id == id }
        val file = longFile ?: return
        val snapshot = longIds.toList().takeLast(2000)
        viewModelScope.launch(Dispatchers.IO) { runCatching { file.writeText(snapshot.joinToString("\n")) } }
    }

    fun loadIfNeeded(context: Context) {
        if (savedFile == null) savedFile = File(context.cacheDir, "clips-list.json")
        if (longFile == null) longFile = File(context.cacheDir, "clips-long.txt")
        // الجديد يظهر خلال ربع ساعة من نشره
        if (clips.isNotEmpty() && System.currentTimeMillis() - loadedAt < 15 * 60 * 1000L) return
        reload()
    }

    /** سحب المستخدم للتحديث جارٍ. */
    var refreshing by mutableStateOf(false)
        private set
    /** يزيد حين يضيف السحب جديداً، فتعود القائمة لأوّلها. */
    var toTop by mutableIntStateOf(0)
        private set

    /**
     * ما نُشر بعد آخر جلب يُضاف دون إعادة القائمة: بالسحب على أول مقطع يتصدّر
     * الجديد، وفي التحديث التلقائي يُوضع بعد المقطع الظاهر فلا يقطعه.
     * الخلاصة تُطلب من جديد إن مرّت دقيقة على آخر طلب لها.
     */
    fun refreshNew(manual: Boolean) {
        if (isLoading || refreshing) return
        if (clips.isEmpty()) {
            reload()
            return
        }
        if (manual) refreshing = true
        viewModelScope.launch {
            try {
                val round = ConcurrentHashMap<String, Deferred<List<Clip>>>()
                val fetched = withContext(Dispatchers.IO) {
                    fetchAll(round, if (manual) FEED_WAIT else LATE_WAIT, maxAge = if (manual) 60 else 100)
                }.filterNot { it.id in longIds }
                val known = clips.mapTo(HashSet()) { it.id }
                val added = fetched.filterNot { it.id in known }
                if (added.isNotEmpty()) {
                    clips = if (manual && page == 0) {
                        (added + clips).sortedWith(ClipSources.order())
                    } else {
                        clips.take(page + 1) + (clips.drop(page + 1) + added).sortedWith(ClipSources.order())
                    }
                    if (manual && page == 0) toTop++
                    val all = clips
                    withContext(Dispatchers.IO) { save(all) }
                }
                loadedAt = System.currentTimeMillis()
                Perf.log("clips refresh +${added.size} manual=$manual")
            } finally {
                refreshing = false
            }
        }
    }

    fun reload() {
        if (isLoading) return
        isLoading = true
        errorMessage = null
        viewModelScope.launch {
            val begin = System.currentTimeMillis()
            var fromSaved = false
            if (longIds.isEmpty()) withContext(Dispatchers.IO) {
                runCatching { longFile?.takeIf { it.exists() }?.readLines()?.filter { it.isNotBlank() }?.let(longIds::addAll) }
            }
            if (clips.isEmpty()) {
                withContext(Dispatchers.IO) { readSaved() }?.filterNot { it.id in longIds }?.takeIf { it.isNotEmpty() }?.let {
                    clips = it
                    fromSaved = true
                    Perf.log("clips saved ${it.size} ${System.currentTimeMillis() - begin}ms")
                }
            }
            val round = ConcurrentHashMap<String, Deferred<List<Clip>>>()
            val fetched = withContext(Dispatchers.IO) { fetchAll(round, FEED_WAIT) }.filterNot { it.id in longIds }
            Perf.log("clips net ${fetched.size} ${System.currentTimeMillis() - begin}ms")
            Perf.log("clips tiers ${fetched.count { it.tier == 0 }}/${fetched.count { it.tier == 1 }}")
            fetched.take(15).forEach { Perf.log("clip ${it.tier} ${it.channel} | ${it.title.take(70)}") }
            if (fetched.isNotEmpty()) {
                if (fromSaved && page == 0) {
                    // لم يسحب بعد: يبدأ بالأحدث لا بأول المحفوظ القديم
                    clips = fetched
                } else if (fromSaved) {
                    // المقطع الظاهر (وما قبله) يبقى مكانه ولا يُعاد تحميله؛ الجديد بعده
                    val kept = clips.take(page + 1)
                    val keptIds = kept.mapTo(HashSet()) { it.id }
                    clips = kept + fetched.filterNot { it.id in keptIds }
                } else {
                    clips = fetched
                    page = 0
                }
                loadedAt = System.currentTimeMillis()
                withContext(Dispatchers.IO) { save(fetched) }
            } else if (clips.isEmpty()) {
                errorMessage = AppText.get(R.string.clips_error)
            }
            isLoading = false

            // الخلاصات البطيئة تكمل في الخلفية: ما وصل منها يُضاف بعد المقطع الظاهر بترتيب الأحدث
            val late = withContext(Dispatchers.IO) { fetchAll(round, LATE_WAIT) }.filterNot { it.id in longIds }
            val known = clips.mapTo(HashSet()) { it.id }
            val added = late.filterNot { it.id in known }
            if (added.isNotEmpty()) {
                errorMessage = null
                loadedAt = System.currentTimeMillis()
                val head = clips.take(page + 1)
                clips = head + (clips.drop(page + 1) + added).sortedWith(ClipSources.order())
                Perf.log("clips late +${added.size} ${System.currentTimeMillis() - begin}ms")
                val all = clips
                withContext(Dispatchers.IO) { save(all) }
            }
        }
    }

    private fun readSaved(): List<Clip>? = runCatching {
        val file = savedFile?.takeIf { it.exists() && System.currentTimeMillis() - it.lastModified() < 2 * 86_400_000L }
            ?: return null
        (ktJson.parseToJsonElement(file.readText()) as JsonArray).mapNotNull { item ->
            val row = item as JsonArray
            fun text(i: Int) = (row[i] as JsonPrimitive).content
            val source = ClipSources.source(text(2)) ?: return@mapNotNull null
            val tier = ClipSources.tier(text(1), source) ?: return@mapNotNull null
            Clip(
                id = text(0),
                title = text(1),
                channel = text(2),
                published = text(3).toLongOrNull()?.let(::Date),
                vertical = text(4) == "1",
                tier = tier
            )
        }
    }.getOrNull()

    private fun save(list: List<Clip>) {
        runCatching {
            val rows = JsonArray(list.take(500).map { clip ->
                JsonArray(listOf(clip.id, clip.title, clip.channel, clip.published?.time?.toString() ?: "",
                    if (clip.vertical) "1" else "0").map { JsonPrimitive(it) })
            })
            savedFile?.writeText(rows.toString())
        }
    }

    /**
     * كل طلب في نطاق مستقل وننتظره مدة محددة: خلاصة واحدة بطيئة (إعادة
     * المحاولة ثلاثاً بمهلة ١٥–٢٠ ثانية) كانت تؤخّر التبويب كله حتى تنتهي.
     * ما يتأخر يكمل في الخلفية ويُحفظ لفتح قادم.
     */
    private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private suspend fun <T> limited(wait: Long, fallback: T, block: suspend () -> T): T {
        val job = background.async { runCatching { block() }.getOrDefault(fallback) }
        return withTimeoutOrNull(wait) { job.await() } ?: fallback
    }

    /**
     * [round]: طلبات هذه الجولة بعناوينها، فالانتظار الثاني الأطول ينتظر الطلب
     * نفسه ولا يرسل غيره.
     */
    private suspend fun fetchAll(
        round: ConcurrentHashMap<String, Deferred<List<Clip>>>,
        wait: Long,
        maxAge: Long = 600
    ): List<Clip> = coroutineScope {
        val lists = ClipSources.channels.map { source ->
            async {
                // القصيرة والعادية كلٌّ في خلاصته: خلاصة «كل ما نُشر» آخر ١٥ فقط،
                // فالقناة التي تنشر عشرات القصيرة يومياً تُغيّب أهدافها وملخصاتها
                val feeds = buildList {
                    if (!source.shorts) add(ClipSources.uploadsUrl(source.id) to false)
                    else {
                        add(ClipSources.shortsUrl(source.id) to true)
                        if (!source.foreign) add(ClipSources.videosUrl(source.id) to false)
                    }
                }
                val found = feeds.map { (url, shorts) ->
                    async {
                        val job = round.getOrPut(url) {
                            background.async {
                                val begin = System.currentTimeMillis()
                                runCatching { YouTubeFeed.parse(Http.text(url, maxAgeSeconds = maxAge), shorts, source.foreign) }
                                    .getOrDefault(emptyList())
                                    .also { Perf.log("clips feed ${it.size} ${System.currentTimeMillis() - begin}ms ${source.name}") }
                            }
                        }
                        withTimeoutOrNull(wait) { job.await() } ?: emptyList()
                    }
                }.awaitAll().flatten().distinctBy { it.id }.mapNotNull { clip ->
                    ClipSources.tier(clip.title, source)?.let { clip.copy(channel = source.name, tier = it) }
                }

                if (!source.checkEmbed) found
                else found.map { clip -> async { clip.takeIf { limited(EMBED_WAIT, true) { embeddable(it.id) } } } }
                    .awaitAll().filterNotNull()
            }
        }.awaitAll()

        // الأحدث أولاً: اليوم، ثم أمس، ثم قبل أمس، وبعدها الأقدم.
        lists.flatten().distinctBy { it.id }.sortedWith(ClipSources.order())
    }

    /**
     * يوتيوب يجيب ٤٠١ على oEmbed للمقطع الذي منع صاحبه تشغيله خارج يوتيوب.
     * أي خطأ آخر (شبكة، مهلة) لا يُسقط المقطع. النتيجة تُحفظ طول عمر التطبيق.
     */
    private fun embeddable(id: String): Boolean = embedCache.getOrPut(id) {
        runCatching {
            val url = URL("https://www.youtube.com/oembed?format=json&url=https://www.youtube.com/watch?v=$id")
            val connection = url.openConnection() as HttpURLConnection
            try {
                connection.connectTimeout = 3_000
                connection.readTimeout = 3_000
                connection.responseCode !in setOf(401, 403)
            } finally {
                connection.disconnect()
            }
        }.getOrDefault(true)
    }

    private val embedCache = ConcurrentHashMap<String, Boolean>()

    companion object {
        /** تحديث تلقائي ما دام التبويب ظاهراً. */
        const val AUTO_REFRESH_MS = 120_000L
        private const val FEED_WAIT = 5_000L
        private const val LATE_WAIT = 25_000L
        private const val EMBED_WAIT = 3_000L
    }
}

package com.koratime.clips

import android.content.Context
import android.content.MutableContextWrapper
import android.util.Xml
import androidx.compose.runtime.getValue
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
    val vertical: Boolean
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
    val checkEmbed: Boolean = false
)

/**
 * مصادر عربية فقط — تعليقاً وعرضاً — وكلها قنوات رسمية. كل قناة تنشر خلاصة
 * RSS علنية فيها آخر ١٥ مقطعاً، وقائمة Shorts لها خلاصة مثلها، فلا مفتاح ولا
 * حساب.
 *
 * المطلوب أهداف ولقاءات تلفزيونية قصيرة، لا ملخصات ولا حلقات كاملة: نختار
 * بالعنوان، ونفضّل الـ Shorts لأنها لا تتجاوز ثلاث دقائق.
 */
object ClipSources {
    val channels = listOf(
        ClipSource("UCJUCcJUeh0Cz2xyKwkw5Q1w", "بي إن سبورت", checkEmbed = true),
        ClipSource("UCj-2hfXdYPPNcLqcBeW3y8g", "رياضة ثمانية"),
        ClipSource("UCqXAWrjSgLb0EPa_icPt-pw", "الدوري السعودي"),
        ClipSource("UCLo2xigvxv9ksxp78AyCBTw", "الرياضية السعودية", shorts = false),
        ClipSource("UCGiyusn7vizuy25UE3kAPRQ", "صدى الملاعب"),
        ClipSource("UCdWP6ebWm71hPoCjh81wVeg", "MBC SPORTS"),
        ClipSource("UCF8Fpc7bPHC8Jrflci-mUiQ", "أبوظبي الرياضية", shorts = false),
        ClipSource("UC3mQCPDzpRstR58t9nfQ_Ew", "دوري المحترفين الإماراتي", shorts = false),
        ClipSource("UCmJr9VRnC8Q1TCIrf2G8bcg", "دبي الرياضية", shorts = false),
        ClipSource("UChM_8YeNCava2-OSbgbpe_w", "الهلال"),
        ClipSource("UCHEQtltsiDd3p8ga-5nC-ow", "النصر"),
        ClipSource("UCivJETAP4VD7rXRgjdpVwNw", "الاتحاد"),
        ClipSource("UCg4uM3Tqu9y-VDQKev3g-7Q", "الأهلي")
    )

    fun uploadsUrl(channelId: String) = "https://www.youtube.com/feeds/videos.xml?channel_id=$channelId"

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

    fun isWanted(title: String): Boolean =
        arabic.containsMatchIn(title) && !unwanted.containsMatchIn(title) &&
            (goal.containsMatchIn(title) || talk.containsMatchIn(title))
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

    fun parse(xml: String): List<Clip> {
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
                        if (id.isNotEmpty() && ClipSources.isWanted(title)) {
                            clips += Clip(id, title, channel, published, vertical = isShort)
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
    private var player: ClipPlayerView? = null

    fun player(context: Context): ClipPlayerView {
        player?.let { existing ->
            (existing.context as? MutableContextWrapper)?.baseContext = context
            return existing
        }
        return ClipPlayerView(MutableContextWrapper(context)).also { player = it }
    }

    override fun onCleared() {
        player?.release()
        player = null
    }

    fun loadIfNeeded() {
        // الخلاصات تتجدّد كل ساعة تقريباً عند يوتيوب
        if (clips.isNotEmpty() && System.currentTimeMillis() - loadedAt < 60 * 60 * 1000L) return
        reload()
    }

    fun reload() {
        if (isLoading) return
        isLoading = true
        errorMessage = null
        viewModelScope.launch {
            val fetched = withContext(Dispatchers.IO) { fetchAll() }
            if (fetched.isNotEmpty()) {
                clips = fetched
                page = 0
                loadedAt = System.currentTimeMillis()
            } else if (clips.isEmpty()) {
                errorMessage = AppText.get(R.string.clips_error)
            }
            isLoading = false
        }
    }

    private suspend fun fetchAll(): List<Clip> = coroutineScope {
        val lists = ClipSources.channels.map { source ->
            async {
                val feeds = buildList {
                    add(ClipSources.uploadsUrl(source.id))
                    if (source.shorts) add(ClipSources.shortsUrl(source.id))
                }
                val found = feeds.map { url ->
                    async {
                        runCatching { YouTubeFeed.parse(Http.text(url, maxAgeSeconds = 600)) }
                            .getOrDefault(emptyList())
                    }
                }.awaitAll().flatten().distinctBy { it.id }.map { it.copy(channel = source.name) }

                if (!source.checkEmbed) found
                else found.map { clip -> async { clip.takeIf { embeddable(it.id) } } }.awaitAll().filterNotNull()
            }
        }.awaitAll()

        // الأحدث أولاً: اليوم، ثم أمس، ثم قبل أمس، وبعدها الأقدم.
        lists.flatten().distinctBy { it.id }.sortedByDescending { it.published?.time ?: 0L }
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
                connection.connectTimeout = 6_000
                connection.readTimeout = 6_000
                connection.responseCode !in setOf(401, 403)
            } finally {
                connection.disconnect()
            }
        }.getOrDefault(true)
    }

    private val embedCache = ConcurrentHashMap<String, Boolean>()
}

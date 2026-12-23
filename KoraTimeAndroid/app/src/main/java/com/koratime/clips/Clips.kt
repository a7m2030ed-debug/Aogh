package com.koratime.clips

import com.koratime.core.Perf
import com.koratime.core.ktJson
import kotlinx.coroutines.CoroutineScope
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

    /** أطول مقطع يُعرض: ٤ دقائق. خلاصات يوتيوب لا تذكر الطول، فالمشغّل يعرفه عند البدء. */
    const val MAX_SECONDS = 240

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
        // الخلاصات تتجدّد كل ساعة تقريباً عند يوتيوب
        if (clips.isNotEmpty() && System.currentTimeMillis() - loadedAt < 60 * 60 * 1000L) return
        reload()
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
            val fetched = withContext(Dispatchers.IO) { fetchAll() }.filterNot { it.id in longIds }
            Perf.log("clips net ${fetched.size} ${System.currentTimeMillis() - begin}ms")
            if (fetched.isNotEmpty()) {
                if (fromSaved) {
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
        }
    }

    private fun readSaved(): List<Clip>? = runCatching {
        val file = savedFile?.takeIf { it.exists() && System.currentTimeMillis() - it.lastModified() < 2 * 86_400_000L }
            ?: return null
        (ktJson.parseToJsonElement(file.readText()) as JsonArray).map { item ->
            val row = item as JsonArray
            fun text(i: Int) = (row[i] as JsonPrimitive).content
            Clip(
                id = text(0),
                title = text(1),
                channel = text(2),
                published = text(3).toLongOrNull()?.let(::Date),
                vertical = text(4) == "1"
            )
        }
    }.getOrNull()

    private fun save(list: List<Clip>) {
        runCatching {
            val rows = JsonArray(list.take(200).map { clip ->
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

    private suspend fun fetchAll(): List<Clip> = coroutineScope {
        val lists = ClipSources.channels.map { source ->
            async {
                val feeds = buildList {
                    add(ClipSources.uploadsUrl(source.id))
                    if (source.shorts) add(ClipSources.shortsUrl(source.id))
                }
                val found = feeds.map { url ->
                    async {
                        val begin = System.currentTimeMillis()
                        limited(FEED_WAIT, emptyList()) { YouTubeFeed.parse(Http.text(url, maxAgeSeconds = 600)) }
                            .also { Perf.log("clips feed ${it.size} ${System.currentTimeMillis() - begin}ms ${source.name}") }
                    }
                }.awaitAll().flatten().distinctBy { it.id }.map { it.copy(channel = source.name) }

                if (!source.checkEmbed) found
                else found.map { clip -> async { clip.takeIf { limited(EMBED_WAIT, true) { embeddable(it.id) } } } }
                    .awaitAll().filterNotNull()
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
                connection.connectTimeout = 3_000
                connection.readTimeout = 3_000
                connection.responseCode !in setOf(401, 403)
            } finally {
                connection.disconnect()
            }
        }.getOrDefault(true)
    }

    private val embedCache = ConcurrentHashMap<String, Boolean>()

    private companion object {
        const val FEED_WAIT = 5_000L
        const val EMBED_WAIT = 3_000L
    }
}

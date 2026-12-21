package com.koratime.clips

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
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** مقطع من قناة يوتيوب رسمية: ملخص مباراة أو هدف. */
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
 * قنوات يوتيوب الرسمية للدوريات والأندية. كل قناة تنشر خلاصة RSS علنية فيها
 * آخر ١٥ مقطعاً، فلا مفتاح ولا حساب.
 *
 * أهداف اليوم وملخصاته تُنشر فيديوهات عادية لا Shorts — الـ Shorts عندهم
 * أغلبها لقطات قديمة وبودكاست — فنأخذ الاثنين ونختار بالعنوان ما كان ملخصاً
 * أو هدفاً.
 */
object ClipSources {
    val channels = listOf(
        "UCJUCcJUeh0Cz2xyKwkw5Q1w", // beIN SPORTS — ملخصات بالعربي
        "UCqXAWrjSgLb0EPa_icPt-pw", // الدوري السعودي للمحترفين
        "UCj-2hfXdYPPNcLqcBeW3y8g", // رياضة ثمانية
        "UChM_8YeNCava2-OSbgbpe_w", // الهلال
        "UCivJETAP4VD7rXRgjdpVwNw", // الاتحاد
        "UCG5qGWdu8nIRZqJ_GgDwQ-w", // الدوري الإنجليزي
        "UCyGa1YEx9ST66rYrJTGIKOw", // يويفا
        "UC6UL29enLNe4mqwTfAyeNuw", // الدوري الألماني
        "UCBJeMCIeLQos7wacox4hmLQ"  // الدوري الإيطالي
    )

    fun feedUrl(channelId: String) = "https://www.youtube.com/feeds/videos.xml?channel_id=$channelId"

    /** ملخص أو هدف. */
    private val goals = Regex(
        "ملخص|أهداف|اهداف|هدف|highlights?|\\bgoals?\\b|sintesi|\\bgol\\b|golazo",
        RegexOption.IGNORE_CASE
    )

    /** بثّ مباشر، ما قبل المباراة، تصديات، بودكاست، أو لقطات من الأرشيف. */
    private val offTopic = Regex(
        "بث مباشر|🔴|\\blive\\b|pre-?match|award|بودكاست|podcast|حلقة|episode|quiz|fpl|\\bsaves?\\b|تصدي|" +
            "ذاكرة|throwback|classic|on this day|relembre|years ago|retro|nominees|مرشح",
        RegexOption.IGNORE_CASE
    )

    fun isGoalClip(title: String): Boolean = goals.containsMatchIn(title) && !offTopic.containsMatchIn(title)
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
                        if (id.isNotEmpty() && ClipSources.isGoalClip(title)) {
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
        val lists = ClipSources.channels.map { channelId ->
            async {
                runCatching {
                    YouTubeFeed.parse(Http.text(ClipSources.feedUrl(channelId), maxAgeSeconds = 600))
                }.getOrDefault(emptyList())
            }
        }.awaitAll()

        // الأحدث أولاً: أهداف اليوم، ثم أمس، ثم قبل أمس، وبعدها الأقدم.
        // كل الدوريات لا دوريات المستخدم وحدها.
        lists.flatten().distinctBy { it.id }.sortedByDescending { it.published?.time ?: 0L }
    }
}

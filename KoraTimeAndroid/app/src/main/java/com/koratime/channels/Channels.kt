package com.koratime.channels

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.cast.CastPlayer
import androidx.media3.cast.SessionAvailabilityListener
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsManifest
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.mediarouter.media.MediaRouter
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.koratime.R
import com.koratime.core.AppText
import com.koratime.core.Http
import com.koratime.core.LiveData
import com.koratime.core.Settings
import com.koratime.core.ktJson
import com.koratime.core.Perf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

@Serializable
data class Channel(
    val name: String = "قناة",
    val group: String = "قنوات",
    val url: String = "",
    val logo: String? = null,
    val note: String? = null,
    val userAgent: String? = null,
    val referer: String? = null,
    val isDemo: Boolean = false,
    val geoRestricted: Boolean = false,
    val category: String? = null,
    val region: String? = null
) {
    val id: String get() = "${name.lowercase()}|${url.lowercase()}"

    val isPlayable: Boolean get() = url.startsWith("http")

    /**
     * أيقونة القناة في الشريط الجانبي. القائمة المنشورة تحمل التصنيف صراحةً،
     * وقوائم المستخدم ونسخ القائمة الأقدم لا تحمله فيُستنتج من اسم فئتها.
     */
    val kind: ChannelKind
        get() = ChannelKind.entries.firstOrNull { it.key == category }
            ?: ChannelKind.infer(group)

    val headers: Map<String, String>
        get() = buildMap {
            userAgent?.takeIf { it.isNotBlank() }?.let { put("User-Agent", it) }
            referer?.takeIf { it.isNotBlank() }?.let { put("Referer", it) }
        }
}

/** تصنيف القناة. التطبيق يعرض الرياضية وحدها من القائمة المنشورة. */
enum class ChannelKind(val key: String) {
    SPORTS("sports"), MOVIES("movies"), NEWS("news"), GENERAL("general");

    companion object {
        private val hints = listOf(
            SPORTS to listOf("رياض", "sport", "كرة", "football", "soccer"),
            MOVIES to listOf("أفلام", "افلام", "سينما", "movie", "film", "cinema"),
            NEWS to listOf("أخبار", "اخبار", "إخبار", "news")
        )

        fun infer(group: String): ChannelKind {
            val lowered = group.lowercase()
            return hints.firstOrNull { (_, words) -> words.any { lowered.contains(it) } }?.first
                ?: GENERAL
        }
    }
}

/** طرق عرض الصورة. الزرّ والإصبعان ينتقلان بينها، والتلقائي SMART. */
enum class VideoMode {
    /** الصورة كاملة، وأشرطة سوداء حيث لا تملأ الشاشة. */
    FIT,

    /** أكبر ما يمكن دون أن يُقصّ من أي حافة أكثر من ٥٪ (انظر VideoFit). */
    SMART,

    /** تغطية الشاشة كلها ولو قُصّت النتيجة وشعار القناة. */
    COVER;

    fun zoomedIn(): VideoMode = if (this == FIT) SMART else COVER
    fun zoomedOut(): VideoMode = if (this == COVER) SMART else FIT
}

/**
 * التكبير الذكي: يصلح لأي جوال أو جهاز لوحي لأنه يُحسب من مقاس الشاشة الفعلي
 * ونسبة الصورة نفسها، لا من قائمة موديلات.
 *
 * القنوات التلفزيونية تضع النتيجة والوقت وشعار القناة داخل ٩٠٪ الوسطى من
 * الصورة (منطقة العناوين الآمنة في معايير البثّ)، فنكبّر الصورة لتملأ الشاشة
 * ما أمكن، لكن لا نقصّ أكثر من ٥٪ من أي حافة:
 * - جوال 20:9 مع بثّ 16:9: الصورة تكاد تملأ الشاشة، وشريطان رفيعان جداً
 *   على الجانبين، والنتيجة والشعار ظاهران.
 * - جهاز لوحي 16:10: يمتلئ تماماً (القصّ المطلوب ٥٪ من كل جانب).
 * - جهاز لوحي 4:3 أو بثّ قديم 4:3: يُكبَّر بالقدر الآمن فقط.
 */
object VideoFit {
    const val SAFE_CROP = 0.10f

    /**
     * مقاس الإطار الذي تُكبَّر الصورة لتغطيه، داخل مساحة العرض. الإطار أصغر
     * من الشاشة في اتجاه واحد فقط حين يتجاوز القصّ المطلوب الحدّ الآمن.
     */
    fun smartFrame(width: Float, height: Float, videoAspect: Float): Pair<Float, Float> {
        if (width <= 0f || height <= 0f || videoAspect <= 0f) return width to height
        val screen = width / height
        return if (screen >= videoAspect) {
            // الشاشة أعرض: القصّ من أعلى الصورة وأسفلها
            if (1f - videoAspect / screen <= SAFE_CROP) width to height
            else (height / (1f - SAFE_CROP) * videoAspect) to height
        } else {
            // الشاشة أضيق: القصّ من الجانبين
            if (1f - screen / videoAspect <= SAFE_CROP) width to height
            else width to (width / (1f - SAFE_CROP) / videoAspect)
        }
    }
}

/** قارئ قوائم M3U — الصيغة التي تستعملها معظم مشغّلات البثّ. */
/**
 * ما يضيفه المستخدم في الإعدادات: رابط قائمة قنوات، أو رابط بثّ قناة واحدة،
 * ومعه اسم اختياري. يُحفظ في الإعدادات نصّاً واحداً «الاسم⇥الرابط» فتبقى
 * الروابط المحفوظة قبل هذا (رابط بلا اسم) صالحة كما هي.
 */
data class PlaylistEntry(val name: String?, val url: String) {
    fun encode(): String = if (name.isNullOrBlank()) url else "${name.trim()}\t$url"

    /** ما يُعرض في الإعدادات. */
    val label: String get() = name?.takeIf { it.isNotBlank() } ?: url

    companion object {
        fun decode(raw: String): PlaylistEntry {
            val tab = raw.indexOf('\t')
            return if (tab < 0) PlaylistEntry(null, raw)
            else PlaylistEntry(raw.substring(0, tab).ifBlank { null }, raw.substring(tab + 1))
        }

        // ملفات فيديو مباشرة لا تُقرأ نصّاً: البثّ المتواصل منها لا ينتهي تنزيله
        private val videoExtensions = listOf(".ts", ".mp4", ".mkv", ".flv", ".mpd")

        fun isDirectVideo(url: String): Boolean {
            val path = url.substringBefore('?').substringBefore('#').lowercase()
            return videoExtensions.any { path.endsWith(it) }
        }

        /**
         * رابط بثّ HLS لقناة واحدة، لا قائمة قنوات. الاثنان يبدآن بـ #EXTM3U،
         * لكن البثّ وحده فيه وسوم #EXT-X-: قراءته قائمةً كانت تُخرج كل جودة
         * أو كل مقطع «قناةً» مستقلة.
         */
        fun isStream(body: String): Boolean =
            listOf("#EXT-X-STREAM-INF", "#EXT-X-TARGETDURATION", "#EXT-X-MEDIA-SEQUENCE")
                .any { body.contains(it) }
    }
}

object M3UParser {

    private val attributeRegex = Regex("([A-Za-z0-9_-]+)=\"([^\"]*)\"")

    fun parse(text: String, defaultGroup: String): List<Channel> {
        val channels = mutableListOf<Channel>()
        var name: String? = null
        var logo: String? = null
        var group: String? = null
        var userAgent: String? = null
        var referer: String? = null

        fun reset() {
            name = null; logo = null; group = null; userAgent = null; referer = null
        }

        for (rawLine in text.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue

            when {
                line.startsWith("#EXTINF") -> {
                    val attributes = attributeRegex.findAll(line)
                        .associate { it.groupValues[1].lowercase() to it.groupValues[2] }
                    logo = attributes["tvg-logo"]
                    group = attributes["group-title"]
                    val comma = line.lastIndexOf(',')
                    name = if (comma >= 0) {
                        line.substring(comma + 1).trim().ifEmpty { attributes["tvg-name"] }
                    } else {
                        attributes["tvg-name"]
                    }
                }

                line.startsWith("#EXTGRP:") -> group = line.removePrefix("#EXTGRP:").trim()

                line.startsWith("#EXTVLCOPT:") -> {
                    val option = line.removePrefix("#EXTVLCOPT:")
                    val key = option.substringBefore('=', "").lowercase()
                    val value = option.substringAfter('=', "")
                    if (key.contains("user-agent")) userAgent = value
                    if (key.contains("referrer") || key.contains("referer")) referer = value
                }

                line.startsWith("#") -> continue

                else -> {
                    var address = line
                    val pipe = address.indexOf('|')
                    if (pipe > 0) {
                        val suffix = address.substring(pipe + 1)
                        address = address.substring(0, pipe)
                        suffix.split("&").forEach { pair ->
                            val key = pair.substringBefore('=', "").lowercase()
                            val value = pair.substringAfter('=', "")
                            if (key.contains("user-agent")) userAgent = value
                            if (key.contains("refer")) referer = value
                        }
                    }
                    if (!address.startsWith("http")) {
                        reset()
                        continue
                    }
                    channels += Channel(
                        name = name ?: AppText.get(R.string.numbered_channel, channels.size + 1),
                        group = group?.takeIf { it.isNotBlank() } ?: defaultGroup,
                        url = address,
                        logo = logo,
                        userAgent = userAgent,
                        referer = referer
                    )
                    reset()
                }
            }
        }
        return channels
    }
}

private fun JsonPrimitive.textOrNull(): String? =
    content.takeIf { it.isNotBlank() && !it.equals("null", ignoreCase = true) }

private const val DEFAULT_USER_AGENT = "KoraTime/1.0 (Android)"
private const val LIVE_TAG = "KTLive"

/**
 * للفحص الآلي على المحاكي فقط، تضبطه وسائط التشغيل في MainActivity:
 * [testStream] بثّ حيّ يُضاف أول القائمة ويبدأ وحده، ويُسجَّل كل ٥ ثوانٍ كم
 * هو متأخر عن المباشر.
 */
object ChannelsDebug {
    var testStream: String? = null
}
private const val MAX_RETRIES = 3

@OptIn(UnstableApi::class)
class ChannelsViewModel(
    private val settings: Settings,
    private val context: Context
) : ViewModel() {

    var channels by mutableStateOf<List<Channel>>(emptyList())
        private set
    var isLoading by mutableStateOf(false)
        private set
    var loadErrors by mutableStateOf<List<String>>(emptyList())
        private set

    /** نسبة عرض الصورة الفعلية كما يرسلها البثّ؛ null قبل أول إطار. */
    var videoAspect by mutableStateOf<Float?>(null)
        private set

    /**
     * اختيار المستخدم اليدوي (زرّ أو إصبعان). null = التكبير الذكي. يعود
     * تلقائياً مع كل قناة وكل خروج من ملء الشاشة.
     */
    var videoModeOverride by mutableStateOf<VideoMode?>(null)
    var currentId by mutableStateOf<String?>(null)
        private set
    var isBuffering by mutableStateOf(false)
        private set
    var errorText by mutableStateOf<String?>(null)
        private set
    /** الصورة تتحرّك الآن على الجوال — ما يُبقي الشاشة مضاءة. */
    var isPlaying by mutableStateOf(false)
        private set

    private var loaded = false

    // ————— المشغّل —————
    // يعيش في النموذج لا في الشاشة: التنقّل بين التبويبات يهدم شجرة الواجهة،
    // وكان ذلك يحرّر المشغّل ويعيد جلب البثّ من الصفر عند كل عودة.

    private val httpFactory = DefaultHttpDataSource.Factory()
        .setUserAgent(DEFAULT_USER_AGENT)
        .setAllowCrossProtocolRedirects(true)
        .setConnectTimeoutMs(6_000)
        .setReadTimeoutMs(8_000)

    // ربع ثانية تكفي لعرض أول صورة؛ الانتظار بعدها ترفٌ لا يحتاجه بثّ حيّ.
    private val loadControl = DefaultLoadControl.Builder()
        .setBufferDurationsMs(10_000, 30_000, 250, 1_000)
        .setPrioritizeTimeOverSizeThresholds(true)
        .build()

    /**
     * أهمّ عامل في زمن أول صورة: بأي جودة يبدأ المشغّل.
     *
     * مقياس عرض النطاق الافتراضي يبدأ بتقدير مبني على الدولة، وإن بالغ فيه
     * اختار المشغّل جودة عالية فصار أول مقطع بعدّة ميغابايت قبل أن تظهر أي
     * صورة. نبدأ بتقدير متحفّظ فيختار أدنى درجة ثم يترقّى خلال ثوانٍ —
     * صورة سريعة أولاً، وجودة كاملة بعدها.
     */
    private val bandwidthMeter = DefaultBandwidthMeter.Builder(context)
        .setInitialBitrateEstimate(700_000L)
        .build()

    // ثلاث محاولات داخلية بتباعد متصاعد قبل أن يصل الخطأ إلينا تعني ثوانيَ
    // صامتة تبدو تعليقاً. محاولتان تكفيان، وإعادة المحاولة عندنا تكمل.
    private val loadErrorPolicy = DefaultLoadErrorHandlingPolicy(2)

    /** وقت طلب القناة، لقياس ظهور أول صورة. */
    private var tuneStartedAt = 0L

    private val playerListener = object : Player.Listener {
        override fun onPlaybackStateChanged(state: Int) {
            isBuffering = state == Player.STATE_BUFFERING
            // التحميل بعد قفزة منّا للمباشر ليس تعثّراً من النت
            val ownSeek = SystemClock.elapsedRealtime() - lastLiveSeekAt < 4_000
            if (state == Player.STATE_BUFFERING && player.playWhenReady && wasReady && !ownSeek) stalled = true
            if (state == Player.STATE_READY) {
                retries = 0
                errorText = null
                if (!wasReady) settleLater()
                wasReady = true
                if (stalled) {
                    // تعثّر أثناء المشاهدة: النت لا يحتمل هذا القرب، فنبتعد ثانية
                    // عن الحافة — ونلحق المباشر إن صار التأخير كبيراً.
                    stalled = false
                    liveExtraMs = minOf(liveExtraMs + 1_000, 6_000)
                    catchUpToLive(slackMs = 8_000, reason = "rebuffer")
                }
            }
        }

        // عاد التشغيل بعد إيقاف — زرّ المستخدم، أو انتهاء مكالمة أخذت الصوت:
        // الإيقاف الطويل يرجع للمباشر، والقصير يكمل من مكانه
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (playWhenReady && wasReady) catchUpToLive(slackMs = 20_000, reason = "unpause")
        }

        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            // أول قائمة مقاطع للقناة وصلت: نعرف الآن طول المقطع وأين الحافة
            if (!liveTuned && reason == Player.TIMELINE_CHANGE_REASON_SOURCE_UPDATE && player.isCurrentMediaItemLive) {
                liveTuned = true
                val segmentMs = (player.currentManifest as? HlsManifest)?.mediaPlaylist?.targetDurationUs?.div(1_000) ?: 0L
                val known = currentId?.let { segmentOf(it) } ?: 0L
                currentId?.let { if (segmentMs > 0) rememberSegment(it, segmentMs) }
                // بدأ المشغّل عند المسافة المطلوبة نفسها (طول المقطع معروف من قبل):
                // القفز الآن يلغي المقطع الذي يُنزَّل ويطلب غيره فيتأخر أول ظهور.
                // فرق أقل من مقطع سببه بداية المقطع لا بُعد عن المباشر.
                val slack = if (known > 0) known + 1_500L else 1_500L
                catchUpToLive(slackMs = slack, reason = "tune")
            }
        }

        override fun onIsPlayingChanged(playing: Boolean) {
            isPlaying = playing
        }

        override fun onRenderedFirstFrame() {
            if (tuneStartedAt == 0L) return
            Perf.log("channel first frame ${SystemClock.elapsedRealtime() - tuneStartedAt}ms")
            tuneStartedAt = 0L
        }

        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (videoSize.width > 0 && videoSize.height > 0) {
                videoAspect = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
            }
        }

        override fun onPlayerError(error: PlaybackException) = recover(error)
    }

    private val lazyPlayer = lazy {
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(httpFactory)
                    .setLoadErrorHandlingPolicy(loadErrorPolicy)
            )
            .setLoadControl(loadControl)
            .setBandwidthMeter(bandwidthMeter)
            .build()
            .apply {
                // لا نشغّل تلقائياً: التهيئة المسبقة تملأ المخزون بلا صوت،
                // والتشغيل يبدأ عند فتح التبويب.
                playWhenReady = false
                addListener(playerListener)
            }
    }

    val player: ExoPlayer by lazyPlayer

    private var retryJob: Job? = null
    private var retries = 0

    // ————— قرب البثّ من المباشر —————
    //
    // المشغّل يبدأ البثّ الحيّ افتراضياً خلف الحافة بثلاثة مقاطع — ١٨ إلى ٣٠
    // ثانية في أغلب القنوات — ويكمل من حيث وقف بعد أي إيقاف: قناة جُهّزت مع
    // فتح التطبيق ثم فُتح تبويبها بعد دقيقتين كانت تُعرض متأخرة دقيقتين، ولا
    // تلحق المباشر أبداً. نجلس خلف الحافة بمقطعين وثانية، ونقفز للمباشر عند
    // الرجوع إن تأخّر البثّ.

    /** ضُبطت القناة الحالية على المسافة القريبة؟ يُصفَّر مع كل تحضير. */
    private var liveTuned = false
    private var wasReady = false
    private var stalled = false
    private var lastLiveSeekAt = 0L

    /** هامش يزيد ثانية مع كل تعثّر: النت البطيء يحتاج مسافة أكبر من الحافة. */
    private var liveExtraMs = 0L

    private fun resetLiveTuning(newChannel: Boolean) {
        liveTuned = false
        wasReady = false
        stalled = false
        if (newChannel) liveExtraMs = 0
    }

    /**
     * المسافة المطلوبة خلف الحافة: مقطعان وثانية ونصف، ولا أقل من ٤ ثوانٍ —
     * ولا أبعد أبداً مما كان المشغّل سيختاره وحده (بثوث LL-HLS تبدأ أقرب).
     */
    private fun liveTargetMs(): Long? {
        val manifest = player.currentManifest as? HlsManifest ?: return null
        val segmentMs = manifest.mediaPlaylist.targetDurationUs / 1_000
        if (segmentMs <= 0) return null
        val target = maxOf(2 * segmentMs + 1_500, 4_000) + liveExtraMs
        val window = currentWindow() ?: return target
        val defaultBehind = window.durationMs - window.defaultPositionMs
        return if (defaultBehind > 0) minOf(target, defaultBehind) else target
    }

    private fun currentWindow(): Timeline.Window? {
        val timeline = player.currentTimeline
        if (timeline.isEmpty) return null
        val window = timeline.getWindow(player.currentMediaItemIndex, Timeline.Window())
        return if (window.durationMs == C.TIME_UNSET) null else window
    }

    /** كم نحن خلف آخر مقطع في القائمة الآن — من القائمة نفسها لا من ساعة الجهاز. */
    private fun liveBehindMs(): Long? {
        if (!player.isCurrentMediaItemLive) return null
        val window = currentWindow() ?: return null
        return window.durationMs - player.currentPosition
    }

    private var settleJob: Job? = null

    /**
     * بعد ظهور الصورة بثوانٍ: إن بدأ المشغّل أبعد من المسافة المطلوبة (قنوات
     * مقاطعها ١٠ ثوانٍ كانت تبقى ٣٠ ثانية خلف المباشر بدل ٢١)، يقفز إليها —
     * داخل المحمَّل فقط، فلا تحميل ولا توقّف يراه المشاهد.
     */
    private fun settleLater() {
        settleJob?.cancel()
        settleJob = viewModelScope.launch {
            delay(6_000)
            if (player.isPlaying) catchUpToLive(slackMs = 1_500, reason = "settle", instantOnly = true)
        }
    }

    /**
     * يقفز للأمام إن زاد التأخير عن المسافة المطلوبة بأكثر من [slackMs].
     * مع [instantOnly] لا يقفز إلا إن كانت النقطة الجديدة محمَّلة فعلاً.
     */
    private fun catchUpToLive(slackMs: Long, reason: String, instantOnly: Boolean = false) {
        if (!lazyPlayer.isInitialized() || isCasting) return
        val behind = liveBehindMs() ?: return
        val target = liveTargetMs()
        if (target == null) {
            // ليس HLS (DASH مثلاً): لا نعرف طول المقطع، فنرجع لنقطة المباشر
            // الافتراضية إن تأخّرنا كثيراً فقط.
            if (reason != "tune" && behind > 45_000) {
                Log.d(LIVE_TAG, "$reason: behind=${behind}ms → default live position")
                lastLiveSeekAt = SystemClock.elapsedRealtime()
                player.seekToDefaultPosition()
            }
            return
        }
        if (behind - target <= slackMs) {
            Log.d(LIVE_TAG, "$reason: behind=${behind}ms target=${target}ms — ok")
            return
        }
        val window = currentWindow() ?: return
        val seekTo = window.durationMs - target
        if (instantOnly && player.bufferedPosition < seekTo + 1_000) {
            Log.d(LIVE_TAG, "$reason: behind=${behind}ms — not buffered that far")
            return
        }
        Log.d(LIVE_TAG, "$reason: behind=${behind}ms → ${target}ms")
        lastLiveSeekAt = SystemClock.elapsedRealtime()
        player.seekTo(seekTo)
    }

    /** للفحص على المحاكي: يسجّل التأخير كل ٥ ثوانٍ. */
    private var liveLogJob: Job? = null

    private fun logLiveLatency() {
        if (ChannelsDebug.testStream == null || liveLogJob != null) return
        liveLogJob = viewModelScope.launch {
            while (true) {
                delay(5_000)
                if (!lazyPlayer.isInitialized()) continue
                val manifest = player.currentManifest as? HlsManifest
                Log.d(
                    LIVE_TAG,
                    "status behind=${liveBehindMs()}ms target=${liveTargetMs()}ms " +
                        "segment=${manifest?.mediaPlaylist?.targetDurationUs?.div(1_000)}ms " +
                        "liveOffset=${player.currentLiveOffset}ms playing=${player.isPlaying} " +
                        "speed=${player.playbackParameters.speed}"
                )
            }
        }
    }

    // ————— البثّ إلى الشاشات الذكية —————
    // إطار غوغل يحتاج خدمات Play؛ على جهاز بلا خدمات نتجاهله بهدوء بدل
    // أن ينهار التطبيق عند فتح تبويب القنوات.
    private var castContext: CastContext? = null
    private var castPlayer: CastPlayer? = null

    var isCasting by mutableStateOf(false)
        private set
    var castDeviceName by mutableStateOf<String?>(null)
        private set
    var canCast by mutableStateOf(false)
        private set

    fun initCast() {
        if (castContext != null) return
        val available = GoogleApiAvailability.getInstance()
            .isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS
        if (!available) return

        val shared = runCatching { CastContext.getSharedInstance(context) }.getOrNull() ?: return
        castContext = shared
        canCast = true

        // caster لا player: الأخير اسم مشغّل الجوال في هذا الصنف، وخلطهما
        // هنا يعني إسكات الشاشة بدل الجوال عند بدء البثّ.
        val caster = CastPlayer(shared)
        // ما يحدث مع الجلسة يظهر للمستخدم: كان الفشل صامتاً فلا يُعرف أين يقف
        shared.sessionManager.addSessionManagerListener(
            object : com.google.android.gms.cast.framework.SessionManagerListener<com.google.android.gms.cast.framework.CastSession> {
                private fun say(text: String) {
                    Perf.log("cast $text")
                    android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_LONG).show()
                }
                private fun name(session: com.google.android.gms.cast.framework.CastSession) =
                    session.castDevice?.friendlyName ?: AppText.get(R.string.cast_device)
                override fun onSessionStarting(session: com.google.android.gms.cast.framework.CastSession) =
                    say(AppText.get(R.string.cast_connecting, name(session)))
                override fun onSessionStartFailed(session: com.google.android.gms.cast.framework.CastSession, error: Int) =
                    say(AppText.get(R.string.cast_failed, name(session), com.google.android.gms.cast.CastStatusCodes.getStatusCodeString(error)))
                override fun onSessionStarted(session: com.google.android.gms.cast.framework.CastSession, sessionId: String) = Unit
                override fun onSessionEnding(session: com.google.android.gms.cast.framework.CastSession) = Unit
                override fun onSessionEnded(session: com.google.android.gms.cast.framework.CastSession, error: Int) {
                    if (error != 0) say(AppText.get(R.string.cast_failed, name(session), com.google.android.gms.cast.CastStatusCodes.getStatusCodeString(error)))
                }
                override fun onSessionResuming(session: com.google.android.gms.cast.framework.CastSession, sessionId: String) = Unit
                override fun onSessionResumed(session: com.google.android.gms.cast.framework.CastSession, wasSuspended: Boolean) = Unit
                override fun onSessionResumeFailed(session: com.google.android.gms.cast.framework.CastSession, error: Int) = Unit
                override fun onSessionSuspended(session: com.google.android.gms.cast.framework.CastSession, reason: Int) = Unit
            },
            com.google.android.gms.cast.framework.CastSession::class.java
        )
        caster.setSessionAvailabilityListener(object : SessionAvailabilityListener {
            override fun onCastSessionAvailable() {
                isCasting = true
                castDeviceName = shared.sessionManager.currentCastSession?.castDevice?.friendlyName
                errorText = null
                isBuffering = false
                current?.let { channel ->
                    caster.setMediaItem(castMediaItem(channel))
                    caster.playWhenReady = true
                }
                // يصمت الجوال ما دامت الشاشة تعرض
                if (lazyPlayer.isInitialized()) player.pause()
            }

            override fun onCastSessionUnavailable() {
                isCasting = false
                castDeviceName = null
                current?.let { play(it) }   // العودة إلى الجوال
            }
        })
        castPlayer = caster
    }

    /** محدِّد أجهزة Chromecast وGoogle TV للبحث عنها، أو null بلا خدمات Play. */
    fun castSelector(): androidx.mediarouter.media.MediaRouteSelector? {
        initCast()
        return castContext?.mergedSelector
    }

    /**
     * يرسل القناة نفسها إلى جهاز Chromecast أو Google TV مختار (لا صورة الجوال):
     * اختيار الجهاز يبدأ جلسة البثّ، ومستمع الجلسة يرسل له القناة الحالية.
     */
    fun castTo(route: MediaRouter.RouteInfo) {
        if (com.koratime.cast.TvWatcher.tvName != null) com.koratime.cast.TvWatcher.stop(context, stopTv = true)
        runCatching { MediaRouter.getInstance(context).selectRoute(route) }
    }

    /**
     * هل في الشبكة الآن جهاز Chromecast أو Google TV؟ زرّ Cast المخفي يُبقي
     * البحث شغّالاً ما دامت القناة مفتوحة، فالجواب هنا لحظي بلا انتظار.
     */
    fun castRouteAvailable(): Boolean {
        val selector = castContext?.mergedSelector ?: return false
        return runCatching {
            MediaRouter.getInstance(context)
                .isRouteAvailable(selector, MediaRouter.AVAILABILITY_FLAG_IGNORE_DEFAULT_ROUTE)
        }.getOrDefault(false)
    }

    /**
     * الشاشة تحتاج نوع المحتوى صراحةً: المستقبل الافتراضي لا يخمّن HLS
     * من الامتداد وحده، وبلا ذلك يرفض الرابط.
     */
    /**
     * نصرّح بنوع المحتوى بدل ترك المشغّل يستنتجه من امتداد الرابط: قوائم
     * المستخدم قد تأتي بروابط بلا امتداد، فيجرّب مساراً خاطئاً ويفشل قبل
     * أن يصل إلى القارئ الصحيح.
     */
    private fun localMediaItem(channel: Channel): MediaItem {
        val builder = MediaItem.Builder()
            .setUri(channel.url)
            // يسمح للمشغّل أن يسرّع أو يبطّئ ٣٪ ليحافظ على مسافته من المباشر
            // في القنوات التي تحمل توقيت المقاطع — وبدونها يُطفئ HLS هذا كلياً.
            .setLiveConfiguration(
                MediaItem.LiveConfiguration.Builder()
                    .setMinPlaybackSpeed(0.97f)
                    .setMaxPlaybackSpeed(1.03f)
                    .apply {
                        // طول مقطع القناة معروف (من تشغيل سابق أو من الاتصال المسبق):
                        // يبدأ التحميل عند المسافة المطلوبة مباشرة بلا قفزة بعده
                        val segment = segmentOf(channel.id)
                        if (segment > 0) setTargetOffsetMs(maxOf(2 * segment + 1_500, 4_000))
                    }
                    .build()
            )
        if (channel.url.substringBefore('?').endsWith(".m3u8", ignoreCase = true)) {
            builder.setMimeType(MimeTypes.APPLICATION_M3U8)
        }
        return builder.build()
    }

    private fun castMediaItem(channel: Channel): MediaItem =
        MediaItem.Builder()
            .setUri(channel.url)
            .setMimeType(MimeTypes.APPLICATION_M3U8)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(channel.name)
                    .setStation(channel.group)
                    .build()
            )
            .build()

    /** البثّ الحيّ يتعثّر كثيراً، فنحاول بصمت قبل إزعاج المستخدم برسالة. */
    private fun recover(error: PlaybackException) {
        if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
            resetLiveTuning(newChannel = false)
            player.seekToDefaultPosition()
            player.prepare()
            return
        }
        if (retries >= MAX_RETRIES) {
            isBuffering = false
            errorText = AppText.get(R.string.channel_error)
            return
        }
        retries += 1
        isBuffering = true
        retryJob?.cancel()
        retryJob = viewModelScope.launch {
            delay(700L * retries)
            resetLiveTuning(newChannel = false)
            player.prepare()
            player.play()
        }
    }

    private fun play(channel: Channel) {
        retryJob?.cancel()
        retries = 0
        errorText = null
        onTv = false
        stopWatchingTv()

        // متصل بشاشة؟ الشاشة هي التي تعرض، والجوال يصمت
        castPlayer?.takeIf { isCasting }?.let { caster ->
            caster.setMediaItem(castMediaItem(channel))
            caster.playWhenReady = true
            isBuffering = false
            if (lazyPlayer.isInitialized()) player.pause()
            return
        }

        isBuffering = true
        tuneStartedAt = SystemClock.elapsedRealtime()
        resetLiveTuning(newChannel = true)
        httpFactory.setUserAgent(channel.userAgent ?: DEFAULT_USER_AGENT)
        httpFactory.setDefaultRequestProperties(channel.headers)
        player.setMediaItem(localMediaItem(channel))
        player.prepare()
        player.play()   // اختيار صريح من المستخدم، فالصوت مطلوب
        logLiveLatency()
    }

    fun retryCurrent() {
        current?.let { play(it) }
    }

    /**
     * يهيّئ قناة البداية بمجرّد وصول القائمة، قبل أن يفتح المستخدم التبويب.
     *
     * القياس أظهر أن ظهور أول صورة يستغرق وسطياً ١٫٧ ثانية من مركز بيانات
     * (اتصال، ثم قائمة رئيسية، ثم قائمة مقاطع، ثم تنزيل) — وكلها تجري
     * بالتتابع بعد الضغط. تشغيلها مسبقاً يلغي الانتظار كلّه عند فتح
     * التبويب. بلا صوت: playWhenReady تبقى false حتى تظهر الشاشة.
     */
    private val createdAt = SystemClock.elapsedRealtime()
    private var preloadJob: kotlinx.coroutines.Job? = null
    private var preloadWanted = false

    /**
     * قناة البداية تُجهَّز بعد ظهور المباريات لا معها: بناء المشغّل على الخيط
     * الرئيسي وتنزيل البثّ كانا يزاحمان أول شاشة وشعاراتها لحظة فتح التطبيق.
     */
    private fun schedulePreload() {
        val wait = 2_500 - (SystemClock.elapsedRealtime() - createdAt)
        if (preloadWanted || wait <= 0) {
            preload()
            return
        }
        if (preloadJob?.isActive == true) return
        preloadJob = viewModelScope.launch {
            delay(wait)
            com.koratime.core.UserIdle.await()
            preload()
        }
    }

    /** تبويب القنوات فُتح: لا انتظار. */
    fun preloadNow() {
        preloadWanted = true
        preloadJob?.cancel()
        preload()
    }

    private fun preload() {
        if (!settings.autoPlayOnOpen || isCasting) return
        if (currentId != null) return
        val channel = startupChannel() ?: return
        currentId = channel.id
        settings.lastChannelId = channel.id
        isBuffering = true
        tuneStartedAt = SystemClock.elapsedRealtime()
        resetLiveTuning(newChannel = true)
        httpFactory.setUserAgent(channel.userAgent ?: DEFAULT_USER_AGENT)
        httpFactory.setDefaultRequestProperties(channel.headers)
        player.setMediaItem(localMediaItem(channel))
        player.prepare()
        logLiveLatency()
    }

    /**
     * القناة انتقلت إلى التلفزيون فالجوال متوقّف عمداً: لا يعود يشغّلها وحده
     * عند الرجوع للتبويب، والضغط على القناة نفسها يعيدها للجوال.
     */
    private var onTv = false

    /**
     * يوقف تنزيل البثّ على الجوال قبل نقل القناة للتلفزيون.
     *
     * الإيقاف المؤقّت وحده يترك المشغّل ينزّل من المصدر نفسه، فيتزاحم الجوال
     * والتلفزيون على الشبكة وعلى الخادم لحظة بدء التلفزيون، وبعض الخوادم لا
     * تقبل اتصالين بالقناة من البيت نفسه.
     */
    fun stopForTv() {
        onTv = true
        if (lazyPlayer.isInitialized()) player.stop()
    }

    /** التلفزيون لم يشغّلها: ترجع القناة للجوال كما كانت. */
    fun resumeAfterTv() {
        if (!onTv) return
        current?.let { play(it) }
    }

    /** اسم التلفزيون الذي نُقلت إليه القناة (DLNA) ما دام المراقب يتابعه. */
    val tvName: String? get() = com.koratime.cast.TvWatcher.tvName

    /**
     * ينقل القناة للتلفزيون: الجوال يقدّمها بثّاً متّصلاً إن أمكن، ثم يتابع
     * التلفزيون ويعيدها إن وقفت (انظر TvWatcher وTvRelay).
     */
    suspend fun sendToTv(
        renderer: com.koratime.cast.Dlna.Renderer,
        channel: Channel,
        onAttempt: (Int) -> Unit
    ): Boolean = com.koratime.cast.TvWatcher.send(
        context,
        renderer,
        com.koratime.cast.TvRelay.Source(channel.url, channel.headers, channel.userAgent ?: DEFAULT_USER_AGENT),
        channel.name,
        onAttempt
    )

    private fun stopWatchingTv() {
        if (com.koratime.cast.TvWatcher.tvName != null) com.koratime.cast.TvWatcher.stop(context, stopTv = false)
    }

    /** زرّ «رجّعها للجوال»: التلفزيون يقف والقناة تعود للجوال. */
    fun backToPhone() {
        com.koratime.cast.TvWatcher.stop(context, stopTv = true)
        current?.let { play(it) }
    }

    /**
     * اسم شاشة التلفزيون التي تعرض القناة بملئها أثناء عكس الشاشة، أو null.
     * يضبطه مضيف العرض في MainActivity.
     */
    var presentingOn by mutableStateOf<String?>(null)

    /** المستخدم أوقف عرض القناة على شاشة العكس؛ يعود عند اتصال شاشة جديدة. */
    var presentationEnabled by mutableStateOf(true)

    /** تُستدعى عند ظهور تبويب القنوات: المخزون جاهز، فيبدأ الصوت فوراً. */
    fun resumePlayback() {
        if (isCasting || onTv || !lazyPlayer.isInitialized()) return
        prepareIfStopped()
        // جُهّزت القناة قبل دقائق أو أُوقفت عند الخروج من التبويب: نلحق المباشر
        catchUpToLive(slackMs = 6_000, reason = "resume")
        player.playWhenReady = true
    }

    private var stoppedForClips = false

    /**
     * تبويب المقاطع مفتوح: يتوقف تنزيل البثّ كلياً لا الصوت وحده.
     *
     * المشغّل الموقوف مؤقتاً يظل ينزّل البثّ حتى يمتلئ مخزونه، فيأخذ من سرعة
     * النت ما تحتاجه المقاطع — وهذا كان يقطّعها.
     */
    fun stopForClips() {
        // القناة معروضة على التلفزيون (عكس الشاشة): المستخدم يشاهدها هناك
        if (isCasting || presentingOn != null || !lazyPlayer.isInitialized()) return
        player.stop()
        stoppedForClips = true
    }

    /** الرجوع لتبويب القنوات بعد المقاطع: القناة تتجهّز من جديد. */
    fun prepareIfStopped() {
        if (!stoppedForClips || !lazyPlayer.isInitialized()) return
        stoppedForClips = false
        if (!onTv) {
            resetLiveTuning(newChannel = false)
            player.prepare()
        }
    }

    /** تُستدعى عند مغادرة التبويب إن أراد المستخدم إيقاف الصوت. */
    fun pausePlayback() {
        if (lazyPlayer.isInitialized()) player.playWhenReady = false
    }

    /**
     * المشغّل كما تراه الواجهة: بلا أمر تغيير السرعة.
     *
     * قائمة إعدادات المشغّل تبني صفوفها من الأوامر المتاحة، فحجب الأمر
     * يُخفي صفّ «سرعة التشغيل» — ولا معنى لتسريع بثّ حيّ أصلاً.
     */
    val viewPlayer: Player by lazy {
        object : ForwardingPlayer(player) {
            override fun getAvailableCommands(): Player.Commands =
                super.getAvailableCommands().buildUpon()
                    .remove(Player.COMMAND_SET_SPEED_AND_PITCH)
                    .build()

            override fun isCommandAvailable(command: Int): Boolean =
                command != Player.COMMAND_SET_SPEED_AND_PITCH &&
                    super.isCommandAvailable(command)
        }
    }

    override fun onCleared() {
        retryJob?.cancel()
        liveLogJob?.cancel()
        castPlayer?.setSessionAvailabilityListener(null)
        castPlayer?.release()
        if (lazyPlayer.isInitialized()) {
            player.removeListener(playerListener)
            player.release()
        }
    }

    /** قائمة واحدة بلا تقسيم: الرياضية من القائمة المنشورة وقوائم المستخدم. */
    val visibleChannels: List<Channel>
        get() = channels

    val current: Channel? get() = channels.firstOrNull { it.id == currentId }

    val hasUserChannels: Boolean get() = channels.any { !it.isDemo }

    fun select(channel: Channel) {
        if (currentId == channel.id && errorText == null && !onTv) return
        videoModeOverride = null
        currentId = channel.id
        settings.lastChannelId = channel.id
        play(channel)
    }

    /** القناة التي تبدأ تلقائياً: مؤكّدة وغير تجريبية إن أمكن. */
    fun startupChannel(): Channel? {
        settings.lastChannelId?.let { last ->
            channels.firstOrNull { it.id == last }?.let { return it }
        }
        return channels.firstOrNull { !it.isDemo && !it.geoRestricted }
            ?: channels.firstOrNull { !it.isDemo }
            ?: channels.firstOrNull()
    }

    fun loadIfNeeded() {
        if (loaded) return
        reload()
    }

    /**
     * القائمة المنشورة أولاً ثم المرفقة.
     *
     * روابط البثّ تموت وتُستبدل كل أسبوع، وانتظار إصدار جديد لكل تغيير يعني
     * قنوات ميتة في يد المستخدم. تُقرأ القائمة المنشورة إن أمكن، وتبقى
     * المرفقة شبكة الأمان: بلا شبكة أو بمصدر معطوب يرى ما بُني مع التطبيق
     * لا شاشة فارغة.
     */
    private fun bundledCatalog(): List<Channel> =
        ktJson.decodeFromString<List<Channel>>(
            context.assets.open("channels.json").bufferedReader().use { it.readText() }
        )

    /** آخر قائمة وصلت من الشبكة، محفوظة على الجهاز. */
    private val catalogFile by lazy { java.io.File(context.filesDir, "channels-catalog.json") }

    private fun savedCatalog(): List<Channel>? = try {
        if (catalogFile.exists()) ktJson.decodeFromString<List<Channel>>(catalogFile.readText()) else null
    } catch (_: Exception) {
        null
    }

    /** القائمة المنشورة، أو null إن تعذّرت أو بدت معطوبة. */
    private suspend fun remoteCatalog(bundledSize: Int): List<Channel>? = try {
        val body = Http.text(LiveData.CHANNELS, maxAgeSeconds = LiveData.MAX_AGE_SECONDS)
        val remote = ktJson.decodeFromString<List<Channel>>(body)
        // قائمة منشورة فارغة أو شبه فارغة تعني عطباً في المصدر لا حذفاً
        // مقصوداً، فلا نُفرّغ شاشة المستخدم بناءً عليها.
        if (remote.size >= maxOf(3, bundledSize / 3)) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val temp = java.io.File(catalogFile.path + ".tmp")
                    temp.writeText(body)
                    temp.renameTo(catalogFile)
                }
            }
            remote
        } else null
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        null
    }

    fun reload() {
        loaded = true
        isLoading = true
        viewModelScope.launch {
            // المحفوظة على الجهاز (أو المرفقة بالتطبيق) تظهر فوراً وتبدأ قناة
            // البداية بها؛ كانت القائمة تُنتظر من الشبكة في كل فتح للتطبيق.
            val bundled = withContext(Dispatchers.IO) { runCatching { bundledCatalog() }.getOrDefault(emptyList()) }
            val local = withContext(Dispatchers.IO) { savedCatalog() } ?: bundled
            publish(local, emptyList())
            val remote = remoteCatalog(bundled.size)
            if (remote != null && remote != local) publish(remote, emptyList())
            else if (remote == null && local.isEmpty()) publish(emptyList(), listOf(AppText.get(R.string.channels_read_failed, "")))
            warmUp()
        }
    }

    private suspend fun publish(catalog: List<Channel>, catalogErrors: List<String>) {
        val collected = mutableListOf<Channel>()
        val errors = catalogErrors.toMutableList()
        // القنوات الرياضية وحدها؛ التجريبية تبقى لمن فعّلها لأنها تفيد في
        // اختبار التشغيل والنقل للتلفزيون.
        collected += catalog.filter {
            if (it.isDemo) settings.showDemoChannels else it.kind == ChannelKind.SPORTS
        }

        for (raw in settings.playlists) {
            val entry = PlaylistEntry.decode(raw)
            val single = Channel(
                name = entry.name ?: AppText.get(R.string.default_channel_name),
                group = AppText.get(R.string.my_channels),
                url = entry.url
            )
            if (PlaylistEntry.isDirectVideo(entry.url)) {
                collected += single
                continue
            }
            try {
                val body = Http.text(entry.url, maxAgeSeconds = 1800)
                if (PlaylistEntry.isStream(body)) {
                    collected += single
                    continue
                }
                val parsed = parsePlaylist(body, entry.url)
                if (parsed.isEmpty()) {
                    errors += AppText.get(R.string.playlist_no_channels, entry.label)
                } else {
                    collected += parsed
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                errors += AppText.get(R.string.playlist_error, entry.label, error.message.orEmpty())
            }
        }

        ChannelsDebug.testStream?.let { url ->
            val test = Channel(name = "اختبار البث", group = "اختبار", url = url)
            collected.add(0, test)
            settings.lastChannelId = test.id
        }
        channels = collected.distinctBy { it.id }.filter { it.isPlayable }
        loadErrors = errors
        isLoading = false
        schedulePreload()
    }

    /**
     * يفتح اتصالاً مسبقاً بخادم كل قناة (اسم النطاق والاتصال الآمن) ويُبقيه
     * في مجمّع الاتصالات المشترك، فتبدأ القناة عند اختيارها بلا هذه الخطوات —
     * كانت تأخذ جزءاً كبيراً من ثانية ونصف قبل أول صورة. طلب واحد صغير
     * (القائمة الرئيسية للقناة) لكل خادم، بعد تهيئة قناة البداية.
     */
    private fun warmUp() {
        val hosts = channels.filter { !it.isDemo && !it.geoRestricted }
            .distinctBy { runCatching { java.net.URI(it.url).host }.getOrNull() }
            .take(12)
        if (hosts.isEmpty()) return
        viewModelScope.launch {
            // بعد أن تظهر قناة البداية (أو تتعثّر): لا يزاحمها على الشبكة
            withTimeoutOrNull(10_000) { while (!wasReady && errorText == null) delay(250) }
            val started = SystemClock.elapsedRealtime()
            var ok = 0
            // ثلاثة خوادم في المرة
            hosts.filter { it.id != currentId }.chunked(3).forEach { batch ->
                ok += batch.map { channel -> async(Dispatchers.IO) { warm(channel) } }.awaitAll().count { it }
            }
            Perf.log("channels warm $ok/${hosts.size} hosts ${SystemClock.elapsedRealtime() - started}ms")
        }
    }

    /** طول مقطع كل قناة كما رآه المشغّل آخر مرة (مللي ثانية)، صفر إن لم يُعرف. */
    private val segmentPrefs by lazy { context.getSharedPreferences("koratime-live", Context.MODE_PRIVATE) }

    private fun segmentOf(channelId: String): Long = segmentPrefs.getLong(channelId, 0L)

    private fun rememberSegment(channelId: String, segmentMs: Long) {
        if (segmentPrefs.getLong(channelId, 0L) != segmentMs) segmentPrefs.edit().putLong(channelId, segmentMs).apply()
    }

    /** يقرأ قائمة صغيرة كاملةً ويغلقها، فيعود الاتصال للمجمّع بدل أن يُهدم. */
    private fun fetchSmall(url: java.net.URL, channel: Channel): Pair<java.net.URL, String> {
        val conn = url.openConnection() as java.net.HttpURLConnection
        conn.connectTimeout = 4_000
        conn.readTimeout = 4_000
        conn.setRequestProperty("User-Agent", channel.userAgent ?: DEFAULT_USER_AGENT)
        channel.headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
        val body = conn.inputStream.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8_192)
            while (out.size() < 131_072) {
                val read = input.read(buf)
                if (read < 0) break
                out.write(buf, 0, read)
            }
            out.toString("UTF-8")
        }
        return conn.url to body
    }

    private fun warm(channel: Channel): Boolean =
        try {
            val (finalUrl, body) = fetchSmall(java.net.URL(channel.url), channel)
            if (segmentOf(channel.id) == 0L) {
                // القائمة الرئيسية تسرد الجودات: أخفّها هي ما يبدأ به المشغّل،
                // وقائمتها تعطي طول المقطع (وتفتح الاتصال بخادمها أيضاً)
                val media = if (body.contains("#EXT-X-STREAM-INF")) {
                    lightestVariant(body)?.let { fetchSmall(java.net.URL(finalUrl, it), channel).second }
                } else body
                Regex("#EXT-X-TARGETDURATION:(\\d+)").find(media.orEmpty())?.groupValues?.get(1)?.toLongOrNull()
                    ?.takeIf { it in 1..20 }
                    ?.let { rememberSegment(channel.id, it * 1_000) }
            }
            true
        } catch (_: Exception) {
            false
        }

    private fun lightestVariant(master: String): String? {
        val lines = master.lines()
        var best: String? = null
        var bestRate = Long.MAX_VALUE
        lines.forEachIndexed { index, line ->
            if (!line.startsWith("#EXT-X-STREAM-INF")) return@forEachIndexed
            val rate = Regex("BANDWIDTH=(\\d+)").find(line)?.groupValues?.get(1)?.toLongOrNull() ?: Long.MAX_VALUE - 1
            val uri = lines.drop(index + 1).firstOrNull { it.isNotBlank() && !it.startsWith("#") }?.trim() ?: return@forEachIndexed
            if (rate < bestRate) { bestRate = rate; best = uri }
        }
        return best
    }

    private fun parsePlaylist(body: String, source: String): List<Channel> {
        val trimmed = body.trimStart()
        if (trimmed.startsWith("[")) {
            return try {
                ktJson.parseToJsonElement(trimmed).jsonArray.map { element ->
                    val item = element.jsonObject
                    fun field(key: String) = item[key]?.jsonPrimitive?.textOrNull()
                    Channel(
                        name = field("name") ?: AppText.get(R.string.default_channel_name),
                        group = field("group") ?: AppText.get(R.string.my_channels),
                        url = field("url").orEmpty(),
                        logo = field("logo"),
                        note = field("note"),
                        userAgent = field("userAgent"),
                        referer = field("referer")
                    )
                }.filter { it.isPlayable }
            } catch (_: Exception) {
                emptyList()
            }
        }
        val label = source.substringAfterLast('/').substringBefore('?').ifBlank { AppText.get(R.string.my_list) }
        return M3UParser.parse(body, label).filter { it.isPlayable }
    }

    fun invalidate() {
        loaded = false
    }
}

package com.koratime.clips

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color as AndroidColor
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import com.koratime.R
import com.koratime.core.KTDate
import com.koratime.ui.KT
import com.koratime.ui.KTMessage
import com.koratime.ui.openUrl

/**
 * أهداف وملخصات المباريات: مقطع يملأ الشاشة، والسحب للأعلى يجيب اللي بعده،
 * الأحدث أولاً — اليوم ثم أمس ثم قبل أمس.
 *
 * التشغيل بمشغّل يوتيوب الرسمي المضمَّن (iframe) لا بتنزيل الفيديو، فتبقى
 * المقاطع على قنواتها الرسمية بإعلاناتها وحقوقها. المقطع الظاهر وحده يُنشأ له
 * مشغّل؛ البقية صور مصغّرة حتى يصل إليها المستخدم.
 */
@Composable
fun ClipsScreen(model: ClipsViewModel) {
    LaunchedEffect(Unit) { model.loadIfNeeded() }

    val clips = model.clips
    when {
        model.isLoading && clips.isEmpty() -> Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) { CircularProgressIndicator(color = KT.accent) }

        clips.isEmpty() -> KTMessage(
            title = stringResource(R.string.clips_empty),
            message = model.errorMessage,
            actionLabel = stringResource(R.string.retry),
            onAction = { model.reload() }
        )

        else -> {
            val pager = rememberPagerState(initialPage = model.page.coerceIn(0, clips.size - 1)) { clips.size }
            LaunchedEffect(pager.settledPage) { model.page = pager.settledPage }
            // قائمة جديدة بعد التحديث تبدأ من أحدث مقطع
            LaunchedEffect(clips) { if (model.page == 0 && pager.currentPage != 0) pager.scrollToPage(0) }

            Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
                VerticalPager(
                    state = pager,
                    beyondViewportPageCount = 1,
                    key = { clips[it].id },
                    modifier = Modifier.fillMaxSize()
                ) { index ->
                    val clip = clips[index]
                    ClipPage(
                        clip = clip,
                        active = index == pager.settledPage,
                        youtubeOnly = model.youtubeOnly[clip.id] == true,
                        onYoutubeOnly = { model.youtubeOnly[clip.id] = true }
                    )
                }

                IconButton(
                    onClick = { model.reload() },
                    modifier = Modifier.align(Alignment.TopStart).padding(6.dp)
                ) {
                    Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.refresh), tint = Color.White)
                }
            }
        }
    }
}

@Composable
private fun ClipPage(
    clip: Clip,
    active: Boolean,
    youtubeOnly: Boolean,
    onYoutubeOnly: () -> Unit
) {
    val context = LocalContext.current
    var playing by remember(clip.id) { mutableStateOf(false) }
    var paused by remember(clip.id) { mutableStateOf(false) }
    var position by remember(clip.id) { mutableFloatStateOf(0f) }
    var duration by remember(clip.id) { mutableFloatStateOf(0f) }
    var player by remember(clip.id) { mutableStateOf<ClipPlayerView?>(null) }
    val showPlayer = active && !youtubeOnly

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        // المصغّرة تحت المشغّل حتى يبدأ: الطولي يملأ الشاشة، والعرضي يتوسّطها
        AsyncImage(
            model = clip.thumbnail,
            contentDescription = null,
            contentScale = if (clip.vertical) ContentScale.Crop else ContentScale.Fit,
            modifier = Modifier.fillMaxSize().align(Alignment.Center)
        )

        if (showPlayer) {
            AndroidView(
                factory = { ctx ->
                    ClipPlayerView(ctx).also { view ->
                        view.onPlaying = { playing = true; paused = false }
                        view.onPaused = { paused = true }
                        view.onProgress = { current, total -> position = current; duration = total }
                        view.onUnplayable = onYoutubeOnly
                        view.load(clip.id)
                        player = view
                    }
                },
                onRelease = { it.release() },
                modifier = Modifier.fillMaxSize()
            )

            // المشغّل يتوقف إذا خرج المستخدم من التطبيق ويكمل إذا رجع
            val lifecycle = LocalLifecycleOwner.current.lifecycle
            DisposableEffect(lifecycle, player) {
                val observer = LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_PAUSE -> player?.pause()
                        Lifecycle.Event.ON_RESUME -> if (!paused) player?.play()
                        else -> Unit
                    }
                }
                lifecycle.addObserver(observer)
                onDispose { lifecycle.removeObserver(observer) }
            }

            if (!playing) {
                CircularProgressIndicator(color = Color.White, modifier = Modifier.align(Alignment.Center))
            }
        }
        LaunchedEffect(showPlayer) {
            if (!showPlayer) {
                playing = false; paused = false; player = null
                position = 0f; duration = 0f
            }
        }

        // طبقة شفّافة فوق المشغّل: اللمسة توقف وتكمل، والسحب يروح للقائمة
        // لا للمشغّل — لولاها لابتلع المشغّل السحب وعلق المستخدم في المقطع.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { player?.toggle() }
        )

        AnimatedVisibility(
            visible = showPlayer && paused,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.Center)
        ) {
            Box(
                modifier = Modifier.size(72.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(44.dp))
            }
        }

        // صاحب المقطع منع تشغيله خارج يوتيوب: بدل أن نقفز عنه، نعرضه بزرّ يفتحه هناك
        if (youtubeOnly) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.55f))
                    .clickable { openUrl(context, clip.watchUrl) },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Box(
                    modifier = Modifier.size(72.dp).clip(CircleShape).background(Color(0xFFFF0033)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(44.dp))
                }
                Text(
                    stringResource(R.string.clips_open_youtube),
                    color = Color.White,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    modifier = Modifier.padding(top = 12.dp)
                )
                Text(
                    stringResource(R.string.clips_youtube_only),
                    color = Color.White.copy(alpha = 0.75f),
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = 40.dp, vertical = 4.dp)
                )
            }
        }

        // اليوم، القناة، العنوان — أسفل المقطع على تدرّج يجعل النص مقروءاً
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f))))
                .padding(top = 24.dp)
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // شارة اليوم لمقاطع هذا الأسبوع؛ الأقدم يكفيه تاريخه بعد القناة
                    clip.published?.takeIf { System.currentTimeMillis() - it.time < 6L * 24 * 60 * 60 * 1000 }?.let {
                        Text(
                            KTDate.dayLabel(it),
                            color = Color.Black,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(KT.accent)
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                    Text(
                        clip.channel,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    clip.published?.let {
                        Text("· " + KTDate.ago(it), color = Color.White.copy(alpha = 0.7f), fontSize = 12.sp)
                    }
                }
                Text(
                    clip.title,
                    color = Color.White,
                    fontSize = 13.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
                if (!youtubeOnly) {
                    Text(
                        stringResource(R.string.clips_open_youtube),
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color.White.copy(alpha = 0.18f))
                            .clickable { openUrl(context, clip.watchUrl) }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }

            if (showPlayer && duration > 0f) {
                SeekBar(
                    position = position,
                    duration = duration,
                    onSeek = { seconds ->
                        position = seconds
                        player?.seekTo(seconds)
                    }
                )
            } else {
                Box(modifier = Modifier.height(14.dp))
            }
        }
    }
}

/**
 * شريط التقدّم أسفل المقطع: لمسة أو سحب أفقي يقدّم ويرجّع — الملخصات دقائق،
 * ومن يبغى هدفاً بعينه لا يلزم ينتظر. اتجاهه من اليسار لليمين حتى بالعربية،
 * مثل شريط يوتيوب.
 */
@Composable
private fun SeekBar(position: Float, duration: Float, onSeek: (Float) -> Unit) {
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    val fraction = dragFraction ?: (position / duration).coerceIn(0f, 1f)

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .pointerInput(duration) {
                    detectTapGestures { offset ->
                        onSeek((offset.x / size.width).coerceIn(0f, 1f) * duration)
                    }
                }
                .pointerInput(duration) {
                    detectHorizontalDragGestures(
                        onDragStart = { offset -> dragFraction = (offset.x / size.width).coerceIn(0f, 1f) },
                        onDragEnd = {
                            dragFraction?.let { onSeek(it * duration) }
                            dragFraction = null
                        },
                        onDragCancel = { dragFraction = null },
                        onHorizontalDrag = { change, _ ->
                            change.consume()
                            dragFraction = (change.position.x / size.width).coerceIn(0f, 1f)
                        }
                    )
                },
            contentAlignment = Alignment.CenterStart
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(if (dragFraction != null) 5.dp else 3.dp)
                    .background(Color.White.copy(alpha = 0.25f))
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .height(if (dragFraction != null) 5.dp else 3.dp)
                    .background(KT.accent)
            )
        }
    }
}

/**
 * مشغّل يوتيوب الرسمي داخل WebView عبر واجهة iframe.
 *
 * الصفحة تُحمَّل بعنوان أساس https://com.koratime ويُرسل نفس العنوان لليوتيوب
 * كـ origin: يوتيوب صار يرفض التضمين بلا مصدر معروف (خطأ ١٥٢/١٥٣)، ويرفض أن
 * يكون المصدر youtube.com نفسه.
 */
@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
class ClipPlayerView(context: Context) : WebView(context) {

    var onPlaying: () -> Unit = {}
    var onPaused: () -> Unit = {}
    var onProgress: (Float, Float) -> Unit = { _, _ -> }
    var onUnplayable: () -> Unit = {}

    private val main = Handler(Looper.getMainLooper())

    init {
        // خلفية معتمة: الشفافة تُبطئ رسم الفيديو على بعض الأجهزة فيتقطّع
        setBackgroundColor(AndroidColor.BLACK)
        settings.javaScriptEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.domStorageEnabled = true
        webChromeClient = WebChromeClient()
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        addJavascriptInterface(Bridge(), "KT")
    }

    fun load(videoId: String) {
        loadDataWithBaseURL(ORIGIN, html(videoId), "text/html", "utf-8", null)
    }

    fun play() = evaluateJavascript("player && player.playVideo && player.playVideo()", null)
    fun pause() = evaluateJavascript("player && player.pauseVideo && player.pauseVideo()", null)
    fun toggle() = evaluateJavascript("toggle()", null)
    fun seekTo(seconds: Float) =
        evaluateJavascript("player && player.seekTo && player.seekTo($seconds, true)", null)

    fun release() {
        main.removeCallbacksAndMessages(null)
        stopLoading()
        loadUrl("about:blank")
        removeJavascriptInterface("KT")
        destroy()
    }

    inner class Bridge {
        @JavascriptInterface
        fun state(value: Int) {
            main.post {
                when (value) {
                    1 -> onPlaying()   // يعمل
                    2 -> onPaused()    // موقوف
                }
            }
        }

        @JavascriptInterface
        fun progress(current: Double, total: Double) {
            main.post { onProgress(current.toFloat(), total.toFloat()) }
        }

        @JavascriptInterface
        fun error(code: Int) {
            // ٢ معرّف خاطئ، ١٠٠ محذوف، ١٠١/١٥٠ التضمين ممنوع، ٥ مشكلة HTML5
            main.post { onUnplayable() }
        }
    }

    private companion object {
        const val ORIGIN = "https://com.koratime"

        fun html(id: String) = """
            <!DOCTYPE html>
            <html><head>
            <meta name="viewport" content="width=device-width, initial-scale=1, user-scalable=no">
            <style>
              html, body { margin: 0; padding: 0; background: #000; height: 100%; overflow: hidden; }
              #player { position: absolute; top: 0; left: 0; width: 100%; height: 100%; }
            </style>
            </head><body>
            <div id="player"></div>
            <script src="https://www.youtube.com/iframe_api"></script>
            <script>
              var player;
              function onYouTubeIframeAPIReady() {
                player = new YT.Player('player', {
                  width: '100%', height: '100%', videoId: '$id',
                  playerVars: {
                    autoplay: 1, playsinline: 1, controls: 0, rel: 0, fs: 0,
                    iv_load_policy: 3, disablekb: 1, loop: 1, playlist: '$id',
                    origin: '$ORIGIN'
                  },
                  events: {
                    onReady: function (e) {
                      e.target.playVideo();
                      setInterval(function () {
                        if (player.getDuration) KT.progress(player.getCurrentTime() || 0, player.getDuration() || 0);
                      }, 500);
                    },
                    onStateChange: function (e) { KT.state(e.data); },
                    onError: function (e) { KT.error(e.data); }
                  }
                });
              }
              function toggle() {
                if (!player || !player.getPlayerState) return;
                if (player.getPlayerState() === 1) player.pauseVideo(); else player.playVideo();
              }
            </script>
            </body></html>
        """.trimIndent()
    }
}

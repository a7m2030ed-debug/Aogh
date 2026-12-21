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
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
import kotlinx.coroutines.launch

/**
 * مقاطع الكورة القصيرة: مقطع يملأ الشاشة، والسحب للأعلى يجيب اللي بعده.
 *
 * التشغيل بمشغّل يوتيوب الرسمي المضمَّن (iframe) لا بتنزيل الفيديو، فتبقى
 * المقاطع على قنواتها الرسمية بإعلاناتها وحقوقها. المقطع الظاهر وحده يُنشأ له
 * مشغّل؛ البقية صور مصغّرة حتى يصل إليها المستخدم.
 */
@OptIn(ExperimentalFoundationApi::class)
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
            val scope = rememberCoroutineScope()
            LaunchedEffect(pager.settledPage) { model.page = pager.settledPage }

            Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
                VerticalPager(
                    state = pager,
                    beyondViewportPageCount = 1,
                    key = { clips[it].id },
                    modifier = Modifier.fillMaxSize()
                ) { index ->
                    ClipPage(
                        clip = clips[index],
                        active = index == pager.settledPage,
                        onUnplayable = {
                            // مقطع منع صاحبه تضمينه أو حُذف: ننتقل للّي بعده
                            if (index == pager.settledPage && index + 1 < clips.size) {
                                scope.launch { pager.animateScrollToPage(index + 1) }
                            }
                        }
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
private fun ClipPage(clip: Clip, active: Boolean, onUnplayable: () -> Unit) {
    val context = LocalContext.current
    var playing by remember(clip.id) { mutableStateOf(false) }
    var paused by remember(clip.id) { mutableStateOf(false) }
    var player by remember(clip.id) { mutableStateOf<ClipPlayerView?>(null) }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        // المصغّرة تبقى تحت المشغّل حتى يبدأ، فلا تومض الشاشة سوداء
        AsyncImage(
            model = clip.thumbnail,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize()
        )

        if (active) {
            AndroidView(
                factory = { ctx ->
                    ClipPlayerView(ctx).also { view ->
                        view.onPlaying = { playing = true; paused = false }
                        view.onPaused = { paused = true }
                        view.onUnplayable = onUnplayable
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
        }
        LaunchedEffect(active) {
            if (!active) { playing = false; paused = false; player = null }
        }

        if (active && !playing) {
            CircularProgressIndicator(color = Color.White, modifier = Modifier.align(Alignment.Center))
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
            visible = active && paused,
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

        // العنوان والقناة أسفل المقطع على تدرّج يجعل النص مقروءاً
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.8f))))
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
    var onUnplayable: () -> Unit = {}

    private val main = Handler(Looper.getMainLooper())

    init {
        setBackgroundColor(AndroidColor.TRANSPARENT)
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

    fun play() = evaluateJavascript("player && player.playVideo()", null)
    fun pause() = evaluateJavascript("player && player.pauseVideo()", null)
    fun toggle() = evaluateJavascript("toggle()", null)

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
              html, body { margin: 0; padding: 0; background: transparent; height: 100%; overflow: hidden; }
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
                    onReady: function (e) { e.target.playVideo(); },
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

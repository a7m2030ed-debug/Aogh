package com.koratime.clips

import androidx.compose.ui.zIndex
import com.koratime.core.Perf
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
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
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import coil.compose.AsyncImage
import com.koratime.R
import com.koratime.core.KTDate
import com.koratime.ui.KT
import com.koratime.ui.KTMessage
import com.koratime.ui.openUrl

/**
 * أهداف ولقاءات قصيرة من قنوات عربية: مقطع يملأ الشاشة، والسحب للأعلى يجيب
 * اللي بعده، الأحدث أولاً — اليوم ثم أمس ثم قبل أمس.
 *
 * مشغّل واحد للتبويب كله يبدّل الفيديو فقط. النسخة الأولى كانت تنشئ مشغّلاً
 * جديداً لكل مقطع، فيعيد يوتيوب تحميل مشغّله كاملاً مع كل سحبة — وهذا كان
 * يبطّئ البداية ويقطّع. أثناء السحب يختفي المشغّل وتظهر المصغّرات تتحرّك،
 * وحين تستقرّ الصفحة يرجع فوقها بالمقطع الجديد.
 */
@Composable
fun ClipsScreen(model: ClipsViewModel) {
    // المشغّل يبدأ تحميل يوتيوب الآن، والقائمة ما زالت تُجلب
    val context = LocalContext.current
    LaunchedEffect(Unit) { model.loadIfNeeded(context.applicationContext) }
    val players = remember(model) { model.players(context) }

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

        else -> ClipsFeed(model, clips, players)
    }
}

/** علامة التشغيل التي يرسمها يوتيوب مع بدء المقطع تتلاشى في ربع ثانية تقريباً. */
private const val REVEAL_DELAY_MS = 350L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ClipsFeed(model: ClipsViewModel, clips: List<Clip>, players: List<ClipPlayerView>) {
    val context = LocalContext.current
    // الظاهر الآن؛ يُقرأ عند التنفيذ لا عند الإنشاء، فالتبديل بين المشغّلين لا يترك أوامر للقديم
    fun activePlayer() = players[model.active]
    val pager = rememberPagerState(initialPage = model.page.coerceIn(0, clips.size - 1)) { clips.size }
    LaunchedEffect(pager.settledPage) { model.page = pager.settledPage }
    // قائمة جديدة بعد التحديث تبدأ من أحدث مقطع
    LaunchedEffect(clips) { if (model.page == 0 && pager.currentPage != 0) pager.scrollToPage(0) }
    // سحب للأسفل على أول مقطع جاب جديداً: يبدأ من أحدثه
    LaunchedEffect(model.toTop) { if (model.toTop > 0) pager.scrollToPage(0) }

    val current = clips.getOrNull(pager.settledPage)
    val scrolling = pager.isScrollInProgress
    val youtubeOnly = current != null && model.youtubeOnly[current.id] == true
    val stalled = current != null && model.stalled[current.id] == true

    var playing by remember { mutableStateOf(false) }
    // المقطع الذي بدأت صورته فعلاً — يمنع وميض آخر إطار من المقطع السابق
    var playingFor by remember { mutableStateOf<String?>(null) }
    // المقطع الذي ظهرت صورته: بعد بدئه بلحظة، فلا تظهر علامة التشغيل التي
    // يرسمها يوتيوب فوق الفيديو أوّل ما يبدأ ثم تتلاشى
    var revealedFor by remember { mutableStateOf<String?>(null) }
    val revealScope = rememberCoroutineScope()
    var paused by remember { mutableStateOf(false) }
    var position by remember { mutableFloatStateOf(0f) }
    var duration by remember { mutableFloatStateOf(0f) }

    val currentId by rememberUpdatedState(current?.id)
    // يُسمح بالتشغيل: مقطع ظاهر يعمل هنا، ولم يوقفه المستخدم بلمسة
    val canPlay by rememberUpdatedState(current != null && !youtubeOnly && !stalled && !paused)
    var requestedAt by remember { mutableStateOf(0L) }
    DisposableEffect(players) {
        players.forEach { player ->
            player.onPlaying = {
                if (player === activePlayer()) {
                    if (!playing && requestedAt > 0) Perf.log("clip playing ${System.currentTimeMillis() - requestedAt}ms")
                    playing = true; paused = false
                    val id = if (ClipsDebug.testVideo != null) currentId else player.currentVideo
                    playingFor = id
                    if (player.hidesYoutubeSigns) revealedFor = id
                    else if (revealedFor != id) revealScope.launch {
                        delay(REVEAL_DELAY_MS)
                        if (playing && playingFor == id) revealedFor = id
                    }
                }
            }
            player.onProgress = { now, total ->
                if (player === activePlayer()) {
                    position = now; duration = total
                    // احتياط: طول عرفه المشغّل بعد البدء
                    val id = player.currentVideo
                    if (total > ClipSources.MAX_SECONDS && id != null && ClipsDebug.testVideo == null) model.markLong(id)
                }
            }
            // المجهِّز أيضاً: مقطع ممنوع أو طويل يُعرف قبل الوصول إليه
            player.onUnplayable = { id -> model.youtubeOnly[id] = true }
            player.onTooLong = { id -> model.markLong(id) }
        }
        // الخروج من التبويب يوقف المقطع ويُبقي المشغّلين جاهزين للرجوع
        onDispose {
            players.forEach { player ->
                player.pause()
                player.onPlaying = {}
                player.onProgress = { _, _ -> }; player.onUnplayable = {}; player.onTooLong = {}
            }
        }
    }

    // صفحة جديدة استقرّت: يبدّل المشغّل الفيديو بدل أن يُعاد إنشاؤه
    LaunchedEffect(current?.id, youtubeOnly, stalled) {
        playing = false; paused = false; position = 0f; duration = 0f
        revealedFor = null
        requestedAt = System.currentTimeMillis()
        val id = current?.id
        val test = ClipsDebug.testVideo
        val standby = players[1 - model.active]
        when {
            test != null -> activePlayer().loadTestVideo(test)
            id != null && !youtubeOnly && !stalled && standby.currentVideo == id -> {
                // جهّزه المشغّل الآخر: يصير هو الظاهر ويبدأ من مخزونه فوراً
                Perf.log("clip ready in standby $id")
                val previous = activePlayer()
                model.active = 1 - model.active
                previous.pause()
                standby.loadVideo(id)
            }
            id != null && !youtubeOnly && !stalled -> activePlayer().loadVideo(id)
            else -> activePlayer().stopVideo()
        }
    }

    // المقطع التالي يُجهَّز في المشغّل الآخر بعد أن يبدأ الظاهر فعلاً، فلا يزاحمه على الشبكة
    val next = clips.getOrNull(pager.settledPage + 1)
    LaunchedEffect(next?.id, playingFor) {
        val id = next?.id ?: return@LaunchedEffect
        if (ClipsDebug.testVideo != null || playingFor == null || playingFor != current?.id) return@LaunchedEffect
        if (model.youtubeOnly[id] == true || model.stalled[id] == true) return@LaunchedEffect
        delay(500)
        players[1 - model.active].prepare(id)
    }

    // مقطع علِق في التحميل: محاولة ثانية بعد ١٥ ثانية، وبعد ١٥ أخرى بطاقة
    // «أعد المحاولة» بدل دائرة تحميل لا تنتهي. الوقت يُحسب والتطبيق ظاهر فقط.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(current?.id, youtubeOnly, stalled) {
        val id = current?.id ?: return@LaunchedEffect
        if (youtubeOnly || stalled || ClipsDebug.testVideo != null) return@LaunchedEffect
        var waited = 0
        var retried = false
        while (true) {
            delay(1000)
            if (playing) return@LaunchedEffect
            // أوقفه المستخدم قبل أن يبدأ، أو التطبيق في الخلفية: لا يُحسب الوقت
            if (paused || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) continue
            if (++waited < 15) continue
            if (!retried) {
                retried = true
                waited = 0
                activePlayer().reload(id)
            } else {
                model.stalled[id] = true
                return@LaunchedEffect
            }
        }
    }

    // السحب يوقف المقطع؛ إن رجع المستخدم لنفس الصفحة يكمل من حيث وقف
    LaunchedEffect(scrolling) {
        if (scrolling) activePlayer().pause()
        else if (canPlay) activePlayer().play()
    }

    // ما دام التبويب ظاهراً: الجديد يُضاف بعد المقطع الحالي كل دقيقتين بلا مقاطعة
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                delay(ClipsViewModel.AUTO_REFRESH_MS)
                model.refreshNew(manual = false)
            }
        }
    }

    // المشغّل يتوقف إذا خرج المستخدم من التطبيق ويكمل إذا رجع
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> activePlayer().pause()
                Lifecycle.Event.ON_RESUME -> if (canPlay) activePlayer().play()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    val showVideo = current != null && !youtubeOnly && !stalled && !scrolling

    // السحب للأسفل على أول مقطع يجلب الجديد (كما في تيك توك)
    PullToRefreshBox(
        isRefreshing = model.refreshing,
        onRefresh = { model.refreshNew(manual = true) },
        modifier = Modifier.fillMaxSize()
    ) {
    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        // المشغّل الوحيد تحت القائمة لا فوقها: الصفحة المستقرّة تصير شفّافة
        // حين تبدأ الصورة فيظهر من خلالها، واللمس كله يبقى للقائمة — فوقها
        // كان يبتلع السحب ولا ينتقل المستخدم للمقطع التالي.
        //
        // طبقة رسم خاصة بالمشغّل: كل إطار فيديو يعيد رسم هذه الطبقة وحدها، لا
        // الشاشة كلها بصورها ونصوصها — وهذا كان يثقل التبويب ويبطّئه.
        //
        // المشغّل المجهِّز تحت الظاهر دائماً ومرئي (فلا يتباطأ تحميله)، ولا يُرى:
        // الظاهر فوقه بخلفية معتمة، ووقت السحب تغطّي المصغّراتُ المعتمة الشاشة.
        players.forEachIndexed { index, player ->
            val isActive = index == model.active
            AndroidView(
                factory = {
                    // المشغّل نفسه يرجع مع كل فتح للتبويب: يُفصل عن أبيه القديم أولاً
                    (player.parent as? ViewGroup)?.removeView(player)
                    player
                },
                update = { it.visibility = if (!isActive || showVideo) View.VISIBLE else View.INVISIBLE },
                // الاثنان تحت القائمة (zIndex سالب): المرتّب فوقها يُلمس أولاً، فكان
                // الظاهر بـ 1 فوق القائمة يبتلع السحب فلا يُرى إلا مقطع واحد
                modifier = Modifier.fillMaxSize().zIndex(if (isActive) -1f else -2f).graphicsLayer { }
            )
        }

        VerticalPager(
            state = pager,
            beyondViewportPageCount = 1,
            key = { clips[it].id },
            modifier = Modifier.fillMaxSize()
        ) { index ->
            val clip = clips[index]
            val isCurrent = index == pager.settledPage && !scrolling
            val clipYoutubeOnly = model.youtubeOnly[clip.id] == true
            val clipStalled = model.stalled[clip.id] == true
            val live = isCurrent && showVideo

            Box(modifier = Modifier.fillMaxSize()) {
                // المصغّرة تغطّي المشغّل حتى تبدأ الصورة فعلاً، فلا يظهر سواد
                // ولا آخر إطار من المقطع السابق
                val showing = (live && playing && playingFor == clip.id && revealedFor == clip.id) || (live && ClipsDebug.reveal)
                if (!showing) ClipThumbnail(clip)
                if (live && !showing) {
                    CircularProgressIndicator(color = Color.White, modifier = Modifier.align(Alignment.Center))
                }

                // اللمسة توقف وتكمل؛ السحب يبقى للقائمة
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            // «موقوف» نيّة المستخدم وحده: إيقاف السحب والخروج لا يُحسب
                            if (live) {
                                paused = !paused
                                if (paused) activePlayer().pause() else activePlayer().play()
                            }
                        }
                )

                if (live && paused) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .size(72.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.45f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(44.dp))
                    }
                }

                if (clipYoutubeOnly) {
                    YoutubeOnlyCard(
                        message = stringResource(R.string.clips_youtube_only),
                        onOpen = { openUrl(context, clip.watchUrl) }
                    )
                } else if (clipStalled) {
                    YoutubeOnlyCard(
                        message = stringResource(R.string.clips_stalled),
                        onOpen = { openUrl(context, clip.watchUrl) },
                        onRetry = { model.stalled.remove(clip.id) }
                    )
                }

                Column(modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                    ClipCaption(clip, showOpenButton = !clipYoutubeOnly && !clipStalled)
                    if (live && duration > 0f) {
                        SeekBar(
                            position = position,
                            duration = duration,
                            paused = paused,
                            onTogglePause = {
                                paused = !paused
                                if (paused) activePlayer().pause() else activePlayer().play()
                            },
                            onSeek = { seconds ->
                                position = seconds
                                activePlayer().seekTo(seconds)
                            }
                        )
                    } else {
                        Box(modifier = Modifier.fillMaxWidth().height(14.dp).background(Color.Black.copy(alpha = 0.85f)))
                    }
                }
            }
        }

        IconButton(
            onClick = { model.refreshNew(manual = true) },
            modifier = Modifier.align(Alignment.TopStart).padding(6.dp)
        ) {
            Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.refresh), tint = Color.White)
        }
    }
    }
}

/** الطولي يملأ الشاشة، والعرضي يتوسّطها. */
@Composable
private fun ClipThumbnail(clip: Clip) {
    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        AsyncImage(
            model = clip.thumbnail,
            contentDescription = null,
            contentScale = if (clip.vertical) ContentScale.Crop else ContentScale.Fit,
            modifier = Modifier.fillMaxSize()
        )
    }
}

/**
 * مقطع لا يعمل داخل التطبيق: صاحبه منع تشغيله خارج يوتيوب، أو علِق في التحميل.
 * بدل أن نقفز عنه نعرضه بزرّ يفتحه في يوتيوب، ومع العالق زرّ «أعد المحاولة».
 */
@Composable
private fun YoutubeOnlyCard(message: String, onOpen: () -> Unit, onRetry: (() -> Unit)? = null) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.55f))
            .clickable(onClick = onOpen),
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
            message,
            color = Color.White.copy(alpha = 0.75f),
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 40.dp, vertical = 4.dp)
        )
        if (onRetry != null) {
            Row(
                modifier = Modifier
                    .padding(top = 14.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.18f))
                    .clickable(onClick = onRetry)
                    .padding(horizontal = 18.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(Icons.Filled.Refresh, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                Text(stringResource(R.string.retry), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            }
        }
    }
}

/** اليوم، القناة، العنوان — أسفل المقطع على تدرّج يجعل النص مقروءاً. */
@Composable
private fun ClipCaption(clip: Clip, showOpenButton: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.85f))))
            .padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 6.dp),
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
        if (showOpenButton) {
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
 * شريط التقدّم أسفل المقطع: لمسة أو سحب أفقي يقدّم ويرجّع — الملخصات دقائق،
 * ومن يبغى هدفاً بعينه لا يلزم ينتظر. اتجاهه من اليسار لليمين حتى بالعربية،
 * مثل شريط يوتيوب.
 */
@Composable
private fun SeekBar(
    position: Float,
    duration: Float,
    paused: Boolean,
    onTogglePause: () -> Unit,
    onSeek: (Float) -> Unit
) {
    var dragFraction by remember { mutableStateOf<Float?>(null) }
    val fraction = dragFraction ?: (position / duration).coerceIn(0f, 1f)

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
      Row(
        modifier = Modifier.fillMaxWidth().background(Color.Black.copy(alpha = 0.85f)),
        verticalAlignment = Alignment.CenterVertically
      ) {
        // زرّ صغير في الشريط بدل علامة كبيرة فوق المقطع
        Box(
            modifier = Modifier
                .size(width = 40.dp, height = 28.dp)
                .clickable(onClick = onTogglePause),
            contentAlignment = Alignment.Center
        ) {
            if (paused) {
                Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    repeat(2) {
                        Box(Modifier.size(width = 3.dp, height = 12.dp).clip(RoundedCornerShape(1.dp)).background(Color.White))
                    }
                }
            }
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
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
}

/**
 * مشغّل يوتيوب الرسمي داخل WebView عبر واجهة iframe — واحد للتبويب كله.
 *
 * الصفحة تُحمَّل بعنوان أساس https://com.koratime ويُرسل نفس العنوان لليوتيوب
 * كـ origin: يوتيوب صار يرفض التضمين بلا مصدر معروف (خطأ ١٥٢/١٥٣)، ويرفض أن
 * يكون المصدر youtube.com نفسه.
 */
@SuppressLint("SetJavaScriptEnabled", "ViewConstructor")
class ClipPlayerView(context: Context) : WebView(context) {
    /** هل تُخفى علامات يوتيوب داخل المشغّل نفسه (يتطلب WebView حديثاً)؟ */
    var hidesYoutubeSigns = false
        private set

    var onPlaying: () -> Unit = {}
    var onProgress: (Float, Float) -> Unit = { _, _ -> }
    var onUnplayable: (String) -> Unit = {}
    /** المقطع أطول من الحد: يُعرف طوله لحظة بدء تحميله، فيُتخطّى قبل أن يظهر. */
    var onTooLong: (String) -> Unit = {}

    /** الفيديو المطلوب الآن؛ الخطأ يخصّه هو. يقرؤه خيط الصفحة أيضاً. */
    @Volatile
    private var videoId: String? = null

    /** المقطع يُجهَّز لا يُعرض: يُحمَّل بلا صوت ويقف عند أوّله. يقرؤه خيط الصفحة أيضاً. */
    @Volatile
    private var preparing = false
    private var released = false
    private val main = Handler(Looper.getMainLooper())

    /** مقاطع رفضها يوتيوب مرة؛ الرفض الثاني يحسم أنها لا تعمل هنا. خيط الواجهة فقط. */
    private val refusedOnce = HashSet<String>()

    init {
        // خلفية معتمة: الشفافة تُبطئ رسم الفيديو على بعض الأجهزة فيتقطّع
        setBackgroundColor(AndroidColor.BLACK)
        settings.javaScriptEnabled = true
        settings.mediaPlaybackRequiresUserGesture = false
        settings.domStorageEnabled = true
        webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(message: android.webkit.ConsoleMessage): Boolean {
                if (message.message().startsWith("KTyt")) Log.d(TAG, message.message())
                return super.onConsoleMessage(message)
            }
            // بدونها يرسم WebView زرّ تشغيل رمادياً فوق الفيديو قبل أول إطار
            override fun getDefaultVideoPoster(): Bitmap =
                Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        }
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        addJavascriptInterface(Bridge(), "KT")
        // علامة التشغيل الكبيرة في وسط المقطع، وومضة التشغيل والإيقاف، وطبقة
        // الإيقاف يرسمها مشغّل يوتيوب داخل إطاره هو؛ تُخفى بقاعدة تُحقن فيه
        // قبل أن يُرسم (صفحتنا لا تصل لإطار يوتيوب بغير هذا)
        hidesYoutubeSigns = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT) &&
            runCatching {
                WebViewCompat.addDocumentStartJavaScript(this, HIDE_SIGNS_JS, YOUTUBE_ORIGINS)
            }.isSuccess
        // صفحة المشغّل تُحمَّل مرة واحدة؛ الفيديوهات تتبدّل داخلها
        loadDataWithBaseURL(ORIGIN, HTML, "text/html", "utf-8", null)
    }

    val currentVideo: String? get() = videoId

    fun loadVideo(id: String) {
        preparing = false
        if (released || id == videoId) {
            play()
            return
        }
        videoId = id
        Log.d(TAG, "load $id")
        // قد تُطلب قبل أن تجهز الصفحة: حينها يسحب المشغّل المعرّف بنفسه
        // عند جاهزيته (KT.pendingId) بدل أن يضيع الطلب
        evaluateJavascript("window.loadClip && loadClip('$id')", null)
    }

    /** يعيد طلب المقطع من أوّله وإن كان هو نفسه المطلوب (علِق في التحميل). */
    fun reload(id: String) {
        if (released) return
        preparing = false
        videoId = id
        Log.d(TAG, "reload $id")
        evaluateJavascript("window.loadClip && loadClip('$id')", null)
    }

    /** يجهّز المقطع التالي في الخلفية: بلا صوت، ويقف عند أوّله حتى يُطلب. */
    fun prepare(id: String) {
        if (released || id == videoId) return
        videoId = id
        preparing = true
        Log.d(TAG, "prepare $id")
        evaluateJavascript("window.prepareClip && prepareClip('$id')", null)
    }

    /** إعادة الطلب بنفس الحال: المجهَّز يبقى صامتاً موقوفاً. */
    private fun retryScript(id: String) =
        if (preparing) "window.prepareClip && prepareClip('$id')" else "window.loadClip && loadClip('$id')"

    /** فحص المحاكي: فيديو MP4 عادي في نفس المشغّل، بلا يوتيوب. */
    fun loadTestVideo(url: String) {
        Log.d(TAG, "test video $url")
        videoId = null
        val page = """
            <html><body style="margin:0;background:#000">
            <video src="$url" autoplay muted loop playsinline
              style="position:fixed;top:0;left:0;width:100%;height:100%;object-fit:contain"></video>
            <script>
              var v = document.querySelector('video');
              v.addEventListener('playing', function () { KT.state(1); });
              v.addEventListener('error', function () {
                KT.log('video error ' + (v.error ? v.error.code + ' ' + v.error.message : '?'));
                KT.error(-1);
              });
              setInterval(function () {
                KT.progress(v.currentTime || 0, v.duration || 0);
                var q = v.getVideoPlaybackQuality ? v.getVideoPlaybackQuality() : null;
                if (q) KT.log('frames ' + q.totalVideoFrames + ' dropped ' + q.droppedVideoFrames +
                  ' size ' + v.videoWidth + 'x' + v.videoHeight + ' paused ' + v.paused);
              }, 1000);
            </script>
            </body></html>
        """.trimIndent()
        loadDataWithBaseURL(ORIGIN, page, "text/html", "utf-8", null)
    }

    fun stopVideo() {
        videoId = null
        preparing = false
        if (!released) evaluateJavascript("window.stopClip && stopClip()", null)
    }

    fun play() {
        if (!released) evaluateJavascript("window.playClip && playClip()", null)
    }

    /** يوقف المقطع، ويمنعه أن يبدأ وحده إن كان ما زال يُحمَّل. */
    fun pause() {
        if (!released) evaluateJavascript("window.pauseClip && pauseClip()", null)
    }

    fun seekTo(seconds: Float) {
        if (!released) evaluateJavascript("window.player && player.seekTo && player.seekTo($seconds, true)", null)
    }

    fun release() {
        if (released) return
        released = true
        main.removeCallbacksAndMessages(null)
        stopLoading()
        loadUrl("about:blank")
        removeJavascriptInterface("KT")
        destroy()
    }

    inner class Bridge {
        @JavascriptInterface
        fun state(value: Int) {
            Log.d(TAG, "state $value ($videoId)")
            main.post {
                if (value == 1) onPlaying()   // يعمل
            }
        }

        @JavascriptInterface
        fun progress(current: Double, total: Double) {
            if (ClipsDebug.testVideo != null) Log.d(TAG, "progress $current / $total")
            main.post { onProgress(current.toFloat(), total.toFloat()) }
        }

        @JavascriptInterface
        fun tooLong(seconds: Double) {
            val id = videoId ?: return
            Log.d(TAG, "too long ${seconds.toInt()}s ($id)")
            Perf.log("clip too long ${seconds.toInt()}s $id")
            main.post { onTooLong(id) }
        }

        /** سجلّ فحص المحاكي فقط. */
        @JavascriptInterface
        fun log(message: String) {
            if (ClipsDebug.testVideo != null) Log.d(TAG, message)
        }

        /** المقطع الذي طُلب قبل جاهزية المشغّل. */
        @JavascriptInterface
        fun pendingId(): String = videoId.orEmpty()

        /** وهل طُلب للتجهيز (بلا صوت وموقوفاً) لا للعرض. */
        @JavascriptInterface
        fun pendingPrepare(): Boolean = preparing

        @JavascriptInterface
        fun error(code: Int) {
            Log.d(TAG, "error $code ($videoId)")
            val id = videoId ?: return
            when (code) {
                // ١٠٠ محذوف
                100 -> main.post { onUnplayable(id) }
                // ١٠١/١٥٠ صاحبه منع تشغيله خارج يوتيوب — ويرجعها يوتيوب أحياناً
                // لتعثّر عابر في الشبكة، فنعيد المحاولة مرة قبل الحكم على المقطع
                101, 150 -> main.post {
                    if (released || videoId != id) return@post
                    if (refusedOnce.add(id)) {
                        main.postDelayed({
                            if (!released && videoId == id) evaluateJavascript(retryScript(id), null)
                        }, 1200)
                    } else {
                        onUnplayable(id)
                    }
                }
                // ٥ تعثّر المشغّل نفسه: محاولة ثانية
                5 -> main.postDelayed({
                    if (!released && videoId == id) evaluateJavascript(retryScript(id), null)
                }, 800)
                // ٢ وغيره: لا نحكم على المقطع
                else -> Unit
            }
        }
    }

    private companion object {
        const val TAG = "KTClips"
        const val ORIGIN = "https://com.koratime"

        val YOUTUBE_ORIGINS = setOf("https://www.youtube.com", "https://www.youtube-nocookie.com")

        /**
         * كل ما يرسمه مشغّل يوتيوب فوق الفيديو يُخفى: زرّ الإيقاف (الشرطتان) الذي
         * يظهر ثواني مع بدء المقطع، وعلامة التشغيل وومضتها وطبقة الإيقاف والعنوان.
         * يبقى الفيديو نفسه والإعلانات كما هي. التحكّم من شريط التطبيق أسفل المقطع.
         */
        val HIDE_SIGNS_JS = """
            (function () {
              var css =
                '.html5-video-player > :not(.html5-video-container):not(.ytp-ad-module):not(.video-ads),' +
                ' .ytp-large-play-button, .ytp-bezel, .ytp-bezel-text-wrapper, .ytp-pause-overlay,' +
                ' .ytp-cued-thumbnail-overlay, .ytp-doubletap-ui-legacy, .ytp-overlay-icon, .ytp-chrome-top,' +
                ' .ytp-chrome-bottom, .ytp-gradient-top, .ytp-gradient-bottom, .ytp-spinner, .ytmCuedOverlayHost' +
                ' { opacity: 0 !important; visibility: hidden !important; pointer-events: none !important; }';
              function add() {
                var style = document.createElement('style');
                style.textContent = css;
                (document.head || document.documentElement).appendChild(style);
              }
              if (document.documentElement) add(); else document.addEventListener('DOMContentLoaded', add);
              // للفحص: ما الذي داخل المشغّل فعلاً (يظهر في سجلّ التطبيق مرة واحدة)
              setTimeout(function () {
                var p = document.querySelector('.html5-video-player');
                var kids = p ? Array.prototype.map.call(p.children, function (c) { return c.className.split(' ')[0]; }).join(',') : 'none';
                console.log('KTyt css ' + location.host + ' player=' + (p ? p.className.split(' ').slice(0, 4).join('.') : 'none') + ' kids=' + kids);
              }, 6000);
            })();
        """.trimIndent()

        val HTML = """
            <!DOCTYPE html>
            <html><head>
            <meta name="viewport" content="width=device-width, initial-scale=1, user-scalable=no">
            <link rel="preconnect" href="https://www.youtube.com">
            <link rel="preconnect" href="https://i.ytimg.com">
            <style>
              html, body { margin: 0; padding: 0; background: #000; height: 100%; width: 100%; overflow: hidden; position: fixed; }
              /* شريط يوتيوب العلوي (العنوان والقناة) وعلامته السفلية خارج الشاشة:
                 الفيديو في الوسط والزيادة فوقه وتحته من الحواف السوداء */
              #player { position: absolute; top: -64px; left: 0; width: 100%; height: calc(100% + 128px); }
            </style>
            </head><body>
            <div id="player"></div>
            <script src="https://www.youtube.com/iframe_api"></script>
            <script>
              var player, ready = false, hold = false;
              function onYouTubeIframeAPIReady() {
                player = new YT.Player('player', {
                  width: '100%', height: '100%',
                  playerVars: {
                    autoplay: 1, playsinline: 1, controls: 0, rel: 0, fs: 0,
                    iv_load_policy: 3, disablekb: 1, origin: '$ORIGIN'
                  },
                  events: {
                    onReady: function () {
                      ready = true;
                      var id = KT.pendingId();
                      if (id) {
                        if (KT.pendingPrepare()) { hold = true; player.mute(); }
                        player.loadVideoById(id);
                      }
                      setInterval(function () {
                        if (player.getPlayerState && player.getPlayerState() === 1) {
                          KT.progress(player.getCurrentTime() || 0, player.getDuration() || 0);
                        }
                      }, 500);
                    },
                    onStateChange: function (e) {
                      // طوله يُعرف مع بدء التحميل: الأطول من الحد يتوقف قبل أن يظهر
                      if ((e.data === 1 || e.data === 3) && tooLong()) return;
                      // أوقفه التطبيق وهو يُحمَّل (سحب أو خروج من التبويب): لا يبدأ وحده
                      if (hold && e.data === 1) { player.pauseVideo(); return; }
                      KT.state(e.data);
                      // انتهى المقطع: يعيد من أوّله مثل تيك توك
                      if (e.data === 0) { player.seekTo(0, true); player.playVideo(); }
                    },
                    onError: function (e) { KT.error(e.data); }
                  }
                });
              }
              function tooLong() {
                var d = player.getDuration ? player.getDuration() : 0;
                if (d > ${ClipSources.MAX_SECONDS}) {
                  hold = true;
                  player.pauseVideo();
                  KT.tooLong(d);
                  return true;
                }
                return false;
              }
              function loadClip(id) {
                hold = false;
                if (ready) { player.unMute(); player.loadVideoById(id); }
              }
              // المقطع التالي: يُحمَّل بلا صوت ويقف عند أوّله (hold) حتى يُطلب
              function prepareClip(id) {
                hold = true;
                if (ready) { player.mute(); player.loadVideoById(id); }
              }
              function playClip() {
                hold = false;
                if (ready) { player.unMute(); player.playVideo(); }
              }
              function pauseClip() {
                hold = true;
                if (ready) player.pauseVideo();
              }
              function stopClip() {
                hold = true;
                if (ready) player.stopVideo();
              }
            </script>
            </body></html>
        """.trimIndent()
    }
}

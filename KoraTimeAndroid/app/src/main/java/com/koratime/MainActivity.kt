package com.koratime

import android.app.Activity
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.compose.viewModel
import com.koratime.channels.ChannelsScreen
import com.koratime.channels.ChannelsViewModel
import com.koratime.channels.ChannelsDebug
import com.koratime.clips.ClipsDebug
import com.koratime.clips.ClipsScreen
import com.koratime.clips.ClipsViewModel
import com.koratime.core.AppConfig
import com.koratime.core.AppText
import com.koratime.core.ArabicNames
import com.koratime.core.Lang
import com.koratime.core.LangManager
import com.koratime.core.Perf
import com.koratime.core.Settings
import com.koratime.core.UpdateViewModel
import com.koratime.matches.Match
import com.koratime.matches.MatchStatus
import com.koratime.matches.MatchDetailScreen
import com.koratime.matches.MS
import com.koratime.matches.MatchesScreen
import com.koratime.matches.MatchesTopActions
import com.koratime.matches.MatchesViewModel
import com.koratime.news.NewsScreen
import com.koratime.news.NewsViewModel
import com.koratime.onboarding.OnboardingScreen
import com.koratime.settings.SettingsScreen
import com.koratime.ui.KT
import com.koratime.ui.KTBackground
import com.koratime.ui.KTIcons
import com.koratime.ui.KoraTimeTheme
import com.koratime.ui.SplashOverlay
import com.koratime.ui.SplashSound
import com.koratime.ui.UpdateBanner
import com.koratime.ui.UpdateRequiredScreen
import com.koratime.ui.openUrl
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.runtime.snapshotFlow

// AppCompatActivity لا ComponentActivity: زرّ البثّ إلى الشاشات يعرض
// قائمة الأجهزة عبر FragmentManager، وسمة AppCompat شرط لتنسيقه.
class MainActivity : AppCompatActivity() {

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        com.koratime.core.UserIdle.lastTouch = android.os.SystemClock.uptimeMillis()
        return super.dispatchTouchEvent(ev)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // الفحص الآلي يفتح التطبيق بهذه العلامة: سجلّ الصور والطلبات له وحده
        Perf.verbose = intent.hasExtra("KTSkipIntro")
        val settings = Settings(applicationContext)
        // للفحص الآلي على المحاكي: يفتح بالمظهر الفاتح أو الداكن
        intent.getStringExtra("KTTheme")?.let { settings.darkTheme = it != "light" }
        // أشرطة النظام تتبع مظهر التطبيق لا مظهر الجوال: داكن بأيقونات فاتحة،
        // أو فاتح بأيقونات داكنة. بدونها كان شريط الأزرار السفلي أبيض.
        com.koratime.ui.ThemeMode.dark = settings.darkTheme
        applySystemBars()
        AppText.init(applicationContext)
        AppConfig.init(applicationContext)
        com.koratime.matches.MatchesDiskCache.init(applicationContext)
        com.koratime.matches.PlayerPhotos.init(applicationContext)
        LangManager.apply(settings)
        ArabicNames.load(applicationContext)
        // أسماء بقية الفرق بالعربية (من الجهاز إن حُفظت، وإلا من الشبكة)
        // آلاف الأسماء تُجهَّز بعيداً عن الخيط الرئيسي: كانت تُبنى ومفاتيحها
        // تُحسب عليه لحظة فتح التطبيق فتتأخر أول شاشة
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.Default) {
            ArabicNames.setPublished(com.koratime.matches.PlayerPhotos.teamNames())
        }

        // للفحص الآلي على المحاكي: يفتح على تبويب بعينه ويتخطّى شاشة البداية
        // والتفضيلات. لا أثر لهما في الاستخدام العادي.
        val startTab = intent.getStringExtra("KTStartTab")
        val skipIntro = intent.getBooleanExtra("KTSkipIntro", false)
        ClipsDebug.reveal = intent.getBooleanExtra("KTClipsReveal", false)
        ClipsDebug.testVideo = intent.getStringExtra("KTClipsTestVideo")
        ChannelsDebug.testStream = intent.getStringExtra("KTTestStream")
        val startMatch = intent.getStringExtra("KTOpenMatch")
        // فرق مفضّلة تجريبية لتظهر «نتائجي» في لقطات المحاكي
        intent.getStringExtra("KTFavoriteTeams")?.let { teams ->
            if (settings.favoriteTeams.isEmpty()) settings.favoriteTeams = teams.split("|").filter { it.isNotBlank() }
        }

        setContent {
            // تبديل المظهر من الإعدادات: أيقونات شريط الحالة تتبعه
            LaunchedEffect(com.koratime.ui.ThemeMode.dark) { applySystemBars() }
            KoraTimeTheme {
                // الاتجاه يتبع اللغة: يمين‑يسار للعربية ويسار‑يمين للإنجليزية،
                // بدل فرض RTL على الاثنتين.
                val direction =
                    if (LangManager.current(settings) == Lang.AR) LayoutDirection.Rtl
                    else LayoutDirection.Ltr
                CompositionLocalProvider(LocalLayoutDirection provides direction) {
                    // شاشة البداية مرة واحدة لكل فتح للتطبيق، لا عند تدوير
                    // الجهاز أو تغيير اللغة (rememberSaveable يحفظها عبرهما).
                    var showSplash by rememberSaveable { mutableStateOf(!skipIntro) }
                    val context = LocalContext.current
                    LaunchedEffect(Unit) {
                        // هتاف الجماهير مع الصورة، إلا إن أطفأه المستخدم
                        if (showSplash && settings.splashSound) SplashSound.start(context.applicationContext)
                        // كانت ٣ ثوانٍ ثابتة فتبدو المباريات بطيئة؛ المحفوظ يظهر خلالها
                        delay(1_200)
                        showSplash = false
                    }
                    // يخفت الهتاف مع اختفاء الشاشة، بانتهاء الوقت أو بلمسة
                    LaunchedEffect(showSplash) {
                        if (!showSplash) SplashSound.fadeOut()
                    }
                    DisposableEffect(Unit) {
                        onDispose { SplashSound.stop() }
                    }

                    Box(modifier = Modifier.fillMaxSize()) {
                        // أول تشغيل: تفضيلات الدوريات والفرق قبل دخول التطبيق
                        var onboarded by remember { mutableStateOf(settings.onboarded || skipIntro) }
                        // النماذج تعيش مع النشاط لا مع الشجرة، فتغيير التفضيلات
                        // لا يُلاحظ إلا إذا أبلغناها. العدّاد هو الإشارة.
                        var favoritesVersion by remember { mutableStateOf(0) }
                        // من الإعدادات: كل التفضيلات، أو بطولات جدول المباريات وحدها
                        var matchesOnly by remember { mutableStateOf(false) }
                        if (onboarded) {
                            RootScreen(
                                settings = settings,
                                startTab = startTab,
                                startMatch = startMatch,
                                favoritesVersion = favoritesVersion,
                                onEditFavorites = { only ->
                                    matchesOnly = only
                                    onboarded = false
                                }
                            )
                        } else {
                            OnboardingScreen(settings, matchesOnly = matchesOnly) {
                                favoritesVersion += 1
                                onboarded = true
                            }
                        }

                        SplashOverlay(visible = showSplash, onSkip = { showSplash = false })
                    }
                }
            }
        }
    }

    private fun applySystemBars() {
        val transparent = android.graphics.Color.TRANSPARENT
        val style = if (com.koratime.ui.ThemeMode.dark) SystemBarStyle.dark(transparent)
        else SystemBarStyle.light(transparent, transparent)
        enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
    }
}

private enum class Tab(val title: Int, val icon: ImageVector) {
    MATCHES(R.string.tab_matches, KTIcons.Ball),
    CHANNELS(R.string.tab_channels, KTIcons.TvTab),
    CLIPS(R.string.tab_clips, KTIcons.Clips),
    NEWS(R.string.tab_news, KTIcons.Newspaper)
}

/** مصنع بسيط يمرّر الإعدادات والسياق إلى النماذج. */
private class KTViewModelFactory(
    private val settings: Settings,
    private val context: android.content.Context
) : ViewModelProvider.Factory {

    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T = when {
        modelClass.isAssignableFrom(MatchesViewModel::class.java) ->
            MatchesViewModel(settings) as T
        modelClass.isAssignableFrom(ChannelsViewModel::class.java) ->
            ChannelsViewModel(settings, context) as T
        modelClass.isAssignableFrom(NewsViewModel::class.java) ->
            NewsViewModel(settings, context) as T
        modelClass.isAssignableFrom(ClipsViewModel::class.java) ->
            ClipsViewModel() as T
        modelClass.isAssignableFrom(UpdateViewModel::class.java) ->
            UpdateViewModel(context) as T
        else -> throw IllegalArgumentException(AppText.get(R.string.unknown_model, modelClass.name))
    }
}

@Composable
private fun RootScreen(
    settings: Settings,
    startTab: String?,
    startMatch: String? = null,
    favoritesVersion: Int,
    onEditFavorites: (matchesOnly: Boolean) -> Unit
) {
    val context = LocalContext.current.applicationContext
    val factory = remember { KTViewModelFactory(settings, context) }

    val matches: MatchesViewModel = viewModel(factory = factory)
    val channels: ChannelsViewModel = viewModel(factory = factory)
    val news: NewsViewModel = viewModel(factory = factory)
    val clips: ClipsViewModel = viewModel(factory = factory)
    val updates: UpdateViewModel = viewModel(factory = factory)

    // بوّابة التحديث: نسخة أندرويد تُوزَّع ملفاً مباشراً فلا تحديث تلقائي،
    // ومن ثبّتها لن يعرف بجديد إلا إن أخبره التطبيق.
    LaunchedEffect(Unit) { updates.checkIfNeeded() }

    // قائمة القنوات تُحمَّل مع بدء التطبيق لا عند فتح تبويبها: النموذج
    // يهيّئ قناة البداية بلا صوت، فيصير فتح التبويب فورياً بدل انتظار
    // سلسلة الطلبات كاملة عند الضغط.
    LaunchedEffect(Unit) { channels.loadIfNeeded() }

    // قائمة المقاطع تُجلب بعد ثوانٍ من البداية — بعد القنوات والمباريات —
    // فيفتح تبويبها جاهزاً بدل انتظار خلاصات يوتيوب كلها عند الضغط.
    val activityContext = androidx.compose.ui.platform.LocalContext.current
    // أول فتح للقنوات كان يبني مشغّل الفيديو ويهيّئ إطار البثّ للتلفزيون
    // لحظة اللمس (ثانيتان على المحاكي). يُجهَّزان هنا بعد ظهور المباريات
    LaunchedEffect(Unit) {
        delay(2_500)
        com.koratime.core.UserIdle.await()
        runCatching { channels.initCast() }
        withFrameNanos { }
        com.koratime.core.UserIdle.await()
        runCatching {
            androidx.media3.ui.PlayerView(activityContext)
            androidx.mediarouter.app.MediaRouteButton(activityContext)
        }
        Perf.log("channels prewarm done")
    }
    // الأخبار تُجلب في الخلفية بعد ظهور المباريات، فيفتح تبويبها جاهزاً
    LaunchedEffect(Unit) {
        delay(3_000)
        news.loadIfNeeded()
    }
    LaunchedEffect(Unit) {
        delay(4_000)
        clips.loadIfNeeded(activityContext.applicationContext)
        // مشغّل يوتيوب يُجهَّز معها: صفحته ومكتبته فقط، بلا أي مقطع ولا صوت،
        // فلا ينتظر أول مقطع تحميل المشغّل نفسه عند فتح التبويب. أول WebView
        // يحمّل محرّك المتصفح على الخيط الرئيسي، فينتظر توقّف التمرير
        com.koratime.core.UserIdle.await()
        clips.players(activityContext)
        // والمقطع الأول يُجهَّز فيه بعد وصول القائمة (المحفوظة أو الجديدة)
        withTimeoutOrNull(20_000) {
            snapshotFlow { clips.clips.firstOrNull()?.id }.first { it != null }
        }
        clips.prepareFirst()
    }

    // تفضيلات جديدة تعني ترتيب مباريات مختلفاً وخلاصات أخبار مختلفة
    LaunchedEffect(favoritesVersion) {
        if (favoritesVersion > 0) {
            matches.invalidate()
            news.invalidate()
            news.reload()
        }
    }

    var tab by remember {
        mutableStateOf(Tab.entries.firstOrNull { it.name.equals(startTab, ignoreCase = true) } ?: Tab.MATCHES)
    }
    // الإعدادات صفحة تُفتح من الترس أعلى الشاشة، لا تبويب
    var showSettings by remember { mutableStateOf(startTab.equals("settings", ignoreCase = true)) }
    // صفحة المباراة المفتوحة فوق الجدول، أو null. KTOpenMatch للفحص الآلي فقط.
    var openMatch by remember {
        mutableStateOf(startMatch?.let {
            Match(
                id = "espn-$it", kickoff = null, homeName = "", awayName = "",
                homeBadge = null, awayBadge = null, homeScore = null, awayScore = null,
                status = MatchStatus.SCHEDULED, progress = null, competition = "",
                competitionBadge = null, venue = null, round = null
            )
        })
    }
    var fullscreen by remember { mutableStateOf(false) }
    val stateHolder = rememberSaveableStateHolder()
    // التبويبات المبقاة التي فُتحت مرة: تبقى مبنيّة مخفية
    var visitedTabs by remember { mutableStateOf(setOf<Tab>()) }
    // زمن الاستجابة: من لمس التبويب إلى أول إطار مرسوم له (KTPerf)
    var tabTapAt by remember { mutableStateOf(0L) }
    LaunchedEffect(tab, showSettings) {
        val tappedAt = tabTapAt
        if (tappedAt == 0L) return@LaunchedEffect
        withFrameNanos { }
        Perf.log("tab ${if (showSettings) "SETTINGS" else tab.name} ${SystemClock.uptimeMillis() - tappedAt}ms")
        tabTapAt = 0L
    }
    SideEffect { if (tab in KEPT_TABS && tab !in visitedTabs) visitedTabs = visitedTabs + tab }

    // ملء الشاشة يقلب الجهاز عرضياً ويخفي أشرطة النظام، ويرجع كل شيء
    // كما كان عند الخروج — حتى لو خرج المستخدم من التبويب وهو ممتلئ.
    val activity = LocalContext.current as? Activity
    DisposableEffect(fullscreen) {
        val window = activity?.window
        if (window != null) {
            val bars = WindowInsetsControllerCompat(window, window.decorView)
            if (fullscreen) {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                bars.hide(WindowInsetsCompat.Type.systemBars())
                bars.systemBarsBehavior =
                    WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            } else {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                bars.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose { }
    }

    BackHandler(enabled = fullscreen) { fullscreen = false }
    BackHandler(enabled = showSettings && !fullscreen) { showSettings = false }

    // المقاطع تشغّل صوتها وتحتاج سرعة النت، فالقناة تتوقف ما دام تبويبها ظاهراً
    LaunchedEffect(tab, showSettings) {
        if (tab == Tab.CLIPS && !showSettings) channels.stopForClips()
    }

    // عكس الشاشة: القناة بملء شاشة التلفزيون بدل صورة الجوال المصغّرة
    TvScreenHost(model = channels, channelsVisible = tab == Tab.CHANNELS && !showSettings)

    // الحجب لا يقع إلا إن رُفع أدنى إصدار مقبول عمداً لعطل حقيقي.
    val blocking = updates.info
    if (updates.isBlocking && blocking != null) {
        UpdateRequiredScreen(
            info = blocking,
            arabic = LangManager.current(settings) == Lang.AR,
            onUpdate = { openUrl(context, updates.downloadUrl) }
        )
        return
    }

    // تبويب المباريات بألوانه: خلفية سوداء وأزرق للتحديد
    val scoresLook = tab == Tab.MATCHES && !showSettings && !fullscreen

    Scaffold(
        containerColor = KT.bg,
        bottomBar = {
            // في ملء الشاشة لا شريط تبويبات أصلاً. وكما في 365: شريط أسود بخط
            // رفيع فوقه، المختار أبيض والبقية رمادية، بلا كبسولة تحت الأيقونة
            if (!fullscreen) Column {
                Box(Modifier.fillMaxWidth().height(1.dp).background(MS.hairline))
                NavigationBar(containerColor = KT.nav, tonalElevation = 0.dp) {
                    // في الاتجاه من اليمين لليسار يظهر أول عنصر في أقصى اليمين
                    Tab.entries.forEach { entry ->
                        NavigationBarItem(
                            selected = tab == entry && !showSettings,
                            onClick = {
                                if (tab != entry || showSettings) tabTapAt = SystemClock.uptimeMillis()
                                tab = entry
                                showSettings = false
                            },
                            icon = {
                                Icon(entry.icon, contentDescription = stringResource(entry.title))
                            },
                            label = { Text(stringResource(entry.title), fontSize = 11.sp) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = KT.text,
                                selectedTextColor = KT.text,
                                unselectedIconColor = KT.textSecondary,
                                unselectedTextColor = KT.textSecondary,
                                indicatorColor = Color.Transparent
                            )
                        )
                    }
                }
            }
        }
    ) { padding ->
        KTBackground(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(if (scoresLook) MS.bg else Color.Transparent)
                    .padding(padding)
            ) {
                // شريط يُعلم ولا يحجب، ويُطوى بضغطة «لاحقاً» فلا يعود لهذا الإصدار
                val pending = updates.info
                if (updates.showsBanner && pending != null && !fullscreen) {
                    UpdateBanner(
                        info = pending,
                        arabic = LangManager.current(settings) == Lang.AR,
                        onUpdate = { openUrl(context, updates.downloadUrl) },
                        onLater = { updates.dismiss() }
                    )
                }

                // صفحة المباراة برأسها وزرّ رجوعها، بلا الشريط العلوي فوقها
                if (!fullscreen && !(scoresLook && openMatch != null)) TopBar(
                    settingsOpen = showSettings,
                    onToggleSettings = { showSettings = !showSettings },
                    actions = if (scoresLook) {
                        { MatchesTopActions(matches) }
                    } else null
                )

                // كل تبويب يحتفظ بموضع تمريره عند العودة إليه بدل أن يبدأ من أوّله
                val tabContent: @Composable (Tab, Boolean) -> Unit = { entry, visible ->
                    when (entry) {
                        // الصفحة فوق الجدول لا مكانه: يبقى موضع التمرير عند الرجوع
                        Tab.MATCHES -> Box(modifier = Modifier.fillMaxSize()) {
                            // تحت صفحة المباراة: لا يُرسم الجدول ولا يتحدّث كل دقيقة (كان
                            // يعيد تحليل ملف اليوم وبناء القائمة والصفحة مفتوحة فوقه)
                            Box(modifier = Modifier.fillMaxSize().drawWithContent { if (openMatch == null) drawContent() }) {
                                MatchesScreen(
                                    model = matches,
                                    arabicNames = settings.arabicNames,
                                    onOpenMatch = { openMatch = it },
                                    onEditLeagues = { onEditFavorites(true) },
                                    visible = visible && openMatch == null
                                )
                            }
                            // مخفية مع التبويب: زرّ الرجوع وتحديثها المباشر لها وحدها
                            if (visible) openMatch?.let { match ->
                                MatchDetailScreen(
                                    match = match,
                                    arabicNames = settings.arabicNames,
                                    onBack = { openMatch = null }
                                )
                            }
                        }

                        Tab.CHANNELS -> ChannelsScreen(
                            model = channels,
                            autoPlay = settings.autoPlayOnOpen,
                            isFullscreen = fullscreen,
                            onToggleFullscreen = { fullscreen = !fullscreen },
                            onOpenSettings = { showSettings = true }
                        )

                        Tab.CLIPS -> ClipsScreen(model = clips)

                        Tab.NEWS -> NewsScreen(model = news, settings = settings)
                    }
                }
                Box(modifier = Modifier.weight(1f)) {
                    val settingsShown = showSettings && !fullscreen
                    // المباريات والأخبار قوائم ثقيلة البناء: تبقى مبنيّة بعد أول فتح
                    // وتُخفى فقط، فالرجوع إليها فوري بدل إعادة بناء القائمة وصورها
                    for (kept in KEPT_TABS) {
                        if (kept != tab && kept !in visitedTabs) continue
                        val shown = kept == tab && !settingsShown
                        // بمفتاحه: فتح تبويب مبقى آخر لا يُعيد بناء الأول
                        key(kept) {
                            KeptTab(shown) {
                                stateHolder.SaveableStateProvider(kept.name) { tabContent(kept, shown) }
                            }
                        }
                    }
                    if (settingsShown) {
                        SettingsScreen(
                            settings = settings,
                            onEditFavorites = onEditFavorites,
                            onChannelsChanged = {
                                channels.invalidate()
                                channels.reload()
                            },
                            onNewsChanged = {
                                news.invalidate()
                                news.reload()
                            },
                            onMatchesChanged = { matches.invalidate() }
                        )
                    } else if (tab !in KEPT_TABS) {
                        stateHolder.SaveableStateProvider(tab.name) { tabContent(tab, true) }
                    }
                }
            }
        }
    }
}

/**
 * شريط علوي نحيل: اسم التطبيق في البداية وترس الإعدادات في النهاية — أي أعلى
 * اليسار بالعربية. الترس يصير ✕ والإعدادات مفتوحة، فيرجع لنفس التبويب.
 */
@Composable
private fun TopBar(
    settingsOpen: Boolean,
    onToggleSettings: () -> Unit,
    actions: (@Composable () -> Unit)? = null
) {
    // كما في 365: من اليسار الترس واسم التطبيق، ومن اليمين أزرار التبويب
    // (في المباريات: «مباشر» والتقويم والبحث)، بالترتيب نفسه في اللغتين
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().height(48.dp).padding(start = 4.dp, end = 12.dp)
        ) {
            IconButton(onClick = onToggleSettings) {
                Icon(
                    if (settingsOpen) Icons.Filled.Close else Icons.Filled.Settings,
                    contentDescription = stringResource(if (settingsOpen) R.string.close else R.string.tab_settings),
                    tint = if (settingsOpen) KT.text else KT.textSecondary
                )
            }
            Text(
                stringResource(R.string.app_name),
                color = KT.text,
                fontSize = 17.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Spacer(Modifier.weight(1f))
            actions?.invoke()
        }
    }
}

/** تبويبات تبقى مبنيّة بعد أول فتح (قوائم ثقيلة بلا مشغّل فيديو). */
private val KEPT_TABS = listOf(Tab.MATCHES, Tab.NEWS)

/**
 * يُبقي التبويب مركّباً بحالته ومواضع تمريره وصوره، ويخفيه حين لا يكون
 * المختار: لا يُقاس ولا يُرسم ولا يستقبل لمسات.
 */
@Composable
private fun KeptTab(shown: Boolean, content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(
                if (shown) Modifier
                else Modifier.layout { _, constraints -> layout(constraints.minWidth, constraints.minHeight) {} }
            )
    ) { content() }
}

/**
 * يراقب شاشات العرض (Smart View وMiracast وغيرها). حين تتصل شاشة والمستخدم
 * في تبويب القنوات تُعرض القناة عليها بملئها، وتبقى معروضة ولو انتقل لتبويب
 * آخر، حتى تنفصل الشاشة أو يضغط «رجّعها للجوال».
 */
@Composable
private fun TvScreenHost(model: ChannelsViewModel, channelsVisible: Boolean) {
    val activity = LocalContext.current as? Activity ?: return
    var display by remember { mutableStateOf<android.view.Display?>(null) }
    DisposableEffect(activity) {
        val manager = activity.getSystemService(android.hardware.display.DisplayManager::class.java)
        fun refresh() {
            display = runCatching {
                manager?.getDisplays(android.hardware.display.DisplayManager.DISPLAY_CATEGORY_PRESENTATION)?.firstOrNull()
            }.getOrNull()
        }
        val listener = object : android.hardware.display.DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) {
                model.presentationEnabled = true
                refresh()
            }
            override fun onDisplayRemoved(displayId: Int) = refresh()
            override fun onDisplayChanged(displayId: Int) = refresh()
        }
        refresh()
        manager?.registerDisplayListener(listener, android.os.Handler(android.os.Looper.getMainLooper()))
        onDispose { manager?.unregisterDisplayListener(listener) }
    }
    val target = display
    val wanted = target != null && model.presentationEnabled && model.current != null &&
        !model.isCasting && model.tvName == null && (channelsVisible || model.presentingOn != null)
    DisposableEffect(target, wanted) {
        if (!wanted || target == null) return@DisposableEffect onDispose { }
        val presentation = com.koratime.cast.TvPresentation(activity, target, model.viewPlayer)
        val shown = runCatching { presentation.show() }.isSuccess
        if (shown) {
            model.presentingOn = target.name
            model.resumePlayback()
            // قفل الجوال يوقف التطبيق، فيقف العرض على التلفزيون معه
            activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            Perf.log("tv presentation on ${target.name}")
        }
        onDispose {
            runCatching { presentation.dismiss() }
            activity.window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            model.presentingOn = null
        }
    }
}

package com.koratime.matches

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.mutableFloatStateOf
import com.koratime.core.Perf
import com.koratime.core.Settings
import androidx.activity.compose.BackHandler
import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.koratime.R
import com.koratime.core.ArabicNames
import com.koratime.core.KTDate
import com.koratime.ui.LiveBadge
import coil.compose.AsyncImage
import com.koratime.ui.KTIcons
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/**
 * صفحة المباراة: النتيجة في الأعلى، ثم أربعة أقسام — التشكيلة على ملعب، وأحداث
 * المباراة، وإحصائياتها، وآخر مباريات الفريقين. تتحدّث وحدها أثناء المباراة.
 */
@Composable
fun MatchDetailScreen(match: Match, arabicNames: Boolean, onBack: () -> Unit) {
    BackHandler(onBack = onBack)

    val eventId = remember(match.id) { MatchDetailLoader.espnId(match) }
    var detail by remember(match.id) { mutableStateOf<MatchDetail?>(null) }
    var failed by remember(match.id) { mutableStateOf(false) }
    var attempt by remember(match.id) { mutableIntStateOf(0) }
    var section by rememberSaveable(match.id) { mutableIntStateOf(0) }
    // الصفحة ظاهرة والتشكيلة المتوقعة وأهم اللاعبين ما زالت تُجلب
    var extrasPending by remember(match.id) { mutableStateOf(false) }
    // الفريق المختار في التشكيلة يبقى عند التنقّل بين الأقسام والعودة
    var lineupSide by rememberSaveable(match.id) { mutableIntStateOf(-1) }

    val context = LocalContext.current
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    // التحديث الدوري ينتظر رجوع التطبيق للواجهة: كان يستمر في الخلفية
    suspend fun waitVisible() {
        lifecycle.currentStateFlow.first { it.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) }
    }
    LaunchedEffect(eventId, attempt) {
        // مباراة من مصدر آخر: نفسها في ESPN إن وُجدت، وإلا صفحة تُجمع من عدة مصادر
        val espn = eventId ?: MatchDetailLoader.espnTwin(match)
        val apiKey = if (espn == null) Settings(context.applicationContext).apiFootballKey else ""
        while (true) {
            val live = (detail?.status ?: match.status) == MatchStatus.LIVE
            if (espn == null) {
                try {
                    val begin = System.currentTimeMillis()
                    detail = MatchDetailLoader.loadFallback(match, detail, apiKey)
                    Perf.log("detail fallback ${System.currentTimeMillis() - begin}ms")
                    failed = false
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    if (detail == null) failed = true
                }
                delay(if (live) 60_000 else 120_000)
                waitVisible()
                continue
            }
            try {
                // أول فتح: المباراة وحدها تظهر فوراً، ثم تُكمَّل بالمتوقعة وأهم اللاعبين
                if (detail == null) {
                    val begin = System.currentTimeMillis()
                    detail = MatchDetailLoader.load(espn, match.kickoff, live, null, extras = false)
                    Perf.log("detail first ${System.currentTimeMillis() - begin}ms")
                    extrasPending = true
                }
                val begin = System.currentTimeMillis()
                detail = MatchDetailLoader.load(espn, match.kickoff, live, detail)
                Perf.log("detail full ${System.currentTimeMillis() - begin}ms")
                extrasPending = false
                failed = false
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (detail == null) failed = true
                extrasPending = false
            }
            // أثناء المباراة كل نصف دقيقة، وقبلها كل دقيقتين لأن التشكيلة قد تُعلن
            val nowLive = (detail?.status ?: match.status) == MatchStatus.LIVE
            delay(if (nowLive) 30_000 else 120_000)
            waitVisible()
        }
    }

    // التشكيلة تُجهَّز بمجرد معرفتها: ملفا الفريقين وصور كل اللاعبين، قبل فتح قسمها
    val lineupKey = detail?.let { d -> listOfNotNull(d.home, d.away).joinToString("|") { l -> l.teamId + ":" + l.starters.size + ":" + l.subs.size } }
    LaunchedEffect(lineupKey) {
        val current = detail ?: return@LaunchedEffect
        if (lineupKey.isNullOrEmpty()) return@LaunchedEffect
        PlayerPhotos.prefetch(context.applicationContext, current)
    }
    // ملفا لاعبي الفريقين يُجهَّزان من أول ظهور للصفحة، قبل التشكيلة
    val teamsKey = detail?.let { "${it.homeId}|${it.awayId}" }
    LaunchedEffect(teamsKey) {
        val current = detail ?: return@LaunchedEffect
        PlayerPhotos.warmTeams(listOf(current.homeId, current.awayId))
    }
    LaunchedEffect(section) { Perf.log("section $section") }

    val scroll = rememberScrollState()
    var headerHeight by remember { mutableIntStateOf(0) }
    val compactHeight = with(LocalDensity.current) { 52.dp.roundToPx() }
    // قراءة موضع التمرير مباشرة كانت تعيد بناء الصفحة كلها مع كل نقطة تمرير؛
    // نعيدها فقط حين ينطوي الرأس أو ينفتح
    val collapsed by remember {
        derivedStateOf { headerHeight > 0 && scroll.value >= headerHeight - compactHeight }
    }
    val predicted = detail?.let { it.home?.isPredicted == true || it.away?.isPredicted == true } == true

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MS.bg)
            // الصفحة فوق جدول المباريات: وجود مستقبِل للمس هنا يكفي ليحجبه عمّا
            // تحتها. لا «تستهلك» اللمسات: الاستهلاك كان يلغي أي سحب أفقي داخل الصفحة
            // (التنقّل بين تشكيلتي الفريقين) قبل أن يبدأ
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent()
                }
            }
    ) {
        Column(modifier = Modifier.fillMaxSize().verticalScroll(scroll)) {
            val current = detail
            Box(Modifier.onSizeChanged { headerHeight = it.height }) {
                MatchHeader(match, current, arabicNames, onBack)
            }
            if (current != null) {
                SectionTabs(selected = section, predicted = predicted, onSelect = { section = it })
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp)
                    .padding(top = 12.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                when {
                    current == null && failed -> Notice(stringResource(R.string.match_details_error)) {
                        failed = false
                        attempt++
                    }
                    current == null -> Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(color = MS.accent)
                    }
                    else -> when (section) {
                        0 -> DetailsSection(match, current, arabicNames)
                        1 -> LineupSection(match, current, arabicNames, extrasPending, lineupSide) { lineupSide = it }
                        2 -> EventsSection(current, arabicNames)
                        3 -> StatsSection(current)
                        else -> HeadToHeadSection(match, current, arabicNames)
                    }
                }
            }
        }

        // كما في 365: بالسحب للأسفل ينطوي الرأس في شريط صغير بالشعارين والعدّ،
        // وتبقى الأقسام ثابتة تحته
        if (collapsed) {
            Column(Modifier.fillMaxWidth()) {
                CompactHeader(match, detail, onBack)
                if (detail != null) {
                    SectionTabs(selected = section, predicted = predicted, onSelect = { section = it })
                }
            }
        }
    }
}

/** الرأس المطوي: الرجوع يساراً، وفي الوسط شعارا الفريقين وبينهما العدّ أو النتيجة. */
@Composable
private fun CompactHeader(match: Match, detail: MatchDetail?, onBack: () -> Unit) {
    val status = detail?.status ?: match.status
    val homeScore = detail?.homeScore ?: match.homeScore
    val awayScore = detail?.awayScore ?: match.awayScore
    val kickoff = match.kickoff ?: detail?.kickoff
    val natural = LocalLayoutDirection.current
    val now by produceState(System.currentTimeMillis(), kickoff) {
        while (true) {
            value = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val center = when {
        status == MatchStatus.SCHEDULED && kickoff != null -> {
            val left = (kickoff.time - now) / 1000
            if (left in 1 until 24 * 3600) {
                String.format(Locale.US, "%d:%02d:%02d", left / 3600, (left % 3600) / 60, left % 60)
            } else {
                KTDate.time12(kickoff)
            }
        }
        homeScore != null && awayScore != null -> "$homeScore - $awayScore"
        else -> status.label
    }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .background(MS.headerTop)
                .padding(horizontal = 4.dp)
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back), tint = MS.text)
            }
            CompositionLocalProvider(LocalLayoutDirection provides natural) {
                Row(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TeamBadge(match.homeName, match.homeBadge ?: detail?.homeLogo, size = 26)
                    Text(center, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = MS.text, maxLines = 1)
                    TeamBadge(match.awayName, match.awayBadge ?: detail?.awayLogo, size = 26)
                }
            }
            Spacer(Modifier.width(48.dp))
        }
    }
}

// ————— الرأس —————

/**
 * رأس الصفحة بخلفية كحلية: البطولة في الأعلى، والفريقان بشعارين كبيرين، وفي
 * الوسط العدّ التنازلي أو النتيجة.
 */
@Composable
private fun MatchHeader(match: Match, detail: MatchDetail?, arabicNames: Boolean, onBack: () -> Unit) {
    val status = detail?.status ?: match.status
    val homeScore = detail?.homeScore ?: match.homeScore
    val awayScore = detail?.awayScore ?: match.awayScore
    val kickoff = match.kickoff ?: detail?.kickoff
    val homeRaw = match.homeName.ifBlank { detail?.homeName.orEmpty() }
    val awayRaw = match.awayName.ifBlank { detail?.awayName.orEmpty() }
    val competition = match.competition.ifBlank { detail?.competition.orEmpty() }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(MS.headerTop, MS.headerBottom)))
            .padding(bottom = 18.dp)
    ) {
        val context = LocalContext.current
        val shareTitle = stringResource(R.string.match_share)
        val homeName = ArabicNames.team(homeRaw, arabicNames)
        val awayName = ArabicNames.team(awayRaw, arabicNames)
        val shareText = buildString {
            append(homeName)
            if (homeScore != null && awayScore != null && status != MatchStatus.SCHEDULED) {
                append(" $homeScore - $awayScore ")
            } else {
                append(" × ")
            }
            append(awayName)
            append("\n").append(ArabicNames.league(competition, arabicNames))
            kickoff?.let { append(" · ").append(KTDate.fullDay(it)).append(" ").append(KTDate.time12(it)) }
        }
        // كما في 365: الرجوع يساراً والمشاركة يميناً، والبطولة وجولتها بينهما
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back), tint = MS.text)
                }
                Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        ArabicNames.league(competition, arabicNames),
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = MS.text,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    match.round?.takeIf { it.isNotBlank() }?.let {
                        Text(
                            stringResource(R.string.round_no, it),
                            fontSize = 11.sp,
                            color = MS.textSecondary,
                            maxLines = 1
                        )
                    }
                }
                IconButton(onClick = {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, shareText)
                    }
                    context.startActivity(Intent.createChooser(send, shareTitle))
                }) {
                    Icon(Icons.Filled.Share, contentDescription = shareTitle, tint = MS.text)
                }
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(top = 8.dp)
        ) {
            HeaderTeam(ArabicNames.team(homeRaw, arabicNames), homeRaw, match.homeBadge ?: detail?.homeLogo, Modifier.weight(1f))
            Column(
                modifier = Modifier.width(132.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                when {
                    status == MatchStatus.SCHEDULED -> {
                        if (kickoff != null) {
                            Text(headerDay(kickoff), fontSize = 12.sp, color = MS.textSecondary, maxLines = 1)
                            HeaderClock(kickoff)
                        } else {
                            Text(status.label, fontSize = 14.sp, color = MS.textSecondary)
                        }
                    }
                    homeScore != null && awayScore != null -> {
                        if (status != MatchStatus.LIVE) Text(status.label, fontSize = 12.sp, color = MS.textSecondary)
                        Text("$homeScore - $awayScore", fontSize = 34.sp, fontWeight = FontWeight.Bold, color = MS.text, maxLines = 1)
                        if (status == MatchStatus.LIVE) {
                            Text(
                                detail?.clock ?: match.progress ?: stringResource(R.string.status_live),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                color = MS.live
                            )
                        }
                    }
                    else -> Text(status.label, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = MS.gold)
                }
            }
            HeaderTeam(ArabicNames.team(awayRaw, arabicNames), awayRaw, match.awayBadge ?: detail?.awayLogo, Modifier.weight(1f))
        }
    }
}

/** «اليوم» و«غداً»، وأبعد من ذلك «السبت 26 ديسمبر». */
private fun headerDay(day: Date): String {
    val today = KTDate.startOfDay(Date())
    val near = (-1..1).any { KTDate.isSameDay(day, KTDate.adding(it, today)) }
    return if (near) KTDate.dayLabel(day) else KTDate.weekdayAndDate(day)
}

/** خلال يوم من البداية: عدّ تنازلي كبير بالثواني وتحته الموعد، وقبله الموعد كبيراً. */
@Composable
private fun HeaderClock(kickoff: Date) {
    val now by produceState(System.currentTimeMillis(), kickoff) {
        while (true) {
            value = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val left = (kickoff.time - now) / 1000
    if (left in 1 until 24 * 3600) {
        Text(
            String.format(Locale.US, "%d:%02d:%02d", left / 3600, (left % 3600) / 60, left % 60),
            fontSize = 32.sp,
            fontWeight = FontWeight.Bold,
            color = MS.text,
            maxLines = 1
        )
        Text(KTDate.time12(kickoff), fontSize = 13.sp, color = MS.textSecondary)
    } else {
        Text(KTDate.time12(kickoff), fontSize = 30.sp, fontWeight = FontWeight.Bold, color = MS.text, maxLines = 1)
    }
}

@Composable
private fun HeaderTeam(name: String, rawName: String, badge: String?, modifier: Modifier) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TeamBadge(rawName, badge, size = 60)
        Text(
            name,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = MS.text,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/** الأقسام كبسولات تُسحب أفقياً، والمختار بإطار أزرق. */
@Composable
private fun SectionTabs(selected: Int, predicted: Boolean, onSelect: (Int) -> Unit) {
    val titles = listOf(
        R.string.match_tab_details,
        if (predicted) R.string.match_tab_predicted else R.string.match_tab_lineups,
        R.string.match_tab_events,
        R.string.match_tab_stats,
        R.string.match_tab_form
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MS.bar)
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 8.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        titles.forEachIndexed { index, title ->
            val on = index == selected
            Text(
                stringResource(title),
                fontSize = 14.sp,
                fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                color = if (on) MS.text else MS.textSecondary,
                maxLines = 1,
                modifier = Modifier
                    .clip(CircleShape)
                    .border(1.5.dp, if (on) MS.accent else Color.Transparent, CircleShape)
                    .clickable { onSelect(index) }
                    .padding(horizontal = 16.dp, vertical = 7.dp)
            )
        }
    }
}

@Composable
private fun Notice(text: String, onRetry: (() -> Unit)? = null) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MS.card)
            .padding(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(text, fontSize = 13.sp, color = MS.textSecondary, textAlign = TextAlign.Center)
        if (onRetry != null) {
            Text(
                stringResource(R.string.retry),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = MS.accent,
                modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { onRetry() }.padding(8.dp)
            )
        }
    }
}

/** بطاقة رمادية بعنوان وخط تحته، كما في بقية الأقسام. */
@Composable
private fun Card365(title: String?, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MS.card)
    ) {
        if (title != null) {
            Text(
                title,
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = MS.text,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
            )
            Box(Modifier.fillMaxWidth().height(1.dp).background(MS.hairline))
        }
        content()
    }
}

// ————— التفاصيل —————

@Composable
private fun DetailsSection(match: Match, detail: MatchDetail, arabicNames: Boolean) {
    MatchInfoCard(match, detail, arabicNames)
    TopPlayersCard(detail, arabicNames)
    if (detail.homeForm.isNotEmpty() || detail.awayForm.isNotEmpty()) PerformanceCard(match, detail)
    if (detail.standings.isNotEmpty()) StandingsCard(detail, arabicNames)
    detail.headToHead?.let { CompareCard(match, detail, it) }
}

/** «معلومات حول المباراة»: القيمة وتحتها وصفها، والأيقونة في الطرف الآخر. */
@Composable
private fun MatchInfoCard(match: Match, detail: MatchDetail, arabicNames: Boolean) {
    val kickoff = match.kickoff ?: detail.kickoff
    val competition = match.competition.ifBlank { detail.competition.orEmpty() }
    val info = detail.info
    val attendance = info?.attendance?.let { stringResource(R.string.detail_attendance) + " " + String.format(Locale.US, "%,d", it) }
    val competitionLabel = stringResource(R.string.detail_competition)
    val refereeLabel = stringResource(R.string.detail_referee)
    // من الملف المُعدّ مسبقاً: اسم الملعب بالعربية وسعته وبلده، والقناة الناقلة
    val venueInfo by produceState<VenueInfo?>(null, detail.venueId) { value = PlayerPhotos.venue(detail.venueId) }
    val tv by produceState<String?>(null, detail.leagueSlug) { value = PlayerPhotos.tv(detail.leagueSlug) }
    val capacity = venueInfo?.capacity?.let {
        stringResource(R.string.match_venue_capacity, String.format(Locale.US, "%,d", it))
    }
    val tvLabel = stringResource(R.string.match_tv)
    val rows = buildList<Triple<ImageVector, String, String?>> {
        kickoff?.let { add(Triple(Icons.Filled.DateRange, KTDate.fullDay(it), KTDate.time12(it))) }
        if (competition.isNotBlank()) {
            add(Triple(Icons.Filled.Star, ArabicNames.league(competition, arabicNames), competitionLabel))
        }
        info?.referee?.let { add(Triple(Icons.Filled.Person, it, refereeLabel)) }
        val venue = venueInfo?.name?.takeIf { arabicNames } ?: info?.venue ?: match.venue
        if (!venue.isNullOrBlank()) {
            // كما في 365: «الملعب، البلد» وتحته السعة (أو الحضور إن لم تُعرف السعة)
            val place = listOfNotNull(venue, venueInfo?.country?.takeIf { arabicNames } ?: info?.city).joinToString("، ")
            add(Triple(Icons.Filled.Place, place, capacity ?: attendance))
        }
        tv?.let { add(Triple(KTIcons.TvTab, tvLabel, it)) }
    }
    if (rows.isEmpty()) return
    Card365(stringResource(R.string.match_info_title)) {
        rows.forEachIndexed { index, (icon, value, sub) ->
            if (index > 0) Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(1.dp).background(MS.hairline))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 11.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(value, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = MS.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    sub?.let {
                        Text(it, fontSize = 12.sp, color = MS.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Icon(icon, contentDescription = null, tint = MS.accent, modifier = Modifier.size(22.dp))
            }
        }
    }
}

/** «أهم اللاعبين» كما في 365: لكل خط لاعب من كل فريق متقابلين، بصورته وأرقامه هذا الموسم. */
@Composable
private fun TopPlayersCard(detail: MatchDetail, arabicNames: Boolean) {
    val top = detail.topPlayers ?: return
    val lines = listOf(R.string.match_line_attack, R.string.match_line_midfield, R.string.match_line_defense)
    Card365(stringResource(R.string.match_top_players)) {
        var shown = 0
        lines.forEachIndexed { index, label ->
            val home = top.home.getOrNull(index)
            val away = top.away.getOrNull(index)
            if (home != null || away != null) {
            if (shown++ > 0) Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(1.dp).background(MS.hairline))
            Text(
                stringResource(label),
                fontSize = 12.sp,
                color = MS.textSecondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)
            ) {
                TopPlayerCell(home, detail.homeId, index, arabicNames, mirrored = false, modifier = Modifier.weight(1f))
                Box(Modifier.padding(horizontal = 8.dp).width(1.dp).height(44.dp).background(MS.hairline))
                TopPlayerCell(away, detail.awayId, index, arabicNames, mirrored = true, modifier = Modifier.weight(1f))
            }
            }
        }
    }
}

@Composable
private fun TopPlayerCell(top: TopPlayer?, teamId: String?, line: Int, arabicNames: Boolean, mirrored: Boolean, modifier: Modifier) {
    Box(modifier) {
        if (top != null) TopPlayerContent(top, teamId, line, arabicNames, mirrored)
    }
}

@Composable
private fun TopPlayerContent(top: TopPlayer, teamId: String?, line: Int, arabicNames: Boolean, mirrored: Boolean) {
    run {
        val player = top.player
        // من ملف الفريق فوراً إن وُجد، ثم البحث البطيء لمن لا صورة له
        val info by produceState(PlayerPhotos.cached(player), player.id) {
            if (value == null) PlayerPhotos.ready(player, teamId)?.let { value = it }
            value = PlayerPhotos.info(player, teamId)
        }
        var failed by remember(info?.photo) { mutableStateOf(false) }
        val name = info?.arabicName?.takeIf { arabicNames }?.let(PlayerPhotos::shortArabic) ?: player.shortName
        val goals = stringResource(R.string.match_top_goals, top.goals ?: 0)
        val assists = stringResource(R.string.match_top_assists, top.assists ?: 0)
        val apps = stringResource(R.string.match_top_apps, top.appearances ?: 0)
        val stat = when (line) {
            0 -> "$goals · $assists"
            1 -> "$assists · $goals"
            else -> apps
        }
        val photo: @Composable () -> Unit = {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(42.dp).clip(CircleShape).background(MS.hairline)
            ) {
                val url = info?.photo?.takeUnless { failed }
                if (url != null) {
                    AsyncImage(
                        model = url,
                        contentDescription = name,
                        contentScale = ContentScale.Crop,
                        alignment = Alignment.TopCenter,
                        onError = { failed = true },
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Text(player.number ?: "", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MS.textSecondary)
                }
            }
        }
        val text: @Composable () -> Unit = {
            Column(horizontalAlignment = if (mirrored) Alignment.End else Alignment.Start) {
                Text(name, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MS.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stat, fontSize = 11.sp, color = MS.textSecondary, maxLines = 1)
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp, if (mirrored) Alignment.End else Alignment.Start),
            modifier = Modifier.fillMaxWidth()
        ) {
            if (mirrored) { Box(Modifier.weight(1f, fill = false)) { text() }; photo() }
            else { photo(); Box(Modifier.weight(1f, fill = false)) { text() } }
        }
    }
}

/** «الأداء»: آخر خمس مباريات لكل فريق بشعار الخصم والنتيجة ملوّنة. */
@Composable
private fun PerformanceCard(match: Match, detail: MatchDetail) {
    Card365(stringResource(R.string.match_performance)) {
        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            FormStrip(detail.homeForm, Modifier.weight(1f))
            Box(Modifier.width(1.dp).height(44.dp).background(MS.hairline))
            FormStrip(detail.awayForm, Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
            listOf(match.homeName.ifBlank { detail.homeName.orEmpty() }, match.awayName.ifBlank { detail.awayName.orEmpty() }).forEach { _ ->
                Text(
                    stringResource(R.string.match_last_five),
                    fontSize = 11.sp,
                    color = MS.textFaint,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun FormStrip(games: List<FormGame>, modifier: Modifier) {
    Row(modifier = modifier.padding(horizontal = 4.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
        games.take(5).forEach { game ->
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                TeamBadge(game.opponent, game.opponentLogo, size = 22)
                Text(
                    game.score,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 1,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(resultColor(game.result))
                        .padding(horizontal = 4.dp, vertical = 1.dp)
                )
            }
        }
    }
}

private fun resultColor(result: String): Color = when (result) {
    "W" -> MS.win
    "L" -> MS.live
    else -> MS.cardHigh
}

/** المواجهات السابقة: شعار كل فريق في طرف، وبينهما انتصاراته والتعادلات. */
@Composable
private fun CompareCard(match: Match, detail: MatchDetail, h2h: HeadToHead) {
    val homeRaw = match.homeName.ifBlank { detail.homeName.orEmpty() }
    val awayRaw = match.awayName.ifBlank { detail.awayName.orEmpty() }
    Card365(stringResource(R.string.match_h2h_title)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 16.dp)
        ) {
            TeamBadge(homeRaw, match.homeBadge ?: detail.homeLogo, size = 40)
            Row(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Tally(h2h.homeWins, stringResource(R.string.match_wins_many))
                Box(Modifier.width(1.dp).height(30.dp).background(MS.hairline))
                Tally(h2h.draws, stringResource(R.string.match_draws_many))
                Box(Modifier.width(1.dp).height(30.dp).background(MS.hairline))
                Tally(h2h.awayWins, stringResource(R.string.match_wins_many))
            }
            TeamBadge(awayRaw, match.awayBadge ?: detail.awayLogo, size = 40)
        }
    }
}

@Composable
private fun Tally(count: Int, label: String) {
    Column(modifier = Modifier.width(72.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("$count", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = MS.text)
        Text(label, fontSize = 11.sp, color = MS.textSecondary)
    }
}

/** آخر المواجهات مباراةً مباراة. */
@Composable
private fun H2HGamesCard(h2h: HeadToHead, arabicNames: Boolean) {
    if (h2h.games.isEmpty()) return
    Card365(stringResource(R.string.match_h2h_last, h2h.games.size)) {
        h2h.games.forEachIndexed { index, game ->
            if (index > 0) Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(1.dp).background(MS.hairline))
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
                Text(
                    game.date?.let { yearDate.format(it) } ?: "",
                    fontSize = 11.sp,
                    color = MS.textFaint,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        ArabicNames.team(game.homeName, arabicNames),
                        fontSize = 13.sp,
                        color = MS.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    TeamBadge(game.homeName, game.homeLogo, size = 22)
                    Text(
                        "${game.homeScore ?: "-"} - ${game.awayScore ?: "-"}",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = MS.text,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.width(56.dp)
                    )
                    TeamBadge(game.awayName, game.awayLogo, size = 22)
                    Text(
                        ArabicNames.team(game.awayName, arabicNames),
                        fontSize = 13.sp,
                        color = MS.text,
                        textAlign = TextAlign.End,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

/** «ترتيب الفريقين»، و«الترتيب كاملاً» يفتح الجدول كله. */
@Composable
private fun StandingsCard(detail: MatchDetail, arabicNames: Boolean) {
    var expanded by remember { mutableStateOf(false) }
    val ours = setOfNotNull(detail.homeId, detail.awayId)
    val rows = if (expanded) detail.standings else detail.standings.filter { it.teamId in ours }
    if (rows.isEmpty()) return
    Card365(stringResource(R.string.standings_both)) {
        Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
            StandingLine(
                rank = "",
                name = detail.competition?.let { ArabicNames.league(it, arabicNames) }.orEmpty(),
                logo = null,
                played = stringResource(R.string.standings_played),
                goalDiff = stringResource(R.string.standings_gd),
                points = stringResource(R.string.standings_points),
                header = true,
                highlight = false
            )
            rows.forEach { row ->
                StandingLine(
                    rank = row.rank.takeIf { it > 0 }?.toString() ?: "",
                    name = ArabicNames.team(row.name, arabicNames),
                    logo = row.logo,
                    played = row.played.toString(),
                    goalDiff = row.goalDiff,
                    points = row.points.toString(),
                    header = false,
                    highlight = row.teamId in ours
                )
            }
        }
        if (detail.standings.size > rows.size || expanded) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(MS.hairline))
            Text(
                stringResource(if (expanded) R.string.standings_show_less else R.string.standings_show_all),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = MS.accent,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(vertical = 11.dp)
            )
        }
    }
}

@Composable
private fun StandingLine(
    rank: String,
    name: String,
    logo: String?,
    played: String,
    goalDiff: String,
    points: String,
    header: Boolean,
    highlight: Boolean
) {
    val color = if (header) MS.textFaint else MS.text
    val size = if (header) 11.sp else 13.sp
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(if (highlight) MS.accent.copy(alpha = 0.14f) else Color.Transparent)
            .padding(horizontal = 6.dp, vertical = if (header) 4.dp else 7.dp)
    ) {
        Text(rank, fontSize = size, color = color, textAlign = TextAlign.Center, modifier = Modifier.width(22.dp))
        if (!header) TeamBadge(name, logo, size = 20)
        Text(
            name,
            fontSize = size,
            fontWeight = if (highlight) FontWeight.Bold else FontWeight.Normal,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Text(played, fontSize = size, color = color, textAlign = TextAlign.Center, modifier = Modifier.width(30.dp))
        // «+33» لا «33+»: الأرقام بإشارتها من اليسار
        Text(
            goalDiff,
            fontSize = size,
            color = color,
            textAlign = TextAlign.Center,
            style = TextStyle(textDirection = TextDirection.Ltr),
            modifier = Modifier.width(38.dp)
        )
        Text(points, fontSize = size, fontWeight = FontWeight.Bold, color = color, textAlign = TextAlign.Center, modifier = Modifier.width(34.dp))
    }
}

// ————— التشكيلة —————

private val shortDate get() = SimpleDateFormat("d/M", Locale.US)
private val yearDate get() = SimpleDateFormat("d/M/yy", Locale.US)

/** تشكيلة فريق واحد على نصف ملعب، وزرّان للتبديل بين الفريقين، ثم البدلاء. */
@Composable
private fun LineupSection(
    match: Match,
    detail: MatchDetail,
    arabicNames: Boolean,
    pending: Boolean,
    chosenSide: Int,
    onSide: (Int) -> Unit
) {
    val home = detail.home
    val away = detail.away
    if (home == null && away == null && pending) {
        Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = MS.accent)
        }
        return
    }
    if (home == null && away == null) {
        // بدأت المباراة ولم تصل رسمية: «تُعلن قبل المباراة بساعة» لا معنى لها الآن
        val started = (detail.status ?: match.status).let { it == MatchStatus.LIVE || it == MatchStatus.FINISHED } ||
            match.kickoff?.let { System.currentTimeMillis() >= it.time } == true
        Notice(stringResource(if (started) R.string.match_lineup_missing else R.string.match_lineup_unavailable))
        return
    }
    val homeRaw = match.homeName.ifBlank { detail.homeName.orEmpty() }
    val awayRaw = match.awayName.ifBlank { detail.awayName.orEmpty() }
    val side = if (chosenSide >= 0) chosenSide else if (home != null) 0 else 1

    TeamToggle(
        home = ArabicNames.team(homeRaw, arabicNames),
        away = ArabicNames.team(awayRaw, arabicNames),
        selected = side,
        onSelect = onSide
    )

    // كما في 365: سحب التشكيلة أفقياً ينقل لتشكيلة الفريق الآخر، وتنزلق إليها
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val threshold = with(LocalDensity.current) { 56.dp.toPx() }
    var drag by remember { mutableFloatStateOf(0f) }
    AnimatedContent(
        targetState = side,
        transitionSpec = {
            val from = if ((targetState > initialState) != rtl) 1 else -1
            (slideInHorizontally(tween(220)) { it * from } togetherWith slideOutHorizontally(tween(220)) { -it * from })
                .using(SizeTransform(clip = true))
        },
        modifier = Modifier
            .fillMaxWidth()
            .pointerInput(side, home != null, away != null) {
                detectHorizontalDragGestures(
                    onDragStart = { drag = 0f },
                    onDragEnd = {
                        val target = if ((drag < 0) != rtl) 1 else 0
                        val exists = if (target == 0) home != null else away != null
                        if (kotlin.math.abs(drag) > threshold && target != side && exists) onSide(target)
                    },
                    onHorizontalDrag = { change, amount ->
                        drag += amount
                        change.consume()
                    }
                )
            },
        label = "lineup-side"
    ) { shown ->
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            LineupTeam(detail, if (shown == 0) home else away, arabicNames)
        }
    }
}

@Composable
private fun LineupTeam(detail: MatchDetail, lineup: TeamLineup?, arabicNames: Boolean) {
    if (lineup == null) {
        Notice(stringResource(R.string.match_lineup_missing_team))
        return
    }
    val color = teamColor(lineup.color, MS.accent)

    if (lineup.isPredicted) {
        Text(
            stringResource(R.string.match_lineup_predicted),
            fontSize = 12.sp,
            color = MS.gold,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(MS.gold.copy(alpha = 0.10f))
                .padding(10.dp)
        )
    }

    TeamPitch(lineup, color, arabicNames)

    lineup.predictedFrom?.let { from ->
        Text(
            stringResource(
                R.string.match_lineup_from,
                ArabicNames.team(from.first, arabicNames),
                from.second?.let { shortDate.format(it) } ?: "–"
            ),
            fontSize = 11.sp,
            color = MS.textSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth()
        )
    }

    CoachCard(lineup.teamId, arabicNames)

    val minutes = remember(detail.events) {
        detail.events.filter { it.kind == EventKind.SUB }.flatMap { event ->
            listOfNotNull(event.player to event.minute, event.other?.let { it to event.minute })
        }.toMap()
    }
    if (lineup.subs.isNotEmpty()) BenchCard(lineup, color, minutes, arabicNames)
}

/** بطاقة المدرب كما في 365: صورته وعلم بلده في زاويتها، واسمه وتحته «المدرب». */
@Composable
private fun CoachCard(teamId: String, arabicNames: Boolean) {
    val coach by produceState<CoachInfo?>(null, teamId, arabicNames) { value = PlayerPhotos.coach(teamId, arabicNames) }
    val info = coach ?: return
    var failed by remember(info.photo) { mutableStateOf(false) }
    Card365(null) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Box(Modifier.size(54.dp)) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier.size(50.dp).align(Alignment.BottomEnd).clip(CircleShape).background(MS.hairline)
                ) {
                    val photo = info.photo?.takeUnless { failed }
                    if (photo != null) {
                        AsyncImage(
                            model = photo,
                            contentDescription = info.name,
                            contentScale = ContentScale.Crop,
                            alignment = Alignment.TopCenter,
                            onError = { failed = true },
                            modifier = Modifier.fillMaxSize()
                        )
                    } else {
                        Icon(Icons.Filled.Person, contentDescription = null, tint = MS.textSecondary, modifier = Modifier.size(28.dp))
                    }
                }
                info.flag?.let { Text(it, fontSize = 15.sp, modifier = Modifier.align(Alignment.TopStart)) }
            }
            Column(modifier = Modifier.padding(start = 12.dp).weight(1f)) {
                Text(info.name, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = MS.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(stringResource(R.string.match_coach), fontSize = 12.sp, color = MS.textSecondary)
            }
        }
    }
}

@Composable
private fun TeamToggle(home: String, away: String, selected: Int, onSelect: (Int) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(MS.card)
            .padding(4.dp)
    ) {
        listOf(home, away).forEachIndexed { index, name ->
            val on = index == selected
            Text(
                name,
                fontSize = 14.sp,
                fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                color = if (on) Color.White else MS.textSecondary,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .background(if (on) MS.accent else Color.Transparent)
                    .clickable { onSelect(index) }
                    .padding(vertical = 9.dp)
            )
        }
    }
}

/**
 * نصف ملعب بمنظور كما في 365: أعرض في الأسفل عند المرمى وأضيق نحو خط المنتصف،
 * والحارس أسفل والمهاجمون أعلى.
 */
@Composable
private fun TeamPitch(lineup: TeamLineup, color: Color, arabic: Boolean) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(0.78f),
        // إحداثيات مطلقة: الملعب لا ينعكس مع اتجاه العربية
        contentAlignment = AbsoluteAlignment.TopLeft
    ) {
        Canvas(Modifier.fillMaxSize()) { drawHalfPitch() }
        val width = maxWidth
        val height = maxHeight
        val rows = remember(lineup) { FormationLayout.rows(lineup) }
        // أسماء اللاعبين لاتينية: داخل واجهة عربية كانت تُقصّ من أولها
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            val keeperY = height * 0.87f
            val frontY = height * 0.11f
            val chipWidth = 84.dp
            rows.forEachIndexed { index, row ->
                val y = if (rows.size == 1) keeperY else keeperY + (frontY - keeperY) * (index.toFloat() / (rows.size - 1))
                row.forEachIndexed { slot, player ->
                    // كل خط مرتّب من يمين الفريق ليساره، والفريق يهاجم للأعلى
                    val fraction = (row.size - slot).toFloat() / (row.size + 1)
                    val x = width / 2 + (width * fraction - width / 2) * pitchScale(y / height)
                    PlayerChip(
                        player = player,
                        teamId = lineup.teamId,
                        color = color,
                        arabic = arabic,
                        modifier = Modifier.absoluteOffset(x = x - chipWidth / 2, y = y - 28.dp).width(chipWidth)
                    )
                }
            }
            lineup.formation?.let {
                Text(
                    it,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    modifier = Modifier.align(AbsoluteAlignment.BottomRight).padding(horizontal = 14.dp, vertical = 10.dp)
                )
            }
        }
    }
}

/** عرض الملعب عند ارتفاع نسبي: ٨٠٪ في الأعلى و١٠٠٪ في الأسفل. */
private fun pitchScale(fraction: Float): Float = 0.80f + 0.20f * fraction.coerceIn(0f, 1f)

private fun DrawScope.drawHalfPitch() {
    val w = size.width
    val h = size.height
    fun at(x: Float, y: Float) = Offset(w / 2 + (x - w / 2) * pitchScale(y / h), y)
    fun quad(left: Float, top: Float, right: Float, bottom: Float) = Path().apply {
        moveTo(at(left, top).x, top)
        lineTo(at(right, top).x, top)
        lineTo(at(right, bottom).x, bottom)
        lineTo(at(left, bottom).x, bottom)
        close()
    }
    // العشب بأشرطة أفقية
    drawPath(quad(0f, 0f, w, h), MS.pitch)
    val stripes = 8
    for (i in 0 until stripes) {
        if (i % 2 == 0) drawPath(quad(0f, h * i / stripes, w, h * (i + 1) / stripes), MS.pitchStripe)
    }
    val line = Color.White.copy(alpha = 0.38f)
    val stroke = Stroke(width = 1.5.dp.toPx())
    val inset = 12.dp.toPx()
    // الإطار وخط المنتصف في الأعلى
    drawPath(quad(inset, inset, w - inset, h - inset), line, style = stroke)
    fun arc(cx: Float, cy: Float, radius: Float, from: Float, to: Float) {
        val path = Path()
        val steps = 32
        for (step in 0..steps) {
            val angle = Math.toRadians((from + (to - from) * step / steps).toDouble())
            val point = at(cx + radius * kotlin.math.cos(angle).toFloat(), cy + radius * kotlin.math.sin(angle).toFloat())
            if (step == 0) path.moveTo(point.x, point.y) else path.lineTo(point.x, point.y)
        }
        drawPath(path, line, style = stroke)
    }
    // نصف دائرة الوسط تحت خط المنتصف
    arc(w / 2, inset, w * 0.15f, 0f, 180f)
    // منطقة الجزاء ومنطقة المرمى وعلامة الجزاء في الأسفل
    val bottom = h - inset
    val boxH = h * 0.19f
    val goalH = h * 0.07f
    drawPath(quad(w * 0.19f, bottom - boxH, w * 0.81f, bottom), line, style = stroke)
    drawPath(quad(w * 0.35f, bottom - goalH, w * 0.65f, bottom), line, style = stroke)
    val spot = bottom - boxH * 0.68f
    drawCircle(line, radius = 2.5.dp.toPx(), center = at(w / 2, spot))
    // قوس منطقة الجزاء خارج المنطقة فقط
    val radius = w * 0.12f
    val outside = Math.toDegrees(kotlin.math.asin(((spot - (bottom - boxH)) / radius).coerceIn(-1f, 1f).toDouble())).toFloat()
    arc(w / 2, spot, radius, 180f + outside, 360f - outside)
}

/**
 * لاعب كما في 365: صورته في دائرة بيضاء، ورقمه في الزاوية العليا اليسرى وعلم
 * بلده في اليمنى، واسمه تحتها. بلا صورة تبقى دائرة بلون فريقه ورقمه.
 */
@Composable
private fun PlayerChip(
    player: LineupPlayer,
    teamId: String?,
    color: Color,
    arabic: Boolean,
    modifier: Modifier,
    size: Dp = 42.dp,
    showPosition: Boolean = false
) {
    val info by produceState(PlayerPhotos.cached(player), player.id) {
        // ما في الملف المُعدّ فوراً (الصورة والعلم والمركز)، ثم ما يجده البحث من الجهاز
        if (value == null) PlayerPhotos.ready(player, teamId)?.let { value = it }
        value = PlayerPhotos.info(player, teamId)
    }
    // صورة لم تُحمَّل (رابط معطوب أو خادم رفض): الرقم في دائرة الفريق بدل دائرة فارغة
    var failed by remember(info?.photo) { mutableStateOf(false) }
    val photo = info?.photo?.takeUnless { failed }
    val numberColor = if (color.luminance() > 0.55f) Color(0xFF0B0F18) else Color.White
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(modifier = Modifier.size(size + 14.dp)) {
            Box(
                modifier = Modifier
                    .size(size)
                    .align(Alignment.Center)
                    .clip(CircleShape)
                    .background(if (photo != null) Color(0xFFE6E8EC) else color)
                    .border(2.dp, Color.White, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                if (photo != null) {
                    AsyncImage(
                        model = photo,
                        contentDescription = player.name,
                        contentScale = ContentScale.Crop,
                        alignment = Alignment.TopCenter,
                        onError = { failed = true },
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Text(player.number ?: "", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = numberColor)
                }
            }
            if (photo != null && !player.number.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .align(AbsoluteAlignment.TopLeft)
                        .size(17.dp)
                        .clip(CircleShape)
                        .background(Color.White)
                        .border(1.dp, Color(0xFFCDD0D6), CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Text(player.number, fontSize = 9.sp, lineHeight = 9.sp, fontWeight = FontWeight.Bold, color = Color(0xFF111111))
                }
            }
            info?.flag?.let {
                Text(it, fontSize = 13.sp, lineHeight = 14.sp, modifier = Modifier.align(AbsoluteAlignment.TopRight))
            }
            PlayerMarks(player)
        }
        // الاسم العربي كما في 365 (لعرب اللاعبين وغيرهم)، والإنجليزي إن لم يُعرف بعد
        Text(
            info?.arabicShort?.takeIf { arabic } ?: player.shortName,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            style = TextStyle(
                shadow = Shadow(Color.Black.copy(alpha = 0.7f), Offset(0f, 1f), 4f),
                textDirection = TextDirection.Content
            )
        )
        if (showPosition) {
            info?.position?.let {
                Text(
                    it,
                    fontSize = 11.sp,
                    color = MS.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    style = TextStyle(textDirection = TextDirection.Content)
                )
            }
        }
    }
}

/** الأهداف أسفل يسار الدائرة، والبطاقة أسفل يمينها، وسهم الخروج فوقها. */
@Composable
private fun BoxScope.PlayerMarks(player: LineupPlayer) {
    val goals = player.goals + player.ownGoals
    if (goals > 0) {
        Text(
            if (goals > 1) "⚽$goals" else "⚽",
            fontSize = 10.sp,
            modifier = Modifier.align(AbsoluteAlignment.BottomLeft)
        )
    }
    if (player.red > 0 || player.yellow > 0) {
        Box(
            modifier = Modifier
                .align(AbsoluteAlignment.BottomRight)
                .padding(end = 3.dp, bottom = 2.dp)
                .size(width = 8.dp, height = 11.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(if (player.red > 0) MS.live else MS.gold)
        )
    }
    if (player.subbedOut) {
        Text(
            "↓",
            fontSize = 12.sp,
            fontWeight = FontWeight.ExtraBold,
            color = MS.live,
            modifier = Modifier.align(AbsoluteAlignment.BottomRight).padding(end = if (player.red > 0 || player.yellow > 0) 12.dp else 0.dp)
        )
    }
}

/** «مقاعد البدلاء» شبكة من ثلاثة أعمدة بفواصل، وتحت كل اسم مركزه. */
@Composable
private fun BenchCard(lineup: TeamLineup, color: Color, minutes: Map<String, String>, arabic: Boolean) {
    Card365(stringResource(R.string.match_subs)) {
        Column(Modifier.padding(vertical = 8.dp)) {
            lineup.subs.chunked(3).forEach { row ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    row.forEachIndexed { index, player ->
                        if (index > 0) Box(Modifier.width(1.dp).height(56.dp).background(MS.hairline))
                        Column(
                            modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            // الأسماء لاتينية: من اليسار حتى لا تُقصّ من أولها
                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                PlayerChip(player, lineup.teamId, color, arabic, Modifier.fillMaxWidth(), size = 46.dp, showPosition = true)
                            }
                            if (player.subbedIn) {
                                Text(
                                    "↑ " + stringResource(R.string.match_sub_in_at, minutes[player.name] ?: ""),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = MS.win,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                    repeat(3 - row.size) {
                        Box(Modifier.width(1.dp).height(56.dp))
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

private fun teamColor(hex: String?, fallback: Color): Color {
    val value = hex?.trim()?.removePrefix("#")?.takeIf { it.length == 6 }?.toLongOrNull(16) ?: return fallback
    val color = Color(0xFF000000 or value)
    // الأخضر القريب من لون العشب يختفي على الملعب
    return if (colorsClash(color, MS.pitch)) fallback else color
}

private fun colorsClash(a: Color, b: Color): Boolean {
    val dr = a.red - b.red
    val dg = a.green - b.green
    val db = a.blue - b.blue
    return dr * dr + dg * dg + db * db < 0.06f
}

// ————— الأحداث —————

@Composable
private fun EventsSection(detail: MatchDetail, arabicNames: Boolean) {
    if (detail.events.isEmpty()) {
        Notice(stringResource(R.string.match_no_events))
        return
    }
    // أسماء اللاعبين بالعربية من ملفي الفريقين، كما يعرضها 365
    val names by produceState(emptyMap<String, String>(), detail.homeId, detail.awayId, arabicNames) {
        value = if (arabicNames) PlayerPhotos.arabicNames(listOf(detail.homeId, detail.awayId)) else emptyMap()
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MS.card)
            .padding(vertical = 6.dp)
    ) {
        // الأحدث أولاً
        detail.events.asReversed().forEach { event ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.weight(1f)) { if (event.isHome) EventContent(event, names, alignEnd = false) }
                Text(
                    event.minute,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = MS.textSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .width(48.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MS.cardHigh)
                        .padding(vertical = 4.dp)
                )
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                    if (!event.isHome) EventContent(event, names, alignEnd = true)
                }
            }
        }
    }
}

@Composable
private fun EventContent(event: MatchEvent, names: Map<String, String>, alignEnd: Boolean) {
    val player = event.playerId?.let(names::get) ?: event.player
    val other = event.otherId?.let(names::get) ?: event.other
    val secondary = when (event.kind) {
        EventKind.GOAL -> other?.let { stringResource(R.string.match_assist, it) }
        EventKind.PENALTY_GOAL -> stringResource(R.string.match_event_penalty)
        EventKind.OWN_GOAL -> stringResource(R.string.match_event_own_goal)
        EventKind.PENALTY_MISSED -> stringResource(R.string.match_event_penalty_missed)
        EventKind.RED -> stringResource(R.string.match_event_red)
        EventKind.SUB -> other?.let { stringResource(R.string.match_sub_out, it) }
        EventKind.YELLOW -> null
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (!alignEnd) EventIcon(event.kind)
        Column(horizontalAlignment = if (alignEnd) Alignment.End else Alignment.Start) {
            Text(
                player,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (event.kind == EventKind.SUB) MS.accent else MS.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (secondary != null) {
                Text(
                    secondary,
                    fontSize = 11.sp,
                    color = if (event.kind == EventKind.SUB) MS.live.copy(alpha = 0.85f) else MS.textFaint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        if (alignEnd) EventIcon(event.kind)
    }
}

@Composable
private fun EventIcon(kind: EventKind) {
    Box(modifier = Modifier.size(22.dp), contentAlignment = Alignment.Center) {
        when (kind) {
            EventKind.GOAL, EventKind.PENALTY_GOAL, EventKind.OWN_GOAL -> Text("⚽", fontSize = 15.sp)
            EventKind.PENALTY_MISSED -> Text("✕", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = MS.live)
            EventKind.YELLOW, EventKind.RED -> Box(
                Modifier.size(width = 11.dp, height = 15.dp).clip(RoundedCornerShape(2.dp))
                    .background(if (kind == EventKind.RED) MS.live else MS.gold)
            )
            EventKind.SUB -> Text("⇅", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = MS.accent)
        }
    }
}

// ————— الإحصائيات —————

@Composable
private fun StatsSection(detail: MatchDetail) {
    if (detail.stats.isEmpty()) {
        Notice(stringResource(R.string.match_no_stats))
        return
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MS.card)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        detail.stats.forEach { stat ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stat.home, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = MS.text, modifier = Modifier.width(56.dp))
                    Text(
                        statLabel(stat.key),
                        fontSize = 12.sp,
                        color = MS.textSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f)
                    )
                    Text(stat.away, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = MS.text, textAlign = TextAlign.End, modifier = Modifier.width(56.dp))
                }
                val total = stat.homeValue + stat.awayValue
                val share = if (total > 0) (stat.homeValue / total).toFloat() else 0.5f
                Row(
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    val homeLeads = stat.homeValue >= stat.awayValue
                    if (share > 0f) Box(
                        Modifier.weight(share).fillMaxSize()
                            .background(if (homeLeads) MS.accent else MS.accent.copy(alpha = 0.35f))
                    )
                    if (share < 1f) Box(
                        Modifier.weight(1f - share).fillMaxSize()
                            .background(if (!homeLeads || stat.homeValue == stat.awayValue) MS.text.copy(alpha = 0.75f) else MS.text.copy(alpha = 0.25f))
                    )
                }
            }
        }
    }
}

@Composable
private fun statLabel(key: String): String = stringResource(
    when (key) {
        "possessionPct" -> R.string.stat_possessionPct
        "totalShots" -> R.string.stat_totalShots
        "shotsOnTarget" -> R.string.stat_shotsOnTarget
        "wonCorners" -> R.string.stat_wonCorners
        "foulsCommitted" -> R.string.stat_foulsCommitted
        "offsides" -> R.string.stat_offsides
        "saves" -> R.string.stat_saves
        "yellowCards" -> R.string.stat_yellowCards
        else -> R.string.stat_redCards
    }
)

// ————— وجهاً لوجه —————

@Composable
private fun HeadToHeadSection(match: Match, detail: MatchDetail, arabicNames: Boolean) {
    val h2h = detail.headToHead
    if (h2h == null && detail.homeForm.isEmpty() && detail.awayForm.isEmpty()) {
        Notice(stringResource(R.string.match_no_form))
        return
    }
    h2h?.let {
        CompareCard(match, detail, it)
        H2HGamesCard(it, arabicNames)
    }
    FormCard(match.homeName.ifBlank { detail.homeName.orEmpty() }, match.homeBadge ?: detail.homeLogo, detail.homeForm, arabicNames)
    FormCard(match.awayName.ifBlank { detail.awayName.orEmpty() }, match.awayBadge ?: detail.awayLogo, detail.awayForm, arabicNames)
}

// ————— آخر المباريات —————

@Composable
private fun FormCard(rawName: String, badge: String?, games: List<FormGame>, arabicNames: Boolean) {
    if (games.isEmpty()) return
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MS.card)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TeamBadge(rawName, badge, size = 24)
            Text(
                ArabicNames.team(rawName, arabicNames),
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = MS.text,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            games.forEach { ResultPill(it.result) }
        }
        games.forEach { game ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    game.date?.let { shortDate.format(it) } ?: "",
                    fontSize = 11.sp,
                    color = MS.textFaint,
                    modifier = Modifier.width(36.dp)
                )
                TeamBadge(game.opponent, game.opponentLogo, size = 20)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        ArabicNames.team(game.opponent, arabicNames),
                        fontSize = 13.sp,
                        color = MS.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    game.competition?.let {
                        Text(ArabicNames.league(it, arabicNames), fontSize = 10.sp, color = MS.textFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Text(game.score, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MS.text)
                ResultPill(game.result)
            }
        }
    }
}

@Composable
private fun ResultPill(result: String) {
    val (label, color) = when (result) {
        "W" -> stringResource(R.string.form_W) to MS.win
        "L" -> stringResource(R.string.form_L) to MS.live
        else -> stringResource(R.string.form_D) to MS.textFaint
    }
    Box(
        modifier = Modifier.size(20.dp).clip(RoundedCornerShape(5.dp)).background(color),
        contentAlignment = Alignment.Center
    ) {
        Text(label, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White)
    }
}

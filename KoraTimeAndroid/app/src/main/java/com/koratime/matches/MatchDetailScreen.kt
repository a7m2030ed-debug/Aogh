package com.koratime.matches

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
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
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.koratime.R
import com.koratime.core.ArabicNames
import com.koratime.core.KTDate
import com.koratime.ui.KT
import com.koratime.ui.LiveBadge
import java.text.SimpleDateFormat
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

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

    LaunchedEffect(eventId, attempt) {
        if (eventId == null) return@LaunchedEffect
        while (true) {
            val live = (detail?.status ?: match.status) == MatchStatus.LIVE
            try {
                detail = MatchDetailLoader.load(eventId, match.kickoff, live, detail)
                failed = false
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (detail == null) failed = true
            }
            // أثناء المباراة كل نصف دقيقة، وقبلها كل دقيقتين لأن التشكيلة قد تُعلن
            val nowLive = (detail?.status ?: match.status) == MatchStatus.LIVE
            delay(if (nowLive) 30_000 else 120_000)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(KT.bg)
            // الصفحة فوق جدول المباريات: لا تمرّر لمسة لما تحتها
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent().changes.forEach { it.consume() }
                }
            }
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back), tint = KT.text)
            }
            Text(
                ArabicNames.league(match.competition.ifBlank { detail?.competition.orEmpty() }, arabicNames),
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = KT.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Scoreboard(match, detail, arabicNames)

            when {
                eventId == null -> Notice(stringResource(R.string.match_details_unavailable))
                detail == null && failed -> Notice(stringResource(R.string.match_details_error)) {
                    failed = false
                    attempt++
                }
                detail == null -> Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = KT.accent)
                }
                else -> {
                    val current = detail!!
                    SectionTabs(section) { section = it }
                    when (section) {
                        0 -> LineupSection(match, current, arabicNames)
                        1 -> EventsSection(current)
                        2 -> StatsSection(current)
                        else -> FormSection(match, current, arabicNames)
                    }
                }
            }
        }
    }
}

// ————— الرأس —————

@Composable
private fun Scoreboard(match: Match, detail: MatchDetail?, arabicNames: Boolean) {
    val status = detail?.status ?: match.status
    val homeScore = detail?.homeScore ?: match.homeScore
    val awayScore = detail?.awayScore ?: match.awayScore
    val kickoff = match.kickoff ?: detail?.kickoff
    val homeRaw = match.homeName.ifBlank { detail?.homeName.orEmpty() }
    val awayRaw = match.awayName.ifBlank { detail?.awayName.orEmpty() }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(KT.card)
            .border(1.dp, if (status == MatchStatus.LIVE) KT.live.copy(alpha = 0.35f) else KT.hairline, RoundedCornerShape(18.dp))
            .padding(vertical = 16.dp, horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ScoreTeam(ArabicNames.team(homeRaw, arabicNames), homeRaw, match.homeBadge ?: detail?.homeLogo, Modifier.weight(1f))
        Column(
            modifier = Modifier.width(110.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (homeScore != null && awayScore != null && status != MatchStatus.SCHEDULED) {
                Text(
                    "$homeScore − $awayScore",
                    fontSize = 30.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = if (status == MatchStatus.LIVE) KT.accent else KT.text
                )
            } else {
                Text(
                    kickoff?.let { KTDate.time(it) } ?: "–",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    color = KT.text
                )
            }
            when (status) {
                MatchStatus.LIVE -> LiveBadge(text = detail?.clock ?: match.progress ?: stringResource(R.string.status_live))
                MatchStatus.SCHEDULED -> Text(
                    kickoff?.let { KTDate.dayLabel(it) } ?: status.label,
                    fontSize = 12.sp,
                    color = KT.textSecondary
                )
                else -> Text(status.label, fontSize = 12.sp, color = KT.textFaint)
            }
        }
        ScoreTeam(ArabicNames.team(awayRaw, arabicNames), awayRaw, match.awayBadge ?: detail?.awayLogo, Modifier.weight(1f))
    }
}

@Composable
private fun ScoreTeam(name: String, rawName: String, badge: String?, modifier: Modifier) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TeamBadge(rawName, badge, size = 54)
        Text(
            name,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = KT.text,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SectionTabs(selected: Int, onSelect: (Int) -> Unit) {
    val titles = listOf(
        R.string.match_tab_lineups, R.string.match_tab_events,
        R.string.match_tab_stats, R.string.match_tab_form
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(KT.card)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        titles.forEachIndexed { index, title ->
            val on = index == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (on) KT.accent.copy(alpha = 0.16f) else Color.Transparent)
                    .clickable { onSelect(index) }
                    .padding(vertical = 9.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    stringResource(title),
                    fontSize = 12.sp,
                    fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                    color = if (on) KT.accent else KT.textSecondary,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun Notice(text: String, onRetry: (() -> Unit)? = null) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(KT.card)
            .padding(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(text, fontSize = 13.sp, color = KT.textSecondary, textAlign = TextAlign.Center)
        if (onRetry != null) {
            Text(
                stringResource(R.string.retry),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = KT.accent,
                modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { onRetry() }.padding(8.dp)
            )
        }
    }
}

// ————— التشكيلة —————

private val shortDate get() = SimpleDateFormat("d/M", Locale.US)

@Composable
private fun LineupSection(match: Match, detail: MatchDetail, arabicNames: Boolean) {
    val home = detail.home
    val away = detail.away
    if (home == null && away == null) {
        Notice(stringResource(R.string.match_lineup_unavailable))
        return
    }
    val homeRaw = match.homeName.ifBlank { detail.homeName.orEmpty() }
    val awayRaw = match.awayName.ifBlank { detail.awayName.orEmpty() }
    val homeColor = teamColor(home?.color, KT.accent)
    val awayColor = teamColor(away?.color, Color(0xFFF2F2F2)).let {
        // لونان متقاربان على ملعب واحد يُربكان: الضيف يأخذ الأبيض حينها
        if (colorsClash(it, homeColor)) Color(0xFFF2F2F2) else it
    }

    if (home?.isPredicted == true || away?.isPredicted == true) {
        Text(
            stringResource(R.string.match_lineup_predicted),
            fontSize = 12.sp,
            color = KT.gold,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(KT.gold.copy(alpha = 0.10f))
                .padding(10.dp)
        )
    }

    // الضيف في الأعلى يهاجم للأسفل، والمضيف في الأسفل يهاجم للأعلى
    TeamStrip(awayRaw, match.awayBadge ?: detail.awayLogo, away, arabicNames)
    Pitch(home = home, away = away, homeColor = homeColor, awayColor = awayColor)
    TeamStrip(homeRaw, match.homeBadge ?: detail.homeLogo, home, arabicNames)

    val minutes = remember(detail.events) {
        detail.events.filter { it.kind == EventKind.SUB }.flatMap { event ->
            listOfNotNull(event.player to event.minute, event.other?.let { it to event.minute })
        }.toMap()
    }
    if (home != null && home.subs.isNotEmpty()) SubsList(homeRaw, home, minutes, arabicNames)
    if (away != null && away.subs.isNotEmpty()) SubsList(awayRaw, away, minutes, arabicNames)
}

@Composable
private fun TeamStrip(rawName: String, badge: String?, lineup: TeamLineup?, arabicNames: Boolean) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)
    ) {
        TeamBadge(rawName, badge, size = 24)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                ArabicNames.team(rawName, arabicNames),
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = KT.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val from = lineup?.predictedFrom
            val note = when {
                lineup == null -> stringResource(R.string.match_lineup_missing_team)
                from != null -> stringResource(
                    R.string.match_lineup_from,
                    ArabicNames.team(from.first, arabicNames),
                    from.second?.let { shortDate.format(it) } ?: "–"
                )
                else -> null
            }
            if (note != null) Text(note, fontSize = 11.sp, color = if (from != null) KT.gold else KT.textFaint, maxLines = 2)
        }
        lineup?.formation?.let {
            Text(
                it,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = KT.accent,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(KT.accent.copy(alpha = 0.12f))
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            )
        }
    }
}

@Composable
private fun Pitch(home: TeamLineup?, away: TeamLineup?, homeColor: Color, awayColor: Color) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(0.56f)
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xFF1B6436)),
        // إحداثيات مطلقة: الملعب لا ينعكس مع اتجاه العربية
        contentAlignment = AbsoluteAlignment.TopLeft
    ) {
        Canvas(Modifier.fillMaxSize()) { drawPitch() }
        val width = maxWidth
        val height = maxHeight
        // أسماء اللاعبين لاتينية: داخل واجهة عربية كانت تُقصّ من أولها
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            away?.let { TeamOnPitch(it, top = true, width = width, height = height, color = awayColor) }
            home?.let { TeamOnPitch(it, top = false, width = width, height = height, color = homeColor) }
        }
    }
}

private fun DrawScope.drawPitch() {
    val w = size.width
    val h = size.height
    // خطوط عشبية أفقية
    val stripes = 12
    for (i in 0 until stripes) {
        if (i % 2 == 0) drawRect(
            Color(0xFF20703D),
            topLeft = Offset(0f, h * i / stripes),
            size = Size(w, h / stripes)
        )
    }
    val line = Color.White.copy(alpha = 0.32f)
    val stroke = Stroke(width = 1.5.dp.toPx())
    val inset = 8.dp.toPx()
    drawRect(line, topLeft = Offset(inset, inset), size = Size(w - 2 * inset, h - 2 * inset), style = stroke)
    drawLine(line, Offset(inset, h / 2), Offset(w - inset, h / 2), strokeWidth = stroke.width)
    drawCircle(line, radius = w * 0.13f, center = Offset(w / 2, h / 2), style = stroke)
    drawCircle(line, radius = 2.5.dp.toPx(), center = Offset(w / 2, h / 2))
    val boxW = w * 0.58f
    val boxH = h * 0.13f
    val goalW = w * 0.28f
    val goalH = h * 0.05f
    for (top in listOf(true, false)) {
        val y = if (top) inset else h - inset
        val dir = if (top) 1 else -1
        drawRect(line, topLeft = Offset((w - boxW) / 2, if (top) y else y - boxH), size = Size(boxW, boxH), style = stroke)
        drawRect(line, topLeft = Offset((w - goalW) / 2, if (top) y else y - goalH), size = Size(goalW, goalH), style = stroke)
        drawCircle(line, radius = 2.dp.toPx(), center = Offset(w / 2, y + dir * boxH * 0.72f))
    }
}

@Composable
private fun TeamOnPitch(lineup: TeamLineup, top: Boolean, width: Dp, height: Dp, color: Color) {
    val rows = remember(lineup) { FormationLayout.rows(lineup) }
    if (rows.isEmpty()) return
    // الحارس قرب المرمى وآخر خط قرب منتصف الملعب
    val keeperY = if (top) height * 0.055f else height * 0.945f
    val frontY = if (top) height * 0.445f else height * 0.555f
    val chipWidth = 74.dp
    rows.forEachIndexed { index, row ->
        val y = if (rows.size == 1) keeperY else keeperY + (frontY - keeperY) * (index.toFloat() / (rows.size - 1))
        row.forEachIndexed { slot, player ->
            // كل خط مرتّب من يمين الفريق ليساره. المضيف يهاجم للأعلى فيمينه يمين
            // الشاشة، والضيف يهاجم للأسفل فيمينه يسار الشاشة.
            val fraction = if (top) (slot + 1f) / (row.size + 1) else (row.size - slot).toFloat() / (row.size + 1)
            PlayerChip(
                player = player,
                color = color,
                modifier = Modifier.absoluteOffset(x = width * fraction - chipWidth / 2, y = y - 18.dp).width(chipWidth)
            )
        }
    }
}

@Composable
private fun PlayerChip(player: LineupPlayer, color: Color, modifier: Modifier) {
    val numberColor = if (color.luminance() > 0.55f) Color(0xFF0B1F17) else Color.White
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(modifier = Modifier.size(36.dp)) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .align(Alignment.Center)
                    .clip(CircleShape)
                    .background(color)
                    .border(1.5.dp, Color.White.copy(alpha = 0.85f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Text(player.number ?: "", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = numberColor)
            }
            // الأهداف أعلى الدائرة، والبطاقة في الزاوية الأخرى، وسهم الخروج أسفلها
            val goals = player.goals + player.ownGoals
            if (goals > 0) {
                Text(
                    if (goals > 1) "⚽$goals" else "⚽",
                    fontSize = 10.sp,
                    modifier = Modifier.align(AbsoluteAlignment.TopRight)
                )
            }
            if (player.red > 0 || player.yellow > 0) {
                Box(
                    modifier = Modifier
                        .align(AbsoluteAlignment.TopLeft)
                        .padding(start = 3.dp, top = 2.dp)
                        .size(width = 8.dp, height = 11.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(if (player.red > 0) KT.live else KT.gold)
                )
            }
            if (player.subbedOut) {
                Text(
                    "↓",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = KT.live,
                    modifier = Modifier.align(AbsoluteAlignment.BottomRight)
                )
            }
        }
        Text(
            player.shortName,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(Color.Black.copy(alpha = 0.35f))
                .padding(horizontal = 4.dp, vertical = 1.dp)
        )
    }
}

@Composable
private fun SubsList(rawName: String, lineup: TeamLineup, minutes: Map<String, String>, arabicNames: Boolean) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(KT.card)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            "${stringResource(R.string.match_subs)} · ${ArabicNames.team(rawName, arabicNames)}",
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            color = KT.text
        )
        lineup.subs.forEach { player ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    player.number ?: "",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = KT.textSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.width(24.dp)
                )
                Text(player.name, fontSize = 13.sp, color = KT.text, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (player.goals > 0) Text("⚽".repeat(player.goals.coerceAtMost(3)), fontSize = 11.sp)
                if (player.red > 0 || player.yellow > 0) {
                    Box(
                        Modifier.size(width = 8.dp, height = 11.dp).clip(RoundedCornerShape(2.dp))
                            .background(if (player.red > 0) KT.live else KT.gold)
                    )
                }
                if (player.subbedIn) {
                    Text(
                        "↑ " + stringResource(R.string.match_sub_in_at, minutes[player.name] ?: ""),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = KT.accent
                    )
                }
            }
        }
    }
}

private fun teamColor(hex: String?, fallback: Color): Color {
    val value = hex?.trim()?.removePrefix("#")?.takeIf { it.length == 6 }?.toLongOrNull(16) ?: return fallback
    val color = Color(0xFF000000 or value)
    // الأخضر القريب من لون العشب يختفي على الملعب
    return if (colorsClash(color, Color(0xFF1B6436))) fallback else color
}

private fun colorsClash(a: Color, b: Color): Boolean {
    val dr = a.red - b.red
    val dg = a.green - b.green
    val db = a.blue - b.blue
    return dr * dr + dg * dg + db * db < 0.06f
}

// ————— الأحداث —————

@Composable
private fun EventsSection(detail: MatchDetail) {
    if (detail.events.isEmpty()) {
        Notice(stringResource(R.string.match_no_events))
        return
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(KT.card)
            .padding(vertical = 6.dp)
    ) {
        // الأحدث أولاً
        detail.events.asReversed().forEach { event ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.weight(1f)) { if (event.isHome) EventContent(event, alignEnd = false) }
                Text(
                    event.minute,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = KT.textSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .width(48.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(KT.cardHigh)
                        .padding(vertical = 4.dp)
                )
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                    if (!event.isHome) EventContent(event, alignEnd = true)
                }
            }
        }
    }
}

@Composable
private fun EventContent(event: MatchEvent, alignEnd: Boolean) {
    val secondary = when (event.kind) {
        EventKind.GOAL -> event.other?.let { stringResource(R.string.match_assist, it) }
        EventKind.PENALTY_GOAL -> stringResource(R.string.match_event_penalty)
        EventKind.OWN_GOAL -> stringResource(R.string.match_event_own_goal)
        EventKind.PENALTY_MISSED -> stringResource(R.string.match_event_penalty_missed)
        EventKind.RED -> stringResource(R.string.match_event_red)
        EventKind.SUB -> event.other?.let { stringResource(R.string.match_sub_out, it) }
        EventKind.YELLOW -> null
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (!alignEnd) EventIcon(event.kind)
        Column(horizontalAlignment = if (alignEnd) Alignment.End else Alignment.Start) {
            Text(
                event.player,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (event.kind == EventKind.SUB) KT.accent else KT.text,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (secondary != null) {
                Text(
                    secondary,
                    fontSize = 11.sp,
                    color = if (event.kind == EventKind.SUB) KT.live.copy(alpha = 0.85f) else KT.textFaint,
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
            EventKind.PENALTY_MISSED -> Text("✕", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = KT.live)
            EventKind.YELLOW, EventKind.RED -> Box(
                Modifier.size(width = 11.dp, height = 15.dp).clip(RoundedCornerShape(2.dp))
                    .background(if (kind == EventKind.RED) KT.live else KT.gold)
            )
            EventKind.SUB -> Text("⇅", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = KT.accent)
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
            .background(KT.card)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        detail.stats.forEach { stat ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stat.home, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = KT.text, modifier = Modifier.width(56.dp))
                    Text(
                        statLabel(stat.key),
                        fontSize = 12.sp,
                        color = KT.textSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f)
                    )
                    Text(stat.away, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = KT.text, textAlign = TextAlign.End, modifier = Modifier.width(56.dp))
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
                            .background(if (homeLeads) KT.accent else KT.accent.copy(alpha = 0.35f))
                    )
                    if (share < 1f) Box(
                        Modifier.weight(1f - share).fillMaxSize()
                            .background(if (!homeLeads || stat.homeValue == stat.awayValue) Color.White.copy(alpha = 0.75f) else Color.White.copy(alpha = 0.25f))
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

// ————— آخر المباريات —————

@Composable
private fun FormSection(match: Match, detail: MatchDetail, arabicNames: Boolean) {
    if (detail.homeForm.isEmpty() && detail.awayForm.isEmpty()) {
        Notice(stringResource(R.string.match_no_form))
        return
    }
    FormCard(match.homeName.ifBlank { detail.homeName.orEmpty() }, match.homeBadge ?: detail.homeLogo, detail.homeForm, arabicNames)
    FormCard(match.awayName.ifBlank { detail.awayName.orEmpty() }, match.awayBadge ?: detail.awayLogo, detail.awayForm, arabicNames)
}

@Composable
private fun FormCard(rawName: String, badge: String?, games: List<FormGame>, arabicNames: Boolean) {
    if (games.isEmpty()) return
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(KT.card)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TeamBadge(rawName, badge, size = 24)
            Text(
                ArabicNames.team(rawName, arabicNames),
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                color = KT.text,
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
                    color = KT.textFaint,
                    modifier = Modifier.width(36.dp)
                )
                TeamBadge(game.opponent, game.opponentLogo, size = 20)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        ArabicNames.team(game.opponent, arabicNames),
                        fontSize = 13.sp,
                        color = KT.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    game.competition?.let {
                        Text(ArabicNames.league(it, arabicNames), fontSize = 10.sp, color = KT.textFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Text(game.score, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = KT.text)
                ResultPill(game.result)
            }
        }
    }
}

@Composable
private fun ResultPill(result: String) {
    val (label, color) = when (result) {
        "W" -> stringResource(R.string.form_W) to KT.accent
        "L" -> stringResource(R.string.form_L) to KT.live
        else -> stringResource(R.string.form_D) to KT.textFaint
    }
    Box(
        modifier = Modifier.size(20.dp).clip(RoundedCornerShape(5.dp)).background(color),
        contentAlignment = Alignment.Center
    ) {
        Text(label, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.White)
    }
}

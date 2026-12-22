package com.koratime.matches

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.res.stringResource
import coil.compose.AsyncImage
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.koratime.core.ArabicNames
import com.koratime.core.KTDate
import com.koratime.R
import com.koratime.ui.KT
import com.koratime.ui.KTMessage
import com.koratime.ui.LiveBadge
import com.koratime.ui.SectionTitle
import java.util.Date
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.delay

@Composable
fun MatchesScreen(
    model: MatchesViewModel,
    arabicNames: Boolean,
    onOpenMatch: (Match) -> Unit
) {
    LaunchedEffect(Unit) { model.loadIfNeeded() }

    // التحديث كل دقيقة ما دامت الشاشة ظاهرة فقط: كان يستمر في تبويب آخر
    // والتطبيق في الخلفية، فيستهلك النت والبطارية بلا فائدة.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> model.startLiveUpdates()
                Lifecycle.Event.ON_STOP -> model.stopLiveUpdates()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            model.stopLiveUpdates()
        }
    }

    var showCalendar by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxWidth()) {
        SectionTitle(
            title = stringResource(R.string.matches_title),
            subtitle = when {
                model.liveCount > 0 -> stringResource(R.string.matches_live_now, model.liveCount)
                model.lastUpdated != null -> stringResource(R.string.last_updated, KTDate.time(model.lastUpdated!!))
                else -> KTDate.dayLabel(model.selectedDay)
            },
            trailing = {
                Row {
                    IconButton(onClick = { showCalendar = true }) {
                        Icon(Icons.Filled.DateRange, contentDescription = stringResource(R.string.pick_date), tint = KT.textSecondary)
                    }
                    IconButton(onClick = { model.refresh() }) {
                        Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.refresh), tint = KT.textSecondary)
                    }
                }
            }
        )

        if (showCalendar) {
            CalendarDialog(
                selected = model.selectedDay,
                onPick = { model.select(it) },
                onDismiss = { showCalendar = false }
            )
        }

        if (model.hasMine && model.query.isBlank()) {
            MineToggle(showAll = model.showAllLeagues, onSelect = { model.showAllLeagues = it })
        }

        DateStrip(
            days = model.days,
            selected = model.selectedDay,
            onSelect = { model.select(it) }
        )

        FilterRow(
            liveOnly = model.liveOnly,
            dayLabel = KTDate.dayLabel(model.selectedDay) +
                (if (model.sections.isNotEmpty()) " · " + matchesCount(model.visibleCount) else ""),
            onSelect = { model.liveOnly = it }
        )

        val sections = model.sections
        val hidden = model.hiddenCount
        when {
            model.isLoading && sections.isEmpty() -> Box(
                modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(color = KT.accent)
            }

            model.errorMessage != null && sections.isEmpty() -> KTMessage(
                title = stringResource(R.string.matches_error),
                message = model.errorMessage,
                actionLabel = stringResource(R.string.retry),
                onAction = { model.refresh() }
            )

            // اليوم فيه مباريات لكن ليست في بطولات المستخدم
            sections.isEmpty() && hidden > 0 -> KTMessage(
                title = stringResource(R.string.no_matches_mine),
                message = stringResource(R.string.hidden_matches_hint, hidden),
                actionLabel = stringResource(R.string.show_all_matches),
                onAction = { model.showAllLeagues = true }
            )

            sections.isEmpty() -> KTMessage(
                title = if (model.liveOnly) stringResource(R.string.no_live_matches) else stringResource(R.string.no_matches_day),
                message = if (model.liveOnly) stringResource(R.string.try_all_hint)
                else stringResource(R.string.pick_another_day)
            )

            else -> LazyColumn(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
            ) {
                model.featured?.let { top ->
                    item(key = "featured") {
                        FeaturedMatch(top, arabicNames) { onOpenMatch(top) }
                        Spacer(Modifier.height(14.dp))
                    }
                }
                // كل بطولة في بطاقة واحدة: رأس بشعارها واسمها، ثم مبارياتها صفوفاً
                sections.forEach { section ->
                    item(key = "header-${section.id}") {
                        CompetitionHeader(section)
                    }
                    itemsIndexed(section.matches, key = { _, match -> match.id }) { index, match ->
                        MatchLine(
                            match = match,
                            arabicNames = arabicNames,
                            last = index == section.matches.lastIndex,
                            onClick = { onOpenMatch(match) }
                        )
                    }
                    item(key = "gap-${section.id}") { Spacer(Modifier.height(12.dp)) }
                }
                item {
                    Text(
                        model.attribution,
                        fontSize = 10.sp,
                        color = KT.textFaint,
                        modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

@Composable
private fun CompetitionHeader(section: MatchSection) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp))
            .background(KT.cardHigh)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        TeamBadge(section.title, section.badge, size = 22)
        Text(
            section.title,
            fontSize = 14.sp,
            fontWeight = FontWeight.Bold,
            color = KT.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (section.liveCount > 0) {
            Text(stringResource(R.string.section_live_count, section.liveCount), fontSize = 11.sp, color = KT.live)
        }
        Text(
            "${section.matches.size}",
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = KT.textFaint,
            modifier = Modifier
                .clip(CircleShape)
                .background(KT.card)
                .padding(horizontal = 8.dp, vertical = 2.dp)
        )
    }
}

/** «مبارياتي» (البطولات المختارة والفرق المفضّلة) أو كل مباريات اليوم. */
@Composable
private fun MineToggle(showAll: Boolean, onSelect: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(KT.card)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        listOf(false to R.string.matches_mine, true to R.string.matches_all).forEach { (all, title) ->
            val on = all == showAll
            Text(
                stringResource(title),
                fontSize = 13.sp,
                fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                color = if (on) KT.accent else KT.textSecondary,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (on) KT.accent.copy(alpha = 0.16f) else androidx.compose.ui.graphics.Color.Transparent)
                    .clickable { onSelect(all) }
                    .padding(vertical = 9.dp)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CalendarDialog(selected: Date, onPick: (Date) -> Unit, onDismiss: () -> Unit) {
    // منتقي التاريخ يعمل بمنتصف ليل UTC، والتطبيق بيوم الجهاز المحلّي
    val state = rememberDatePickerState(initialSelectedDateMillis = localDayToUtc(selected))
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                state.selectedDateMillis?.let { onPick(utcToLocalDay(it)) }
                onDismiss()
            }) { Text(stringResource(R.string.choose)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        }
    ) {
        DatePicker(state = state, showModeToggle = false)
    }
}

private fun localDayToUtc(day: Date): Long {
    val local = Calendar.getInstance().apply { time = day }
    return Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        clear()
        set(local.get(Calendar.YEAR), local.get(Calendar.MONTH), local.get(Calendar.DAY_OF_MONTH))
    }.timeInMillis
}

private fun utcToLocalDay(millis: Long): Date {
    val utc = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = millis }
    return Calendar.getInstance().apply {
        clear()
        set(utc.get(Calendar.YEAR), utc.get(Calendar.MONTH), utc.get(Calendar.DAY_OF_MONTH))
    }.time
}

/** «مباراة واحدة» و«مباراتان» و«٧ مباريات» و«١٥ مباراة». */
@Composable
private fun matchesCount(count: Int): String = when {
    count == 1 -> stringResource(R.string.matches_count_one)
    count == 2 -> stringResource(R.string.matches_count_two)
    count in 3..10 -> stringResource(R.string.matches_count_few, count)
    else -> stringResource(R.string.matches_count_many, count)
}

/** أبرز مباراة في اليوم، أكبر من بقية الصفوف وفيها العدّ التنازلي. */
@Composable
private fun FeaturedMatch(match: Match, arabicNames: Boolean, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(KT.card)
            .border(1.dp, if (match.isLive) KT.live.copy(alpha = 0.45f) else KT.accent.copy(alpha = 0.45f), RoundedCornerShape(18.dp))
            .clickable { onClick() }
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.matches_featured), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = KT.accent)
            Text(
                "· " + match.competitionTitle(arabicNames),
                fontSize = 12.sp,
                color = KT.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            FeaturedTeam(match.homeTitle(arabicNames), match.homeName, match.homeBadge, Modifier.weight(1f))
            Column(
                modifier = Modifier.width(110.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (match.hasScore && match.status != MatchStatus.SCHEDULED) {
                    Text(
                        "${match.homeScore} − ${match.awayScore}",
                        fontSize = 26.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = if (match.isLive) KT.accent else KT.text
                    )
                } else {
                    Text(
                        match.kickoff?.let { KTDate.time(it) } ?: "–",
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        color = KT.text
                    )
                }
                when {
                    match.isLive -> LiveBadge(text = match.progress ?: stringResource(R.string.status_live), compact = true)
                    match.status == MatchStatus.SCHEDULED && match.kickoff != null -> FeaturedCountdown(match.kickoff)
                    else -> Text(match.centerCaption, fontSize = 11.sp, color = KT.textFaint)
                }
            }
            FeaturedTeam(match.awayTitle(arabicNames), match.awayName, match.awayBadge, Modifier.weight(1f))
        }
    }
}

@Composable
private fun FeaturedTeam(name: String, rawName: String, badge: String?, modifier: Modifier) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TeamBadge(rawName, badge, size = 46)
        Text(
            name,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            color = KT.text,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun FeaturedCountdown(kickoff: Date) {
    val now by produceState(System.currentTimeMillis(), kickoff) {
        while (true) {
            value = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val left = (kickoff.time - now) / 1000
    val text = if (left in 1 until 24 * 3600) {
        String.format(Locale.US, "%02d:%02d:%02d", left / 3600, (left % 3600) / 60, left % 60)
    } else {
        KTDate.dayLabel(kickoff)
    }
    Text(text, fontSize = 12.sp, fontWeight = FontWeight.Bold, color = KT.accent)
}

/** صف مباراة داخل بطاقة البطولة: المضيف يميناً والضيف يساراً بحكم RTL. */
@Composable
private fun MatchLine(match: Match, arabicNames: Boolean, last: Boolean, onClick: () -> Unit) {
    val shape = if (last) RoundedCornerShape(bottomStart = 16.dp, bottomEnd = 16.dp) else RoundedCornerShape(0.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(KT.card)
            .clickable { onClick() }
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            LineTeam(match.homeTitle(arabicNames), match.homeName, match.homeBadge, isHome = true, modifier = Modifier.weight(1f))
            Column(
                modifier = Modifier.width(70.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                if (match.hasScore && match.status != MatchStatus.SCHEDULED) {
                    Text(
                        "${match.homeScore} − ${match.awayScore}",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = if (match.isLive) KT.accent else KT.text
                    )
                } else {
                    Text(
                        match.kickoff?.let { KTDate.time(it) } ?: stringResource(R.string.score_separator),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = KT.text
                    )
                }
                if (match.isLive) {
                    LiveBadge(text = match.progress ?: stringResource(R.string.status_live), compact = true)
                } else if (match.status != MatchStatus.SCHEDULED) {
                    Text(
                        match.centerCaption,
                        fontSize = 10.sp,
                        color = if (match.status == MatchStatus.FINISHED) KT.textFaint else KT.gold,
                        maxLines = 1
                    )
                }
            }
            LineTeam(match.awayTitle(arabicNames), match.awayName, match.awayBadge, isHome = false, modifier = Modifier.weight(1f))
        }
        if (!last) Box(Modifier.fillMaxWidth().padding(horizontal = 12.dp).height(1.dp).background(KT.hairline))
    }
}

@Composable
private fun LineTeam(name: String, rawName: String, badge: String?, isHome: Boolean, modifier: Modifier) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (isHome) Arrangement.Start else Arrangement.End
    ) {
        if (isHome) {
            TeamName(name, Modifier.weight(1f, fill = false), TextAlign.Start)
            TeamBadge(rawName, badge, size = 26)
        } else {
            TeamBadge(rawName, badge, size = 26)
            TeamName(name, Modifier.weight(1f, fill = false), TextAlign.End)
        }
    }
}

@Composable
private fun DateStrip(days: List<Date>, selected: Date, onSelect: (Date) -> Unit) {
    val state = rememberLazyListState()
    val todayIndex = days.indexOfFirst { KTDate.isSameDay(it, Date()) }

    // عند الفتح نُظهر اليوم، وإذا اختير تاريخ من التقويم خارج الشريط نُظهره
    LaunchedEffect(days.first().time) {
        val index = days.indexOfFirst { KTDate.isSameDay(it, selected) }.takeIf { it >= 0 } ?: todayIndex
        if (index > 1) state.scrollToItem(index - 1)
    }

    LazyRow(
        state = state,
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.height(64.dp)
    ) {
        items(days, key = { it.time }) { day ->
            val isSelected = KTDate.isSameDay(day, selected)
            Column(
                modifier = Modifier
                    .width(58.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (isSelected) KT.accent.copy(alpha = 0.20f) else KT.card)
                    .border(
                        width = if (isSelected) 1.5.dp else 1.dp,
                        color = if (isSelected) KT.accent else KT.hairline,
                        shape = RoundedCornerShape(14.dp)
                    )
                    .clickable { onSelect(day) }
                    .padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    KTDate.dayLabel(day).let { if (it.length > 6) KTDate.shortWeekday(day) else it },
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isSelected) KT.accent else KT.textSecondary,
                    maxLines = 1
                )
                Text(
                    KTDate.dayNumber(day),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.ExtraBold,
                    color = if (isSelected) KT.accent else KT.textSecondary
                )
                Text(
                    KTDate.shortMonth(day),
                    fontSize = 9.sp,
                    color = if (isSelected) KT.accent else KT.textFaint,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun FilterRow(liveOnly: Boolean, dayLabel: String, onSelect: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Chip(stringResource(R.string.filter_all), !liveOnly) { onSelect(false) }
        Chip(stringResource(R.string.filter_live), liveOnly) { onSelect(true) }
        Box(modifier = Modifier.weight(1f))
        Text(dayLabel, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = KT.textFaint)
    }
}

@Composable
fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label,
        fontSize = 13.sp,
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        color = if (selected) KT.accent else KT.textSecondary,
        maxLines = 1,
        modifier = Modifier
            .clip(CircleShape)
            .background(if (selected) KT.accent.copy(alpha = 0.18f) else KT.card)
            .border(1.dp, if (selected) KT.accent.copy(alpha = 0.65f) else KT.hairline, CircleShape)
            .clickable { onClick() }
            .padding(horizontal = 13.dp, vertical = 7.dp)
    )
}

/** الفريق المضيف يميناً والضيف يساراً — الاتجاه يتكفّل به RTL. */
@Composable
private fun TeamName(name: String, modifier: Modifier, align: TextAlign) {
    Text(
        name,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        color = KT.text,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        textAlign = align,
        modifier = modifier.padding(horizontal = 6.dp)
    )
}

@Composable
fun TeamBadge(name: String, url: String?, size: Int = 34) {
    Box(
        modifier = Modifier
            .size(size.dp)
            .clip(CircleShape)
            .background(KT.cardHigh),
        contentAlignment = Alignment.Center
    ) {
        if (url != null) {
            AsyncImage(model = url, contentDescription = null, modifier = Modifier.size(size.dp))
        } else {
            Text(
                ArabicNames.monogram(name),
                fontSize = (size * 0.35).sp,
                fontWeight = FontWeight.Bold,
                color = KT.textSecondary,
                maxLines = 1
            )
        }
    }
}

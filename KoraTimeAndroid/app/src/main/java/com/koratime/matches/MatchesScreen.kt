package com.koratime.matches

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import com.koratime.R
import com.koratime.core.ArabicNames
import com.koratime.core.KTDate
import com.koratime.ui.KT
import com.koratime.ui.KTMessage
import com.koratime.ui.LiveBadge
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.delay
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.launch

/**
 * جدول المباريات: «نتائجي» قائمة متصلة بالأيام فيها مباريات فرق المستخدم
 * وبطولاته، و«جميع النتائج» كل مباريات يوم مختار. كل بطولة في بطاقة.
 */
@Composable
fun MatchesScreen(
    model: MatchesViewModel,
    arabicNames: Boolean,
    onOpenMatch: (Match) -> Unit,
    onEditLeagues: () -> Unit = {},
    // التبويب يبقى مبنيّاً مخفياً في التبويبات الأخرى: لا تحديث وهو مخفي
    visible: Boolean = true
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val isVisible by rememberUpdatedState(visible)
    LaunchedEffect(visible) {
        if (!visible) {
            model.stopLiveUpdates()
            return@LaunchedEffect
        }
        model.loadIfNeeded()
        model.loadFeed()
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) model.startLiveUpdates()
    }

    // التحديث كل دقيقة ما دامت الشاشة ظاهرة فقط: كان يستمر في تبويب آخر
    // والتطبيق في الخلفية، فيستهلك النت والبطارية بلا فائدة.
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> if (isVisible) model.startLiveUpdates()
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

    Column(modifier = Modifier.fillMaxSize().background(MS.bg)) {
        if (model.calendarOpen) {
            CalendarDialog(
                selected = model.selectedDay,
                onPick = {
                    // التاريخ المختار يُعرض كاملاً في «جميع النتائج»
                    model.showAllLeagues = true
                    model.select(it)
                },
                onDismiss = { model.calendarOpen = false }
            )
        }

        ScoresTabs(showAll = model.showAllLeagues, onSelect = { model.showAllLeagues = it })
        if (model.searchOpen) {
            SearchField(model.query) { model.query = it }
        }

        if (model.showAllLeagues) {
            AllScores(model, arabicNames, onOpenMatch)
        } else {
            MyScores(model, arabicNames, onOpenMatch, onEditLeagues, visible)
        }
    }
}

/** حقل البحث في مباريات اليوم المختار، يُفتح من زرّ البحث في الشريط العلوي. */
@Composable
private fun SearchField(value: String, onChange: (String) -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(top = 8.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MS.card)
            .border(1.dp, MS.hairline, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Icon(Icons.Filled.Search, contentDescription = null, tint = MS.textFaint, modifier = Modifier.size(18.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) {
                Text(stringResource(R.string.search_hint_matches), fontSize = 14.sp, color = MS.textFaint)
            }
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = TextStyle(color = MS.text, fontSize = 14.sp),
                cursorBrush = SolidColor(MS.accent),
                modifier = Modifier.fillMaxWidth().focusRequester(focus)
            )
        }
        if (value.isNotEmpty()) {
            Icon(
                Icons.Filled.Close,
                contentDescription = stringResource(R.string.close),
                tint = MS.textFaint,
                modifier = Modifier.size(18.dp).clickable { onChange("") }
            )
        }
    }
}

/** أزرار الشريط العلوي لتبويب المباريات كما في 365، من اليسار: «مباشر» والتقويم برقم اليوم والبحث. */
@Composable
fun MatchesTopActions(model: MatchesViewModel) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(
            stringResource(R.string.live_pill),
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = if (model.liveOnly) Color.White else MS.textSecondary,
            modifier = Modifier
                .clip(CircleShape)
                .background(if (model.liveOnly) MS.live else MS.cardHigh)
                .clickable { model.liveOnly = !model.liveOnly }
                .padding(horizontal = 12.dp, vertical = 5.dp)
        )
        CalendarIcon(
            day = if (model.showAllLeagues) model.selectedDay else Date(),
            onClick = { model.calendarOpen = true }
        )
        Icon(
            if (model.searchOpen) Icons.Filled.Close else Icons.Filled.Search,
            contentDescription = stringResource(R.string.search_hint_matches),
            tint = MS.textSecondary,
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .clickable {
                    model.searchOpen = !model.searchOpen
                    // البحث في كل مباريات اليوم المختار
                    if (model.searchOpen) model.showAllLeagues = true else model.query = ""
                }
                .padding(7.dp)
        )
    }
}

/** أيقونة تقويم برقم اليوم داخلها. */
@Composable
private fun CalendarIcon(day: Date, onClick: () -> Unit) {
    val label = stringResource(R.string.pick_date)
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(RoundedCornerShape(8.dp))
            .semantics { contentDescription = label }
            .clickable(onClickLabel = label) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .size(width = 22.dp, height = 22.dp)
                .clip(RoundedCornerShape(4.dp))
                .border(1.6.dp, MS.textSecondary, RoundedCornerShape(4.dp)),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(Modifier.fillMaxWidth().height(4.dp).background(MS.textSecondary))
            Text(
                KTDate.dayNumber(day).let { toLatinDigits(it) },
                fontSize = 10.sp,
                lineHeight = 12.sp,
                fontWeight = FontWeight.Bold,
                color = MS.text
            )
        }
    }
}

/** «نتائجي | جميع النتائج» بخط أزرق تحت المختار. */
@Composable
private fun ScoresTabs(showAll: Boolean, onSelect: (Boolean) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth()) {
            listOf(false to R.string.matches_mine, true to R.string.matches_all).forEach { (all, title) ->
                val on = all == showAll
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onSelect(all) },
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        stringResource(title),
                        fontSize = 15.sp,
                        fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                        color = if (on) MS.text else MS.textSecondary,
                        modifier = Modifier.padding(vertical = 11.dp)
                    )
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .background(if (on) MS.accent else Color.Transparent)
                    )
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(MS.hairline))
    }
}

// ————— نتائجي —————

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MyScores(
    model: MatchesViewModel,
    arabicNames: Boolean,
    onOpenMatch: (Match) -> Unit,
    onEditLeagues: () -> Unit,
    visible: Boolean = true
) {
    if (!model.hasMine) {
        KTMessage(
            title = stringResource(R.string.no_matches_mine),
            message = stringResource(R.string.matches_mine_setup),
            actionLabel = stringResource(R.string.matches_all),
            onAction = { model.showAllLeagues = true }
        )
        return
    }
    // مخفية (تبويب آخر أو صفحة مباراة فوقها): آخر قائمة كما هي، فالتحضير في
    // الخلفية لا يعيد بناءها مع كل يوم يصل
    val lastFeed = remember { arrayOfNulls<List<FeedDay>>(1) }
    val feed = if (visible || lastFeed[0] == null) model.mineFeed.also { lastFeed[0] = it } else lastFeed[0]!!
    if (feed.isEmpty()) {
        if (model.feedLoading) {
            Loading()
        } else {
            KTMessage(
                title = stringResource(if (model.liveOnly) R.string.no_live_matches else R.string.no_matches_mine),
                message = stringResource(if (model.liveOnly) R.string.try_all_hint else R.string.matches_mine_none),
                actionLabel = stringResource(R.string.matches_all),
                onAction = { model.showAllLeagues = true }
            )
        }
        return
    }

    val state = rememberLazyListState()
    // يبدأ من اليوم لا من أمس: أمس فوقه لمن يسحب للأعلى
    // والأيام تصل تباعاً (أمس بعد اليوم)، فنعيد الموضع إلى اليوم كلما تغيّر
    // ما دام المستخدم لم يسحب القائمة بنفسه
    val todayIndex = remember(feed) { firstItemOfToday(feed) }
    var touched by remember { mutableStateOf(false) }
    LaunchedEffect(state) {
        state.interactionSource.interactions.collect { if (it is DragInteraction.Start) touched = true }
    }
    LaunchedEffect(todayIndex) {
        if (!touched && todayIndex > 0) state.scrollToItem(todayIndex)
    }
    // أعلى القائمة بعد أن سحبها المستخدم: نحمّل أياماً سابقة فتظهر فوقه
    // (القائمة تثبت على ما يراه، فيسحب للأعلى ليصلها)، ونكرّر ما دامت فارغة
    // قرب الأعلى لا عنده: الأيام تُضاف قبل أن يصل المستخدم فلا ينتظر
    val atTop by remember { derivedStateOf { state.firstVisibleItemIndex <= 25 } }
    // لا ينتظر انتهاء الدفعة السابقة كلها: النموذج يسمح بدفعتين معاً
    LaunchedEffect(atTop, touched, model.pastLoading, feed.size, model.pastRange) {
        if (atTop && touched) model.loadMorePast()
    }
    // وقرب آخرها: أسبوع قادم آخر يُضاف تحتها (المباريات المعلنة بعد الأسبوع)
    val atBottom by remember {
        derivedStateOf {
            val info = state.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            info.totalItemsCount > 0 && last >= info.totalItemsCount - 25
        }
    }
    LaunchedEffect(atBottom, touched, model.futureLoading, feed.size, model.futureRange) {
        if (atBottom && touched) model.loadMoreFuture()
    }

    // زرّ «البطولات المفضلة» مرة واحدة قبل أول بطاقات بطولة من اليوم فصاعداً
    val today = KTDate.startOfDay(Date())
    val pillDay = feed.firstOrNull { it.sections.isNotEmpty() && !it.day.before(today) }?.day

    // السحب أفقياً يقفز لبداية اليوم السابق أو التالي في القائمة
    val starts = remember(feed, pillDay) {
        var index = 0
        feed.map { block ->
            index.also {
                index += 2 + (if (block.featured != null) 1 else 0) + (if (block.day == pillDay) 1 else 0) + block.sections.size * 2
            }
        }
    }
    val scope = rememberCoroutineScope()

    Box(Modifier.fillMaxSize()) {
    LazyColumn(
        state = state,
        contentPadding = PaddingValues(bottom = 16.dp),
        modifier = Modifier.daySwipe { step ->
            touched = true
            val current = starts.indexOfLast { it <= state.firstVisibleItemIndex }.coerceAtLeast(0)
            val target = (current + step).coerceIn(0, starts.lastIndex)
            if (target != current) scope.launch { state.animateScrollToItem(starts[target]) }
        }
    ) {
        feed.forEach { block ->
            val dayKey = block.day.time
            stickyHeader(key = "bar-$dayKey") {
                DayBar(block.day, block.count)
            }
            item(key = "head-$dayKey") {
                DayHeading(block.day, block.count)
            }
            block.featured?.let { top ->
                item(key = "featured-$dayKey") {
                    FeaturedCard(top, arabicNames) { onOpenMatch(top) }
                    Spacer(Modifier.height(12.dp))
                }
            }
            if (block.day == pillDay) {
                item(key = "fav-leagues") { FavoriteLeaguesPill(onEditLeagues) }
            }
            leagueCards(block.sections, "d$dayKey", arabicNames, onOpenMatch)
        }
        if (model.futureLoading) {
            item(key = "future-loading") {
                Box(Modifier.fillMaxWidth().padding(vertical = 14.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = MS.accent, strokeWidth = 2.dp, modifier = Modifier.size(22.dp))
                }
            }
        }
        item(key = "attribution") { Attribution(model.attribution) }
    }
    if (model.pastLoading) {
        CircularProgressIndicator(
            color = MS.accent,
            strokeWidth = 2.dp,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 44.dp).size(22.dp)
        )
    }
    }
}

/** «البطولات المفضلة»: كبسولة في بداية السطر تفتح اختيار بطولات الجدول. */
@Composable
private fun FavoriteLeaguesPill(onClick: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 10.dp).padding(bottom = 12.dp)) {
        Text(
            stringResource(R.string.matches_fav_leagues),
            fontSize = 13.sp,
            color = MS.text,
            modifier = Modifier
                .clip(CircleShape)
                .background(MS.card)
                .border(1.dp, MS.hairline, CircleShape)
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp, vertical = 8.dp)
        )
    }
}

/** موضع أول عنصر لليوم في القائمة: لكل يوم شريط وعنوان وأبرز مباراة وبطاقاته. */
private fun firstItemOfToday(feed: List<FeedDay>): Int {
    var index = 0
    for (block in feed) {
        if (KTDate.isSameDay(block.day, Date())) return index
        index += 2 + (if (block.featured != null) 1 else 0) + block.sections.size * 2
    }
    return 0
}

/** الشريط الثابت أعلى القائمة: «اليوم (مباراة واحدة)». */
@Composable
private fun DayBar(day: Date, count: Int) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MS.bar)
            .padding(vertical = 7.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(dayTitle(day), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MS.text)
        if (count > 0) {
            Text(" (${matchesCount(count)})", fontSize = 13.sp, color = MS.textSecondary)
        }
    }
}

/** عنوان اليوم في وسط القائمة: «— اليوم —» وتحته عدد مبارياته. */
@Composable
private fun DayHeading(day: Date, count: Int) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("—  ${dayTitle(day)}  —", fontSize = 17.sp, fontWeight = FontWeight.Medium, color = MS.text)
        if (count > 0) {
            Text(matchesCount(count), fontSize = 13.sp, color = MS.textSecondary)
        }
    }
}

/** «اليوم» و«أمس» و«غداً»، وغيرها «السبت 26 ديسمبر». */
@Composable
private fun dayTitle(day: Date): String {
    val today = KTDate.startOfDay(Date())
    val near = (-1..1).any { KTDate.isSameDay(day, KTDate.adding(it, today)) }
    return if (near) KTDate.dayLabel(day) else KTDate.weekdayAndDate(day)
}

// ————— جميع النتائج —————

@Composable
private fun AllScores(model: MatchesViewModel, arabicNames: Boolean, onOpenMatch: (Match) -> Unit) {
    DateStrip(days = model.days, selected = model.selectedDay, onSelect = { model.select(it) })
    Box(Modifier.fillMaxWidth().height(1.dp).background(MS.hairline))

    // السحب أفقياً ينقل لليوم السابق أو التالي كما في 365، واليوم الجديد ينزلق من جهته
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    AnimatedContent(
        targetState = model.selectedDay,
        transitionSpec = {
            val forward = targetState.after(initialState)
            (slideInHorizontally(tween(220)) { width -> (if (forward != rtl) width else -width) / 3 } + fadeIn(tween(220))) togetherWith
                fadeOut(tween(90))
        },
        modifier = Modifier.fillMaxSize().daySwipe { step -> model.select(KTDate.adding(step, model.selectedDay)) },
        label = "day"
    ) { _ -> AllScoresDay(model, arabicNames, onOpenMatch) }
}

@Composable
private fun AllScoresDay(model: MatchesViewModel, arabicNames: Boolean, onOpenMatch: (Match) -> Unit) {
    val sections = model.sections
    val hidden = model.hiddenCount
    when {
        model.isLoading && sections.isEmpty() -> Loading()

        model.errorMessage != null && sections.isEmpty() -> KTMessage(
            title = stringResource(R.string.matches_error),
            message = model.errorMessage,
            actionLabel = stringResource(R.string.retry),
            onAction = { model.refresh() }
        )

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

        else -> LazyColumn(contentPadding = PaddingValues(bottom = 16.dp)) {
            item(key = "bar") { DayBar(model.selectedDay, model.visibleCount) }
            item(key = "gap") { Spacer(Modifier.height(10.dp)) }
            model.featured?.let { top ->
                item(key = "featured") {
                    FeaturedCard(top, arabicNames) { onOpenMatch(top) }
                    Spacer(Modifier.height(12.dp))
                }
            }
            leagueCards(sections, "all", arabicNames, onOpenMatch)
            item(key = "attribution") { Attribution(model.attribution) }
        }
    }
}

/** كل بطولة: رأس بشعارها واسمها، ثم صفوف مبارياتها، داخل بطاقة واحدة. */
private fun LazyListScope.leagueCards(
    sections: List<MatchSection>,
    prefix: String,
    arabicNames: Boolean,
    onOpenMatch: (Match) -> Unit
) {
    sections.forEach { section ->
        item(key = "$prefix-${section.id}") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MS.card)
            ) {
                LeagueHeader(section)
                section.matches.forEach { match ->
                    Box(Modifier.fillMaxWidth().height(1.dp).background(MS.hairline))
                    MatchRow365(match, arabicNames) { onOpenMatch(match) }
                }
            }
        }
        item(key = "$prefix-gap-${section.id}") { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun LeagueHeader(section: MatchSection) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        LeagueLogo(section.title, section.badge)
        Text(
            section.title,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            color = MS.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        if (section.liveCount > 0) {
            Text(stringResource(R.string.section_live_count, section.liveCount), fontSize = 11.sp, color = MS.live)
        }
    }
}

@Composable
private fun LeagueLogo(title: String, url: String?) {
    if (url != null) {
        AsyncImage(model = smallLogo(url, 24), contentDescription = null, modifier = Modifier.size(24.dp))
    } else {
        TeamBadge(title, null, size = 24)
    }
}

/** صف مباراة: اسم المضيف وشعاره يميناً، والموعد أو النتيجة وسطاً، والضيف يساراً. */
@Composable
private fun MatchRow365(match: Match, arabicNames: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RowTeam(match.homeTitle(arabicNames), match.homeName, match.homeBadge, isHome = true, modifier = Modifier.weight(1f))
        MatchCenter(match, Modifier.width(92.dp), big = false)
        RowTeam(match.awayTitle(arabicNames), match.awayName, match.awayBadge, isHome = false, modifier = Modifier.weight(1f))
    }
}

/** وسط الصف: الموعد قبل البداية، والنتيجة مع الدقيقة أو «انتهت» بعدها. */
@Composable
private fun MatchCenter(match: Match, modifier: Modifier, big: Boolean) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        val scoreSize = if (big) 22.sp else 18.sp
        when {
            match.hasScore && match.status != MatchStatus.SCHEDULED -> {
                if (!match.isLive) {
                    Text(match.centerCaption, fontSize = 11.sp, color = MS.textSecondary, maxLines = 1)
                }
                Text(
                    "${match.homeScore} - ${match.awayScore}",
                    fontSize = scoreSize,
                    fontWeight = FontWeight.Bold,
                    color = MS.text,
                    maxLines = 1
                )
                if (match.isLive) {
                    Text(
                        match.progress ?: stringResource(R.string.status_live),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = MS.live,
                        maxLines = 1
                    )
                }
            }
            match.status == MatchStatus.POSTPONED || match.status == MatchStatus.CANCELED -> {
                Text(match.status.label, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MS.gold, maxLines = 1)
            }
            else -> {
                Text(
                    match.kickoff?.let { KTDate.time12(it) } ?: "–",
                    fontSize = if (big) 21.sp else 17.sp,
                    fontWeight = FontWeight.Medium,
                    color = MS.text,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun RowTeam(name: String, rawName: String, badge: String?, isHome: Boolean, modifier: Modifier) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = if (isHome) Arrangement.Start else Arrangement.End
    ) {
        if (isHome) {
            TeamName(name, Modifier.weight(1f, fill = false), TextAlign.Start)
            TeamBadge(rawName, badge, size = 28)
        } else {
            TeamBadge(rawName, badge, size = 28)
            TeamName(name, Modifier.weight(1f, fill = false), TextAlign.End)
        }
    }
}

/** أبرز مباراة: بطاقة برأس «أبرز المباريات» واسم البطولة، والعدّ التنازلي قبل البداية. */
@Composable
private fun FeaturedCard(match: Match, arabicNames: Boolean, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MS.card)
            .clickable { onClick() }
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("★", fontSize = 15.sp, color = MS.accent)
            Text(
                stringResource(R.string.matches_featured),
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
                color = MS.text,
                modifier = Modifier.weight(1f)
            )
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(MS.hairline))
        Text(
            match.competitionTitle(arabicNames),
            fontSize = 11.sp,
            color = MS.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 8.dp)
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RowTeam(match.homeTitle(arabicNames), match.homeName, match.homeBadge, isHome = true, modifier = Modifier.weight(1f))
            Column(Modifier.width(100.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                MatchCenter(match, Modifier, big = true)
                if (match.status == MatchStatus.SCHEDULED && match.kickoff != null) FeaturedCountdown(match.kickoff)
            }
            RowTeam(match.awayTitle(arabicNames), match.awayName, match.awayBadge, isHome = false, modifier = Modifier.weight(1f))
        }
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
    if (left !in 1 until 24 * 3600) return
    Text(
        String.format(Locale.US, "%d:%02d:%02d", left / 3600, (left % 3600) / 60, left % 60),
        fontSize = 12.sp,
        fontWeight = FontWeight.Bold,
        color = MS.accent
    )
}

/** شريط الأيام في «جميع النتائج»: نص فقط، والمختار أزرق بخط تحته. */
@Composable
private fun DateStrip(days: List<Date>, selected: Date, onSelect: (Date) -> Unit) {
    val state = rememberLazyListState()
    val todayIndex = days.indexOfFirst { KTDate.isSameDay(it, Date()) }

    // عند الفتح نُظهر اليوم، وإذا اختير تاريخ من التقويم خارج الشريط نُظهره
    LaunchedEffect(days.first().time) {
        val index = days.indexOfFirst { KTDate.isSameDay(it, selected) }.takeIf { it >= 0 } ?: todayIndex
        if (index > 2) state.scrollToItem(index - 2)
    }

    // اليوم المختار بالسحب يبقى ظاهراً في الشريط
    LaunchedEffect(selected.time) {
        val index = days.indexOfFirst { KTDate.isSameDay(it, selected) }
        val visible = state.layoutInfo.visibleItemsInfo.map { it.index }
        if (index >= 0 && visible.isNotEmpty() && (index <= visible.first() || index >= visible.last())) {
            state.animateScrollToItem((index - 2).coerceAtLeast(0))
        }
    }

    LazyRow(
        state = state,
        contentPadding = PaddingValues(horizontal = 8.dp),
        modifier = Modifier.fillMaxWidth().background(MS.bg)
    ) {
        items(days, key = { it.time }) { day ->
            val isSelected = KTDate.isSameDay(day, selected)
            Column(
                modifier = Modifier
                    .width(68.dp)
                    .clickable { onSelect(day) }
                    .padding(top = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    KTDate.dayLabel(day).let { if (it.length > 6) KTDate.shortWeekday(day) else it },
                    fontSize = 12.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    color = if (isSelected) MS.accent else MS.textSecondary,
                    maxLines = 1
                )
                Text(
                    "${KTDate.dayNumber(day)} ${KTDate.shortMonth(day)}",
                    fontSize = 11.sp,
                    color = if (isSelected) MS.accent else MS.textFaint,
                    maxLines = 1
                )
                Spacer(Modifier.height(6.dp))
                Box(
                    Modifier
                        .width(40.dp)
                        .height(2.5.dp)
                        .background(if (isSelected) MS.accent else Color.Transparent)
                )
            }
        }
    }
}

@Composable
private fun Loading() {
    Box(
        modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
        contentAlignment = Alignment.Center
    ) {
        CircularProgressIndicator(color = MS.accent)
    }
}

@Composable
private fun Attribution(text: String) {
    Text(
        text,
        fontSize = 10.sp,
        color = MS.textFaint,
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
        textAlign = TextAlign.Center
    )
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
            }) { Text(stringResource(R.string.choose), color = MS.accent) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel), color = MS.accent) }
        }
    ) {
        DatePicker(
            state = state,
            showModeToggle = false,
            colors = DatePickerDefaults.colors(
                selectedDayContainerColor = MS.accent,
                todayDateBorderColor = MS.accent,
                todayContentColor = MS.accent
            )
        )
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

private fun toLatinDigits(text: String): String = text.map { ch ->
    if (ch in '٠'..'٩') '0' + (ch - '٠') else ch
}.joinToString("")

/** «مباراة واحدة» و«مباراتان» و«٧ مباريات» و«١٥ مباراة». */
@Composable
private fun matchesCount(count: Int): String = when {
    count == 1 -> stringResource(R.string.matches_count_one)
    count == 2 -> stringResource(R.string.matches_count_two)
    count in 3..10 -> toLatinDigits(stringResource(R.string.matches_count_few, count))
    else -> toLatinDigits(stringResource(R.string.matches_count_many, count))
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
        fontSize = 14.sp,
        fontWeight = FontWeight.Medium,
        color = MS.text,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        textAlign = align,
        modifier = modifier.padding(horizontal = 8.dp)
    )
}

/** شعار الفريق كما هو، وحروف اسمه في دائرة حين لا شعار. */
/**
 * شعار ESPN الأصلي ٥٠٠×٥٠٠ (٦٠–١٥٠ ك.ب) وهو يُعرض بعرض ٢٠–٦٠ نقطة: خادمها
 * نفسه يرسله مصغّراً (~٢٠ ك.ب)، فتظهر شعارات قائمة المباريات أسرع بكثير.
 */
fun smallLogo(url: String, size: Int): String {
    // شعار TheSportsDB الأصلي ٦٠–٢٢٠ ك.ب، ونسخته الصغيرة تكفي الدائرة
    if ("thesportsdb.com/images/" in url) return SportsDbGate.small(url) ?: url
    val espn = "https://a.espncdn.com"
    val logo = url.startsWith("$espn/i/teamlogos/") || url.startsWith("$espn/i/leaguelogos/")
    if (!logo || '?' in url) return url
    // شعار البطولة ٥٠٠ بكسل (١٢٨ ك.ب لروشن) يُعرض بحجم ٢٤: بعرض ٩٦ نحو ١٠ ك.ب
    val px = if (size > 40) 200 else if (size > 26) 128 else 96
    return "$espn/combiner/i?img=${url.removePrefix(espn)}&w=$px&h=$px"
}

@Composable
fun TeamBadge(name: String, url: String?, size: Int = 34) {
    if (url != null) {
        AsyncImage(model = smallLogo(url, size), contentDescription = null, modifier = Modifier.size(size.dp))
        return
    }
    Box(
        modifier = Modifier
            .size(size.dp)
            .clip(CircleShape)
            .background(MS.cardHigh),
        contentAlignment = Alignment.Center
    ) {
        Text(
            ArabicNames.monogram(name),
            fontSize = (size * 0.35).sp,
            fontWeight = FontWeight.Bold,
            color = MS.textSecondary,
            maxLines = 1
        )
    }
}

/**
 * سحب أفقي يتجاوز ٧٢dp: [onDay] بـ +1 لليوم التالي و-1 للسابق. في العربية
 * الأمس يمين الشريط، فسحب الإصبع لليسار يُظهره؛ وفي الإنجليزية العكس.
 * السحب العمودي يبقى للقائمة، والأفقي داخل شريط مُمرَّر يبقى له.
 */
@Composable
private fun Modifier.daySwipe(onDay: (Int) -> Unit): Modifier {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val threshold = with(LocalDensity.current) { 72.dp.toPx() }
    val latest by rememberUpdatedState(onDay)
    return pointerInput(rtl, threshold) {
        var drag = 0f
        detectHorizontalDragGestures(
            onDragStart = { drag = 0f },
            onDragEnd = { if (kotlin.math.abs(drag) > threshold) latest(if ((drag < 0) != rtl) 1 else -1) },
            onDragCancel = { drag = 0f }
        ) { change, amount ->
            drag += amount
            change.consume()
        }
    }
}

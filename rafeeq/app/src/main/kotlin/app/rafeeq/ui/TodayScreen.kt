package app.rafeeq.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.rafeeq.R
import app.rafeeq.core.Adhkar
import app.rafeeq.core.DayEvent
import app.rafeeq.core.DayPlanner
import app.rafeeq.core.DayTimes
import app.rafeeq.core.EventKind
import app.rafeeq.core.Hijri
import app.rafeeq.core.Phrases
import app.rafeeq.core.Prayer
import app.rafeeq.core.ReminderGroup
import app.rafeeq.core.Settings
import app.rafeeq.data.doneId
import java.time.Duration
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlin.math.PI
import kotlin.math.cos

private val MOMENTS = listOf(
    Triple("leave_home", "طالع من البيت", R.drawable.ic_leave),
    Triple("enter_home", "داخل البيت", R.drawable.ic_home),
    Triple("ride", "ركبت السيارة", R.drawable.ic_car),
    Triple("mosque_enter", "داخل المسجد", R.drawable.ic_mosque),
    Triple("food", "على الأكل", R.drawable.ic_food),
    Triple("rain", "نزل المطر", R.drawable.ic_rain),
    Triple("distress", "ضايق صدري", R.drawable.ic_heart),
)

@Composable
fun TodayScreen(
    settings: Settings,
    now: ZonedDateTime,
    done: Set<String>,
    streak: Int,
    warning: Warning?,
    onFixWarning: (Warning) -> Unit,
    onOpen: (deck: String, event: DayEvent?) -> Unit,
    onToggle: (DayEvent) -> Unit,
) {
    val planner = remember(settings) { DayPlanner(settings) }
    val day = now.toLocalDate()
    val times = remember(planner, day) { planner.times(day) }
    val events = remember(planner, day) { planner.fullDay(day) }
    val current = planner.now(now, done - done.filter { "|${EventKind.ADHAN}|" in it }.toSet())
    val tracked = events.filter { it.kind.tracked && (it.kind.group in settings.enabled || it.kind == EventKind.ADHAN) }

    val list = rememberLazyListState()
    val statusBar = WindowInsets.statusBars.getTop(LocalDensity.current)
    // ما دام الرأس الداكن تحت شريط الحالة تكون رموزه فاتحة، وبعده يُفرش خلفها لون الصفحة
    val overHeader by remember(statusBar) {
        derivedStateOf { list.layoutInfo.visibleItemsInfo.firstOrNull().let { it == null || (it.index == 0 && it.offset + it.size > statusBar) } }
    }
    StatusBarIcons(light = overHeader)

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(bottom = 24.dp)) {
            item { SkyHeader(settings, planner, times, now) }
            item {
                Column(Modifier.padding(horizontal = 16.dp).padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (warning != null) WarningCard(warning) { onFixWarning(warning) }
                    NowCard(current, settings.name, now, onOpen)
                    SectionTitle("لحظتك الآن")
                }
            }
            item {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) { for ((deck, label, icon) in MOMENTS) Moment(label, icon) { onOpen(deck, null) } }
            }
            item {
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionTitle("يومك", "${tracked.count { it.id in done }.ar()} من ${tracked.size.ar()}")
                    Upcoming(planner, day, streak)
                    Panel(padding = PaddingValues(vertical = 6.dp)) {
                        tracked.forEachIndexed { i, e ->
                            if (i > 0) HorizontalDivider(Modifier.padding(start = 66.dp, end = 18.dp), color = MaterialTheme.colorScheme.outlineVariant)
                            StationRow(e, e.id in done, now, { onOpen(e.deck, e) }) { onToggle(e) }
                        }
                    }
                }
            }
        }
        if (!overHeader) Spacer(Modifier.fillMaxWidth().windowInsetsTopHeight(WindowInsets.statusBars).background(MaterialTheme.colorScheme.background))
    }
}

@Composable
private fun SkyHeader(settings: Settings, planner: DayPlanner, times: DayTimes, now: ZonedDateTime) {
    val sky = Sky.at(now, times)
    val next = planner.nextPrayer(now)
    val day = now.toLocalDate()
    // بالغروب تبدأ ليلة اليوم التالي وتاريخه الهجري.
    val night = now >= times.maghrib
    val hijriDay = if (night) day.plusDays(1) else day
    val hijri = planner.hijri(hijriDay)
    Column(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(bottomStart = 30.dp, bottomEnd = 30.dp))
            .background(Brush.verticalGradient(sky.colors))
            .statusBarsPadding().padding(horizontal = 20.dp).padding(top = 14.dp, bottom = 18.dp),
    ) {
        Text(Phrases.greeting(now.hour, settings.name), style = MaterialTheme.typography.headlineSmall, color = Color.White)
        Text(
            "${if (night) "ليلة " else ""}${hijriDay.dayOfWeek.ar} ${hijri.day.ar()} ${hijri.monthName} ${hijri.year.ar()} · ${day.ar()} · ${settings.placeName}",
            style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = .86f),
        )
        Spacer(Modifier.height(18.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text("الصلاة القادمة", style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = .86f))
                Text(next.prayerLabel!!, style = MaterialTheme.typography.displaySmall, color = Color.White)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(next.at.ar(), style = MaterialTheme.typography.titleLarge, color = Color.White)
                Text("بعد ${remaining(now, next.at)}", style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = .86f))
            }
        }
        SunPath(times, now, Modifier.fillMaxWidth().height(92.dp).padding(top = 10.dp))
        Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            for (p in Prayer.entries) {
                val isNext = p == next.prayer && next.day == day
                Column(
                    Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                        .background(if (isNext) Color.White.copy(alpha = .2f) else Color.Transparent).padding(vertical = 6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(if (p == Prayer.DHUHR && day.dayOfWeek.value == 5) "الجمعة" else p.label, style = MaterialTheme.typography.labelMedium, color = Color.White)
                    Text(times.of(p).ar().dropLast(2), style = MaterialTheme.typography.bodyMedium, color = Color.White, fontWeight = if (isNext) FontWeight.Bold else null)
                }
            }
        }
    }
}

/** مسار الشمس من منتصف الليل إلى منتصفه، عليه الصلوات الخمس وموضعك الآن. يجري من اليمين إلى اليسار. */
@Composable
private fun SunPath(t: DayTimes, now: ZonedDateTime, modifier: Modifier) {
    Canvas(modifier.semantics { contentDescription = "مسار الشمس وموضع الصلوات عليه" }) {
        val start = t.date.atStartOfDay(t.fajr.zone)
        fun fraction(z: ZonedDateTime) = (Duration.between(start, z).toMinutes() / 1440f).coerceIn(0f, 1f)
        val noon = fraction(t.dhuhr)
        // الأفق عند ارتفاع الشمس لحظة الشروق.
        fun height(f: Float) = cos((f - noon) * 2 * PI).toFloat()
        val horizonValue = height(fraction(t.sunrise))
        val amplitude = size.height * .42f
        val mid = size.height * .5f
        fun point(f: Float) = Offset(size.width * (1 - f), mid - height(f) * amplitude)
        val horizon = mid - horizonValue * amplitude

        drawLine(Color.White.copy(alpha = .35f), Offset(0f, horizon), Offset(size.width, horizon), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f)))
        val path = Path().apply {
            for (i in 0..96) point(i / 96f).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) }
        }
        drawPath(path, Color.White.copy(alpha = .55f), style = Stroke(2.dp.toPx()))
        for (p in Prayer.entries) drawCircle(Color.White, 4.dp.toPx(), point(fraction(t.of(p))))
        val here = point(fraction(now))
        val up = now > t.sunrise && now < t.maghrib
        val glow = if (up) Color(0xFFFFD166) else Color(0xFFE8EEF9)
        drawCircle(glow.copy(alpha = .28f), 15.dp.toPx(), here)
        drawCircle(glow, 8.dp.toPx(), here)
    }
}

@Composable
private fun NowCard(event: DayEvent?, name: String, now: ZonedDateTime, onOpen: (String, DayEvent?) -> Unit) {
    val line = event?.let { Phrases.of(it, name) }
    Panel(color = MaterialTheme.colorScheme.secondaryContainer) {
        val on = MaterialTheme.colorScheme.onSecondaryContainer
        Text(
            if (event == null) "الآن" else "الآن · ${event.title}",
            style = MaterialTheme.typography.labelMedium, color = on.copy(alpha = .8f),
        )
        Text((line?.title ?: "لسانك رطب بذكر الله").arabicDigits(), style = MaterialTheme.typography.headlineSmall, color = on)
        Text((line?.body ?: "ما عندك موعد الآن، خذ لك دقيقة ذكر.").arabicDigits(), style = MaterialTheme.typography.bodyLarge, color = on)
        Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Button({ onOpen(event?.deck ?: "light", event) }) { Text(if (event?.kind == EventKind.DUHA) "عن صلاة الضحى" else if (event != null && Adhkar.deck(event.deck)?.personal == true) "افتح الأدعية" else "افتح الأذكار") }
            if (event != null) Text("باقي ${remaining(now, event.until)}", style = MaterialTheme.typography.bodyMedium, color = on)
        }
    }
}

@Composable
private fun Moment(label: String, icon: Int, onClick: () -> Unit) {
    Surface(onClick, shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.width(96.dp).padding(vertical = 14.dp, horizontal = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Glyph(icon, size = 26.dp, tint = MaterialTheme.colorScheme.primary)
            Text(label, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, maxLines = 1)
        }
    }
}

/** سطر يجمع ما يستحق الانتباه: سلسلة الصلوات، وصيام الغد، وقرب رمضان. */
@Composable
private fun Upcoming(planner: DayPlanner, day: LocalDate, streak: Int) {
    val notes = buildList {
        if (streak > 0) add("صلواتك كاملة منذ ${days(streak)}، ثبّتك الله")
        planner.fastingReason(day.plusDays(1))?.let { add("بكرة صيام $it") }
        daysToRamadan(planner, day)?.let { add("رمضان بعد ${days(it)} تقريبًا، بلّغنا الله وإياك") }
    }
    if (notes.isEmpty()) return
    Column(Modifier.padding(horizontal = 4.dp)) {
        for (n in notes) Text(n, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun days(n: Int) = when (n) { 1 -> "يوم"; 2 -> "يومين"; in 3..10 -> "${n.ar()} أيام"; else -> "${n.ar()} يومًا" }

private fun daysToRamadan(planner: DayPlanner, day: LocalDate): Int? =
    if (planner.hijri(day).isRamadan) null
    else (1..60).firstOrNull { planner.hijri(day.plusDays(it.toLong())).month == Hijri.RAMADAN }

@Composable
private fun StationRow(e: DayEvent, done: Boolean, now: ZonedDateTime, onOpen: () -> Unit, onToggle: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val future = e.at > now
    Row(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(48.dp).clip(CircleShape)
                .clickable(role = Role.Checkbox, onClick = onToggle)
                .semantics { contentDescription = if (done) "${e.title}، تم" else "علّم ${e.title}" },
            Alignment.Center,
        ) {
            Surface(
                Modifier.size(28.dp), CircleShape, if (done) c.primary else Color.Transparent,
                border = if (done) null else androidx.compose.foundation.BorderStroke(2.dp, if (future) c.outlineVariant else c.outline),
            ) { if (done) Box(contentAlignment = Alignment.Center) { Glyph(R.drawable.ic_check, size = 18.dp, tint = c.onPrimary) } }
        }
        Text(
            e.title, Modifier.weight(1f).padding(horizontal = 8.dp), style = MaterialTheme.typography.titleMedium,
            color = if (done) c.onSurfaceVariant else c.onSurface,
        )
        Text(e.at.ar(), Modifier.padding(end = 10.dp), style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
    }
}

enum class Warning(val title: String, val body: String, val action: String) {
    NOTIFICATIONS("ما أقدر أنبّهك الآن", "التنبيهات مقفلة لتطبيق رفيق.", "فعّل التنبيهات"),
    EXACT_ALARMS("تنبيهاتي ممكن تتأخر", "اسمح بالمنبّهات الدقيقة حتى يوصلك الأذان في وقته.", "اسمح بها"),
}

@Composable
private fun WarningCard(w: Warning, onFix: () -> Unit) {
    Panel(color = MaterialTheme.colorScheme.errorContainer) {
        val on = MaterialTheme.colorScheme.onErrorContainer
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(w.title, style = MaterialTheme.typography.titleMedium, color = on)
                Text(w.body, style = MaterialTheme.typography.bodyMedium, color = on)
            }
            Button(onFix) { Text(w.action) }
        }
    }
}

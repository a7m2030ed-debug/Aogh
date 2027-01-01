package app.rafeeq.ui

import android.app.TimePickerDialog
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.rafeeq.R
import app.rafeeq.core.CalcMethod
import app.rafeeq.core.Cities
import app.rafeeq.core.City
import app.rafeeq.core.CompanionLevel
import app.rafeeq.core.Prayer
import app.rafeeq.core.ReminderGroup
import app.rafeeq.core.Settings
import java.time.LocalTime

interface SettingsActions {
    fun update(change: (Settings) -> Settings)
    fun locate()
    fun setHome()
    fun clearHome()
    fun openAdhanSound()
    fun testReminder()
}

@Composable
fun SettingsScreen(s: Settings, homeSet: Boolean, actions: SettingsActions) {
    var picker by rememberSaveable { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val close = { picker = null }
    if (picker == "city") return CityScreen(close) { c -> actions.update { it.at(c) }; close() }
    if (picker == "method") ChoiceDialog("طريقة حساب المواقيت", CalcMethod.entries, s.method, { it.label }, close) { m -> actions.update { it.copy(method = m) }; close() }

    LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Text("الإعدادات", Modifier.padding(4.dp), style = MaterialTheme.typography.headlineMedium) }
        item {
            Panel {
                OutlinedTextField(s.name, { n -> actions.update { it.copy(name = n.take(24)) } }, Modifier.fillMaxWidth(), label = { Text("وش أناديك؟") }, singleLine = true, shape = CardShape)
            }
        }

        item { SectionTitle("كم أكلمك؟") }
        item { LevelPicker(s.level) { l -> actions.update { it.copy(enabled = l.groups) } } }
        item {
            Panel(padding = PaddingValues(vertical = 8.dp)) {
                for (g in ReminderGroup.entries) Row(
                    Modifier.fillMaxWidth().clickable { actions.update { it.toggle(g) } }.padding(horizontal = 18.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(g.label, style = MaterialTheme.typography.titleMedium)
                        Text(g.hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(g in s.enabled, { actions.update { it.toggle(g) } })
                }
            }
        }

        item { SectionTitle("أوقاتك") }
        item {
            Panel(padding = PaddingValues(vertical = 8.dp)) {
                SettingRow("صلاة الضحى", s.duhaTime.ar(), "إذا قرب الظهر قدّمتها لك تلقائيًا") { pickTime(context, s.duhaTime) { t -> actions.update { it.copy(duhaTime = t) } } }
                SettingRow("ورد القرآن", s.quranTime.ar()) { pickTime(context, s.quranTime) { t -> actions.update { it.copy(quranTime = t) } } }
                SettingRow("النوم", s.sleepTime.ar(), "الوتر قبله بثلث ساعة") { pickTime(context, s.sleepTime) { t -> actions.update { it.copy(sleepTime = t) } } }
                SettingRow("طلعتك للدوام", s.leaveHomeTime?.ar() ?: "بدون", "من الأحد إلى الخميس، أذكّرك بدعاء الخروج") {
                    pickTime(context, s.leaveHomeTime ?: LocalTime.of(7, 0)) { t -> actions.update { it.copy(leaveHomeTime = t) } }
                }
                if (s.leaveHomeTime != null) TextButton({ actions.update { it.copy(leaveHomeTime = null) } }, Modifier.padding(horizontal = 8.dp)) { Text("ألغِ تذكير الطلعة") }
            }
        }

        item { SectionTitle("البيت") }
        item {
            Panel {
                Text("دعاء الخروج والدخول تلقائيًا", style = MaterialTheme.typography.titleMedium)
                Text(
                    if (homeSet) "مفعّل. أنبّهك إذا طلعت من البيت وإذا رجعت."
                    else "وأنت في بيتك الآن، حدّد مكانه مرة واحدة. يحتاج السماح بالموقع «طوال الوقت»، ومكانك يبقى في جوالك.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row {
                    TextButton(actions::setHome) { Text(if (homeSet) "حدّث المكان" else "أنا في البيت الآن") }
                    if (homeSet) TextButton(actions::clearHome) { Text("أوقفه") }
                }
            }
        }

        item { SectionTitle("المواقيت") }
        item {
            Panel(padding = PaddingValues(vertical = 8.dp)) {
                SettingRow("المدينة", s.placeName) { picker = "city" }
                SettingRow("حدّد موقعي", "") { actions.locate() }
                SettingRow("طريقة الحساب", s.method.label) { picker = "method" }
                Stepper("تعديل التاريخ الهجري", s.hijriAdjust, -2..2, { if (it == 0) "بدون" else if (it > 0) "+${it.ar()}" else it.ar() }) { v -> actions.update { it.copy(hijriAdjust = v) } }
            }
        }
        item { SectionTitle("كم بين الأذان والإقامة؟", "بالدقائق") }
        item {
            Panel(padding = PaddingValues(vertical = 8.dp)) {
                for (p in Prayer.entries) Stepper(p.label, s.iqamaMinutes.getValue(p), 5..60, { it.ar() }, 5) { v ->
                    actions.update { it.copy(iqamaMinutes = it.iqamaMinutes + (p to v)) }
                }
            }
        }

        item { SectionTitle("الصوت") }
        item {
            Panel(padding = PaddingValues(vertical = 8.dp)) {
                SettingRow("صوت الأذان", "", "اختر أي نغمة أو ملف أذان من جوالك") { actions.openAdhanSound() }
                SettingRow("جرّب تنبيه الآن", "") { actions.testReminder() }
            }
        }
    }
}

private fun Settings.toggle(g: ReminderGroup) = copy(enabled = if (g in enabled) enabled - g else enabled + g)
fun Settings.at(c: City) = copy(point = c.point, placeName = c.name, zone = c.zone, method = methodFor(c))

private fun methodFor(c: City) = when (c.country) {
    "السعودية", "اليمن", "البحرين" -> CalcMethod.UMM_AL_QURA
    "الكويت" -> CalcMethod.KUWAIT
    "قطر" -> CalcMethod.QATAR
    "الإمارات", "عُمان" -> CalcMethod.DUBAI
    "مصر", "السودان", "ليبيا" -> CalcMethod.EGYPT
    else -> CalcMethod.MUSLIM_WORLD_LEAGUE
}

private fun pickTime(context: Context, initial: LocalTime, onPick: (LocalTime) -> Unit) =
    TimePickerDialog(context, { _, h, m -> onPick(LocalTime.of(h, m)) }, initial.hour, initial.minute, false).show()

@Composable
fun LevelPicker(selected: CompanionLevel?, onSelect: (CompanionLevel) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (l in CompanionLevel.entries) {
            val on = l == selected
            Panel(
                color = if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
                onClick = { onSelect(l) }, padding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(l.label, style = MaterialTheme.typography.titleMedium)
                        Text(l.hint, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    RadioButton(on, null)
                }
            }
        }
    }
}

@Composable
private fun SettingRow(title: String, value: String, hint: String? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (value.isNotEmpty()) Text(value, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary)
        else Glyph(R.drawable.ic_chevron, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Stepper(title: String, value: Int, range: IntRange, show: (Int) -> String, step: Int = 1, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        IconButton({ onChange((value - step).coerceIn(range)) }, enabled = value > range.first) { Glyph(R.drawable.ic_minus, "أنقص $title") }
        Text(show(value), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        IconButton({ onChange((value + step).coerceIn(range)) }, enabled = value < range.last) { Glyph(R.drawable.ic_plus, "زد $title") }
    }
}

@Composable
private fun <T> ChoiceDialog(title: String, options: List<T>, selected: T, label: (T) -> String, onDismiss: () -> Unit, onPick: (T) -> Unit) {
    AlertDialog(onDismiss, { TextButton(onDismiss) { Text("إغلاق") } }, title = { Text(title) }, text = {
        LazyColumn(Modifier.heightIn(max = 420.dp)) {
            items(options) { o ->
                Row(Modifier.fillMaxWidth().clickable { onPick(o) }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(o == selected, null)
                    Text(label(o), Modifier.padding(start = 10.dp), style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    })
}

/** اختيار المدينة شاشة كاملة، فالقائمة طويلة والبحث يفتح لوحة المفاتيح. */
@Composable
fun CityScreen(onBack: () -> Unit, onPick: (City) -> Unit) {
    var q by rememberSaveable { mutableStateOf("") }
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
        BackBar("مدينتك", onBack)
        OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), placeholder = { Text("ابحث") }, singleLine = true, shape = CardShape)
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(vertical = 8.dp)) {
            items(Cities.all.filter { q.isBlank() || q.trim() in it.name || q.trim() in it.country }) { c ->
                Row(Modifier.fillMaxWidth().clickable { onPick(c) }.padding(horizontal = 22.dp, vertical = 14.dp)) {
                    Text(c.name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    Text(c.country, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

package app.rafeeq.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.rafeeq.core.Settings

/** ثلاث خطوات: الاسم، والمكان، ومقدار التذكير. */
@Composable
fun OnboardingScreen(s: Settings, actions: SettingsActions, startStep: Int = 0, onDone: () -> Unit) {
    var step by rememberSaveable { mutableIntStateOf(startStep) }
    var city by rememberSaveable { mutableStateOf(false) }
    if (city) return CityScreen({ city = false }) { c -> actions.update { it.at(c) }; city = false }
    BackHandler(step > 0) { step-- }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding().imePadding().padding(24.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Spacer(Modifier.height(28.dp))
            when (step) {
                0 -> {
                    Heading("السلام عليكم، أنا رفيقك", "أمشي معك يومك: أذكّرك بالصلاة والضحى والأذكار، وبالدعاء في وقته.")
                    OutlinedTextField(s.name, { n -> actions.update { it.copy(name = n.take(24)) } }, Modifier.fillMaxWidth(), label = { Text("وش أناديك؟") }, singleLine = true, shape = CardShape)
                }
                1 -> {
                    Heading("وين أنت؟", "أحسب مواقيت الصلاة على مدينتك. الحساب داخل جوالك ولا يحتاج إنترنت.")
                    Panel {
                        Text("المدينة", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(s.placeName, style = MaterialTheme.typography.headlineSmall)
                    }
                    Button(actions::locate, Modifier.fillMaxWidth()) { Text("حدّد موقعي") }
                    OutlinedButton({ city = true }, Modifier.fillMaxWidth()) { Text("أختار المدينة بنفسي") }
                }
                else -> {
                    Heading("كم تبيني أكلمك؟", "تقدر تغيّره بعدين، وتوقف أي تذكير لحاله.")
                    LevelPicker(s.level) { l -> actions.update { it.copy(enabled = l.groups) } }
                    Text("بأطلب منك السماح بالتنبيهات، بدونها ما أقدر أذكّرك.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 12.dp)) {
            if (step > 0) TextButton({ step-- }) { Text("رجوع") }
            Spacer(Modifier.weight(1f))
            Button({ if (step < 2) step++ else onDone() }) { Text(if (step < 2) "التالي" else "يلا نبدأ") }
        }
    }
}

@Composable
private fun Heading(title: String, body: String) {
    Text(title, style = MaterialTheme.typography.displaySmall)
    Text(body, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

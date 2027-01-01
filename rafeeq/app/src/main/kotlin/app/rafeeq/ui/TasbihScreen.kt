package app.rafeeq.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val PHRASES = listOf(
    "سُبْحَانَ اللَّهِ", "الْحَمْدُ لِلَّهِ", "اللَّهُ أَكْبَرُ", "لَا إِلَهَ إِلَّا اللَّهُ", "أَسْتَغْفِرُ اللَّهَ",
    "اللَّهُمَّ صَلِّ عَلَى مُحَمَّدٍ", "سُبْحَانَ اللَّهِ وَبِحَمْدِهِ", "لَا حَوْلَ وَلَا قُوَّةَ إِلَّا بِاللَّهِ",
)
private val TARGETS = listOf(33, 100, 0)

@Composable
fun TasbihScreen(today: () -> Int, onCount: () -> Unit) {
    var phrase by rememberSaveable { mutableIntStateOf(0) }
    var target by rememberSaveable { mutableIntStateOf(33) }
    var count by rememberSaveable { mutableIntStateOf(0) }
    val haptics = LocalHapticFeedback.current
    Column(Modifier.fillMaxSize().statusBarsPadding().padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("المسبحة", Modifier.fillMaxWidth().padding(horizontal = 20.dp), style = MaterialTheme.typography.headlineMedium)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PHRASES.forEachIndexed { i, p -> FilterChip(i == phrase, { phrase = i; count = 0 }, { Text(p, fontFamily = Amiri, fontSize = 18.sp, lineHeight = 36.sp) }, Modifier.height(46.dp)) }
        }
        Box(Modifier.weight(1f), Alignment.Center) {
            CircularProgressIndicator(
                { if (target == 0) 0f else (if (count > 0 && count % target == 0) 1f else (count % target) / target.toFloat()) },
                Modifier.size(292.dp), strokeWidth = 8.dp, trackColor = MaterialTheme.colorScheme.surfaceVariant,
            )
            Surface(
                Modifier.size(260.dp).clip(CircleShape)
                    .clickable(remember { MutableInteractionSource() }, null) {
                        count++; onCount()
                        haptics.performHapticFeedback(if (target > 0 && count % target == 0) HapticFeedbackType.LongPress else HapticFeedbackType.TextHandleMove)
                    }
                    .semantics { contentDescription = "سبّح، العدد $count" },
                CircleShape, MaterialTheme.colorScheme.surfaceContainer,
            ) {
                Column(Modifier.padding(24.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                    Text(if (count == 0) "ابدأ" else count.ar(), style = MaterialTheme.typography.displaySmall.copy(fontSize = 64.sp, lineHeight = 84.sp), color = MaterialTheme.colorScheme.primary)
                    Text(PHRASES[phrase], style = dhikrStyle(1f), textAlign = TextAlign.Center)
                }
            }
        }
        Text("سبّحت اليوم ${(today() + 0 * count).ar()}", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            for (t in TARGETS) FilterChip(t == target, { target = t; count = 0 }, { Text(if (t == 0) "بلا حد" else t.ar()) })
            TextButton({ count = 0 }) { Text("صفّر") }
        }
    }
}

package app.rafeeq.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.rafeeq.R
import app.rafeeq.core.Adhkar
import app.rafeeq.core.Deck
import app.rafeeq.core.DeckGroup
import app.rafeeq.core.Dhikr
import kotlinx.coroutines.launch

@Composable
fun LibraryScreen(onOpen: (String) -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val q = plain(query)
    val matches = Adhkar.decks.filter { d -> q.isBlank() || q in plain(d.title) || d.items.any { q in plain(it.text) } }
    LazyColumn(
        Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Text("الأذكار والأدعية", Modifier.padding(4.dp), style = MaterialTheme.typography.headlineMedium)
            OutlinedTextField(
                query, { query = it }, Modifier.fillMaxWidth().padding(vertical = 6.dp), singleLine = true,
                placeholder = { Text("دوّر عن دعاء") }, leadingIcon = { Glyph(R.drawable.ic_search, tint = MaterialTheme.colorScheme.onSurfaceVariant) }, shape = CardShape,
            )
        }
        for (group in DeckGroup.entries) {
            val decks = matches.filter { it.group == group }
            if (decks.isEmpty()) continue
            item(group.name) { SectionTitle(group.label) }
            items(decks, { it.id }) { d ->
                Panel(onClick = { onOpen(d.id) }, padding = PaddingValues(horizontal = 18.dp, vertical = 14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(d.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        Text(d.items.size.ar(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Glyph(R.drawable.ic_chevron, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        if (matches.isEmpty()) item { Text("ما لقيت «$query». جرّب كلمة ثانية.", Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge) }
    }
}

/** للبحث دون تشكيل ولا فرق بين الهمزات. */
private fun plain(s: String) = s.replace(Regex("[\\u064B-\\u065F\\u0670\\u0640]"), "")
    .replace(Regex("[أإآ]"), "ا").replace('ة', 'ه').replace('ى', 'ي').trim()

@Composable
fun DeckScreen(
    deck: Deck,
    duas: List<String>,
    textScale: Float,
    onTextScale: (Float) -> Unit,
    onDuas: (List<String>) -> Unit,
    onBack: () -> Unit,
    onFinish: () -> Unit,
) {
    val counts = remember(deck.id) { mutableStateMapOf<String, Int>() }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val context = LocalContext.current
    val finished = deck.items.count { (counts[it.id] ?: 0) >= it.count }

    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
        BackBar(deck.title, onBack) {
            IconButton({ onTextScale(textScale - .1f) }) { Glyph(R.drawable.ic_minus, "تصغير الخط") }
            IconButton({ onTextScale(textScale + .1f) }) { Glyph(R.drawable.ic_plus, "تكبير الخط") }
        }
        LinearProgressIndicator({ finished / deck.items.size.toFloat() }, Modifier.fillMaxWidth(), trackColor = MaterialTheme.colorScheme.surfaceVariant, drawStopIndicator = {})
        LazyColumn(Modifier.weight(1f), list, PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item("note") {
                deck.note?.let { Text(it.arabicDigits(), Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                deck.link?.let { l ->
                    OutlinedButton({ runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(l.url))) } }, Modifier.padding(top = 8.dp)) { Text(l.label) }
                }
            }
            itemsIndexed(deck.items, { _, d -> d.id }) { i, d ->
                DhikrCard(d, counts[d.id] ?: 0, textScale) {
                    val n = (counts[d.id] ?: 0) + 1
                    if (n <= d.count) counts[d.id] = n
                    if (n == d.count) {
                        haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        scope.launch { list.animateScrollToItem(i + 2) }
                    } else if (n < d.count) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                }
            }
            if (deck.personal) item("personal") { PersonalDuas(duas, textScale, onDuas) }
            item("finish") {
                Button(onFinish, Modifier.fillMaxWidth().padding(vertical = 8.dp)) { Text(if (finished == deck.items.size) "تقبّل الله منك" else "انتهيت") }
            }
        }
    }
}

@Composable
private fun DhikrCard(d: Dhikr, count: Int, scale: Float, onTap: () -> Unit) {
    val complete = count >= d.count
    val c = MaterialTheme.colorScheme
    Panel(Modifier.alpha(if (complete) .55f else 1f), onClick = onTap) {
        Text(if (d.quran) "﴿${d.text}﴾" else d.text, style = dhikrStyle(scale))
        d.virtue?.let { Text(it.arabicDigits(), Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodyMedium, color = c.secondary) }
        Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(d.source, Modifier.weight(1f).padding(end = 8.dp), style = MaterialTheme.typography.bodySmall, color = c.onSurfaceVariant)
            Box(contentAlignment = Alignment.Center) {
                CircularProgressIndicator({ count / d.count.toFloat() }, Modifier.size(52.dp), strokeWidth = 4.dp, trackColor = c.surfaceVariant)
                if (complete) Glyph(R.drawable.ic_check, "تم", tint = c.primary)
                else Text((d.count - count).ar(), style = MaterialTheme.typography.titleMedium, color = c.primary)
            }
        }
    }
}

@Composable
private fun PersonalDuas(duas: List<String>, scale: Float, onChange: (List<String>) -> Unit) {
    var draft by rememberSaveable { mutableStateOf("") }
    Panel(color = MaterialTheme.colorScheme.secondaryContainer) {
        val on = MaterialTheme.colorScheme.onSecondaryContainer
        Text("دعواتي", style = MaterialTheme.typography.titleLarge, color = on)
        Text("اكتب حاجتك ومن تحب أن تدعو له، وأذكّرك بها في أوقات الإجابة.", style = MaterialTheme.typography.bodyMedium, color = on)
        for (dua in duas) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(dua, Modifier.weight(1f).padding(vertical = 4.dp), style = dhikrStyle(scale * .85f).copy(color = on))
            IconButton({ onChange(duas - dua) }) { Glyph(R.drawable.ic_delete, "احذف", tint = on) }
        }
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(draft, { draft = it }, Modifier.weight(1f), placeholder = { Text("اللهم…") }, shape = CardShape)
            TextButton({ onChange((duas + draft.trim()).distinct()); draft = "" }, enabled = draft.isNotBlank()) { Text("أضف") }
        }
    }
}

@Composable
fun dhikrStyle(scale: Float) = TextStyle(
    fontFamily = Amiri, fontSize = (22 * scale).sp, lineHeight = (42 * scale).sp, color = MaterialTheme.colorScheme.onSurface,
)

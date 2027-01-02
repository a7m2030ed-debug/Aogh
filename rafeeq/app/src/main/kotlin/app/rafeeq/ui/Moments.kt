package app.rafeeq.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.rafeeq.R

internal class Moment(val deck: String, val label: String, @DrawableRes val icon: Int)

/** مرتبة على يوم الإنسان: من استيقاظه إلى نومه، وما يعرض له بينهما. */
internal val MOMENTS = listOf(
    Moment("waking", "صحيت من النوم", R.drawable.ic_sunrise),
    Moment("toilet", "دورة المياه", R.drawable.ic_washroom),
    Moment("wudu", "أتوضأ", R.drawable.ic_wudu),
    Moment("clothes", "ألبس ثوبي", R.drawable.ic_clothes),
    Moment("new_clothes", "لابس جديد", R.drawable.ic_new),
    Moment("leave_home", "طالع من البيت", R.drawable.ic_leave),
    Moment("ride", "ركبت السيارة", R.drawable.ic_car),
    Moment("adhan", "سمعت الأذان", R.drawable.ic_adhan),
    Moment("to_mosque", "رايح للمسجد", R.drawable.ic_to_mosque),
    Moment("mosque_enter", "داخل المسجد", R.drawable.ic_mosque),
    Moment("mosque_exit", "طالع من المسجد", R.drawable.ic_exit),
    Moment("hard_matter", "عندي اختبار", R.drawable.ic_exam),
    Moment("istikhara", "محتار في أمر", R.drawable.ic_choice),
    Moment("food", "على الأكل", R.drawable.ic_food),
    Moment("food_done", "خلّصت الأكل", R.drawable.ic_done_food),
    Moment("guest", "معزوم عند أحد", R.drawable.ic_guest),
    Moment("thanks", "أحد خدمني", R.drawable.ic_gift),
    Moment("sneeze", "عطست", R.drawable.ic_sneeze),
    Moment("admire", "شي أعجبني", R.drawable.ic_star),
    Moment("good_news", "جاني خبر حلو", R.drawable.ic_celebrate),
    Moment("anger", "معصّب", R.drawable.ic_anger),
    Moment("distress", "ضايق صدري", R.drawable.ic_heart),
    Moment("doubts", "جاني وسواس", R.drawable.ic_mind),
    Moment("calamity", "صار لي مكروه", R.drawable.ic_falling),
    Moment("debt", "عليّ دين", R.drawable.ic_debt),
    Moment("pain", "فيني ألم", R.drawable.ic_pain),
    Moment("sick", "أزور مريض", R.drawable.ic_sick),
    Moment("condolence", "أعزّي أحد", R.drawable.ic_condolence),
    Moment("graves", "عند المقابر", R.drawable.ic_graves),
    Moment("wedding", "أبارك لعريس", R.drawable.ic_wedding),
    Moment("rain", "نزل المطر", R.drawable.ic_rain),
    Moment("wind", "ريح قوية", R.drawable.ic_wind),
    Moment("thunder", "سمعت الرعد", R.drawable.ic_thunder),
    Moment("travel", "مسافر", R.drawable.ic_travel),
    Moment("farewell", "أودّع مسافر", R.drawable.ic_farewell),
    Moment("stopover", "نزلت مكان", R.drawable.ic_camp),
    Moment("travel_back", "راجع من السفر", R.drawable.ic_return),
    Moment("enter_home", "داخل البيت", R.drawable.ic_home),
    Moment("kids", "أحصّن عيالي", R.drawable.ic_kids),
    Moment("quran", "أقرأ القرآن", R.drawable.ic_book),
    Moment("sujud_tilawa", "سجدة تلاوة", R.drawable.ic_sujud),
    Moment("majlis", "قايم من المجلس", R.drawable.ic_gathering),
    Moment("sleep", "بأنام", R.drawable.ic_bed),
    Moment("bad_dream", "حلم مزعج", R.drawable.ic_dream),
    Moment("night_waking", "صحيت بالليل", R.drawable.ic_night),
)

fun isMoment(deck: String) = MOMENTS.any { it.deck == deck }

/** ما لم يُقرأ أولًا بترتيب اليوم، ثم ما قُرئ باهتًا في الآخر بترتيب قراءته. */
internal fun ordered(finished: List<String>): List<Moment> =
    MOMENTS.filter { it.deck !in finished } + finished.mapNotNull { id -> MOMENTS.find { it.deck == id } }

@Composable
internal fun Moments(finished: List<String>, state: LazyListState, onOpen: (String) -> Unit) {
    LazyRow(state = state, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        items(ordered(finished), { it.deck }) { m -> MomentTile(m, m.deck in finished) { onOpen(m.deck) } }
    }
}

@Composable
private fun MomentTile(m: Moment, finished: Boolean, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Surface(
        onClick, Modifier.alpha(if (finished) .42f else 1f).semantics { if (finished) stateDescription = "قُرئت" },
        shape = RoundedCornerShape(18.dp), color = c.surfaceContainer,
    ) {
        Box {
            Column(Modifier.width(100.dp).padding(vertical = 12.dp, horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Glyph(m.icon, size = 26.dp, tint = c.primary)
                Text(m.label, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, maxLines = 1)
            }
            if (finished) Box(Modifier.align(Alignment.TopStart).padding(8.dp)) { Glyph(R.drawable.ic_check, size = 16.dp, tint = c.primary) }
        }
    }
}

package app.rafeeq.core

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AdhkarTest {
    @Test
    fun everyReminderOpensARealDeck() {
        val planner = DayPlanner(Settings())
        for (i in 0L..370) for (e in planner.fullDay(LocalDate.of(2027, 1, 1).plusDays(i))) {
            assertNotNull(Adhkar.deck(e.deck), "${e.kind} → ${e.deck}")
        }
    }

    @Test
    fun decksAreUsable() {
        assertEquals(Adhkar.decks.size, Adhkar.decks.map { it.id }.toSet().size)
        for (deck in Adhkar.decks) {
            assertTrue(deck.items.isNotEmpty(), deck.id)
            assertEquals(deck.items.size, deck.items.map { it.id }.toSet().size, "تكرار في ${deck.id}")
            assertTrue(deck.items.all { it.count >= 1 })
        }
        val used = Adhkar.decks.flatMap { it.items }.map { it.id }.toSet()
        assertEquals(emptySet(), Adhkar.all.map { it.id }.toSet() - used, "أذكار لا تظهر في أي مجموعة")
    }

    @Test
    fun everyHadithOutsideTheTwoSahihsSaysWhoAuthenticatedIt() {
        for (d in Adhkar.all.filterNot { it.quran || it.id == "salawat" }) {
            val s = d.source
            assertTrue(s.startsWith("صحيح البخاري") || s.startsWith("صحيح مسلم") || listOf("صححه", "حسّنه", "أثبته").any { it in s }, "${d.id}: $s")
        }
    }

    @Test
    fun weakNarrationsStayOut() {
        // ضعّفها الألباني: أشهدك وأشهد حملة عرشك، ما أصبح بي من نعمة، حسبي الله سبعًا، خير المولج
        val weak = listOf("حملة عرشك", "ما أصبح بي من نعمة", "حسبي الله لا إله إلا هو", "خير المولج", "ثلاثة لا ترد دعوتهم")
        fun plain(s: String) = s.replace(Regex("[\\u064B-\\u0652]"), "").replace("أُ", "أ")
        val texts = Adhkar.all.map { it.text } + Adhkar.decks.mapNotNull { it.note }
        for (w in weak) assertTrue(texts.none { w in plain(it) }, w)
    }
}

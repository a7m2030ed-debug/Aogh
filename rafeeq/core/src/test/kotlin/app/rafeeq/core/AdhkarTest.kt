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
}

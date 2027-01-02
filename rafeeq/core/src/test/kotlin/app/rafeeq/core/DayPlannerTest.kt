package app.rafeeq.core

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DayPlannerTest {
    private val zone = ZoneId.of("Asia/Riyadh")
    private val dammam = Cities.all.first { it.name == "الدمام" }
    private val settings = Settings(name = "أحمد", point = dammam.point, leaveHomeTime = LocalTime.of(7, 0))
    private val planner = DayPlanner(settings)
    private val year = (0L..364).map { LocalDate.of(2027, 1, 1).plusDays(it) }

    private fun List<DayEvent>.one(k: EventKind) = single { it.kind == k }

    @Test
    fun hijriCalendarIsUmmAlQura() {
        assertEquals(Hijri(1448, 9, 1), Hijri.of(LocalDate.of(2027, 2, 8)))
        assertEquals(8, Hijri.of(LocalDate.of(2027, 2, 8), adjustDays = -1).month)
    }

    @Test
    fun duhaIsAlwaysInsideItsTimeEvenWhenDhuhrIsEarly() {
        for (day in year) {
            val t = planner.times(day)
            val duha = planner.fullDay(day).one(EventKind.DUHA)
            assertTrue(duha.at >= t.sunrise.plusMinutes(20) && duha.at <= t.dhuhr.minusMinutes(35), "$day ${duha.at}")
            assertTrue(duha.until < t.dhuhr)
        }
        // الساعة ١١ كما طلبها المستخدم حين يتسع الوقت لها.
        assertEquals(LocalTime.of(11, 0), planner.fullDay(LocalDate.of(2027, 7, 4)).one(EventKind.DUHA).at.toLocalTime())
    }

    @Test
    fun nothingButSilentRemindersDuringPrayer() {
        for (day in year) {
            val t = planner.times(day)
            val events = planner.fullDay(day)
            for (p in Prayer.entries) {
                val end = planner.iqama(t, p).plusMinutes(DayPlanner.PRAYER_LENGTH)
                val noisy = events.filter { it.kind.tone != Tone.SILENT && it.at > t.of(p) && it.at < end }
                assertTrue(noisy.isEmpty(), "$day ${p.label}: $noisy")
            }
        }
    }

    @Test
    fun fridayHasItsOwnPlan() {
        val friday = LocalDate.of(2027, 1, 1)
        assertEquals(DayOfWeek.FRIDAY, friday.dayOfWeek)
        val events = planner.fullDay(friday)
        val t = planner.times(friday)
        assertEquals(t.maghrib.minusMinutes(60), events.one(EventKind.FRIDAY_LAST_HOUR).at)
        assertEquals(t.maghrib, events.one(EventKind.FRIDAY_LAST_HOUR).until)
        assertNotNull(events.one(EventKind.KAHF))
        assertEquals("صلاة الجمعة", events.first { it.prayer == Prayer.DHUHR }.title)
        assertTrue(events.none { it.kind == EventKind.BETWEEN && it.prayer == Prayer.DHUHR })
        assertTrue(planner.fullDay(friday.plusDays(1)).none { it.kind.group == ReminderGroup.FRIDAY })
    }

    @Test
    fun voluntaryFastingNeverSuggestedOnForbiddenDaysOrInRamadan() {
        for (day in year) {
            val h = Hijri.of(day)
            if (h.isRamadan || h.isFastingForbidden) assertNull(planner.fastingReason(day), "$day $h")
        }
        val arafah = year.first { Hijri.of(it).run { month == 12 && day == 9 } }
        assertTrue(planner.fastingReason(arafah)!!.contains("عرفة"))
        // ١٣ ذو الحجة من أيام التشريق، فلا تُذكر فيه «الأيام البيض».
        assertNull(planner.fastingReason(arafah.plusDays(4)))
    }

    @Test
    fun ramadanDay() {
        val day = LocalDate.of(2027, 2, 28) // ٢١ رمضان ١٤٤٨
        assertEquals(21, Hijri.of(day).day)
        val events = planner.fullDay(day)
        assertEquals("iftar", events.first { it.kind == EventKind.ADHAN && it.prayer == Prayer.MAGHRIB }.deck)
        assertEquals("ليلة 22 رمضان", events.one(EventKind.LAYLAT_AL_QADR).note)
        assertTrue(events.one(EventKind.SUHOOR).at < planner.times(day).fajr)
        assertTrue(events.none { it.kind == EventKind.FAST_TOMORROW })
    }

    @Test
    fun nowFollowsThePrayer() {
        val day = LocalDate.of(2027, 1, 3)
        val t = planner.times(day)
        fun kindAt(minutes: Long) = planner.now(t.dhuhr.plusMinutes(minutes))?.kind
        assertEquals(EventKind.ADHAN, kindAt(1))
        assertEquals(EventKind.BETWEEN, kindAt(10))
        assertEquals(EventKind.ADHAN, kindAt(25))
        assertEquals(EventKind.AFTER_PRAYER, kindAt(40))
    }

    @Test
    fun upcomingRespectsTogglesAndOrder() {
        val calm = DayPlanner(settings.copy(enabled = CompanionLevel.CALM.groups))
        val events = calm.upcoming(LocalDate.of(2027, 1, 3).atStartOfDay(zone))
        assertTrue(events.isNotEmpty() && events.all { it.kind.group in CompanionLevel.CALM.groups })
        assertEquals(events.sortedBy { it.at }, events)
    }

    @Test
    fun sleepAfterMidnightBelongsToTheSameNight() {
        val late = DayPlanner(settings.copy(sleepTime = LocalTime.of(0, 30)))
        val day = LocalDate.of(2027, 1, 3)
        val sleep = late.fullDay(day).one(EventKind.SLEEP)
        assertEquals(day.plusDays(1), sleep.at.toLocalDate())
        assertEquals(day, sleep.day)
    }

    @Test
    fun idsAreUniqueAndEveryEventHasWords() {
        val seen = HashSet<String>()
        for (day in year) for (e in planner.fullDay(day)) {
            assertTrue(seen.add(e.id), e.id)
            for (name in listOf("أحمد", "")) {
                val line = Phrases.of(e, name)
                for (text in listOf(line.title, line.body)) {
                    assertTrue(text.isNotBlank())
                    assertFalse('{' in text || "null" in text || text.startsWith("،") || "  " in text || " ،" in text, text)
                }
            }
        }
    }

    @Test
    fun nameIsDroppedCleanlyWhenMissing() {
        assertEquals("يلا، أذّن الظهر", Phrases.fill("يلا {name}، أذّن الظهر", ""))
        assertEquals("يلا أحمد، أذّن الظهر", Phrases.fill("يلا {name}، أذّن الظهر", " أحمد "))
        assertEquals("صلّيت العصر؟", Phrases.fill("{name}، صلّيت العصر؟", ""))
    }

    @Test
    fun nearestCityOnlyWhenActuallyNear() {
        assertEquals("الخبر", Cities.nearest(GeoPoint(26.29, 50.20))?.name)
        assertNull(Cities.nearest(GeoPoint(-6.2, 106.8))) // جاكرتا
    }

    @Test
    fun theDayRunsFromFajrToFajr() {
        val planner = DayPlanner(Settings())
        val day = LocalDate.of(2027, 1, 3)
        val fajr = planner.times(day).fajr
        assertEquals(day, planner.dayFromFajr(fajr))
        assertEquals(day.minusDays(1), planner.dayFromFajr(fajr.minusMinutes(1)))
        assertEquals(day, planner.dayFromFajr(planner.times(day.plusDays(1)).fajr.minusMinutes(1)))
    }

    @Test
    fun morningAndEveningRemindersAskNotToForget() {
        val events = DayPlanner(Settings()).let { p -> (0L..3).flatMap { p.fullDay(LocalDate.of(2027, 1, 3).plusDays(it)) } }
        for (e in events.filter { it.kind == EventKind.MORNING }) assertEquals("لا تنسى أذكار الصباح يا أحمد", Phrases.of(e, "أحمد").title)
        for (e in events.filter { it.kind == EventKind.EVENING }) assertEquals("لا تنسى أذكار المساء", Phrases.of(e, "").title)
    }
}

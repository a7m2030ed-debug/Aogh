package app.rafeeq.core

import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PrayerTimesTest {
    private val riyadh = ZoneId.of("Asia/Riyadh")

    /**
     * ١٢ مدينة × كل أسبوع لسنة ونصف، مقارنةً بجدول تقويم أم القرى المنشور.
     * في أيام قليلة (مثل 2027-04-09) يستعمل التقويم المنشور شمس اليوم السابق، فيبلغ الفرق دقيقتين.
     */
    @Test
    fun matchesPublishedUmmAlQuraTimetable() {
        val rows = javaClass.getResource("/umm_al_qura.csv")!!.readText().trim().lines().drop(1)
        val diffs = rows.flatMap { row ->
            val c = row.split(",")
            val t = PrayerCalculator.compute(LocalDate.parse(c[3]), GeoPoint(c[1].toDouble(), c[2].toDouble()), riyadh)
            listOf(t.fajr, t.sunrise, t.dhuhr, t.asr, t.maghrib, t.isha).mapIndexed { i, z ->
                abs(Duration.between(LocalTime.parse(c[4 + i]), z.toLocalTime()).toMinutes())
            }
        }
        val exact = diffs.count { it == 0L }
        val withinOne = diffs.count { it <= 1 }
        val summary = "exact=$exact withinOne=$withinOne total=${diffs.size} worst=${diffs.max()}"
        println(summary)
        assertTrue(diffs.max() <= 2, summary)
        assertTrue(exact >= diffs.size * 0.95, summary)
        assertTrue(withinOne >= diffs.size * 0.995, summary)
    }

    @Test
    fun datesStayOnTheRequestedDayFarFromGreenwich() {
        for (z in listOf("Pacific/Auckland" to GeoPoint(-36.85, 174.76), "America/Los_Angeles" to GeoPoint(34.05, -118.24))) {
            val d = LocalDate.of(2027, 3, 10)
            val t = PrayerCalculator.compute(d, z.second, ZoneId.of(z.first), CalcMethod.MUSLIM_WORLD_LEAGUE)
            listOf(t.fajr, t.sunrise, t.dhuhr, t.asr, t.maghrib, t.isha).forEach { assertEquals(d, it.toLocalDate()) }
            assertTrue(t.dhuhr.hour in 11..13)
        }
    }

    @Test
    fun highLatitudeSummerStillHasOrderedTimes() {
        val t = PrayerCalculator.compute(LocalDate.of(2027, 6, 21), GeoPoint(59.91, 10.75), ZoneId.of("Europe/Oslo"), CalcMethod.MUSLIM_WORLD_LEAGUE)
        val all = listOf(t.fajr, t.sunrise, t.dhuhr, t.asr, t.maghrib, t.isha)
        assertEquals(all.sorted(), all)
    }
}

package app.rafeeq.core

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.tan

data class GeoPoint(val lat: Double, val lng: Double)

enum class Prayer(val label: String) {
    FAJR("الفجر"), DHUHR("الظهر"), ASR("العصر"), MAGHRIB("المغرب"), ISHA("العشاء")
}

/** طرق حساب الفجر والعشاء. العشاء إمّا بزاوية وإمّا بدقائق بعد المغرب. */
enum class CalcMethod(
    val label: String,
    val fajrAngle: Double,
    val ishaAngle: Double? = null,
    val ishaMinutes: Long? = null,
    val ishaMinutesRamadan: Long? = ishaMinutes,
) {
    UMM_AL_QURA("أم القرى — السعودية", 18.5, ishaMinutes = 90, ishaMinutesRamadan = 120),
    QATAR("قطر", 18.0, ishaMinutes = 90),
    KUWAIT("الكويت", 18.0, ishaAngle = 17.5),
    DUBAI("الإمارات", 18.2, ishaAngle = 18.2),
    EGYPT("الهيئة المصرية للمساحة", 19.5, ishaAngle = 17.5),
    MUSLIM_WORLD_LEAGUE("رابطة العالم الإسلامي", 18.0, ishaAngle = 17.0),
    KARACHI("جامعة العلوم الإسلامية — كراتشي", 18.0, ishaAngle = 18.0),
    NORTH_AMERICA("أمريكا الشمالية ISNA", 15.0, ishaAngle = 15.0),
}

data class DayTimes(
    val date: LocalDate,
    val fajr: ZonedDateTime,
    val sunrise: ZonedDateTime,
    val dhuhr: ZonedDateTime,
    val asr: ZonedDateTime,
    val maghrib: ZonedDateTime,
    val isha: ZonedDateTime,
) {
    fun of(p: Prayer): ZonedDateTime = when (p) {
        Prayer.FAJR -> fajr
        Prayer.DHUHR -> dhuhr
        Prayer.ASR -> asr
        Prayer.MAGHRIB -> maghrib
        Prayer.ISHA -> isha
    }
}

/**
 * حساب المواقيت دون إنترنت، على منهج تقويم أم القرى:
 * الظهر عند الزوال، والفجر والعصر على ميل الشمس عند 21:00 UT، والشروق والغروب عند ارتفاع −0.8333°
 * محسوبًا في لحظته. الشروق يُقرَّب للأدنى وما سواه للأعلى.
 */
object PrayerCalculator {
    private const val HORIZON = -0.8333
    private const val DAY_MS = 86_400_000.0

    fun compute(
        date: LocalDate,
        at: GeoPoint,
        zone: ZoneId,
        method: CalcMethod = CalcMethod.UMM_AL_QURA,
        hanafiAsr: Boolean = false,
        isRamadan: Boolean = Hijri.of(date).isRamadan,
    ): DayTimes {
        val transit = transit(date, at, zone)
        // يستعمل التقويم ميلًا واحدًا لليوم كله، عند 21:00 UT من التاريخ نفسه.
        val calendarSun = sunAt(date.atTime(21, 0).toInstant(ZoneOffset.UTC))

        val sunrise = crossing(transit, at, HORIZON, -1) ?: transit.minus(6, ChronoUnit.HOURS)
        val maghrib = crossing(transit, at, HORIZON, +1) ?: transit.plus(6, ChronoUnit.HOURS)
        val night = Duration.ofDays(1) - Duration.between(sunrise, maghrib)

        val shadow = if (hanafiAsr) 2.0 else 1.0
        val asrAltitude = deg(atan(1.0 / (shadow + tan(rad(abs(at.lat - calendarSun.declination))))))
        val asr = transit.plusHours(hourAngle(at.lat, calendarSun.declination, asrAltitude) ?: 3.5)

        // في خطوط العرض العالية قد لا تبلغ الشمس الزاوية أصلًا؛ يُؤخذ حينئذ سُبع الليل.
        val fajr = hourAngle(at.lat, calendarSun.declination, -method.fajrAngle)
            ?.let { transit.plusHours(-it) } ?: sunrise.minus(night.dividedBy(7))

        val zoneTime = { i: Instant, up: Boolean -> i.toMinute(up).atZone(zone) }
        val maghribZ = zoneTime(maghrib.plusSeconds(1), true)
        val ishaMinutes = if (isRamadan) method.ishaMinutesRamadan else method.ishaMinutes
        val isha = if (ishaMinutes != null) maghribZ.plusMinutes(ishaMinutes) else {
            val exact = crossing(transit, at, -method.ishaAngle!!, +1) ?: maghrib.plus(night.dividedBy(7))
            zoneTime(exact.plusSeconds(1), true)
        }
        return DayTimes(
            date = date,
            fajr = zoneTime(fajr.plusSeconds(1), true),
            sunrise = zoneTime(sunrise.minusSeconds(2), false),
            dhuhr = zoneTime(transit.plusSeconds(1), true),
            asr = zoneTime(asr.plusSeconds(1), true),
            maghrib = maghribZ,
            isha = isha,
        )
    }

    private class Sun(val declination: Double, val equationOfTimeMinutes: Double)

    /** موقع الشمس الظاهري (Meeus، الفصل 25) — دقته نحو 0.01°. */
    private fun sunAt(t: Instant): Sun {
        val jd = t.toEpochMilli() / DAY_MS + 2440587.5 + 69.0 / 86400.0
        val c = (jd - 2451545.0) / 36525.0
        val l0 = norm(280.46646 + c * (36000.76983 + 0.0003032 * c))
        val m = rad(norm(357.52911 + c * (35999.05029 - 0.0001537 * c)))
        val center = sin(m) * (1.914602 - c * (0.004817 + 0.000014 * c)) +
            sin(2 * m) * (0.019993 - 0.000101 * c) + sin(3 * m) * 0.000289
        val omega = rad(125.04 - 1934.136 * c)
        val lambda = rad(l0 + center - 0.00569 - 0.00478 * sin(omega))
        val eps = rad(23.0 + (26.0 + (21.448 - c * (46.815 + c * (0.00059 - c * 0.001813))) / 60.0) / 60.0 + 0.00256 * cos(omega))
        val ra = norm(deg(atan2(cos(eps) * sin(lambda), cos(lambda))))
        val nutationRa = -0.00478 * sin(omega) * cos(eps)
        var eot = l0 - 0.0057183 - ra + nutationRa
        if (eot > 180) eot -= 360.0
        if (eot < -180) eot += 360.0
        return Sun(deg(asin(sin(eps) * sin(lambda))), eot * 4)
    }

    private fun transit(date: LocalDate, at: GeoPoint, zone: ZoneId): Instant {
        val localNoon = date.atTime(12, 0).atZone(zone)
        // منتصف النهار الشمسي المتوسط على خط الطول، من أقرب يوم لليوم المدني المطلوب.
        val base = date.atTime(12, 0).toInstant(ZoneOffset.UTC).plusHours(-at.lng / 15.0)
        val drift = Duration.between(base, localNoon.toInstant()).toMillis() / DAY_MS
        val mean = base.plus(floor(drift + 0.5).toLong(), ChronoUnit.DAYS)
        var t = mean
        repeat(3) { t = mean.plusHours(-sunAt(t).equationOfTimeMinutes / 60.0) }
        return t
    }

    private fun crossing(transit: Instant, at: GeoPoint, altitude: Double, side: Int): Instant? {
        val eot0 = sunAt(transit).equationOfTimeMinutes
        var t = transit
        repeat(4) {
            val sun = sunAt(t)
            val h = hourAngle(at.lat, sun.declination, altitude) ?: return null
            t = transit.plusHours(side * h + (eot0 - sun.equationOfTimeMinutes) / 60.0)
        }
        return t
    }

    /** الزاوية الساعية بالساعات، أو null إن لم تبلغ الشمس هذا الارتفاع. */
    private fun hourAngle(lat: Double, declination: Double, altitude: Double): Double? {
        val x = (sin(rad(altitude)) - sin(rad(lat)) * sin(rad(declination))) / (cos(rad(lat)) * cos(rad(declination)))
        return if (x < -1 || x > 1) null else deg(acos(x)) / 15.0
    }

    private fun Instant.plusHours(h: Double): Instant = plusMillis((h * 3_600_000).toLong())
    private fun Instant.toMinute(up: Boolean): Instant {
        val floor = truncatedTo(ChronoUnit.MINUTES)
        return if (up && floor != this) floor.plus(1, ChronoUnit.MINUTES) else floor
    }

    private fun rad(d: Double) = Math.toRadians(d)
    private fun deg(r: Double) = Math.toDegrees(r)
    private fun norm(d: Double) = d - 360.0 * floor(d / 360.0)
}

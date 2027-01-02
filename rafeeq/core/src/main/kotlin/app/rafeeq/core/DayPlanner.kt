package app.rafeeq.core

import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** نبرة التنبيه: الأذان ينادي، والرفيق ينبّه، وما يقع وأنت في المسجد يصلك صامتًا. */
enum class Tone { CALL, NUDGE, SILENT }

enum class EventKind(
    val group: ReminderGroup,
    val title: String,
    val tone: Tone = Tone.NUDGE,
    /** يظهر في جدول اليوم ويمكن تعليمه «تم». */
    val tracked: Boolean = false,
    /** يصلح أن يكون بطاقة «الآن» في الشاشة الرئيسة. */
    val canBeNow: Boolean = true,
) {
    ADHAN(ReminderGroup.ADHAN, "الصلاة", Tone.CALL, tracked = true),
    BETWEEN(ReminderGroup.BETWEEN, "بين الأذان والإقامة", Tone.SILENT),
    AFTER_PRAYER(ReminderGroup.AFTER_PRAYER, "أذكار بعد الصلاة", Tone.SILENT),
    PRAYER_CHECK(ReminderGroup.PRAYER_CHECK, "قبل خروج الوقت", canBeNow = false),
    MORNING(ReminderGroup.MORNING_EVENING, "أذكار الصباح", tracked = true),
    EVENING(ReminderGroup.MORNING_EVENING, "أذكار المساء", tracked = true),
    BEFORE_MAGHRIB(ReminderGroup.MORNING_EVENING, "قبل الغروب"),
    DUHA(ReminderGroup.DUHA, "صلاة الضحى", tracked = true),
    KAHF(ReminderGroup.FRIDAY, "سورة الكهف", tracked = true),
    JUMUAH_PREP(ReminderGroup.FRIDAY, "التبكير للجمعة"),
    FRIDAY_LAST_HOUR(ReminderGroup.FRIDAY, "آخر ساعة من الجمعة", tracked = true),
    WITR(ReminderGroup.WITR, "الوتر", tracked = true),
    SLEEP(ReminderGroup.SLEEP, "أذكار النوم", tracked = true),
    QIYAM(ReminderGroup.QIYAM, "قيام الليل", tracked = true),
    QURAN(ReminderGroup.QURAN, "ورد القرآن", tracked = true, canBeNow = false),
    FAST_TOMORROW(ReminderGroup.FASTING, "صيام بكرة", canBeNow = false),
    ARAFAH_DUA(ReminderGroup.FASTING, "دعاء يوم عرفة"),
    SUHOOR(ReminderGroup.RAMADAN, "السحور"),
    FASTING_DUA(ReminderGroup.RAMADAN, "دعوة الصائم"),
    LAYLAT_AL_QADR(ReminderGroup.RAMADAN, "ليالي العشر"),
    LIGHT_DHIKR(ReminderGroup.LIGHT, "ذكر خفيف", canBeNow = false),
    LEAVE_HOME(ReminderGroup.HOME, "دعاء الخروج من المنزل", canBeNow = false),
}

data class DayEvent(
    val day: LocalDate,
    val kind: EventKind,
    val at: ZonedDateTime,
    /** بعده لا معنى للتنبيه، فيختفي من تلقاء نفسه. */
    val until: ZonedDateTime,
    val deck: String,
    val prayer: Prayer? = null,
    val note: String? = null,
) {
    val id: String get() = listOfNotNull(day, kind, prayer).joinToString("|")
    val isJumuah: Boolean get() = prayer == Prayer.DHUHR && day.dayOfWeek == DayOfWeek.FRIDAY
    val prayerLabel: String? get() = if (isJumuah) "الجمعة" else prayer?.label
    val title: String
        get() = when (kind) {
            EventKind.ADHAN -> if (isJumuah) "صلاة الجمعة" else "صلاة ${prayer!!.label}"
            else -> kind.title
        }
}

/** يبني يومك كاملًا من المواقيت والإعدادات. دالة صِرفة: المدخلات نفسها تعطي الجدول نفسه. */
class DayPlanner(private val settings: Settings) {
    private val zone: ZoneId = ZoneId.of(settings.zone)

    fun times(day: LocalDate): DayTimes = PrayerCalculator.compute(
        day, settings.point, zone, settings.method, settings.hanafiAsr, hijri(day).isRamadan,
    )

    /** يوم الإنسان من الفجر إلى الفجر: من سهر بعد منتصف الليل فهو في يومه. */
    fun dayFromFajr(at: ZonedDateTime): LocalDate {
        val local = at.withZoneSameInstant(zone)
        val day = local.toLocalDate()
        return if (local < times(day).fajr) day.minusDays(1) else day
    }

    fun hijri(day: LocalDate): Hijri = Hijri.of(day, settings.hijriAdjust)

    /** كل محطات اليوم، بصرف النظر عمّا أوقفه المستخدم من التنبيهات. */
    fun fullDay(day: LocalDate): List<DayEvent> {
        val t = times(day)
        val next = times(day.plusDays(1))
        val h = hijri(day)
        val friday = day.dayOfWeek == DayOfWeek.FRIDAY
        val out = mutableListOf<DayEvent>()
        fun add(kind: EventKind, at: ZonedDateTime, until: ZonedDateTime, deck: String, prayer: Prayer? = null, note: String? = null) {
            if (at < until) out += DayEvent(day, kind, at, until, deck, prayer, note)
        }
        val night = Duration.between(t.maghrib, next.fajr)
        val midnight = t.maghrib + night.dividedBy(2)

        for (p in Prayer.entries) {
            val adhan = t.of(p)
            val jumuah = friday && p == Prayer.DHUHR
            val iqama = iqama(t, p)
            // خطبة الجمعة وصلاتها أطول من صلاة الظهر.
            val done = iqama.plusMinutes(if (jumuah) 30 else PRAYER_LENGTH)
            val deck = when {
                p == Prayer.MAGHRIB && h.isRamadan -> "iftar"
                else -> "adhan"
            }
            add(EventKind.ADHAN, adhan, done, deck, p)
            // والإمام يخطب لا يُشغَل بشيء، فلا تنبيه بين أذان الجمعة وصلاتها.
            if (!jumuah) add(EventKind.BETWEEN, adhan.plusMinutes(4), iqama, "between", p)
            val after = when (p) {
                Prayer.FAJR -> "after_fajr"
                Prayer.MAGHRIB -> "after_maghrib"
                else -> "after_prayer"
            }
            add(EventKind.AFTER_PRAYER, done, done.plusMinutes(35), after, p)
            val end = when (p) {
                Prayer.FAJR -> t.sunrise
                Prayer.DHUHR -> t.asr
                Prayer.ASR -> t.maghrib
                Prayer.MAGHRIB -> t.isha
                Prayer.ISHA -> midnight
            }
            val warn = if (p == Prayer.MAGHRIB || p == Prayer.FAJR) 20L else 35L
            add(EventKind.PRAYER_CHECK, end.minusMinutes(warn), end, "adhan", p)
        }

        // ينتهي وقت الضحى قبيل الزوال، وأوله بعد ارتفاع الشمس.
        val duhaEnd = t.dhuhr.minusMinutes(15)
        val duhaStart = t.sunrise.plusMinutes(20)
        val duhaLatest = t.dhuhr.minusMinutes(if (friday) 120 else 35)
        val duha = day.at(settings.duhaTime).coerceIn(duhaStart, maxOf(duhaStart, duhaLatest))
        add(EventKind.MORNING, iqama(t, Prayer.FAJR).plusMinutes(PRAYER_LENGTH + 10), duhaEnd, "morning")
        add(EventKind.DUHA, duha, duhaEnd, "duha")

        add(EventKind.EVENING, iqama(t, Prayer.ASR).plusMinutes(PRAYER_LENGTH + 15), t.isha, "evening")
        when {
            friday -> add(EventKind.FRIDAY_LAST_HOUR, t.maghrib.minusMinutes(60), t.maghrib, "friday_last_hour")
            h.isRamadan -> Unit
            else -> add(EventKind.BEFORE_MAGHRIB, t.maghrib.minusMinutes(15), t.maghrib, "before_maghrib")
        }
        if (friday) {
            add(EventKind.KAHF, t.sunrise.plusMinutes(75), t.maghrib, "friday")
            add(EventKind.JUMUAH_PREP, t.dhuhr.minusMinutes(75), t.dhuhr, "friday")
        }

        if (h.isRamadan) {
            add(EventKind.SUHOOR, t.fajr.minusMinutes(50), t.fajr, "suhoor")
            add(EventKind.FASTING_DUA, t.maghrib.minusMinutes(12), t.maghrib, "fasting_dua")
        }
        // ليلة اليوم التالي تبدأ بغروب هذا اليوم.
        val tonight = hijri(day.plusDays(1))
        if (tonight.isRamadan && tonight.day >= 21) {
            add(EventKind.LAYLAT_AL_QADR, clearOfPrayer(t.isha.plusMinutes(100), t), next.fajr, "laylat_al_qadr", note = "ليلة ${tonight.day} رمضان")
        }
        if (h.month == Hijri.DHU_AL_HIJJAH && h.day == 9) {
            add(EventKind.ARAFAH_DUA, t.dhuhr.plusMinutes(75), t.maghrib, "arafah")
        }

        fastingReason(day.plusDays(1))?.let {
            add(EventKind.FAST_TOMORROW, clearOfPrayer(t.isha.plusMinutes(45), t), next.fajr, "fasting", note = it)
        }

        add(EventKind.QURAN, clearOfPrayer(day.at(settings.quranTime), t), day.plusDays(1).atStartOfDay(zone), "quran")
        add(EventKind.LIGHT_DHIKR, midpoint(t.dhuhr, t.asr), t.asr, "light")

        // وقت النوم بعد منتصف الليل تابع لليلة هذا اليوم.
        val sleepDay = if (settings.sleepTime.hour < 12) day.plusDays(1) else day
        val sleep = clearOfPrayer(sleepDay.at(settings.sleepTime), t)
        add(EventKind.SLEEP, sleep, next.fajr, "sleep")
        add(EventKind.WITR, maxOf(sleep.minusMinutes(20), iqama(t, Prayer.ISHA).plusMinutes(PRAYER_LENGTH + 5)), next.fajr, "witr")
        add(EventKind.QIYAM, next.fajr - night.dividedBy(3), next.fajr, "qiyam")

        settings.leaveHomeTime?.let {
            if (day.dayOfWeek in settings.leaveHomeDays) {
                val at = day.at(it)
                add(EventKind.LEAVE_HOME, at, at.plusMinutes(45), "leave_home")
            }
        }
        return out.sortedBy { it.at }
    }

    /** التنبيهات المفعّلة بعد لحظة معيّنة، بترتيب وقتها. */
    fun upcoming(after: ZonedDateTime, days: Long = 2): List<DayEvent> {
        val local = after.withZoneSameInstant(zone)
        return daysAround(local, days)
            .filter { it.kind.group in settings.enabled && it.at > local }
            .sortedBy { it.at }
    }

    /** ما يناسب هذه اللحظة: أحدث محطة بدأت ولم ينته وقتها. */
    fun now(at: ZonedDateTime, done: Set<String> = emptySet()): DayEvent? {
        val local = at.withZoneSameInstant(zone)
        return daysAround(local, 0)
            .filter { it.kind.canBeNow && it.at <= local && local < it.until && it.id !in done }
            .maxByOrNull { it.at }
    }

    fun nextPrayer(at: ZonedDateTime): DayEvent {
        val local = at.withZoneSameInstant(zone)
        return daysAround(local, 1).first { it.kind == EventKind.ADHAN && it.at > local }
    }

    fun iqama(t: DayTimes, p: Prayer): ZonedDateTime = t.of(p).plusMinutes((settings.iqamaMinutes[p] ?: 20).toLong())

    /** سبب استحباب صيام هذا اليوم، أو null. */
    fun fastingReason(day: LocalDate): String? {
        val h = hijri(day)
        if (h.isRamadan || h.isFastingForbidden) return null
        val reasons = buildList {
            if (h.month == Hijri.DHU_AL_HIJJAH && h.day == 9) add("يوم عرفة")
            if (h.month == Hijri.MUHARRAM && h.day == 9) add("تاسوعاء")
            if (h.month == Hijri.MUHARRAM && h.day == 10) add("عاشوراء")
            if (h.day in 13..15) add("الأيام البيض")
            if (day.dayOfWeek == DayOfWeek.MONDAY) add("الاثنين")
            if (day.dayOfWeek == DayOfWeek.THURSDAY) add("الخميس")
            if (h.month == Hijri.SHAWWAL && h.day == 2) add("الست من شوال")
        }
        return reasons.takeIf { it.isNotEmpty() }?.joinToString(" و")
    }

    private fun daysAround(local: ZonedDateTime, days: Long): List<DayEvent> =
        (-1..days).flatMap { fullDay(local.toLocalDate().plusDays(it)) }.sortedBy { it.at }

    /** الأوقات التي يختارها المستخدم لا تقع وقت الصلاة؛ تؤجَّل إلى ما بعدها. */
    private fun clearOfPrayer(at: ZonedDateTime, t: DayTimes): ZonedDateTime {
        for (p in Prayer.entries) {
            val free = iqama(t, p).plusMinutes(PRAYER_LENGTH + 5)
            if (at >= t.of(p).minusMinutes(5) && at < free) return free
        }
        return at
    }

    private fun LocalDate.at(time: LocalTime) = atTime(time).atZone(zone)
    private fun midpoint(a: ZonedDateTime, b: ZonedDateTime) = (a + Duration.between(a, b).dividedBy(2)).withSecond(0).withNano(0)

    companion object {
        const val PRAYER_LENGTH = 12L
    }
}

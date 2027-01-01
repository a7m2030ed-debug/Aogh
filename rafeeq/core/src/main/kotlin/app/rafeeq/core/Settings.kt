package app.rafeeq.core

import java.time.DayOfWeek
import java.time.LocalTime

/** ما يمكن تشغيله أو إيقافه من التذكيرات، كل مجموعة على حدة. */
enum class ReminderGroup(val label: String, val hint: String) {
    ADHAN("الأذان", "تنبيه عند دخول وقت كل صلاة"),
    BETWEEN("بين الأذان والإقامة", "دعاء لا يُردّ — تنبيه صامت"),
    AFTER_PRAYER("أذكار بعد الصلاة", "تنبيه صامت بعد السلام"),
    PRAYER_CHECK("التطمّن على صلاتك", "إذا ما علّمت الصلاة وقرب خروج وقتها"),
    MORNING_EVENING("أذكار الصباح والمساء", "بعد الفجر وبعد العصر، وقبل الغروب"),
    DUHA("صلاة الضحى", "في الساعة اللي تختارها"),
    FRIDAY("يوم الجمعة", "الكهف والتبكير وآخر ساعة"),
    WITR("الوتر", "قبل نومك"),
    SLEEP("أذكار النوم", "في وقت نومك"),
    QIYAM("قيام الليل", "أول الثلث الأخير"),
    QURAN("ورد القرآن", "مرة في اليوم"),
    FASTING("صيام التطوع", "الاثنين والخميس والبيض وعرفة وعاشوراء"),
    RAMADAN("رمضان", "السحور ودعوة الصائم وليالي العشر"),
    LIGHT("ذكر خفيف", "استغفار أو صلاة على النبي ﷺ وسط يومك"),
    HOME("البيت", "دعاء الخروج والدخول"),
}

/** كم تبي رفيقك يكلّمك. */
enum class CompanionLevel(val label: String, val hint: String, val groups: Set<ReminderGroup>) {
    CALM(
        "هادئ", "الأذان وأذكار الصباح والمساء والجمعة فقط",
        setOf(ReminderGroup.ADHAN, ReminderGroup.MORNING_EVENING, ReminderGroup.FRIDAY, ReminderGroup.RAMADAN, ReminderGroup.HOME),
    ),
    BALANCED(
        "متوازن", "ويزيد أذكار الصلاة والضحى والوتر والنوم والصيام",
        CALM.groups + setOf(
            ReminderGroup.BETWEEN, ReminderGroup.AFTER_PRAYER, ReminderGroup.DUHA,
            ReminderGroup.WITR, ReminderGroup.SLEEP, ReminderGroup.FASTING,
        ),
    ),
    CLOSE(
        "ملازم لك", "معك في كل وقت، ويتطمّن عليك إذا تأخرت عن الصلاة",
        ReminderGroup.entries.toSet() - ReminderGroup.QIYAM,
    ),
}

data class Settings(
    val name: String = "",
    val onboarded: Boolean = false,
    val point: GeoPoint = Cities.default.point,
    val placeName: String = Cities.default.name,
    val zone: String = Cities.default.zone,
    val method: CalcMethod = CalcMethod.UMM_AL_QURA,
    val hanafiAsr: Boolean = false,
    val hijriAdjust: Int = 0,
    val enabled: Set<ReminderGroup> = CompanionLevel.CLOSE.groups,
    val iqamaMinutes: Map<Prayer, Int> = DEFAULT_IQAMA,
    val duhaTime: LocalTime = LocalTime.of(11, 0),
    val quranTime: LocalTime = LocalTime.of(20, 30),
    val sleepTime: LocalTime = LocalTime.of(23, 0),
    /** null = بلا تذكير ثابت بالخروج. */
    val leaveHomeTime: LocalTime? = null,
    val leaveHomeDays: Set<DayOfWeek> = WORK_DAYS,
) {
    val level: CompanionLevel? get() = CompanionLevel.entries.firstOrNull { it.groups == enabled }

    companion object {
        val DEFAULT_IQAMA = mapOf(
            Prayer.FAJR to 25, Prayer.DHUHR to 20, Prayer.ASR to 20, Prayer.MAGHRIB to 10, Prayer.ISHA to 20,
        )
        val WORK_DAYS = setOf(
            DayOfWeek.SUNDAY, DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY,
        )
    }
}

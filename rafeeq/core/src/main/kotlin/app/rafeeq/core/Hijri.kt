package app.rafeeq.core

import java.time.LocalDate
import java.time.chrono.HijrahDate
import java.time.temporal.ChronoField

/** التاريخ الهجري على تقويم أم القرى، مع إمكان تعديله يومًا أو يومين عند اختلاف الرؤية. */
data class Hijri(val year: Int, val month: Int, val day: Int) {
    val monthName: String get() = MONTHS[month - 1]
    val isRamadan: Boolean get() = month == RAMADAN

    /** يوما العيد وأيام التشريق: لا يُصام فيها تطوعًا. */
    val isFastingForbidden: Boolean
        get() = (month == SHAWWAL && day == 1) || (month == DHU_AL_HIJJAH && day in 10..13)

    companion object {
        const val MUHARRAM = 1
        const val RAMADAN = 9
        const val SHAWWAL = 10
        const val DHU_AL_HIJJAH = 12
        private val MONTHS = listOf(
            "محرم", "صفر", "ربيع الأول", "ربيع الآخر", "جمادى الأولى", "جمادى الآخرة",
            "رجب", "شعبان", "رمضان", "شوال", "ذو القعدة", "ذو الحجة",
        )

        fun of(date: LocalDate, adjustDays: Int = 0): Hijri {
            val h = HijrahDate.from(date.plusDays(adjustDays.toLong()))
            return Hijri(
                h.get(ChronoField.YEAR_OF_ERA),
                h.get(ChronoField.MONTH_OF_YEAR),
                h.get(ChronoField.DAY_OF_MONTH),
            )
        }
    }
}

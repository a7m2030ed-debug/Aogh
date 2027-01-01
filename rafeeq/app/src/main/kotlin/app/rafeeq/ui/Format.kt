package app.rafeeq.ui

import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

fun String.arabicDigits(): String = map { if (it in '0'..'9') '٠' + (it - '0') else it }.joinToString("")
fun Int.ar(): String = toString().arabicDigits()

fun LocalTime.ar(): String {
    val h = if (hour % 12 == 0) 12 else hour % 12
    return "$h:${minute.toString().padStart(2, '0')}".arabicDigits() + if (hour < 12) " ص" else " م"
}

fun ZonedDateTime.ar(): String = toLocalTime().ar()

fun remaining(from: ZonedDateTime, to: ZonedDateTime): String {
    val m = Duration.between(from, to).toMinutes() + 1
    val h = (m / 60).toInt()
    val min = (m % 60).toInt()
    val hours = when (h) { 0 -> null; 1 -> "ساعة"; 2 -> "ساعتين"; in 3..10 -> "${h.ar()} ساعات"; else -> "${h.ar()} ساعة" }
    val minutes = when (min) { 0 -> null; 1 -> "دقيقة"; 2 -> "دقيقتين"; in 3..10 -> "${min.ar()} دقائق"; else -> "${min.ar()} دقيقة" }
    return listOfNotNull(hours, minutes).joinToString(" و")
}

val DayOfWeek.ar: String
    get() = when (this) {
        DayOfWeek.SUNDAY -> "الأحد"
        DayOfWeek.MONDAY -> "الاثنين"
        DayOfWeek.TUESDAY -> "الثلاثاء"
        DayOfWeek.WEDNESDAY -> "الأربعاء"
        DayOfWeek.THURSDAY -> "الخميس"
        DayOfWeek.FRIDAY -> "الجمعة"
        DayOfWeek.SATURDAY -> "السبت"
    }

private val MONTHS = listOf("يناير", "فبراير", "مارس", "أبريل", "مايو", "يونيو", "يوليو", "أغسطس", "سبتمبر", "أكتوبر", "نوفمبر", "ديسمبر")
fun LocalDate.ar(): String = "${dayOfMonth.ar()} ${MONTHS[monthValue - 1]}"

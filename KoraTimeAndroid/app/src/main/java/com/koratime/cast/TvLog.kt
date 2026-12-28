package com.koratime.cast

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableStateListOf
import com.koratime.core.Perf
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * سطور قصيرة عمّا يجري مع التلفزيون أثناء النقل، تظهر تحت اسمه على الجوال.
 * لقطة شاشة منها تبيّن ماذا طلب التلفزيون وأين وقف، بدل التخمين.
 */
object TvLog {
    val lines = mutableStateListOf<String>()
    private val main = Handler(Looper.getMainLooper())
    private val clock = SimpleDateFormat("HH:mm:ss", Locale.US)

    fun add(text: String) {
        Perf.log("tv $text")
        val at = System.currentTimeMillis()
        main.post {
            lines.add("${clock.format(Date(at))} $text")
            while (lines.size > 500) lines.removeAt(0)
        }
    }

    /** السجلّ كاملاً نصاً، لزرّ «إرسال سجلّ التلفزيون». */
    fun text(): String = lines.joinToString("\n")

    fun clear() {
        main.post { lines.clear() }
    }
}

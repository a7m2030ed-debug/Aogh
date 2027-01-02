package com.koratime.demo

import android.app.Activity
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import com.koratime.R
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlin.concurrent.thread

/**
 * يبدأ مع التطبيق قبل أي شاشة (المزوّد يُنشأ قبل الشاشات) ويركّب الحارس.
 * لا يقدّم أي بيانات.
 */
class DemoGuard : ContentProvider() {
    override fun onCreate(): Boolean {
        val app = context?.applicationContext as? Application ?: return true
        DemoState.init(app)
        app.registerActivityLifecycleCallbacks(Gate)
        return true
    }

    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?): Int = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?): Int = 0
}

/**
 * حالة نسخة العرض: نافذة واحدة لكل النسخ يحدّدها ملف التحكم في المستودع
 * (demo/control.json):
 *   until    نهاية العرض (ISO بتوقيت UTC). فارغ أو مضى = مقفلة
 *   message  نص شاشة الانتهاء (اختياري)
 * لا عدّاد على الجوال: حذف التطبيق وتثبيته لا يعيد شيئاً. والوقت يؤخذ من
 * ترويسة Date في ردّ GitHub ثم يُعدّ بساعة الجهاز الداخلية التي لا تتغيّر
 * بتغيير التاريخ، وبعد إعادة تشغيل الجوال يلزم تحقق جديد.
 */
object DemoState {
    const val CONTROL_URL =
        "https://raw.githubusercontent.com/a7m2030ed-debug/Aogh/refs/heads/claude/kora-time-ios-app-q9dalt/demo/control.json"
    private const val RECHECK_MS = 5 * 60_000L
    private const val MUST_CHECK_MS = 12 * 3_600_000L

    enum class Status { CHECK, ACTIVE, ENDED }

    private lateinit var app: Application
    private val prefs by lazy { app.getSharedPreferences("kt_demo", Context.MODE_PRIVATE) }

    fun init(application: Application) {
        app = application
    }

    private fun bootCount(): Int =
        Settings.Global.getInt(app.contentResolver, Settings.Global.BOOT_COUNT, -1)

    /** الوقت الموثوق: وقت الخادم عند آخر تحقق + ما مضى منذه على ساعة الجهاز الداخلية. */
    private fun now(): Long? {
        val server = prefs.getLong("server", 0L)
        val at = prefs.getLong("elapsed", -1L)
        val elapsed = SystemClock.elapsedRealtime()
        if (server == 0L || at < 0L || elapsed < at || prefs.getInt("boot", -2) != bootCount()) return null
        return server + (elapsed - at)
    }

    private fun sinceCheck(): Long = SystemClock.elapsedRealtime() - prefs.getLong("elapsed", 0L)

    fun status(): Status {
        val now = now() ?: return Status.CHECK
        val until = prefs.getLong("until", 0L)
        if (until <= 0L || now >= until) return Status.ENDED
        if (sinceCheck() > MUST_CHECK_MS) return Status.CHECK
        return Status.ACTIVE
    }

    /** المتبقي من العرض بالمللي ثانية (للتنبيه عند الفتح). */
    fun remaining(): Long {
        val now = now() ?: return 0L
        return (prefs.getLong("until", 0L) - now).coerceAtLeast(0L)
    }

    fun message(): String = prefs.getString("message", "").orEmpty()

    /** يقرأ ملف التحكم. يعيد false إن تعذّر (لا إنترنت أو حُجب). يُنادى خارج الخيط الرئيسي. */
    fun refresh(): Boolean = try {
        val connection = (URL(CONTROL_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8_000
            readTimeout = 8_000
            useCaches = false
            setRequestProperty("User-Agent", "KoraTime/1.0 (Android)")
            setRequestProperty("Cache-Control", "no-cache")
        }
        try {
            val elapsed = SystemClock.elapsedRealtime()
            val serverTime = connection.date
            if (connection.responseCode !in 200..299 || serverTime <= 0L) {
                false
            } else {
                val json = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                prefs.edit()
                    .putLong("server", serverTime)
                    .putLong("elapsed", elapsed)
                    .putInt("boot", bootCount())
                    .putLong("until", parseTime(json.optString("until", "")))
                    .putString("message", json.optString("message", ""))
                    .apply()
                true
            }
        } finally {
            connection.disconnect()
        }
    } catch (error: Exception) {
        false
    }

    private fun parseTime(text: String): Long {
        if (text.isBlank()) return 0L
        // «2026-12-24T15:00:00+03:00» بتوقيت السعودية، أو «…Z» بتوقيت UTC
        val patterns = listOf(
            "yyyy-MM-dd'T'HH:mm:ssXXX", "yyyy-MM-dd'T'HH:mmXXX",
            "yyyy-MM-dd'T'HH:mm:ssX", "yyyy-MM-dd'T'HH:mmX"
        )
        for (pattern in patterns) {
            val parsed = runCatching {
                SimpleDateFormat(pattern, Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.parse(text)
            }.getOrNull()
            if (parsed != null) return parsed.time
        }
        return 0L
    }

    fun shouldRecheck(): Boolean = sinceCheck() !in 0L..RECHECK_MS
}

/**
 * يحرس كل شاشة: إن انتهى العرض أو لزم التحقق تُستبدل بشاشة القفل. وما دامت
 * شاشة ظاهرة يعيد الفحص كل دقيقة، فينقفل التطبيق وهو مفتوح عند انتهاء المدة.
 */
private object Gate : Application.ActivityLifecycleCallbacks {
    private val handler = Handler(Looper.getMainLooper())
    private var resumed: Activity? = null
    private var toastShown = false

    private val tick = object : Runnable {
        override fun run() {
            val activity = resumed ?: return
            if (DemoState.shouldRecheck()) {
                thread(name = "demo-check") {
                    DemoState.refresh()
                    handler.post { check(activity) }
                }
            } else {
                check(activity)
            }
            handler.postDelayed(this, 60_000L)
        }
    }

    private fun check(activity: Activity) {
        if (activity is DemoLockedActivity || activity.isFinishing) return
        if (DemoState.status() != DemoState.Status.ACTIVE) lock(activity)
    }

    private fun lock(activity: Activity) {
        activity.startActivity(
            Intent(activity, DemoLockedActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                .apply { activity.intent?.extras?.let { putExtra(DemoLockedActivity.NEXT_EXTRAS, it) } }
        )
        activity.finish()
    }

    override fun onActivityCreated(activity: Activity, state: Bundle?) {
        if (activity !is DemoLockedActivity && DemoState.status() != DemoState.Status.ACTIVE) lock(activity)
    }

    override fun onActivityResumed(activity: Activity) {
        if (activity is DemoLockedActivity) return
        resumed = activity
        check(activity)
        if (!toastShown && !activity.isFinishing) {
            toastShown = true
            Toast.makeText(activity, activity.getString(R.string.demo_left, format(DemoState.remaining())), Toast.LENGTH_LONG).show()
        }
        // فحص فوري (ومعه قراءة ملف التحكم إن مضت ٥ دقائق) ثم كل دقيقة
        handler.removeCallbacks(tick)
        handler.post(tick)
    }

    override fun onActivityPaused(activity: Activity) {
        if (resumed === activity) resumed = null
        handler.removeCallbacks(tick)
    }

    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit

    /** «1:45» ساعات ودقائق. */
    fun format(ms: Long): String {
        val minutes = (ms + 59_999L) / 60_000L
        return String.format(Locale.US, "%d:%02d", minutes / 60, minutes % 60)
    }
}

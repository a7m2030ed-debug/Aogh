package app.rafeeq.data

import android.content.Context
import android.content.SharedPreferences
import app.rafeeq.core.CalcMethod
import app.rafeeq.core.DayEvent
import app.rafeeq.core.DayPlanner
import app.rafeeq.core.EventKind
import app.rafeeq.core.GeoPoint
import app.rafeeq.core.Prayer
import app.rafeeq.core.ReminderGroup
import app.rafeeq.core.Settings
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** كل ما يحفظه التطبيق، على الجهاز وحده. */
class Store private constructor(private val prefs: SharedPreferences) {
    private val _settings = MutableStateFlow(readSettings())
    val settings: StateFlow<Settings> = _settings

    private val _done = MutableStateFlow(prefs.getStringSet("done", emptySet())!!.toSet())
    val done: StateFlow<Set<String>> = _done

    private val _duas = MutableStateFlow(readDuas())
    /** «دعواتي»: ما يكتبه المستخدم ليُذكَّر به في أوقات الإجابة. */
    val duas: StateFlow<List<String>> = _duas

    private val _home = MutableStateFlow(readHome())
    val home: StateFlow<GeoPoint?> = _home

    private val _moments = MutableStateFlow(readMoments())
    /** لحظات اليوم التي أنهاها، بترتيب إنهائها، ومعها يومها. */
    val moments: StateFlow<Pair<LocalDate?, List<String>>> = _moments

    private val _textScale = MutableStateFlow(prefs.getFloat("textScale", 1f))
    val textScale: StateFlow<Float> = _textScale

    var lastDelivered: Long
        get() = prefs.getLong("lastDelivered", 0)
        set(v) = prefs.edit().putLong("lastDelivered", v).apply()

    fun planner() = DayPlanner(settings.value)

    fun update(change: (Settings) -> Settings) {
        val next = change(_settings.value)
        prefs.edit().putString("settings", toJson(next).toString()).apply()
        _settings.value = next
    }

    fun setDone(id: String, value: Boolean) {
        val oldest = LocalDate.now().minusDays(HISTORY_DAYS).toString()
        val next = (if (value) _done.value + id else _done.value - id).filterTo(HashSet()) { it.substringBefore('|') >= oldest }
        prefs.edit().putStringSet("done", next).apply()
        _done.value = next
    }

    /** أيام متتالية صُلّيت فيها الخمس كلها. اليوم يُحسب إذا اكتمل، ولا يقطع السلسلة إذا لم يكتمل بعد. */
    fun prayerStreak(today: LocalDate, done: Set<String>): Int {
        fun complete(day: LocalDate) = Prayer.entries.all { "$day|${EventKind.ADHAN}|$it" in done }
        var day = if (complete(today)) today else today.minusDays(1)
        var n = 0
        while (complete(day)) { n++; day = day.minusDays(1) }
        return n
    }

    fun setDuas(list: List<String>) {
        prefs.edit().putString("duas", JSONArray(list).toString()).apply()
        _duas.value = list
    }

    /** [day] يوم اللحظات، وهو من الفجر إلى الفجر. */
    fun finishMoment(day: LocalDate, deck: String) {
        val (saved, list) = _moments.value
        val next = (if (saved == day) list - deck else emptyList()) + deck
        prefs.edit().putString("moments", "$day|${next.joinToString(",")}").apply()
        _moments.value = day to next
    }

    fun setHome(p: GeoPoint?) {
        prefs.edit().apply { if (p == null) remove("home") else putString("home", "${p.lat},${p.lng}") }.apply()
        _home.value = p
    }

    fun setTextScale(v: Float) {
        val x = v.coerceIn(0.8f, 1.6f)
        prefs.edit().putFloat("textScale", x).apply()
        _textScale.value = x
    }

    fun tasbihToday(day: LocalDate): Int = if (prefs.getString("tasbihDay", null) == day.toString()) prefs.getInt("tasbih", 0) else 0
    fun addTasbih(day: LocalDate) = prefs.edit().putInt("tasbih", tasbihToday(day) + 1).putString("tasbihDay", day.toString()).apply()

    private fun readDuas(): List<String> {
        val a = JSONArray(prefs.getString("duas", "[]"))
        return List(a.length()) { a.getString(it) }
    }

    private fun readMoments(): Pair<LocalDate?, List<String>> {
        val saved = prefs.getString("moments", null) ?: return null to emptyList()
        return LocalDate.parse(saved.substringBefore('|')) to saved.substringAfter('|').split(',')
    }

    private fun readHome(): GeoPoint? = prefs.getString("home", null)?.split(",")?.let { GeoPoint(it[0].toDouble(), it[1].toDouble()) }

    private fun readSettings(): Settings {
        val o = JSONObject(prefs.getString("settings", null) ?: return Settings())
        val d = Settings()
        fun time(key: String): LocalTime? = o.optString(key).takeIf { it.isNotEmpty() }?.let(LocalTime::parse)
        return Settings(
            name = o.optString("name"),
            onboarded = o.optBoolean("onboarded"),
            point = GeoPoint(o.optDouble("lat", d.point.lat), o.optDouble("lng", d.point.lng)),
            placeName = o.optString("placeName", d.placeName),
            zone = o.optString("zone", d.zone),
            method = enumOrNull<CalcMethod>(o.optString("method")) ?: d.method,
            hanafiAsr = o.optBoolean("hanafiAsr"),
            hijriAdjust = o.optInt("hijriAdjust"),
            enabled = o.optJSONArray("enabled")?.let { a -> List(a.length()) { a.getString(it) }.mapNotNull { enumOrNull<ReminderGroup>(it) }.toSet() } ?: d.enabled,
            iqamaMinutes = Prayer.entries.associateWith { o.optJSONObject("iqama")?.optInt(it.name, -1)?.takeIf { m -> m >= 0 } ?: d.iqamaMinutes.getValue(it) },
            duhaTime = time("duhaTime") ?: d.duhaTime,
            quranTime = time("quranTime") ?: d.quranTime,
            sleepTime = time("sleepTime") ?: d.sleepTime,
            leaveHomeTime = time("leaveHomeTime"),
            leaveHomeDays = o.optJSONArray("leaveHomeDays")?.let { a -> List(a.length()) { a.getString(it) }.mapNotNull { enumOrNull<DayOfWeek>(it) }.toSet() } ?: d.leaveHomeDays,
        )
    }

    private fun toJson(s: Settings) = JSONObject().apply {
        put("name", s.name); put("onboarded", s.onboarded)
        put("lat", s.point.lat); put("lng", s.point.lng); put("placeName", s.placeName); put("zone", s.zone)
        put("method", s.method.name); put("hanafiAsr", s.hanafiAsr); put("hijriAdjust", s.hijriAdjust)
        put("enabled", JSONArray(s.enabled.map { it.name }))
        put("iqama", JSONObject(s.iqamaMinutes.mapKeys { it.key.name }))
        put("duhaTime", s.duhaTime.toString()); put("quranTime", s.quranTime.toString()); put("sleepTime", s.sleepTime.toString())
        s.leaveHomeTime?.let { put("leaveHomeTime", it.toString()) }
        put("leaveHomeDays", JSONArray(s.leaveHomeDays.map { it.name }))
    }

    companion object {
        private const val HISTORY_DAYS = 90L
        @Volatile private var instance: Store? = null

        fun get(context: Context): Store = instance ?: synchronized(this) {
            instance ?: Store(context.applicationContext.getSharedPreferences("rafeeq", Context.MODE_PRIVATE)).also { instance = it }
        }

        private inline fun <reified T : Enum<T>> enumOrNull(name: String?): T? = enumValues<T>().firstOrNull { it.name == name }
    }
}

/** معرّف الصلاة التي يتبعها هذا الحدث، أو معرّفه هو. */
val DayEvent.doneId: String get() = if (prayer != null) "$day|${EventKind.ADHAN}|$prayer" else id

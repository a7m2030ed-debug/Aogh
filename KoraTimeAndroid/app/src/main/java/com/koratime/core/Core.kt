package com.koratime.core

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.koratime.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.BufferedReader
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** خطأ بصياغة عربية تُعرض للمستخدم مباشرة. */
class KTError(message: String, val status: Int = 0) : Exception(message)

val ktJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
    coerceInputValues = true
}

/**
 * قياس السرعة: أزمنة الملفات والصور والأقسام في سجلّ النظام (KTPerf)، يقرؤها
 * فحص المحاكي ليقارن قبل التعديل وبعده.
 */
object Perf {
    /** سجلّ مفصّل (كل صورة وكل طلب) للفحص الآلي على المحاكي وحده. */
    @Volatile var verbose = false

    fun log(message: String) {
        android.util.Log.i("KTPerf", message)
    }

    /** الرابط بلا معاملاته الطويلة، ومختصراً. */
    fun short(url: String): String {
        val plain = url.substringBefore("?utm_")
        return if (plain.length > 110) plain.take(60) + "…" + plain.takeLast(45) else plain
    }
}

/**
 * آخر لمسة للشاشة. التجهيز الثقيل على الخيط الرئيسي (مشغّل الفيديو ومشغّل
 * يوتيوب) ينتظر هدوء الإصبع، فلا يجمّد تمريراً بدأه المستخدم.
 */
object UserIdle {
    @Volatile var lastTouch = 0L

    suspend fun await(quietMs: Long = 1_200, maxWaitMs: Long = 20_000) {
        val start = android.os.SystemClock.uptimeMillis()
        while (true) {
            val now = android.os.SystemClock.uptimeMillis()
            if (now - lastTouch >= quietMs || now - start >= maxWaitMs) return
            kotlinx.coroutines.delay(200)
        }
    }
}

/** طلبات الشبكة: مهلة قصيرة، ذاكرة مؤقّتة في الرام، وأخطاء مفهومة. */
object Http {

    private const val USER_AGENT = "KoraTime/1.0 (Android)"

    // الأخبار تجلب عدّة خلاصات في وقت واحد، فالذاكرة المؤقّتة تُكتب من أكثر
    // من خيط — HashMap عادية قد تفسد أو تعلّق تحت هذا الضغط.
    private val cache = ConcurrentHashMap<String, Pair<Long, String>>()

    suspend fun text(
        url: String,
        headers: Map<String, String> = emptyMap(),
        maxAgeSeconds: Long = 0
    ): String = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (maxAgeSeconds > 0) {
            cache[url]?.let { (stamp, body) ->
                if (now - stamp < TimeUnit.SECONDS.toMillis(maxAgeSeconds)) return@withContext body
            }
        }

        // الطلب نفسه جارٍ الآن (يومان متجاوران يحتاجان ملف ESPN نفسه): ننتظر
        // نتيجته بدل تنزيله مرة ثانية. الطلب المشترك لا يُلغى بإلغاء أحد منتظريه
        if (headers.isEmpty()) {
            inflight[url]?.let { return@withContext it.await() }
            val started = sharedScope.async(start = CoroutineStart.LAZY) { download(url, headers, now, maxAgeSeconds > 0) }
            inflight.putIfAbsent(url, started)?.let { return@withContext it.await() }
            started.invokeOnCompletion { inflight.remove(url, started) }
            started.start()
            return@withContext started.await()
        }
        download(url, headers, now, maxAgeSeconds > 0)
    }

    private val inflight = ConcurrentHashMap<String, Deferred<String>>()
    private val sharedScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * الذاكرة محدودة بالحجم لا بالعدد: ملفات ESPN ميغابايت لكل يوم، وتسعون منها
     * كانت تبقى في الرام عشرات الميغابايتات فيكثر جمع المهملات ويتقطّع التمرير.
     * ما لا يطلب ذاكرة مؤقتة لا يُحفظ، والملف الضخم لا يُحفظ أبداً.
     */
    private const val CACHE_CHARS = 6_000_000L
    private const val CACHE_ENTRY_MAX = 1_200_000

    private fun remember(url: String, now: Long, body: String) {
        if (body.length > CACHE_ENTRY_MAX) return
        cache[url] = now to body
        var total = cache.values.sumOf { it.second.length.toLong() }
        if (total <= CACHE_CHARS && cache.size <= 150) return
        for ((key, value) in cache.entries.sortedBy { it.value.first }) {
            if (total <= CACHE_CHARS * 3 / 4 && cache.size <= 120) break
            if (cache.remove(key) != null) total -= value.second.length
        }
    }

    private suspend fun download(url: String, headers: Map<String, String>, now: Long, keep: Boolean): String {
        var lastError: Exception? = null
        repeat(3) { attempt ->
            try {
                val body = fetch(url, headers)
                if (keep) remember(url, now, body)
                return body
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                lastError = error
                // ٤٠٤ أو رفض لن يتغيّر بإعادة المحاولة؛ كان يضيف ثانيتين لكل خلاصة غائبة
                if (error is KTError && error.status in 400..499 && error.status != 429) throw error
                if (attempt < 2) delay(600L * (attempt + 1))
            }
        }
        throw lastError ?: KTError(AppText.get(R.string.http_no_connection))
    }

    private fun fetch(url: String, headers: Map<String, String>): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 20_000
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("User-Agent", USER_AGENT)
            connection.setRequestProperty("Accept-Language", "ar,en;q=0.8")
            headers.forEach { (key, value) -> connection.setRequestProperty(key, value) }

            val code = connection.responseCode
            if (code !in 200..299) {
                // يُقرأ ويُغلق فيبقى الاتصال صالحاً للطلب التالي
                runCatching { connection.errorStream?.use { it.readBytes() } }
                throw KTError(
                    when (code) {
                        401, 403 -> AppText.get(R.string.http_rejected, code)
                        429 -> AppText.get(R.string.http_rate_limited)
                        in 500..599 -> AppText.get(R.string.http_server_down, code)
                        else -> AppText.get(R.string.http_failed, code)
                    },
                    status = code
                )
            }
            // القراءة كاملة ثم الإغلاق تعيد الاتصال لمجمّع الاتصالات. disconnect كان
            // يهدمه بعد كل طلب، فيبدأ التالي اتصالاً وتشفيراً جديدين للخادم نفسه
            return connection.inputStream.bufferedReader().use(BufferedReader::readText)
        } catch (error: Exception) {
            if (error !is KTError) connection.disconnect()
            throw error
        }
    }
}

/**
 * مفتاح اليوم «2026-12-25». كان منسّقاً واحداً مشتركاً بين كل الخيوط،
 * والأيام تُجلب أربعةً معاً: SimpleDateFormat يفسد ناتجه تحت التزامن.
 */
object DayKey {
    private val local = ThreadLocal.withInitial { SimpleDateFormat("yyyy-MM-dd", Locale.US) }

    fun format(date: Date): String {
        val format = local.get()!!
        val zone = TimeZone.getDefault()
        if (format.timeZone.id != zone.id) format.timeZone = zone
        return format.format(date)
    }
}

/**
 * التواريخ: تقويم ميلادي، لغة عربية، أرقام لاتينية، وتوقيت الجهاز.
 * الأرقام اللاتينية مقصودة — هي الشائعة في تطبيقات الخليج.
 */
object KTDate {

    /**
     * أسماء الأيام والشهور تتبع لغة التطبيق، مع تثبيت التقويم الميلادي
     * والأرقام اللاتينية في الحالتين — وهي الشائعة في تطبيقات الخليج،
     * وتُبقي الأرقام مقروءة لمن بدّل إلى الإنجليزية.
     */
    @Volatile
    private var localeCache: Pair<String, Locale>? = null

    private fun locale(): Locale {
        val code = AppLocales.get()[0]?.language ?: Lang.AR.code
        localeCache?.let { (cachedCode, cached) -> if (cachedCode == code) return cached }
        val region = if (code == Lang.AR.code) "ar-SA" else "en-US"
        return Locale.forLanguageTag("$region-u-ca-gregory-nu-latn").also { localeCache = code to it }
    }

    /**
     * منسّق التاريخ من أثقل كائنات أندرويد، وكان يُبنى جديداً لكل صف ولكل
     * تاريخ. يُحفظ لكل خيط (ليس آمناً بين الخيوط) بنمطه ولغته ومنطقته الزمنية.
     */
    private val formats = ThreadLocal.withInitial { HashMap<String, SimpleDateFormat>() }

    private fun formatter(pattern: String, utc: Boolean = false, locale: Locale = locale()): SimpleDateFormat {
        val zone = if (utc) "UTC" else TimeZone.getDefault().id
        return formats.get()!!.getOrPut("$pattern|${locale.toLanguageTag()}|$zone") {
            SimpleDateFormat(pattern, locale).apply { timeZone = TimeZone.getTimeZone(zone) }
        }
    }

    val apiDay = DayKey

    fun time(date: Date): String = formatter("HH:mm").format(date)

    /** «03:30 م» بنظام ١٢ ساعة، كما في جدول 365. */
    fun time12(date: Date): String {
        val pm = formatter("H", locale = Locale.US).format(date).toInt() >= 12
        val clock = formatter("hh:mm", locale = Locale.US).format(date)
        return if (locale().language == "ar") "$clock ${if (pm) "م" else "ص"}" else "$clock ${if (pm) "PM" else "AM"}"
    }
    fun weekday(date: Date): String = formatter("EEEE").format(date)
    fun shortWeekday(date: Date): String = formatter("EEE").format(date)
    fun dayNumber(date: Date): String = formatter("d").format(date)
    fun shortMonth(date: Date): String = formatter("MMM").format(date)
    fun fullDay(date: Date): String = formatter("EEEE d MMMM yyyy").format(date)
    fun weekdayAndDate(date: Date): String = formatter("EEEE d MMMM").format(date)

    fun startOfDay(date: Date): Date = Calendar.getInstance().apply {
        time = date
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.time

    fun adding(days: Int, to: Date): Date = Calendar.getInstance().apply {
        time = to
        add(Calendar.DAY_OF_YEAR, days)
    }.time

    fun isSameDay(a: Date, b: Date): Boolean {
        val first = Calendar.getInstance().apply { time = a }
        val second = Calendar.getInstance().apply { time = b }
        return first.get(Calendar.YEAR) == second.get(Calendar.YEAR) &&
            first.get(Calendar.DAY_OF_YEAR) == second.get(Calendar.DAY_OF_YEAR)
    }

    fun dayLabel(date: Date): String {
        val today = startOfDay(Date())
        return when {
            isSameDay(date, today) -> AppText.get(R.string.today)
            isSameDay(date, adding(-1, today)) -> AppText.get(R.string.yesterday)
            isSameDay(date, adding(1, today)) -> AppText.get(R.string.tomorrow)
            else -> weekday(date)
        }
    }

    fun ago(date: Date): String {
        val seconds = (System.currentTimeMillis() - date.time) / 1000
        return when {
            seconds < 60 -> AppText.get(R.string.just_now)
            seconds < 3600 -> AppText.get(R.string.minutes_ago, seconds / 60)
            seconds < 86_400 -> AppText.get(R.string.hours_ago, seconds / 3600)
            seconds < 604_800 -> AppText.get(R.string.days_ago, seconds / 86_400)
            else -> fullDay(date)
        }
    }

    fun countdown(to: Date): String? {
        val seconds = (to.time - System.currentTimeMillis()) / 1000
        if (seconds <= 0) return null
        val days = seconds / 86_400
        val hours = (seconds % 86_400) / 3600
        val minutes = (seconds % 3600) / 60
        return when {
            days > 0 -> AppText.get(R.string.in_days_hours, days, hours)
            hours > 0 -> AppText.get(R.string.in_hours_minutes, hours, minutes)
            else -> AppText.get(R.string.in_minutes, minutes)
        }
    }

    private val utcPatterns = listOf(
        "yyyy-MM-dd'T'HH:mm:ssXXX",
        "yyyy-MM-dd'T'HH:mm:ss'Z'",
        "yyyy-MM-dd'T'HH:mm:ss",
        "yyyy-MM-dd HH:mm:ss",
        "yyyy-MM-dd HH:mm",
        "yyyy-MM-dd"
    )

    private val feedPatterns = listOf(
        "EEE, dd MMM yyyy HH:mm:ss Z",
        "EEE, dd MMM yyyy HH:mm:ss zzz",
        "EEE, dd MMM yyyy HH:mm Z",
        "dd MMM yyyy HH:mm:ss Z"
    )

    fun parseUtc(text: String?): Date? {
        val value = text?.trim().orEmpty()
        if (value.isEmpty()) return null
        for (pattern in utcPatterns) {
            try {
                val parser = SimpleDateFormat(pattern, Locale.US)
                parser.timeZone = TimeZone.getTimeZone("UTC")
                parser.isLenient = false
                return parser.parse(value) ?: continue
            } catch (_: Exception) {
                continue
            }
        }
        return null
    }

    fun parseFeedDate(text: String?): Date? {
        val value = text?.trim().orEmpty()
        if (value.isEmpty()) return null
        for (pattern in feedPatterns) {
            try {
                val parser = SimpleDateFormat(pattern, Locale.US)
                parser.isLenient = false
                return parser.parse(value) ?: continue
            } catch (_: Exception) {
                continue
            }
        }
        return parseUtc(value)
    }

    /** يدمج "2026-08-22" مع "19:00:00" بتوقيت UTC. */
    fun combine(day: String?, clock: String?): Date? {
        if (day.isNullOrBlank()) return null
        if (clock.isNullOrBlank()) return parseUtc(day)
        var time = clock.substringBefore("+")
        if (time.length == 5) time += ":00"
        return parseUtc("$day $time")
    }
}

/** تعريب أسماء الفرق والبطولات القادمة إنجليزية من مصادر البيانات. */
object ArabicNames {

    private var leagues: Map<String, String> = emptyMap()
    private var teams: Map<String, String> = emptyMap()
    private var loaded = false

    /**
     * أسماء بقية الفرق (آلاف الفرق في كل البطولات) بالعربية، منشورة مع ملفات
     * اللاعبين. حالةٌ تُراقَب: حين تصل تُعاد كتابة الأسماء المعروضة بها.
     */
    private var publishedTeams by mutableStateOf<Map<String, String>>(emptyMap())

    fun setPublished(names: Map<String, String>) {
        if (names.isNotEmpty()) publishedTeams = names.mapKeys { normalize(it.key) }
    }

    fun load(context: Context) {
        if (loaded) return
        loaded = true
        try {
            val raw = context.assets.open("ar-names.json").bufferedReader().use { it.readText() }
            val payload = ktJson.decodeFromString<Map<String, Map<String, String>>>(raw)
            leagues = payload["leagues"].orEmpty().mapKeys { leagueKey(it.key) }
            teams = payload["teams"].orEmpty().mapKeys { normalize(it.key) }
            leagueMemo.clear()
        } catch (_: Exception) {
            // بلا قاموس تظهر الأسماء الإنجليزية — أفضل من الانهيار
        }
    }

    /**
     * الأسماء محدودة (فرق وبطولات) وتتكرر آلاف المرات في كل ترتيب وتصفية
     * لقائمة المباريات على الخيط الرئيسي: تُحسب مرة واحدة لكل اسم.
     */
    private val normalized = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val leagueMemo = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val noiseWords = listOf(" fc", "fc ", " f.c.", " sc", " cf ", " cf", " afc", " sfc", " club")
    private val leagueSeparators = Regex("[-./]")

    private fun normalize(name: String): String = normalized[name] ?: run {
        var text = name.lowercase(Locale.US)
        noiseWords.forEach { text = text.replace(it, " ") }
        text.replace("-", " ").replace(".", " ")
            .split(" ").filter { it.isNotBlank() }.joinToString(" ")
    }.also { if (normalized.size < 20_000) normalized[name] = it }

    fun team(name: String, enabled: Boolean = true): String {
        if (!enabled || name.isBlank()) return name
        val key = normalize(name)
        return teams[key] ?: publishedTeams[key] ?: name
    }

    /**
     * مفتاح البطولة: حروف صغيرة بلا شرطات ولا نقاط. لا نحذف منه «FC» كما في
     * الفرق: حذفها من وسط «AFC» جعل «دوري أبطال آسيا» يطابق «UEFA Champions League».
     */
    private fun leagueKey(name: String): String =
        name.lowercase(Locale.US).replace(leagueSeparators, " ")
            .split(" ").filter { it.isNotBlank() }.joinToString(" ")

    /**
     * الاسم كما هو في القاموس، وإلا أطول اسم في القاموس يبدأ به اسم المصدر
     * («UEFA Champions League Qualifying» ← دوري أبطال أوروبا). لا نطابق
     * اسماً في وسطه: كان «Russian Premier League» يصير الدوري الإنجليزي، و
     * «Austrian Bundesliga» الدوري الألماني.
     */
    fun league(name: String, enabled: Boolean = true): String {
        if (!enabled || name.isBlank()) return name
        leagueMemo[name]?.let { return it }
        val key = leagueKey(name)
        val found = leagues[key] ?: leagues.entries
            .filter { key.startsWith(it.key + " ") }
            .maxByOrNull { it.key.length }
            ?.value ?: name
        if (leagueMemo.size < 5_000) leagueMemo[name] = found
        return found
    }

    fun monogram(name: String): String {
        val parts = name.split(" ").filter { it.isNotBlank() }
        if (parts.isEmpty()) return AppText.get(R.string.monogram_unknown)
        if (parts.size >= 2) return "${parts[0].first()}${parts[1].first()}"
        return parts[0].take(2)
    }
}

/** إعدادات المستخدم — محفوظة محلياً على الجهاز فقط. */
class Settings(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("koratime", Context.MODE_PRIVATE)

    var sportsDbKey: String
        get() = prefs.getString("sportsdb.key", "123") ?: "123"
        set(value) = prefs.edit().putString("sportsdb.key", value).apply()

    /** يتبع اللغة افتراضياً: أسماء عربية مع العربية، وإنجليزية مع الإنجليزية. */
    /** الأسماء بالعربي مع العربية: الخيار أُزيل من الإعدادات فلا يبقى معطّلاً عند أحد. */
    var arabicNames: Boolean
        get() = language == Lang.AR.code
        set(value) = prefs.edit().putBoolean("arabicNames", value).apply()

    var autoPlayOnOpen: Boolean
        get() = prefs.getBoolean("autoPlay", true)
        set(value) = prefs.edit().putBoolean("autoPlay", value).apply()

    /** هتاف الجماهير مع شاشة البداية. لا يُسمع في الوضع الصامت أصلاً. */
    var splashSound: Boolean
        get() = prefs.getBoolean("splashSound", true)
        set(value) = prefs.edit().putBoolean("splashSound", value).apply()

    /** القنوات التجريبية للاختبار فقط: لا تظهر للعميل، والخيار أُزيل. */
    var showDemoChannels: Boolean
        get() = false
        set(value) = prefs.edit().putBoolean("showDemo", value).apply()

    /** المظهر: داكن (الأصل) أو فاتح. */
    var darkTheme: Boolean
        get() = prefs.getBoolean("darkTheme", true)
        set(value) = prefs.edit().putBoolean("darkTheme", value).apply()

    var lastChannelId: String?
        get() = prefs.getString("lastChannel", null)
        set(value) = prefs.edit().putString("lastChannel", value).apply()

    /** هل عرضنا شاشة التفضيلات؟ تظهر مرة واحدة عند أول تشغيل. */
    /**
     * مفتاح API-Football. هو المصدر الوحيد المجاني الذي يغطّي دوري روشن
     * والدوريات الكبرى معاً؛ فارغ يعني البقاء على المصدر القديم المحدود.
     */
    var apiFootballKey: String
        get() = prefs.getString("apiFootball.key", "") ?: ""
        set(value) = prefs.edit().putString("apiFootball.key", value.trim()).apply()

    /** رمز اللغة المختارة؛ فارغ يعني العربية. */
    var language: String
        get() = prefs.getString("language", Lang.AR.code) ?: Lang.AR.code
        set(value) = prefs.edit().putString("language", value).apply()

    var onboarded: Boolean
        get() = prefs.getBoolean("onboarded", false)
        set(value) = prefs.edit().putBoolean("onboarded", value).apply()

    /**
     * الترتيب مقصود: أول دوري اختاره المستخدم يتصدّر قائمته، فنحفظ
     * النصّ مفصولاً بفواصل بدل StringSet الذي لا يحفظ ترتيباً.
     */
    var favoriteLeagues: List<String>
        get() = prefs.getString("favLeagues", null)
            ?.split(",")?.filter { it.isNotBlank() }.orEmpty()
        set(value) = prefs.edit().putString("favLeagues", value.joinToString(",")).apply()

    var favoriteTeams: List<String>
        get() = prefs.getString("favTeams", null)
            ?.split("|")?.filter { it.isNotBlank() }.orEmpty()
        set(value) = prefs.edit().putString("favTeams", value.joinToString("|")).apply()

    /**
     * البطولات التي تظهر مبارياتها في الجدول (معرّفات MatchLeagues).
     * الفارغة تعني كل البطولات، وهو الحال قبل أن يختار المستخدم.
     */
    var matchLeagues: List<String>
        get() = prefs.getString("matchLeagues", null)
            ?.split(",")?.filter { it.isNotBlank() }.orEmpty()
        set(value) = prefs.edit().putString("matchLeagues", value.joinToString(",")).apply()

    /** روابط قوائم M3U/JSON التي يضيفها المستخدم. */
    var playlists: List<String>
        get() = prefs.getStringSet("playlists", emptySet())?.sorted().orEmpty()
        set(value) = prefs.edit().putStringSet("playlists", value.toSet()).apply()

    /**
     * خلاصات المستخدم إن أضاف، وإلا خلاصات مبنية على فرقه ودورياته.
     * من لم يختر شيئاً يحصل على الخلاصات العامة كما كان.
     */
    var feeds: List<String>
        get() = prefs.getStringSet("feeds", null)?.sorted() ?: personalFeeds()
        set(value) = prefs.edit().putStringSet("feeds", value.toSet()).apply()

    private fun personalFeeds(): List<String> {
        val teams = favoriteTeams
        val leagues = favoriteLeagues.mapNotNull { Catalog.league(it)?.ar }
        if (teams.isEmpty() && leagues.isEmpty()) return defaultFeeds

        // الفرق أخصّ من الدوريات فتتقدّم، والعدد محدود لأن كل خلاصة طلب
        // شبكة مستقلّ ويُجلبن بالتوازي.
        return buildList {
            teams.take(4).forEach { add(googleNews(it)) }
            leagues.take(3).forEach { add(googleNews(it)) }
            add("https://feeds.bbci.co.uk/arabic/sports/rss.xml")
        }
    }

    companion object {
        /**
         * تُحسب عند كل طلب لا مرة واحدة: كانت val في companion، فتُقيَّم عند
         * أول وصول وربما قبل تهيئة AppText — فيُخزَّن استعلام فارغ للأبد.
         * وهي تتبع اللغة أيضاً، فأسماء الدوريات تُطلب بلغة المستخدم.
         */
        val defaultFeeds: List<String>
            get() {
                val lang = Lang.of(
                    AppLocales.get()[0]?.language
                )
                val roshn = Catalog.league("roshn")?.name(lang).orEmpty()
                val ucl = Catalog.league("ucl")?.name(lang).orEmpty()
                return listOfNotNull(
                    googleNews(AppText.get(R.string.topic_football)),
                    roshn.takeIf { it.isNotBlank() }?.let { googleNews(it) },
                    ucl.takeIf { it.isNotBlank() }?.let { googleNews(it) },
                    "https://feeds.bbci.co.uk/arabic/sports/rss.xml"
                )
            }

        fun googleNews(query: String): String {
            val encoded = java.net.URLEncoder.encode(query, "UTF-8")
            return "https://news.google.com/rss/search?q=$encoded&hl=ar&gl=SA&ceid=SA:ar"
        }
    }
}

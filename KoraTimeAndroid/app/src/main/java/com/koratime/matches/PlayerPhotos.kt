package com.koratime.matches

import android.content.Context
import androidx.appcompat.app.AppCompatDelegate
import com.koratime.core.Http
import com.koratime.core.LiveData
import com.koratime.core.ktJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** صورة اللاعب وعلم بلده ومركزه بالكلمات، لبطاقات التشكيلة. */
data class PlayerInfo(val photo: String?, val flag: String?, val position: String?)

/**
 * يجمع صورة كل لاعب: صورة ESPN برقمه إن وُجدت، وإلا صورته من TheSportsDB
 * باسمه، وإلا صورة صفحته في ويكيبيديا، ومن TheSportsDB أيضاً جنسيته ومركزه. النتيجة تبقى في الذاكرة طوال
 * تشغيل التطبيق، فلا يُسأل عن اللاعب نفسه مرتين.
 */
object PlayerPhotos {

    private const val ESPN_HEADSHOT = "https://a.espncdn.com/i/headshots/soccer/players/full/"
    private const val DB_PREFIX = "https://r2.thesportsdb.com/images/media/player/"
    private const val SHARED_MAX_AGE = 12L * 60 * 60 * 1000

    private val cache = ConcurrentHashMap<String, PlayerInfo>()
    // طلبات قليلة في وقت واحد: المصدر المجاني يرفض الكثرة
    private val gate = Semaphore(3)

    private var sharedFile: File? = null
    @Volatile private var shared: JsonObject? = null
    @Volatile private var sharedFailedAt = 0L
    private val sharedLock = Mutex()

    // TheSportsDB يقبل نحو ثلاثين طلباً في الدقيقة: طلب كل ٢٫١ ثانية، وإذا
    // طلب انتظاراً طويلاً نتركه حتى ينقضي بدل أن نطرق بابه
    private val paceLock = Mutex()
    @Volatile private var nextDbRequest = 0L
    private val blockedUntil = ConcurrentHashMap<String, Long>()

    fun init(context: Context) {
        sharedFile = File(context.applicationContext.cacheDir, "players.json")
        if (!loaderSet) {
            loaderSet = true
            coil.Coil.setImageLoader(imageLoader(context.applicationContext))
        }
    }

    private var loaderSet = false

    /**
     * محمّل الصور للتطبيق كله. خوادم صور ويكيبيديا ترفض الطلبات بلا اسم برنامج
     * (اسم OkHttp الافتراضي)، فكانت صور لاعبين كثيرين تظهر دوائر فارغة، فنرسل
     * اسم التطبيق لتلك الخوادم وحدها.
     */
    private fun imageLoader(context: Context): coil.ImageLoader =
        coil.ImageLoader.Builder(context)
            .okHttpClient {
                okhttp3.OkHttpClient.Builder()
                    .addInterceptor { chain ->
                        val request = chain.request()
                        val wiki = request.url.host.let { it == "wikimedia.org" || it.endsWith(".wikimedia.org") }
                        chain.proceed(
                            if (wiki) request.newBuilder().header("User-Agent", "KoraTime/1.0 (Android; football app)").build()
                            else request
                        )
                    }
                    .build()
            }
            .build()

    fun cached(player: LineupPlayer): PlayerInfo? = cache[player.id]

    suspend fun info(player: LineupPlayer): PlayerInfo {
        cache[player.id]?.let { return it }
        // أولاً الملف المُعدّ مسبقاً: فيه لاعبو الدوريات الكبرى ومباريات الأيام القريبة
        val ready = fromShared(player)
        if (ready != null && !ready.second) {
            cache[player.id] = ready.first
            return ready.first
        }
        // في الملف بلا صورة وTheSportsDB لم يُسأل عنه بعد: نسأله وحده، والعلم
        // والمركز من الملف
        val base = ready?.first
        return gate.withPermit {
            cache[player.id] ?: withContext(Dispatchers.IO) {
                val espn = "$ESPN_HEADSHOT${player.id}.png"
                val hasEspn = base == null && player.id.isNotEmpty() && player.id.all { it.isDigit() } && exists(espn)
                val db = runCatching { sportsDb(player.name) }.getOrNull()
                // ثالثاً صورة صفحته في ويكيبيديا، وفيها كثير من لاعبي الدوريات العربية
                val photo = if (hasEspn) espn else db?.photo
                    ?: if (base != null) null else runCatching { wikipedia(player.name) }.getOrNull()
                val info = PlayerInfo(
                    photo = photo,
                    flag = db?.nationality?.let(::flagOf) ?: base?.flag,
                    position = db?.position?.let(::positionLabel)
                        ?: base?.position
                        ?: positionFromEspn(player.position)
                )
                // خطأ شبكة عابر لا يُحفظ، ليُعاد السؤال في المرة القادمة
                if (info.photo != null || db != null) cache[player.id] = info
                info
            }
        }
    }

    /** ما في الملف عن اللاعب، ومعه «يحتاج سؤال TheSportsDB من الجهاز؟». */
    private suspend fun fromShared(player: LineupPlayer): Pair<PlayerInfo, Boolean>? {
        val entry = sharedPlayers()?.get(player.id) as? JsonArray ?: return null
        fun at(index: Int): String =
            ((entry.getOrNull(index) as? JsonPrimitive)?.takeIf { it.isString }?.content ?: "").trim()
        val photo = at(0)
        return PlayerInfo(
            photo = when {
                photo.isEmpty() -> null
                photo == "e" -> "$ESPN_HEADSHOT${player.id}.png"
                photo.startsWith("~") -> DB_PREFIX + photo.substring(1)
                else -> photo
            },
            flag = at(1).takeIf { it.isNotEmpty() }?.let(::flagOf),
            position = at(2).takeIf { it.isNotEmpty() }?.let(::positionLabel)
                ?: positionFromEspn(player.position)
                ?: at(3).takeIf { it.isNotEmpty() }?.let(::positionLabel)
        ) to (photo.isEmpty() && at(5) == "db")
    }

    /** الملف المنشور: من الجهاز إن كان عمره أقل من ١٢ ساعة، وإلا من الشبكة. */
    private suspend fun sharedPlayers(): JsonObject? {
        shared?.let { return it }
        if (System.currentTimeMillis() - sharedFailedAt < 120_000) return null
        return sharedLock.withLock {
            shared ?: withContext(Dispatchers.IO) {
                val saved = sharedFile?.takeIf { it.exists() }
                val fresh = saved != null && System.currentTimeMillis() - saved.lastModified() < SHARED_MAX_AGE
                val text: String? = (if (fresh) runCatching { saved?.readText() }.getOrNull() else null)
                    ?: runCatching { Http.text(LiveData.PLAYERS) }.getOrNull()?.also { body ->
                        runCatching { sharedFile?.writeText(body) }
                    }
                    // بلا شبكة: النسخة القديمة خير من لا شيء
                    ?: runCatching { saved?.readText() }.getOrNull()
                val players = text?.let {
                    runCatching { (ktJson.parseToJsonElement(it) as? JsonObject)?.get("players") as? JsonObject }.getOrNull()
                }
                if (players == null) sharedFailedAt = System.currentTimeMillis() else shared = players
                players
            }
        }
    }

    private class DbPlayer(val photo: String?, val nationality: String?, val position: String?)

    private fun exists(url: String): Boolean = try {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "HEAD"
            connection.connectTimeout = 8_000
            connection.readTimeout = 8_000
            connection.responseCode == 200 &&
                connection.contentType.orEmpty().startsWith("image")
        } finally {
            connection.disconnect()
        }
    } catch (_: Exception) {
        false
    }

    private suspend fun sportsDb(name: String): DbPlayer? {
        val want = tokens(name)
        if (want.isEmpty()) return null
        val query = URLEncoder.encode(name, "UTF-8").replace("+", "%20")
        val body = fetch("https://www.thesportsdb.com/api/v1/json/123/searchplayers.php?p=$query") ?: return null
        val list = (ktJson.parseToJsonElement(body) as? JsonObject)?.get("player") as? JsonArray ?: return null
        val players = list.mapNotNull { it as? JsonObject }
            .filter { it.str("strSport").equals("Soccer", ignoreCase = true) }
        // الاسم نفسه أولاً، وإلا اسم فيه كل أجزاء اسمه. لا نأخذ أول نتيجة كيفما
        // كانت: «Ben White» كان يأتي بصورة «Benjamin Whiteman»
        val found = players.firstOrNull { tokens(it.str("strPlayer").orEmpty()) == want }
            ?: players.firstOrNull {
                val have = tokens(it.str("strPlayer").orEmpty())
                have.containsAll(want) || (have.size >= 2 && want.containsAll(have))
            }
            ?: return null
        return DbPlayer(
            photo = found.str("strCutout") ?: found.str("strRender") ?: found.str("strThumb"),
            nationality = found.str("strNationality"),
            position = found.str("strPosition")
        )
    }

    /** صورة أول صفحة لاعب كرة بالاسم، بشرط أن يكون اسمه كله في عنوانها. */
    private suspend fun wikipedia(name: String): String? {
        val want = tokens(name)
        if (want.isEmpty()) return null
        val query = URLEncoder.encode("$name footballer", "UTF-8")
        val body = fetch(
            "https://en.wikipedia.org/w/api.php?action=query&format=json&generator=search" +
                "&gsrsearch=$query&gsrlimit=1&gsrnamespace=0&prop=pageimages&piprop=thumbnail&pithumbsize=256"
        ) ?: return null
        val pages = ((ktJson.parseToJsonElement(body) as? JsonObject)?.get("query") as? JsonObject)
            ?.get("pages") as? JsonObject ?: return null
        val page = pages.values.firstOrNull() as? JsonObject ?: return null
        if (!tokens(page.str("title").orEmpty()).containsAll(want)) return null
        return (page["thumbnail"] as? JsonObject)?.str("source")
    }

    /**
     * نص الصفحة، أو null. إذا ردّ المصدر «طلبات كثيرة» (429) ننتظر ما يطلبه
     * ونعيد حتى ثلاث مرات: التشكيلة تطلب أربعين لاعباً دفعة واحدة.
     */
    private suspend fun fetch(url: String): String? {
        val host = URL(url).host
        if (System.currentTimeMillis() < (blockedUntil[host] ?: 0L)) return null
        for (attempt in 1..3) {
            if (host.endsWith("thesportsdb.com")) {
                paceLock.withLock {
                    val wait = nextDbRequest - System.currentTimeMillis()
                    if (wait > 0) delay(wait)
                    nextDbRequest = System.currentTimeMillis() + 2_100
                }
            }
            val connection = URL(url).openConnection() as HttpURLConnection
            var code = 0
            var retryAfter: Long? = null
            val body = try {
                connection.connectTimeout = 10_000
                connection.readTimeout = 10_000
                connection.setRequestProperty("User-Agent", "KoraTime/1.0 (football app)")
                code = connection.responseCode
                retryAfter = connection.getHeaderField("Retry-After")?.trim()?.toLongOrNull()
                if (code == 200) connection.inputStream.bufferedReader().use { it.readText() } else null
            } catch (_: Exception) {
                null
            } finally {
                connection.disconnect()
            }
            if (code != 429) return body
            val wait = retryAfter ?: (3L * attempt)
            if (wait > 10) {
                blockedUntil[host] = System.currentTimeMillis() + wait * 1_000
                return null
            }
            delay(wait.coerceAtLeast(1) * 1_000)
        }
        return null
    }

    /** أجزاء الاسم للمقارنة: بلا تشكيل ولا حالة أحرف ولا شَرطات، «Al-Dawsari» = «al dawsari». */
    private fun tokens(text: String): Set<String> =
        java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.isNotEmpty() }
            .toSet()

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }

    // ————— العلم —————

    private val aliases = mapOf(
        "ivory coast" to "CI", "cote d'ivoire" to "CI", "côte d'ivoire" to "CI",
        "south korea" to "KR", "korea republic" to "KR", "korea" to "KR", "north korea" to "KP",
        "czech republic" to "CZ", "czechia" to "CZ", "dr congo" to "CD", "congo dr" to "CD",
        "democratic republic of the congo" to "CD", "congo" to "CG", "republic of ireland" to "IE",
        "ireland" to "IE", "bosnia-herzegovina" to "BA", "bosnia and herzegovina" to "BA",
        "usa" to "US", "united states" to "US", "cape verde" to "CV", "cabo verde" to "CV",
        "turkey" to "TR", "türkiye" to "TR", "russia" to "RU", "iran" to "IR", "syria" to "SY",
        "palestine" to "PS", "kosovo" to "XK", "macedonia" to "MK", "north macedonia" to "MK",
        "gambia" to "GM", "the gambia" to "GM", "guinea-bissau" to "GW", "curacao" to "CW",
        "curaçao" to "CW", "vietnam" to "VN", "uae" to "AE", "united arab emirates" to "AE",
    )

    private val regions: Map<String, String> by lazy {
        Locale.getISOCountries().associateBy { Locale("", it).getDisplayCountry(Locale.ENGLISH).lowercase() }
    }

    /** «Senegal» ← 🇸🇳، وإنجلترا واسكتلندا وويلز بأعلامها الخاصة. */
    private fun flagOf(nationality: String): String? {
        val key = nationality.trim().lowercase()
        when (key) {
            "england" -> return "\uD83C\uDFF4\uDB40\uDC67\uDB40\uDC62\uDB40\uDC65\uDB40\uDC6E\uDB40\uDC67\uDB40\uDC7F"
            "scotland" -> return "\uD83C\uDFF4\uDB40\uDC67\uDB40\uDC62\uDB40\uDC73\uDB40\uDC63\uDB40\uDC74\uDB40\uDC7F"
            "wales" -> return "\uD83C\uDFF4\uDB40\uDC67\uDB40\uDC62\uDB40\uDC77\uDB40\uDC6C\uDB40\uDC73\uDB40\uDC7F"
            "northern ireland" -> return regionFlag("GB")
        }
        val code = aliases[key] ?: regions[key] ?: return null
        return regionFlag(code)
    }

    private fun regionFlag(code: String): String =
        code.uppercase().map { String(Character.toChars(0x1F1E6 + (it - 'A'))) }.joinToString("")

    // ————— المركز —————

    private val arabicPositions = mapOf(
        "goalkeeper" to "حارس مرمى",
        "centre-back" to "قلب الدفاع",
        "center-back" to "قلب الدفاع",
        "defender" to "مدافع",
        "left-back" to "مدافع أيسر",
        "right-back" to "مدافع أيمن",
        "left wing-back" to "ظهير جناح أيسر",
        "right wing-back" to "ظهير جناح أيمن",
        "defensive midfield" to "وسط دفاعي",
        "central midfield" to "لاعب الوسط المحور",
        "midfielder" to "لاعب وسط",
        "attacking midfield" to "وسط هجومي",
        "left midfield" to "لاعب الوسط الجناح",
        "right midfield" to "لاعب الوسط الجناح",
        "left winger" to "جناح أيسر",
        "right winger" to "جناح أيمن",
        "left wing" to "جناح أيسر",
        "right wing" to "جناح أيمن",
        "centre midfield" to "لاعب الوسط المحور",
        "center midfield" to "لاعب الوسط المحور",
        "wing-back" to "ظهير جناح",
        "winger" to "جناح",
        "second striker" to "مهاجم ثانٍ",
        "centre-forward" to "المهاجم الصريح",
        "center-forward" to "المهاجم الصريح",
        "forward" to "مهاجم",
        "striker" to "المهاجم الصريح",
    )

    private fun positionLabel(raw: String): String? {
        val key = raw.trim().lowercase()
        if (key == "manager" || key.isEmpty()) return null
        // الواجهة عربية ما لم يختر المستخدم الإنجليزية
        val arabic = (AppCompatDelegate.getApplicationLocales()[0]?.language ?: "ar") == "ar"
        return if (arabic) arabicPositions[key] ?: raw else raw
    }

    /** رموز ESPN للأساسيين: G و CD-L و LB و DM و F… */
    private fun positionFromEspn(code: String): String? {
        val base = code.substringBefore('-').uppercase()
        val english = when (base) {
            "G", "GK" -> "Goalkeeper"
            "CD", "CB", "SW" -> "Centre-Back"
            "LB" -> "Left-Back"
            "RB" -> "Right-Back"
            "LWB" -> "Left Wing-Back"
            "RWB" -> "Right Wing-Back"
            "DM" -> "Defensive Midfield"
            "CM" -> "Central Midfield"
            "AM" -> "Attacking Midfield"
            "LM" -> "Left Midfield"
            "RM" -> "Right Midfield"
            "LW" -> "Left Winger"
            "RW" -> "Right Winger"
            "F", "CF", "ST" -> "Centre-Forward"
            else -> return null
        }
        return positionLabel(english)
    }
}

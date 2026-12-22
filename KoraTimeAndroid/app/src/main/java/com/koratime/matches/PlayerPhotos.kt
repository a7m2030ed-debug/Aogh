package com.koratime.matches

import androidx.appcompat.app.AppCompatDelegate
import com.koratime.core.ktJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** صورة اللاعب وعلم بلده ومركزه بالكلمات، لبطاقات التشكيلة. */
data class PlayerInfo(val photo: String?, val flag: String?, val position: String?)

/**
 * يجمع صورة كل لاعب: صورة ESPN برقمه إن وُجدت، وإلا صورته من TheSportsDB
 * باسمه، ومن الثاني أيضاً جنسيته ومركزه. النتيجة تبقى في الذاكرة طوال
 * تشغيل التطبيق، فلا يُسأل عن اللاعب نفسه مرتين.
 */
object PlayerPhotos {

    private val cache = ConcurrentHashMap<String, PlayerInfo>()
    // طلبات قليلة في وقت واحد: المصدر المجاني يرفض الكثرة
    private val gate = Semaphore(4)

    fun cached(player: LineupPlayer): PlayerInfo? = cache[player.id]

    suspend fun info(player: LineupPlayer): PlayerInfo {
        cache[player.id]?.let { return it }
        return gate.withPermit {
            cache[player.id] ?: withContext(Dispatchers.IO) {
                val espn = "https://a.espncdn.com/i/headshots/soccer/players/full/${player.id}.png"
                val hasEspn = player.id.isNotEmpty() && player.id.all { it.isDigit() } && exists(espn)
                val db = runCatching { sportsDb(player.name) }.getOrNull()
                val info = PlayerInfo(
                    photo = if (hasEspn) espn else db?.photo,
                    flag = db?.nationality?.let(::flagOf),
                    position = db?.position?.let(::positionLabel)
                        ?: positionFromEspn(player.position)
                )
                // خطأ شبكة عابر لا يُحفظ، ليُعاد السؤال في المرة القادمة
                if (info.photo != null || db != null) cache[player.id] = info
                info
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

    private fun sportsDb(name: String): DbPlayer? {
        val query = URLEncoder.encode(name, "UTF-8").replace("+", "%20")
        val connection = URL("https://www.thesportsdb.com/api/v1/json/123/searchplayers.php?p=$query")
            .openConnection() as HttpURLConnection
        val body = try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            if (connection.responseCode != 200) return null
            connection.inputStream.bufferedReader().use { it.readText() }
        } finally {
            connection.disconnect()
        }
        val list = (ktJson.parseToJsonElement(body) as? JsonObject)?.get("player") as? JsonArray ?: return null
        val players = list.mapNotNull { it as? JsonObject }
            .filter { it.str("strSport").equals("Soccer", ignoreCase = true) }
        // الاسم المطابق تماماً أولاً، وإلا أول لاعب كرة قدم بالاسم
        val found = players.firstOrNull { it.str("strPlayer").equals(name, ignoreCase = true) }
            ?: players.firstOrNull()
            ?: return null
        return DbPlayer(
            photo = found.str("strCutout") ?: found.str("strRender") ?: found.str("strThumb"),
            nationality = found.str("strNationality"),
            position = found.str("strPosition")
        )
    }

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

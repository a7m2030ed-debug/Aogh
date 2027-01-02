package com.koratime.matches

import android.content.Context
import com.koratime.core.ktJson
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.util.Date

/**
 * آخر مباريات الأيام القريبة محفوظة على الجهاز: تظهر فور فتح التطبيق بدل
 * دوّارة الانتظار، ثم تُستبدل بالجديدة حين تصل من الشبكة.
 */
object MatchesDiskCache {
    private const val VERSION = 1
    private var file: File? = null
    /** الأيام السابقة: ملف لكل يوم، يُقرأ حين يحتاجه المستخدم فقط. نتائجها نهائية. */
    private var pastDir: File? = null
    /** أقدم يوم سابق يبقى على الجهاز. */
    private const val PAST_KEEP_DAYS = 365

    fun init(context: Context) {
        if (file == null) file = File(context.applicationContext.filesDir, "matches-days.json")
        if (pastDir == null) pastDir = File(context.applicationContext.filesDir, "matches-past")
    }

    /** يوم سابق محفوظ، أو null إن لم يُحفظ. خارج الخيط الرئيسي. */
    fun readDay(key: String): List<Match>? = try {
        val text = pastDir?.let { File(it, "$key.json") }?.takeIf { it.exists() }?.readText()
        if (text.isNullOrBlank()) null
        else {
            val root = ktJson.parseToJsonElement(text).jsonObject
            if (root["v"]?.jsonPrimitive?.intOrNull != VERSION) null
            else root["m"]?.jsonArray?.mapNotNull { runCatching { decode(it.jsonObject) }.getOrNull() }
        }
    } catch (error: Exception) {
        null
    }

    /** عمر ملف اليوم المحفوظ بالمللي ثانية، أو null إن لم يُحفظ. خارج الخيط الرئيسي. */
    fun dayAgeMs(key: String): Long? =
        pastDir?.let { File(it, "$key.json") }?.takeIf { it.exists() }?.let { System.currentTimeMillis() - it.lastModified() }

    /** يحفظ يوماً سابقاً انتهت مبارياته، ويحذف ما تجاوز [PAST_KEEP_DAYS]. خارج الخيط الرئيسي. */
    fun writeDay(key: String, list: List<Match>, oldestKey: String) {
        val dir = pastDir ?: return
        try {
            if (!dir.exists()) dir.mkdirs()
            val root = buildJsonObject {
                put("v", VERSION)
                put("m", buildJsonArray { list.forEach { add(encode(it)) } })
            }
            val target = File(dir, "$key.json")
            val temp = File(dir, "$key.json.tmp")
            temp.writeText(root.toString())
            if (!temp.renameTo(target)) {
                target.writeText(root.toString())
                temp.delete()
            }
            dir.listFiles()?.forEach { if (it.name.take(10) < oldestKey) it.delete() }
        } catch (_: Exception) {
        }
    }

    val pastKeepDays: Int get() = PAST_KEEP_DAYS

    /** الأيام المحفوظة بمفاتيحها (yyyy-MM-dd). يُنادى خارج الخيط الرئيسي. */
    fun read(): Map<String, List<Match>> = try {
        val text = file?.takeIf { it.exists() }?.readText()
        if (text.isNullOrBlank()) {
            emptyMap()
        } else {
            val root = ktJson.parseToJsonElement(text).jsonObject
            if (root["v"]?.jsonPrimitive?.intOrNull != VERSION) {
                emptyMap()
            } else {
                root["days"]?.jsonObject.orEmpty().mapValues { (_, list) ->
                    list.jsonArray.mapNotNull { runCatching { decode(it.jsonObject) }.getOrNull() }
                }
            }
        }
    } catch (error: Exception) {
        emptyMap()
    }

    /** يكتب نسخة كاملة (ملف مؤقت ثم إعادة تسمية، فلا يبقى ملف نصف مكتوب). خارج الخيط الرئيسي. */
    fun write(days: Map<String, List<Match>>) {
        val target = file ?: return
        try {
            val root = buildJsonObject {
                put("v", VERSION)
                put("days", buildJsonObject {
                    days.forEach { (key, list) -> put(key, buildJsonArray { list.forEach { add(encode(it)) } }) }
                })
            }
            val temp = File(target.parentFile, target.name + ".tmp")
            temp.writeText(root.toString())
            if (!temp.renameTo(target)) {
                target.writeText(root.toString())
                temp.delete()
            }
        } catch (_: Exception) {
            // الحفظ تحسين للسرعة فقط؛ فشله لا يمسّ شيئاً
        }
    }

    private fun encode(match: Match): JsonObject = buildJsonObject {
        put("id", match.id)
        match.kickoff?.let { put("k", it.time) }
        put("h", match.homeName)
        put("a", match.awayName)
        match.homeBadge?.let { put("hb", it) }
        match.awayBadge?.let { put("ab", it) }
        match.homeScore?.let { put("hs", it) }
        match.awayScore?.let { put("as", it) }
        put("s", match.status.name)
        match.progress?.let { put("p", it) }
        put("c", match.competition)
        match.competitionBadge?.let { put("cb", it) }
        match.venue?.let { put("v", it) }
        match.round?.let { put("r", it) }
    }

    private fun decode(json: JsonObject): Match {
        fun text(key: String): String? = json[key]?.jsonPrimitive?.content
        return Match(
            id = text("id")!!,
            kickoff = json["k"]?.jsonPrimitive?.longOrNull?.let { Date(it) },
            homeName = text("h").orEmpty(),
            awayName = text("a").orEmpty(),
            homeBadge = text("hb"),
            awayBadge = text("ab"),
            homeScore = json["hs"]?.jsonPrimitive?.intOrNull,
            awayScore = json["as"]?.jsonPrimitive?.intOrNull,
            status = MatchStatus.valueOf(text("s") ?: "SCHEDULED"),
            progress = text("p"),
            competition = text("c").orEmpty(),
            competitionBadge = text("cb"),
            venue = text("v"),
            round = text("r")
        )
    }
}

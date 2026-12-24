package com.koratime.matches

import com.koratime.R
import com.koratime.core.AppText
import com.koratime.core.Http
import com.koratime.core.KTDate
import com.koratime.core.ktJson
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/**
 * ESPN — جدول اليوم كاملاً بلا مفتاح ولا تسجيل: دوري روشن وكأس الملك
 * ودوري أبطال آسيا للنخبة وآسيا ٢ والدوريات الأوروبية، مع النتائج المباشرة.
 *
 * واجهة عامة غير موثّقة رسمياً: قد تتغيّر أو تُغلق دون إنذار. لذلك تبقى
 * مصادر أخرى بعدها شبكةَ أمان، ولا يعتمد عليها شيء غير هذا الملف.
 *
 * نقطة scorepanel تُرجع مباريات اليوم مجمّعة تحت بطولاتها بأسمائها، في
 * طلب واحد. وESPN يقسم الأيام بتوقيت نيويورك، فاليوم المحلّي (السعودي
 * مثلاً) يمتدّ على يومين عنده: نطلبهما ونُبقي ما يقع داخل يومنا.
 */
class EspnProvider {

    val attribution: String get() = AppText.get(R.string.attribution_espn)

    private companion object {
        /** آخر ما حُلِّل: النص نفسه (بالهوية لا بالمقارنة) ونتيجته. */
        val parsedBodies = java.util.concurrent.ConcurrentLinkedDeque<Pair<String, List<Match>>>()

        const val BASE = "https://site.api.espn.com/apis/site/v2/sports/soccer/scorepanel?dates="

        val EASTERN: TimeZone = TimeZone.getTimeZone("America/New_York")

        /** شعارات البطولات المهمّة؛ نقطة scorepanel لا تُرسلها. */
        val LOGOS = mapOf(
            "ksa.1" to 2488, "afc.champions" to 2200, "afc.cup" to 2243,
            "uefa.champions" to 2, "uefa.europa" to 2310, "uefa.europa.conf" to 20296,
            "uefa.nations" to 2395, "eng.1" to 23, "esp.1" to 15, "ita.1" to 12,
            "ger.1" to 10, "fra.1" to 9, "eng.fa" to 40, "eng.league_cup" to 41,
            "esp.copa_del_rey" to 80, "ita.coppa_italia" to 2192, "ger.dfb_pokal" to 2061,
            "fra.coupe_de_france" to 182, "caf.champions" to 2391, "caf.nations" to 76,
            "fifa.world" to 4, "fifa.cwc" to 1932, "fifa.friendly" to 53,
            "por.1" to 14, "ned.1" to 11, "tur.1" to 18, "usa.1" to 19
        ).mapValues { (_, id) -> "https://a.espncdn.com/i/leaguelogos/soccer/500/$id.png" }
    }

    suspend fun matches(day: Date): List<Match> {
        val start = KTDate.startOfDay(day)
        val end = KTDate.adding(1, start)
        val isToday = KTDate.isSameDay(day, Date())

        val stamps = espnDays(start, end)
        val bodies = coroutineScope {
            stamps.map { stamp ->
                async { Http.text(BASE + stamp, maxAgeSeconds = if (isToday) 45 else 1800) }
            }.awaitAll()
        }

        val seen = HashSet<String>()
        // جدول يوم مزدحم مئات الكيلوبايتات: يُحلَّل بعيداً عن الخيط الرئيسي
        return withContext(Dispatchers.Default) {
            bodies.flatMap { parsedOnce(it) }
                .filter { match ->
                    val kickoff = match.kickoff ?: return@filter false
                    !kickoff.before(start) && kickoff.before(end) && seen.add(match.id)
                }
        }
    }

    /**
     * يومنا المحلّي يقع على يومين من أيام ESPN، فكل ملف يحتاجه يومان متجاوران:
     * كان يُحلَّل مرتين. الملف نفسه (من ذاكرة Http) يُحلَّل مرة واحدة.
     */
    private fun parsedOnce(body: String): List<Match> {
        parsedBodies.firstOrNull { it.first === body }?.let { return it.second }
        val result = parse(body)
        synchronized(parsedBodies) {
            parsedBodies.addFirst(body to result)
            while (parsedBodies.size > 24) parsedBodies.removeLast()
        }
        return result
    }

    /** أيام ESPN (بتوقيت نيويورك) التي يقع عليها يومنا المحلّي. */
    private fun espnDays(start: Date, end: Date): List<String> {
        val format = SimpleDateFormat("yyyyMMdd", Locale.US).apply { timeZone = EASTERN }
        val last = Date(end.time - 1)
        return listOf(format.format(start), format.format(last)).distinct()
    }

    private fun parse(body: String): List<Match> {
        val root = ktJson.parseToJsonElement(body).jsonObject
        val scores = root["scores"] as? JsonArray ?: return emptyList()
        return scores.flatMap { group ->
            val block = group as? JsonObject ?: return@flatMap emptyList<Match>()
            val league = (block["leagues"] as? JsonArray)?.firstOrNull() as? JsonObject
            val name = league?.str("name") ?: AppText.get(R.string.other_competitions)
            val badge = league?.str("slug")?.let { LOGOS[it] }
            val events = block["events"] as? JsonArray ?: return@flatMap emptyList<Match>()
            events.mapNotNull { (it as? JsonObject)?.let { event -> convert(event, name, badge) } }
        }
    }

    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

    private fun JsonObject.str(key: String): String? {
        val element = this[key] as? JsonPrimitive ?: return null
        if (element.content.equals("null", ignoreCase = true)) return null
        return element.content.trim().ifEmpty { null }
    }

    private fun convert(event: JsonObject, competition: String, badge: String?): Match? {
        val game = (event["competitions"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return null
        val sides = (game["competitors"] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: return null
        val home = sides.firstOrNull { it.str("homeAway") == "home" } ?: sides.getOrNull(0) ?: return null
        val away = sides.firstOrNull { it.str("homeAway") == "away" } ?: sides.getOrNull(1) ?: return null
        val homeTeam = home.obj("team") ?: return null
        val awayTeam = away.obj("team") ?: return null
        val homeName = homeTeam.str("displayName") ?: homeTeam.str("name") ?: return null
        val awayName = awayTeam.str("displayName") ?: awayTeam.str("name") ?: return null

        val statusBlock = event.obj("status") ?: game.obj("status")
        val type = statusBlock?.obj("type")
        val code = type?.str("name").orEmpty().uppercase(Locale.US)
        val state = type?.str("state").orEmpty().lowercase(Locale.US)
        val status = when {
            code.contains("POSTPONED") || code.contains("DELAYED") -> MatchStatus.POSTPONED
            code.contains("CANCEL") || code.contains("ABANDON") || code.contains("FORFEIT") -> MatchStatus.CANCELED
            state == "in" -> MatchStatus.LIVE
            state == "post" -> MatchStatus.FINISHED
            else -> MatchStatus.SCHEDULED
        }
        val played = status == MatchStatus.LIVE || status == MatchStatus.FINISHED

        // "2026-12-19T12:30Z" بلا ثوانٍ، والمحلّل المشترك يريدها
        val raw = event.str("date") ?: game.str("date")
        val kickoff = KTDate.parseUtc(raw?.let { if (Regex("T\\d\\d:\\d\\dZ$").containsMatchIn(it)) it.dropLast(1) + ":00Z" else it })

        return Match(
            id = "espn-" + (event.str("id") ?: "$homeName-$awayName-$raw"),
            kickoff = kickoff,
            homeName = homeName,
            awayName = awayName,
            homeBadge = homeTeam.str("logo"),
            awayBadge = awayTeam.str("logo"),
            homeScore = if (played) home.str("score")?.toIntOrNull() else null,
            awayScore = if (played) away.str("score")?.toIntOrNull() else null,
            status = status,
            progress = progressText(code, statusBlock?.str("displayClock"), status),
            competition = competition,
            competitionBadge = badge,
            venue = game.obj("venue")?.str("fullName") ?: event.obj("venue")?.str("displayName"),
            round = null
        )
    }

    private fun progressText(code: String, clock: String?, status: MatchStatus): String? {
        if (status != MatchStatus.LIVE) return null
        val minute = clock?.replace("'", "′")?.takeIf { it.isNotBlank() && it != "0′" }
        return when {
            code.contains("HALFTIME") -> AppText.get(R.string.half_time)
            code.contains("SHOOTOUT") -> AppText.get(R.string.penalties)
            code.contains("OVERTIME") || code.contains("EXTRA") -> minute ?: AppText.get(R.string.extra_time)
            else -> minute
        }
    }
}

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
        const val BASE = "https://site.api.espn.com/apis/site/v2/sports/soccer/scorepanel?dates="

        val EASTERN: TimeZone = TimeZone.getTimeZone("America/New_York")

        /**
         * ملف كل يوم من أيام ESPN بعد تحليله، بتاريخه: اليوم المحلّي يحتاج ملفين،
         * ويومان متجاوران يشتركان في واحد، فيُنزَّل ويُحلَّل مرة واحدة. تُحفظ
         * المباريات وحدها (عشرات الكيلوبايتات) لا النص (ميغابايت كاملة).
         */
        val parsed = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<Match>>>()
        val running = java.util.concurrent.ConcurrentHashMap<String, kotlinx.coroutines.Deferred<List<Match>>>()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)
        const val KEEP = 160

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
        val maxAge = if (isToday) 45_000L else 1_800_000L

        val lists = coroutineScope {
            espnDays(start, end).map { stamp -> async { espnDay(stamp, maxAge) } }.awaitAll()
        }

        val seen = HashSet<String>()
        return lists.flatten().filter { match ->
            val kickoff = match.kickoff ?: return@filter false
            !kickoff.before(start) && kickoff.before(end) && seen.add(match.id)
        }
    }

    /**
     * يوم ESPN واحد: من الذاكرة إن كان حديثاً، وإلا يُنزَّل ويُحلَّل مرة واحدة
     * ولو طلبه يومان معاً. لا يُلغى بإلغاء أحد منتظريه فلا يضيع ما نُزِّل.
     */
    private suspend fun espnDay(stamp: String, maxAge: Long): List<Match> {
        val now = System.currentTimeMillis()
        parsed[stamp]?.let { (at, list) -> if (now - at < maxAge) return list }
        running[stamp]?.let { return it.await() }
        val job = scope.async(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            val body = Http.text(BASE + stamp)
            val begin = System.currentTimeMillis()
            val list = withContext(Dispatchers.Default) {
                runCatching { parseStream(body) }.getOrElse { parse(body) }
            }
            com.koratime.core.Perf.log("espn $stamp ${list.size} ${body.length / 1024}KB parse ${System.currentTimeMillis() - begin}ms")
            parsed[stamp] = System.currentTimeMillis() to list
            if (parsed.size > KEEP) {
                parsed.entries.sortedBy { it.value.first }.take(parsed.size - KEEP).forEach { parsed.remove(it.key) }
            }
            list
        }
        running.putIfAbsent(stamp, job)?.let { return it.await() }
        job.invokeOnCompletion { running.remove(stamp, job) }
        job.start()
        return job.await()
    }

    /** أيام ESPN (بتوقيت نيويورك) التي يقع عليها يومنا المحلّي. */
    private fun espnDays(start: Date, end: Date): List<String> {
        val format = SimpleDateFormat("yyyyMMdd", Locale.US).apply { timeZone = EASTERN }
        val last = Date(end.time - 1)
        return listOf(format.format(start), format.format(last)).distinct()
    }

    // ---------------------------------------------------------------------
    // قراءة متدفّقة: ملف اليوم ميغابايت فيها مئات الحقول لكل مباراة لا نحتاجها
    // (روابط، إحصاءات، بثّ…). شجرة JSON كاملة كانت تبني مئات آلاف الكائنات
    // لكل ملف فيثقل الجهاز كله أثناء التمرير؛ هنا تُتخطّى دون بنائها.
    // ---------------------------------------------------------------------

    private class Side {
        var homeAway: String? = null
        var score: String? = null
        var displayName: String? = null
        var name: String? = null
        var logo: String? = null
    }

    private class Event {
        var id: String? = null
        var date: String? = null
        var code: String? = null
        var state: String? = null
        var clock: String? = null
        var venue: String? = null
        var gameVenue: String? = null
        val sides = ArrayList<Side>(2)
    }

    private fun android.util.JsonReader.textOrNull(): String? = when (peek()) {
        android.util.JsonToken.STRING, android.util.JsonToken.NUMBER ->
            nextString().trim().takeUnless { it.isEmpty() || it.equals("null", ignoreCase = true) }
        android.util.JsonToken.BOOLEAN -> nextBoolean().toString()
        android.util.JsonToken.NULL -> { nextNull(); null }
        else -> { skipValue(); null }
    }

    private inline fun android.util.JsonReader.eachField(block: (String) -> Unit) {
        if (peek() != android.util.JsonToken.BEGIN_OBJECT) { skipValue(); return }
        beginObject()
        while (hasNext()) block(nextName())
        endObject()
    }

    private inline fun android.util.JsonReader.eachItem(block: () -> Unit) {
        if (peek() != android.util.JsonToken.BEGIN_ARRAY) { skipValue(); return }
        beginArray()
        while (hasNext()) block()
        endArray()
    }

    private fun parseStream(body: String): List<Match> {
        val out = ArrayList<Match>(200)
        val reader = android.util.JsonReader(java.io.StringReader(body))
        reader.use { json ->
            json.eachField { key ->
                if (key != "scores") { json.skipValue(); return@eachField }
                json.eachItem {
                    var leagueName: String? = null
                    var slug: String? = null
                    val events = ArrayList<Event>()
                    json.eachField { field ->
                        when (field) {
                            "leagues" -> {
                                var first = true
                                json.eachItem {
                                    if (!first) { json.skipValue(); return@eachItem }
                                    first = false
                                    json.eachField { k ->
                                        when (k) {
                                            "name" -> leagueName = json.textOrNull()
                                            "slug" -> slug = json.textOrNull()
                                            else -> json.skipValue()
                                        }
                                    }
                                }
                            }
                            "events" -> json.eachItem { events += readEvent(json) }
                            else -> json.skipValue()
                        }
                    }
                    val competition = leagueName ?: AppText.get(R.string.other_competitions)
                    val badge = slug?.let { LOGOS[it] }
                    events.forEach { event -> toMatch(event, competition, badge)?.let(out::add) }
                }
            }
        }
        return out
    }

    private fun readStatus(json: android.util.JsonReader, event: Event, override: Boolean) {
        json.eachField { k ->
            when (k) {
                "type" -> json.eachField { t ->
                    when (t) {
                        "name" -> { val v = json.textOrNull(); if (override || event.code == null) event.code = v }
                        "state" -> { val v = json.textOrNull(); if (override || event.state == null) event.state = v }
                        else -> json.skipValue()
                    }
                }
                "displayClock" -> { val v = json.textOrNull(); if (override || event.clock == null) event.clock = v }
                else -> json.skipValue()
            }
        }
    }

    private fun readEvent(json: android.util.JsonReader): Event {
        val event = Event()
        var hasOwnStatus = false
        json.eachField { key ->
            when (key) {
                "id" -> event.id = json.textOrNull()
                "date" -> { val v = json.textOrNull(); if (v != null) event.date = v }
                // حالة المباراة نفسها أولى من حالة المنافسة
                "status" -> { hasOwnStatus = true; readStatus(json, event, override = true) }
                "venue" -> json.eachField { k -> if (k == "displayName") event.venue = json.textOrNull() else json.skipValue() }
                "competitions" -> {
                    var first = true
                    json.eachItem {
                        if (!first) { json.skipValue(); return@eachItem }
                        first = false
                        json.eachField { k ->
                            when (k) {
                                "date" -> { val v = json.textOrNull(); if (event.date == null) event.date = v }
                                "status" -> readStatus(json, event, override = !hasOwnStatus && event.code == null)
                                "venue" -> json.eachField { v -> if (v == "fullName") event.gameVenue = json.textOrNull() else json.skipValue() }
                                "competitors" -> json.eachItem { event.sides += readSide(json) }
                                else -> json.skipValue()
                            }
                        }
                    }
                }
                else -> json.skipValue()
            }
        }
        return event
    }

    private fun readSide(json: android.util.JsonReader): Side {
        val side = Side()
        json.eachField { key ->
            when (key) {
                "homeAway" -> side.homeAway = json.textOrNull()
                "score" -> side.score = json.textOrNull()
                "team" -> json.eachField { t ->
                    when (t) {
                        "displayName" -> side.displayName = json.textOrNull()
                        "name" -> side.name = json.textOrNull()
                        "logo" -> side.logo = json.textOrNull()
                        else -> json.skipValue()
                    }
                }
                else -> json.skipValue()
            }
        }
        return side
    }

    private fun toMatch(event: Event, competition: String, badge: String?): Match? {
        val home = event.sides.firstOrNull { it.homeAway == "home" } ?: event.sides.getOrNull(0) ?: return null
        val away = event.sides.firstOrNull { it.homeAway == "away" } ?: event.sides.getOrNull(1) ?: return null
        val homeName = home.displayName ?: home.name ?: return null
        val awayName = away.displayName ?: away.name ?: return null
        val code = event.code.orEmpty().uppercase(Locale.US)
        val status = statusOf(code, event.state.orEmpty().lowercase(Locale.US))
        val played = status == MatchStatus.LIVE || status == MatchStatus.FINISHED
        val raw = event.date
        return Match(
            id = "espn-" + (event.id ?: "$homeName-$awayName-$raw"),
            kickoff = isoUtc(raw),
            homeName = homeName,
            awayName = awayName,
            homeBadge = home.logo,
            awayBadge = away.logo,
            homeScore = if (played) home.score?.toIntOrNull() else null,
            awayScore = if (played) away.score?.toIntOrNull() else null,
            status = status,
            progress = progressText(code, event.clock, status),
            competition = competition,
            competitionBadge = badge,
            venue = event.gameVenue ?: event.venue,
            round = null
        )
    }

    private fun statusOf(code: String, state: String): MatchStatus = when {
        code.contains("POSTPONED") || code.contains("DELAYED") -> MatchStatus.POSTPONED
        code.contains("CANCEL") || code.contains("ABANDON") || code.contains("FORFEIT") -> MatchStatus.CANCELED
        state == "in" -> MatchStatus.LIVE
        state == "post" -> MatchStatus.FINISHED
        else -> MatchStatus.SCHEDULED
    }

    /**
     * "2026-12-19T12:30Z" تُقرأ أرقامها مباشرة: المحلّل العام يبني منسّق تاريخ
     * جديداً لكل مباراة، وهو من أثقل كائنات أندرويد، وفي الملف مئات المباريات.
     */
    private fun isoUtc(raw: String?): Date? {
        val s = raw?.trim() ?: return null
        fun num(from: Int, to: Int): Int? = s.substring(from, to).toIntOrNull()
        if (s.length >= 16 && s[4] == '-' && s[7] == '-' && s[10] == 'T' && s[13] == ':') {
            val y = num(0, 4); val mo = num(5, 7); val d = num(8, 10); val h = num(11, 13); val mi = num(14, 16)
            val sec = if (s.length >= 19 && s[16] == ':') num(17, 19) else 0
            val zulu = s.endsWith("Z")
            if (zulu && y != null && mo != null && d != null && h != null && mi != null && sec != null) {
                return runCatching {
                    Date(java.time.LocalDateTime.of(y, mo, d, h, mi, sec).toEpochSecond(java.time.ZoneOffset.UTC) * 1000)
                }.getOrNull()
            }
        }
        return KTDate.parseUtc(if (Regex("T\\d\\d:\\d\\dZ$").containsMatchIn(s)) s.dropLast(1) + ":00Z" else s)
    }

    /** الطريقة القديمة (شجرة كاملة): احتياط إن تغيّر شكل الملف فتعثّرت القراءة المتدفّقة. */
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
        val status = statusOf(code, type?.str("state").orEmpty().lowercase(Locale.US))
        val played = status == MatchStatus.LIVE || status == MatchStatus.FINISHED
        val raw = event.str("date") ?: game.str("date")

        return Match(
            id = "espn-" + (event.str("id") ?: "$homeName-$awayName-$raw"),
            kickoff = isoUtc(raw),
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

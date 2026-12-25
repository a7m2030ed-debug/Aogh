package com.koratime.matches

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.koratime.core.ArabicNames
import com.koratime.core.Http
import com.koratime.core.KTError
import com.koratime.core.KTDate
import com.koratime.core.ktJson
import java.util.Calendar
import java.util.Date
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * بطولات في قائمة الاختيار لا يغطيها ESPN أصلاً: كأس السوبر السعودي ودوري يلو
 * والدوري المصري ودوري أدنوك ودوري نجوم قطر. كان من يختارها لا يرى لها
 * مباراة واحدة، ومنها نهائي السوبر بين النصر والأهلي.
 *
 * نأخذها من TheSportsDB: أقرب مباراة قادمة تعطي رقم الجولة، ثم الجولة كاملة
 * والتي بعدها والتي قبلها — طلبات قليلة تغطي أسبوعين أو ثلاثة. والكؤوس
 * القصيرة (السوبر) موسمها كله في طلب واحد. وما لم يُضف هناك بعد — يتأخّر
 * النهائي غالباً — نأخذه من صفحته في ويكيبيديا.
 *
 * التحميل في الخلفية: جدول اليوم لا ينتظره، وتظهر هذه المباريات حين تصل.
 */
object ExtraMatches {

    private class Source(
        val id: String,
        val league: String,
        val name: String,
        val cup: Boolean = false,
        /** صفحات ويكيبيديا بعد سنة الموسم، فيها مربّعات المباريات. */
        val wiki: List<String> = emptyList(),
        /** دوري في ESPN فيه فرق البطولة، شعاراتها لما لا شعار له من ويكيبيديا. */
        val logos: String? = null
    )

    private val sources = listOf(
        Source("saudicups", "5650", "Saudi Super Cup", cup = true,
            wiki = listOf("Saudi_Super_Cup_final", "Saudi_Super_Cup"), logos = "ksa.1"),
        Source("yelo", "5627", "Saudi First Division"),
        Source("egypt", "4829", "Egyptian Premier League"),
        Source("adnoc", "4678", "UAE Pro League"),
        Source("qsl", "4663", "Qatar Stars League")
    )

    private const val API = "https://www.thesportsdb.com/api/v1/json/123/"

    /** [partial]: أحد المصدرين لم يردّ (حدّ الطلبات مثلاً)، فيعاد السؤال بعد دقيقتين. */
    private class Loaded(val at: Long, val matches: List<Match>, val partial: Boolean = false)

    private val loaded = ConcurrentHashMap<String, Loaded>()
    private var job: Job? = null

    /** يتغيّر كلما وصلت مباريات جديدة، فتُعاد قراءة الجدول. */
    var version by mutableIntStateOf(0)
        private set

    /** مباريات يوم من هذه البطولات، مما وصل حتى الآن. */
    fun forDay(day: Date): List<Match> {
        @Suppress("UNUSED_VARIABLE") val watch = version
        val start = KTDate.startOfDay(day)
        val end = KTDate.adding(1, start)
        return loaded.values.flatMap { it.matches }.filter { match ->
            val kickoff = match.kickoff ?: return@filter false
            !kickoff.before(start) && kickoff.before(end)
        }
    }

    /** يحدّث في الخلفية ما انتهت صلاحيته. لا ينتظره أحد. */
    fun refresh(scope: CoroutineScope) {
        if (job?.isActive == true) return
        val now = System.currentTimeMillis()
        val stale = sources.filter { source ->
            val done = loaded[source.id] ?: return@filter true
            now - done.at > if (done.partial) 2 * 60_000L else maxAge(done.matches, now)
        }
        if (stale.isEmpty()) return
        job = scope.launch {
            for (source in stale) {
                val fresh = withContext(Dispatchers.IO) { runCatching { fetch(source) }.getOrNull() }
                if (fresh != null) {
                    val old = loaded[source.id]?.matches
                    // ما وصل من قبل لا يُمحى إن ردّ أحد المصدرين هذه المرة فقط
                    val kept = if (fresh.second && fresh.first.isEmpty()) old.orEmpty() else fresh.first
                    loaded[source.id] = Loaded(System.currentTimeMillis(), kept, partial = fresh.second)
                    if (kept != old) version++
                }
            }
        }
    }

    /** المباراة نفسها من مصدرين؟ اليوم والفريقان، بأي ترتيب. */
    fun sameFixture(a: Match, b: Match): Boolean {
        val ka = a.kickoff ?: return false
        val kb = b.kickoff ?: return false
        if (kotlin.math.abs(ka.time - kb.time) > 36L * 3_600_000) return false
        val x = setOf(key(a.homeName), key(a.awayName))
        val y = setOf(key(b.homeName), key(b.awayName))
        return x == y
    }

    private val separators = Regex("[^\\p{L}\\p{N}]+")

    internal fun key(name: String): String = ArabicNames.team(name, enabled = true)
        .lowercase().replace(separators, " ").trim()

    /** يوم فيه مباراة جارية أو قريبة يُحدَّث كل خمس دقائق، وغيره كل ساعة. */
    private fun maxAge(matches: List<Match>, now: Long): Long {
        val busy = matches.any { match ->
            val kickoff = match.kickoff?.time ?: return@any false
            match.status == MatchStatus.LIVE || (now > kickoff - 30 * 60_000 && now < kickoff + 3 * 3_600_000)
        }
        return if (busy) 5 * 60_000L else 60 * 60_000L
    }

    /** المباريات، ومعها «أحد المصدرين لم يردّ». null: لا شيء من أيٍّ منهما. */
    private suspend fun fetch(source: Source): Pair<List<Match>, Boolean>? {
        val events = if (source.cup) cupEvents(source) else leagueEvents(source)
        // TheSportsDB إن لم يردّ (حدّ الطلبات) لا يمنع صفحة ويكيبيديا: فيها النهائي
        if (events == null && source.wiki.isEmpty()) return null
        val matches = events.orEmpty().mapNotNull { convert(it, source) }
        if (source.wiki.isEmpty()) return matches to false
        // ما ليس في TheSportsDB بعد، من ويكيبيديا، بشعارات الفريقين من مبارياته السابقة
        val badges = espnLogos(source.logos) + matches
            .flatMap { listOf(key(it.homeName) to it.homeBadge, key(it.awayName) to it.awayBadge) }
            .filter { it.second != null }.toMap()
        val season = events.orEmpty().firstNotNullOfOrNull { (it["strSeason"] as? JsonPrimitive)?.content?.take(4) }
            ?: Calendar.getInstance().get(Calendar.YEAR).toString()
        var wikiFailed = false
        val wiki = source.wiki.flatMap { page ->
            runCatching {
                val text = Http.text("https://en.wikipedia.org/w/index.php?title=${season}_$page&action=raw", maxAgeSeconds = 300)
                WikiBoxes.parse(text)
            }.getOrElse { error ->
                // صفحة غير موجودة (موسم لم تُكتب صفحته بعد) جواب نهائي لا عطل
                if (!(error is KTError && error.status in 400..499)) wikiFailed = true
                emptyList()
            }
        }.mapIndexed { index, box -> box.toMatch("wiki-${source.id}-$season-$index", source.name, badges) { key(it) } }
        val extra = wiki.filter { candidate -> matches.none { sameFixture(it, candidate) } }
            .distinctBy { listOf(key(it.homeName), key(it.awayName), it.kickoff?.time).joinToString() }
        if (events == null && wikiFailed) return null
        return (matches + extra) to (events == null || wikiFailed)
    }

    /** شعارات فرق دوري من ESPN باسم الفريق، تُحفظ يوماً. */
    private suspend fun espnLogos(league: String?): Map<String, String?> {
        league ?: return emptyMap()
        return runCatching {
            val root = ktJson.parseToJsonElement(
                Http.text("https://site.api.espn.com/apis/site/v2/sports/soccer/$league/teams", maxAgeSeconds = 86_400)
            ) as? JsonObject
            val sports = root?.get("sports") as? JsonArray
            val leagues = (sports?.firstOrNull() as? JsonObject)?.get("leagues") as? JsonArray
            val teams = (leagues?.firstOrNull() as? JsonObject)?.get("teams") as? JsonArray
            teams.orEmpty().mapNotNull { item ->
                val team = (item as? JsonObject)?.get("team") as? JsonObject ?: return@mapNotNull null
                val name = team.str("displayName") ?: return@mapNotNull null
                val logo = ((team["logos"] as? JsonArray)?.firstOrNull() as? JsonObject)?.str("href")
                    ?: return@mapNotNull null
                key(name) to logo
            }.toMap()
        }.getOrDefault(emptyMap())
    }

    private suspend fun cupEvents(source: Source): List<JsonObject>? {
        val league = SportsDbGate.text("${API}lookupleague.php?id=${source.league}", maxAgeSeconds = 86_400)
            ?.let { ktJson.parseToJsonElement(it) as? JsonObject }
            ?.let { (it["leagues"] as? JsonArray)?.firstOrNull() as? JsonObject }
        val season = (league?.get("strCurrentSeason") as? JsonPrimitive)?.content ?: return null
        return events(SportsDbGate.text("${API}eventsseason.php?id=${source.league}&s=$season", maxAgeSeconds = 300))
    }

    private suspend fun leagueEvents(source: Source): List<JsonObject>? {
        val next = events(SportsDbGate.text("${API}eventsnextleague.php?id=${source.league}", maxAgeSeconds = 3 * 3600))
            ?.firstOrNull()
            ?: events(SportsDbGate.text("${API}eventspastleague.php?id=${source.league}", maxAgeSeconds = 3 * 3600))
                ?.firstOrNull()
            ?: return null
        val round = (next["intRound"] as? JsonPrimitive)?.content?.toIntOrNull() ?: return null
        val season = (next["strSeason"] as? JsonPrimitive)?.content ?: return null
        val all = ArrayList<JsonObject>()
        for (r in listOf(round, round + 1, round - 1)) {
            if (r < 1) continue
            val age = if (r == round) 300L else 3 * 3600L
            events(SportsDbGate.text("${API}eventsround.php?id=${source.league}&r=$r&s=$season", maxAgeSeconds = age))
                ?.let(all::addAll)
        }
        return all.distinctBy { (it["idEvent"] as? JsonPrimitive)?.content }
    }

    private fun events(body: String?): List<JsonObject>? {
        body ?: return null
        val root = runCatching { ktJson.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        val list = (root["events"] ?: root["results"]) as? JsonArray ?: return emptyList()
        return list.mapNotNull { it as? JsonObject }
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.content?.trim()?.takeIf { it.isNotEmpty() && !it.equals("null", true) }

    private fun convert(event: JsonObject, source: Source): Match? {
        val home = event.str("strHomeTeam") ?: return null
        val away = event.str("strAwayTeam") ?: return null
        val kickoff = KTDate.combine(event.str("dateEvent"), event.str("strTime"))
        val homeScore = event.str("intHomeScore")?.toIntOrNull()
        val awayScore = event.str("intAwayScore")?.toIntOrNull()
        val raw = event.str("strStatus").orEmpty().uppercase()
        val now = System.currentTimeMillis()
        val started = kickoff != null && now >= kickoff.time
        val status = when {
            event.str("strPostponed") == "yes" || raw in setOf("PST", "POSTPONED", "SUSP") -> MatchStatus.POSTPONED
            raw in setOf("CANC", "CANCELLED", "ABD", "ABANDONED", "AWD", "WO") -> MatchStatus.CANCELED
            raw in setOf("FT", "AET", "PEN", "AP", "MATCH FINISHED", "FINISHED") -> MatchStatus.FINISHED
            raw in setOf("1H", "2H", "HT", "ET", "BT", "P", "LIVE", "IN PROGRESS") -> MatchStatus.LIVE
            // المصدر المجاني لا يحدّث الحالة أثناء المباراة: نتيجة بعد ساعتين = انتهت
            homeScore != null && awayScore != null && started && now > kickoff!!.time + 2 * 3_600_000 -> MatchStatus.FINISHED
            homeScore != null && awayScore != null && started -> MatchStatus.LIVE
            else -> MatchStatus.SCHEDULED
        }
        val played = status == MatchStatus.LIVE || status == MatchStatus.FINISHED
        return Match(
            id = "tsdb-" + (event.str("idEvent") ?: "$home-$away-${event.str("dateEvent")}"),
            kickoff = kickoff,
            homeName = home,
            awayName = away,
            homeBadge = SportsDbGate.small(event.str("strHomeTeamBadge")),
            awayBadge = SportsDbGate.small(event.str("strAwayTeamBadge")),
            homeScore = if (played) homeScore else null,
            awayScore = if (played) awayScore else null,
            status = status,
            progress = if (status == MatchStatus.LIVE) event.str("strProgress")?.let { "$it′" } else null,
            competition = source.name,
            competitionBadge = SportsDbGate.small(event.str("strLeagueBadge")),
            venue = event.str("strVenue"),
            round = null
        )
    }
}

/**
 * مربّعات المباريات في صفحات ويكيبيديا ({{Football box …}}): التاريخ والساعة
 * بفارقها عن UTC، والفريقان، والنتيجة إن كُتبت، والملعب.
 */
internal object WikiBoxes {

    class Box(
        val kickoff: Date?,
        val home: String,
        val away: String,
        val homeScore: Int?,
        val awayScore: Int?,
        val venue: String?
    ) {
        fun toMatch(id: String, competition: String, badges: Map<String, String?>, key: (String) -> String): Match {
            val now = System.currentTimeMillis()
            val scored = homeScore != null && awayScore != null
            val status = when {
                scored && kickoff != null && now > kickoff.time + 2 * 3_600_000 -> MatchStatus.FINISHED
                scored -> MatchStatus.LIVE
                else -> MatchStatus.SCHEDULED
            }
            return Match(
                id = id, kickoff = kickoff, homeName = home, awayName = away,
                homeBadge = badges[key(home)], awayBadge = badges[key(away)],
                homeScore = homeScore, awayScore = awayScore, status = status, progress = null,
                competition = competition, competitionBadge = null, venue = venue, round = null
            )
        }
    }

    fun parse(text: String): List<Box> {
        val boxes = ArrayList<Box>()
        var from = 0
        while (true) {
            val start = text.indexOf("{{Football box", from, ignoreCase = true)
            if (start < 0) break
            val end = closing(text, start)
            val body = text.substring(start + 2, end)
            from = end
            val fields = fields(body)
            val home = team(fields["team1"]) ?: continue
            val away = team(fields["team2"]) ?: continue
            val score = Regex("(\\d+)\\s*[–—-]\\s*(\\d+)").find(plain(fields["score"].orEmpty()))
            boxes += Box(
                kickoff = kickoff(fields["date"], fields["time"]),
                home = home,
                away = away,
                homeScore = score?.groupValues?.get(1)?.toIntOrNull(),
                awayScore = score?.groupValues?.get(2)?.toIntOrNull(),
                venue = fields["stadium"]?.let(::plain)?.takeIf { it.isNotBlank() }
            )
        }
        return boxes
    }

    /** نهاية القالب مع ما بداخله من قوالب. */
    private fun closing(text: String, start: Int): Int {
        var depth = 0
        var i = start
        while (i < text.length - 1) {
            if (text[i] == '{' && text[i + 1] == '{') { depth++; i += 2; continue }
            if (text[i] == '}' && text[i + 1] == '}') {
                depth--; i += 2
                if (depth == 0) return i - 2
                continue
            }
            i++
        }
        return text.length
    }

    /** الحقول في المستوى الأعلى فقط: «|» داخل [[…]] أو {{…}} ليست فاصلاً. */
    private fun fields(body: String): Map<String, String> {
        val parts = ArrayList<String>()
        var depth = 0
        val current = StringBuilder()
        var i = 0
        while (i < body.length) {
            val pair = if (i + 1 < body.length) body.substring(i, i + 2) else ""
            when {
                pair == "{{" || pair == "[[" -> { depth++; current.append(pair); i += 2; continue }
                pair == "}}" || pair == "]]" -> { depth--; current.append(pair); i += 2; continue }
                body[i] == '|' && depth == 0 -> { parts += current.toString(); current.clear() }
                else -> current.append(body[i])
            }
            i++
        }
        parts += current.toString()
        return parts.mapNotNull { part ->
            val eq = part.indexOf('=')
            if (eq < 0) null else part.substring(0, eq).trim().lowercase() to part.substring(eq + 1).trim()
        }.toMap()
    }

    /** نص بلا روابط ولا قوالب ولا تعليقات: [[A|B]] ← B، [[A]] ← A. */
    private fun plain(value: String): String = value
        .replace(Regex("<!--.*?-->", RegexOption.DOT_MATCHES_ALL), "")
        .replace(Regex("<ref[^>]*/>|<ref[^>]*>.*?</ref>", RegexOption.DOT_MATCHES_ALL), "")
        .replace(Regex("\\{\\{[^{}]*\\}\\}"), "")
        .replace(Regex("\\[\\[(?:[^|\\]]*\\|)?([^\\]]*)\\]\\]"), "$1")
        .replace(Regex("<[^>]+>"), "")
        .trim()

    private fun team(value: String?): String? =
        value?.let(::plain)?.replace(Regex("\\s+"), " ")?.trim()?.takeIf { it.isNotEmpty() }

    /** {{Start date|2026|12|23}} و«19:00 [[UTC+03:00…|AST]]» ← لحظة بتوقيت UTC. */
    private fun kickoff(date: String?, time: String?): Date? {
        val parts = Regex("\\{\\{\\s*start date\\s*\\|\\s*(\\d{4})\\s*\\|\\s*(\\d{1,2})\\s*\\|\\s*(\\d{1,2})", RegexOption.IGNORE_CASE)
            .find(date.orEmpty())?.groupValues ?: return null
        val clock = Regex("(\\d{1,2}):(\\d{2})").find(time.orEmpty())?.groupValues
        val offset = Regex("UTC\\s*([+−-])\\s*(\\d{1,2})(?::(\\d{2}))?").find(time.orEmpty())?.groupValues
        val calendar = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(parts[1].toInt(), parts[2].toInt() - 1, parts[3].toInt(), clock?.get(1)?.toInt() ?: 12, clock?.get(2)?.toInt() ?: 0)
        }
        if (clock != null && offset != null) {
            val sign = if (offset[1] == "+") -1 else 1
            calendar.add(Calendar.MINUTE, sign * (offset[2].toInt() * 60 + (offset[3].toIntOrNull() ?: 0)))
        }
        return calendar.time
    }
}

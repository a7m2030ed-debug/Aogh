package com.koratime.matches

import com.koratime.core.Http
import com.koratime.core.KTDate
import com.koratime.core.ktJson
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

// ————— تفاصيل المباراة: التشكيلة والأحداث والإحصائيات وآخر المباريات —————
//
// كلها من صفحة ملخّص المباراة في ESPN (نفس مصدر الجدول)، بطلب واحد. المسار
// soccer/all يقبل أي بطولة فلا نحتاج اسم الدوري. التشكيلة الرسمية تُعلن قبل
// البداية بساعة تقريباً؛ وقبلها نعرض «تشكيلة متوقعة» مأخوذة من آخر مباراة
// لعبها كل فريق، ونكتب ذلك صراحة فوق الملعب.

data class LineupPlayer(
    val id: String,
    val name: String,
    val shortName: String,
    val number: String?,
    val position: String,
    val place: Int,
    val subbedIn: Boolean,
    val subbedOut: Boolean,
    val goals: Int,
    val ownGoals: Int,
    val yellow: Int,
    val red: Int
)

data class TeamLineup(
    val teamId: String,
    val formation: String?,
    val starters: List<LineupPlayer>,
    val subs: List<LineupPlayer>,
    /** لون قميص الفريق كما ترسله ESPN (hex بلا #). */
    val color: String?,
    /** للمتوقعة: الخصم وتاريخ المباراة التي أُخذت منها. */
    val predictedFrom: Pair<String, Date?>? = null
) {
    val isPredicted: Boolean get() = predictedFrom != null
}

enum class EventKind { GOAL, PENALTY_GOAL, OWN_GOAL, PENALTY_MISSED, YELLOW, RED, SUB }

data class MatchEvent(
    val minute: String,
    val kind: EventKind,
    val isHome: Boolean,
    val player: String,
    /** صانع الهدف، أو اللاعب الخارج في التبديل. */
    val other: String?,
    /** رقما اللاعبين في ESPN: بهما يُعرض اسماهما بالعربية. */
    val playerId: String? = null,
    val otherId: String? = null
)

data class StatLine(val key: String, val home: String, val away: String, val homeValue: Double, val awayValue: Double)

data class FormGame(
    val result: String,
    val opponent: String,
    val opponentLogo: String?,
    val score: String,
    val date: Date?,
    val competition: String?
)

/** معلومات المباراة: الملعب والحضور والحكم، كما يرسلها المصدر. */
data class MatchInfo(
    val venue: String?,
    val city: String?,
    val attendance: Int?,
    val referee: String?
)

data class HeadToHeadGame(
    val date: Date?,
    val homeName: String,
    val awayName: String,
    val homeLogo: String?,
    val awayLogo: String?,
    val homeScore: Int?,
    val awayScore: Int?
)

/** المواجهات السابقة من جهة مضيف هذه المباراة: فوزه، التعادل، فوز ضيفه. */
data class HeadToHead(
    val homeWins: Int,
    val draws: Int,
    val awayWins: Int,
    val games: List<HeadToHeadGame>
)

data class StandingRow(
    val teamId: String,
    val name: String,
    val logo: String?,
    val rank: Int,
    val played: Int,
    val goalDiff: String,
    val points: Int
)

/** لاعب في «أهم اللاعبين»: أرقامه هذا الموسم في البطولة. */
data class TopPlayer(
    val player: LineupPlayer,
    val goals: Int?,
    val assists: Int?,
    val appearances: Int?
)

/** «أهم اللاعبين» لكل فريق في كل خط: 0 الهجوم، 1 الوسط، 2 الدفاع. */
data class TopPlayers(val home: List<TopPlayer?>, val away: List<TopPlayer?>)

data class MatchDetail(
    val homeId: String?,
    val awayId: String?,
    val home: TeamLineup?,
    val away: TeamLineup?,
    val events: List<MatchEvent>,
    val stats: List<StatLine>,
    val homeForm: List<FormGame>,
    val awayForm: List<FormGame>,
    /** النتيجة والحالة المحدّثة، لتتغيّر الصفحة المفتوحة مع المباراة الجارية. */
    val homeScore: Int?,
    val awayScore: Int?,
    val status: MatchStatus?,
    val clock: String?,
    /** رقم مباراة ESPN، لتمرير ما وصلنا من تشكيلة متوقعة بين التحديثات. */
    val eventId: String,
    /** أسماء وشعارات وموعد من المصدر، لمن فتح الصفحة برقم المباراة وحده. */
    val homeName: String? = null,
    val awayName: String? = null,
    val homeLogo: String? = null,
    val awayLogo: String? = null,
    val kickoff: Date? = null,
    val competition: String? = null,
    val info: MatchInfo? = null,
    val headToHead: HeadToHead? = null,
    /** ترتيب المجموعة التي فيها الفريقان (أو الدوري كاملاً). */
    val standings: List<StandingRow> = emptyList(),
    /** رمز البطولة في ESPN (ksa.1)، للقناة الناقلة وبلد البطولة. */
    val leagueSlug: String? = null,
    val venueId: String? = null,
    val topPlayers: TopPlayers? = null
)

object MatchDetailLoader {

    private const val SUMMARY = "https://site.api.espn.com/apis/site/v2/sports/soccer/all/summary?event="

    /** رقم مباراة ESPN من معرّف الجدول، أو null لمصدر آخر. */
    fun espnId(match: Match): String? = match.id.removePrefix("espn-").takeIf {
        match.id.startsWith("espn-") && it.all(Char::isDigit)
    }

    /**
     * [previous] تفاصيل سابقة للمباراة نفسها: التشكيلة المتوقعة لا تتغيّر بين
     * تحديث وآخر، فلا نعيد جلب مباريات الفريقين السابقة كل نصف دقيقة.
     */
    /**
     * [extras] false: المباراة وحدها بطلب واحد، لتظهر الصفحة فوراً؛ ثم تُطلب ثانيةً
     * بها لتضاف التشكيلة المتوقعة وأهم اللاعبين (أربعة طلبات أخرى) دون انتظارها.
     */
    suspend fun load(eventId: String, kickoff: Date?, live: Boolean, previous: MatchDetail?, extras: Boolean = true): MatchDetail =
        // ملف المباراة مئات الكيلوبايتات، ومعه مباراتا الفريقين السابقتان للتشكيلة
        // المتوقعة: تحليلها على الخيط الرئيسي كان يجمّد الصفحة فيبطئ التنقّل بين أقسامها
        withContext(Dispatchers.Default) { loadNow(eventId, kickoff, live, previous, extras) }

    private suspend fun loadNow(
        eventId: String,
        kickoff: Date?,
        live: Boolean,
        previous: MatchDetail?,
        extras: Boolean
    ): MatchDetail = coroutineScope {
        val root = ktJson.parseToJsonElement(
            Http.text(SUMMARY + eventId, maxAgeSeconds = if (live) 20 else 120)
        ).jsonObject

        val competition = root.obj("header")?.arr("competitions")?.firstObj()
        val competitors = competition?.arr("competitors")?.objects().orEmpty()
        val homeSide = competitors.firstOrNull { it.str("homeAway") == "home" }
        val awaySide = competitors.firstOrNull { it.str("homeAway") == "away" }
        val homeId = homeSide?.str("id")
        val awayId = awaySide?.str("id")
        val start = kickoff ?: espnDate(competition?.str("date"))

        val statusType = competition?.obj("status")?.obj("type")
        val state = statusType?.str("state")
        val status = when (state) {
            "in" -> MatchStatus.LIVE
            "post" -> MatchStatus.FINISHED
            "pre" -> MatchStatus.SCHEDULED
            else -> null
        }
        val played = status == MatchStatus.LIVE || status == MatchStatus.FINISHED

        val rosters = root.arr("rosters")?.objects().orEmpty()
        fun actual(teamId: String?): TeamLineup? =
            rosters.firstOrNull { it.obj("team")?.str("id") == teamId }?.let { lineup(it) }
                ?.takeIf { it.starters.size >= 11 }

        var home = actual(homeId)
        var away = actual(awayId)

        // «أهم اللاعبين» من قائمتي الفريقين، بالتوازي مع التشكيلة المتوقعة
        val slug = root.obj("header")?.obj("league")?.str("slug")
        val reusedTop = previous?.takeIf { it.eventId == eventId }?.topPlayers
        val topJob = if (reusedTop == null && extras) async { runCatching { topPlayers(slug, homeId, awayId) }.getOrNull() } else null

        val form = root.arr("lastFiveGames")?.objects().orEmpty()
        fun formOf(teamId: String?) = form.firstOrNull { it.obj("team")?.str("id") == teamId }
            ?.arr("events")?.objects().orEmpty()

        // لا تشكيلة رسمية بعد: نأخذ تشكيلة كل فريق في آخر مباراة لعبها
        if (!played && (home == null || away == null)) {
            val reuse = previous?.takeIf { it.eventId == eventId }
            if (home == null) home = reuse?.home?.takeIf { it.isPredicted }
            if (away == null) away = reuse?.away?.takeIf { it.isPredicted }
            val h = if (home == null && extras) async { predicted(homeId, formOf(homeId), start, eventId) } else null
            val a = if (away == null && extras) async { predicted(awayId, formOf(awayId), start, eventId) } else null
            h?.await()?.let { home = it }
            a?.await()?.let { away = it }
        }

        val top = reusedTop ?: topJob?.await()

        MatchDetail(
            homeId = homeId,
            awayId = awayId,
            home = home,
            away = away,
            events = events(root, homeId),
            stats = stats(root, homeId, awayId),
            homeForm = formOf(homeId).mapNotNull { formGame(it, homeId) }.reversed(),
            awayForm = formOf(awayId).mapNotNull { formGame(it, awayId) }.reversed(),
            homeScore = if (played) homeSide?.str("score")?.toIntOrNull() else null,
            awayScore = if (played) awaySide?.str("score")?.toIntOrNull() else null,
            status = status,
            clock = competition?.obj("status")?.str("displayClock")
                ?.takeIf { status == MatchStatus.LIVE && it != "0'" },
            eventId = eventId,
            homeName = homeSide?.obj("team")?.str("displayName"),
            awayName = awaySide?.obj("team")?.str("displayName"),
            homeLogo = homeSide?.obj("team")?.let { logo(it) },
            awayLogo = awaySide?.obj("team")?.let { logo(it) },
            kickoff = start,
            competition = root.obj("header")?.obj("league")?.str("name"),
            info = info(root),
            headToHead = headToHead(root, homeId),
            standings = standings(root, homeId, awayId),
            leagueSlug = slug,
            venueId = root.obj("gameInfo")?.obj("venue")?.str("id"),
            topPlayers = top
        )
    }

    /**
     * «أهم اللاعبين» كما في 365: لكل فريق أبرز مهاجم بالأهداف، وأبرز لاعب وسط
     * بالأهداف والصناعة، وأبرز مدافع بالمشاركات، من أرقامه هذا الموسم.
     */
    private suspend fun topPlayers(slug: String?, homeId: String?, awayId: String?): TopPlayers? {
        slug ?: return null
        suspend fun team(id: String?): List<TopPlayer?> {
            id ?: return listOf(null, null, null)
            val root = ktJson.parseToJsonElement(
                Http.text("https://site.api.espn.com/apis/site/v2/sports/soccer/$slug/teams/$id/roster", maxAgeSeconds = 12 * 3600)
            ).jsonObject
            val all = root.arr("athletes")?.objects().orEmpty().mapNotNull { athlete ->
                val name = athlete.str("displayName") ?: return@mapNotNull null
                val stats = athlete.obj("statistics")?.obj("splits")?.arr("categories")?.objects().orEmpty()
                    .flatMap { it.arr("stats")?.objects().orEmpty() }
                    .associate { (it.str("name") ?: "") to it.str("value")?.toDoubleOrNull()?.toInt() }
                val position = athlete.obj("position")?.str("abbreviation").orEmpty()
                TopPlayer(
                    player = LineupPlayer(
                        id = athlete.str("id") ?: name,
                        name = name,
                        shortName = athlete.str("lastName")?.takeIf { it.length <= 14 } ?: athlete.str("shortName") ?: name,
                        number = athlete.str("jersey"),
                        position = position,
                        place = 0, subbedIn = false, subbedOut = false, goals = 0, ownGoals = 0, yellow = 0, red = 0
                    ),
                    goals = stats["totalGoals"],
                    assists = stats["goalAssists"],
                    appearances = stats["appearances"]
                )
            }
            fun best(letter: String, score: (TopPlayer) -> Int): TopPlayer? =
                all.filter { it.player.position.uppercase().startsWith(letter) }
                    .maxWithOrNull(compareBy<TopPlayer> { score(it) }.thenBy { it.appearances ?: 0 })
            return listOf(
                best("F") { (it.goals ?: 0) * 100 + (it.assists ?: 0) },
                best("M") { (it.goals ?: 0) + (it.assists ?: 0) },
                best("D") { it.appearances ?: 0 }
            )
        }
        return coroutineScope {
            val h = async { runCatching { team(homeId) }.getOrNull() }
            val a = async { runCatching { team(awayId) }.getOrNull() }
            val home = h.await() ?: return@coroutineScope null
            val away = a.await() ?: return@coroutineScope null
            TopPlayers(home, away).takeIf { (home + away).any { it != null } }
        }
    }

    // ————— مباريات لا يحملها ESPN: السوبر ويلو ومصر والإمارات وقطر —————
    //
    // كانت صفحتها «غير متوفرة» كلها. الآن تُبنى من أكثر من مصدر: المباراة نفسها
    // في ESPN إن كانت فيه برقم آخر؛ وإلا الفريقان في ESPN بالاسم، فمنهما آخر
    // النتائج والمواجهات والتشكيلة المتوقعة (آخر مباراة) وأهم اللاعبين والترتيب؛
    // والتشكيلة الرسمية من API-Football قبل المباراة لمن عنده مفتاح أو وسيط.

    /** رقم المباراة نفسها في ESPN إن كانت فيه برقم آخر. */
    suspend fun espnTwin(match: Match): String? {
        val day = match.kickoff ?: return null
        val list = try {
            EspnProvider().matches(day)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            return null
        }
        return list.firstOrNull { it.id.startsWith("espn-") && ExtraMatches.sameFixture(it, match) }?.let { espnId(it) }
    }

    private class EspnTeam(val id: String, val name: String, val logo: String?)

    /** دوريات نبحث فيها عن الفريقين بالاسم: روشن أولاً ثم الخمسة الكبرى. */
    private val TEAM_LEAGUES = listOf("ksa.1", "eng.1", "esp.1", "ita.1", "ger.1", "fra.1")

    private suspend fun espnTeams(slug: String): Map<String, EspnTeam> = try {
        val root = ktJson.parseToJsonElement(
            Http.text("https://site.api.espn.com/apis/site/v2/sports/soccer/$slug/teams", maxAgeSeconds = 86_400)
        ).jsonObject
        root.arr("sports")?.firstObj()?.arr("leagues")?.firstObj()?.arr("teams")?.objects().orEmpty()
            .flatMap { item ->
                val team = item.obj("team") ?: return@flatMap emptyList()
                val id = team.str("id") ?: return@flatMap emptyList()
                val found = EspnTeam(id, team.str("displayName") ?: id, logo(team))
                listOfNotNull(team.str("displayName"), team.str("shortDisplayName"), team.str("name"))
                    .map { ExtraMatches.key(it) to found }
            }.toMap()
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        emptyMap()
    }

    /**
     * الفريقان في ESPN بالاسم، ورمز الدوري الذي وُجدا فيه معاً. البحث في دوري
     * بلد البطولة فقط: «الأهلي» المصري غير «الأهلي» السعودي، والاسم العربي واحد.
     */
    private suspend fun findTeams(match: Match): Triple<String, EspnTeam, EspnTeam>? {
        val competition = match.competition.lowercase()
        val slugs = when {
            listOf("egypt", "uae", "emirat", "qatar", "kuwait", "bahrain", "oman", "jordan", "morocc", "algeria", "tunisia", "iraq")
                .any { competition.contains(it) } -> return null
            competition.contains("saudi") -> listOf("ksa.1")
            else -> TEAM_LEAGUES
        }
        val home = ExtraMatches.key(match.homeName)
        val away = ExtraMatches.key(match.awayName)
        for (slug in slugs) {
            val teams = espnTeams(slug)
            val h = teams[home] ?: continue
            val a = teams[away] ?: continue
            if (h.id != a.id) return Triple(slug, h, a)
        }
        return null
    }

    /** مباراة منتهية من جدول فريق في ESPN. */
    private class Played(
        val id: String,
        val date: Date?,
        val league: String?,
        val homeId: String,
        val awayId: String,
        val homeName: String,
        val awayName: String,
        val homeLogo: String?,
        val awayLogo: String?,
        val homeScore: Int?,
        val awayScore: Int?
    )

    /** مباريات الفريق المنتهية: هذا الموسم والذي قبله، الأحدث أولاً. */
    private suspend fun played(teamId: String): List<Played> {
        val base = "https://site.api.espn.com/apis/site/v2/sports/soccer/all/teams/$teamId/schedule"
        fun parse(body: String): Pair<Int?, List<Played>> {
            val root = ktJson.parseToJsonElement(body).jsonObject
            val year = root.obj("season")?.str("year")?.toIntOrNull()
            val games = root.arr("events")?.objects().orEmpty().mapNotNull { event ->
                val competition = event.arr("competitions")?.firstObj() ?: return@mapNotNull null
                val type = competition.obj("status")?.obj("type")
                if (type?.str("state") != "post" || type?.bool("completed") == false) return@mapNotNull null
                val sides = competition.arr("competitors")?.objects().orEmpty()
                val home = sides.firstOrNull { it.str("homeAway") == "home" } ?: return@mapNotNull null
                val away = sides.firstOrNull { it.str("homeAway") == "away" } ?: return@mapNotNull null
                fun score(side: JsonObject) = ((side["score"] as? JsonObject)?.str("displayValue") ?: side.str("score"))
                    ?.toDoubleOrNull()?.toInt()
                Played(
                    id = event.str("id") ?: return@mapNotNull null,
                    date = espnDate(event.str("date")),
                    league = event.obj("league")?.let { it.str("name") ?: it.str("abbreviation") },
                    homeId = home.str("id") ?: return@mapNotNull null,
                    awayId = away.str("id") ?: return@mapNotNull null,
                    homeName = home.obj("team")?.str("displayName").orEmpty(),
                    awayName = away.obj("team")?.str("displayName").orEmpty(),
                    homeLogo = home.obj("team")?.let { logo(it) },
                    awayLogo = away.obj("team")?.let { logo(it) },
                    homeScore = score(home),
                    awayScore = score(away)
                )
            }
            return year to games
        }
        return try {
            val (year, now) = parse(Http.text(base, maxAgeSeconds = 3 * 3600))
            val before = year?.let { runCatching { parse(Http.text("$base?season=${it - 1}", maxAgeSeconds = 24 * 3600)).second }.getOrNull() }
            (now + before.orEmpty()).distinctBy { it.id }.sortedByDescending { it.date?.time ?: 0L }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun recentForm(games: List<Played>, teamId: String): List<FormGame> = games.take(5).mapNotNull { game ->
        val atHome = game.homeId == teamId
        val ours = (if (atHome) game.homeScore else game.awayScore) ?: return@mapNotNull null
        val theirs = (if (atHome) game.awayScore else game.homeScore) ?: return@mapNotNull null
        FormGame(
            result = when { ours > theirs -> "W"; ours < theirs -> "L"; else -> "D" },
            opponent = if (atHome) game.awayName else game.homeName,
            opponentLogo = if (atHome) game.awayLogo else game.homeLogo,
            score = "$ours - $theirs",
            date = game.date,
            competition = game.league
        )
    }.reversed()

    private fun meetings(games: List<Played>, homeId: String, awayId: String): HeadToHead? {
        val pair = setOf(homeId, awayId)
        val list = games.filter { setOf(it.homeId, it.awayId) == pair }.distinctBy { it.id }.take(10)
        if (list.isEmpty()) return null
        var wins = 0
        var draws = 0
        var losses = 0
        for (game in list) {
            val ours = (if (game.homeId == homeId) game.homeScore else game.awayScore) ?: continue
            val theirs = (if (game.homeId == homeId) game.awayScore else game.homeScore) ?: continue
            when {
                ours > theirs -> wins++
                ours < theirs -> losses++
                else -> draws++
            }
        }
        return HeadToHead(wins, draws, losses, list.map {
            HeadToHeadGame(it.date, it.homeName, it.awayName, it.homeLogo, it.awayLogo, it.homeScore, it.awayScore)
        })
    }

    /** ترتيب الدوري من ESPN، المجموعة التي فيها أحد الفريقين. */
    private suspend fun leagueTable(slug: String, ids: Set<String>): List<StandingRow> = try {
        val root = ktJson.parseToJsonElement(
            Http.text("https://site.api.espn.com/apis/v2/sports/soccer/$slug/standings", maxAgeSeconds = 3600)
        ).jsonObject
        val groups = root.arr("children")?.objects().orEmpty()
        fun entries(group: JsonObject) = group.obj("standings")?.arr("entries")?.objects().orEmpty()
        val group = groups.firstOrNull { g -> entries(g).any { ids.contains(it.obj("team")?.str("id") ?: "") } } ?: groups.firstOrNull()
        entries(group ?: JsonObject(emptyMap())).mapNotNull { entry ->
            val team = entry.obj("team") ?: return@mapNotNull null
            val id = team.str("id") ?: return@mapNotNull null
            val stats = entry.arr("stats")?.objects().orEmpty()
                .associate { (it.str("name") ?: "") to (it.str("displayValue") ?: it.str("value") ?: "") }
            StandingRow(
                teamId = id,
                name = team.str("displayName").orEmpty(),
                logo = logo(team),
                rank = stats["rank"]?.toDoubleOrNull()?.toInt() ?: 0,
                played = stats["gamesPlayed"]?.toDoubleOrNull()?.toInt() ?: 0,
                goalDiff = stats["pointDifferential"].orEmpty(),
                points = stats["points"]?.toDoubleOrNull()?.toInt() ?: 0
            )
        }.sortedBy { if (it.rank > 0) it.rank else Int.MAX_VALUE }
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        emptyList()
    }

    /**
     * التشكيلة الرسمية التي نشرها سير عمل lineups.yml (API-Football بمفتاح المستودع)،
     * لكل المستخدمين بلا مفتاح. تُقرأ من قبل المباراة بتسعين دقيقة فقط.
     */
    private suspend fun publishedLineups(match: Match): List<JsonObject>? {
        val kickoff = match.kickoff ?: return null
        val started = match.status == MatchStatus.LIVE || match.status == MatchStatus.FINISHED
        if (!started && kickoff.time - System.currentTimeMillis() > 90 * 60_000L) return null
        return try {
            val root = ktJson.parseToJsonElement(
                Http.text(com.koratime.core.LiveData.published("lineups.json"), maxAgeSeconds = 60)
            ).jsonObject
            // نفس الموعد (±٣ ساعات) وفريق واحد على الأقل بنفس الاسم يكفي: لا يلعب فريق
            // مباراتين في ثلاث ساعات، وتهجئة المصدر تختلف («Al-Ahli Jeddah» و«Al-Ahli»)
            val competition = match.competition.lowercase()
            val country = when {
                competition.contains("saudi") -> "Saudi-Arabia"
                competition.contains("egypt") -> "Egypt"
                competition.contains("uae") || competition.contains("emirat") || competition.contains("adnoc") -> "United-Arab-Emirates"
                competition.contains("qatar") -> "Qatar"
                else -> null
            }
            root.obj("fixtures")?.values?.mapNotNull { it as? JsonObject }?.firstOrNull { fixture ->
                // «الأهلي» المصري و«الأهلي» السعودي قد يلعبان في الساعة نفسها
                if (country != null && fixture.str("country") != null && fixture.str("country") != country) return@firstOrNull false
                val at = fixture.str("kickoff")?.toLongOrNull() ?: return@firstOrNull false
                val home = fixture.str("home").orEmpty()
                val away = fixture.str("away").orEmpty()
                kotlin.math.abs(at * 1000 - kickoff.time) <= 3L * 3_600_000 &&
                    listOf(home, away).any { sameTeam(it, match.homeName) || sameTeam(it, match.awayName) }
            }?.arr("lineups")?.objects()?.takeIf { it.size >= 2 }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
    }

    /**
     * التشكيلة الرسمية من API-Football بمفتاح المستخدم أو الوسيط، من قبل المباراة
     * بثمانين دقيقة فقط، ومخزّنة خمس دقائق، فلا تستنزف حصّة الخطة.
     */
    private suspend fun keyLineups(match: Match, apiKey: String): List<JsonObject>? {
        val key = apiKey.trim()
        val proxy = com.koratime.core.AppConfig.cachedProxyBase
        if (key.isEmpty() && proxy == null) return null
        val kickoff = match.kickoff ?: return null
        val started = match.status == MatchStatus.LIVE || match.status == MatchStatus.FINISHED
        if (!started && kickoff.time - System.currentTimeMillis() > 80 * 60_000L) return null
        return try {
            val fixture = match.id.takeIf { id -> id.isNotEmpty() && id.all(Char::isDigit) }
                ?: ApiFootballProvider(key, proxy).matches(kickoff).firstOrNull { ExtraMatches.sameFixture(it, match) }?.id
                ?: return null
            val url = if (proxy != null) "$proxy/fixtures/lineups?fixture=$fixture"
            else "https://v3.football.api-sports.io/fixtures/lineups?fixture=$fixture"
            val body = Http.text(
                url,
                headers = if (proxy != null) emptyMap() else mapOf("x-apisports-key" to key),
                maxAgeSeconds = if (match.status == MatchStatus.FINISHED) 6 * 3600 else 300
            )
            ktJson.parseToJsonElement(body).jsonObject.arr("response")?.objects()?.takeIf { it.size >= 2 }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
    }

    private val NOISE = setOf("fc", "sc", "sfc", "afc", "club", "saudi", "jeddah", "riyadh", "dammam", "cairo", "doha")

    /** الفريق نفسه بتهجئتين: القاموس العربي، أو الاسم بلا «FC» والمدينة، أو أحدهما بداية الآخر. */
    private fun sameTeam(a: String, b: String): Boolean {
        if (a.isBlank() || b.isBlank()) return false
        if (ExtraMatches.key(a) == ExtraMatches.key(b)) return true
        fun plain(name: String) = name.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .split(' ').filter { it.isNotBlank() && it !in NOISE }.joinToString(" ")
        val x = plain(a)
        val y = plain(b)
        return x.isNotEmpty() && y.isNotEmpty() && (x == y || x.startsWith("$y ") || y.startsWith("$x "))
    }

    /**
     * تشكيلتا مباراة بصيغة API-Football، المضيف أولاً. أعمدة الخطة عندهم من يسار
     * الفريق إلى يمينه، والملعب عندنا يُرسم من يمينه، فيُعكس العمود.
     */
    private suspend fun apiLineups(
        teams: List<JsonObject>,
        match: Match,
        slug: String?,
        homeId: String,
        awayId: String
    ): Pair<TeamLineup, TeamLineup>? {
        if (teams.size < 2) return null
        fun players(list: JsonArray?) = list?.objects().orEmpty().mapIndexedNotNull { index, entry ->
            val player = entry.obj("player") ?: return@mapIndexedNotNull null
            val name = player.str("name") ?: return@mapIndexedNotNull null
            val grid = player.str("grid")?.split(':')?.mapNotNull { it.toIntOrNull() }
            LineupPlayer(
                id = "af" + (player.str("id") ?: name),
                name = name,
                shortName = name.substringAfterLast(' ').takeIf { it.length in 2..14 } ?: name,
                number = player.str("number"),
                position = when (player.str("pos")?.uppercase()) {
                    "G" -> "G"
                    "D" -> "CD"
                    "M" -> "CM"
                    "F" -> "F"
                    else -> ""
                },
                place = if (grid != null && grid.size == 2) grid[0] * 20 + (20 - grid[1]) else 200 + index,
                subbedIn = false, subbedOut = false, goals = 0, ownGoals = 0, yellow = 0, red = 0
            )
        }
        suspend fun convert(item: JsonObject, teamId: String): TeamLineup? {
            val starters = players(item.arr("startXI")).sortedBy { it.place }
            if (starters.size < 11) return null
            val lineup = TeamLineup(
                teamId = teamId,
                formation = item.str("formation"),
                starters = starters,
                subs = players(item.arr("substitutes")),
                color = item.obj("team")?.obj("colors")?.obj("player")?.str("primary")?.removePrefix("#")
            )
            return withEspnIds(lineup, slug)
        }
        // المصدر يذكر المضيف أولاً، إلا إن طابق اسم الأول ضيفنا (نهائي في ملعب محايد)
        val firstName = teams[0].obj("team")?.str("name").orEmpty()
        val firstIsHome = sameTeam(firstName, match.homeName) || !sameTeam(firstName, match.awayName)
        val home = if (firstIsHome) teams[0] else teams[1]
        val away = if (firstIsHome) teams[1] else teams[0]
        val h = convert(home, homeId) ?: return null
        val a = convert(away, awayId) ?: return null
        return h to a
    }

    /**
     * لاعبو API-Football بأرقامهم في ESPN (بالقميص واسم العائلة من قائمة الفريق)،
     * فتظهر صورهم وأسماؤهم العربية كبقية التشكيلات.
     */
    private suspend fun withEspnIds(lineup: TeamLineup, slug: String?): TeamLineup {
        slug ?: return lineup
        if (lineup.teamId.toLongOrNull() == null) return lineup
        val athletes = try {
            ktJson.parseToJsonElement(
                Http.text("https://site.api.espn.com/apis/site/v2/sports/soccer/$slug/teams/${lineup.teamId}/roster", maxAgeSeconds = 12 * 3600)
            ).jsonObject.arr("athletes")?.objects().orEmpty()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            return lineup
        }
        fun fold(text: String) = java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "").lowercase().replace(Regex("[^a-z0-9]+"), " ").trim()
        // بالاسم الأخير لا بأي كلمة: «محمد» و«عبدالله» في أكثر من لاعب بالفريق نفسه
        fun match(player: LineupPlayer): JsonObject? {
            val last = fold(player.name).split(' ').lastOrNull()?.takeIf { it.length >= 3 } ?: return null
            val named = athletes.filter { athlete -> last in fold(athlete.str("displayName").orEmpty()).split(' ') }
            return named.firstOrNull { it.str("jersey") == player.number }
                ?: named.singleOrNull()
        }
        fun swap(player: LineupPlayer): LineupPlayer {
            val athlete = match(player) ?: return player
            val name = athlete.str("displayName") ?: return player
            return player.copy(
                id = athlete.str("id") ?: player.id,
                name = name,
                shortName = athlete.str("lastName")?.takeIf { it.length <= 14 } ?: athlete.str("shortName") ?: name
            )
        }
        return lineup.copy(starters = lineup.starters.map(::swap), subs = lineup.subs.map(::swap))
    }

    /**
     * صفحة مباراة لا يحملها ESPN: ما يُعرف من الجدول نفسه (الموعد والملعب والبطولة)
     * وما يُجمع للفريقين من ESPN، والتشكيلة الرسمية من API-Football حين تُعلن.
     */
    suspend fun loadFallback(match: Match, previous: MatchDetail?, apiKey: String): MatchDetail =
        withContext(Dispatchers.Default) {
            coroutineScope {
                val found = findTeams(match)
                val slug = found?.first
                val homeTeam = found?.second
                val awayTeam = found?.third
                val homeId = homeTeam?.id ?: "home"
                val awayId = awayTeam?.id ?: "away"
                val kickoff = match.kickoff

                // الرسمية: ملف التشكيلات المنشور لكل المستخدمين، ثم مفتاح المستخدم إن وضعه
                val official = async {
                    (publishedLineups(match) ?: keyLineups(match, apiKey))?.let { apiLineups(it, match, slug, homeId, awayId) }
                }
                val homeGames = async { homeTeam?.let { played(it.id) }.orEmpty() }
                val awayGames = async { awayTeam?.let { played(it.id) }.orEmpty() }
                val cup = match.competition.contains("Cup", ignoreCase = true) || match.competition.contains("كأس")
                val table = async { if (slug != null && !cup) leagueTable(slug, setOf(homeId, awayId)) else emptyList() }
                val top = previous?.topPlayers
                    ?: async { if (slug != null) runCatching { topPlayers(slug, homeTeam?.id, awayTeam?.id) }.getOrNull() else null }.await()

                fun before(games: List<Played>) = games.filter { kickoff == null || it.date == null || it.date.before(kickoff) }
                val hGames = before(homeGames.await())
                val aGames = before(awayGames.await())

                // الرسمية إن أُعلنت؛ وإلا آخر تشكيلة لعب بها كل فريق
                val lineups = official.await() ?: previous?.let { p ->
                    if (p.home?.isPredicted == false && p.away?.isPredicted == false) p.home to p.away else null
                }
                suspend fun guess(team: EspnTeam?, games: List<Played>, reuse: TeamLineup?): TeamLineup? {
                    if (reuse?.isPredicted == true) return reuse
                    team ?: return null
                    val last = games.firstOrNull() ?: return null
                    val opponent = if (last.homeId == team.id) last.awayName else last.homeName
                    return lineupOf(last.id, team.id, opponent, last.date)
                }
                // بعد صافرة البداية لا «متوقعة»: تشكيلة آخر مباراة ليست تشكيلة هذه، وعرضها
                // كأنها هي خطأ (النصر في نهائي السوبر لعب بعوض أمان لا بالشراري). المصدر
                // قد لا يكتب النتيجة فتبقى الحالة «لم تبدأ»، فالموعد هو الحكم.
                val started = match.status == MatchStatus.LIVE || match.status == MatchStatus.FINISHED ||
                    (kickoff != null && System.currentTimeMillis() >= kickoff.time)
                val home = lineups?.first ?: if (started) null else guess(homeTeam, hGames, previous?.home)
                val away = lineups?.second ?: if (started) null else guess(awayTeam, aGames, previous?.away)

                MatchDetail(
                    homeId = homeId,
                    awayId = awayId,
                    home = home,
                    away = away,
                    events = emptyList(),
                    stats = emptyList(),
                    homeForm = homeTeam?.let { recentForm(hGames, it.id) }.orEmpty(),
                    awayForm = awayTeam?.let { recentForm(aGames, it.id) }.orEmpty(),
                    homeScore = match.homeScore,
                    awayScore = match.awayScore,
                    status = match.status,
                    clock = match.progress,
                    eventId = match.id,
                    homeName = match.homeName,
                    awayName = match.awayName,
                    homeLogo = match.homeBadge ?: homeTeam?.logo,
                    awayLogo = match.awayBadge ?: awayTeam?.logo,
                    kickoff = kickoff,
                    competition = match.competition,
                    info = match.venue?.let { MatchInfo(venue = it, city = null, attendance = null, referee = null) },
                    headToHead = if (homeTeam != null && awayTeam != null) meetings(hGames + aGames, homeTeam.id, awayTeam.id) else null,
                    standings = table.await(),
                    // قناة الدوري ليست بالضرورة قناة الكأس
                    leagueSlug = slug.takeIf { !cup },
                    venueId = null,
                    topPlayers = top
                )
            }
        }

    private fun info(root: JsonObject): MatchInfo? {
        val game = root.obj("gameInfo") ?: return null
        val venue = game.obj("venue")
        val name = venue?.str("fullName")
        // المصدر يكتب أحياناً اسم ملعب في خانة المدينة
        val city = venue?.obj("address")?.str("city")?.takeIf { city ->
            !city.contains("Stadium", ignoreCase = true) && name?.contains(city, ignoreCase = true) != true
        }
        val attendance = game.str("attendance")?.toDoubleOrNull()?.toInt()?.takeIf { it > 0 }
        val referee = game.arr("officials")?.objects()?.firstOrNull()?.let { it.str("displayName") ?: it.str("fullName") }
        if (name == null && attendance == null && referee == null) return null
        return MatchInfo(venue = name, city = city, attendance = attendance, referee = referee)
    }

    /** آخر المواجهات بين الفريقين، الأحدث أولاً، وحصيلتها من جهة المضيف. */
    private fun headToHead(root: JsonObject, homeId: String?): HeadToHead? {
        val series = root.arr("seasonseries")?.objects()?.firstOrNull { it.str("type") == "head-to-head" }
            ?: root.arr("seasonseries")?.firstObj() ?: return null
        val games = series.arr("events")?.objects().orEmpty().mapNotNull { event ->
            val sides = event.arr("competitors")?.objects().orEmpty()
            val home = sides.firstOrNull { it.str("homeAway") == "home" } ?: return@mapNotNull null
            val away = sides.firstOrNull { it.str("homeAway") == "away" } ?: return@mapNotNull null
            val done = event.obj("statusType")?.bool("completed") == true || event.str("status") == "post"
            Triple(event, home, away).takeIf { done }
        }.map { (event, home, away) ->
            HeadToHeadGame(
                date = espnDate(event.str("date")),
                homeName = home.obj("team")?.str("displayName").orEmpty(),
                awayName = away.obj("team")?.str("displayName").orEmpty(),
                homeLogo = home.obj("team")?.let { logo(it) },
                awayLogo = away.obj("team")?.let { logo(it) },
                homeScore = home.str("score")?.toIntOrNull(),
                awayScore = away.str("score")?.toIntOrNull()
            ) to (home.obj("team")?.str("id") == homeId)
        }.sortedByDescending { it.first.date?.time ?: 0L }
        if (games.isEmpty()) return null

        var wins = 0
        var draws = 0
        var losses = 0
        for ((game, ourHomeAtHome) in games) {
            val ours = (if (ourHomeAtHome) game.homeScore else game.awayScore) ?: continue
            val theirs = (if (ourHomeAtHome) game.awayScore else game.homeScore) ?: continue
            when {
                ours > theirs -> wins++
                ours < theirs -> losses++
                else -> draws++
            }
        }
        return HeadToHead(homeWins = wins, draws = draws, awayWins = losses, games = games.map { it.first })
    }

    /** ترتيب المجموعة التي فيها أحد الفريقين، أو أول مجموعة. */
    private fun standings(root: JsonObject, homeId: String?, awayId: String?): List<StandingRow> {
        val groups = root.obj("standings")?.arr("groups")?.objects().orEmpty()
        fun entries(group: JsonObject) = group.obj("standings")?.arr("entries")?.objects().orEmpty()
        val group = groups.firstOrNull { group -> entries(group).any { it.str("id") == homeId || it.str("id") == awayId } }
            ?: groups.firstOrNull() ?: return emptyList()
        return entries(group).mapNotNull { entry ->
            val id = entry.str("id") ?: return@mapNotNull null
            val stats = entry.arr("stats")?.objects().orEmpty()
                .associate { (it.str("name") ?: "") to (it.str("displayValue") ?: it.str("value") ?: "") }
            StandingRow(
                teamId = id,
                name = entry.str("team").orEmpty(),
                logo = (entry["logo"] as? JsonArray)?.firstObj()?.str("href") ?: entry.str("logo"),
                rank = stats["rank"]?.toDoubleOrNull()?.toInt() ?: 0,
                played = stats["gamesPlayed"]?.toDoubleOrNull()?.toInt() ?: 0,
                goalDiff = stats["pointDifferential"].orEmpty(),
                points = stats["points"]?.toDoubleOrNull()?.toInt() ?: 0
            )
        }.sortedBy { if (it.rank > 0) it.rank else Int.MAX_VALUE }
    }

    private fun logo(team: JsonObject): String? =
        team.str("logo") ?: team.arr("logos")?.firstObj()?.str("href")

    /** تشكيلة الفريق في آخر مباراة لعبها قبل هذه، أو null إن لم تتوفر. */
    private suspend fun predicted(teamId: String?, games: List<JsonObject>, kickoff: Date?, eventId: String): TeamLineup? {
        teamId ?: return null
        val last = games
            .filter { it.str("id") != eventId }
            .map { it to espnDate(it.str("gameDate")) }
            .filter { (_, date) -> date != null && (kickoff == null || date.before(kickoff)) }
            .maxByOrNull { (_, date) -> date!!.time }
            ?: return null
        val (game, date) = last
        val id = game.str("id") ?: return null
        return lineupOf(id, teamId, game.obj("opponent")?.str("displayName").orEmpty(), date)
    }

    /** تشكيلة الفريق في مباراة سابقة بعينها، بلا أهدافها وبطاقاتها: «متوقعة». */
    private suspend fun lineupOf(id: String, teamId: String, opponent: String, date: Date?): TeamLineup? {
        return try {
            val root = ktJson.parseToJsonElement(Http.text(SUMMARY + id, maxAgeSeconds = 6 * 3600)).jsonObject
            val roster = root.arr("rosters")?.objects()?.firstOrNull { it.obj("team")?.str("id") == teamId }
                ?: return null
            lineup(roster)?.takeIf { it.starters.size >= 11 }?.let { found ->
                // في المتوقعة لا معنى لأهداف وبطاقات وتبديلات المباراة السابقة
                fun clean(list: List<LineupPlayer>) = list.map {
                    it.copy(subbedIn = false, subbedOut = false, goals = 0, ownGoals = 0, yellow = 0, red = 0)
                }
                found.copy(starters = clean(found.starters), subs = clean(found.subs), predictedFrom = opponent to date)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        }
    }

    private fun lineup(roster: JsonObject): TeamLineup? {
        val teamId = roster.obj("team")?.str("id") ?: return null
        val players = roster.arr("roster")?.objects().orEmpty().mapNotNull { entry ->
            val athlete = entry.obj("athlete") ?: return@mapNotNull null
            val stats = entry.arr("stats")?.objects().orEmpty()
                .associate { (it.str("name") ?: "") to (it.str("value")?.toDoubleOrNull()?.toInt() ?: 0) }
            val name = athlete.str("displayName") ?: return@mapNotNull null
            (entry.bool("starter") == true) to LineupPlayer(
                id = athlete.str("id") ?: name,
                name = name,
                shortName = athlete.str("lastName")?.takeIf { it.length <= 14 }
                    ?: athlete.str("shortName") ?: name,
                number = entry.str("jersey"),
                position = entry.obj("position")?.str("abbreviation").orEmpty(),
                place = entry.str("formationPlace")?.toIntOrNull() ?: 0,
                subbedIn = entry.bool("subbedIn") == true,
                subbedOut = entry.bool("subbedOut") == true,
                goals = stats["totalGoals"] ?: 0,
                ownGoals = stats["ownGoals"] ?: 0,
                yellow = stats["yellowCards"] ?: 0,
                red = stats["redCards"] ?: 0
            )
        }
        return TeamLineup(
            teamId = teamId,
            formation = roster.str("formation"),
            starters = players.filter { it.first }.map { it.second }.sortedBy { it.place },
            subs = players.filterNot { it.first }.map { it.second }
                .sortedWith(compareByDescending<LineupPlayer> { it.subbedIn }.thenBy { it.number?.toIntOrNull() ?: 99 }),
            color = roster.obj("team")?.str("color")
        )
    }

    private fun events(root: JsonObject, homeId: String?): List<MatchEvent> =
        root.arr("keyEvents")?.objects().orEmpty().mapNotNull { event ->
            val type = event.obj("type")?.str("type").orEmpty().lowercase()
            val kind = when {
                type.contains("own-goal") || type.contains("own goal") -> EventKind.OWN_GOAL
                type.contains("penalty") && (type.contains("miss") || type.contains("saved")) -> EventKind.PENALTY_MISSED
                type.contains("penalty") && type.contains("scored") -> EventKind.PENALTY_GOAL
                type.startsWith("goal") -> EventKind.GOAL
                type.contains("yellow") && type.contains("red") -> EventKind.RED
                type.contains("red-card") || type == "red card" -> EventKind.RED
                type.contains("yellow") -> EventKind.YELLOW
                type.contains("substitution") -> EventKind.SUB
                else -> return@mapNotNull null
            }
            val people = event.arr("participants")?.objects().orEmpty()
                .mapNotNull { it.obj("athlete") }
                .mapNotNull { athlete -> athlete.str("displayName")?.let { athlete.str("id") to it } }
            val player = people.firstOrNull() ?: return@mapNotNull null
            MatchEvent(
                // علامة اتجاه لاتيني حولها: بدونها تظهر «'87» بدل «87'» في الواجهة العربية
                minute = event.obj("clock")?.str("displayValue")?.let { "\u200E$it\u200E" }.orEmpty(),
                kind = kind,
                isHome = event.obj("team")?.str("id") == homeId,
                player = player.second,
                other = people.getOrNull(1)?.second,
                playerId = player.first,
                otherId = people.getOrNull(1)?.first
            )
        }

    /** الإحصائيات المهمّة بترتيب ثابت؛ ما لم يرسله المصدر يُسقط. */
    private val statKeys = listOf(
        "possessionPct", "totalShots", "shotsOnTarget", "wonCorners",
        "foulsCommitted", "offsides", "saves", "yellowCards", "redCards"
    )

    private fun stats(root: JsonObject, homeId: String?, awayId: String?): List<StatLine> {
        val teams = root.obj("boxscore")?.arr("teams")?.objects().orEmpty()
        fun of(id: String?) = teams.firstOrNull { it.obj("team")?.str("id") == id }
            ?.arr("statistics")?.objects().orEmpty()
            ?.associate { (it.str("name") ?: "") to (it.str("displayValue") ?: "") }
        val home = of(homeId) ?: return emptyList()
        val away = of(awayId) ?: return emptyList()
        return statKeys.mapNotNull { key ->
            val h = home[key]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val a = away[key]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val hv = h.toDoubleOrNull() ?: return@mapNotNull null
            val av = a.toDoubleOrNull() ?: return@mapNotNull null
            if (key == "possessionPct") StatLine(key, "${hv.toInt()}%", "${av.toInt()}%", hv, av)
            else StatLine(key, h, a, hv, av)
        }
    }

    private fun formGame(game: JsonObject, teamId: String?): FormGame? {
        val result = game.str("gameResult") ?: return null
        val home = game.str("homeTeamScore")
        val away = game.str("awayTeamScore")
        val isHome = game.str("homeTeamId") == teamId
        val score = if (home != null && away != null) {
            if (isHome) "$home - $away" else "$away - $home"
        } else game.str("score").orEmpty()
        return FormGame(
            result = result.uppercase(),
            opponent = game.obj("opponent")?.str("displayName").orEmpty(),
            opponentLogo = game.obj("opponent")?.str("logo"),
            score = score,
            date = espnDate(game.str("gameDate")),
            competition = game.str("leagueName")
        )
    }

    /** "2026-12-17T14:45Z" بلا ثوانٍ، والمحلّل المشترك يريدها. */
    private fun espnDate(raw: String?): Date? = KTDate.parseUtc(
        raw?.let { if (Regex("T\\d\\d:\\d\\dZ$").containsMatchIn(it)) it.dropLast(1) + ":00Z" else it }
    )

    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
    private fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray
    private fun JsonArray.objects(): List<JsonObject> = mapNotNull { it as? JsonObject }
    private fun JsonArray.firstObj(): JsonObject? = firstOrNull() as? JsonObject

    private fun JsonObject.str(key: String): String? {
        val element = this[key] as? JsonPrimitive ?: return null
        if (element.content.equals("null", ignoreCase = true)) return null
        return element.content.trim().ifEmpty { null }
    }

    private fun JsonObject.bool(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.content?.toBooleanStrictOrNull()
}

/**
 * يوزّع لاعبي الأساس على خطوط الملعب: الحارس ثم الدفاع ثم الوسط ثم الهجوم.
 *
 * أعداد الخطوط من الخطة (4-2-3-1 مثلاً)، ومن يقف في أي خط من مركزه: كل مركز له
 * عمق، فيُرتَّب اللاعبون بالعمق ويُملأ كل خط بعدده. وداخل الخط من اليمين لليسار
 * بحسب جهة المركز. هكذا تعمل أي خطة دون جدول لكل خطة على حدة.
 */
object FormationLayout {

    private fun depth(position: String): Int {
        val p = position.uppercase()
        return when {
            p == "G" || p == "GK" -> 0
            p.startsWith("CD") || p == "CB" || p == "LB" || p == "RB" || p.endsWith("WB") || p.startsWith("SW") -> 1
            p.startsWith("DM") -> 2
            p.startsWith("CM") || p == "LM" || p == "RM" || p == "M" -> 3
            p.startsWith("AM") || p == "LW" || p == "RW" -> 4
            p.startsWith("F") || p.startsWith("CF") || p == "ST" || p == "LF" || p == "RF" || p == "S" -> 5
            else -> 3
        }
    }

    /**
     * موجب = يمين الفريق، سالب = يساره. الطرفي (ظهير، جناح: RB، LW...) أبعد من
     * القلب المائل (CD-R، CM-L...)، وإلا وقف الظهير داخل قلب الدفاع.
     */
    private fun side(position: String): Int {
        val p = position.uppercase()
        return when {
            p.endsWith("-R") -> 1
            p.endsWith("-L") -> -1
            p.startsWith("R") && p.length <= 3 -> 2
            p.startsWith("L") && p.length <= 3 -> -2
            else -> 0
        }
    }

    /** الخطوط من الحارس إلى الهجوم، وكل خط من يمين الفريق إلى يساره. */
    fun rows(lineup: TeamLineup): List<List<LineupPlayer>> {
        val starters = lineup.starters
        val counts = lineup.formation
            ?.split('-')?.mapNotNull { it.trim().toIntOrNull() }
            ?.takeIf { it.isNotEmpty() && it.sum() == starters.size - 1 }

        val ordered = starters.sortedWith(compareBy<LineupPlayer> { depth(it.position) }.thenBy { it.place })
        val keeper = ordered.firstOrNull() ?: return emptyList()
        val outfield = ordered.drop(1)

        val lines: List<List<LineupPlayer>> = if (counts != null) {
            var index = 0
            counts.map { count -> outfield.subList(index, index + count).also { index += count } }
        } else {
            // خطة غير معروفة: نجمّع بالعمق نفسه
            outfield.groupBy { depth(it.position) }.toSortedMap().values.toList()
        }
        return listOf(listOf(keeper)) + lines.map { line ->
            line.sortedWith(compareByDescending<LineupPlayer> { side(it.position) }.thenBy { it.place })
        }
    }
}

package com.koratime.matches

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.koratime.R
import com.koratime.core.AppConfig
import com.koratime.core.AppText
import com.koratime.core.ArabicNames
import com.koratime.core.Catalog
import com.koratime.core.FavoriteTeams
import com.koratime.core.Http
import com.koratime.core.KTDate
import com.koratime.core.MatchLeagueFilter
import com.koratime.core.Perf
import com.koratime.core.Settings
import com.koratime.core.ktJson
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

enum class MatchStatus { SCHEDULED, LIVE, FINISHED, POSTPONED, CANCELED;

    val label: String
        get() = when (this) {
            SCHEDULED -> AppText.get(R.string.status_scheduled)
            LIVE -> AppText.get(R.string.status_live)
            FINISHED -> AppText.get(R.string.status_finished)
            POSTPONED -> AppText.get(R.string.status_postponed)
            CANCELED -> AppText.get(R.string.status_canceled)
        }
}

data class Match(
    val id: String,
    val kickoff: Date?,
    val homeName: String,
    val awayName: String,
    val homeBadge: String?,
    val awayBadge: String?,
    val homeScore: Int?,
    val awayScore: Int?,
    val status: MatchStatus,
    val progress: String?,
    val competition: String,
    val competitionBadge: String?,
    val venue: String?,
    val round: String?
) {
    val isLive: Boolean get() = status == MatchStatus.LIVE
    val hasScore: Boolean get() = homeScore != null && awayScore != null

    fun homeTitle(arabic: Boolean) = ArabicNames.team(homeName, arabic)
    fun awayTitle(arabic: Boolean) = ArabicNames.team(awayName, arabic)
    fun competitionTitle(arabic: Boolean) = ArabicNames.league(competition, arabic)

    val centerCaption: String
        get() = when (status) {
            MatchStatus.LIVE -> progress?.takeIf { it.isNotBlank() }
                ?: AppText.get(R.string.status_live)
            MatchStatus.SCHEDULED -> kickoff?.let { KTDate.dayLabel(it) }
                ?: AppText.get(R.string.status_scheduled)
            else -> status.label
        }

    fun matches(query: String, arabic: Boolean): Boolean {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return true
        val haystack = listOf(
            homeName, awayName, competition,
            homeTitle(arabic), awayTitle(arabic), competitionTitle(arabic)
        ).joinToString(" ")
        return haystack.contains(trimmed, ignoreCase = true)
    }
}

/** يوم في قائمة «نتائجي»: مبارياته تحت بطولاتها، وأبرز مباراة إن كان اليوم. */
data class FeedDay(
    val day: Date,
    val count: Int,
    val featured: Match?,
    val sections: List<MatchSection>
)

data class MatchSection(
    val id: String,
    val title: String,
    val badge: String?,
    val matches: List<Match>
) {
    val liveCount: Int get() = matches.count { it.isLive }
}

/**
 * ترتيب البطولات: العربية والكبرى أولاً.
 *
 * كل بطولة باسمين لأن عنوان الدوري يصل عربياً أو إنجليزياً بحسب لغة
 * التطبيق وإعداد التعريب — ومطابقة العربية وحدها كانت تُسقط الترتيب
 * كلّه عند التبديل إلى الإنجليزية.
 */
/**
 * «نتائجي» ترجع للخلف بلا حدّ ما دام المستخدم يسحب للأعلى، وتقف عند بداية
 * الموسم: ٤٥ يوماً متتالية بلا مباريات له. والسقف سنة احتياطاً.
 */
private const val MAX_PAST_DAYS = 365
private const val SEASON_GAP_DAYS = 45
/** أيام سابقة تُضاف معاً كلما وصل المستخدم لأعلى «نتائجي». */
private const val PAST_BATCH = 7
/** «نتائجي» تبدأ بأسبوع قادم، وتزيد أسبوعاً كلما وصل المستخدم لآخر القائمة. */
private const val FUTURE_INITIAL = 7
private const val FUTURE_BATCH = 7
private const val MAX_FUTURE_DAYS = 120
/** ثلاثة أسابيع متتالية بلا مباريات للمستخدم: انتهى الجدول المعلن. */
private const val FUTURE_GAP_DAYS = 21
/** أيام تُجلب معاً في التحميل المسبق، فلا تزاحم ما يطلبه المستخدم الآن. */
private const val PREFETCH_PARALLEL = 3
/** كم يوماً تسبق التحضيرات ما تعرضه «نتائجي»: شهر للخلف وشهر للأمام. */
private const val PAST_AHEAD = 30
private const val FUTURE_AHEAD = 30
/** يوم قادم بعيد محفوظ على الجهاز يُعدّ حديثاً ست ساعات: مواعيده لا تتغيّر كل دقيقة. */
private const val FAR_FUTURE_FRESH_MS = 6L * 60 * 60 * 1000

object CompetitionPriority {
    private val ranked = listOf(
        "دوري روشن السعودي" to "Saudi Pro League",
        "دوري أبطال آسيا للنخبة" to "AFC Champions League Elite",
        "دوري أبطال آسيا" to "AFC Champions League",
        "كأس خادم الحرمين" to "King Cup",
        "كأس السوبر السعودي" to "Saudi Super Cup",
        "دوري يلو السعودي" to "Saudi First Division",
        "دوري أبطال أوروبا" to "UEFA Champions League",
        "الدوري الإنجليزي الممتاز" to "English Premier League",
        "الدوري الإسباني" to "Spanish La Liga",
        "الدوري الإيطالي" to "Italian Serie A",
        "الدوري الألماني" to "German Bundesliga",
        "الدوري الفرنسي" to "French Ligue 1",
        "الدوري الأوروبي" to "UEFA Europa League",
        "الدوري المصري الممتاز" to "Egyptian Premier League",
        "الدوري المغربي" to "Moroccan Botola Pro",
        "دوري نجوم قطر" to "Qatar Stars League",
        "دوري أدنوك للمحترفين" to "UAE Pro League",
        "الدوري التونسي" to "Tunisian Ligue Professionnelle 1",
        "دوري أبطال أفريقيا" to "CAF Champions League",
        "كأس العالم" to "World Cup",
        "كأس آسيا" to "AFC Asian Cup",
        "كأس أمم أفريقيا" to "Africa Cup of Nations"
    )

    val size: Int get() = ranked.size

    fun rank(title: String): Int {
        val needle = title.lowercase(Locale.US)
        ranked.forEachIndexed { position, (ar, en) ->
            if (title == ar || needle == en.lowercase(Locale.US)) return position
        }
        ranked.forEachIndexed { position, (ar, en) ->
            if (title.contains(ar) || needle.contains(en.lowercase(Locale.US))) return position
        }
        return ranked.size + 10
    }
}

/**
 * وزن المباراة لاختيار «أبرز المباريات»: أهمية البطولة + وزن الفريقين +
 * الديربي. كان الاختيار بالبطولة وحدها، فتتقدّم مباراة عادية في الدوري
 * المصري على ديربي الرجاء والوداد. الأسماء تُقارن بعد تعريبها، فتلتقط
 * تهجئات المصادر المختلفة.
 */
object MatchImportance {
    /** أسماء تتكرر خارج السعودية (الهلال السوداني…): تُحسب في البطولات السعودية والآسيوية فقط. */
    private val saudi = mapOf(
        "الهلال" to 35, "النصر" to 35, "الاتحاد" to 35, "الأهلي" to 35,
        "الشباب" to 15, "الاتفاق" to 15, "القادسية" to 15
    )
    private val saudiContext = listOf("السعودي", "روشن", "خادم الحرمين", "آسيا", "Saudi", "AFC", "King Cup")

    private val clubs = mapOf(
        "ريال مدريد" to 30, "برشلونة" to 30, "مانشستر سيتي" to 30, "ليفربول" to 30, "آرسنال" to 30,
        "مانشستر يونايتد" to 30, "بايرن ميونخ" to 30, "باريس سان جيرمان" to 30, "إنتر ميلان" to 30,
        "يوفنتوس" to 25, "ميلان" to 25, "تشيلسي" to 25,
        "الأهلي المصري" to 25, "الزمالك" to 25, "الرجاء" to 25, "الوداد" to 25, "الترجي" to 25,
        "السد" to 20, "العين" to 20,
        "أتلتيكو مدريد" to 15, "توتنهام" to 15, "بوروسيا دورتموند" to 15, "نابولي" to 15,
        "روما" to 15, "لاتسيو" to 10, "مارسيليا" to 15, "بيراميدز" to 15, "الدحيل" to 15, "شباب الأهلي" to 15
    )

    private val derbies = listOf(
        "الهلال" to "النصر", "الاتحاد" to "الأهلي", "الهلال" to "الاتحاد",
        "الأهلي المصري" to "الزمالك", "الرجاء" to "الوداد", "السد" to "الدحيل",
        "ريال مدريد" to "برشلونة", "ريال مدريد" to "أتلتيكو مدريد",
        "مانشستر يونايتد" to "مانشستر سيتي", "ليفربول" to "مانشستر يونايتد", "آرسنال" to "توتنهام",
        "إنتر ميلان" to "ميلان", "يوفنتوس" to "إنتر ميلان", "روما" to "لاتسيو",
        "بايرن ميونخ" to "بوروسيا دورتموند", "باريس سان جيرمان" to "مارسيليا"
    ).map { setOf(it.first, it.second) }

    /**
     * تستحق «أبرز المباريات»: في بطولة من قائمة الأهمية، أو فيها نادٍ كبير.
     * غيرها لا يظهر ولو كان وحده في اليوم: ظهر الدوري التايلندي لأن مباريات
     * اليوم المهمة انتهت فنقص وزنها تحته.
     */
    fun isNotable(match: Match): Boolean {
        if (CompetitionPriority.rank(match.competitionTitle(true)) < CompetitionPriority.size) return true
        val home = ArabicNames.team(match.homeName, enabled = true)
        val away = ArabicNames.team(match.awayName, enabled = true)
        return home in clubs || away in clubs
    }

    fun score(match: Match): Int {
        val title = match.competitionTitle(true)
        val rank = CompetitionPriority.rank(title)
        var score = (CompetitionPriority.size - rank).coerceAtLeast(0) * 2
        val inSaudi = saudiContext.any { title.contains(it, ignoreCase = true) || match.competition.contains(it, ignoreCase = true) }
        val home = ArabicNames.team(match.homeName, enabled = true)
        val away = ArabicNames.team(match.awayName, enabled = true)
        fun weight(name: String) = clubs[name] ?: (if (inSaudi) saudi[name] else null) ?: 0
        score += weight(home) + weight(away)
        val pair = setOf(home, away)
        if (pair in derbies && (inSaudi || pair.none { it in saudi })) score += 60
        // المنتهية والمؤجلة تتأخر، لكن ديربي انتهى يبقى أبرز من مباراة عادية قادمة
        if (match.status != MatchStatus.LIVE && match.status != MatchStatus.SCHEDULED) score -= 40
        return score
    }
}

/**
 * TheSportsDB — يعمل بلا تسجيل بمفتاح تجريبي مشترك.
 * نقرأ الحقول يدوياً لأن المصدر يرسل الأرقام تارة نصاً وتارة رقماً.
 */
class SportsDbProvider(private val apiKey: String) {

    val attribution: String get() = AppText.get(R.string.attribution_sportsdb)

    suspend fun matches(day: Date): List<Match> {
        val key = apiKey.trim().ifEmpty { "123" }
        val stamp = KTDate.apiDay.format(day)
        val url = "https://www.thesportsdb.com/api/v1/json/$key/eventsday.php?d=$stamp&s=Soccer"
        val isToday = KTDate.isSameDay(day, Date())

        val body = Http.text(url, maxAgeSeconds = if (isToday) 45 else 1800)
        val root = ktJson.parseToJsonElement(body).jsonObject
        val events = root["events"] ?: return emptyList()
        if (events is JsonPrimitive) return emptyList()

        return events.jsonArray.mapNotNull { convert(it.jsonObject) }
    }

    private fun JsonObject.str(key: String): String? {
        val element = this[key] ?: return null
        if (element !is JsonPrimitive) return null
        if (element.content.equals("null", ignoreCase = true)) return null
        return element.content.trim().ifEmpty { null }
    }

    private fun convert(event: JsonObject): Match? {
        val home = event.str("strHomeTeam") ?: return null
        val away = event.str("strAwayTeam") ?: return null
        if (event.str("strSport")?.equals("Soccer", ignoreCase = true) == false) return null

        val kickoff = KTDate.parseUtc(event.str("strTimestamp"))
            ?: KTDate.combine(event.str("dateEvent"), event.str("strTime"))
        val raw = event.str("strStatus")
        val status = resolveStatus(raw, event.str("strPostponed"), kickoff)

        return Match(
            id = event.str("idEvent") ?: "$home-$away-${event.str("dateEvent")}",
            kickoff = kickoff,
            homeName = home,
            awayName = away,
            homeBadge = SportsDbGate.small(event.str("strHomeTeamBadge")),
            awayBadge = SportsDbGate.small(event.str("strAwayTeamBadge")),
            homeScore = event.str("intHomeScore")?.toIntOrNull(),
            awayScore = event.str("intAwayScore")?.toIntOrNull(),
            status = status,
            progress = progressText(raw, status),
            competition = event.str("strLeague") ?: AppText.get(R.string.other_competitions),
            competitionBadge = SportsDbGate.small(event.str("strLeagueBadge")),
            venue = event.str("strVenue"),
            round = event.str("intRound")
        )
    }

    private fun resolveStatus(raw: String?, postponed: String?, kickoff: Date?): MatchStatus {
        if (postponed?.lowercase(Locale.US) == "yes") return MatchStatus.POSTPONED
        val code = raw.orEmpty().trim().uppercase(Locale.US)

        if (code in setOf("FT", "AET", "PEN", "MATCH FINISHED", "FINISHED", "ENDED")) {
            return MatchStatus.FINISHED
        }
        if (code.contains("POSTPON")) return MatchStatus.POSTPONED
        if (code.contains("CANCEL") || code.contains("ABANDON")) return MatchStatus.CANCELED
        if (code in setOf("1H", "2H", "HT", "ET", "BT", "P", "LIVE", "IN PLAY", "INPLAY")) {
            return MatchStatus.LIVE
        }
        code.takeWhile { it.isDigit() }.toIntOrNull()?.let { minute ->
            if (minute in 1..130) return MatchStatus.LIVE
        }

        val start = kickoff ?: return MatchStatus.SCHEDULED
        val elapsed = (System.currentTimeMillis() - start.time) / 1000.0
        return when {
            elapsed < 0 -> MatchStatus.SCHEDULED
            elapsed > 2.6 * 3600 -> MatchStatus.FINISHED
            else -> MatchStatus.LIVE
        }
    }

    private fun progressText(raw: String?, status: MatchStatus): String? {
        if (status != MatchStatus.LIVE) return null
        return when (val code = raw.orEmpty().trim().uppercase(Locale.US)) {
            "1H" -> AppText.get(R.string.half_first)
            "2H" -> AppText.get(R.string.half_second)
            "HT" -> AppText.get(R.string.half_time)
            "ET" -> AppText.get(R.string.extra_time)
            "PEN", "P" -> AppText.get(R.string.penalties)
            "" -> null
            else -> if (code.takeWhile { it.isDigit() }.toIntOrNull() != null) "$code′" else null
        }
    }
}

class MatchesViewModel(private val settings: Settings) : ViewModel() {

    var selectedDay by mutableStateOf(KTDate.startOfDay(Date()))
        private set
    var query by mutableStateOf("")
    /** حقل البحث ظاهر؟ زرّه في الشريط العلوي والحقل تحت «جميع النتائج/نتائجي». */
    var searchOpen by mutableStateOf(false)
    var liveOnly by mutableStateOf(false)
    var isLoading by mutableStateOf(false)
        private set
    var errorMessage by mutableStateOf<String?>(null)
        private set
    var lastUpdated by mutableStateOf<Date?>(null)
        private set
    /** التقويم مفتوح؟ زرّه في الشريط العلوي والنافذة في الجدول. */
    var calendarOpen by mutableStateOf(false)
    /** يزيد كلما وصل يوم جديد إلى «نتائجي» فتُعاد قراءتها. */
    private var feedVersion by mutableIntStateOf(0)
    var feedLoading by mutableStateOf(false)
        private set
    private var feedJob: Job? = null
    /** كم يوماً قبل اليوم في «نتائجي»: يبدأ بأمس ويزيد كلما وصل المستخدم لأعلى القائمة. */
    private var pastDays by mutableIntStateOf(1)
    var pastLoading by mutableStateOf(false)
        private set
    /** أيام متتالية بلا مباريات للمستخدم في أقدم ما حُمِّل. */
    private var emptyPastStreak = 0
    val canLoadPast: Boolean get() = pastDays < MAX_PAST_DAYS && emptyPastStreak < SEASON_GAP_DAYS
    private var pastJob: Job? = null
    /** دفعات الأيام السابقة الجارية: دفعتان معاً على الأكثر، فيوم بطيء لا يوقف ما بعده. */
    private var pastBatches = 0
    /** مدى القائمة الحالي، لتعيد الشاشة طلب المزيد حين يتغيّر. */
    val pastRange: Int get() = pastDays
    val futureRange: Int get() = futureDays
    private var futureBatches = 0
    /** كم يوماً بعد اليوم في «نتائجي». */
    private var futureDays by mutableIntStateOf(FUTURE_INITIAL)
    var futureLoading by mutableStateOf(false)
        private set
    private var emptyFutureStreak = 0
    val canLoadFuture: Boolean get() = futureDays < MAX_FUTURE_DAYS && emptyFutureStreak < FUTURE_GAP_DAYS
    private var futureJob: Job? = null

    private val cache = HashMap<String, List<Match>>()
    /** أيام جاءت من الحفظ على الجهاز: تُعرض فوراً لكنها تُجلب من جديد. */
    private val stale = HashSet<String>()
    private var saveJob: Job? = null

    init {
        // آخر ما حُفظ يظهر فور فتح التطبيق، ثم يُستبدل بالجديد من الشبكة
        viewModelScope.launch {
            val saved = withContext(Dispatchers.IO) { MatchesDiskCache.read() }
            var added = false
            for ((key, list) in saved) {
                if (!cache.containsKey(key)) {
                    cache[key] = list
                    // يوم مضى وانتهت كل مبارياته لا يتغيّر: يُحفظ بملفه ولا يُطلب ثانية
                    if (isFinalPast(key, list)) savePastDay(key, list) else stale += key
                    added = true
                }
            }
            if (added) feedVersion++
        }
    }

    /** اليوم محمَّل من الشبكة (لا من الحفظ القديم). */
    private fun fresh(key: String): Boolean = cache.containsKey(key) && key !in stale

    private fun put(key: String, list: List<Match>) {
        cache[key] = list
        stale -= key
        scheduleSave()
        if (isFinalPast(key, list) || key > nearLastKey()) savePastDay(key, list)
    }

    /** آخر يوم في الملف المشترك للأيام القريبة (أسبوع قادم). ما بعده يُحفظ يوماً يوماً. */
    private fun nearLastKey(): String = KTDate.apiDay.format(KTDate.adding(FUTURE_INITIAL, KTDate.startOfDay(Date())))

    private fun yesterdayKey(): String = KTDate.apiDay.format(KTDate.adding(-1, KTDate.startOfDay(Date())))

    /** يوم قبل أمس لا مباراة فيه لم تبدأ أو جارية. المفاتيح yyyy-MM-dd فتُقارن نصّاً. */
    private fun isFinalPast(key: String, list: List<Match>): Boolean =
        key < yesterdayKey() && list.none { it.status == MatchStatus.SCHEDULED || it.status == MatchStatus.LIVE }

    private fun savePastDay(key: String, list: List<Match>) {
        val oldest = KTDate.apiDay.format(KTDate.adding(-MatchesDiskCache.pastKeepDays, KTDate.startOfDay(Date())))
        viewModelScope.launch(Dispatchers.IO) { MatchesDiskCache.writeDay(key, list, oldest) }
    }

    /** طلبات الأيام الجارية: اليوم الواحد لا يُطلب مرتين معاً (التحميل المسبق ثم السحب). */
    private val pending = HashMap<String, Deferred<Unit>>()

    /**
     * يجهّز يوماً في الذاكرة: من الجهاز إن كان يوماً سابقاً محفوظاً (أجزاء من
     * الثانية)، وإلا من الشبكة. لا يرمي خطأً: يوم تعذّر يبقى ناقصاً.
     */
    private fun ensureDay(day: Date): Deferred<Unit> {
        val key = KTDate.apiDay.format(day)
        pending[key]?.takeIf { it.isActive }?.let { return it }
        val job = viewModelScope.async {
            if (fresh(key)) return@async
            if (!cache.containsKey(key)) {
                val (local, age) = withContext(Dispatchers.IO) {
                    MatchesDiskCache.readDay(key) to MatchesDiskCache.dayAgeMs(key)
                }
                if (local != null) {
                    cache[key] = local
                    dayArrived(key)
                    val recentFar = key > nearLastKey() && age != null && age < FAR_FUTURE_FRESH_MS
                    if (isFinalPast(key, local) || recentFar) {
                        stale -= key
                        return@async
                    }
                    // محفوظ من قبل ولم ينتهِ (يوم قادم): يظهر الآن ويُحدَّث من الشبكة
                    stale += key
                }
            }
            try {
                put(key, fetch(day))
                // اليوم يظهر لحظة وصوله، لا بعد وصول أسبوعه كله
                dayArrived(key)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // يوم تعذّر لا يوقف البقية
            }
        }
        pending[key] = job
        return job
    }

    /** يحفظ أمس إلى أسبوع قادم بعد ثانيتين من آخر تحديث (لا مع كل طلب). */
    private fun scheduleSave() {
        saveJob?.cancel()
        saveJob = viewModelScope.launch {
            delay(2_000)
            val today = KTDate.startOfDay(Date())
            val keep = (-1..7).map { KTDate.apiDay.format(KTDate.adding(it, today)) }.toSet()
            val snapshot = cache.filterKeys { it in keep && it !in stale }
            if (snapshot.isNotEmpty()) withContext(Dispatchers.IO) { MatchesDiskCache.write(snapshot) }
        }
    }
    private var loadJob: Job? = null
    private var loadToken = 0
    private var refreshJob: Job? = null

    /** شريط الأيام حول اليوم، أو حول تاريخ اختير من التقويم خارجه. */
    val days: List<Date>
        get() {
            val today = KTDate.startOfDay(Date())
            val around = (-4..10).map { KTDate.adding(it, today) }
            if (around.any { KTDate.isSameDay(it, selectedDay) }) return around
            return (-4..10).map { KTDate.adding(it, selectedDay) }
        }

    val attribution: String
        get() = if (settings.apiFootballKey.isNotBlank() || AppConfig.cachedProxyBase != null) {
            ApiFootballProvider(settings.apiFootballKey).attribution
        } else {
            EspnProvider().attribution
        }

    private val dayMatches: List<Match>
        get() {
            @Suppress("UNUSED_VARIABLE") val version = feedVersion // يعيد القراءة حين يصل يوم أو يُستعاد المحفوظ
            return withExtras(selectedDay, cache[KTDate.apiDay.format(selectedDay)].orEmpty())
        }

    /**
     * مباريات يوم من المصدر الأساسي، ومعها ما وصل من البطولات التي لا يغطيها
     * (السوبر السعودي ويلو والمصري والإماراتي والقطري) بلا تكرار.
     */
    private fun withExtras(day: Date, base: List<Match>): List<Match> = withExtras(base, ExtraMatches.forDay(day))

    private fun withExtras(base: List<Match>, extra: List<Match>): List<Match> {
        if (extra.isEmpty()) return base
        // مفاتيح الفريقين لمباريات اليوم تُحسب مرة: كانت تُحسب لكل زوج (مئات
        // المباريات × الإضافية × أربعة أسماء) مع كل إعادة رسم
        val pairs = base.groupBy { setOf(ExtraMatches.key(it.homeName), ExtraMatches.key(it.awayName)) }
        return base + extra.filter { candidate ->
            val same = pairs[setOf(ExtraMatches.key(candidate.homeName), ExtraMatches.key(candidate.awayName))]
            same == null || same.none { ExtraMatches.sameFixture(it, candidate) }
        }
    }

    val liveCount: Int get() = dayMatches.count { it.isLive }

    /**
     * رتبة الدوري ضمن ما اختاره المستخدم — الأصغر أولاً، ومن لم يُختر
     * يأخذ رتبة بعد الجميع. المطابقة بالاحتواء لأن المصدر يكتب الاسم
     * بصيغ متقاربة ("Saudi Pro League" و"Saudi Professional League").
     */
    private fun favoriteRank(title: String): Int {
        val chosen = settings.favoriteLeagues
        if (chosen.isEmpty()) return 0
        val needle = title.lowercase(Locale.US)
        chosen.forEachIndexed { position, id ->
            val league = Catalog.league(id) ?: return@forEachIndexed
            if (needle.contains(league.ar.lowercase(Locale.US)) ||
                needle.contains(league.en.lowercase(Locale.US)) ||
                league.ar == title
            ) {
                return position
            }
        }
        return chosen.size + 1
    }

    /** موضع البطولة بين دوريات فرق المستخدم: دوري فريقه يتصدّر. */
    private fun teamLeagueRank(title: String, favorites: FavoriteTeams): Int {
        if (favorites.isEmpty) return 0
        val needle = title.lowercase(Locale.US)
        favorites.leagues.forEachIndexed { position, league ->
            if (league.ar == title ||
                needle.contains(league.ar.lowercase(Locale.US)) ||
                needle.contains(league.en.lowercase(Locale.US))
            ) {
                return position
            }
        }
        return favorites.leagues.size + 1
    }

    /**
     * «جميع النتائج» بدل «نتائجي». من اختار فرقاً أو بطولات يبدأ بمبارياته
     * في الأيام القادمة، ومن لم يختر شيئاً يبدأ بكل مباريات اليوم.
     */
    var showAllLeagues by mutableStateOf(settings.matchLeagues.isEmpty() && settings.favoriteTeams.isEmpty())

    /** هل اختار المستخدم بطولات بعينها؟ لا شيء يعني كل البطولات. */
    val hasLeagueChoice: Boolean
        get() = settings.matchLeagues.isNotEmpty()

    /** لـ«مبارياتي» معنى: بطولات مختارة أو فرق مفضّلة. */
    val hasMine: Boolean
        get() = hasLeagueChoice || settings.favoriteTeams.isNotEmpty()

    /** هل الجدول يُظهر مباريات المستخدم فقط الآن؟ البحث يتجاوز الاختيار. */
    val isLeagueFiltered: Boolean
        get() = hasMine && !showAllLeagues && query.isBlank()

    /** مباريات اليوم التي أخفاها اختيار البطولات، لزرّ «اعرض الكل». */
    val hiddenCount: Int
        get() = if (!isLeagueFiltered) 0 else {
            val (shown, candidates) = filteredDay()
            candidates.size - shown.size
        }

    /**
     * مباريات اليوم بعد المباشر والبحث (candidates)، ثم بعد البطولات
     * المختارة (shown). مباراة فريق المستخدم تظهر دائماً ولو كانت في
     * بطولة لم يخترها: من يشجّع النصر يريد مباراته في آسيا.
     */
    /**
     * «كل النتائج» تقرأ اليوم المصفّى ثلاث مرات في كل رسم (الأقسام والعدد
     * والأبرز)، وكل مرة تصفية وترتيب لمئات المباريات على الخيط الرئيسي.
     * يُحسب مرة لكل قائمة يوم ومدخلات، ويُعاد حين يتغيّر أحدها فقط.
     */
    private class DayView(
        val base: List<Match>?,
        val extras: Int,
        val inputs: List<Any?>,
        val result: Pair<List<Match>, List<Match>>
    ) {
        var sections: List<MatchSection>? = null
        var featured: Match? = null
        var featuredDone = false
    }
    private var dayView: DayView? = null

    private fun currentDayView(): DayView {
        @Suppress("UNUSED_VARIABLE") val version = feedVersion
        val base = cache[KTDate.apiDay.format(selectedDay)]
        val extras = ExtraMatches.version
        val inputs = listOf(
            selectedDay, liveOnly, query, showAllLeagues, settings.arabicNames,
            settings.matchLeagues, settings.favoriteTeams, settings.favoriteLeagues
        )
        dayView?.let { if (it.base === base && it.extras == extras && it.inputs == inputs) return it }
        return DayView(base, extras, inputs, computeFilteredDay()).also { dayView = it }
    }

    private fun filteredDay(): Pair<List<Match>, List<Match>> = currentDayView().result

    private fun computeFilteredDay(): Pair<List<Match>, List<Match>> {
        val arabic = settings.arabicNames
        val candidates = dayMatches.filter {
            (!liveOnly || it.isLive) && it.matches(query, arabic)
        }
        if (!isLeagueFiltered) return candidates to candidates
        val leagues = MatchLeagueFilter(settings.matchLeagues)
        val favorites = FavoriteTeams(settings.favoriteTeams)
        val shown = candidates.filter {
            (hasLeagueChoice && leagues.shows(it.competition)) ||
                favorites.isFavorite(it.homeName) || favorites.isFavorite(it.awayName)
        }
        return shown to candidates
    }

    val sections: List<MatchSection>
        get() {
            val view = currentDayView()
            return view.sections ?: sectionsOf(view.result.first).also { view.sections = it }
        }

    private fun sectionsOf(visible: List<Match>): List<MatchSection> {
        val arabic = settings.arabicNames
        val favorites = FavoriteTeams(settings.favoriteTeams)
        fun isFavorite(match: Match) =
            favorites.isFavorite(match.homeName) || favorites.isFavorite(match.awayName)

        return visible
            .groupBy { it.competitionTitle(arabic) }
            .map { (title, items) ->
                MatchSection(
                    id = title,
                    title = title,
                    badge = items.firstOrNull()?.competitionBadge,
                    // مباراة فريق المستخدم أولاً، ثم الجارية، ثم بالموعد
                    matches = items.sortedWith(
                        compareByDescending<Match> { isFavorite(it) }
                            .thenByDescending { it.isLive }
                            .thenBy { it.kickoff?.time ?: Long.MAX_VALUE }
                    )
                )
            }
            // البطولة التي يلعب فيها فريق المستخدم اليوم أولاً، ثم دوري
            // فريقه كاملاً، ثم دورياته المختارة، ثم الأهمية العامة.
            // والأهمية قبل «فيها مباراة مباشرة»: كان دوري صغير فيه مباراة
            // جارية يقفز فوق روشن والدوريات الكبرى، وهذا عكس المطلوب.
            .sortedWith(
                compareByDescending<MatchSection> { section -> section.matches.any { isFavorite(it) } }
                    .thenBy { teamLeagueRank(it.title, favorites) }
                    .thenBy { favoriteRank(it.title) }
                    .thenBy { CompetitionPriority.rank(it.title) }
                    .thenByDescending { it.liveCount > 0 }
                    .thenBy { it.title }
            )
    }

    /** عدد المباريات الظاهرة في اليوم بعد التصفية. */
    val visibleCount: Int get() = filteredDay().first.size

    /**
     * أبرز مباراة في اليوم: مباراة فريق المستخدم، وإلا الجارية في أهم بطولة،
     * وإلا أقرب مباراة لم تبدأ في أهم بطولة. لا تظهر مع البحث ولا «المباشرة».
     */
    val featured: Match?
        get() {
            if (liveOnly || query.isNotBlank()) return null
            val view = currentDayView()
            if (view.featuredDone) return view.featured
            val all = view.result.first
            val found = if (all.size < 3) null else featuredOf(all)
            view.featured = found
            view.featuredDone = true
            return found
        }

    private fun featuredOf(all: List<Match>): Match? {
        val favorites = FavoriteTeams(settings.favoriteTeams)
        val now = System.currentTimeMillis()
        fun soonest(list: List<Match>) = list
            .filter { it.status == MatchStatus.SCHEDULED && (it.kickoff?.time ?: 0) > now }
            .minByOrNull { it.kickoff?.time ?: Long.MAX_VALUE }
        val mine = all.filter { favorites.isFavorite(it.homeName) || favorites.isFavorite(it.awayName) }
        mine.firstOrNull { it.isLive }?.let { return it }
        soonest(mine)?.let { return it }
        mine.firstOrNull()?.let { return it }
        // الأعلى وزناً (البطولة والفريقان والديربي)، وعند التساوي الجارية ثم الأقرب موعداً.
        // يوم بلا مباراة بارزة لا بطاقة فيه.
        return all.filter { MatchImportance.isNotable(it) }.maxWithOrNull(
            compareBy<Match> { MatchImportance.score(it) }
                .thenBy { it.isLive }
                .thenBy { -(it.kickoff?.time ?: Long.MAX_VALUE / 2) }
        )
    }

    /** مباريات المستخدم من قائمة يوم: بطولاته المختارة وفرقه المفضّلة. */
    private fun mineOf(list: List<Match>): List<Match> {
        val leagues = MatchLeagueFilter(settings.matchLeagues)
        val favorites = FavoriteTeams(settings.favoriteTeams)
        return list.filter {
            (!liveOnly || it.isLive) &&
                ((hasLeagueChoice && leagues.shows(it.competition)) ||
                    favorites.isFavorite(it.homeName) || favorites.isFavorite(it.awayName))
        }
    }

    /** أيام «نتائجي»: من أول يوم سابق محمَّل إلى أسبوع قادم. */
    private val feedDays: List<Date>
        get() {
            val today = KTDate.startOfDay(Date())
            return (-pastDays..futureDays).map { KTDate.adding(it, today) }
        }

    /** أسبوع قادم آخر في «نتائجي» حين يقترب المستخدم من آخر القائمة. */
    fun loadMoreFuture() {
        if (futureBatches >= 2 || !canLoadFuture) return
        val today = KTDate.startOfDay(Date())
        val from = futureDays + 1
        val to = minOf(futureDays + FUTURE_BATCH, MAX_FUTURE_DAYS)
        futureBatches++
        futureLoading = true
        val ready = (from..to).count { fresh(KTDate.apiDay.format(KTDate.adding(it, today))) }
        // الأسبوع يدخل القائمة الآن: الجاهز من التحميل المسبق يظهر فوراً
        // والباقي يوماً يوماً لحظة وصوله
        futureDays = to
        feedVersion++
        prefetchFuture()
        futureJob = viewModelScope.launch {
            val begin = System.currentTimeMillis()
            try {
                (from..to).map { ensureDay(KTDate.adding(it, today)) }.awaitAll()
                for (offset in from..to) {
                    val day = KTDate.adding(offset, today)
                    // يوم تعذّر جلبه ليس يوماً فارغاً: كان انقطاع النت يوقف التحميل للجلسة كلها
                    val base = cache[KTDate.apiDay.format(day)] ?: continue
                    emptyFutureStreak = if (mineOf(withExtras(day, base)).isEmpty()) emptyFutureStreak + 1 else 0
                }
            } finally {
                futureBatches = (futureBatches - 1).coerceAtLeast(0)
                futureLoading = futureBatches > 0
                feedVersion++
                Perf.log("matches future $from..$to ready $ready/${to - from + 1} ${System.currentTimeMillis() - begin}ms")
            }
            prefetchFuture()
        }
    }

    private var futurePrefetch: Job? = null

    /**
     * الأيام القادمة تُجهَّز في الخلفية، الأقرب فالأقرب، وتبقى دائماً متقدّمة
     * شهراً على آخر ما تعرضه القائمة: التحضير يتابع ما دام المستخدم يتقدّم.
     */
    private fun prefetchFuture() {
        if (futurePrefetch?.isActive == true) return
        futurePrefetch = viewModelScope.launch {
            // مع الأيام السابقة لا بعدها: كان ينتظرها وهي تمتد ما دام المستخدم يرجع
            // للخلف، فلا يجهز القادم أبداً
            val today = KTDate.startOfDay(Date())
            var next = futureDays + 1
            while (canLoadFuture) {
                next = maxOf(next, futureDays + 1)
                val horizon = minOf(futureDays + FUTURE_AHEAD, MAX_FUTURE_DAYS)
                if (next > horizon) break
                val chunk = (next..minOf(next + PREFETCH_PARALLEL - 1, horizon)).toList()
                chunk.map { ensureDay(KTDate.adding(it, today)) }.awaitAll()
                next = chunk.last() + 1
            }
        }
    }

    /**
     * ثلاثة أيام سابقة أخرى لـ«نتائجي»، الأقرب أولاً، حين يصل المستخدم لأعلى
     * القائمة — كما في 365.
     */
    fun loadMorePast() {
        if (pastBatches >= 2 || !canLoadPast) return
        val today = KTDate.startOfDay(Date())
        val from = pastDays + 1
        val to = minOf(pastDays + PAST_BATCH, MAX_PAST_DAYS)
        pastBatches++
        pastLoading = true
        val ready = (from..to).count { fresh(KTDate.apiDay.format(KTDate.adding(-it, today))) }
        // الأيام تدخل القائمة الآن: الجاهز يظهر فوراً والباقي لحظة وصوله
        pastDays = to
        feedVersion++
        // والتحضير يمتد شهراً أبعد من هنا
        prefetchPast()
        pastJob = viewModelScope.launch {
            val begin = System.currentTimeMillis()
            try {
                // الأيام معاً لا واحداً بعد الآخر، وأغلبها جاهز من التحميل المسبق
                (from..to).map { ensureDay(KTDate.adding(-it, today)) }.awaitAll()
                for (offset in from..to) {
                    val day = KTDate.adding(-offset, today)
                    // يوم تعذّر جلبه ليس يوماً فارغاً: كان انقطاع النت يوقف التحميل للجلسة كلها
                    val base = cache[KTDate.apiDay.format(day)] ?: continue
                    // «المباشرة» تُخفي المنتهية، فلا تُحسب أيامها فارغة
                    if (!liveOnly) emptyPastStreak = if (mineOf(withExtras(day, base)).isEmpty()) emptyPastStreak + 1 else 0
                }
            } finally {
                pastBatches = (pastBatches - 1).coerceAtLeast(0)
                pastLoading = pastBatches > 0
                feedVersion++
                Perf.log("matches past $from..$to ready $ready/${to - from + 1} ${System.currentTimeMillis() - begin}ms")
            }
            prefetchPast()
        }
    }

    private var pastPrefetch: Job? = null

    /**
     * الأيام السابقة تُجهَّز في الخلفية، الأقرب فالأقرب، وتبقى دائماً متقدّمة
     * شهراً على أعلى ما تعرضه القائمة. كانت تُجهَّز دفعة واحدة بعد كل
     * وصول للأعلى، فيصل المستخدم للدفعة التالية قبل أن تجهز وينتظر ثوانيَ.
     * المنتهية منها تُحفظ على الجهاز فلا تُطلب من الشبكة ثانية.
     */
    private fun prefetchPast() {
        if (pastPrefetch?.isActive == true) return
        pastPrefetch = viewModelScope.launch {
            val today = KTDate.startOfDay(Date())
            val begin = System.currentTimeMillis()
            var next = pastDays + 1
            var done = 0
            while (canLoadPast) {
                next = maxOf(next, pastDays + 1)
                val horizon = minOf(pastDays + PAST_AHEAD, MAX_PAST_DAYS)
                if (next > horizon) break
                val chunk = (next..minOf(next + PREFETCH_PARALLEL - 1, horizon)).toList()
                chunk.map { ensureDay(KTDate.adding(-it, today)) }.awaitAll()
                done += chunk.size
                next = chunk.last() + 1
            }
            if (done > 0) Perf.log("matches past prefetch $done days to -${next - 1} ${System.currentTimeMillis() - begin}ms")
        }
    }

    /**
     * «نتائجي» قائمة واحدة متصلة بالأيام: كل يوم فيه مباريات للمستخدم يظهر
     * بعنوانه وعدده، واليوم يبدأ بأبرز مباراة فيه.
     */
    val mineFeed: List<FeedDay>
        get() {
            @Suppress("UNUSED_VARIABLE") val version = feedVersion // يعيد القراءة مع كل يوم يصل
            val now = Date()
            val inputs = listOf(liveOnly, settings.arabicNames, settings.matchLeagues, settings.favoriteTeams)
            // اليوم يتغيّر أبرزه مع الوقت (أقرب مباراة لم تبدأ): يُعاد كل دقيقة لا مع كل رسم
            val todayInputs = inputs + (now.time / 60_000)
            return feedDayKeys().mapNotNull { (day, key) ->
                val base = cache[key] ?: return@mapNotNull null
                val extras = ExtraMatches.forDay(day)
                val isToday = KTDate.isSameDay(day, now)
                val wanted = if (isToday) todayInputs else inputs
                // يوم لم تتغيّر مبارياته ولا التفضيلات: نتيجته السابقة كما هي. كان
                // كل يوم يصل يعيد حساب الأسابيع كلها على الخيط الرئيسي أثناء السحب
                feedMemo[key]?.let { memo ->
                    if (memo.list === base && memo.extras == extras && memo.inputs == wanted) return@mapNotNull memo.day
                }
                val all = withExtras(base, extras)
                val mine = mineOf(all)
                val top = if (isToday && !liveOnly) featuredOf(mine.ifEmpty { all }) else null
                val result = if (mine.isEmpty() && top == null) null else FeedDay(
                    day = day,
                    count = mine.size,
                    featured = top,
                    sections = sectionsOf(mine.filter { it.id != top?.id })
                )
                feedMemo[key] = FeedMemo(base, extras, wanted, result)
                result
            }
        }

    private class FeedMemo(val list: List<Match>, val extras: List<Match>, val inputs: List<Any?>, val day: FeedDay?)

    /** أيام القائمة بمفاتيحها: تُبنى حين يتغيّر المدى فقط، لا تقويماً ومنسّقاً لكل يوم في كل رسم. */
    private var dayKeys: Triple<Long, Int, Int>? = null
    private var dayKeyList: List<Pair<Date, String>> = emptyList()

    private fun feedDayKeys(): List<Pair<Date, String>> {
        val today = KTDate.startOfDay(Date())
        val stamp = Triple(today.time, pastDays, futureDays)
        if (stamp != dayKeys) {
            dayKeyList = feedDays.map { it to KTDate.apiDay.format(it) }
            dayKeys = stamp
        }
        return dayKeyList
    }
    private val feedMemo = HashMap<String, FeedMemo>()

    private var feedBumpJob: Job? = null

    /**
     * يوم وصل في الخلفية: القائمة تُعاد مرة واحدة لكل دفعة متقاربة، وفقط إن
     * كان اليوم داخل ما تعرضه «نتائجي» الآن (التحميل المسبق لا يمسّها).
     */
    private fun dayArrived(key: String) {
        val today = KTDate.startOfDay(Date())
        val first = KTDate.apiDay.format(KTDate.adding(-pastDays, today))
        val last = KTDate.apiDay.format(KTDate.adding(futureDays, today))
        if (key < first || key > last) return
        if (feedBumpJob?.isActive == true) return
        feedBumpJob = viewModelScope.launch {
            delay(150)
            feedVersion++
        }
    }

    /** يحمّل أيام «نتائجي» الناقصة: اليوم أولاً ثم الأقرب فالأقرب. */
    fun loadFeed(force: Boolean = false) {
        if (feedJob?.isActive == true && !force) return
        val today = KTDate.startOfDay(Date())
        val order = feedDays.sortedBy { kotlin.math.abs(it.time - today.time) }
        feedJob?.cancel()
        ExtraMatches.refresh(viewModelScope)
        feedJob = viewModelScope.launch {
            feedLoading = true
            val begin = System.currentTimeMillis()
            try {
                val yesterday = KTDate.adding(-1, today)
                // الأيام كلها معاً: كانت تُطلب واحداً بعد الآخر فيتأخر آخرها ثواني
                order.mapNotNull { day ->
                    val key = KTDate.apiDay.format(day)
                    // الأيام الأقدم من أمس انتهت مبارياتها: لا تُعاد مع التحديث
                    if (fresh(key) && (!force || day.before(yesterday))) return@mapNotNull null
                    async {
                        try {
                            put(key, fetch(day))
                            // أيام كثيرة تصل في الثانية الأولى: تُجمع في إعادة بناء واحدة
                            dayArrived(key)
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            // يوم تعذّر لا يوقف بقية الأيام
                        }
                    }
                }.awaitAll()
            } finally {
                feedLoading = false
                feedVersion++
                Perf.log("matches feed ${System.currentTimeMillis() - begin}ms")
            }
            // أيام الأسبوع الماضي تُجهَّز الآن، فالسحب للأعلى يجدها
            if (!showAllLeagues && hasMine) {
                prefetchPast()
                // والأسبوع القادم الثاني، فالنزول لآخر القائمة يجده جاهزاً
                prefetchFuture()
            }
        }
    }

    fun select(day: Date) {
        if (KTDate.isSameDay(day, selectedDay)) return
        selectedDay = KTDate.startOfDay(day)
        errorMessage = null
        load()
        prefetchAround(selectedDay)
    }

    /** اليومان المجاوران في شريط الأيام يُجهَّزان، فالتنقّل بينها فوري. */
    private fun prefetchAround(day: Date) {
        neighborJob?.cancel()
        neighborJob = viewModelScope.launch {
            // بعد طلب اليوم المختار نفسه، لا قبله
            loadJob?.join()
            for (offset in listOf(1, -1, 2)) ensureDay(KTDate.adding(offset, day)).await()
        }
    }
    private var neighborJob: Job? = null

    fun loadIfNeeded() {
        if (!fresh(KTDate.apiDay.format(selectedDay))) load()
    }

    fun load(force: Boolean = false) {
        val day = selectedDay
        val key = KTDate.apiDay.format(day)
        if (!force && fresh(key)) return

        loadJob?.cancel()
        ExtraMatches.refresh(viewModelScope)
        isLoading = true
        errorMessage = null
        // الطلب الملغى (تغيّر اليوم أو تحديث أحدث) لا يكتب خطأً ولا يُطفئ
        // دوّارة الطلب الذي حلّ محلّه
        val token = ++loadToken

        loadJob = viewModelScope.launch {
            try {
                // يوم سابق محفوظ على الجهاز يظهر فوراً ولا يحتاج الشبكة
                if (!force && !cache.containsKey(key)) {
                    val local = withContext(Dispatchers.IO) { MatchesDiskCache.readDay(key) }
                    if (local != null) {
                        cache[key] = local
                        feedVersion++
                        if (isFinalPast(key, local)) {
                            stale -= key
                            return@launch
                        }
                        // يوم قادم محفوظ: يظهر الآن ويُحدَّث من الشبكة
                        stale += key
                    }
                }
                val result = fetch(day)
                put(key, result)
                lastUpdated = Date()
                errorMessage = null
                feedVersion++
                if (showAllLeagues && neighborJob?.isActive != true) prefetchAround(day)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (!cache.containsKey(key) && token == loadToken) {
                    errorMessage = error.message ?: AppText.get(R.string.matches_fetch_failed)
                }
            } finally {
                if (token == loadToken) isLoading = false
            }
        }
    }

    fun refresh() {
        load(force = true)
    }

    /** يجلب مباريات يوم من أول مصدر يُرجع شيئاً. */
    private suspend fun fetch(day: Date): List<Match> {
        // أربعة مسارات بالترتيب:
        // ١. مفتاح المستخدم الشخصي إن وضعه — حصّته وحده.
        // ٢. الوسيط المنشور إن وُجد — يملك المفتاح ويخزّن.
        // ٣. ESPN — الجدول كاملاً بلا مفتاح، وفيه روشن وآسيا. وهذا
        //    ما يراه أغلب الناس ما دام الوسيط غير منشور.
        // ٤. المصدر القديم بحدوده — شبكة أمان حين يسقط ما قبله.
        val apiKey = settings.apiFootballKey.trim()
        var proxy = AppConfig.cachedProxyBase
        if (proxy == null && apiKey.isBlank() && !AppConfig.proxyKnown) {
            // أوّل تشغيل لم يصله الإعداد المنشور بعد. بعده يُقرأ المحفوظ فوراً:
            // كان كل فتح للتطبيق ينتظر ملف الإعداد من الشبكة قبل أول مباراة.
            proxy = AppConfig.load()?.proxyBase
        }

        val primary = if (apiKey.isNotBlank() || proxy != null) {
            ApiFootballProvider(apiKey, proxy).matches(day)
        } else {
            emptyList()
        }
        // يوم فارغ قد يكون حدّ الخطة أو عطباً في الوسيط، لا يوماً بلا
        // مباريات — فنسأل ESPN ثم المصدر القديم قبل إظهار شاشة خالية.
        var espnAnswered = false
        val espn = if (primary.isEmpty()) {
            try {
                EspnProvider().matches(day).also { espnAnswered = true }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                emptyList()
            }
        } else {
            emptyList()
        }
        if (primary.isNotEmpty()) return primary
        if (espn.isNotEmpty()) return espn
        // يوم بلا مباريات عند ESPN (عطلة، توقّف دولي): المصدر القديم بطيء ومحدود
        // الطلبات، وكان يوقف التمرير ثوانيَ عند كل يوم فارغ. يُسأل لليوم فقط
        if (espnAnswered && !KTDate.isSameDay(day, Date())) return emptyList()
        // ESPN ردّ بيوم بلا مباريات (يوم عيد الميلاد مثلاً): المصدر القديم محاولة
        // إضافية فقط، وحدّ طلباته لا يصير «تعذّر جلب المباريات» بدل «لا مباريات»
        return try {
            SportsDbProvider(settings.sportsDbKey).matches(day)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (espnAnswered) emptyList() else throw error
        }
    }


    /** تحديث صامت كل دقيقة ما دامت الشاشة ظاهرة. */
    fun startLiveUpdates() {
        if (refreshJob?.isActive == true) return
        // رجع للتبويب بعد غياب: النتائج قديمة، فنحدّث الآن لا بعد دقيقة
        val stamp = lastUpdated
        if (stamp != null && System.currentTimeMillis() - stamp.time > 60_000 &&
            (liveCount > 0 || KTDate.isSameDay(selectedDay, Date()))
        ) {
            load(force = true)
        }
        refreshJob = viewModelScope.launch {
            while (true) {
                delay(60_000)
                ExtraMatches.refresh(viewModelScope)
                if (liveCount > 0 || KTDate.isSameDay(selectedDay, Date())) {
                    load(force = true)
                }
                // «نتائجي» تعرض اليوم دائماً ولو كان المختار يوماً آخر
                if (!showAllLeagues && !KTDate.isSameDay(selectedDay, Date())) refreshFeedToday()
            }
        }
    }

    private fun refreshFeedToday() {
        val today = KTDate.startOfDay(Date())
        viewModelScope.launch {
            try {
                put(KTDate.apiDay.format(today), fetch(today))
                feedVersion++
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
            }
        }
    }

    fun stopLiveUpdates() {
        refreshJob?.cancel()
        refreshJob = null
    }

    fun invalidate() {
        // الأيام السابقة نتائجها نهائية لا تتأثر بتغيير المفضّلة
        val yesterday = yesterdayKey()
        cache.keys.retainAll { it < yesterday && it !in stale }
        stale.clear()
        futureDays = FUTURE_INITIAL
        emptyFutureStreak = 0
        emptyPastStreak = 0
        showAllLeagues = settings.matchLeagues.isEmpty() && settings.favoriteTeams.isEmpty()
        load(force = true)
        loadFeed(force = true)
    }
}

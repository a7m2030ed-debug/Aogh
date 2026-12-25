package com.koratime.core

import java.text.Normalizer
import java.util.Locale

/**
 * دوريات وفرق يختار منها المستخدم عند أول تشغيل، فتُرتَّب مبارياته
 * وتُبنى أخباره عليها.
 *
 * القائمة مكتوبة هنا لا مجلوبة من الشبكة: هذه أسماء لا تتغيّر كل موسم،
 * وشاشة أول تشغيل يجب أن تظهر فوراً بلا انتظار طلب قد يفشل.
 * الاسم الإنجليزي مطلوب لمطابقة ما يرسله مصدر المباريات.
 */
data class League(
    val id: String,
    val ar: String,
    val en: String,
    val teams: List<Team>
) {
    fun name(lang: Lang): String = if (lang == Lang.AR) ar else en
}

data class Team(val ar: String, val en: String) {
    fun name(lang: Lang): String = if (lang == Lang.AR) ar else en
}

object Catalog {

    private fun t(ar: String, en: String) = Team(ar, en)

    val leagues: List<League> = listOf(
        League(
            "roshn", "دوري روشن السعودي", "Saudi Pro League",
            listOf(
                t("الهلال", "Al Hilal"), t("النصر", "Al Nassr"),
                t("الاتحاد", "Al Ittihad"), t("الأهلي", "Al Ahli"),
                t("الشباب", "Al Shabab"), t("القادسية", "Al Qadsiah"),
                t("الاتفاق", "Al Ettifaq"), t("التعاون", "Al Taawoun"),
                t("الفتح", "Al Fateh"), t("الخليج", "Al Khaleej"),
                t("نيوم", "Neom"), t("الرياض", "Al Riyadh"),
                t("الفيحاء", "Al Fayha"), t("الحزم", "Al Hazem"),
                t("الخلود", "Al Kholood"), t("الفيصلي", "Al Faisaly"),
                t("الدرعية", "Al Diriyah"), t("أبها", "Abha")
            )
        ),
        League(
            "epl", "الدوري الإنجليزي الممتاز", "English Premier League",
            listOf(
                t("مانشستر سيتي", "Manchester City"), t("ليفربول", "Liverpool"),
                t("أرسنال", "Arsenal"), t("مانشستر يونايتد", "Manchester United"),
                t("تشيلسي", "Chelsea"), t("توتنهام", "Tottenham"),
                t("نيوكاسل", "Newcastle"), t("أستون فيلا", "Aston Villa"),
                t("وست هام", "West Ham"), t("إيفرتون", "Everton")
            )
        ),
        League(
            "laliga", "الدوري الإسباني", "Spanish La Liga",
            listOf(
                t("ريال مدريد", "Real Madrid"), t("برشلونة", "Barcelona"),
                t("أتلتيكو مدريد", "Atletico Madrid"), t("إشبيلية", "Sevilla"),
                t("فالنسيا", "Valencia"), t("ريال سوسييداد", "Real Sociedad"),
                t("بيتيس", "Real Betis"), t("فياريال", "Villarreal"),
                t("أتلتيك بلباو", "Athletic Bilbao")
            )
        ),
        League(
            "seriea", "الدوري الإيطالي", "Italian Serie A",
            listOf(
                t("إنتر ميلان", "Inter"), t("ميلان", "AC Milan"),
                t("يوفنتوس", "Juventus"), t("نابولي", "Napoli"),
                t("روما", "AS Roma"), t("لاتسيو", "Lazio"),
                t("أتالانتا", "Atalanta"), t("فيورنتينا", "Fiorentina")
            )
        ),
        League(
            "bundesliga", "الدوري الألماني", "German Bundesliga",
            listOf(
                t("بايرن ميونخ", "Bayern Munich"), t("بوروسيا دورتموند", "Borussia Dortmund"),
                t("لايبزيغ", "RB Leipzig"), t("باير ليفركوزن", "Bayer Leverkusen"),
                t("شتوتغارت", "Stuttgart"), t("آينتراخت فرانكفورت", "Eintracht Frankfurt")
            )
        ),
        League(
            "ligue1", "الدوري الفرنسي", "French Ligue 1",
            listOf(
                t("باريس سان جيرمان", "Paris Saint-Germain"), t("مارسيليا", "Marseille"),
                t("موناكو", "Monaco"), t("ليون", "Lyon"),
                t("ليل", "Lille"), t("نيس", "Nice")
            )
        ),
        League(
            "ucl", "دوري أبطال أوروبا", "UEFA Champions League", emptyList()
        ),
        League(
            "acl", "دوري أبطال آسيا للنخبة", "AFC Champions League Elite", emptyList()
        ),
        League(
            "egypt", "الدوري المصري الممتاز", "Egyptian Premier League",
            listOf(
                t("الأهلي المصري", "Al Ahly"), t("الزمالك", "Zamalek"),
                t("بيراميدز", "Pyramids"), t("الإسماعيلي", "Ismaily")
            )
        ),
        League(
            "adnoc", "دوري أدنوك للمحترفين", "UAE Pro League",
            listOf(
                t("العين", "Al Ain"), t("الوصل", "Al Wasl"),
                t("شباب الأهلي", "Shabab Al Ahli"), t("الجزيرة", "Al Jazira")
            )
        ),
        League(
            "qsl", "دوري نجوم قطر", "Qatar Stars League",
            listOf(
                t("السد", "Al Sadd"), t("الدحيل", "Al Duhail"),
                t("الريان", "Al Rayyan"), t("الغرافة", "Al Gharafa")
            )
        )
    )

    fun league(id: String): League? = leagues.firstOrNull { it.id == id }

    /** الفرق المتاحة للاختيار بعد اختيار الدوريات. */
    fun teamsFor(leagueIds: Collection<String>): List<Pair<League, Team>> =
        leagues.filter { it.id in leagueIds }
            .flatMap { league -> league.teams.map { league to it } }

    /** أسماء الدوريات المختارة بالعربية والإنجليزية معاً، لمطابقة المصدر. */
    fun titles(leagueIds: Collection<String>): List<String> =
        leagues.filter { it.id in leagueIds }.flatMap { listOf(it.ar, it.en) }

    /** الفريق باسمه العربي كما يُحفظ في الإعدادات. */
    fun team(ar: String): Team? = leagues.firstNotNullOfOrNull { league ->
        league.teams.firstOrNull { it.ar == ar }
    }

    /** دوري الفريق، ليتصدّر جدول المباريات عند من اختاره. */
    fun leagueOf(teamAr: String): League? = leagues.firstOrNull { league ->
        league.teams.any { it.ar == teamAr }
    }
}

/**
 * بطولة يختار المستخدم أن تظهر مبارياتها في جدول المباريات.
 *
 * [titles] أسماؤها العربية كما يُخرجها ملف التعريب (ar-names.json):
 * المصادر تكتب البطولة بصيغ مختلفة ("Spanish LALIGA" و"La Liga")، والتعريب
 * يوحّدها في اسم واحد، فالمطابقة عليه أثبت. وبعض الخيارات تجمع أكثر من
 * بطولة ("الكؤوس المحلية الأوروبية") حتى لا تطول القائمة.
 */
data class MatchLeague(
    val id: String,
    val ar: String,
    val en: String,
    val titles: Set<String>
) {
    fun name(lang: Lang): String = if (lang == Lang.AR) ar else en
}

object MatchLeagues {

    private fun m(id: String, ar: String, en: String, vararg titles: String) =
        MatchLeague(id, ar, en, titles.toSet())

    // معرّفات ما يطابق دوريات أول تشغيل هي نفسها، فيُقترح اختيار الخطوة
    // الأولى هنا تلقائياً.
    val all: List<MatchLeague> = listOf(
        m("roshn", "دوري روشن السعودي", "Saudi Pro League", "دوري روشن السعودي"),
        m("saudicups", "كأس الملك والسوبر السعودي", "Saudi King's Cup & Super Cup",
            "كأس خادم الحرمين", "كأس السوبر السعودي"),
        m("yelo", "دوري يلو السعودي", "Saudi First Division", "دوري يلو السعودي"),
        m("acl", "دوري أبطال آسيا للنخبة", "AFC Champions League Elite",
            "دوري أبطال آسيا للنخبة", "دوري أبطال آسيا"),
        m("acl2", "دوري أبطال آسيا 2", "AFC Champions League Two", "دوري أبطال آسيا 2"),
        m("asiancup", "كأس آسيا وتصفياتها", "AFC Asian Cup & qualifiers",
            "كأس آسيا", "تصفيات كأس آسيا"),
        m("worldcup", "كأس العالم وتصفياتها", "World Cup & qualifiers",
            "كأس العالم", "تصفيات كأس العالم"),
        m("arab", "كأس العرب وكأس الخليج", "Arab Cup & Gulf Cup",
            "كأس العرب", "كأس الخليج", "البطولة العربية للأندية"),
        m("friendlies", "المباريات الودية الدولية", "International friendlies", "مباريات ودية دولية"),
        m("ucl", "دوري أبطال أوروبا", "UEFA Champions League",
            "دوري أبطال أوروبا", "كأس السوبر الأوروبي"),
        m("uel", "الدوري الأوروبي ودوري المؤتمر", "Europa & Conference League",
            "الدوري الأوروبي", "دوري المؤتمر الأوروبي"),
        m("epl", "الدوري الإنجليزي الممتاز", "English Premier League", "الدوري الإنجليزي الممتاز"),
        m("laliga", "الدوري الإسباني", "Spanish La Liga", "الدوري الإسباني"),
        m("seriea", "الدوري الإيطالي", "Italian Serie A", "الدوري الإيطالي"),
        m("bundesliga", "الدوري الألماني", "German Bundesliga", "الدوري الألماني"),
        m("ligue1", "الدوري الفرنسي", "French Ligue 1", "الدوري الفرنسي"),
        m("cups", "الكؤوس المحلية الأوروبية", "European domestic cups",
            "كأس الاتحاد الإنجليزي", "كأس الرابطة الإنجليزية", "كأس ملك إسبانيا",
            "كأس إيطاليا", "كأس ألمانيا", "كأس فرنسا"),
        m("championship", "دوري الدرجة الأولى الإنجليزي", "English Championship", "دوري الدرجة الأولى الإنجليزي"),
        m("portugal", "الدوري البرتغالي", "Portuguese Primeira Liga", "الدوري البرتغالي"),
        m("eredivisie", "الدوري الهولندي", "Dutch Eredivisie", "الدوري الهولندي"),
        m("turkey", "الدوري التركي", "Turkish Super Lig", "الدوري التركي"),
        m("euro", "كأس أمم أوروبا ودوري الأمم", "Euro & Nations League",
            "كأس أمم أوروبا", "تصفيات كأس أمم أوروبا", "دوري الأمم الأوروبية"),
        m("clubworldcup", "كأس العالم للأندية", "FIFA Club World Cup", "كأس العالم للأندية"),
        m("egypt", "الدوري المصري الممتاز", "Egyptian Premier League", "الدوري المصري الممتاز"),
        m("adnoc", "دوري أدنوك للمحترفين", "UAE Pro League", "دوري أدنوك للمحترفين"),
        m("qsl", "دوري نجوم قطر", "Qatar Stars League", "دوري نجوم قطر"),
        m("africa", "بطولات أفريقيا", "African competitions",
            "دوري أبطال أفريقيا", "كأس الكونفدرالية الأفريقية", "كأس أمم أفريقيا"),
        m("mls", "الدوري الأمريكي", "Major League Soccer", "الدوري الأمريكي")
    )

    fun get(id: String): MatchLeague? = all.firstOrNull { it.id == id }

    /** اقتراح أوّلي من دوريات الخطوة الأولى: ما له مقابل هنا يُختار. */
    fun suggested(favoriteLeagueIds: List<String>): List<String> =
        favoriteLeagueIds.filter { id -> all.any { it.id == id } }
}

/**
 * مرشّح جدول المباريات: يُظهر بطولات المستخدم المختارة. القائمة الفارغة
 * تعني «كل البطولات» — وهو حال من لم يختر، فلا يجد جدولاً فارغاً.
 */
class MatchLeagueFilter(ids: List<String>) {

    private val titles: Set<String> = ids.mapNotNull { MatchLeagues.get(it) }
        .flatMap { it.titles }
        .toSet()

    val isActive: Boolean get() = titles.isNotEmpty()

    /** [competition] اسم البطولة كما أرسله المصدر، قبل التعريب. */
    fun shows(competition: String): Boolean =
        !isActive || ArabicNames.league(competition, enabled = true) in titles
}

/**
 * فرق المستخدم المفضّلة جاهزة للمطابقة: في المباريات بالاسم كما يرسله
 * المصدر، وفي الأخبار بالاسم داخل العنوان.
 *
 * من اختار النصر يرى مبارياته وأخباره قبل غيرها، ثم دوريه كاملاً، ثم
 * الباقي — والترتيب بين الفرق يتبع ترتيب اختيارها.
 */
class FavoriteTeams(names: List<String>) {

    val teams: List<Team> = names.map { Catalog.team(it) ?: Team(it, it) }

    /** دوريات هذه الفرق بترتيب اختيارها، بلا تكرار. */
    val leagues: List<League> = names.mapNotNull { Catalog.leagueOf(it) }.distinct()

    val isEmpty: Boolean get() = teams.isEmpty()

    private val englishKeys = teams.map { key(it.en) }.filter { it.isNotEmpty() }.toSet()
    private val mentions = teams.flatMap { listOfNotNull(arabicMention(it.ar), englishMention(it.en)) }

    /**
     * هل الاسم القادم من المصدر لأحد فرق المستخدم؟ يكفي أن يتطابق
     * الاسم الإنجليزي بعد التنظيف، أو أن يُعرَّب إلى الاسم العربي نفسه —
     * والثاني يلتقط تهجئات المصادر المختلفة ("Al-Nassr" و"Al Nassr FC").
     */
    fun isFavorite(sourceName: String): Boolean {
        if (isEmpty || sourceName.isBlank()) return false
        if (key(sourceName) in englishKeys) return true
        val arabic = ArabicNames.team(sourceName, enabled = true)
        return teams.any { it.ar == arabic }
    }

    /** هل يذكر النصّ أحد فرق المستخدم كاسمٍ مستقلّ لا كجزء من كلمة؟ */
    fun mentionedIn(text: String): Boolean =
        text.isNotBlank() && mentions.any { it.containsMatchIn(text) }

    private companion object {

        // تُبنى مرة: كانت تُبنى مع كل اسم في كل ترتيب للقائمة على الخيط الرئيسي
        val marks = Regex("\\p{M}+")
        val nonAlnum = Regex("[^a-z0-9]+")
        val noise = setOf("fc", "sc", "cf", "afc", "sfc", "club")
        val keys = java.util.concurrent.ConcurrentHashMap<String, String>()

        fun key(name: String): String = keys[name] ?: run {
            var text = Normalizer.normalize(name.lowercase(Locale.US), Normalizer.Form.NFD)
                .replace(marks, "")
            text = text.replace(nonAlnum, " ")
            text.split(" ")
                .filter { it.isNotBlank() && it !in noise }
                .joinToString(" ")
        }.also { if (keys.size < 20_000) keys[name] = it }

        /**
         * العربية تُلصق حروفاً قبل الاسم: «والنصر» و«بالنصر» و«للنصر»
         * (اللام تبتلع ألف «ال»). نقبلها، ونرفض ما يلتصق به حرف بعده أو
         * قبله غير ذلك، فلا يطابق «الشباب» داخل «الشبابية».
         */
        fun arabicMention(name: String): Regex? {
            val trimmed = name.trim()
            if (trimmed.isEmpty()) return null
            val escaped = Regex.escape(trimmed)
            val forms = if (trimmed.startsWith("ال") && trimmed.length > 2) {
                val core = Regex.escape(trimmed.removePrefix("ال"))
                "(?:[وفبك]?$escaped|[وف]?لل$core)"
            } else {
                "(?:[وفبكل]?$escaped)"
            }
            return Regex("(?<![\\p{L}\\p{M}])$forms(?![\\p{L}\\p{M}])")
        }

        fun englishMention(name: String): Regex? {
            val trimmed = name.trim()
            if (trimmed.length < 4 || trimmed.none { it in 'a'..'z' || it in 'A'..'Z' }) return null
            return Regex("(?<![\\p{L}])${Regex.escape(trimmed)}(?![\\p{L}])", RegexOption.IGNORE_CASE)
        }
    }
}

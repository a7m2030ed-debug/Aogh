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

        fun key(name: String): String {
            var text = Normalizer.normalize(name.lowercase(Locale.US), Normalizer.Form.NFD)
                .replace(Regex("\\p{M}+"), "")
            text = text.replace(Regex("[^a-z0-9]+"), " ")
            return text.split(" ")
                .filter { it.isNotBlank() && it !in setOf("fc", "sc", "cf", "afc", "sfc", "club") }
                .joinToString(" ")
        }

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

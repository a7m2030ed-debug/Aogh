import Foundation

/// دوريات وفرق يختار منها المستخدم عند أول تشغيل.
///
/// مولَّد من كتالوج أندرويد نفسه، فلا تفترق القائمتان. الاسم الإنجليزي
/// مطلوب لمطابقة ما يرسله مصدر المباريات، لا للعرض فقط.
struct Team: Identifiable, Hashable {
    let ar: String
    let en: String
    var id: String { ar }
    func name(_ lang: Lang) -> String { lang == .ar ? ar : en }
}

struct League: Identifiable, Hashable {
    let id: String
    let ar: String
    let en: String
    let teams: [Team]
    func name(_ lang: Lang) -> String { lang == .ar ? ar : en }
}

enum Catalog {

    static let leagues: [League] = [
        League(id: "roshn", ar: "دوري روشن السعودي", en: "Saudi Pro League", teams: [
            Team(ar: "الهلال", en: "Al Hilal"),
            Team(ar: "النصر", en: "Al Nassr"),
            Team(ar: "الاتحاد", en: "Al Ittihad"),
            Team(ar: "الأهلي", en: "Al Ahli"),
            Team(ar: "الشباب", en: "Al Shabab"),
            Team(ar: "القادسية", en: "Al Qadsiah"),
            Team(ar: "الاتفاق", en: "Al Ettifaq"),
            Team(ar: "التعاون", en: "Al Taawoun"),
            Team(ar: "الفتح", en: "Al Fateh"),
            Team(ar: "الخليج", en: "Al Khaleej"),
            Team(ar: "نيوم", en: "Neom"),
            Team(ar: "الرياض", en: "Al Riyadh"),
            Team(ar: "الفيحاء", en: "Al Fayha"),
            Team(ar: "الحزم", en: "Al Hazem"),
            Team(ar: "الخلود", en: "Al Kholood"),
            Team(ar: "الفيصلي", en: "Al Faisaly"),
            Team(ar: "الدرعية", en: "Al Diriyah"),
            Team(ar: "أبها", en: "Abha"),
        ]),
        League(id: "epl", ar: "الدوري الإنجليزي الممتاز", en: "English Premier League", teams: [
            Team(ar: "مانشستر سيتي", en: "Manchester City"),
            Team(ar: "ليفربول", en: "Liverpool"),
            Team(ar: "أرسنال", en: "Arsenal"),
            Team(ar: "مانشستر يونايتد", en: "Manchester United"),
            Team(ar: "تشيلسي", en: "Chelsea"),
            Team(ar: "توتنهام", en: "Tottenham"),
            Team(ar: "نيوكاسل", en: "Newcastle"),
            Team(ar: "أستون فيلا", en: "Aston Villa"),
            Team(ar: "وست هام", en: "West Ham"),
            Team(ar: "إيفرتون", en: "Everton"),
        ]),
        League(id: "laliga", ar: "الدوري الإسباني", en: "Spanish La Liga", teams: [
            Team(ar: "ريال مدريد", en: "Real Madrid"),
            Team(ar: "برشلونة", en: "Barcelona"),
            Team(ar: "أتلتيكو مدريد", en: "Atletico Madrid"),
            Team(ar: "إشبيلية", en: "Sevilla"),
            Team(ar: "فالنسيا", en: "Valencia"),
            Team(ar: "ريال سوسييداد", en: "Real Sociedad"),
            Team(ar: "بيتيس", en: "Real Betis"),
            Team(ar: "فياريال", en: "Villarreal"),
            Team(ar: "أتلتيك بلباو", en: "Athletic Bilbao"),
        ]),
        League(id: "seriea", ar: "الدوري الإيطالي", en: "Italian Serie A", teams: [
            Team(ar: "إنتر ميلان", en: "Inter"),
            Team(ar: "ميلان", en: "AC Milan"),
            Team(ar: "يوفنتوس", en: "Juventus"),
            Team(ar: "نابولي", en: "Napoli"),
            Team(ar: "روما", en: "AS Roma"),
            Team(ar: "لاتسيو", en: "Lazio"),
            Team(ar: "أتالانتا", en: "Atalanta"),
            Team(ar: "فيورنتينا", en: "Fiorentina"),
        ]),
        League(id: "bundesliga", ar: "الدوري الألماني", en: "German Bundesliga", teams: [
            Team(ar: "بايرن ميونخ", en: "Bayern Munich"),
            Team(ar: "بوروسيا دورتموند", en: "Borussia Dortmund"),
            Team(ar: "لايبزيغ", en: "RB Leipzig"),
            Team(ar: "باير ليفركوزن", en: "Bayer Leverkusen"),
            Team(ar: "شتوتغارت", en: "Stuttgart"),
            Team(ar: "آينتراخت فرانكفورت", en: "Eintracht Frankfurt"),
        ]),
        League(id: "ligue1", ar: "الدوري الفرنسي", en: "French Ligue 1", teams: [
            Team(ar: "باريس سان جيرمان", en: "Paris Saint-Germain"),
            Team(ar: "مارسيليا", en: "Marseille"),
            Team(ar: "موناكو", en: "Monaco"),
            Team(ar: "ليون", en: "Lyon"),
            Team(ar: "ليل", en: "Lille"),
            Team(ar: "نيس", en: "Nice"),
        ]),
        League(id: "ucl", ar: "دوري أبطال أوروبا", en: "UEFA Champions League", teams: []),
        League(id: "acl", ar: "دوري أبطال آسيا للنخبة", en: "AFC Champions League Elite", teams: []),
        League(id: "egypt", ar: "الدوري المصري الممتاز", en: "Egyptian Premier League", teams: [
            Team(ar: "الأهلي المصري", en: "Al Ahly"),
            Team(ar: "الزمالك", en: "Zamalek"),
            Team(ar: "بيراميدز", en: "Pyramids"),
            Team(ar: "الإسماعيلي", en: "Ismaily"),
        ]),
        League(id: "adnoc", ar: "دوري أدنوك للمحترفين", en: "UAE Pro League", teams: [
            Team(ar: "العين", en: "Al Ain"),
            Team(ar: "الوصل", en: "Al Wasl"),
            Team(ar: "شباب الأهلي", en: "Shabab Al Ahli"),
            Team(ar: "الجزيرة", en: "Al Jazira"),
        ]),
        League(id: "qsl", ar: "دوري نجوم قطر", en: "Qatar Stars League", teams: [
            Team(ar: "السد", en: "Al Sadd"),
            Team(ar: "الدحيل", en: "Al Duhail"),
            Team(ar: "الريان", en: "Al Rayyan"),
            Team(ar: "الغرافة", en: "Al Gharafa"),
        ]),
    ]

    static func league(_ id: String) -> League? {
        leagues.first { $0.id == id }
    }

    /// الفرق المتاحة بعد اختيار الدوريات.
    static func teams(in ids: [String]) -> [Team] {
        leagues.filter { ids.contains($0.id) }.flatMap(\.teams)
    }

    /// الفريق باسمه العربي كما يُحفظ في الإعدادات.
    static func team(_ ar: String) -> Team? {
        for league in leagues {
            if let team = league.teams.first(where: { $0.ar == ar }) { return team }
        }
        return nil
    }

    /// دوري الفريق، ليتصدّر جدول المباريات عند من اختاره.
    static func league(ofTeam ar: String) -> League? {
        leagues.first { league in league.teams.contains { $0.ar == ar } }
    }
}

/// بطولة يختار المستخدم أن تظهر مبارياتها في جدول المباريات.
///
/// `titles` أسماؤها العربية كما يُخرجها ملف التعريب (ar-names.json):
/// المصادر تكتب البطولة بصيغ مختلفة ("Spanish LALIGA" و"La Liga")، والتعريب
/// يوحّدها في اسم واحد، فالمطابقة عليه أثبت. وبعض الخيارات تجمع أكثر من
/// بطولة ("الكؤوس المحلية الأوروبية") حتى لا تطول القائمة.
/// القائمة نفسها في أندرويد (MatchLeagues في Favorites.kt).
struct MatchLeague: Identifiable, Hashable {
    let id: String
    let ar: String
    let en: String
    let titles: Set<String>
    func name(_ lang: Lang) -> String { lang == .ar ? ar : en }
}

enum MatchLeagues {

    private static func m(_ id: String, _ ar: String, _ en: String, _ titles: String...) -> MatchLeague {
        MatchLeague(id: id, ar: ar, en: en, titles: Set(titles))
    }

    // معرّفات ما يطابق دوريات أول تشغيل هي نفسها، فيُقترح اختيار الخطوة
    // الأولى هنا تلقائياً.
    static let all: [MatchLeague] = [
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
        m("mls", "الدوري الأمريكي", "Major League Soccer", "الدوري الأمريكي"),
    ]

    static func get(_ id: String) -> MatchLeague? {
        all.first { $0.id == id }
    }

    /// اقتراح أوّلي من دوريات الخطوة الأولى: ما له مقابل هنا يُختار.
    static func suggested(_ favoriteLeagueIDs: [String]) -> [String] {
        favoriteLeagueIDs.filter { id in all.contains { $0.id == id } }
    }
}

/// مرشّح جدول المباريات: يُظهر بطولات المستخدم المختارة. القائمة الفارغة
/// تعني «كل البطولات» — وهو حال من لم يختر، فلا يجد جدولاً فارغاً.
struct MatchLeagueFilter {

    private let titles: Set<String>

    init(_ ids: [String]) {
        titles = Set(ids.compactMap { MatchLeagues.get($0) }.flatMap(\.titles))
    }

    var isActive: Bool { !titles.isEmpty }

    /// `competition` اسم البطولة كما أرسله المصدر، قبل التعريب.
    func shows(_ competition: String) -> Bool {
        !isActive || titles.contains(ArabicNames.league(competition, enabled: true))
    }
}

/// فرق المستخدم المفضّلة جاهزة للمطابقة: في المباريات بالاسم كما يرسله
/// المصدر، وفي الأخبار بالاسم داخل العنوان.
///
/// من اختار النصر يرى مبارياته وأخباره قبل غيرها، ثم دوريه كاملاً، ثم
/// الباقي — والترتيب بين الفرق يتبع ترتيب اختيارها.
struct FavoriteTeams {

    let teams: [Team]
    /// دوريات هذه الفرق بترتيب اختيارها، بلا تكرار.
    let leagues: [League]

    private let englishKeys: Set<String>
    private let mentions: [NSRegularExpression]

    init(_ names: [String]) {
        teams = names.map { Catalog.team($0) ?? Team(ar: $0, en: $0) }
        var seen = Set<String>()
        leagues = names.compactMap { Catalog.league(ofTeam: $0) }.filter { seen.insert($0.id).inserted }
        englishKeys = Set(teams.map { Self.key($0.en) }.filter { !$0.isEmpty })
        mentions = teams.flatMap { [Self.arabicMention($0.ar), Self.englishMention($0.en)].compactMap { $0 } }
    }

    var isEmpty: Bool { teams.isEmpty }

    /// هل الاسم القادم من المصدر لأحد فرق المستخدم؟ يكفي أن يتطابق
    /// الاسم الإنجليزي بعد التنظيف، أو أن يُعرَّب إلى الاسم العربي نفسه —
    /// والثاني يلتقط تهجئات المصادر المختلفة ("Al-Nassr" و"Al Nassr FC").
    func isFavorite(_ sourceName: String) -> Bool {
        guard !isEmpty, !sourceName.isEmpty else { return false }
        if englishKeys.contains(Self.key(sourceName)) { return true }
        let arabic = ArabicNames.team(sourceName, enabled: true)
        return teams.contains { $0.ar == arabic }
    }

    /// هل يذكر النصّ أحد فرق المستخدم كاسمٍ مستقلّ لا كجزء من كلمة؟
    func mentioned(in text: String) -> Bool {
        guard !text.isEmpty else { return false }
        let range = NSRange(text.startIndex..., in: text)
        return mentions.contains { $0.firstMatch(in: text, options: [], range: range) != nil }
    }

    private static let noise: Set<String> = ["fc", "sc", "cf", "afc", "sfc", "club"]

    private static func key(_ name: String) -> String {
        let folded = name.folding(options: [.diacriticInsensitive, .caseInsensitive], locale: Locale(identifier: "en_US"))
            .lowercased()
        var words: [String] = []
        var current = ""
        for character in folded {
            if character.isASCII, character.isLetter || character.isNumber {
                current.append(character)
            } else if !current.isEmpty {
                words.append(current)
                current = ""
            }
        }
        if !current.isEmpty { words.append(current) }
        return words.filter { !noise.contains($0) }.joined(separator: " ")
    }

    /// العربية تُلصق حروفاً قبل الاسم: «والنصر» و«بالنصر» و«للنصر»
    /// (اللام تبتلع ألف «ال»). نقبلها، ونرفض ما يلتصق به حرف بعده أو
    /// قبله غير ذلك، فلا يطابق «الشباب» داخل «الشبابية».
    private static func arabicMention(_ name: String) -> NSRegularExpression? {
        let trimmed = name.trimmingCharacters(in: .whitespaces)
        guard !trimmed.isEmpty else { return nil }
        let escaped = NSRegularExpression.escapedPattern(for: trimmed)
        let forms: String
        if trimmed.hasPrefix("ال"), trimmed.count > 2 {
            let core = NSRegularExpression.escapedPattern(for: String(trimmed.dropFirst(2)))
            forms = "(?:[وفبك]?\(escaped)|[وف]?لل\(core))"
        } else {
            forms = "(?:[وفبكل]?\(escaped))"
        }
        return try? NSRegularExpression(pattern: "(?<![\\p{L}\\p{M}])\(forms)(?![\\p{L}\\p{M}])")
    }

    private static func englishMention(_ name: String) -> NSRegularExpression? {
        let trimmed = name.trimmingCharacters(in: .whitespaces)
        guard trimmed.count >= 4, trimmed.contains(where: { $0.isASCII && $0.isLetter }) else { return nil }
        let escaped = NSRegularExpression.escapedPattern(for: trimmed)
        return try? NSRegularExpression(pattern: "(?<![\\p{L}])\(escaped)(?![\\p{L}])",
                                        options: [.caseInsensitive])
    }
}

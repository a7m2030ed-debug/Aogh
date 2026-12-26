import Foundation
import Observation

/// بطولات في قائمة الاختيار لا يغطيها ESPN أصلاً: كأس السوبر السعودي ودوري يلو
/// والدوري المصري ودوري أدنوك ودوري نجوم قطر. كان من يختارها لا يرى لها
/// مباراة واحدة، ومنها نهائي السوبر بين النصر والأهلي.
///
/// نأخذها من TheSportsDB: أقرب مباراة قادمة تعطي رقم الجولة، ثم الجولة كاملة
/// والتي بعدها والتي قبلها. والكؤوس القصيرة (السوبر) موسمها كله في طلب واحد.
/// وما لم يُضف هناك بعد — يتأخّر النهائي غالباً — نأخذه من صفحته في ويكيبيديا.
/// التحميل في الخلفية: جدول اليوم لا ينتظره. نسخة مطابقة لـ ExtraMatches.kt.
@MainActor
@Observable
final class ExtraMatches {

    static let shared = ExtraMatches()

    private struct Source: Sendable {
        let id: String
        let league: String
        let name: String
        var cup = false
        var wiki: [String] = []
        /// دوري في ESPN فيه فرق البطولة، شعاراتها لما لا شعار له من ويكيبيديا.
        var logos: String? = nil
    }

    private static let sources: [Source] = [
        Source(id: "saudicups", league: "5650", name: "Saudi Super Cup", cup: true,
               wiki: ["Saudi_Super_Cup_final", "Saudi_Super_Cup"], logos: "ksa.1"),
        Source(id: "yelo", league: "5627", name: "Saudi First Division"),
        Source(id: "egypt", league: "4829", name: "Egyptian Premier League"),
        Source(id: "adnoc", league: "4678", name: "UAE Pro League"),
        Source(id: "qsl", league: "4663", name: "Qatar Stars League"),
    ]

    private static let api = "https://www.thesportsdb.com/api/v1/json/123/"

    /// partial: أحد المصدرين لم يردّ (حدّ الطلبات مثلاً)، فيعاد السؤال بعد دقيقتين.
    private var loaded: [String: (at: Date, matches: [Match], partial: Bool)] = [:]
    private var task: Task<Void, Never>?

    /// مباريات يوم من هذه البطولات، مما وصل حتى الآن.
    func forDay(_ day: Date) -> [Match] {
        let start = KTDate.startOfDay(day)
        let end = KTDate.adding(days: 1, to: start)
        return loaded.values.flatMap { $0.matches }.filter { match in
            guard let kickoff = match.kickoff else { return false }
            return kickoff >= start && kickoff < end
        }
    }

    /// يحدّث في الخلفية ما انتهت صلاحيته. لا ينتظره أحد.
    func refresh() {
        if let task, !task.isCancelled, running { return }
        let now = Date()
        let stale = Self.sources.filter { source in
            guard let done = loaded[source.id] else { return true }
            return now.timeIntervalSince(done.at) > (done.partial ? 120 : Self.maxAge(done.matches, now: now))
        }
        guard !stale.isEmpty else { return }
        running = true
        task = Task { [weak self] in
            for source in stale {
                let fresh = await Self.fetch(source)
                guard let self else { return }
                if let fresh {
                    let old = self.loaded[source.id]?.matches
                    // ما وصل من قبل لا يُمحى إن ردّ أحد المصدرين هذه المرة فقط
                    let kept = fresh.partial && fresh.matches.isEmpty ? (old ?? []) : fresh.matches
                    self.loaded[source.id] = (Date(), kept, fresh.partial)
                    if old != kept { self.version += 1 }
                }
            }
            self?.running = false
        }
    }

    private var running = false
    /// يتغيّر كلما وصلت مباريات جديدة.
    private(set) var version = 0

    /// المباراة نفسها من مصدرين؟ اليوم والفريقان، بأي ترتيب.
    nonisolated static func sameFixture(_ a: Match, _ b: Match) -> Bool {
        guard let ka = a.kickoff, let kb = b.kickoff, abs(ka.timeIntervalSince(kb)) <= 36 * 3600 else { return false }
        return Set([key(a.homeName), key(a.awayName)]) == Set([key(b.homeName), key(b.awayName)])
    }

    nonisolated private static func key(_ name: String) -> String {
        ArabicNames.team(name, enabled: true).lowercased()
            .components(separatedBy: CharacterSet.alphanumerics.inverted)
            .filter { !$0.isEmpty }
            .joined(separator: " ")
    }

    /// يوم فيه مباراة جارية أو قريبة يُحدَّث كل خمس دقائق، وغيره كل ساعة.
    private static func maxAge(_ matches: [Match], now: Date) -> TimeInterval {
        let busy = matches.contains { match in
            guard let kickoff = match.kickoff else { return false }
            return match.isLive || (now > kickoff.addingTimeInterval(-30 * 60) && now < kickoff.addingTimeInterval(3 * 3600))
        }
        return busy ? 5 * 60 : 60 * 60
    }

    // MARK: - الشبكة

    private static var bodies: [String: (Date, Data)] = [:]

    /// TheSportsDB من باب صور اللاعبين نفسه (تمهّل واحد)، مع نسخة محفوظة لمدة.
    private static func get(_ text: String, maxAge: TimeInterval) async -> Data? {
        if let hit = bodies[text], Date().timeIntervalSince(hit.0) < maxAge { return hit.1 }
        guard let url = URL(string: text) else { return nil }
        let data: Data?
        if text.contains("thesportsdb.com") {
            data = await PlayerPhotos.fetch(url)
        } else {
            var request = URLRequest(url: url, timeoutInterval: 12)
            request.setValue("KoraTime/1.0 (football app)", forHTTPHeaderField: "User-Agent")
            let result = try? await URLSession.shared.data(for: request)
            let status = (result?.1 as? HTTPURLResponse)?.statusCode
            // صفحة غير موجودة (موسم لم تُكتب صفحته بعد) جواب نهائي لا عطل: نص فارغ
            data = status == 200 ? result?.0 : status == 404 ? Data() : nil
        }
        if let data { bodies[text] = (Date(), data) }
        return data ?? bodies[text]?.1
    }

    private static func events(_ data: Data?) -> [[String: Any]]? {
        guard let data, let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return nil }
        return (root["events"] as? [[String: Any]]) ?? (root["results"] as? [[String: Any]]) ?? []
    }

    private static func text(_ event: [String: Any], _ key: String) -> String? {
        let value: String?
        if let string = event[key] as? String { value = string }
        else if let number = event[key] as? NSNumber { value = number.stringValue }
        else { value = nil }
        guard let trimmed = value?.trimmingCharacters(in: .whitespaces), !trimmed.isEmpty,
              trimmed.lowercased() != "null" else { return nil }
        return trimmed
    }

    /// المباريات، ومعها «أحد المصدرين لم يردّ». nil: لا شيء من أيٍّ منهما.
    private static func fetch(_ source: Source) async -> (matches: [Match], partial: Bool)? {
        let events = source.cup ? await cupEvents(source) : await leagueEvents(source)
        // TheSportsDB إن لم يردّ (حدّ الطلبات) لا يمنع صفحة ويكيبيديا: فيها النهائي
        if events == nil && source.wiki.isEmpty { return nil }
        let list = events ?? []
        let matches = list.compactMap { convert($0, source) }
        guard !source.wiki.isEmpty else { return (matches, false) }
        // ما ليس في TheSportsDB بعد، من ويكيبيديا، بشعارات الفريقين من مبارياته السابقة
        var badges = await espnLogos(source.logos)
        for match in matches {
            if let badge = match.homeBadge { badges[key(match.homeName)] = badge }
            if let badge = match.awayBadge { badges[key(match.awayName)] = badge }
        }
        let season = list.lazy.compactMap { text($0, "strSeason").map { String($0.prefix(4)) } }.first
            ?? String(Calendar.current.component(.year, from: Date()))
        var wiki: [Match] = []
        var wikiFailed = false
        for page in source.wiki {
            guard let data = await get("https://en.wikipedia.org/w/index.php?title=\(season)_\(page)&action=raw", maxAge: 300),
                  let body = String(data: data, encoding: .utf8) else { wikiFailed = true; continue }
            for (index, box) in WikiBoxes.parse(body).enumerated() {
                wiki.append(box.match(id: "wiki-\(source.id)-\(season)-\(page)-\(index)", competition: source.name,
                                      badges: badges, key: key))
            }
        }
        var extra: [Match] = []
        for candidate in wiki where !matches.contains(where: { sameFixture($0, candidate) })
            && !extra.contains(where: { sameFixture($0, candidate) }) {
            extra.append(candidate)
        }
        if events == nil && wikiFailed { return nil }
        return (matches + extra, events == nil || wikiFailed)
    }

    /// شعارات فرق دوري من ESPN باسم الفريق، تُحفظ يوماً.
    private static func espnLogos(_ league: String?) async -> [String: URL] {
        guard let league,
              let data = await get("https://site.api.espn.com/apis/site/v2/sports/soccer/\(league)/teams", maxAge: 86_400),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let sport = (root["sports"] as? [[String: Any]])?.first,
              let found = (sport["leagues"] as? [[String: Any]])?.first,
              let teams = found["teams"] as? [[String: Any]] else { return [:] }
        var logos: [String: URL] = [:]
        for item in teams {
            guard let team = item["team"] as? [String: Any],
                  let name = text(team, "displayName"),
                  let href = (team["logos"] as? [[String: Any]])?.first.flatMap({ text($0, "href") }),
                  let url = URL(string: href) else { continue }
            logos[key(name)] = url
        }
        return logos
    }

    private static func cupEvents(_ source: Source) async -> [[String: Any]]? {
        guard let data = await get("\(api)lookupleague.php?id=\(source.league)", maxAge: 86_400),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let league = (root["leagues"] as? [[String: Any]])?.first,
              let season = text(league, "strCurrentSeason") else { return nil }
        return events(await get("\(api)eventsseason.php?id=\(source.league)&s=\(season)", maxAge: 300))
    }

    private static func leagueEvents(_ source: Source) async -> [[String: Any]]? {
        var next = events(await get("\(api)eventsnextleague.php?id=\(source.league)", maxAge: 3 * 3600))?.first
        if next == nil {
            next = events(await get("\(api)eventspastleague.php?id=\(source.league)", maxAge: 3 * 3600))?.first
        }
        guard let next, let round = text(next, "intRound").flatMap({ Int($0) }),
              let season = text(next, "strSeason")?.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) else { return nil }
        var all: [[String: Any]] = []
        var seen = Set<String>()
        for r in [round, round + 1, round - 1] where r >= 1 {
            let age: TimeInterval = r == round ? 300 : 3 * 3600
            for event in events(await get("\(api)eventsround.php?id=\(source.league)&r=\(r)&s=\(season)", maxAge: age)) ?? [] {
                let id = text(event, "idEvent") ?? UUID().uuidString
                if seen.insert(id).inserted { all.append(event) }
            }
        }
        return all
    }

    private static func smallURL(_ raw: String?) -> URL? {
        raw.map(PlayerPhotos.small).flatMap(URL.init(string:))
    }

    private static func convert(_ event: [String: Any], _ source: Source) -> Match? {
        guard let home = text(event, "strHomeTeam"), let away = text(event, "strAwayTeam") else { return nil }
        let kickoff = KTDate.combine(day: text(event, "dateEvent"), time: text(event, "strTime"))
        let homeScore = text(event, "intHomeScore").flatMap { Int($0) }
        let awayScore = text(event, "intAwayScore").flatMap { Int($0) }
        let raw = (text(event, "strStatus") ?? "").uppercased()
        let now = Date()
        let started = kickoff.map { now >= $0 } ?? false
        let scored = homeScore != nil && awayScore != nil
        let status: Match.Status
        if text(event, "strPostponed") == "yes" || ["PST", "POSTPONED", "SUSP"].contains(raw) {
            status = .postponed
        } else if ["CANC", "CANCELLED", "ABD", "ABANDONED", "AWD", "WO"].contains(raw) {
            status = .canceled
        } else if ["FT", "AET", "PEN", "AP", "MATCH FINISHED", "FINISHED"].contains(raw) {
            status = .finished
        } else if ["1H", "2H", "HT", "ET", "BT", "P", "LIVE", "IN PROGRESS"].contains(raw) {
            status = .live
        } else if scored, started, let kickoff, now > kickoff.addingTimeInterval(2 * 3600) {
            // المصدر المجاني لا يحدّث الحالة أثناء المباراة: نتيجة بعد ساعتين = انتهت
            status = .finished
        } else if scored, started {
            status = .live
        } else {
            status = .scheduled
        }
        let played = status == .live || status == .finished
        return Match(
            id: "tsdb-" + (text(event, "idEvent") ?? "\(home)-\(away)-\(text(event, "dateEvent") ?? "")"),
            kickoff: kickoff,
            homeName: home,
            awayName: away,
            homeBadge: smallURL(text(event, "strHomeTeamBadge")),
            awayBadge: smallURL(text(event, "strAwayTeamBadge")),
            homeScore: played ? homeScore : nil,
            awayScore: played ? awayScore : nil,
            status: status,
            progress: status == .live ? text(event, "strProgress").map { "\($0)′" } : nil,
            competition: source.name,
            competitionID: "tsdb-\(source.league)",
            competitionBadge: smallURL(text(event, "strLeagueBadge")),
            venue: text(event, "strVenue"),
            round: nil
        )
    }
}

/// مربّعات المباريات في صفحات ويكيبيديا ({{Football box …}}): التاريخ والساعة
/// بفارقها عن UTC، والفريقان، والنتيجة إن كُتبت، والملعب.
enum WikiBoxes {

    struct Box {
        let kickoff: Date?
        let home: String
        let away: String
        let homeScore: Int?
        let awayScore: Int?
        let venue: String?

        func match(id: String, competition: String, badges: [String: URL], key: (String) -> String) -> Match {
            let now = Date()
            let scored = homeScore != nil && awayScore != nil
            let status: Match.Status
            if scored, let kickoff, now > kickoff.addingTimeInterval(2 * 3600) { status = .finished }
            else if scored { status = .live }
            else { status = .scheduled }
            return Match(id: id, kickoff: kickoff, homeName: home, awayName: away,
                         homeBadge: badges[key(home)], awayBadge: badges[key(away)],
                         homeScore: homeScore, awayScore: awayScore, status: status, progress: nil,
                         competition: competition, competitionID: nil, competitionBadge: nil,
                         venue: venue, round: nil)
        }
    }

    static func parse(_ text: String) -> [Box] {
        let chars = Array(text)
        // حرفاً حرفاً، فتبقى المواضع مطابقة للنص الأصلي
        let lower = chars.map { $0.lowercased() }
        let marker = "{{football box".map { String($0) }
        var boxes: [Box] = []
        var i = 0
        while i + marker.count <= lower.count {
            guard Array(lower[i..<(i + marker.count)]) == marker else { i += 1; continue }
            let end = closing(chars, i)
            let body = String(chars[(i + 2)..<max(i + 2, end)])
            i = max(end, i + 1)
            let fields = fields(body)
            guard let home = team(fields["team1"]), let away = team(fields["team2"]) else { continue }
            let score = plain(fields["score"] ?? "")
            let found = score.range(of: #"(\d+)\s*[–—-]\s*(\d+)"#, options: .regularExpression).map { String(score[$0]) }
            let numbers = found?.components(separatedBy: CharacterSet.decimalDigits.inverted).compactMap { Int($0) } ?? []
            boxes.append(Box(
                kickoff: kickoff(fields["date"], fields["time"]),
                home: home, away: away,
                homeScore: numbers.count == 2 ? numbers[0] : nil,
                awayScore: numbers.count == 2 ? numbers[1] : nil,
                venue: fields["stadium"].map(plain).flatMap { $0.isEmpty ? nil : $0 }
            ))
        }
        return boxes
    }

    /// نهاية القالب مع ما بداخله من قوالب.
    private static func closing(_ text: [Character], _ start: Int) -> Int {
        var depth = 0
        var i = start
        while i < text.count - 1 {
            if text[i] == "{" && text[i + 1] == "{" { depth += 1; i += 2; continue }
            if text[i] == "}" && text[i + 1] == "}" {
                depth -= 1; i += 2
                if depth == 0 { return i - 2 }
                continue
            }
            i += 1
        }
        return text.count
    }

    /// الحقول في المستوى الأعلى فقط: «|» داخل [[…]] أو {{…}} ليست فاصلاً.
    private static func fields(_ body: String) -> [String: String] {
        let chars = Array(body)
        var parts: [String] = []
        var current = ""
        var depth = 0
        var i = 0
        while i < chars.count {
            let pair = i + 1 < chars.count ? String(chars[i...i + 1]) : ""
            if pair == "{{" || pair == "[[" { depth += 1; current += pair; i += 2; continue }
            if pair == "}}" || pair == "]]" { depth -= 1; current += pair; i += 2; continue }
            if chars[i] == "|" && depth == 0 { parts.append(current); current = "" }
            else { current.append(chars[i]) }
            i += 1
        }
        parts.append(current)
        var out: [String: String] = [:]
        for part in parts {
            guard let eq = part.firstIndex(of: "=") else { continue }
            out[part[..<eq].trimmingCharacters(in: .whitespacesAndNewlines).lowercased()] =
                part[part.index(after: eq)...].trimmingCharacters(in: .whitespacesAndNewlines)
        }
        return out
    }

    /// نص بلا روابط ولا قوالب ولا تعليقات: [[A|B]] ← B، [[A]] ← A.
    private static func plain(_ value: String) -> String {
        var text = value
        let rules: [(String, String)] = [
            (#"<!--[\s\S]*?-->"#, ""),
            (#"<ref[^>]*/>|<ref[^>]*>[\s\S]*?</ref>"#, ""),
            (#"\{\{[^{}]*\}\}"#, ""),
            (#"\[\[(?:[^|\]]*\|)?([^\]]*)\]\]"#, "$1"),
            (#"<[^>]+>"#, ""),
        ]
        for (pattern, template) in rules {
            text = text.replacingOccurrences(of: pattern, with: template, options: .regularExpression)
        }
        return text.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private static func team(_ value: String?) -> String? {
        guard let value else { return nil }
        let name = plain(value).components(separatedBy: .whitespacesAndNewlines).filter { !$0.isEmpty }.joined(separator: " ")
        return name.isEmpty ? nil : name
    }

    /// {{Start date|2026|12|23}} و«19:00 [[UTC+03:00…|AST]]» ← لحظة بتوقيت UTC.
    private static func kickoff(_ date: String?, _ time: String?) -> Date? {
        func groups(_ pattern: String, _ source: String) -> [String]? {
            guard let regex = try? NSRegularExpression(pattern: pattern, options: [.caseInsensitive]),
                  let found = regex.firstMatch(in: source, range: NSRange(source.startIndex..., in: source)) else { return nil }
            return (0..<found.numberOfRanges).map { index in
                Range(found.range(at: index), in: source).map { String(source[$0]) } ?? ""
            }
        }
        guard let day = groups(#"\{\{\s*start date\s*\|\s*(\d{4})\s*\|\s*(\d{1,2})\s*\|\s*(\d{1,2})"#, date ?? "") else { return nil }
        let clock = groups(#"(\d{1,2}):(\d{2})"#, time ?? "")
        let offset = groups(#"UTC\s*([+−-])\s*(\d{1,2})(?::(\d{2}))?"#, time ?? "")
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "UTC")!
        var parts = DateComponents()
        parts.year = Int(day[1]); parts.month = Int(day[2]); parts.day = Int(day[3])
        parts.hour = clock.flatMap { Int($0[1]) } ?? 12
        parts.minute = clock.flatMap { Int($0[2]) } ?? 0
        guard var moment = calendar.date(from: parts) else { return nil }
        if clock != nil, let offset {
            let minutes = (Int(offset[2]) ?? 0) * 60 + (Int(offset[3]) ?? 0)
            moment.addTimeInterval(TimeInterval((offset[1] == "+" ? -1 : 1) * minutes * 60))
        }
        return moment
    }
}

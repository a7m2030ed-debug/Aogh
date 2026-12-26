import Foundation

// MARK: - تفاصيل المباراة: التشكيلة والأحداث والإحصائيات وآخر المباريات
//
// كلها من صفحة ملخّص المباراة في ESPN (نفس مصدر الجدول)، بطلب واحد. المسار
// soccer/all يقبل أي بطولة. التشكيلة الرسمية تُعلن قبل البداية بساعة تقريباً؛
// وقبلها نعرض «تشكيلة متوقعة» من آخر مباراة لعبها كل فريق، ونكتب ذلك صراحة.
// نسخة مطابقة لـ MatchDetail.kt في أندرويد.

struct LineupPlayer: Hashable {
    let id: String
    let name: String
    let shortName: String
    let number: String?
    let position: String
    let place: Int
    var subbedIn: Bool
    var subbedOut: Bool
    var goals: Int
    var ownGoals: Int
    var yellow: Int
    var red: Int
}

struct PredictedSource: Hashable {
    let opponent: String
    let date: Date?
}

struct TeamLineup: Hashable {
    let teamID: String
    let formation: String?
    var starters: [LineupPlayer]
    var subs: [LineupPlayer]
    /// لون قميص الفريق كما ترسله ESPN (hex بلا #).
    let color: String?
    /// للمتوقعة: الخصم وتاريخ المباراة التي أُخذت منها.
    var predictedFrom: PredictedSource?

    var isPredicted: Bool { predictedFrom != nil }
}

enum MatchEventKind: Hashable {
    case goal, penaltyGoal, ownGoal, penaltyMissed, yellow, red, substitution
}

struct MatchEvent: Hashable {
    let minute: String
    let kind: MatchEventKind
    let isHome: Bool
    let player: String
    /// صانع الهدف، أو اللاعب الخارج في التبديل.
    let other: String?
    /// رقما اللاعبين في ESPN: بهما يُعرض اسماهما بالعربية.
    var playerID: String? = nil
    var otherID: String? = nil
}

struct StatLine: Hashable {
    let key: String
    let home: String
    let away: String
    let homeValue: Double
    let awayValue: Double
}

struct FormGame: Hashable {
    let result: String
    let opponent: String
    let opponentLogo: URL?
    let score: String
    let date: Date?
    let competition: String?
}

/// معلومات المباراة: الملعب والحضور والحكم، كما يرسلها المصدر.
struct MatchInfo: Hashable {
    let venue: String?
    let city: String?
    let attendance: Int?
    let referee: String?
}

struct HeadToHeadGame: Hashable {
    let date: Date?
    let homeName: String
    let awayName: String
    let homeLogo: URL?
    let awayLogo: URL?
    let homeScore: Int?
    let awayScore: Int?
}

/// المواجهات السابقة من جهة مضيف هذه المباراة: فوزه، التعادل، فوز ضيفه.
struct HeadToHead: Hashable {
    let homeWins: Int
    let draws: Int
    let awayWins: Int
    let games: [HeadToHeadGame]
}

struct StandingRow: Hashable {
    let teamID: String
    let name: String
    let logo: URL?
    let rank: Int
    let played: Int
    let goalDiff: String
    let points: Int
}

struct TopPlayer: Hashable {
    let player: LineupPlayer
    let goals: Int?
    let assists: Int?
    let appearances: Int?
}

/// «أهم اللاعبين» لكل فريق في كل خط: 0 الهجوم، 1 الوسط، 2 الدفاع.
struct TopPlayers: Hashable {
    let home: [TopPlayer?]
    let away: [TopPlayer?]
}

struct MatchDetailData {
    let eventID: String
    let home: TeamLineup?
    let away: TeamLineup?
    let events: [MatchEvent]
    let stats: [StatLine]
    let homeForm: [FormGame]
    let awayForm: [FormGame]
    /// النتيجة والحالة المحدّثة، لتتغيّر الصفحة المفتوحة مع المباراة الجارية.
    let homeScore: Int?
    let awayScore: Int?
    let status: Match.Status?
    let clock: String?
    /// بيانات الرأس، لفتح مباراة برقمها وحده (لقطات الفحص الآلي).
    let homeName: String?
    let awayName: String?
    let homeLogo: URL?
    let awayLogo: URL?
    let kickoff: Date?
    let competition: String?
    let homeID: String?
    let awayID: String?
    let info: MatchInfo?
    let headToHead: HeadToHead?
    /// ترتيب المجموعة التي فيها الفريقان (أو الدوري كاملاً).
    let standings: [StandingRow]
    /// رمز البطولة في ESPN (ksa.1) للقناة الناقلة، ورقم الملعب لاسمه العربي وسعته.
    var leagueSlug: String? = nil
    var venueID: String? = nil
    var topPlayers: TopPlayers? = nil
}

private typealias JSON = [String: Any]

private extension Dictionary where Key == String, Value == Any {
    func obj(_ key: String) -> JSON? { self[key] as? JSON }

    func arr(_ key: String) -> [JSON] {
        (self[key] as? [Any])?.compactMap { $0 as? JSON } ?? []
    }

    func str(_ key: String) -> String? {
        if let text = self[key] as? String {
            let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
            return trimmed.isEmpty || trimmed.lowercased() == "null" ? nil : trimmed
        }
        if let number = self[key] as? NSNumber { return number.stringValue }
        return nil
    }

    func flag(_ key: String) -> Bool { (self[key] as? Bool) ?? false }

    func number(_ key: String) -> Double? {
        if let value = self[key] as? NSNumber { return value.doubleValue }
        if let text = self[key] as? String { return Double(text) }
        return nil
    }
}

enum MatchDetailLoader {

    private static let summary = "https://site.api.espn.com/apis/site/v2/sports/soccer/all/summary?event="

    /// رقم مباراة ESPN من معرّف الجدول، أو nil لمصدر آخر.
    static func espnID(_ match: Match) -> String? {
        guard match.id.hasPrefix("espn-") else { return nil }
        let id = String(match.id.dropFirst(5))
        return !id.isEmpty && id.allSatisfy(\.isNumber) ? id : nil
    }

    private static func fetch(_ id: String, maxAge: TimeInterval) async throws -> JSON {
        guard let url = URL(string: summary + id) else { throw KTError.badURL(summary + id) }
        let data = try await HTTPClient.shared.data(from: url, maxAge: maxAge)
        guard let root = try JSONSerialization.jsonObject(with: data) as? JSON else {
            throw KTError.decoding("summary")
        }
        return root
    }

    /// [previous] تفاصيل سابقة للمباراة نفسها: التشكيلة المتوقعة لا تتغيّر بين
    /// تحديث وآخر، فلا نعيد جلب مباريات الفريقين السابقة كل نصف دقيقة.
    /// [extras] false: المباراة وحدها بطلب واحد لتظهر الصفحة فوراً؛ ثم تُطلب ثانيةً
    /// بها لتضاف التشكيلة المتوقعة وأهم اللاعبين دون انتظارها.
    static func load(eventID: String, kickoff: Date?, live: Bool, previous: MatchDetailData?,
                     extras: Bool = true) async throws -> MatchDetailData {
        let root = try await fetch(eventID, maxAge: live ? 20 : 120)

        let competition = root.obj("header")?.arr("competitions").first
        let competitors = competition?.arr("competitors") ?? []
        let homeSide = competitors.first { $0.str("homeAway") == "home" }
        let awaySide = competitors.first { $0.str("homeAway") == "away" }
        let homeID = homeSide?.str("id")
        let awayID = awaySide?.str("id")
        let start = kickoff ?? espnDate(competition?.str("date"))
        // أهم اللاعبين بالتوازي مع التشكيلة المتوقعة، ومرة واحدة لكل مباراة
        let slug = root.obj("header")?.obj("league")?.str("slug")
        async let topTask = topPlayers(reusing: previous?.eventID == eventID ? previous?.topPlayers : nil,
                                       enabled: extras, slug: slug, homeID: homeID, awayID: awayID)

        let state = competition?.obj("status")?.obj("type")?.str("state")
        let status: Match.Status?
        switch state {
        case "in": status = .live
        case "post": status = .finished
        case "pre": status = .scheduled
        default: status = nil
        }
        let played = status == .live || status == .finished

        let rosters = root.arr("rosters")
        func actual(_ teamID: String?) -> TeamLineup? {
            guard let roster = rosters.first(where: { $0.obj("team")?.str("id") == teamID }),
                  let found = lineup(roster), found.starters.count >= 11 else { return nil }
            return found
        }
        var home = actual(homeID)
        var away = actual(awayID)

        let form = root.arr("lastFiveGames")
        func formOf(_ teamID: String?) -> [JSON] {
            form.first(where: { $0.obj("team")?.str("id") == teamID })?.arr("events") ?? []
        }

        // لا تشكيلة رسمية بعد: نأخذ تشكيلة كل فريق في آخر مباراة لعبها
        if extras, !played, home == nil || away == nil {
            let reuse = previous?.eventID == eventID ? previous : nil
            if home == nil, let kept = reuse?.home, kept.isPredicted { home = kept }
            if away == nil, let kept = reuse?.away, kept.isPredicted { away = kept }
            let (needHome, needAway) = (home == nil, away == nil)
            let (homeGames, awayGames) = (formOf(homeID), formOf(awayID))
            // الفريقان معاً: بلا رقم فريق تعود predicted فوراً بلا طلب
            async let homeGuess = predicted(needHome ? homeID : nil, games: homeGames, kickoff: start, eventID: eventID)
            async let awayGuess = predicted(needAway ? awayID : nil, games: awayGames, kickoff: start, eventID: eventID)
            if let guess = await homeGuess { home = guess }
            if let guess = await awayGuess { away = guess }
        }

        let top = await topTask

        let clock = competition?.obj("status")?.str("displayClock")
        return MatchDetailData(
            eventID: eventID,
            home: home,
            away: away,
            events: events(root, homeID: homeID),
            stats: stats(root, homeID: homeID, awayID: awayID),
            homeForm: formOf(homeID).compactMap { formGame($0, teamID: homeID) }.reversed(),
            awayForm: formOf(awayID).compactMap { formGame($0, teamID: awayID) }.reversed(),
            homeScore: played ? homeSide?.str("score").flatMap { Int($0) } : nil,
            awayScore: played ? awaySide?.str("score").flatMap { Int($0) } : nil,
            status: status,
            clock: status == .live && clock != "0'" ? clock : nil,
            homeName: homeSide?.obj("team")?.str("displayName"),
            awayName: awaySide?.obj("team")?.str("displayName"),
            homeLogo: homeSide?.obj("team").flatMap { logo($0) },
            awayLogo: awaySide?.obj("team").flatMap { logo($0) },
            kickoff: start,
            competition: root.obj("header")?.obj("league")?.str("name"),
            homeID: homeID,
            awayID: awayID,
            info: info(root),
            headToHead: headToHead(root, homeID: homeID),
            standings: standings(root, homeID: homeID, awayID: awayID),
            leagueSlug: slug,
            venueID: root.obj("gameInfo")?.obj("venue")?.str("id"),
            topPlayers: top
        )
    }

    /// من قائمة كل فريق في ESPN وأرقام لاعبيه هذا الموسم: الهدّاف، وأكثر لاعب وسط
    /// مساهمةً، وأكثر مدافع مشاركةً.
    private static func topPlayers(reusing: TopPlayers?, enabled: Bool, slug: String?,
                                   homeID: String?, awayID: String?) async -> TopPlayers? {
        if let reusing { return reusing }
        guard enabled, let slug else { return nil }
        async let home = team(slug: slug, id: homeID)
        async let away = team(slug: slug, id: awayID)
        guard let homeTop = await home, let awayTop = await away,
              (homeTop + awayTop).contains(where: { $0 != nil }) else { return nil }
        return TopPlayers(home: homeTop, away: awayTop)
    }

    private static func team(slug: String, id: String?) async -> [TopPlayer?]? {
        guard let id else { return [nil, nil, nil] }
        guard let url = URL(string: "https://site.api.espn.com/apis/site/v2/sports/soccer/\(slug)/teams/\(id)/roster"),
              let data = try? await HTTPClient.shared.data(from: url, maxAge: 12 * 3600),
              let root = (try? JSONSerialization.jsonObject(with: data)) as? JSON else { return nil }
        let all: [TopPlayer] = root.arr("athletes").compactMap { athlete in
            guard let name = athlete.str("displayName") else { return nil }
            var stats: [String: Int] = [:]
            for category in athlete.obj("statistics")?.obj("splits")?.arr("categories") ?? [] {
                for stat in category.arr("stats") {
                    if let key = stat.str("name"), let value = stat.number("value") { stats[key] = Int(value) }
                }
            }
            let last = athlete.str("lastName")
            let player = LineupPlayer(
                id: athlete.str("id") ?? name,
                name: name,
                shortName: (last.map { $0.count <= 14 } ?? false) ? last! : (athlete.str("shortName") ?? name),
                number: athlete.str("jersey"),
                position: athlete.obj("position")?.str("abbreviation") ?? "",
                place: 0, subbedIn: false, subbedOut: false, goals: 0, ownGoals: 0, yellow: 0, red: 0
            )
            return TopPlayer(player: player, goals: stats["totalGoals"], assists: stats["goalAssists"],
                             appearances: stats["appearances"])
        }
        func best(_ letter: String, _ score: (TopPlayer) -> Int) -> TopPlayer? {
            all.filter { $0.player.position.uppercased().hasPrefix(letter) }
                .max { (score($0), $0.appearances ?? 0) < (score($1), $1.appearances ?? 0) }
        }
        return [
            best("F") { ($0.goals ?? 0) * 100 + ($0.assists ?? 0) },
            best("M") { ($0.goals ?? 0) + ($0.assists ?? 0) },
            best("D") { $0.appearances ?? 0 }
        ]
    }

    private static func info(_ root: JSON) -> MatchInfo? {
        guard let game = root.obj("gameInfo") else { return nil }
        let venue = game.obj("venue")
        let name = venue?.str("fullName")
        // المصدر يكتب أحياناً اسم ملعب في خانة المدينة
        let city = venue?.obj("address")?.str("city").flatMap { city -> String? in
            if city.localizedCaseInsensitiveContains("stadium") { return nil }
            if let name, name.localizedCaseInsensitiveContains(city) { return nil }
            return city
        }
        let attendance = game.number("attendance").map { Int($0) }.flatMap { $0 > 0 ? $0 : nil }
        let referee = game.arr("officials").first.flatMap { $0.str("displayName") ?? $0.str("fullName") }
        if name == nil && attendance == nil && referee == nil { return nil }
        return MatchInfo(venue: name, city: city, attendance: attendance, referee: referee)
    }

    /// آخر المواجهات بين الفريقين، الأحدث أولاً، وحصيلتها من جهة المضيف.
    private static func headToHead(_ root: JSON, homeID: String?) -> HeadToHead? {
        let series = root.arr("seasonseries")
        guard let block = series.first(where: { $0.str("type") == "head-to-head" }) ?? series.first else { return nil }
        var games: [(game: HeadToHeadGame, ourHomeAtHome: Bool)] = []
        for event in block.arr("events") {
            let sides = event.arr("competitors")
            guard let home = sides.first(where: { $0.str("homeAway") == "home" }),
                  let away = sides.first(where: { $0.str("homeAway") == "away" }) else { continue }
            let done = event.obj("statusType")?.flag("completed") == true || event.str("status") == "post"
            guard done else { continue }
            let game = HeadToHeadGame(
                date: espnDate(event.str("date")),
                homeName: home.obj("team")?.str("displayName") ?? "",
                awayName: away.obj("team")?.str("displayName") ?? "",
                homeLogo: home.obj("team").flatMap { logo($0) },
                awayLogo: away.obj("team").flatMap { logo($0) },
                homeScore: home.str("score").flatMap { Int($0) },
                awayScore: away.str("score").flatMap { Int($0) }
            )
            games.append((game: game, ourHomeAtHome: home.obj("team")?.str("id") == homeID))
        }
        guard !games.isEmpty else { return nil }
        games.sort { ($0.game.date ?? .distantPast) > ($1.game.date ?? .distantPast) }

        var wins = 0
        var draws = 0
        var losses = 0
        for entry in games {
            guard let homeScore = entry.game.homeScore, let awayScore = entry.game.awayScore else { continue }
            let ours = entry.ourHomeAtHome ? homeScore : awayScore
            let theirs = entry.ourHomeAtHome ? awayScore : homeScore
            if ours > theirs { wins += 1 } else if ours < theirs { losses += 1 } else { draws += 1 }
        }
        return HeadToHead(homeWins: wins, draws: draws, awayWins: losses, games: games.map(\.game))
    }

    /// ترتيب المجموعة التي فيها أحد الفريقين، أو أول مجموعة.
    private static func standings(_ root: JSON, homeID: String?, awayID: String?) -> [StandingRow] {
        let groups = root.obj("standings")?.arr("groups") ?? []
        func entries(_ group: JSON) -> [JSON] { group.obj("standings")?.arr("entries") ?? [] }
        let chosen = groups.first { group in
            entries(group).contains { $0.str("id") == homeID || $0.str("id") == awayID }
        } ?? groups.first
        guard let group = chosen else { return [] }
        let rows: [StandingRow] = entries(group).compactMap { entry -> StandingRow? in
            guard let id = entry.str("id") else { return nil }
            var stats: [String: String] = [:]
            for stat in entry.arr("stats") {
                if let name = stat.str("name") { stats[name] = stat.str("displayValue") ?? stat.str("value") ?? "" }
            }
            func whole(_ key: String) -> Int { stats[key].flatMap { Double($0) }.map { Int($0) } ?? 0 }
            let logoURL = entry.arr("logo").first?.str("href") ?? entry.str("logo")
            return StandingRow(
                teamID: id,
                name: entry.str("team") ?? "",
                logo: logoURL.flatMap { URL(string: $0) },
                rank: whole("rank"),
                played: whole("gamesPlayed"),
                goalDiff: stats["pointDifferential"] ?? "",
                points: whole("points")
            )
        }
        return rows.sorted { ($0.rank > 0 ? $0.rank : Int.max) < ($1.rank > 0 ? $1.rank : Int.max) }
    }

    private static func logo(_ team: JSON) -> URL? {
        (team.str("logo") ?? team.arr("logos").first?.str("href")).flatMap { URL(string: $0) }
    }

    /// مباراة كاملة من صفحة ملخّصها، لفتحها برقمها وحده.
    static func match(eventID: String) async throws -> Match {
        let detail = try await load(eventID: eventID, kickoff: nil, live: false, previous: nil)
        return Match(
            id: "espn-" + eventID,
            kickoff: detail.kickoff,
            homeName: detail.homeName ?? "",
            awayName: detail.awayName ?? "",
            homeBadge: detail.homeLogo,
            awayBadge: detail.awayLogo,
            homeScore: detail.homeScore,
            awayScore: detail.awayScore,
            status: detail.status ?? .scheduled,
            progress: detail.clock,
            competition: detail.competition ?? "",
            competitionID: nil,
            competitionBadge: nil,
            venue: nil,
            round: nil
        )
    }

    /// تشكيلة الفريق في آخر مباراة لعبها قبل هذه، أو nil إن لم تتوفر.
    private static func predicted(_ teamID: String?, games: [JSON], kickoff: Date?, eventID: String) async -> TeamLineup? {
        guard let teamID else { return nil }
        let candidates = games.compactMap { game -> (JSON, Date)? in
            guard game.str("id") != eventID, let date = espnDate(game.str("gameDate")) else { return nil }
            if let kickoff, date >= kickoff { return nil }
            return (game, date)
        }
        guard let latest = candidates.max(by: { $0.1 < $1.1 }) else { return nil }
        let (game, date) = latest
        guard let id = game.str("id"),
              let root = try? await fetch(id, maxAge: 6 * 3600),
              let roster = root.arr("rosters").first(where: { $0.obj("team")?.str("id") == teamID }),
              var found = lineup(roster), found.starters.count >= 11
        else { return nil }

        // في المتوقعة لا معنى لأهداف وبطاقات وتبديلات المباراة السابقة
        func clean(_ list: [LineupPlayer]) -> [LineupPlayer] {
            list.map {
                var player = $0
                player.subbedIn = false
                player.subbedOut = false
                player.goals = 0
                player.ownGoals = 0
                player.yellow = 0
                player.red = 0
                return player
            }
        }
        found.starters = clean(found.starters)
        found.subs = clean(found.subs)
        found.predictedFrom = PredictedSource(opponent: game.obj("opponent")?.str("displayName") ?? "", date: date)
        return found
    }

    private static func lineup(_ roster: JSON) -> TeamLineup? {
        guard let teamID = roster.obj("team")?.str("id") else { return nil }
        var starters: [LineupPlayer] = []
        var subs: [LineupPlayer] = []
        for entry in roster.arr("roster") {
            guard let athlete = entry.obj("athlete"), let name = athlete.str("displayName") else { continue }
            var stats: [String: Int] = [:]
            for stat in entry.arr("stats") {
                if let key = stat.str("name") { stats[key] = Int(stat.number("value") ?? 0) }
            }
            let last = athlete.str("lastName").flatMap { $0.count <= 14 ? $0 : nil }
            let player = LineupPlayer(
                id: athlete.str("id") ?? name,
                name: name,
                shortName: last ?? athlete.str("shortName") ?? name,
                number: entry.str("jersey"),
                position: entry.obj("position")?.str("abbreviation") ?? "",
                place: entry.str("formationPlace").flatMap { Int($0) } ?? 0,
                subbedIn: entry.flag("subbedIn"),
                subbedOut: entry.flag("subbedOut"),
                goals: stats["totalGoals"] ?? 0,
                ownGoals: stats["ownGoals"] ?? 0,
                yellow: stats["yellowCards"] ?? 0,
                red: stats["redCards"] ?? 0
            )
            if entry.flag("starter") { starters.append(player) } else { subs.append(player) }
        }
        return TeamLineup(
            teamID: teamID,
            formation: roster.str("formation"),
            starters: starters.sorted { $0.place < $1.place },
            subs: subs.sorted {
                if $0.subbedIn != $1.subbedIn { return $0.subbedIn }
                return (Int($0.number ?? "") ?? 99) < (Int($1.number ?? "") ?? 99)
            },
            color: roster.obj("team")?.str("color"),
            predictedFrom: nil
        )
    }

    private static func events(_ root: JSON, homeID: String?) -> [MatchEvent] {
        root.arr("keyEvents").compactMap { event -> MatchEvent? in
            let type = (event.obj("type")?.str("type") ?? "").lowercased()
            let kind: MatchEventKind
            if type.contains("own-goal") || type.contains("own goal") {
                kind = .ownGoal
            } else if type.contains("penalty"), type.contains("miss") || type.contains("saved") {
                kind = .penaltyMissed
            } else if type.contains("penalty"), type.contains("scored") {
                kind = .penaltyGoal
            } else if type.hasPrefix("goal") {
                kind = .goal
            } else if type.contains("yellow"), type.contains("red") {
                kind = .red
            } else if type.contains("red-card") || type == "red card" {
                kind = .red
            } else if type.contains("yellow") {
                kind = .yellow
            } else if type.contains("substitution") {
                kind = .substitution
            } else {
                return nil
            }
            let people: [(id: String?, name: String)] = event.arr("participants").compactMap { item in
                guard let athlete = item.obj("athlete"), let name = athlete.str("displayName") else { return nil }
                return (athlete.str("id"), name)
            }
            guard let player = people.first else { return nil }
            // علامة اتجاه لاتيني حولها: بدونها تظهر «'87» بدل «87'» في الواجهة العربية
            let minute = event.obj("clock")?.str("displayValue").map { "\u{200E}\($0)\u{200E}" } ?? ""
            return MatchEvent(
                minute: minute,
                kind: kind,
                isHome: event.obj("team")?.str("id") == homeID,
                player: player.name,
                other: people.count > 1 ? people[1].name : nil,
                playerID: player.id,
                otherID: people.count > 1 ? people[1].id : nil
            )
        }
    }

    /// الإحصائيات المهمّة بترتيب ثابت؛ ما لم يرسله المصدر يُسقط.
    private static let statKeys = [
        "possessionPct", "totalShots", "shotsOnTarget", "wonCorners",
        "foulsCommitted", "offsides", "saves", "yellowCards", "redCards"
    ]

    private static func stats(_ root: JSON, homeID: String?, awayID: String?) -> [StatLine] {
        let teams = root.obj("boxscore")?.arr("teams") ?? []
        func of(_ id: String?) -> [String: String]? {
            guard let team = teams.first(where: { $0.obj("team")?.str("id") == id }) else { return nil }
            var table: [String: String] = [:]
            for stat in team.arr("statistics") {
                if let key = stat.str("name"), let value = stat.str("displayValue") { table[key] = value }
            }
            return table
        }
        guard let home = of(homeID), let away = of(awayID) else { return [] }
        return statKeys.compactMap { key -> StatLine? in
            guard let h = home[key], let a = away[key], let hv = Double(h), let av = Double(a) else { return nil }
            if key == "possessionPct" {
                return StatLine(key: key, home: "\(Int(hv))%", away: "\(Int(av))%", homeValue: hv, awayValue: av)
            }
            return StatLine(key: key, home: h, away: a, homeValue: hv, awayValue: av)
        }
    }

    private static func formGame(_ game: JSON, teamID: String?) -> FormGame? {
        guard let result = game.str("gameResult") else { return nil }
        let isHome = game.str("homeTeamId") == teamID
        let score: String
        if let home = game.str("homeTeamScore"), let away = game.str("awayTeamScore") {
            score = isHome ? "\(home) - \(away)" : "\(away) - \(home)"
        } else {
            score = game.str("score") ?? ""
        }
        return FormGame(
            result: result.uppercased(),
            opponent: game.obj("opponent")?.str("displayName") ?? "",
            opponentLogo: game.obj("opponent")?.str("logo").flatMap { URL(string: $0) },
            score: score,
            date: espnDate(game.str("gameDate")),
            competition: game.str("leagueName")
        )
    }

    /// "2026-12-17T14:45Z" بلا ثوانٍ، والمحلّل المشترك يريدها.
    static func espnDate(_ raw: String?) -> Date? {
        guard var value = raw else { return nil }
        if value.count == 17, value.hasSuffix("Z") { value = String(value.dropLast()) + ":00Z" }
        return KTDate.parseUTC(value)
    }
}

/// يوزّع لاعبي الأساس على خطوط الملعب: الحارس ثم الدفاع ثم الوسط ثم الهجوم.
///
/// أعداد الخطوط من الخطة (4-2-3-1 مثلاً)، ومن يقف في أي خط من مركزه: كل مركز له
/// عمق، فيُرتَّب اللاعبون بالعمق ويُملأ كل خط بعدده. وداخل الخط من يمين الفريق
/// ليساره بحسب جهة المركز، والطرفي (ظهير، جناح) أبعد من القلب المائل.
enum FormationLayout {

    private static func depth(_ position: String) -> Int {
        let p = position.uppercased()
        if p == "G" || p == "GK" { return 0 }
        if p.hasPrefix("CD") || p == "CB" || p == "LB" || p == "RB" || p.hasSuffix("WB") || p.hasPrefix("SW") { return 1 }
        if p.hasPrefix("DM") { return 2 }
        if p.hasPrefix("CM") || p == "LM" || p == "RM" || p == "M" { return 3 }
        if p.hasPrefix("AM") || p == "LW" || p == "RW" { return 4 }
        if p.hasPrefix("F") || p.hasPrefix("CF") || ["ST", "LF", "RF", "S"].contains(p) { return 5 }
        return 3
    }

    private static func side(_ position: String) -> Int {
        let p = position.uppercased()
        if p.hasSuffix("-R") { return 1 }
        if p.hasSuffix("-L") { return -1 }
        if p.hasPrefix("R"), p.count <= 3 { return 2 }
        if p.hasPrefix("L"), p.count <= 3 { return -2 }
        return 0
    }

    /// الخطوط من الحارس إلى الهجوم، وكل خط من يمين الفريق إلى يساره.
    static func rows(_ lineup: TeamLineup) -> [[LineupPlayer]] {
        let starters = lineup.starters
        let ordered = starters.sorted {
            let (a, b) = (depth($0.position), depth($1.position))
            return a != b ? a < b : $0.place < $1.place
        }
        guard let keeper = ordered.first else { return [] }
        let outfield = Array(ordered.dropFirst())

        let counts = (lineup.formation ?? "").split(separator: "-").compactMap { Int($0.trimmingCharacters(in: .whitespaces)) }
        var lines: [[LineupPlayer]] = []
        if !counts.isEmpty, counts.reduce(0, +) == outfield.count {
            var index = 0
            for count in counts {
                lines.append(Array(outfield[index..<(index + count)]))
                index += count
            }
        } else {
            // خطة غير معروفة: نجمّع بالعمق نفسه
            let grouped = Dictionary(grouping: outfield) { depth($0.position) }
            lines = grouped.keys.sorted().compactMap { grouped[$0] }
        }
        return [[keeper]] + lines.map { line in
            line.sorted {
                let (a, b) = (side($0.position), side($1.position))
                return a != b ? a > b : $0.place < $1.place
            }
        }
    }
}

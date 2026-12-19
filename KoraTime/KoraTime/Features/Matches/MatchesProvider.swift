import Foundation

protocol MatchesProviding {
    /// مباريات يوم واحد بتوقيت جهاز المستخدم.
    func matches(on day: Date) async throws -> [Match]
    var attribution: String { get }
}

// MARK: - TheSportsDB (يعمل بدون تسجيل)

struct SportsDBProvider: MatchesProviding {

    let apiKey: String

    var attribution: String { L.s("attribution_sportsdb") }

    private struct Response: Decodable {
        let events: [Event]?
    }

    private struct Event: Decodable {
        let idEvent: LooseString?
        let strLeague: LooseString?
        let idLeague: LooseString?
        let strLeagueBadge: LooseString?
        let strHomeTeam: LooseString?
        let strAwayTeam: LooseString?
        let strHomeTeamBadge: LooseString?
        let strAwayTeamBadge: LooseString?
        let intHomeScore: LooseString?
        let intAwayScore: LooseString?
        let dateEvent: LooseString?
        let strTime: LooseString?
        let strTimestamp: LooseString?
        let strStatus: LooseString?
        let strPostponed: LooseString?
        let strVenue: LooseString?
        let intRound: LooseString?
        let strSport: LooseString?
    }

    func matches(on day: Date) async throws -> [Match] {
        let key = apiKey.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !key.isEmpty else { throw KTError.missingKey(L.s("sportsdb_key")) }

        var components = URLComponents(string: "https://www.thesportsdb.com/api/v1/json/\(key)/eventsday.php")
        components?.queryItems = [
            URLQueryItem(name: "d", value: KTDate.apiDay.string(from: day)),
            URLQueryItem(name: "s", value: "Soccer")
        ]
        guard let url = components?.url else { throw KTError.badURL("TheSportsDB") }

        let isToday = KTDate.isSameDay(day, Date())
        let response = try await HTTPClient.shared.decode(
            Response.self,
            from: url,
            maxAge: isToday ? 45 : 60 * 30,
            revalidate: isToday
        )

        let events = response.events ?? []
        return events.compactMap { convert($0) }
    }

    private func convert(_ event: Event) -> Match? {
        guard let home = event.strHomeTeam?.value,
              let away = event.strAwayTeam?.value else { return nil }
        if let sport = event.strSport?.value, sport.caseInsensitiveCompare("Soccer") != .orderedSame {
            return nil
        }

        let kickoff = KTDate.parseUTC(event.strTimestamp?.value)
            ?? KTDate.combine(day: event.dateEvent?.value, time: event.strTime?.value)

        let rawStatus = event.strStatus?.value
        let homeScore = event.intHomeScore?.intValue
        let awayScore = event.intAwayScore?.intValue

        let status = MatchStatusResolver.resolve(
            raw: rawStatus,
            postponed: event.strPostponed?.value,
            kickoff: kickoff
        )

        let identifier = event.idEvent?.value ?? "\(home)-\(away)-\(event.dateEvent?.value ?? "")"

        return Match(
            id: identifier,
            kickoff: kickoff,
            homeName: home,
            awayName: away,
            homeBadge: event.strHomeTeamBadge?.urlValue,
            awayBadge: event.strAwayTeamBadge?.urlValue,
            homeScore: homeScore,
            awayScore: awayScore,
            status: status,
            progress: MatchStatusResolver.progressText(raw: rawStatus, status: status),
            competition: event.strLeague?.value ?? L.s("other_competitions"),
            competitionID: event.idLeague?.value,
            competitionBadge: event.strLeagueBadge?.urlValue,
            venue: event.strVenue?.value,
            round: event.intRound?.value
        )
    }
}

// MARK: - football-data.org (يحتاج مفتاحاً مجانياً)

struct FootballDataProvider: MatchesProviding {

    let token: String

    var attribution: String { L.s("attribution_footballdata") }

    private struct Response: Decodable {
        let matches: [Fixture]?
    }

    private struct Fixture: Decodable {
        struct Competition: Decodable {
            let id: Int?
            let name: String?
            let emblem: String?
        }
        struct Team: Decodable {
            let name: String?
            let shortName: String?
            let crest: String?
        }
        struct Score: Decodable {
            struct Pair: Decodable {
                let home: Int?
                let away: Int?
            }
            let fullTime: Pair?
            let halfTime: Pair?
        }

        let id: Int?
        let utcDate: String?
        let status: String?
        let matchday: Int?
        let competition: Competition?
        let homeTeam: Team?
        let awayTeam: Team?
        let score: Score?
    }

    func matches(on day: Date) async throws -> [Match] {
        let key = token.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !key.isEmpty else { throw KTError.missingKey(L.s("footballdata_key")) }

        let stamp = KTDate.apiDay.string(from: day)
        var components = URLComponents(string: "https://api.football-data.org/v4/matches")
        components?.queryItems = [
            URLQueryItem(name: "dateFrom", value: stamp),
            URLQueryItem(name: "dateTo", value: stamp)
        ]
        guard let url = components?.url else { throw KTError.badURL("football-data.org") }

        let isToday = KTDate.isSameDay(day, Date())
        let response = try await HTTPClient.shared.decode(
            Response.self,
            from: url,
            headers: ["X-Auth-Token": key],
            maxAge: isToday ? 45 : 60 * 30,
            revalidate: isToday
        )

        return (response.matches ?? []).compactMap { convert($0) }
    }

    private func convert(_ fixture: Fixture) -> Match? {
        guard let home = fixture.homeTeam?.shortName ?? fixture.homeTeam?.name,
              let away = fixture.awayTeam?.shortName ?? fixture.awayTeam?.name else { return nil }

        let status: Match.Status
        switch (fixture.status ?? "").uppercased() {
        case "IN_PLAY", "PAUSED", "LIVE":
            status = .live
        case "FINISHED", "AWARDED":
            status = .finished
        case "POSTPONED", "SUSPENDED":
            status = .postponed
        case "CANCELLED", "CANCELED":
            status = .canceled
        default:
            status = .scheduled
        }

        let progress: String?
        switch (fixture.status ?? "").uppercased() {
        case "PAUSED": progress = L.s("half_time")
        case "IN_PLAY": progress = L.s("status_in_play")
        default: progress = nil
        }

        return Match(
            id: fixture.id.map(String.init) ?? "\(home)-\(away)-\(fixture.utcDate ?? "")",
            kickoff: KTDate.parseUTC(fixture.utcDate),
            homeName: home,
            awayName: away,
            homeBadge: fixture.homeTeam?.crest.flatMap(URL.init(string:)),
            awayBadge: fixture.awayTeam?.crest.flatMap(URL.init(string:)),
            homeScore: fixture.score?.fullTime?.home,
            awayScore: fixture.score?.fullTime?.away,
            status: status,
            progress: progress,
            competition: fixture.competition?.name ?? L.s("other_competitions"),
            competitionID: fixture.competition?.id.map(String.init),
            competitionBadge: fixture.competition?.emblem.flatMap(URL.init(string:)),
            venue: nil,
            round: fixture.matchday.map(String.init)
        )
    }
}

// MARK: - قراءة الحالة

enum MatchStatusResolver {

    static func resolve(raw: String?, postponed: String?, kickoff: Date?) -> Match.Status {
        if let postponed = postponed, postponed.lowercased() == "yes" { return .postponed }

        let code = (raw ?? "").trimmingCharacters(in: .whitespaces).uppercased()

        if ["FT", "AET", "PEN", "MATCH FINISHED", "FINISHED", "ENDED", "AWARDED"].contains(code) {
            return .finished
        }
        if code.contains("POSTPON") { return .postponed }
        if code.contains("CANCEL") || code.contains("ABANDON") { return .canceled }
        if ["1H", "2H", "HT", "ET", "BT", "P", "LIVE", "IN PLAY", "INPLAY", "PAUSED"].contains(code) {
            return .live
        }
        if let minute = Int(code.prefix(while: { $0.isNumber })), minute > 0, minute <= 130 {
            return .live
        }

        // لا حالة صريحة من المصدر: نعتمد على وقت البداية.
        guard let kickoff = kickoff else { return .scheduled }
        let elapsed = Date().timeIntervalSince(kickoff)
        if elapsed < 0 { return .scheduled }
        if elapsed > 2.6 * 3600 { return .finished }
        return .live
    }

    static func progressText(raw: String?, status: Match.Status) -> String? {
        guard status == .live else { return nil }
        let code = (raw ?? "").trimmingCharacters(in: .whitespaces).uppercased()
        switch code {
        case "1H": return L.s("half_first")
        case "2H": return L.s("half_second")
        case "HT": return L.s("half_time")
        case "ET": return L.s("extra_time")
        case "PEN", "P": return L.s("penalties")
        case "": return nil
        default:
            if Int(code.prefix(while: { $0.isNumber })) != nil {
                return "\(code)′"
            }
            return nil
        }
    }
}

// MARK: - ESPN (الجدول كاملاً بلا مفتاح)

/// ESPN — جدول اليوم كاملاً بلا مفتاح ولا تسجيل: دوري روشن وكأس الملك ودوري
/// أبطال آسيا للنخبة وآسيا ٢ والدوريات الأوروبية، مع النتائج المباشرة.
///
/// واجهة عامة غير موثّقة رسمياً: قد تتغيّر أو تُغلق دون إنذار. لذلك تبقى
/// مصادر أخرى بعدها شبكةَ أمان، ولا يعتمد عليها شيء غير هذا النوع.
///
/// نقطة scorepanel تُرجع مباريات اليوم مجمّعة تحت بطولاتها بأسمائها، في طلب
/// واحد. وESPN يقسم الأيام بتوقيت نيويورك، فاليوم المحلّي (السعودي مثلاً)
/// يمتدّ على يومين عنده: نطلبهما ونُبقي ما يقع داخل يومنا.
struct EspnProvider: MatchesProviding {

    var attribution: String { L.s("attribution_espn") }

    private static let base = "https://site.api.espn.com/apis/site/v2/sports/soccer/scorepanel?dates="

    /// شعارات البطولات المهمّة؛ نقطة scorepanel لا تُرسلها.
    private static let logos: [String: Int] = [
        "ksa.1": 2488, "afc.champions": 2200, "afc.cup": 2243,
        "uefa.champions": 2, "uefa.europa": 2310, "uefa.europa.conf": 20296,
        "uefa.nations": 2395, "eng.1": 23, "esp.1": 15, "ita.1": 12,
        "ger.1": 10, "fra.1": 9, "eng.fa": 40, "eng.league_cup": 41,
        "esp.copa_del_rey": 80, "ita.coppa_italia": 2192, "ger.dfb_pokal": 2061,
        "fra.coupe_de_france": 182, "caf.champions": 2391, "caf.nations": 76,
        "fifa.world": 4, "fifa.cwc": 1932, "fifa.friendly": 53,
        "por.1": 14, "ned.1": 11, "tur.1": 18, "usa.1": 19,
    ]

    private struct Panel: Decodable { let scores: [Group]? }
    private struct Group: Decodable {
        let leagues: [League]?
        let events: [Event]?
    }
    private struct League: Decodable {
        let name: LooseString?
        let slug: LooseString?
    }
    private struct Event: Decodable {
        let id: LooseString?
        let date: LooseString?
        let status: Status?
        let competitions: [Competition]?
        let venue: Venue?
    }
    private struct Status: Decodable {
        struct Kind: Decodable {
            let name: LooseString?
            let state: LooseString?
        }
        let displayClock: LooseString?
        let type: Kind?
    }
    private struct Competition: Decodable {
        let competitors: [Competitor]?
        let venue: Venue?
    }
    private struct Venue: Decodable {
        let fullName: LooseString?
        let displayName: LooseString?
    }
    private struct Competitor: Decodable {
        struct Team: Decodable {
            let displayName: LooseString?
            let name: LooseString?
            let logo: LooseString?
        }
        let homeAway: LooseString?
        let score: LooseString?
        let team: Team?
    }

    func matches(on day: Date) async throws -> [Match] {
        let start = KTDate.startOfDay(day)
        let end = KTDate.adding(days: 1, to: start)
        let isToday = KTDate.isSameDay(day, Date())

        let panels = try await withThrowingTaskGroup(of: Panel.self) { group in
            for stamp in Self.espnDays(start: start, end: end) {
                guard let url = URL(string: Self.base + stamp) else { throw KTError.badURL("ESPN") }
                group.addTask {
                    try await HTTPClient.shared.decode(
                        Panel.self,
                        from: url,
                        maxAge: isToday ? 45 : 60 * 30,
                        revalidate: isToday
                    )
                }
            }
            var collected: [Panel] = []
            for try await panel in group { collected.append(panel) }
            return collected
        }

        var seen = Set<String>()
        var result: [Match] = []
        for panel in panels {
            for group in panel.scores ?? [] {
                let league = group.leagues?.first
                let name = league?.name?.value ?? L.s("other_competitions")
                let slug = league?.slug?.value
                for event in group.events ?? [] {
                    guard let match = convert(event, competition: name, slug: slug),
                          let kickoff = match.kickoff,
                          kickoff >= start, kickoff < end,
                          seen.insert(match.id).inserted else { continue }
                    result.append(match)
                }
            }
        }
        return result
    }

    /// أيام ESPN (بتوقيت نيويورك) التي يقع عليها يومنا المحلّي.
    private static func espnDays(start: Date, end: Date) -> [String] {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.calendar = Calendar(identifier: .gregorian)
        formatter.timeZone = TimeZone(identifier: "America/New_York")
        formatter.dateFormat = "yyyyMMdd"
        let first = formatter.string(from: start)
        let last = formatter.string(from: end.addingTimeInterval(-1))
        return first == last ? [first] : [first, last]
    }

    private func convert(_ event: Event, competition: String, slug: String?) -> Match? {
        let game = event.competitions?.first
        let sides = game?.competitors ?? []
        guard let home = sides.first(where: { $0.homeAway?.value == "home" }) ?? sides.first,
              let away = sides.first(where: { $0.homeAway?.value == "away" }) ?? sides.dropFirst().first,
              let homeName = home.team?.displayName?.value ?? home.team?.name?.value,
              let awayName = away.team?.displayName?.value ?? away.team?.name?.value else { return nil }

        let code = (event.status?.type?.name?.value ?? "").uppercased()
        let state = (event.status?.type?.state?.value ?? "").lowercased()
        let status: Match.Status
        if code.contains("POSTPONED") || code.contains("DELAYED") {
            status = .postponed
        } else if code.contains("CANCEL") || code.contains("ABANDON") || code.contains("FORFEIT") {
            status = .canceled
        } else if state == "in" {
            status = .live
        } else if state == "post" {
            status = .finished
        } else {
            status = .scheduled
        }
        let played = status == .live || status == .finished

        // "2026-12-19T12:30Z" بلا ثوانٍ، والمحلّل المشترك يريدها
        var raw = event.date?.value
        if let value = raw, value.count == 17, value.hasSuffix("Z") {
            raw = String(value.dropLast()) + ":00Z"
        }

        let logo = slug.flatMap { Self.logos[$0] }
            .flatMap { URL(string: "https://a.espncdn.com/i/leaguelogos/soccer/500/\($0).png") }

        return Match(
            id: "espn-" + (event.id?.value ?? "\(homeName)-\(awayName)-\(raw ?? "")"),
            kickoff: KTDate.parseUTC(raw),
            homeName: homeName,
            awayName: awayName,
            homeBadge: home.team?.logo?.urlValue,
            awayBadge: away.team?.logo?.urlValue,
            homeScore: played ? home.score?.intValue : nil,
            awayScore: played ? away.score?.intValue : nil,
            status: status,
            progress: progressText(code: code, clock: event.status?.displayClock?.value, status: status),
            competition: competition,
            competitionID: slug.map { "espn-" + $0 },
            competitionBadge: logo,
            venue: game?.venue?.fullName?.value ?? event.venue?.displayName?.value,
            round: nil
        )
    }

    private func progressText(code: String, clock: String?, status: Match.Status) -> String? {
        guard status == .live else { return nil }
        var minute = clock?.replacingOccurrences(of: "'", with: "′")
        if minute == "0′" || minute?.isEmpty == true { minute = nil }
        if code.contains("HALFTIME") { return L.s("half_time") }
        if code.contains("SHOOTOUT") { return L.s("penalties") }
        if code.contains("OVERTIME") || code.contains("EXTRA") { return minute ?? L.s("extra_time") }
        return minute
    }
}

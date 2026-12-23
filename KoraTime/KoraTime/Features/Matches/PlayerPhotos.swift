import Foundation

/// صورة اللاعب وعلم بلده ومركزه بالكلمات، لبطاقات التشكيلة.
struct PlayerInfo: Sendable {
    let photo: URL?
    let flag: String?
    let position: String?
}

/// مدرب الفريق الآن: اسمه بالعربية (أو الإنجليزية) وصورته وعلم بلده.
struct CoachInfo: Sendable {
    let name: String
    let photo: URL?
    let flag: String?
}

/// الملعب بالعربية وسعته وبلده.
struct VenueInfo: Sendable {
    let name: String?
    let capacity: Int?
    let country: String?
}

/// يجمع صورة كل لاعب: صورة ESPN برقمه إن وُجدت، وإلا صورته من TheSportsDB
/// باسمه، وإلا صورة صفحته في ويكيبيديا، ومن TheSportsDB أيضاً جنسيته ومركزه. النتيجة تبقى في الذاكرة طوال تشغيل
/// التطبيق، فلا يُسأل عن اللاعب نفسه مرتين. نسخة مطابقة لـ PlayerPhotos.kt.
actor PlayerPhotos {

    static let shared = PlayerPhotos()

    private var cache: [String: PlayerInfo] = [:]
    private var running: [String: Task<PlayerInfo, Never>] = [:]
    // طلبات قليلة في وقت واحد: المصدر المجاني يرفض الكثرة
    private var permits = 3
    private var waiters: [CheckedContinuation<Void, Never>] = []

    private static let espnHeadshot = "https://a.espncdn.com/i/headshots/soccer/players/full/"
    private static let dbPrefix = "https://r2.thesportsdb.com/images/media/player/"
    private static let sharedMaxAge: TimeInterval = 12 * 60 * 60

    /// الملفات المُعدّة مسبقاً: ملف لكل مجموعة فرق (رقم الفريق باقي قسمته على
    /// shards)، فالتشكيلة تحمّل لاعبي فريقيها فقط لا كل لاعبي البطولات.
    private static let shards = 64
    private var tables: [String: [String: [String]]] = [:]
    private var tableFailedAt: [String: Date] = [:]
    private var tableTasks: [String: Task<[String: [String]]?, Never>] = [:]
    /// المدربون والملاعب والقنوات.
    private var extra: [String: Any]?
    private var extraFailedAt = Date.distantPast

    func info(for player: LineupPlayer, teamID: String? = nil) async -> PlayerInfo {
        if let hit = cache[player.id] { return hit }
        loadLookups()
        if let hit = cache[player.id] { return hit }
        // أولاً الملف المُعدّ مسبقاً لفريقه: فيه لاعبو كل فرق البطولات
        let ready = await fromShared(player, teamID: teamID)
        if let ready, !ready.needsLookup {
            cache[player.id] = ready.info
            return ready.info
        }
        if let hit = cache[player.id] { return hit }
        if let task = running[player.id] { return await task.value }
        // في الملف بلا صورة وTheSportsDB لم يُسأل عنه بعد: نسأله وحده، والعلم
        // والمركز من الملف
        let base = ready?.info
        let task = Task { await self.resolve(player, base: base) }
        running[player.id] = task
        let result = await task.value
        running[player.id] = nil
        return result
    }

    /// ما في الملف عن اللاعب، ومعه «يحتاج سؤال TheSportsDB من الجهاز؟».
    private func fromShared(_ player: LineupPlayer, teamID: String?) async -> (info: PlayerInfo, needsLookup: Bool)? {
        guard let entry = await players(teamID: teamID)?[player.id] else { return nil }
        func at(_ index: Int) -> String {
            index < entry.count ? entry[index].trimmingCharacters(in: .whitespaces) : ""
        }
        let raw = at(0)
        let photo: URL?
        if raw.isEmpty {
            photo = nil
        } else if raw == "e" {
            photo = URL(string: Self.small("\(Self.espnHeadshot)\(player.id).png"))
        } else if raw.hasPrefix("~") {
            photo = URL(string: Self.small(Self.dbPrefix + String(raw.dropFirst())))
        } else {
            photo = URL(string: Self.small(raw))
        }
        let detailed = at(2).isEmpty ? nil : Self.positionLabel(at(2))
        let general = at(3).isEmpty ? nil : Self.positionLabel(at(3))
        let info = PlayerInfo(
            photo: photo,
            flag: at(1).isEmpty ? nil : Self.flag(at(1)),
            position: detailed ?? Self.positionFromESPN(player.position) ?? general
        )
        return (info, raw.isEmpty && ["db", "dw"].contains(at(5)))
    }

    /// ملف فريقه. الملف الكامل القديم (أكثر من ١٠ م.ب) لم يعد احتياطاً: كان
    /// يُنزَّل كله كلما تعثّر ملف الفريق الصغير، فتتأخر صور التشكيلة كلها.
    private func players(teamID: String?) async -> [String: [String]]? {
        guard let teamID, let number = Int(teamID) else { return nil }
        return await table(String(format: "players-%02d.json", number % Self.shards))
    }

    /// يجهّز التشكيلة قبل فتحها: ملفا الفريقين، ثم صور كل لاعبيهما في ذاكرة
    /// الصور، فيظهر قسم التشكيلة وأحداث المباراة بصورها فوراً.
    func prefetch(_ lineups: [TeamLineup]) async {
        var urls: [URL] = []
        for lineup in lineups {
            for player in lineup.starters + lineup.subs {
                var photo = cache[player.id]?.photo
                if photo == nil { photo = await fromShared(player, teamID: lineup.teamID)?.info.photo }
                if let photo { urls.append(photo) }
            }
        }
        await withTaskGroup(of: Void.self) { group in
            for url in urls { group.addTask { _ = await ImageLoader.load(url) } }
        }
    }

    private func table(_ name: String) async -> [String: [String]]? {
        if let hit = tables[name] { return hit }
        if let failed = tableFailedAt[name], Date().timeIntervalSince(failed) < 120 { return nil }
        if let task = tableTasks[name] { return await task.value }
        let task = Task { await Self.decodePlayers(name) }
        tableTasks[name] = task
        let result = await task.value
        tableTasks[name] = nil
        if let result { tables[name] = result } else { tableFailedAt[name] = Date() }
        return result
    }

    private func section(_ key: String) async -> [String: Any]? {
        if extra == nil, Date().timeIntervalSince(extraFailedAt) >= 120 {
            if let data = await Self.published("teams-extra.json"),
               let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any] {
                extra = root
            } else {
                extraFailedAt = Date()
            }
        }
        return extra?[key] as? [String: Any]
    }

    private static func cell(_ row: [Any], _ index: Int) -> String {
        guard index < row.count else { return "" }
        if let text = row[index] as? String { return text.trimmingCharacters(in: .whitespaces) }
        if let number = row[index] as? NSNumber { return number.stringValue }
        return ""
    }

    /// مدرب الفريق برقمه في ESPN، من الملف المُعدّ مسبقاً.
    func coach(teamID: String?, arabic: Bool) async -> CoachInfo? {
        guard let teamID, let row = await section("coaches")?[teamID] as? [Any] else { return nil }
        let ar = Self.cell(row, 0), en = Self.cell(row, 1)
        let name = arabic ? (ar.isEmpty ? en : ar) : (en.isEmpty ? ar : en)
        guard !name.isEmpty else { return nil }
        let photo = Self.cell(row, 2), nationality = Self.cell(row, 3)
        return CoachInfo(name: name,
                         photo: photo.isEmpty ? nil : URL(string: Self.small(photo)),
                         flag: nationality.isEmpty ? nil : Self.flag(nationality))
    }

    func venue(id: String?) async -> VenueInfo? {
        guard let id, let row = await section("venues")?[id] as? [Any] else { return nil }
        let name = Self.cell(row, 0), country = Self.cell(row, 2)
        let capacity = Double(Self.cell(row, 1)).map { Int($0) }.flatMap { $0 > 0 ? $0 : nil }
        guard !name.isEmpty || capacity != nil || !country.isEmpty else { return nil }
        return VenueInfo(name: name.isEmpty ? nil : name, capacity: capacity, country: country.isEmpty ? nil : country)
    }

    /// القناة الناقلة في المنطقة العربية لبطولة (برمزها في ESPN).
    func tv(leagueSlug: String?) async -> String? {
        guard let leagueSlug, let text = await section("tv")?[leagueSlug] as? String else { return nil }
        let trimmed = text.trimmingCharacters(in: .whitespaces)
        return trimmed.isEmpty ? nil : trimmed
    }

    /// الأسماء العربية للاعبي الفريقين من ملفيهما: [رقم اللاعب: اسمه]، لأحداث
    /// المباراة. ما ليس فيها يبقى بالاسم الذي أرسله المصدر.
    func arabicNames(teamIDs: [String?]) async -> [String: String] {
        var names: [String: String] = [:]
        for teamID in teamIDs {
            guard let teamID, let number = Int(teamID),
                  let rows = await table(String(format: "players-%02d.json", number % Self.shards)) else { continue }
            for (id, row) in rows where row.count > 6 {
                let name = Self.withoutNote(row[6])
                if !name.isEmpty { names[id] = name }
            }
        }
        return names
    }

    /// «أندري سانتوس (لاعب كرة قدم مواليد 2004)» ← «أندري سانتوس»: تمييز صفحة ويكيبيديا لا جزء من الاسم.
    static func withoutNote(_ name: String) -> String {
        name.replacingOccurrences(of: "\\s*[(（][^)）]*[)）]", with: "", options: .regularExpression)
            .trimmingCharacters(in: .whitespaces)
    }

    /// الاسم المختصر: الكلمة الأخيرة، ومعها ما قبلها إن كانت «عبد» أو «أبو» ونحوها.
    static func shortArabic(_ full: String) -> String {
        let words = full.split(whereSeparator: { $0.isWhitespace }).map(String.init)
        guard words.count > 1 else { return full.trimmingCharacters(in: .whitespaces) }
        let joined: Set<String> = ["عبد", "أبو", "ابو", "بن", "ابن", "دي", "دا", "فان", "دو", "دل", "ديل", "لا", "لو", "آل"]
        return joined.contains(words[words.count - 2]) ? words.suffix(2).joined(separator: " ") : words[words.count - 1]
    }

    /// أسماء الفرق بالعربية التي ليست في قاموس التطبيق: [الاسم الإنجليزي: العربي].
    static func teamNames() async -> [String: String] {
        struct File: Decodable { let teams: [String: String] }
        guard let data = await published("team-names.json"),
              let decoded = try? JSONDecoder().decode(File.self, from: data) else { return [:] }
        return decoded.teams
    }

    private struct SharedFile: Decodable {
        let players: [String: [String]]
    }

    private static func decodePlayers(_ name: String) async -> [String: [String]]? {
        guard let data = await published(name),
              let decoded = try? JSONDecoder().decode(SharedFile.self, from: data) else { return nil }
        return decoded.players
    }

    /// ملف منشور باسمه: من الجهاز إن كان عمره أقل من ١٢ ساعة، وإلا من الشبكة.
    private static func published(_ name: String) async -> Data? {
        let file = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask).first?
            .appendingPathComponent(name)
        let modified = file
            .flatMap { try? FileManager.default.attributesOfItem(atPath: $0.path) }?[.modificationDate] as? Date
        var data: Data?
        if let file, let modified, Date().timeIntervalSince(modified) < sharedMaxAge {
            data = try? Data(contentsOf: file)
        }
        if data == nil, let url = LiveData.published(name),
           let result = try? await URLSession.shared.data(for: URLRequest(url: url, timeoutInterval: 20)),
           (result.1 as? HTTPURLResponse)?.statusCode == 200 {
            data = result.0
            if let file { try? result.0.write(to: file, options: .atomic) }
        }
        // بلا شبكة: النسخة القديمة خير من لا شيء
        if data == nil, let file { data = try? Data(contentsOf: file) }
        return data
    }

    private func acquire() async {
        if permits > 0 {
            permits -= 1
            return
        }
        await withCheckedContinuation { waiters.append($0) }
    }

    private func release() {
        if waiters.isEmpty {
            permits += 1
        } else {
            waiters.removeFirst().resume()
        }
    }

    /// `base` ما في الملف عن لاعب فُحص فيه ESPN وويكيبيديا: يبقى TheSportsDB وحده.
    private func resolve(_ player: LineupPlayer, base: PlayerInfo?) async -> PlayerInfo {
        await acquire()
        let numeric = base == nil && !player.id.isEmpty && player.id.allSatisfy(\.isNumber)
        let espn = numeric ? URL(string: "\(Self.espnHeadshot)\(player.id).png") : nil
        async let hasEspn = Self.exists(espn)
        async let found = Self.sportsDB(name: player.name)
        let (espnOK, db) = await (hasEspn, found)
        // ثالثاً صورة صفحته في ويكيبيديا، وفيها كثير من لاعبي الدوريات العربية
        var photo = espnOK ? espn.flatMap { URL(string: Self.small($0.absoluteString)) } : db?.photo
        // ولو كان في الملف: البحث من الجهاز يجد صفحات لم يصلها الملف بعد
        if photo == nil { photo = await Self.wikipedia(name: player.name) }
        release()

        let info = PlayerInfo(
            photo: photo,
            flag: db?.nationality.flatMap(Self.flag) ?? base?.flag,
            position: db?.position.flatMap(Self.positionLabel) ?? base?.position
                ?? Self.positionFromESPN(player.position)
        )
        // خطأ شبكة عابر لا يُحفظ، ليُعاد السؤال في المرة القادمة
        if info.photo != nil || db != nil {
            cache[player.id] = info
            saveLookup(player.id, info)
        }
        return info
    }

    // MARK: - ما سُئل عنه من الجهاز

    // يُحفظ في ملف، فلا تعود التشكيلة تنتظر الأسئلة نفسها في كل تشغيل
    private var lookups: [String: [String]] = [:]
    private var lookupsLoaded = false
    private static let lookupsFile = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask).first?
        .appendingPathComponent("player-lookups.json")

    private func loadLookups() {
        guard !lookupsLoaded else { return }
        lookupsLoaded = true
        guard let file = Self.lookupsFile,
              let modified = (try? FileManager.default.attributesOfItem(atPath: file.path))?[.modificationDate] as? Date,
              Date().timeIntervalSince(modified) < 14 * 86_400,
              let data = try? Data(contentsOf: file),
              let saved = try? JSONDecoder().decode([String: [String]].self, from: data) else { return }
        lookups = saved
        for (id, row) in saved where cache[id] == nil {
            func at(_ i: Int) -> String? { i < row.count && !row[i].isEmpty ? row[i] : nil }
            cache[id] = PlayerInfo(photo: at(0).map(Self.small).flatMap(URL.init(string:)), flag: at(1), position: at(2))
        }
    }

    private func saveLookup(_ id: String, _ info: PlayerInfo) {
        lookups[id] = [info.photo?.absoluteString ?? "", info.flag ?? "", info.position ?? ""]
        // أحدث ٤٠٠ لاعب تكفي: تشكيلات المباريات التي يفتحها المستخدم
        if lookups.count > 400, let first = lookups.keys.first { lookups[first] = nil }
        guard let file = Self.lookupsFile, let data = try? JSONEncoder().encode(lookups) else { return }
        try? data.write(to: file, options: .atomic)
    }

    // MARK: - الشبكة

    private struct DBPlayer: Sendable {
        let photo: URL?
        let nationality: String?
        let position: String?
    }

    private static func exists(_ url: URL?) async -> Bool {
        guard let url else { return false }
        var request = URLRequest(url: url, timeoutInterval: 8)
        request.httpMethod = "HEAD"
        guard let result = try? await URLSession.shared.data(for: request),
              let http = result.1 as? HTTPURLResponse else { return false }
        return http.statusCode == 200 && (http.mimeType ?? "").hasPrefix("image")
    }

    private static func sportsDB(name: String) async -> DBPlayer? {
        let want = tokens(name)
        var components = URLComponents(string: "https://www.thesportsdb.com/api/v1/json/123/searchplayers.php")
        components?.queryItems = [URLQueryItem(name: "p", value: name)]
        guard !want.isEmpty, let url = components?.url,
              let data = await fetch(url),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let list = root["player"] as? [[String: Any]] else { return nil }

        func text(_ item: [String: Any], _ key: String) -> String? {
            guard let value = (item[key] as? String)?.trimmingCharacters(in: .whitespaces), !value.isEmpty else { return nil }
            return value
        }
        let players = list.filter { text($0, "strSport")?.lowercased() == "soccer" }
        // الاسم نفسه أولاً، وإلا اسم فيه كل أجزاء اسمه. لا نأخذ أول نتيجة كيفما
        // كانت: «Ben White» كان يأتي بصورة «Benjamin Whiteman»
        let exact = players.first(where: { tokens(text($0, "strPlayer") ?? "") == want })
        let close = players.first(where: {
            let have = tokens(text($0, "strPlayer") ?? "")
            return have.isSuperset(of: want) || (have.count >= 2 && want.isSuperset(of: have))
        })
        guard let found = exact ?? close else { return nil }
        let photo = text(found, "strCutout") ?? text(found, "strRender") ?? text(found, "strThumb")
        return DBPlayer(photo: photo.map(small).flatMap(URL.init(string:)),
                        nationality: text(found, "strNationality"),
                        position: text(found, "strPosition"))
    }

    /// صورة أول صفحة لاعب كرة بالاسم، بشرط أن يكون اسمه كله في عنوانها.
    private static func wikipedia(name: String) async -> URL? {
        let want = tokens(name)
        var components = URLComponents(string: "https://en.wikipedia.org/w/api.php")
        components?.queryItems = [
            URLQueryItem(name: "action", value: "query"),
            URLQueryItem(name: "format", value: "json"),
            URLQueryItem(name: "generator", value: "search"),
            URLQueryItem(name: "gsrsearch", value: "\(name) footballer"),
            URLQueryItem(name: "gsrlimit", value: "1"),
            URLQueryItem(name: "gsrnamespace", value: "0"),
            URLQueryItem(name: "prop", value: "pageimages"),
            URLQueryItem(name: "piprop", value: "thumbnail"),
            URLQueryItem(name: "pithumbsize", value: "256"),
        ]
        guard !want.isEmpty, let url = components?.url,
              let data = await fetch(url),
              let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let pages = (root["query"] as? [String: Any])?["pages"] as? [String: Any],
              let page = pages.values.first as? [String: Any],
              tokens(page["title"] as? String ?? "").isSuperset(of: want),
              let source = (page["thumbnail"] as? [String: Any])?["source"] as? String else { return nil }
        return URL(string: source)
    }

    /// نص الصفحة، أو nil. إذا ردّ المصدر «طلبات كثيرة» (429) ننتظر ما يطلبه
    /// ونعيد حتى ثلاث مرات: التشكيلة تطلب أربعين لاعباً دفعة واحدة.
    /// صور TheSportsDB أصلية بأحجام كبيرة (قد تتجاوز ٥٠٠ كيلوبايت للاعب)، والمصدر
    /// يقدّم نسخة بعرض ٢٥٠ نقطة بإضافة ‎/small‎ — تكفي الدائرة الصغيرة وتصل أسرع.
    ///
    /// وكذلك صورة ESPN الكاملة (٦٠٠×٤٣٦، ٢٣٠–٣٠٠ ك.ب) يرسلها خادمها مصغّرة
    /// (~٢٠ ك.ب)، وأصل صورة ويكيميديا (قد يكون ميغابايتات) يرسل خادمها نسخة بعرض ٢٥٠.
    static func small(_ url: String) -> String {
        if url.hasPrefix(espnHeadshot) {
            let path = url.dropFirst("https://a.espncdn.com".count)
            return "https://a.espncdn.com/combiner/i?img=\(path)&w=200&h=145&scale=crop"
        }
        let commons = "https://upload.wikimedia.org/wikipedia/commons/"
        if url.hasPrefix(commons) {
            let rest = url.dropFirst(commons.count).split(separator: "?", maxSplits: 1).first ?? ""
            let parts = rest.split(separator: "/", omittingEmptySubsequences: false)
            let hex = CharacterSet(charactersIn: "0123456789abcdef")
            if parts.count == 3, parts[0].count == 1, parts[1].count == 2,
               parts[1].hasPrefix(parts[0]),
               (parts[0] + parts[1]).unicodeScalars.allSatisfy({ hex.contains($0) }),
               let ext = parts[2].split(separator: ".").last?.lowercased(),
               ["jpg", "jpeg", "png", "webp"].contains(ext) {
                return "\(commons)thumb/\(parts[0])/\(parts[1])/\(parts[2])/250px-\(parts[2])"
            }
        }
        guard url.contains("thesportsdb.com/images/"),
              !url.hasSuffix("/small"), !url.hasSuffix("/tiny"), !url.hasSuffix("/medium") else { return url }
        return url + "/small"
    }

    /// باب TheSportsDB للتطبيق كله (الصور ومباريات البطولات الإضافية) بتمهّل واحد.
    static func fetch(_ url: URL) async -> Data? {
        let host = url.host ?? ""
        if await HostGate.shared.isBlocked(host) { return nil }
        for attempt in 1...3 {
            if host.hasSuffix("thesportsdb.com") {
                let wait = await HostGate.shared.reserveSlot()
                if wait > 0 { try? await Task.sleep(nanoseconds: UInt64(wait * 1_000_000_000)) }
            }
            var request = URLRequest(url: url, timeoutInterval: 10)
            request.setValue("KoraTime/1.0 (football app)", forHTTPHeaderField: "User-Agent")
            guard let result = try? await URLSession.shared.data(for: request),
                  let http = result.1 as? HTTPURLResponse else { return nil }
            if http.statusCode == 200 { return result.0 }
            guard http.statusCode == 429 else { return nil }
            let asked = http.value(forHTTPHeaderField: "Retry-After")
                .flatMap { Int($0.trimmingCharacters(in: .whitespaces)) }
            let wait = asked ?? 3 * attempt
            if wait > 10 {
                // طلب انتظاراً طويلاً: نتركه حتى ينقضي بدل أن نطرق بابه
                await HostGate.shared.block(host, seconds: wait)
                return nil
            }
            try? await Task.sleep(nanoseconds: UInt64(max(wait, 1)) * 1_000_000_000)
        }
        return nil
    }

    /// أجزاء الاسم للمقارنة: بلا تشكيل ولا حالة أحرف ولا شَرطات، «Al-Dawsari» = «al dawsari».
    private static func tokens(_ text: String) -> Set<String> {
        let folded = text
            .folding(options: [.diacriticInsensitive, .caseInsensitive], locale: Locale(identifier: "en_US"))
            .lowercased()
        let parts = folded.split(whereSeparator: { !($0.isASCII && ($0.isLetter || $0.isNumber)) })
        return Set(parts.map(String.init))
    }

    // MARK: - العلم

    private static let aliases: [String: String] = [
        "ivory coast": "CI", "cote d'ivoire": "CI", "côte d'ivoire": "CI",
        "south korea": "KR", "korea republic": "KR", "korea": "KR", "north korea": "KP",
        "czech republic": "CZ", "czechia": "CZ", "dr congo": "CD", "congo dr": "CD",
        "democratic republic of the congo": "CD", "congo": "CG", "republic of ireland": "IE",
        "ireland": "IE", "bosnia-herzegovina": "BA", "bosnia and herzegovina": "BA",
        "usa": "US", "united states": "US", "cape verde": "CV", "cabo verde": "CV",
        "turkey": "TR", "türkiye": "TR", "russia": "RU", "iran": "IR", "syria": "SY",
        "palestine": "PS", "kosovo": "XK", "macedonia": "MK", "north macedonia": "MK",
        "gambia": "GM", "the gambia": "GM", "guinea-bissau": "GW", "curacao": "CW",
        "curaçao": "CW", "vietnam": "VN", "uae": "AE", "united arab emirates": "AE",
    ]

    private static let regions: [String: String] = {
        let english = Locale(identifier: "en_US")
        var table: [String: String] = [:]
        for region in Locale.Region.isoRegions {
            let code = region.identifier
            guard code.count == 2, code.allSatisfy(\.isLetter),
                  let name = english.localizedString(forRegionCode: code) else { continue }
            table[name.lowercased()] = code
        }
        return table
    }()

    /// «Senegal» ← 🇸🇳، وإنجلترا واسكتلندا وويلز بأعلامها الخاصة.
    private static func flag(_ nationality: String) -> String? {
        let key = nationality.trimmingCharacters(in: .whitespaces).lowercased()
        switch key {
        case "england": return "\u{1F3F4}\u{E0067}\u{E0062}\u{E0065}\u{E006E}\u{E0067}\u{E007F}"
        case "scotland": return "\u{1F3F4}\u{E0067}\u{E0062}\u{E0073}\u{E0063}\u{E0074}\u{E007F}"
        case "wales": return "\u{1F3F4}\u{E0067}\u{E0062}\u{E0077}\u{E006C}\u{E0073}\u{E007F}"
        case "northern ireland": return regionFlag("GB")
        default: break
        }
        guard let code = aliases[key] ?? regions[key] else { return nil }
        return regionFlag(code)
    }

    private static func regionFlag(_ code: String) -> String {
        String(String.UnicodeScalarView(code.uppercased().unicodeScalars.compactMap {
            UnicodeScalar(0x1F1E6 + $0.value - 65)
        }))
    }

    // MARK: - المركز

    private static let arabicPositions: [String: String] = [
        "goalkeeper": "حارس مرمى",
        "centre-back": "قلب الدفاع",
        "center-back": "قلب الدفاع",
        "defender": "مدافع",
        "left-back": "مدافع أيسر",
        "right-back": "مدافع أيمن",
        "left wing-back": "ظهير جناح أيسر",
        "right wing-back": "ظهير جناح أيمن",
        "defensive midfield": "وسط دفاعي",
        "central midfield": "لاعب الوسط المحور",
        "midfielder": "لاعب وسط",
        "attacking midfield": "وسط هجومي",
        "left midfield": "لاعب الوسط الجناح",
        "right midfield": "لاعب الوسط الجناح",
        "left winger": "جناح أيسر",
        "right winger": "جناح أيمن",
        "left wing": "جناح أيسر",
        "right wing": "جناح أيمن",
        "centre midfield": "لاعب الوسط المحور",
        "center midfield": "لاعب الوسط المحور",
        "wing-back": "ظهير جناح",
        "winger": "جناح",
        "second striker": "مهاجم ثانٍ",
        "centre-forward": "المهاجم الصريح",
        "center-forward": "المهاجم الصريح",
        "forward": "مهاجم",
        "striker": "المهاجم الصريح",
    ]

    private static func positionLabel(_ raw: String) -> String? {
        let key = raw.trimmingCharacters(in: .whitespaces).lowercased()
        if key.isEmpty || key == "manager" { return nil }
        return L.current == .ar ? (arabicPositions[key] ?? raw) : raw
    }

    /// رموز ESPN للأساسيين: G و CD-L و LB و DM و F…
    private static func positionFromESPN(_ code: String) -> String? {
        let base = (code.split(separator: "-").first.map(String.init) ?? code).uppercased()
        let english: String
        switch base {
        case "G", "GK": english = "Goalkeeper"
        case "CD", "CB", "SW": english = "Centre-Back"
        case "LB": english = "Left-Back"
        case "RB": english = "Right-Back"
        case "LWB": english = "Left Wing-Back"
        case "RWB": english = "Right Wing-Back"
        case "DM": english = "Defensive Midfield"
        case "CM": english = "Central Midfield"
        case "AM": english = "Attacking Midfield"
        case "LM": english = "Left Midfield"
        case "RM": english = "Right Midfield"
        case "LW": english = "Left Winger"
        case "RW": english = "Right Winger"
        case "F", "CF", "ST": english = "Centre-Forward"
        default: return nil
        }
        return positionLabel(english)
    }
}

/// TheSportsDB يقبل نحو ثلاثين طلباً في الدقيقة: موعد لكل طلب بفاصل ٢٫١ ثانية،
/// ومن طلب انتظاراً طويلاً نتركه حتى ينقضي.
private actor HostGate {
    static let shared = HostGate()

    private var next = Date.distantPast
    private var blocked: [String: Date] = [:]

    func isBlocked(_ host: String) -> Bool {
        (blocked[host] ?? .distantPast) > Date()
    }

    func block(_ host: String, seconds: Int) {
        blocked[host] = Date().addingTimeInterval(TimeInterval(seconds))
    }

    /// كم ينتظر الطلب قبل أن يُرسل.
    func reserveSlot() -> TimeInterval {
        let now = Date()
        let start = max(now, next)
        next = start.addingTimeInterval(2.1)
        return start.timeIntervalSince(now)
    }
}

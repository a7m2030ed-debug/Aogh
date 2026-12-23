import Foundation
import Observation

/// أسماء بقية الفرق (آلاف الفرق في كل البطولات) بالعربية، منشورة مع ملفات
/// اللاعبين. version يُراقَب: حين تصل الأسماء تُعاد كتابة المعروض بها.
@Observable
final class PublishedTeamNames: @unchecked Sendable {
    static let shared = PublishedTeamNames()
    private(set) var version = 0
    @ObservationIgnored private let lock = NSLock()
    @ObservationIgnored private var storage: [String: String] = [:]

    func name(for key: String) -> String? {
        _ = version
        lock.lock()
        defer { lock.unlock() }
        return storage[key]
    }

    @MainActor
    func set(_ names: [String: String]) {
        guard !names.isEmpty else { return }
        lock.lock()
        storage = names
        lock.unlock()
        version += 1
    }
}

/// تعريب أسماء الفرق والبطولات القادمة من واجهات البيانات الإنجليزية.
/// ما لا يوجد له مقابل يُعرض كما هو بدل أن يختفي.
enum ArabicNames {

    private struct Payload: Decodable {
        let leagues: [String: String]
        let teams: [String: String]
    }

    private static let payload: Payload = {
        guard let url = Bundle.main.url(forResource: "ar-names", withExtension: "json"),
              let data = try? Data(contentsOf: url),
              let decoded = try? JSONDecoder().decode(Payload.self, from: data) else {
            return Payload(leagues: [:], teams: [:])
        }
        return decoded
    }()

    private static let leagueIndex: [String: String] = {
        var index: [String: String] = [:]
        for (key, value) in payload.leagues { index[leagueKey(key)] = value }
        return index
    }()
    private static let teamIndex: [String: String] = normalizedIndex(payload.teams)

    private static func normalizedIndex(_ source: [String: String]) -> [String: String] {
        var index: [String: String] = [:]
        index.reserveCapacity(source.count * 2)
        for (key, value) in source {
            index[normalize(key)] = value
        }
        return index
    }

    /// يوحّد الشكل قبل المطابقة: حروف صغيرة، بلا "FC" و"SC" و"CF"، وبلا شرطات.
    private static func normalize(_ name: String) -> String {
        var text = name.lowercased()
        for noise in [" fc", "fc ", " f.c.", " sc", " cf ", " cf", " afc", " sfc", " club"] {
            text = text.replacingOccurrences(of: noise, with: " ")
        }
        text = text.replacingOccurrences(of: "-", with: " ")
        text = text.replacingOccurrences(of: ".", with: " ")
        text = text.components(separatedBy: .whitespacesAndNewlines)
            .filter { !$0.isEmpty }
            .joined(separator: " ")
        return text
    }

    static func team(_ name: String, enabled: Bool = true) -> String {
        guard enabled, !name.isEmpty else { return name }
        let key = normalize(name)
        return teamIndex[key] ?? PublishedTeamNames.shared.name(for: key) ?? name
    }

    /// أسماء الفرق المنشورة، بمفاتيح موحّدة كمفاتيح القاموس المضمَّن.
    @MainActor
    static func setPublished(_ names: [String: String]) {
        var index: [String: String] = [:]
        for (key, value) in names { index[normalize(key)] = value }
        PublishedTeamNames.shared.set(index)
    }

    /// مفتاح البطولة: حروف صغيرة بلا شرطات ولا نقاط. لا نحذف منه «FC» كما في
    /// الفرق: حذفها من وسط «AFC» جعل «دوري أبطال آسيا» يطابق «UEFA Champions League».
    private static func leagueKey(_ name: String) -> String {
        var text = name.lowercased()
        for mark in ["-", ".", "/"] {
            text = text.replacingOccurrences(of: mark, with: " ")
        }
        return text.components(separatedBy: .whitespacesAndNewlines)
            .filter { !$0.isEmpty }
            .joined(separator: " ")
    }

    /// الاسم كما هو في القاموس، وإلا أطول اسم في القاموس يبدأ به اسم المصدر
    /// («UEFA Champions League Qualifying» ← دوري أبطال أوروبا). لا نطابق اسماً
    /// في وسطه: كان «Russian Premier League» يصير الدوري الإنجليزي. والأطول
    /// يحسم، فلا تتغيّر النتيجة بترتيب القاموس من تشغيل لآخر.
    static func league(_ name: String, enabled: Bool = true) -> String {
        guard enabled, !name.isEmpty else { return name }
        let key = leagueKey(name)
        if let exact = leagueIndex[key] { return exact }
        let best = leagueIndex
            .filter { key.hasPrefix($0.key + " ") }
            .max { $0.key.count < $1.key.count }
        return best?.value ?? name
    }

    /// أول حرفين لعرضهما داخل دائرة عندما لا يتوفر شعار الفريق.
    static func monogram(_ name: String) -> String {
        let parts = name.components(separatedBy: .whitespaces).filter { !$0.isEmpty }
        guard let first = parts.first else { return "?" }
        if parts.count >= 2, let a = first.first, let b = parts[1].first {
            return String([a, b])
        }
        return String(first.prefix(2))
    }
}

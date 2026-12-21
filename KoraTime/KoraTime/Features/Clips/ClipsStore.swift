import Foundation
import Observation

/// مقطع قصير من قناة يوتيوب رسمية.
struct Clip: Identifiable, Hashable {
    let id: String
    let title: String
    let channel: String
    let published: Date?

    var thumbnail: URL? { URL(string: "https://i.ytimg.com/vi/\(id)/hqdefault.jpg") }
    var watchURL: URL? { URL(string: "https://www.youtube.com/shorts/\(id)") }
}

/// قنوات يوتيوب الرسمية للدوريات والأندية — نفس قائمة أندرويد.
/// كل قناة تنشر خلاصة RSS علنية فيها آخر ١٥ مقطعاً، فلا مفتاح ولا حساب.
/// الدوري الإسباني وفيفا ليسا هنا: يمنعان تشغيل مقاطعهما خارج يوتيوب.
enum ClipSources {
    static let channels = [
        "UCj-2hfXdYPPNcLqcBeW3y8g", // رياضة ثمانية — الدوري السعودي
        "UChM_8YeNCava2-OSbgbpe_w", // الهلال
        "UCivJETAP4VD7rXRgjdpVwNw", // الاتحاد
        "UCG5qGWdu8nIRZqJ_GgDwQ-w", // الدوري الإنجليزي
        "UCyGa1YEx9ST66rYrJTGIKOw", // يويفا
        "UC6UL29enLNe4mqwTfAyeNuw", // الدوري الألماني
        "UCBJeMCIeLQos7wacox4hmLQ"  // الدوري الإيطالي
    ]

    static func feedURL(_ channelID: String) -> URL? {
        URL(string: "https://www.youtube.com/feeds/videos.xml?channel_id=\(channelID)")
    }

    /// مقاطع الحوارات والبودكاست ليست كورة في الملعب.
    private static let offTopic = ["بودكاست", "podcast", "حلقة", "episode", "مقابلة", "interview"]

    static func isFootball(_ title: String) -> Bool {
        let lower = title.lowercased()
        return !offTopic.contains { lower.contains($0) }
    }
}

/// قارئ خلاصات يوتيوب (Atom) — يأخذ المقاطع القصيرة فقط (رابطها /shorts/).
final class YouTubeFeedParser: NSObject, XMLParserDelegate {

    private var clips: [Clip] = []
    private var inEntry = false
    private var inAuthor = false
    private var text = ""
    private var id = ""
    private var title = ""
    private var channel = ""
    private var published: Date?
    private var isShort = false

    private static let dateFormatter = ISO8601DateFormatter()

    static func parse(_ data: Data) -> [Clip] {
        let delegate = YouTubeFeedParser()
        let parser = XMLParser(data: data)
        parser.delegate = delegate
        parser.parse()
        return delegate.clips
    }

    func parser(_ parser: XMLParser, didStartElement name: String, namespaceURI: String?,
                qualifiedName: String?, attributes: [String: String] = [:]) {
        text = ""
        switch name {
        case "entry":
            inEntry = true
            id = ""; title = ""; channel = ""; published = nil; isShort = false
        case "author":
            inAuthor = true
        case "link":
            if inEntry, attributes["href"]?.contains("/shorts/") == true { isShort = true }
        default:
            break
        }
    }

    func parser(_ parser: XMLParser, foundCharacters string: String) {
        text += string
    }

    func parser(_ parser: XMLParser, didEndElement name: String, namespaceURI: String?,
                qualifiedName: String?) {
        let value = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard inEntry else { return }
        switch name {
        case "yt:videoId": id = value
        case "title": title = value
        case "name": if inAuthor { channel = value }
        case "published": published = YouTubeFeedParser.dateFormatter.date(from: value)
        case "author": inAuthor = false
        case "entry":
            inEntry = false
            if isShort, !id.isEmpty, ClipSources.isFootball(title) {
                clips.append(Clip(id: id, title: title, channel: channel, published: published))
            }
        default:
            break
        }
    }
}

@MainActor
@Observable
final class ClipsStore {

    private(set) var clips: [Clip] = []
    private(set) var isLoading = false
    private(set) var failed = false
    /// المقطع الظاهر الآن، ليرجع المستخدم إليه إذا عاد للتبويب.
    var currentID: String?

    private var loadedAt: Date?

    func loadIfNeeded() async {
        // الخلاصات تتجدّد كل ساعة تقريباً عند يوتيوب
        if let loadedAt, !clips.isEmpty, Date().timeIntervalSince(loadedAt) < 3600 { return }
        await reload()
    }

    func reload() async {
        guard !isLoading else { return }
        isLoading = true
        failed = false

        var collected: [Clip] = []
        await withTaskGroup(of: [Clip].self) { group in
            for channelID in ClipSources.channels {
                group.addTask {
                    guard let url = ClipSources.feedURL(channelID),
                          let data = try? await HTTPClient.shared.data(from: url, maxAge: 600)
                    else { return [] }
                    return YouTubeFeedParser.parse(data)
                }
            }
            for await list in group { collected += list }
        }

        // الأحدث أولاً: أهداف اليوم ثم أمس. ما تجاوز أسبوعين يسقط إن وُجد غيره.
        var seen = Set<String>()
        let all = collected
            .filter { seen.insert($0.id).inserted }
            .sorted { ($0.published ?? .distantPast) > ($1.published ?? .distantPast) }
        let cutoff = Date().addingTimeInterval(-14 * 24 * 3600)
        let fresh = all.filter { ($0.published ?? .distantPast) >= cutoff }
        let result = fresh.count >= 10 ? fresh : all

        if !result.isEmpty {
            clips = result
            currentID = result.first?.id
            loadedAt = Date()
        } else if clips.isEmpty {
            failed = true
        }
        isLoading = false
    }
}

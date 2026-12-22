import Foundation
import Observation

/// مقطع قصير من قناة يوتيوب عربية رسمية: هدف أو لقاء تلفزيوني.
struct Clip: Identifiable, Hashable {
    let id: String
    let title: String
    var channel: String
    let published: Date?
    /// مقطع قصير طولي (Shorts)؛ غيره فيديو عرضي يتوسّط الشاشة.
    let vertical: Bool

    var thumbnail: URL? { URL(string: "https://i.ytimg.com/vi/\(id)/hqdefault.jpg") }
    var watchURL: URL? {
        URL(string: vertical ? "https://www.youtube.com/shorts/\(id)" : "https://www.youtube.com/watch?v=\(id)")
    }
}

/// قناة يوتيوب رسمية بالعربي. `shorts`: نقرأ قائمة مقاطعها القصيرة أيضاً.
/// `checkEmbed`: القناة تمنع تشغيل بعض مقاطعها خارج يوتيوب، فنسأل عن كل مقطع.
struct ClipSource {
    let id: String
    let name: String
    var shorts = true
    var checkEmbed = false
}

/// مصادر عربية فقط — تعليقاً وعرضاً — وكلها قنوات رسمية، نفس قائمة أندرويد.
/// كل قناة تنشر خلاصة RSS علنية فيها آخر ١٥ مقطعاً، وقائمة Shorts لها خلاصة
/// مثلها، فلا مفتاح ولا حساب.
///
/// المطلوب أهداف ولقاءات تلفزيونية قصيرة، لا ملخصات ولا حلقات كاملة: نختار
/// بالعنوان، ونفضّل الـ Shorts لأنها لا تتجاوز ثلاث دقائق.
enum ClipSources {
    static let channels = [
        ClipSource(id: "UCJUCcJUeh0Cz2xyKwkw5Q1w", name: "بي إن سبورت", checkEmbed: true),
        ClipSource(id: "UCj-2hfXdYPPNcLqcBeW3y8g", name: "رياضة ثمانية"),
        ClipSource(id: "UCqXAWrjSgLb0EPa_icPt-pw", name: "الدوري السعودي"),
        ClipSource(id: "UCLo2xigvxv9ksxp78AyCBTw", name: "الرياضية السعودية", shorts: false),
        ClipSource(id: "UCGiyusn7vizuy25UE3kAPRQ", name: "صدى الملاعب"),
        ClipSource(id: "UCdWP6ebWm71hPoCjh81wVeg", name: "MBC SPORTS"),
        ClipSource(id: "UCF8Fpc7bPHC8Jrflci-mUiQ", name: "أبوظبي الرياضية", shorts: false),
        ClipSource(id: "UC3mQCPDzpRstR58t9nfQ_Ew", name: "دوري المحترفين الإماراتي", shorts: false),
        ClipSource(id: "UCmJr9VRnC8Q1TCIrf2G8bcg", name: "دبي الرياضية", shorts: false),
        ClipSource(id: "UChM_8YeNCava2-OSbgbpe_w", name: "الهلال"),
        ClipSource(id: "UCHEQtltsiDd3p8ga-5nC-ow", name: "النصر"),
        ClipSource(id: "UCivJETAP4VD7rXRgjdpVwNw", name: "الاتحاد"),
        ClipSource(id: "UCg4uM3Tqu9y-VDQKev3g-7Q", name: "الأهلي")
    ]

    static func uploadsURL(_ channelID: String) -> URL? {
        URL(string: "https://www.youtube.com/feeds/videos.xml?channel_id=\(channelID)")
    }

    /// قائمة الـ Shorts التي يولّدها يوتيوب لكل قناة: UUSH + المعرّف بلا UC.
    static func shortsURL(_ channelID: String) -> URL? {
        URL(string: "https://www.youtube.com/feeds/videos.xml?playlist_id=UUSH\(channelID.dropFirst(2))")
    }

    private static func regex(_ pattern: String) -> NSRegularExpression {
        try! NSRegularExpression(pattern: pattern, options: [.caseInsensitive])
    }

    private static let arabic = regex("[\\u0600-\\u06FF]")

    /// هدف: تسجيل، أهداف مباراة، هزّ الشباك.
    private static let goal = regex(
        "هدف|أهداف|اهداف|يسجل|يسجّل|سجّل|تسجيل|الشباك|شباك|يهز(?!م)|تهز(?!م)|ثنائية|ثلاثية|هاتريك|⚽")

    /// لقاء أو تصريح: «اقتباس»، «فلان: كلام»، يتحدث، بعد المباراة…
    private static let talk = regex(
        "تصريح|يتحدث|يتحدّث|تتحدث|حديث|لقاء|مقابلة|حوار|بعد المباراة|بعد الفوز|بعد الانتصار|"
            + "في_90|في 90|برنامج_|«|^\\S+(?:\\s\\S+){0,2}\\s?:\\s|يرد|يعلق|يعلّق|رسالة")

    /// ما لا نريده: ملخصات، مباريات وحلقات كاملة، بث مباشر، بودكاست، أرشيف،
    /// تصديات، وكواليس الأندية (وصول، إحماء، تدريب).
    private static let unwanted = regex(
        "ملخص|ملخّص|highlights?|المباراة كاملة|الحلقة كاملة|بث مباشر|البث|^\\W*مباشر|مباشر \\||مباشر -|🔴|\\blive\\b|حلقة|بودكاست|podcast|ذاكرة|أرشيف|"
            + "relembre|throwback|years ago|إحماء|الإحماء|وصول|مغادرة|تدريب|تصدي|كواليس|تخمين|قرعة|"
            + "تذاكر|تكريم|اختبار|تحدي|المنصة|خارج التغطية|المؤتمر الصحفي|حفل|الحصاد|نعود إلى|عام \\d{4}")

    static func isWanted(_ title: String) -> Bool {
        let range = NSRange(title.startIndex..., in: title)
        func has(_ re: NSRegularExpression) -> Bool { re.firstMatch(in: title, range: range) != nil }
        return has(arabic) && !has(unwanted) && (has(goal) || has(talk))
    }

    /// يوتيوب يجيب ٤٠١ على oEmbed للمقطع الذي منع صاحبه تشغيله خارج يوتيوب.
    /// أي خطأ آخر (شبكة، مهلة) لا يُسقط المقطع.
    static func embeddable(_ id: String) async -> Bool {
        guard let url = URL(string: "https://www.youtube.com/oembed?format=json&url=https://www.youtube.com/watch?v=\(id)")
        else { return true }
        var request = URLRequest(url: url)
        request.timeoutInterval = 6
        guard let (_, response) = try? await URLSession.shared.data(for: request),
              let status = (response as? HTTPURLResponse)?.statusCode
        else { return true }
        return status != 401 && status != 403
    }
}

/// قارئ خلاصات يوتيوب (Atom).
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
            if !id.isEmpty, ClipSources.isWanted(title) {
                clips.append(Clip(id: id, title: title, channel: channel, published: published, vertical: isShort))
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
    /// مقاطع منع أصحابها تشغيلها خارج يوتيوب: تظهر بزرّ «فتح في يوتيوب».
    var youtubeOnly: Set<String> = []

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
            for source in ClipSources.channels {
                group.addTask {
                    let urls = [ClipSources.uploadsURL(source.id)]
                        + (source.shorts ? [ClipSources.shortsURL(source.id)] : [])
                    var found: [Clip] = []
                    var ids = Set<String>()
                    for case let url? in urls {
                        guard let data = try? await HTTPClient.shared.data(from: url, maxAge: 600) else { continue }
                        for clip in YouTubeFeedParser.parse(data) {
                            guard ids.insert(clip.id).inserted else { continue }
                            var named = clip
                            named.channel = source.name
                            found.append(named)
                        }
                    }
                    guard source.checkEmbed else { return found }
                    var playable: [Clip] = []
                    for clip in found {
                        if await ClipSources.embeddable(clip.id) { playable.append(clip) }
                    }
                    return playable
                }
            }
            for await list in group { collected += list }
        }

        // الأحدث أولاً: اليوم، ثم أمس، ثم قبل أمس، وبعدها الأقدم.
        var seen = Set<String>()
        let result = collected
            .filter { seen.insert($0.id).inserted }
            .sorted { ($0.published ?? .distantPast) > ($1.published ?? .distantPast) }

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

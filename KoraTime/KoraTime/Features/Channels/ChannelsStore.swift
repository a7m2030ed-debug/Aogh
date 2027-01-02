import Foundation
import Observation

@MainActor
@Observable
final class ChannelsStore {

    private let settings: AppSettings

    private(set) var channels: [Channel] = []
    private(set) var isLoading = false
    /// أخطاء تحميل قوائم المستخدم، تُعرض في الإعدادات وفي أسفل القائمة.
    private(set) var loadErrors: [String] = []

    var query: String = ""

    private var hasLoaded = false
    /// طلب التحميل الجاري. صار للقائمة نداءان عند الإقلاع — تحضير قناة
    /// البداية وفتح التبويب — فبلا هذا يُجلب كل شيء مرتين.
    private var loadTask: Task<Void, Never>?

    init(settings: AppSettings) {
        self.settings = settings
    }

    var visibleChannels: [Channel] {
        let trimmed = query.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return channels }
        return channels.filter { channel in
            channel.name.localizedCaseInsensitiveContains(trimmed)
                || channel.group.localizedCaseInsensitiveContains(trimmed)
        }
    }

    var hasUserChannels: Bool {
        channels.contains { !$0.isDemo }
    }

    func channel(withID id: String) -> Channel? {
        channels.first { $0.id == id }
    }

    /// القناة التي يجب أن تبدأ تلقائياً عند فتح التبويب.
    var startupChannel: Channel? {
        if let last = settings.lastChannelID, let channel = channel(withID: last) {
            return channel
        }
        // نتجنّب البدء بقناة محجوبة حتى لا يكون أول ما يراه المستخدم رسالة خطأ
        return channels.first { !$0.isDemo && !$0.geoRestricted }
            ?? channels.first { !$0.isDemo }
            ?? channels.first
    }

    /// النداء الثاني ينتظر الأول بدل أن يبدأ جلباً موازياً.
    func loadIfNeeded() async {
        if let existing = loadTask {
            await existing.value
            return
        }
        guard !hasLoaded else { return }
        await reload()
    }

    /// نداء صريح بعد تغيير الإعدادات: ينتظر الجاري ثم يجلب من جديد، وإلا
    /// لم تظهر القائمة التي أضافها المستخدم للتوّ.
    func reload() async {
        if let existing = loadTask { await existing.value }
        let task = Task { await self.performReload() }
        loadTask = task
        await task.value
        loadTask = nil
    }

    private func performReload() async {
        isLoading = true
        loadErrors = []

        var collected: [Channel] = []
        let catalog = await ChannelsStore.catalogChannels()
        // القنوات الرياضية وحدها؛ التجريبية تبقى لمن فعّلها لاختبار التشغيل.
        collected.append(contentsOf: catalog.filter {
            $0.isDemo ? settings.showDemoChannels : $0.isSports
        })

        let sources = settings.playlists.filter { $0.isEnabled && $0.url != nil }
        for source in sources {
            guard let url = source.url else { continue }
            // رابط قناة واحدة لا قائمة: يُضاف كما هو باسمه
            // بلا اسم تحفظه الإعدادات «قائمتي»؛ لقناة واحدة «قناة» أوضح
            let unnamed = source.name.isEmpty || source.name == L.s("my_list")
            let single = Channel(name: unnamed ? L.s("default_channel_name") : source.name,
                                 group: L.s("my_channels"),
                                 url: source.urlString)
            if ChannelsStore.isDirectVideo(url) {
                collected.append(single)
                continue
            }
            do {
                let data = try await HTTPClient.shared.data(from: url, maxAge: 60 * 30)
                if ChannelsStore.isStream(data) {
                    collected.append(single)
                    continue
                }
                let parsed = ChannelsStore.parse(data: data, name: source.name)
                if parsed.isEmpty {
                    loadErrors.append(L.s("playlist_no_channels", source.name))
                } else {
                    collected.append(contentsOf: parsed)
                }
            } catch {
                let reason = (error as? LocalizedError)?.errorDescription ?? error.localizedDescription
                loadErrors.append(L.s("playlist_error", source.name, reason))
            }
        }

        channels = ChannelsStore.deduplicated(collected)
        hasLoaded = true
        isLoading = false
    }

    func invalidate() {
        hasLoaded = false
    }

    // MARK: - القراءة

    /// القائمة المنشورة أولاً ثم المرفقة.
    ///
    /// روابط البثّ تموت وتُستبدل كل أسبوع، وانتظار مراجعة آبل لكل تغيير يعني
    /// قنوات ميتة في يد المستخدم أسبوعين. فتُقرأ القائمة المنشورة إن أمكن،
    /// وتبقى المرفقة شبكة الأمان: بلا شبكة أو بمصدر معطوب يرى المستخدم ما
    /// بُني مع التطبيق لا شاشة فارغة.
    private static func catalogChannels() async -> [Channel] {
        let bundled = bundledChannels()
        guard let url = LiveData.channels else { return bundled }

        do {
            let remote = try await HTTPClient.shared.decode(
                [Channel].self, from: url, maxAge: LiveData.maxAge
            )
            // قائمة منشورة فارغة أو شبه فارغة تعني عطباً في المصدر لا حذفاً
            // مقصوداً، فلا نُفرّغ شاشة المستخدم بناءً عليها.
            guard remote.count >= max(3, bundled.count / 3) else { return bundled }
            return remote
        } catch {
            return bundled
        }
    }

    private static func bundledChannels() -> [Channel] {
        guard let url = Bundle.main.url(forResource: "channels", withExtension: "json"),
              let data = try? Data(contentsOf: url),
              let decoded = try? JSONDecoder().decode([Channel].self, from: data) else {
            return []
        }
        return decoded
    }

    /// تقبل قوائم M3U وقوائم JSON على السواء.
    /// ملف فيديو مباشر لا يُقرأ نصّاً: البثّ المتواصل منه لا ينتهي تنزيله.
    static func isDirectVideo(_ url: URL) -> Bool {
        ["ts", "mp4", "mkv", "flv", "mpd"].contains(url.pathExtension.lowercased())
    }

    /// رابط بثّ HLS لقناة واحدة لا قائمة قنوات: فيه وسوم #EXT-X- التي لا
    /// تكون في القوائم، وقراءته قائمةً كانت تُخرج كل جودة «قناةً» مستقلة.
    static func isStream(_ data: Data) -> Bool {
        guard let text = String(data: data.prefix(64 * 1024), encoding: .utf8) else { return false }
        return ["#EXT-X-STREAM-INF", "#EXT-X-TARGETDURATION", "#EXT-X-MEDIA-SEQUENCE"]
            .contains { text.contains($0) }
    }

    static func parse(data: Data, name: String) -> [Channel] {
        if let decoded = try? JSONDecoder().decode([Channel].self, from: data), !decoded.isEmpty {
            return decoded.filter { $0.isPlayable }
        }
        guard let text = String(data: data, encoding: .utf8)
                ?? String(data: data, encoding: .isoLatin1) else { return [] }
        return M3UParser.parse(text, defaultGroup: name).filter { $0.isPlayable }
    }

    private static func deduplicated(_ input: [Channel]) -> [Channel] {
        var seen = Set<String>()
        var result: [Channel] = []
        for channel in input where seen.insert(channel.id).inserted {
            result.append(channel)
        }
        return result
    }
}

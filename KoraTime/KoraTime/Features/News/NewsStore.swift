import Foundation
import Observation

@MainActor
@Observable
final class NewsStore {

    private let settings: AppSettings

    private(set) var items: [NewsItem] = []
    private(set) var isLoading = false
    private(set) var feedErrors: [String] = []
    private(set) var lastUpdated: Date?

    /// عند البحث نتجاهل الخلاصات المتابَعة ونستخدم بحث أخبار Google.
    var searchQuery: String = ""

    private var hasLoaded = false

    init(settings: AppSettings) {
        self.settings = settings
    }

    var isSearching: Bool {
        !searchQuery.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    func loadIfNeeded() async {
        guard !hasLoaded else { return }
        await reload()
    }

    func reload() async {
        isLoading = true
        feedErrors = []

        let sources = currentSources()
        guard !sources.isEmpty else {
            items = []
            isLoading = false
            hasLoaded = true
            feedErrors = [L.s("news_no_feeds_add")]
            return
        }

        var collected: [NewsItem] = []
        var errors: [String] = []

        // أخبار فرق المستخدم تتقدّم: ما جاء من خلاصة فريقه، أو ذكر فريقه
        // في عنوانه. وفي البحث يبقى الترتيب بالتاريخ وحده.
        let favorites = FavoriteTeams(isSearching ? [] : settings.favoriteTeams)
        let teamFeeds = Set(favorites.teams.compactMap { GoogleNews.url(for: $0.ar)?.absoluteString })

        await withTaskGroup(of: (String, FeedResult).self) { group in
            for source in sources {
                group.addTask {
                    let result = await NewsStore.fetch(source)
                    return (source.urlString, result)
                }
            }
            for await (url, result) in group {
                let fromTeamFeed = teamFeeds.contains(url)
                for var item in result.items {
                    if fromTeamFeed || favorites.mentioned(in: item.title) { item.favorite = true }
                    collected.append(item)
                }
                if let error = result.error { errors.append(error) }
            }
        }

        items = NewsStore.merge(collected)
        feedErrors = items.isEmpty ? errors : []
        lastUpdated = Date()
        hasLoaded = true
        isLoading = false
    }

    func search(_ query: String) async {
        searchQuery = query
        hasLoaded = false
        await reload()
    }

    func clearSearch() async {
        searchQuery = ""
        hasLoaded = false
        await reload()
    }

    func invalidate() {
        hasLoaded = false
    }

    // MARK: - المصادر

    private func currentSources() -> [FeedSource] {
        let trimmed = searchQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        if !trimmed.isEmpty {
            guard let url = GoogleNews.url(for: trimmed) else { return [] }
            return [FeedSource(name: L.s("news_search_feed", trimmed), urlString: url.absoluteString)]
        }
        return settings.feeds.filter { $0.isEnabled && $0.url != nil }
    }

    private struct FeedResult {
        let items: [NewsItem]
        let error: String?
    }

    nonisolated private static func fetch(_ source: FeedSource) async -> FeedResult {
        guard let url = source.url else {
            return FeedResult(items: [], error: L.s("feed_invalid_url", source.name))
        }
        do {
            let data = try await HTTPClient.shared.data(from: url, maxAge: 5 * 60)
            let parsed = FeedParser().parse(data: data, fallbackSource: source.name)
            if parsed.isEmpty {
                return FeedResult(items: [], error: L.s("feed_no_items", source.name))
            }
            return FeedResult(items: parsed, error: nil)
        } catch {
            let reason = (error as? LocalizedError)?.errorDescription ?? error.localizedDescription
            return FeedResult(items: [], error: L.s("news_feed_error", source.name, reason))
        }
    }

    /// إزالة المكرّر، فصل اسم الموقع عن العنوان، ثم الترتيب: أخبار الفريق
    /// الحديثة أولاً، ثم الأحدث.
    nonisolated private static func merge(_ input: [NewsItem]) -> [NewsItem] {
        var seen = Set<String>()
        var result: [NewsItem] = []

        // أخبار الفريق أولاً، فيُحتفظ بنسختها عند التكرار
        for item in input.filter(\.favorite) + input.filter({ !$0.favorite }) {
            let split = HTMLText.splitSourceSuffix(item.title)
            let cleaned = NewsItem(
                id: item.id,
                title: split.title,
                summary: item.summary,
                link: item.link,
                imageURL: item.imageURL,
                source: split.source ?? item.source,
                date: item.date,
                favorite: item.favorite
            )

            let fingerprint = signature(of: cleaned.title)
            guard seen.insert(fingerprint).inserted else { continue }
            result.append(cleaned)
        }

        // أخبار فرق المستخدم من الأيام الثلاثة الأخيرة في الأعلى، ثم الباقي
        // بالتاريخ. القديم منها لا يتقدّم: خبر عمره أسبوع لا يسبق خبر اليوم.
        let recent = Date().addingTimeInterval(-3 * 24 * 60 * 60)
        func pinned(_ item: NewsItem) -> Bool {
            guard item.favorite, let date = item.date else { return false }
            return date >= recent
        }

        result.sort { lhs, rhs in
            if pinned(lhs) != pinned(rhs) { return pinned(lhs) }
            switch (lhs.date, rhs.date) {
            case let (left?, right?): return left > right
            case (nil, _): return false
            case (_, nil): return true
            }
        }
        return Array(result.prefix(150))
    }

    nonisolated private static func signature(of title: String) -> String {
        var stripped = ""
        for scalar in title.lowercased().unicodeScalars
        where CharacterSet.alphanumerics.contains(scalar) || scalar == " " {
            stripped.unicodeScalars.append(scalar)
        }
        return String(stripped.prefix(70))
    }
}

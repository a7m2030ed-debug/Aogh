import Foundation
import Observation

@MainActor
@Observable
final class MatchesStore {

    private let settings: AppSettings

    var selectedDay: Date = KTDate.startOfDay(Date())
    var query: String = ""
    var liveOnly: Bool = false
    /// «اعرض كل المباريات» مؤقتاً، متجاوزاً البطولات المختارة.
    var showAllLeagues: Bool = false
    var isLoading: Bool = false
    var errorMessage: String?
    var lastUpdated: Date?

    /// مباريات كل يوم محفوظة كي لا نعيد الطلب عند التنقّل بين الأيام.
    private var cache: [String: [Match]] = [:]
    private var loadTask: Task<Void, Never>?
    private var refreshTimer: Task<Void, Never>?

    init(settings: AppSettings) {
        self.settings = settings
    }

    var days: [Date] {
        let today = KTDate.startOfDay(Date())
        return (-4...10).map { KTDate.adding(days: $0, to: today) }
    }

    var allMatchesForDay: [Match] {
        cache[key(for: selectedDay)] ?? []
    }

    /// مباريات اليوم بعد المباشر والبحث، قبل اختيار البطولات.
    private var candidateMatches: [Match] {
        allMatchesForDay.filter { match in
            (!liveOnly || match.isLive) && match.matches(query: query, arabic: settings.arabicNames)
        }
    }

    /// هل اختار المستخدم بطولات بعينها؟ لا شيء يعني كل البطولات.
    var hasLeagueChoice: Bool { !settings.matchLeagues.isEmpty }

    /// هل الجدول يُظهر بطولات المستخدم فقط الآن؟ البحث يتجاوز الاختيار.
    var isLeagueFiltered: Bool {
        hasLeagueChoice && !showAllLeagues
            && query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    /// ما يظهر فعلاً. مباراة فريق المستخدم تظهر دائماً ولو كانت في بطولة
    /// لم يخترها: من يشجّع النصر يريد مباراته في آسيا.
    var visibleMatches: [Match] {
        let candidates = candidateMatches
        guard isLeagueFiltered else { return candidates }
        let leagues = MatchLeagueFilter(settings.matchLeagues)
        let favorites = FavoriteTeams(settings.favoriteTeams)
        return candidates.filter { match in
            leagues.shows(match.competition)
                || favorites.isFavorite(match.homeName) || favorites.isFavorite(match.awayName)
        }
    }

    /// مباريات اليوم التي أخفاها اختيار البطولات، لزرّ «اعرض الكل».
    var hiddenCount: Int {
        guard isLeagueFiltered else { return 0 }
        return candidateMatches.count - visibleMatches.count
    }

    var liveCount: Int {
        allMatchesForDay.filter(\.isLive).count
    }

    /// المباريات مرتّبة تحت بطولاتها: البطولة التي فيها مباراة مباشرة أولاً.
    var sections: [MatchSection] {
        let arabic = settings.arabicNames
        let favorites = FavoriteTeams(settings.favoriteTeams)
        func isFavorite(_ match: Match) -> Bool {
            favorites.isFavorite(match.homeName) || favorites.isFavorite(match.awayName)
        }
        var buckets: [String: MatchSection] = [:]

        for match in visibleMatches {
            let title = match.competitionTitle(arabic: arabic)
            let identifier = match.competitionID ?? title
            if var existing = buckets[identifier] {
                existing.matches.append(match)
                buckets[identifier] = existing
            } else {
                buckets[identifier] = MatchSection(
                    id: identifier,
                    title: title,
                    badge: match.competitionBadge,
                    matches: [match]
                )
            }
        }

        return buckets.values
            .map { section in
                var sorted = section
                // مباراة فريق المستخدم أولاً، ثم الجارية، ثم بالموعد
                sorted.matches.sort { lhs, rhs in
                    let lhsFavorite = isFavorite(lhs)
                    if lhsFavorite != isFavorite(rhs) { return lhsFavorite }
                    if lhs.isLive != rhs.isLive { return lhs.isLive }
                    switch (lhs.kickoff, rhs.kickoff) {
                    case let (left?, right?): return left < right
                    case (nil, _): return false
                    case (_, nil): return true
                    }
                }
                return sorted
            }
            // البطولة التي يلعب فيها فريق المستخدم اليوم أولاً، ثم دوري
            // فريقه كاملاً، ثم دورياته المختارة، ثم الأهمية العامة.
            // والأهمية قبل «فيها مباراة مباشرة»: كان دوري صغير فيه مباراة
            // جارية يقفز فوق روشن والدوريات الكبرى، وهذا عكس المطلوب.
            .sorted { lhs, rhs in
                let lhsHasTeam = lhs.matches.contains(where: isFavorite)
                let rhsHasTeam = rhs.matches.contains(where: isFavorite)
                if lhsHasTeam != rhsHasTeam { return lhsHasTeam }
                let lhsTeamLeague = teamLeagueRank(lhs.title, favorites)
                let rhsTeamLeague = teamLeagueRank(rhs.title, favorites)
                if lhsTeamLeague != rhsTeamLeague { return lhsTeamLeague < rhsTeamLeague }
                let lhsFavorite = favoriteRank(lhs.title)
                let rhsFavorite = favoriteRank(rhs.title)
                if lhsFavorite != rhsFavorite { return lhsFavorite < rhsFavorite }
                let lhsRank = CompetitionPriority.rank(lhs.title)
                let rhsRank = CompetitionPriority.rank(rhs.title)
                if lhsRank != rhsRank { return lhsRank < rhsRank }
                if (lhs.liveCount > 0) != (rhs.liveCount > 0) { return lhs.liveCount > 0 }
                return lhs.title < rhs.title
            }
    }

    /// موضع البطولة بين دوريات فرق المستخدم: دوري فريقه يتصدّر.
    private func teamLeagueRank(_ title: String, _ favorites: FavoriteTeams) -> Int {
        guard !favorites.isEmpty else { return 0 }
        let needle = title.lowercased()
        for (position, league) in favorites.leagues.enumerated() {
            if league.ar == title
                || needle.contains(league.ar.lowercased())
                || needle.contains(league.en.lowercased()) {
                return position
            }
        }
        return favorites.leagues.count + 1
    }

    /// موضع البطولة في دوريات المستخدم المختارة، ومن لم يختر شيئاً يتساوى
    /// عنده الجميع فيتولّى `CompetitionPriority` الترتيب وحده.
    private func favoriteRank(_ title: String) -> Int {
        let chosen = settings.favoriteLeagues
        guard !chosen.isEmpty else { return 0 }
        let needle = title.lowercased()
        for (position, id) in chosen.enumerated() {
            guard let league = Catalog.league(id) else { continue }
            if league.ar == title
                || needle.contains(league.ar.lowercased())
                || needle.contains(league.en.lowercased()) {
                return position
            }
        }
        return chosen.count + 1
    }

    var attribution: String {
        let hasKey = !settings.apiFootballKey
            .trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        let hasProxy = AppConfig.shared.cachedProxyBase != nil
        return (hasKey || hasProxy) ? L.s("attribution_apifootball") : EspnProvider().attribution
    }

    /// المصدر القديم بحدوده المعروفة — يعمل بلا مفتاح، ويبقى شبكةَ أمان
    /// حين لا يُرجع API-Football شيئاً لليوم المطلوب.
    private var fallbackProvider: MatchesProviding {
        switch settings.matchesSource {
        case .sportsDB:
            return SportsDBProvider(apiKey: settings.sportsDBKey)
        case .footballData:
            return FootballDataProvider(token: settings.footballDataToken)
        }
    }

    /// أربعة مسارات بالترتيب:
    ///
    /// ١. مفتاح المستخدم الشخصي إن وضعه — حصّته وحده ولا يعتمد على خادمنا.
    /// ٢. الوسيط المنشور إن وُجد — يملك المفتاح ويخزّن.
    /// ٣. ESPN — الجدول كاملاً بلا مفتاح، وفيه روشن وآسيا. وهذا ما يراه أغلب
    ///    الناس ما دام الوسيط غير منشور.
    /// ٤. المصدر القديم بحدوده المعروفة — شبكة أمان حين يسقط ما قبله.
    ///
    /// تُقرأ الإعدادات هنا قبل بدء المهمّة، فلا تُلمَس من خارج الخيط الرئيسي.
    private var fetchPlan: (key: String, proxy: String?, fallback: MatchesProviding) {
        (settings.apiFootballKey.trimmingCharacters(in: .whitespacesAndNewlines),
         AppConfig.shared.cachedProxyBase,
         fallbackProvider)
    }

    private static func fetch(
        day: Date,
        key: String,
        proxy: String?,
        fallback: MatchesProviding
    ) async throws -> [Match] {
        // أوّل تشغيل لم يصله الإعداد المنشور بعد، فنسأله قبل أن نستسلم
        // للمصدر القديم.
        var proxy = proxy
        if proxy == nil, key.isEmpty {
            proxy = await AppConfig.shared.load()?.proxyBase
        }

        if !key.isEmpty || proxy != nil {
            let primary = try await ApiFootballProvider(apiKey: key, proxyBase: proxy)
                .matches(on: day)
            // يوم بلا مباريات قد يكون حدّ الخطة أو عطباً في الوسيط، لا يوماً
            // فارغاً — فنسأل ESPN ثم المصدر القديم قبل أن نُظهر شاشة خالية.
            if !primary.isEmpty { return primary }
        }
        do {
            let espn = try await EspnProvider().matches(on: day)
            if !espn.isEmpty { return espn }
        } catch is CancellationError {
            throw CancellationError()
        } catch {
            // ESPN واجهة غير رسمية: إن سقطت ننتقل بصمت إلى المصدر القديم
        }
        return try await fallback.matches(on: day)
    }

    // MARK: - التحميل

    func select(day: Date) {
        guard !KTDate.isSameDay(day, selectedDay) else { return }
        selectedDay = KTDate.startOfDay(day)
        errorMessage = nil
        load()
    }

    /// يُستدعى عند ظهور الشاشة: لا يعيد الطلب إن كانت بيانات اليوم محمّلة.
    func loadIfNeeded() {
        if cache[key(for: selectedDay)] == nil {
            load()
        }
    }

    func load(force: Bool = false) {
        let day = selectedDay
        let cacheKey = key(for: day)
        if !force, cache[cacheKey] != nil { return }

        loadTask?.cancel()
        isLoading = true
        errorMessage = nil

        let plan = fetchPlan
        loadTask = Task { [weak self] in
            do {
                let result = try await Self.fetch(day: day, key: plan.key, proxy: plan.proxy, fallback: plan.fallback)
                guard let self = self, !Task.isCancelled else { return }
                self.cache[cacheKey] = result
                self.lastUpdated = Date()
                self.errorMessage = nil
                self.isLoading = false
            } catch is CancellationError {
                return
            } catch {
                guard let self = self, !Task.isCancelled else { return }
                self.isLoading = false
                if self.cache[cacheKey] == nil {
                    self.errorMessage = (error as? LocalizedError)?.errorDescription
                        ?? error.localizedDescription
                }
            }
        }
    }

    /// تحديث صامت أثناء وجود المستخدم في الشاشة (للنتائج المباشرة).
    func refresh() async {
        let day = selectedDay
        let cacheKey = key(for: day)
        let plan = fetchPlan
        do {
            let result = try await Self.fetch(day: day, key: plan.key, proxy: plan.proxy, fallback: plan.fallback)
            guard !Task.isCancelled else { return }
            cache[cacheKey] = result
            lastUpdated = Date()
            errorMessage = nil
        } catch {
            if cache[cacheKey] == nil {
                errorMessage = (error as? LocalizedError)?.errorDescription ?? error.localizedDescription
            }
        }
        isLoading = false
    }

    func startLiveUpdates() {
        stopLiveUpdates()
        guard settings.autoRefreshLive else { return }
        refreshTimer = Task { [weak self] in
            while !Task.isCancelled {
                try? await Task.sleep(nanoseconds: 60 * 1_000_000_000)
                guard !Task.isCancelled else { return }
                guard let self = self else { return }
                if self.liveCount > 0 || KTDate.isSameDay(self.selectedDay, Date()) {
                    await self.refresh()
                }
            }
        }
    }

    func stopLiveUpdates() {
        refreshTimer?.cancel()
        refreshTimer = nil
    }

    /// عند تغيير مصدر البيانات أو مفتاحه من الإعدادات.
    func invalidate() {
        cache.removeAll()
        errorMessage = nil
        showAllLeagues = false
        load(force: true)
    }

    private func key(for day: Date) -> String {
        KTDate.apiDay.string(from: day)
    }
}

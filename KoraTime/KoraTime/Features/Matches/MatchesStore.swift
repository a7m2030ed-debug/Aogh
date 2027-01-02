import Foundation
import Observation

/// يوم في قائمة «نتائجي»: مبارياته تحت بطولاتها، وأبرز مباراة إن كان اليوم.
struct FeedDay: Identifiable {
    let day: Date
    let count: Int
    let featured: Match?
    let sections: [MatchSection]
    var id: TimeInterval { day.timeIntervalSince1970 }
}

@MainActor
@Observable
final class MatchesStore {

    private let settings: AppSettings

    var selectedDay: Date = KTDate.startOfDay(Date())
    var query: String = ""
    var liveOnly: Bool = false
    /// «كل المباريات» بدل «مبارياتي». من اختار بطولات يبدأ بمبارياته، ومن
    /// اختار فرقاً فقط يبدأ بالكل: مبارياته وحدها قد لا تتجاوز واحدة في اليوم.
    var showAllLeagues: Bool = false
    /// التقويم والبحث مفتوحان؟ زرّاهما في الشريط العلوي.
    var calendarOpen = false
    var searchOpen = false
    var feedLoading = false
    private var feedStarted = false
    private var feedTask: Task<Void, Never>?
    var isLoading: Bool = false
    var errorMessage: String?
    var lastUpdated: Date?

    /// مباريات كل يوم محفوظة كي لا نعيد الطلب عند التنقّل بين الأيام.
    private var cache: [String: [Match]] = [:]
    private var loadTask: Task<Void, Never>?
    private var refreshTimer: Task<Void, Never>?

    init(settings: AppSettings) {
        self.settings = settings
        self.showAllLeagues = settings.matchLeagues.isEmpty && settings.favoriteTeams.isEmpty
        // أسماء بقية الفرق بالعربية (من الجهاز إن حُفظت، وإلا من الشبكة)
        Task {
            let names = await PlayerPhotos.teamNames()
            ArabicNames.setPublished(names)
        }
    }

    /// شريط الأيام حول اليوم، أو حول تاريخ اختير من التقويم خارجه.
    var days: [Date] {
        let today = KTDate.startOfDay(Date())
        let around = (-4...10).map { KTDate.adding(days: $0, to: today) }
        if around.contains(where: { KTDate.isSameDay($0, selectedDay) }) { return around }
        return (-4...10).map { KTDate.adding(days: $0, to: selectedDay) }
    }

    var allMatchesForDay: [Match] {
        withExtras(selectedDay, cache[key(for: selectedDay)] ?? [])
    }

    /// مباريات يوم من المصدر الأساسي، ومعها ما وصل من البطولات التي لا يغطيها
    /// (السوبر السعودي ويلو والمصري والإماراتي والقطري) بلا تكرار.
    private func withExtras(_ day: Date, _ base: [Match]) -> [Match] {
        let extra = ExtraMatches.shared.forDay(day)
        guard !extra.isEmpty else { return base }
        return base + extra.filter { candidate in !base.contains { ExtraMatches.sameFixture($0, candidate) } }
    }

    /// مباريات اليوم بعد المباشر والبحث، قبل اختيار البطولات.
    private var candidateMatches: [Match] {
        allMatchesForDay.filter { match in
            (!liveOnly || match.isLive) && match.matches(query: query, arabic: settings.arabicNames)
        }
    }

    /// هل اختار المستخدم بطولات بعينها؟ لا شيء يعني كل البطولات.
    var hasLeagueChoice: Bool { !settings.matchLeagues.isEmpty }

    /// لـ«مبارياتي» معنى: بطولات مختارة أو فرق مفضّلة.
    var hasMine: Bool { hasLeagueChoice || !settings.favoriteTeams.isEmpty }

    /// هل الجدول يُظهر مباريات المستخدم فقط الآن؟ البحث يتجاوز الاختيار.
    var isLeagueFiltered: Bool {
        hasMine && !showAllLeagues
            && query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    /// ما يظهر فعلاً. مباراة فريق المستخدم تظهر دائماً ولو كانت في بطولة
    /// لم يخترها: من يشجّع النصر يريد مباراته في آسيا.
    var visibleMatches: [Match] {
        let candidates = candidateMatches
        guard isLeagueFiltered else { return candidates }
        let leagues = MatchLeagueFilter(settings.matchLeagues)
        let favorites = FavoriteTeams(settings.favoriteTeams)
        let byLeague = hasLeagueChoice
        return candidates.filter { match in
            (byLeague && leagues.shows(match.competition))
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

    /// أبرز مباراة في اليوم: مباراة فريق المستخدم، وإلا الجارية أو الأقرب في
    /// أهم بطولة. لا تظهر مع البحث ولا «المباشرة»، ولا في يوم مباراتين.
    var featured: Match? {
        guard !liveOnly, query.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return nil }
        let visible = visibleMatches
        guard visible.count >= 3 else { return nil }
        return featuredOf(visible)
    }

    private func featuredOf(_ visible: [Match]) -> Match? {
        let favorites = FavoriteTeams(settings.favoriteTeams)
        let now = Date()
        func soonest(_ list: [Match]) -> Match? {
            list.filter { $0.status == .scheduled && ($0.kickoff ?? .distantPast) > now }
                .min { ($0.kickoff ?? .distantFuture) < ($1.kickoff ?? .distantFuture) }
        }
        let mine = visible.filter { favorites.isFavorite($0.homeName) || favorites.isFavorite($0.awayName) }
        if let live = mine.first(where: \.isLive) { return live }
        if let next = soonest(mine) { return next }
        if let any = mine.first { return any }
        // الأقسام مرتّبة بالأهمية: الجارية في أهمها، ثم أقرب مباراة فيه، ثم
        // جارية في غيره، ثم أقرب مباراة في أول قسم فيه مباريات قادمة
        let ranked = sectionsOf(visible)
        guard let top = ranked.first else { return nil }
        if let live = top.matches.first(where: \.isLive) { return live }
        if let next = soonest(top.matches) { return next }
        for section in ranked { if let live = section.matches.first(where: \.isLive) { return live } }
        for section in ranked { if let next = soonest(section.matches) { return next } }
        return top.matches.first
    }

    // MARK: - نتائجي

    /// مباريات المستخدم من قائمة يوم: بطولاته المختارة وفرقه المفضّلة.
    private func mineOf(_ list: [Match]) -> [Match] {
        let leagues = MatchLeagueFilter(settings.matchLeagues)
        let favorites = FavoriteTeams(settings.favoriteTeams)
        let byLeague = hasLeagueChoice
        return list.filter { match in
            (!liveOnly || match.isLive)
                && ((byLeague && leagues.shows(match.competition))
                    || favorites.isFavorite(match.homeName) || favorites.isFavorite(match.awayName))
        }
    }

    /// أيام «نتائجي»: من أمس إلى أسبوع قادم.
    private var feedDays: [Date] {
        let today = KTDate.startOfDay(Date())
        return (-1...7).map { KTDate.adding(days: $0, to: today) }
    }

    /// «نتائجي» قائمة واحدة متصلة بالأيام: كل يوم فيه مباريات للمستخدم يظهر
    /// بعنوانه وعدده، واليوم يبدأ بأبرز مباراة فيه.
    var mineFeed: [FeedDay] {
        feedDays.compactMap { day -> FeedDay? in
            guard let base = cache[key(for: day)] else { return nil }
            let all = withExtras(day, base)
            let mine = mineOf(all)
            let isToday = KTDate.isSameDay(day, Date())
            let top = (isToday && !liveOnly) ? featuredOf(mine.isEmpty ? all : mine) : nil
            if mine.isEmpty && top == nil { return nil }
            let rest = mine.filter { $0.id != top?.id }
            return FeedDay(day: day, count: mine.count, featured: top, sections: sectionsOf(rest))
        }
    }

    /// يحمّل أيام «نتائجي» الناقصة: اليوم أولاً ثم الأقرب فالأقرب.
    func loadFeed(force: Bool = false) {
        if !force && feedStarted { return }
        feedStarted = true
        feedTask?.cancel()
        let today = KTDate.startOfDay(Date())
        let order = feedDays.sorted { abs($0.timeIntervalSince(today)) < abs($1.timeIntervalSince(today)) }
        let plan = fetchPlan
        ExtraMatches.shared.refresh()
        feedLoading = true
        feedTask = Task { [weak self] in
            for day in order {
                guard let store = self, !Task.isCancelled else { return }
                let cacheKey = store.key(for: day)
                if !force, store.cache[cacheKey] != nil { continue }
                if let result = try? await Self.fetch(day: day, key: plan.key, proxy: plan.proxy, fallback: plan.fallback) {
                    store.cache[cacheKey] = result
                }
            }
            self?.feedLoading = false
        }
    }

    /// «نتائجي» تعرض اليوم دائماً ولو كان المختار يوماً آخر.
    private func refreshFeedToday() async {
        let today = KTDate.startOfDay(Date())
        let plan = fetchPlan
        if let result = try? await Self.fetch(day: today, key: plan.key, proxy: plan.proxy, fallback: plan.fallback) {
            cache[key(for: today)] = result
        }
    }

    /// المباريات مرتّبة تحت بطولاتها: البطولة التي فيها مباراة مباشرة أولاً.
    var sections: [MatchSection] { sectionsOf(visibleMatches) }

    private func sectionsOf(_ visible: [Match]) -> [MatchSection] {
        let arabic = settings.arabicNames
        let favorites = FavoriteTeams(settings.favoriteTeams)
        func isFavorite(_ match: Match) -> Bool {
            favorites.isFavorite(match.homeName) || favorites.isFavorite(match.awayName)
        }
        var buckets: [String: MatchSection] = [:]

        for match in visible {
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
        ExtraMatches.shared.refresh()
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
                ExtraMatches.shared.refresh()
                if !self.showAllLeagues && !KTDate.isSameDay(self.selectedDay, Date()) {
                    await self.refreshFeedToday()
                }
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
        showAllLeagues = settings.matchLeagues.isEmpty && settings.favoriteTeams.isEmpty
        feedStarted = false
        loadFeed(force: true)
        load(force: true)
    }

    private func key(for day: Date) -> String {
        KTDate.apiDay.string(from: day)
    }
}

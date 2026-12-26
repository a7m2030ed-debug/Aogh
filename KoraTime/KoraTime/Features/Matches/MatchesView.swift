import SwiftUI

/// جدول المباريات: «نتائجي» قائمة متصلة بالأيام فيها مباريات فرق المستخدم
/// وبطولاته، و«جميع النتائج» كل مباريات يوم مختار. كل بطولة في بطاقة.
struct MatchesView: View {

    @Environment(AppSettings.self) private var settings
    @Environment(MatchesStore.self) private var store
    @Environment(AppRouter.self) private var router

    @State private var path: [Match] = []
    @State private var editingLeagues = false
    @FocusState private var searchFocused: Bool

    var body: some View {
        @Bindable var store = store

        NavigationStack(path: $path) {
            ZStack {
                MS.bg.ignoresSafeArea()

                VStack(spacing: 0) {
                    ScoresTabs(showAll: $store.showAllLeagues)
                    if store.searchOpen {
                        searchField(text: $store.query)
                    }
                    if store.showAllLeagues {
                        DateStrip(days: store.days,
                                  selected: store.selectedDay,
                                  onSelect: { store.select(day: $0) })
                        Rectangle().fill(MS.hairline).frame(height: 1)
                        allScores
                    } else {
                        myScores
                    }
                }
            }
            .toolbar(.hidden, for: .navigationBar)
            .navigationDestination(for: Match.self) { match in
                MatchDetailView(match: match)
            }
        }
        .task {
            store.loadIfNeeded()
            store.loadFeed()
            store.startLiveUpdates()
        }
        .task {
            // يفتح مباراة برقمها عند التشغيل، للقطات الفحص الآلي فقط:
            //   xcrun simctl launch <device> com.koratime.app -KTOpenMatch 401900900
            guard let id = UserDefaults.standard.string(forKey: "KTOpenMatch"),
                  let match = try? await MatchDetailLoader.match(eventID: id) else { return }
            path = [match]
        }
        // صفحة المباراة برأسها وزرّ رجوعها، بلا الشريط العلوي فوقها
        .onChange(of: path.isEmpty) { _, empty in router.matchOpen = !empty }
        .onDisappear { store.stopLiveUpdates() }
        .sheet(isPresented: $store.calendarOpen) {
            CalendarSheet(selected: store.selectedDay) { day in
                // التاريخ المختار يُعرض كاملاً في «جميع النتائج»
                store.showAllLeagues = true
                store.select(day: day)
            }
        }
        .onChange(of: store.searchOpen) { _, open in searchFocused = open }
        // «البطولات المفضلة»: اختيار بطولات الجدول نفسه الذي في الإعدادات
        .sheet(isPresented: $editingLeagues) {
            OnboardingView(settings: settings, matchesOnly: true) {
                editingLeagues = false
                store.showAllLeagues = false
            }
        }
    }

    // MARK: - نتائجي

    @ViewBuilder
    private var myScores: some View {
        if !store.hasMine {
            KTEmptyState(
                icon: "star",
                title: L.s("no_matches_mine"),
                message: L.s("matches_mine_setup"),
                actionTitle: L.s("matches_all"),
                action: { store.showAllLeagues = true }
            )
            .frame(maxHeight: .infinity, alignment: .top)
            .padding(.top, 24)
        } else {
            let feed = store.mineFeed
            if feed.isEmpty {
                Group {
                    if store.feedLoading {
                        KTLoading(title: L.s("loading_matches_day", KTDate.dayLabel(Date())))
                    } else {
                        KTEmptyState(
                            icon: store.liveOnly ? "dot.radiowaves.left.and.right" : "calendar",
                            title: L.s(store.liveOnly ? "no_live_matches" : "no_matches_mine"),
                            message: L.s(store.liveOnly ? "try_all_hint" : "matches_mine_none"),
                            actionTitle: L.s("matches_all"),
                            action: { store.showAllLeagues = true }
                        )
                    }
                }
                .frame(maxHeight: .infinity, alignment: .top)
                .padding(.top, 24)
            } else {
                // زرّ «البطولات المفضلة» مرة واحدة قبل أول بطاقات بطولة من اليوم فصاعداً
                let today = KTDate.startOfDay(Date())
                let pillDay = feed.first(where: { !$0.sections.isEmpty && $0.day >= today })?.id
                ScrollViewReader { proxy in
                    ScrollView {
                        LazyVStack(spacing: 0, pinnedViews: [.sectionHeaders]) {
                            ForEach(feed) { block in
                                Section {
                                    DayHeading(day: block.day, count: block.count)
                                        .id(block.id)
                                    if let top = block.featured {
                                        NavigationLink(value: top) {
                                            FeaturedMatchCard(match: top, arabicNames: settings.arabicNames)
                                        }
                                        .buttonStyle(.plain)
                                        .padding(.bottom, 12)
                                    }
                                    if block.id == pillDay {
                                        favoriteLeaguesPill
                                    }
                                    ForEach(block.sections) { section in
                                        LeagueCard(section: section, arabicNames: settings.arabicNames)
                                            .padding(.bottom, 12)
                                    }
                                } header: {
                                    DayBar(day: block.day, count: block.count)
                                }
                            }
                            attribution
                        }
                        .padding(.bottom, 16)
                    }
                    // يبدأ من اليوم لا من أمس: أمس فوقه لمن يسحب للأعلى
                    .task(id: feed.first?.id) {
                        guard let today = feed.first(where: { KTDate.isSameDay($0.day, Date()) }),
                              today.id != feed.first?.id else { return }
                        try? await Task.sleep(for: .milliseconds(150))
                        proxy.scrollTo(today.id, anchor: .top)
                    }
                    .refreshable { await store.refresh() }
                }
            }
        }
    }

    // MARK: - جميع النتائج

    @ViewBuilder
    private var allScores: some View {
        let sections = store.sections
        if store.isLoading && sections.isEmpty {
            KTLoading(title: L.s("loading_matches_day", KTDate.dayLabel(store.selectedDay)))
                .frame(maxHeight: .infinity, alignment: .top)
                .padding(.top, 24)
        } else if let error = store.errorMessage, sections.isEmpty {
            KTErrorView(message: error) {
                store.load(force: true)
            }
            .frame(maxHeight: .infinity, alignment: .top)
        } else if sections.isEmpty {
            Group {
                if store.liveOnly {
                    KTEmptyState(
                        icon: "dot.radiowaves.left.and.right",
                        title: L.s("no_live_matches"),
                        message: L.s("try_all_hint"),
                        actionTitle: L.s("show_all"),
                        action: { store.liveOnly = false }
                    )
                } else {
                    KTEmptyState(
                        icon: "calendar",
                        title: L.s("no_matches_day"),
                        message: L.s("pick_another_day")
                    )
                }
            }
            .frame(maxHeight: .infinity, alignment: .top)
            .padding(.top, 24)
        } else {
            ScrollView {
                LazyVStack(spacing: 12) {
                    DayBar(day: store.selectedDay, count: store.visibleMatches.count)
                    if let top = store.featured {
                        NavigationLink(value: top) {
                            FeaturedMatchCard(match: top, arabicNames: settings.arabicNames)
                        }
                        .buttonStyle(.plain)
                    }
                    ForEach(sections) { section in
                        LeagueCard(section: section, arabicNames: settings.arabicNames)
                    }
                    attribution
                }
                .padding(.bottom, 16)
            }
            .refreshable { await store.refresh() }
            .ktDismissKeyboardOnScroll()
        }
    }

    /// «البطولات المفضلة»: كبسولة في بداية السطر تفتح اختيار بطولات الجدول.
    private var favoriteLeaguesPill: some View {
        Button { editingLeagues = true } label: {
            Text(L.s("matches_fav_leagues"))
                .font(.system(size: 13))
                .foregroundStyle(MS.text)
                .padding(.horizontal, 16)
                .padding(.vertical, 8)
                .background(Capsule().fill(MS.card))
                .overlay(Capsule().stroke(MS.hairline, lineWidth: 1))
        }
        .buttonStyle(.plain)
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 10)
        .padding(.bottom, 12)
    }

    private var attribution: some View {
        Text(store.attribution)
            .font(.system(size: 10))
            .foregroundStyle(MS.textFaint)
            .padding(.top, 6)
    }

    private func searchField(text: Binding<String>) -> some View {
        HStack(spacing: 8) {
            Image(systemName: "magnifyingglass")
                .foregroundStyle(MS.textFaint)
            TextField(L.s("search_hint_matches"), text: text)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .foregroundStyle(MS.text)
                .focused($searchFocused)
            if !text.wrappedValue.isEmpty {
                Button {
                    text.wrappedValue = ""
                } label: {
                    Image(systemName: "xmark.circle.fill")
                        .foregroundStyle(MS.textFaint)
                }
            }
        }
        .font(.system(size: 14))
        .padding(.horizontal, 12)
        .padding(.vertical, 9)
        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(MS.card))
        .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(MS.hairline, lineWidth: 1))
        .padding(.horizontal, 16)
        .padding(.top, 8)
    }
}

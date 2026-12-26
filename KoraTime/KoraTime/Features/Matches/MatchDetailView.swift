import SwiftUI

struct MatchDetailView: View {

    let match: Match

    @Environment(AppSettings.self) private var settings
    @Environment(AppRouter.self) private var router
    @Environment(\.openURL) private var openURL

    @State private var detail: MatchDetailData?
    @State private var failed = false
    /// الصفحة ظاهرة والتشكيلة المتوقعة وأهم اللاعبين ما زالت تُجلب.
    @State private var extrasPending = false
    /// الفريق المختار في التشكيلة يبقى عند التنقّل بين الأقسام والعودة.
    @State private var lineupSide: Int?
    // القسم الأول التشكيلة، ويمكن اختيار غيره عند التشغيل للقطات: -KTMatchSection stats
    @State private var section: MatchDetailTab = UserDefaults.standard.string(forKey: "KTMatchSection")
        .flatMap { name in MatchDetailTab.allCases.first { "\($0)" == name } } ?? .details
    @State private var reloadToken = 0


    @Environment(\.dismiss) private var dismiss

    /// أسفل الرأس الكبير داخل الصفحة: إذا صعد تحت الشريط المطوي يظهر الشريط.
    @State private var headerBottom: CGFloat = .infinity
    private let compactHeight: CGFloat = 52

    var body: some View {
        ScrollView {
            VStack(spacing: 0) {
                header
                    .background(GeometryReader { geo in
                        Color.clear.preference(key: HeaderBottomKey.self, value: geo.frame(in: .named("detail")).maxY)
                    })
                if MatchDetailLoader.espnID(match) != nil, let detail {
                    MatchDetailTabs(selection: $section,
                                    predicted: detail.home?.isPredicted == true || detail.away?.isPredicted == true)
                }
                VStack(spacing: 12) {
                    if MatchDetailLoader.espnID(match) != nil {
                        sections
                    } else {
                        MatchNotice(text: L.s("match_details_unavailable"))
                    }
                }
                .padding(.horizontal, 10)
                .padding(.top, 12)
                .padding(.bottom, 24)
            }
        }
        .coordinateSpace(name: "detail")
        .onPreferenceChange(HeaderBottomKey.self) { headerBottom = $0 }
        // كما في 365: بالسحب للأسفل ينطوي الرأس في شريط صغير بالشعارين والعدّ،
        // وتبقى الأقسام ثابتة تحته
        .overlay(alignment: .top) {
            if headerBottom <= compactHeight {
                VStack(spacing: 0) {
                    compactHeader
                    if MatchDetailLoader.espnID(match) != nil, let detail {
                        MatchDetailTabs(selection: $section,
                                        predicted: detail.home?.isPredicted == true || detail.away?.isPredicted == true)
                    }
                }
            }
        }
        .background(MS.bg.ignoresSafeArea())
        .toolbar(.hidden, for: .navigationBar)
        .task(id: reloadToken) { await keepLoading() }
        // التشكيلة تُجهَّز بمجرد معرفتها: ملفا الفريقين وصور كل اللاعبين، قبل فتح قسمها
        .task(id: lineupKey) {
            guard let detail, !lineupKey.isEmpty else { return }
            await PlayerPhotos.shared.prefetch([detail.home, detail.away].compactMap { $0 })
        }
    }

    // MARK: - الرأس

    /// رأس الصفحة بخلفية كحلية: البطولة في الأعلى، والفريقان بشعارين كبيرين، وفي
    /// الوسط العدّ التنازلي أو النتيجة.
    private var header: some View {
        VStack(spacing: 0) {
            // كما في 365: الرجوع يساراً والمشاركة يميناً، والبطولة وجولتها بينهما
            HStack(spacing: 0) {
                Button { dismiss() } label: {
                    Image(systemName: "chevron.left")
                        .font(.system(size: 19, weight: .semibold))
                        .foregroundStyle(MS.text)
                        .frame(width: 48, height: 44)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(L.s("back"))
                VStack(spacing: 1) {
                    Text(match.competitionTitle(arabic: settings.arabicNames))
                        .font(.system(size: 14, weight: .bold))
                        .foregroundStyle(MS.text)
                        .lineLimit(1)
                    if let round = match.round, !round.isEmpty {
                        Text(L.s("round_no", round))
                            .font(.system(size: 11))
                            .foregroundStyle(MS.textSecondary)
                            .lineLimit(1)
                    }
                }
                .frame(maxWidth: .infinity)
                .environment(\.layoutDirection, L.current == .ar ? .rightToLeft : .leftToRight)
                ShareLink(item: shareText) {
                    Image(systemName: "square.and.arrow.up")
                        .font(.system(size: 18, weight: .semibold))
                        .foregroundStyle(MS.text)
                        .frame(width: 48, height: 44)
                        .contentShape(Rectangle())
                }
                .accessibilityLabel(L.s("match_share"))
            }
            .environment(\.layoutDirection, .leftToRight)
            .padding(.horizontal, 4)

            HStack(alignment: .center, spacing: 0) {
                teamColumn(name: match.homeTitle(arabic: settings.arabicNames),
                           rawName: match.homeName,
                           badge: match.homeBadge)
                center
                    .frame(width: 132)
                teamColumn(name: match.awayTitle(arabic: settings.arabicNames),
                           rawName: match.awayName,
                           badge: match.awayBadge)
            }
            .padding(.horizontal, 8)
            .padding(.top, 8)
        }
        .padding(.bottom, 18)
        .background(
            LinearGradient(colors: [MS.headerTop, MS.headerBottom], startPoint: .top, endPoint: .bottom)
                .ignoresSafeArea(edges: .top)
        )
    }

    /// نص المشاركة: الفريقان والنتيجة أو «×»، ثم البطولة والموعد.
    private var shareText: String {
        let home = match.homeTitle(arabic: settings.arabicNames)
        let away = match.awayTitle(arabic: settings.arabicNames)
        var text = home
        if let homeScore, let awayScore, status != .scheduled {
            text += " \(homeScore) - \(awayScore) "
        } else {
            text += " × "
        }
        text += away + "\n" + match.competitionTitle(arabic: settings.arabicNames)
        if let kickoff = match.kickoff {
            text += " · " + KTDate.fullDay.string(from: kickoff) + " " + KTDate.time12(kickoff)
        }
        return text
    }

    /// الرأس المطوي: الرجوع يساراً، وفي الوسط شعارا الفريقين وبينهما العدّ أو النتيجة.
    private var compactHeader: some View {
        HStack(spacing: 0) {
            Button { dismiss() } label: {
                Image(systemName: "chevron.left")
                    .font(.system(size: 19, weight: .semibold))
                    .foregroundStyle(MS.text)
                    .frame(width: 48, height: compactHeight)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(L.s("back"))
            HStack(spacing: 12) {
                TeamBadge(name: match.homeName, url: match.homeBadge, size: 26)
                TimelineView(.periodic(from: .now, by: 1)) { context in
                    Text(compactCenter(now: context.date))
                        .font(.system(size: 17, weight: .bold))
                        .foregroundStyle(MS.text)
                        .monospacedDigit()
                        .lineLimit(1)
                }
                TeamBadge(name: match.awayName, url: match.awayBadge, size: 26)
            }
            .frame(maxWidth: .infinity)
            .environment(\.layoutDirection, L.current == .ar ? .rightToLeft : .leftToRight)
            Color.clear.frame(width: 48, height: compactHeight)
        }
        .environment(\.layoutDirection, .leftToRight)
        .padding(.horizontal, 4)
        .frame(height: compactHeight)
        .background(MS.headerTop.ignoresSafeArea(edges: .top))
    }

    private func compactCenter(now: Date) -> String {
        if status == .scheduled, let kickoff = match.kickoff {
            return Self.countdownText(to: kickoff, now: now) ?? KTDate.time12(kickoff)
        }
        if let homeScore, let awayScore { return "\(homeScore) - \(awayScore)" }
        return status.label
    }

    @ViewBuilder
    private var center: some View {
        VStack(spacing: 2) {
            if status == .scheduled {
                if let kickoff = match.kickoff {
                    Text(Self.headerDay(kickoff))
                        .font(.system(size: 12))
                        .foregroundStyle(MS.textSecondary)
                        .lineLimit(1)
                    // يتحدّث كل ثانية وحده، دون إعادة رسم الصفحة كلها
                    TimelineView(.periodic(from: .now, by: 1)) { context in
                        if let clock = Self.countdownText(to: kickoff, now: context.date) {
                            VStack(spacing: 2) {
                                Text(clock)
                                    .font(.system(size: 32, weight: .bold))
                                    .foregroundStyle(MS.text)
                                    .monospacedDigit()
                                    .lineLimit(1)
                                    .minimumScaleFactor(0.7)
                                Text(KTDate.time12(kickoff))
                                    .font(.system(size: 13))
                                    .foregroundStyle(MS.textSecondary)
                            }
                        } else {
                            Text(KTDate.time12(kickoff))
                                .font(.system(size: 30, weight: .bold))
                                .foregroundStyle(MS.text)
                                .monospacedDigit()
                        }
                    }
                } else {
                    Text(status.label)
                        .font(.system(size: 14))
                        .foregroundStyle(MS.textSecondary)
                }
            } else if let home = homeScore, let away = awayScore {
                if status != .live {
                    Text(status.label)
                        .font(.system(size: 12))
                        .foregroundStyle(MS.textSecondary)
                }
                // المضيف يمين: نتيجته على اليمين أيضاً
                HStack(spacing: 8) {
                    Text("\(home)")
                    Text("-")
                    Text("\(away)")
                }
                .font(.system(size: 34, weight: .bold))
                .foregroundStyle(MS.text)
                .monospacedDigit()
                if status == .live {
                    Text(progressText ?? L.s("status_live"))
                        .font(.system(size: 13, weight: .bold))
                        .foregroundStyle(MS.live)
                }
            } else {
                Text(status.label)
                    .font(.system(size: 14, weight: .bold))
                    .foregroundStyle(MS.gold)
            }
        }
    }

    private func teamColumn(name: String, rawName: String, badge: URL?) -> some View {
        VStack(spacing: 8) {
            TeamBadge(name: rawName, url: badge, size: 60)
            Text(name)
                .font(.system(size: 14, weight: .bold))
                .foregroundStyle(MS.text)
                .multilineTextAlignment(.center)
                .lineLimit(2)
                .minimumScaleFactor(0.7)
        }
        .frame(maxWidth: .infinity)
    }

    /// «اليوم» و«غداً»، وأبعد من ذلك «السبت 26 ديسمبر».
    private static func headerDay(_ day: Date) -> String { matchDayTitle(day) }

    /// خلال يوم من البداية عدّ تنازلي بالثواني «2:48:42»، وقبله لا شيء.
    static func countdownText(to kickoff: Date, now: Date) -> String? {
        let left = Int(kickoff.timeIntervalSince(now))
        guard left > 0, left < 24 * 3600 else { return nil }
        return String(format: "%d:%02d:%02d", left / 3600, (left % 3600) / 60, left % 60)
    }

    // MARK: - التشكيلة والأحداث والإحصائيات

    /// الحالة والنتيجة من صفحة المباراة إن وصلت، فتتحدّث وهي مفتوحة.
    private var status: Match.Status {
        if match.status == .postponed || match.status == .canceled { return match.status }
        return detail?.status ?? match.status
    }

    private var homeScore: Int? { detail?.homeScore ?? match.homeScore }
    private var awayScore: Int? { detail?.awayScore ?? match.awayScore }
    private var progressText: String? { detail?.clock ?? match.progress }

    private var lineupKey: String {
        [detail?.home, detail?.away].compactMap { $0 }
            .map { "\($0.teamID):\($0.starters.count):\($0.subs.count)" }
            .joined(separator: "|")
    }

    @ViewBuilder
    private var sections: some View {
        if let detail {
            VStack(spacing: 12) {
                switch section {
                case .details:
                    DetailsSectionView(match: match, detail: detail, arabic: settings.arabicNames)
                case .lineups:
                    LineupSectionView(match: match, detail: detail, arabic: settings.arabicNames,
                                      pending: extrasPending, side: $lineupSide)
                case .events:
                    EventsSectionView(detail: detail, arabic: settings.arabicNames)
                case .stats:
                    StatsSectionView(detail: detail)
                case .form:
                    FormSectionView(match: match, detail: detail, arabic: settings.arabicNames)
                }
            }
        } else if failed {
            MatchNotice(text: L.s("match_details_error")) {
                failed = false
                reloadToken += 1
            }
        } else {
            ProgressView()
                .tint(MS.accent)
                .frame(maxWidth: .infinity)
                .padding(.vertical, 40)
        }
    }

    /// يجلب التفاصيل ثم يحدّثها: كل نصف دقيقة والمباراة جارية، وإلا كل دقيقتين.
    @MainActor
    private func keepLoading() async {
        guard let eventID = MatchDetailLoader.espnID(match) else { return }
        while !Task.isCancelled {
            do {
                // أول فتح: المباراة وحدها تظهر فوراً، ثم تُكمَّل بالمتوقعة وأهم اللاعبين
                if detail == nil {
                    detail = try await MatchDetailLoader.load(eventID: eventID, kickoff: match.kickoff,
                                                              live: status == .live, previous: nil, extras: false)
                    extrasPending = true
                }
                detail = try await MatchDetailLoader.load(eventID: eventID,
                                                          kickoff: match.kickoff,
                                                          live: status == .live,
                                                          previous: detail)
                extrasPending = false
                failed = false
            } catch {
                if Task.isCancelled { return }
                extrasPending = false
                if detail == nil { failed = true }
            }
            let seconds: UInt64 = status == .live ? 30 : 120
            try? await Task.sleep(nanoseconds: seconds * 1_000_000_000)
        }
    }
}

/// موضع أسفل رأس صفحة المباراة أثناء السحب.
private struct HeaderBottomKey: PreferenceKey {
    static var defaultValue: CGFloat = .infinity
    static func reduce(value: inout CGFloat, nextValue: () -> CGFloat) {
        value = min(value, nextValue())
    }
}

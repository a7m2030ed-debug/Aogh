import Combine
import SwiftUI

struct MatchDetailView: View {

    let match: Match

    @Environment(AppSettings.self) private var settings
    @Environment(AppRouter.self) private var router
    @Environment(\.openURL) private var openURL

    @State private var detail: MatchDetailData?
    @State private var failed = false
    // القسم الأول التشكيلة، ويمكن اختيار غيره عند التشغيل للقطات: -KTMatchSection stats
    @State private var section: MatchDetailTab = UserDefaults.standard.string(forKey: "KTMatchSection")
        .flatMap { name in MatchDetailTab.allCases.first { "\($0)" == name } } ?? .details
    @State private var reloadToken = 0


    var body: some View {
        ZStack {
            KTBackground()

            ScrollView {
                VStack(spacing: 16) {
                    scoreboard
                    if status == .scheduled, let kickoff = match.kickoff {
                        // يتحدّث كل ثانية وحده، دون إعادة رسم الصفحة كلها
                        TimelineView(.periodic(from: .now, by: 1)) { context in
                            if let countdown = Self.countdownText(to: kickoff, now: context.date) {
                                Text(countdown)
                                    .font(.system(size: 13, weight: .bold))
                                    .foregroundStyle(KT.accent)
                                    .monospacedDigit()
                                    .padding(.horizontal, 16)
                                    .padding(.vertical, 8)
                                    .background(Capsule().fill(KT.accent.opacity(0.14)))
                            }
                        }
                    }
                    actions
                    // قسم «التفاصيل» فيه الموعد والملعب والبطولة، فلا نكرّرها تحته
                    if MatchDetailLoader.espnID(match) != nil {
                        sections
                    } else {
                        details
                    }
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 12)
            }
        }
        .navigationTitle(match.competitionTitle(arabic: settings.arabicNames))
        .navigationBarTitleDisplayMode(.inline)
        .task(id: reloadToken) { await keepLoading() }
    }

    // MARK: - لوحة النتيجة

    private var scoreboard: some View {
        VStack(spacing: 14) {
            HStack(spacing: 8) {
                if let badge = match.competitionBadge {
                    RemoteImage(url: badge, contentMode: .fit) { EmptyView() }
                        .frame(width: 20, height: 20)
                }
                Text(match.competitionTitle(arabic: settings.arabicNames))
                    .font(.system(size: 12, weight: .semibold))
                    .foregroundStyle(KT.textSecondary)
                if let round = match.round, !round.isEmpty {
                    Text("• " + L.s("round_no", round))
                        .font(.system(size: 12))
                        .foregroundStyle(KT.textFaint)
                }
            }

            HStack(alignment: .top, spacing: 10) {
                teamColumn(name: match.homeTitle(arabic: settings.arabicNames),
                           rawName: match.homeName,
                           badge: match.homeBadge)

                VStack(spacing: 6) {
                    if let home = homeScore, let away = awayScore, status != .scheduled {
                        HStack(spacing: 8) {
                            Text("\(home)")
                            Text("−").foregroundStyle(KT.textFaint)
                            Text("\(away)")
                        }
                        .font(.system(size: 34, weight: .heavy))
                        .foregroundStyle(status == .live ? KT.accent : KT.text)
                        .monospacedDigit()
                    } else if let kickoff = match.kickoff {
                        Text(KTDate.time(kickoff))
                            .font(.system(size: 30, weight: .heavy))
                            .foregroundStyle(KT.text)
                            .monospacedDigit()
                    } else {
                        Text("—")
                            .font(.system(size: 30, weight: .heavy))
                            .foregroundStyle(KT.textFaint)
                    }

                    if status == .live {
                        LiveBadge(text: progressText ?? L.s("status_live"))
                    } else {
                        Text(status.label)
                            .font(.system(size: 11, weight: .semibold))
                            .foregroundStyle(KT.textSecondary)
                    }
                }
                .frame(width: 118)

                teamColumn(name: match.awayTitle(arabic: settings.arabicNames),
                           rawName: match.awayName,
                           badge: match.awayBadge)
            }
        }
        .frame(maxWidth: .infinity)
        .ktCard(padding: 18, radius: 22)
    }

    private func teamColumn(name: String, rawName: String, badge: URL?) -> some View {
        VStack(spacing: 8) {
            TeamBadge(name: rawName, url: badge, size: 58)
            Text(name)
                .font(.system(size: 14, weight: .bold))
                .foregroundStyle(KT.text)
                .multilineTextAlignment(.center)
                .lineLimit(2)
                .minimumScaleFactor(0.7)
        }
        .frame(maxWidth: .infinity)
    }

    // MARK: - الأزرار

    private var actions: some View {
        VStack(spacing: 10) {
            HStack(spacing: 10) {
                actionButton(title: L.s("open_channels"),
                             icon: "play.tv.fill",
                             prominent: true) {
                    router.openChannels()
                }
                actionButton(title: L.s("match_news"), icon: "newspaper.fill", prominent: false) {
                    router.openNews(query: "\(match.homeName) \(match.awayName)")
                }
            }
        }
    }

    private func actionButton(title: String,
                              icon: String,
                              prominent: Bool,
                              action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 7) {
                Image(systemName: icon)
                    .font(.system(size: 13, weight: .semibold))
                Text(title)
                    .font(.system(size: 13, weight: .bold))
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 12)
            .background(
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .fill(prominent ? KT.accent.opacity(0.18) : KT.card)
            )
            .overlay(
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .stroke(prominent ? KT.accent.opacity(0.6) : KT.hairline, lineWidth: 1)
            )
            .foregroundStyle(prominent ? KT.accent : KT.textSecondary)
        }
        .buttonStyle(.plain)
    }

    // MARK: - التفاصيل

    private var details: some View {
        VStack(spacing: 0) {
            if let kickoff = match.kickoff {
                detailRow(icon: "calendar", title: L.s("detail_kickoff"),
                          value: "\(KTDate.fullDay.string(from: kickoff)) — \(KTDate.time(kickoff))")
                divider
            }
            if let venue = match.venue, !venue.isEmpty {
                detailRow(icon: "mappin.and.ellipse", title: L.s("detail_venue"), value: venue)
                divider
            }
            detailRow(icon: "flag.2.crossed", title: L.s("detail_competition"),
                      value: match.competitionTitle(arabic: settings.arabicNames))
            divider
            detailRow(icon: "clock.arrow.circlepath", title: L.s("detail_status"), value: status.label)
        }
        .ktCard(padding: 4, radius: 18)
    }

    private var divider: some View {
        Rectangle()
            .fill(KT.hairline)
            .frame(height: 1)
            .padding(.horizontal, 12)
    }

    private func detailRow(icon: String, title: String, value: String) -> some View {
        HStack(spacing: 10) {
            Image(systemName: icon)
                .font(.system(size: 13))
                .foregroundStyle(KT.accent.opacity(0.85))
                .frame(width: 22)
            Text(title)
                .font(.system(size: 13))
                .foregroundStyle(KT.textSecondary)
            Spacer(minLength: 8)
            Text(value)
                .font(.system(size: 13, weight: .semibold))
                .foregroundStyle(KT.text)
                .multilineTextAlignment(.trailing)
                .lineLimit(2)
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 12)
    }

    /// خلال يوم من البداية: عدّ بالثواني «02:48:42»، وقبله «بعد ٢ ي ٣ س».
    private static func countdownText(to kickoff: Date, now: Date) -> String? {
        let left = Int(kickoff.timeIntervalSince(now))
        guard left > 0 else { return nil }
        if left < 24 * 3600 {
            let clock = String(format: "%02d:%02d:%02d", left / 3600, (left % 3600) / 60, left % 60)
            return L.s("kickoff_countdown") + " " + clock
        }
        return KTDate.countdown(to: kickoff).map { L.s("starts_in", $0) }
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

    @ViewBuilder
    private var sections: some View {
        if let detail {
            VStack(spacing: 12) {
                MatchDetailTabs(selection: $section)
                switch section {
                case .details:
                    DetailsSectionView(match: match, detail: detail, arabic: settings.arabicNames)
                case .lineups:
                    LineupSectionView(match: match, detail: detail, arabic: settings.arabicNames)
                case .events:
                    EventsSectionView(detail: detail)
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
                .tint(KT.accent)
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
                detail = try await MatchDetailLoader.load(eventID: eventID,
                                                          kickoff: match.kickoff,
                                                          live: status == .live,
                                                          previous: detail)
                failed = false
            } catch {
                if Task.isCancelled { return }
                if detail == nil { failed = true }
            }
            let seconds: UInt64 = status == .live ? 30 : 120
            try? await Task.sleep(nanoseconds: seconds * 1_000_000_000)
        }
    }
}

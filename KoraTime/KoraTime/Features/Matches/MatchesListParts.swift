import SwiftUI

// MARK: - أجزاء جدول المباريات
// كل بطولة في بطاقة واحدة، وأبرز مباراة في الأعلى، و«مبارياتي / كل المباريات».
// نسخة مطابقة لـ MatchesScreen.kt في أندرويد.

/// «مباراة واحدة» و«مباراتان» و«٧ مباريات» و«١٥ مباراة».
func matchesCountText(_ count: Int) -> String {
    switch count {
    case 1: return L.s("matches_count_one")
    case 2: return L.s("matches_count_two")
    case 3...10: return L.s("matches_count_few", count)
    default: return L.s("matches_count_many", count)
    }
}

/// «مبارياتي» (البطولات المختارة والفرق المفضّلة) أو كل مباريات اليوم.
struct MineToggle: View {
    @Binding var showAll: Bool

    var body: some View {
        HStack(spacing: 4) {
            segment(title: L.s("matches_mine"), all: false)
            segment(title: L.s("matches_all"), all: true)
        }
        .padding(4)
        .background(RoundedRectangle(cornerRadius: 14, style: .continuous).fill(KT.card))
        .padding(.horizontal, 16)
        .padding(.vertical, 6)
    }

    private func segment(title: String, all: Bool) -> some View {
        let selected = all == showAll
        return Button {
            withAnimation(.snappy) { showAll = all }
        } label: {
            Text(title)
                .font(.system(size: 13, weight: selected ? .bold : .medium))
                .foregroundStyle(selected ? KT.accent : KT.textSecondary)
                .frame(maxWidth: .infinity)
                .padding(.vertical, 9)
                .background(
                    RoundedRectangle(cornerRadius: 10, style: .continuous)
                        .fill(selected ? KT.accent.opacity(0.16) : Color.clear)
                )
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

/// بطاقة بطولة: رأس بشعارها واسمها وعدد مبارياتها، ثم مبارياتها صفوفاً.
struct LeagueCard: View {
    let section: MatchSection
    let arabicNames: Bool

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 8) {
                TeamBadge(name: section.title, url: section.badge, size: 22)
                Text(section.title)
                    .font(.system(size: 14, weight: .bold))
                    .foregroundStyle(KT.text)
                    .lineLimit(1)
                    .frame(maxWidth: .infinity, alignment: .leading)
                if section.liveCount > 0 {
                    Text(L.s("section_live_count", section.liveCount))
                        .font(.system(size: 11))
                        .foregroundStyle(KT.live)
                }
                Text("\(section.matches.count)")
                    .font(.system(size: 11, weight: .bold))
                    .foregroundStyle(KT.textFaint)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 2)
                    .background(Capsule().fill(KT.card))
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 10)
            .background(KT.cardHigh)

            ForEach(Array(section.matches.enumerated()), id: \.element.id) { index, match in
                if index > 0 {
                    Rectangle().fill(KT.hairline).frame(height: 1).padding(.horizontal, 12)
                }
                NavigationLink(value: match) {
                    MatchLine(match: match, arabicNames: arabicNames)
                }
                .buttonStyle(.plain)
            }
        }
        .background(KT.card)
        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
    }
}

/// صف مباراة داخل بطاقة البطولة: المضيف يميناً والضيف يساراً بحكم RTL.
struct MatchLine: View {
    let match: Match
    let arabicNames: Bool

    var body: some View {
        HStack(spacing: 6) {
            team(name: match.homeTitle(arabic: arabicNames), rawName: match.homeName, badge: match.homeBadge, isHome: true)
            VStack(spacing: 2) {
                if match.hasScore, match.status != .scheduled {
                    Text("\(match.homeScore ?? 0) − \(match.awayScore ?? 0)")
                        .font(.system(size: 16, weight: .heavy))
                        .foregroundStyle(match.isLive ? KT.accent : KT.text)
                        .monospacedDigit()
                        .environment(\.layoutDirection, .leftToRight)
                } else {
                    Text(match.kickoff.map { KTDate.time($0) } ?? "—")
                        .font(.system(size: 15, weight: .bold))
                        .foregroundStyle(KT.text)
                        .monospacedDigit()
                }
                if match.isLive {
                    LiveBadge(text: match.progress ?? L.s("status_live"), compact: true)
                } else if match.status != .scheduled {
                    Text(match.centerCaption)
                        .font(.system(size: 10, weight: .medium))
                        .foregroundStyle(match.status == .finished ? KT.textFaint : KT.gold)
                        .lineLimit(1)
                }
            }
            .frame(width: 70)
            team(name: match.awayTitle(arabic: arabicNames), rawName: match.awayName, badge: match.awayBadge, isHome: false)
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 10)
        .contentShape(Rectangle())
    }

    private func team(name: String, rawName: String, badge: URL?, isHome: Bool) -> some View {
        HStack(spacing: 6) {
            if isHome {
                teamName(name, alignment: .leading)
                TeamBadge(name: rawName, url: badge, size: 26)
            } else {
                TeamBadge(name: rawName, url: badge, size: 26)
                teamName(name, alignment: .trailing)
            }
        }
        .frame(maxWidth: .infinity, alignment: isHome ? .leading : .trailing)
    }

    private func teamName(_ name: String, alignment: TextAlignment) -> some View {
        Text(name)
            .font(.system(size: 13, weight: .semibold))
            .foregroundStyle(KT.text)
            .lineLimit(2)
            .minimumScaleFactor(0.8)
            .multilineTextAlignment(alignment)
    }
}

/// أبرز مباراة في اليوم، أكبر من بقية الصفوف وفيها العدّ التنازلي.
struct FeaturedMatchCard: View {
    let match: Match
    let arabicNames: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 6) {
                Text(L.s("matches_featured"))
                    .font(.system(size: 12, weight: .bold))
                    .foregroundStyle(KT.accent)
                Text("· " + match.competitionTitle(arabic: arabicNames))
                    .font(.system(size: 12))
                    .foregroundStyle(KT.textSecondary)
                    .lineLimit(1)
            }
            HStack(alignment: .center) {
                team(name: match.homeTitle(arabic: arabicNames), rawName: match.homeName, badge: match.homeBadge)
                VStack(spacing: 4) {
                    if match.hasScore, match.status != .scheduled {
                        Text("\(match.homeScore ?? 0) − \(match.awayScore ?? 0)")
                            .font(.system(size: 26, weight: .heavy))
                            .foregroundStyle(match.isLive ? KT.accent : KT.text)
                            .monospacedDigit()
                            .environment(\.layoutDirection, .leftToRight)
                    } else {
                        Text(match.kickoff.map { KTDate.time($0) } ?? "—")
                            .font(.system(size: 22, weight: .bold))
                            .foregroundStyle(KT.text)
                            .monospacedDigit()
                    }
                    caption
                }
                .frame(width: 110)
                team(name: match.awayTitle(arabic: arabicNames), rawName: match.awayName, badge: match.awayBadge)
            }
        }
        .padding(14)
        .background(RoundedRectangle(cornerRadius: 18, style: .continuous).fill(KT.card))
        .overlay(
            RoundedRectangle(cornerRadius: 18, style: .continuous)
                .stroke((match.isLive ? KT.live : KT.accent).opacity(0.45), lineWidth: 1)
        )
        .contentShape(Rectangle())
    }

    @ViewBuilder
    private var caption: some View {
        if match.isLive {
            LiveBadge(text: match.progress ?? L.s("status_live"), compact: true)
        } else if match.status == .scheduled, let kickoff = match.kickoff {
            TimelineView(.periodic(from: .now, by: 1)) { context in
                let left = Int(kickoff.timeIntervalSince(context.date))
                Text(left > 0 && left < 24 * 3600
                     ? String(format: "%02d:%02d:%02d", left / 3600, (left % 3600) / 60, left % 60)
                     : KTDate.dayLabel(kickoff))
                    .font(.system(size: 12, weight: .bold))
                    .foregroundStyle(KT.accent)
                    .monospacedDigit()
            }
        } else {
            Text(match.centerCaption)
                .font(.system(size: 11))
                .foregroundStyle(KT.textFaint)
        }
    }

    private func team(name: String, rawName: String, badge: URL?) -> some View {
        VStack(spacing: 6) {
            TeamBadge(name: rawName, url: badge, size: 46)
            Text(name)
                .font(.system(size: 13, weight: .bold))
                .foregroundStyle(KT.text)
                .multilineTextAlignment(.center)
                .lineLimit(2)
                .minimumScaleFactor(0.8)
        }
        .frame(maxWidth: .infinity)
    }
}

/// تقويم لاختيار أي يوم خارج شريط الأيام.
struct CalendarSheet: View {
    let selected: Date
    let onPick: (Date) -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var date: Date

    init(selected: Date, onPick: @escaping (Date) -> Void) {
        self.selected = selected
        self.onPick = onPick
        _date = State(initialValue: selected)
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                DatePicker(L.s("pick_date"), selection: $date, displayedComponents: .date)
                    .datePickerStyle(.graphical)
                    .tint(KT.accent)
                    .padding(.horizontal, 16)
                    .environment(\.locale, KTDate.locale)
                Spacer(minLength: 0)
            }
                .navigationTitle(L.s("pick_date"))
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button(L.s("cancel")) { dismiss() }
                    }
                    ToolbarItem(placement: .confirmationAction) {
                        Button(L.s("choose")) {
                            onPick(date)
                            dismiss()
                        }
                        .bold()
                    }
                }
        }
        .presentationDetents([.medium, .large])
    }
}

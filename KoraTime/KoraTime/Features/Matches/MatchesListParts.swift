import SwiftUI

// MARK: - أجزاء جدول المباريات
// «نتائجي | جميع النتائج»، وكل بطولة في بطاقة رمادية، وأبرز مباراة في الأعلى.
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

/// «اليوم» و«أمس» و«غداً»، وغيرها «السبت 26 ديسمبر».
func matchDayTitle(_ day: Date) -> String {
    let today = KTDate.startOfDay(Date())
    let near = (-1...1).contains { KTDate.isSameDay(day, KTDate.adding(days: $0, to: today)) }
    return near ? KTDate.dayLabel(day) : KTDate.weekdayAndDate.string(from: day)
}

/// «نتائجي | جميع النتائج» بخط أزرق تحت المختار.
struct ScoresTabs: View {
    @Binding var showAll: Bool

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 0) {
                tab(title: L.s("matches_mine"), all: false)
                tab(title: L.s("matches_all"), all: true)
            }
            Rectangle().fill(MS.hairline).frame(height: 1)
        }
    }

    private func tab(title: String, all: Bool) -> some View {
        let on = all == showAll
        return Button {
            showAll = all
        } label: {
            VStack(spacing: 0) {
                Text(title)
                    .font(.system(size: 15, weight: on ? .bold : .medium))
                    .foregroundStyle(on ? MS.text : MS.textSecondary)
                    .padding(.vertical, 11)
                Rectangle()
                    .fill(on ? MS.accent : Color.clear)
                    .frame(height: 3)
            }
            .frame(maxWidth: .infinity)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

/// أزرار الشريط العلوي لتبويب المباريات كما في 365، من اليسار: «مباشر»
/// والتقويم برقم اليوم والبحث.
struct MatchesTopActions: View {
    @Environment(MatchesStore.self) private var store

    var body: some View {
        HStack(spacing: 14) {
            Button {
                store.liveOnly.toggle()
            } label: {
                Text(L.s("live_pill"))
                    .font(.system(size: 12, weight: .bold))
                    .foregroundStyle(store.liveOnly ? Color.white : MS.textSecondary)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 5)
                    .background(Capsule().fill(store.liveOnly ? MS.live : MS.cardHigh))
            }
            .buttonStyle(.plain)

            Button {
                store.calendarOpen = true
            } label: {
                CalendarIcon(day: store.showAllLeagues ? store.selectedDay : Date())
            }
            .buttonStyle(.plain)
            .accessibilityLabel(L.s("pick_date"))

            Button {
                store.searchOpen.toggle()
                // البحث في كل مباريات اليوم المختار
                if store.searchOpen { store.showAllLeagues = true } else { store.query = "" }
            } label: {
                Image(systemName: store.searchOpen ? "xmark" : "magnifyingglass")
                    .font(.system(size: 17, weight: .semibold))
                    .foregroundStyle(MS.textSecondary)
            }
            .accessibilityLabel(L.s("search_hint_matches"))
        }
    }
}

/// أيقونة تقويم برقم اليوم داخلها.
struct CalendarIcon: View {
    let day: Date

    var body: some View {
        VStack(spacing: 0) {
            Rectangle().fill(MS.textSecondary).frame(height: 4)
            Text(KTDate.dayNumber.string(from: day))
                .font(.system(size: 10, weight: .bold))
                .foregroundStyle(MS.text)
                .frame(maxHeight: .infinity)
        }
        .frame(width: 22, height: 22)
        .clipShape(RoundedRectangle(cornerRadius: 4))
        .overlay(RoundedRectangle(cornerRadius: 4).stroke(MS.textSecondary, lineWidth: 1.6))
        .frame(width: 36, height: 36)
        .contentShape(Rectangle())
    }
}

/// الشريط الثابت أعلى كل يوم: «اليوم (مباراة واحدة)».
struct DayBar: View {
    let day: Date
    let count: Int

    var body: some View {
        HStack(spacing: 0) {
            Text(matchDayTitle(day))
                .font(.system(size: 13, weight: .bold))
                .foregroundStyle(MS.text)
            if count > 0 {
                Text(" (\(matchesCountText(count)))")
                    .font(.system(size: 13))
                    .foregroundStyle(MS.textSecondary)
            }
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 7)
        .background(MS.bar)
    }
}

/// عنوان اليوم في وسط القائمة: «— اليوم —» وتحته عدد مبارياته.
struct DayHeading: View {
    let day: Date
    let count: Int

    var body: some View {
        VStack(spacing: 2) {
            Text("—  \(matchDayTitle(day))  —")
                .font(.system(size: 17, weight: .medium))
                .foregroundStyle(MS.text)
            if count > 0 {
                Text(matchesCountText(count))
                    .font(.system(size: 13))
                    .foregroundStyle(MS.textSecondary)
            }
        }
        .frame(maxWidth: .infinity)
        .padding(.top, 18)
        .padding(.bottom, 12)
    }
}

/// بطاقة بطولة: رأس بشعارها واسمها، ثم صفوف مبارياتها.
struct LeagueCard: View {
    let section: MatchSection
    let arabicNames: Bool

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 10) {
                TeamBadge(name: section.title, url: section.badge, size: 24)
                Text(section.title)
                    .font(.system(size: 15, weight: .bold))
                    .foregroundStyle(MS.text)
                    .lineLimit(1)
                    .frame(maxWidth: .infinity, alignment: .leading)
                if section.liveCount > 0 {
                    Text(L.s("section_live_count", section.liveCount))
                        .font(.system(size: 11))
                        .foregroundStyle(MS.live)
                }
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 11)

            ForEach(section.matches) { match in
                Rectangle().fill(MS.hairline).frame(height: 1)
                NavigationLink(value: match) {
                    MatchLine(match: match, arabicNames: arabicNames)
                }
                .buttonStyle(.plain)
            }
        }
        .background(MS.card)
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        .padding(.horizontal, 10)
    }
}

/// صف مباراة: اسم المضيف وشعاره يميناً، والموعد أو النتيجة وسطاً، والضيف يساراً.
struct MatchLine: View {
    let match: Match
    let arabicNames: Bool

    var body: some View {
        HStack(spacing: 0) {
            MatchSide(name: match.homeTitle(arabic: arabicNames), rawName: match.homeName, badge: match.homeBadge, isHome: true)
            MatchCenter(match: match, big: false)
                .frame(width: 92)
            MatchSide(name: match.awayTitle(arabic: arabicNames), rawName: match.awayName, badge: match.awayBadge, isHome: false)
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 14)
        .contentShape(Rectangle())
    }
}

struct MatchSide: View {
    let name: String
    let rawName: String
    let badge: URL?
    let isHome: Bool

    var body: some View {
        HStack(spacing: 8) {
            if isHome {
                label(.leading)
                TeamBadge(name: rawName, url: badge, size: 28)
            } else {
                TeamBadge(name: rawName, url: badge, size: 28)
                label(.trailing)
            }
        }
        .frame(maxWidth: .infinity, alignment: isHome ? .leading : .trailing)
    }

    private func label(_ alignment: TextAlignment) -> some View {
        Text(name)
            .font(.system(size: 14, weight: .medium))
            .foregroundStyle(MS.text)
            .lineLimit(2)
            .minimumScaleFactor(0.8)
            .multilineTextAlignment(alignment)
    }
}

/// وسط الصف: الموعد قبل البداية، والنتيجة مع الدقيقة أو «انتهت» بعدها.
struct MatchCenter: View {
    let match: Match
    let big: Bool

    var body: some View {
        VStack(spacing: 2) {
            if match.hasScore, match.status != .scheduled {
                if !match.isLive {
                    Text(match.centerCaption)
                        .font(.system(size: 11))
                        .foregroundStyle(MS.textSecondary)
                        .lineLimit(1)
                }
                // المضيف يمين: نتيجته على اليمين أيضاً
                HStack(spacing: 6) {
                    Text("\(match.homeScore ?? 0)")
                    Text("-")
                    Text("\(match.awayScore ?? 0)")
                }
                .font(.system(size: big ? 22 : 18, weight: .bold))
                .foregroundStyle(MS.text)
                .monospacedDigit()
                if match.isLive {
                    Text(match.progress ?? L.s("status_live"))
                        .font(.system(size: 11, weight: .bold))
                        .foregroundStyle(MS.live)
                        .lineLimit(1)
                }
            } else if match.status == .postponed || match.status == .canceled {
                Text(match.centerCaption)
                    .font(.system(size: 13, weight: .bold))
                    .foregroundStyle(MS.gold)
                    .lineLimit(1)
            } else {
                Text(match.kickoff.map { KTDate.time12($0) } ?? "–")
                    .font(.system(size: big ? 21 : 17, weight: .medium))
                    .foregroundStyle(MS.text)
                    .monospacedDigit()
            }
        }
    }
}

/// أبرز مباراة: بطاقة برأس «أبرز المباريات» واسم البطولة، والعدّ التنازلي قبل البداية.
struct FeaturedMatchCard: View {
    let match: Match
    let arabicNames: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            HStack(spacing: 8) {
                Text("★")
                    .font(.system(size: 15))
                    .foregroundStyle(MS.accent)
                Text(L.s("matches_featured"))
                    .font(.system(size: 15, weight: .bold))
                    .foregroundStyle(MS.text)
                Spacer(minLength: 0)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 11)
            Rectangle().fill(MS.hairline).frame(height: 1)
            Text(match.competitionTitle(arabic: arabicNames))
                .font(.system(size: 11))
                .foregroundStyle(MS.textSecondary)
                .lineLimit(1)
                .padding(.horizontal, 12)
                .padding(.top, 8)
            HStack(spacing: 0) {
                MatchSide(name: match.homeTitle(arabic: arabicNames), rawName: match.homeName, badge: match.homeBadge, isHome: true)
                VStack(spacing: 2) {
                    MatchCenter(match: match, big: true)
                    if match.status == .scheduled, let kickoff = match.kickoff {
                        TimelineView(.periodic(from: .now, by: 1)) { context in
                            Text(Self.countdown(to: kickoff, now: context.date))
                                .font(.system(size: 12, weight: .bold))
                                .foregroundStyle(MS.accent)
                                .monospacedDigit()
                        }
                    }
                }
                .frame(width: 100)
                MatchSide(name: match.awayTitle(arabic: arabicNames), rawName: match.awayName, badge: match.awayBadge, isHome: false)
            }
            .padding(.horizontal, 12)
            .padding(.top, 4)
            .padding(.bottom, 14)
        }
        .background(MS.card)
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
        .padding(.horizontal, 10)
        .contentShape(Rectangle())
    }

    /// خلال يوم من البداية «2:48:42»، وقبله لا شيء.
    static func countdown(to kickoff: Date, now: Date) -> String {
        let left = Int(kickoff.timeIntervalSince(now))
        guard left > 0, left < 24 * 3600 else { return "" }
        return String(format: "%d:%02d:%02d", left / 3600, (left % 3600) / 60, left % 60)
    }
}

/// شريط الأيام في «جميع النتائج»: نص فقط، والمختار أزرق بخط تحته.
struct DateStrip: View {
    let days: [Date]
    let selected: Date
    let onSelect: (Date) -> Void

    var body: some View {
        ScrollViewReader { proxy in
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 0) {
                    ForEach(days, id: \.timeIntervalSince1970) { day in
                        cell(day).id(day.timeIntervalSince1970)
                    }
                }
                .padding(.horizontal, 8)
            }
            // عند الفتح نُظهر اليوم، وإذا اختير تاريخ من التقويم خارج الشريط نُظهره
            .task(id: days.first) {
                try? await Task.sleep(for: .milliseconds(300))
                let target = days.first(where: { KTDate.isSameDay($0, selected) }) ?? KTDate.startOfDay(Date())
                proxy.scrollTo(target.timeIntervalSince1970, anchor: .center)
            }
        }
    }

    private func cell(_ day: Date) -> some View {
        let on = KTDate.isSameDay(day, selected)
        return Button {
            onSelect(day)
        } label: {
            VStack(spacing: 2) {
                Text(KTDate.shortDayLabel(day))
                    .font(.system(size: 12, weight: on ? .bold : .medium))
                    .foregroundStyle(on ? MS.accent : MS.textSecondary)
                    .lineLimit(1)
                Text("\(KTDate.dayNumber.string(from: day)) \(KTDate.shortMonth.string(from: day))")
                    .font(.system(size: 11))
                    .foregroundStyle(on ? MS.accent : MS.textFaint)
                    .lineLimit(1)
                Rectangle()
                    .fill(on ? MS.accent : Color.clear)
                    .frame(width: 40, height: 2.5)
                    .padding(.top, 4)
            }
            .frame(width: 68)
            .padding(.top, 8)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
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
                    .tint(MS.accent)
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

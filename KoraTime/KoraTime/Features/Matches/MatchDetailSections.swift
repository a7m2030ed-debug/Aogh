import SwiftUI

// MARK: - أقسام صفحة المباراة: التشكيلة والأحداث والإحصائيات وآخر المباريات
// نسخة مطابقة لـ MatchDetailScreen.kt في أندرويد.

enum MatchDetailTab: Int, CaseIterable {
    case details, lineups, events, stats, form

    var title: String {
        switch self {
        case .details: return L.s("match_tab_details")
        case .lineups: return L.s("match_tab_lineups")
        case .events: return L.s("match_tab_events")
        case .stats: return L.s("match_tab_stats")
        case .form: return L.s("match_tab_form")
        }
    }
}

struct MatchDetailTabs: View {
    @Binding var selection: MatchDetailTab
    /// التشكيلة متوقعة؟ يصير اسم القسم «التشكيل المتوقع».
    var predicted = false

    var body: some View {
        // خمسة أقسام لا تتّسع لها الشاشة الضيقة: الشريط يُسحب أفقياً
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 4) {
                ForEach(MatchDetailTab.allCases, id: \.self) { item in
                    let selected = item == selection
                    Button { selection = item } label: {
                        Text(item == .lineups && predicted ? L.s("match_tab_predicted") : item.title)
                            .font(.system(size: 14, weight: selected ? .semibold : .medium))
                            .lineLimit(1)
                            .foregroundStyle(selected ? MS.text : MS.textSecondary)
                            .padding(.horizontal, 16)
                            .padding(.vertical, 7)
                            .overlay(Capsule().stroke(selected ? MS.accent : Color.clear, lineWidth: 1.5))
                            .contentShape(Capsule())
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(.horizontal, 8)
            .padding(.vertical, 10)
        }
        .background(MS.bar)
    }
}

/// بطاقة رمادية بعنوان وخط تحته، كما في بقية الأقسام.
struct Card365<Content: View>: View {
    let title: String?
    @ViewBuilder let content: () -> Content

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            if let title {
                Text(title)
                    .font(.system(size: 15, weight: .bold))
                    .foregroundStyle(MS.text)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 12)
                Rectangle().fill(MS.hairline).frame(height: 1)
            }
            content()
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(MS.card)
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
    }
}

struct MatchNotice: View {
    let text: String
    var onRetry: (() -> Void)?

    var body: some View {
        VStack(spacing: 8) {
            Text(text)
                .font(.system(size: 13))
                .foregroundStyle(MS.textSecondary)
                .multilineTextAlignment(.center)
            if let onRetry {
                Button(L.s("retry"), action: onRetry)
                    .font(.system(size: 13, weight: .bold))
                    .foregroundStyle(MS.accent)
            }
        }
        .frame(maxWidth: .infinity)
        .padding(18)
        .background(MS.card)
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
    }
}

// MARK: - ألوان الفرق

/// لون قميص الفريق بمكوّناته، لنقيس قربه من العشب ومن لون الخصم.
struct TeamColor {
    let r: Double
    let g: Double
    let b: Double

    static let grass = TeamColor(r: 0.184, g: 0.490, b: 0.231)
    static let white = TeamColor(r: 0xF2 / 255, g: 0xF2 / 255, b: 0xF2 / 255)
    static let accent = TeamColor(r: 0.176, g: 0.549, b: 1.0)

    /// من hex كما ترسله ESPN، والأخضر القريب من العشب يُستبدل لأنه يختفي على الملعب.
    static func from(_ hex: String?, fallback: TeamColor) -> TeamColor {
        guard var text = hex?.trimmingCharacters(in: .whitespaces) else { return fallback }
        if text.hasPrefix("#") { text.removeFirst() }
        guard text.count == 6, let value = Int(text, radix: 16) else { return fallback }
        let color = TeamColor(r: Double((value >> 16) & 0xFF) / 255,
                              g: Double((value >> 8) & 0xFF) / 255,
                              b: Double(value & 0xFF) / 255)
        return color.clashes(with: .grass) ? fallback : color
    }

    func clashes(with other: TeamColor) -> Bool {
        let (dr, dg, db) = (r - other.r, g - other.g, b - other.b)
        return dr * dr + dg * dg + db * db < 0.06
    }

    var color: Color { Color(red: r, green: g, blue: b) }

    /// فاتح بما يكفي ليُكتب الرقم عليه بلون داكن.
    var isLight: Bool {
        func linear(_ c: Double) -> Double { c <= 0.04045 ? c / 12.92 : pow((c + 0.055) / 1.055, 2.4) }
        return 0.2126 * linear(r) + 0.7152 * linear(g) + 0.0722 * linear(b) > 0.55
    }
}

private let shortDate: DateFormatter = {
    let formatter = DateFormatter()
    formatter.locale = Locale(identifier: "en_US_POSIX")
    formatter.dateFormat = "d/M"
    return formatter
}()

private struct CardMark: View {
    let red: Bool
    var width: CGFloat = 8
    var height: CGFloat = 11

    var body: some View {
        RoundedRectangle(cornerRadius: 2)
            .fill(red ? MS.live : MS.gold)
            .frame(width: width, height: height)
    }
}

// MARK: - التفاصيل

private let yearDate: DateFormatter = {
    let formatter = DateFormatter()
    formatter.locale = Locale(identifier: "en_US_POSIX")
    formatter.dateFormat = "d/M/yy"
    return formatter
}()

struct DetailsSectionView: View {
    let match: Match
    let detail: MatchDetailData
    let arabic: Bool

    var body: some View {
        VStack(spacing: 12) {
            MatchInfoCard(match: match, detail: detail, arabic: arabic)
            if let top = detail.topPlayers {
                TopPlayersCard(top: top, homeID: detail.homeID, awayID: detail.awayID, arabic: arabic)
            }
            if !detail.homeForm.isEmpty || !detail.awayForm.isEmpty {
                PerformanceCard(detail: detail)
            }
            if !detail.standings.isEmpty {
                StandingsCard(detail: detail, arabic: arabic)
            }
            if let h2h = detail.headToHead {
                CompareCard(match: match, h2h: h2h)
            }
        }
    }
}

/// «معلومات حول المباراة»: القيمة وتحتها وصفها، والأيقونة في الطرف الآخر.
private struct MatchInfoCard: View {
    let match: Match
    let detail: MatchDetailData
    let arabic: Bool
    // من الملف المُعدّ مسبقاً: اسم الملعب بالعربية وسعته وبلده، والقناة الناقلة
    @State private var venueInfo: VenueInfo?
    @State private var tv: String?

    private struct InfoLine: Identifiable {
        let id: String
        let icon: String
        let value: String
        let sub: String?
    }

    private var lines: [InfoLine] {
        var rows: [InfoLine] = []
        if let kickoff = match.kickoff ?? detail.kickoff {
            rows.append(InfoLine(id: "kickoff", icon: "calendar", value: KTDate.fullDay.string(from: kickoff),
                                 sub: KTDate.time12(kickoff)))
        }
        let competition = match.competition.isEmpty
            ? ArabicNames.league(detail.competition ?? "", enabled: arabic)
            : match.competitionTitle(arabic: arabic)
        if !competition.isEmpty {
            rows.append(InfoLine(id: "competition", icon: "trophy.fill", value: competition,
                                 sub: L.s("detail_competition")))
        }
        let info = detail.info
        if let referee = info?.referee {
            rows.append(InfoLine(id: "referee", icon: "person.fill", value: referee, sub: L.s("detail_referee")))
        }
        let arabicVenue = arabic ? venueInfo?.name : nil
        if let venue = arabicVenue ?? info?.venue ?? match.venue, !venue.isEmpty {
            let formatter = NumberFormatter()
            formatter.numberStyle = .decimal
            formatter.locale = Locale(identifier: "en_US")
            // كما في 365: «الملعب، البلد» وتحته السعة (أو الحضور إن لم تُعرف السعة)
            let place = [venue, (arabic ? venueInfo?.country : nil) ?? info?.city].compactMap { $0 }.joined(separator: "، ")
            var sub: String?
            if let capacity = venueInfo?.capacity {
                sub = L.s("match_venue_capacity", formatter.string(from: NSNumber(value: capacity)) ?? "\(capacity)")
            } else if let attendance = info?.attendance {
                sub = L.s("detail_attendance") + " " + (formatter.string(from: NSNumber(value: attendance)) ?? "\(attendance)")
            }
            rows.append(InfoLine(id: "venue", icon: "mappin.circle.fill", value: place, sub: sub))
        }
        if let tv {
            rows.append(InfoLine(id: "tv", icon: "tv.fill", value: L.s("match_tv"), sub: tv))
        }
        return rows
    }

    var body: some View {
        content
            .task(id: detail.eventID) {
                venueInfo = await PlayerPhotos.shared.venue(id: detail.venueID)
                tv = await PlayerPhotos.shared.tv(leagueSlug: detail.leagueSlug)
            }
    }

    @ViewBuilder
    private var content: some View {
        let rows = lines
        if !rows.isEmpty {
            Card365(title: L.s("match_info_title")) {
                ForEach(Array(rows.enumerated()), id: \.element.id) { index, line in
                    if index > 0 {
                        Rectangle().fill(MS.hairline).frame(height: 1).padding(.horizontal, 14)
                    }
                    HStack(spacing: 10) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(line.value)
                                .font(.system(size: 14, weight: .semibold))
                                .foregroundStyle(MS.text)
                                .lineLimit(2)
                            if let sub = line.sub {
                                Text(sub)
                                    .font(.system(size: 12))
                                    .foregroundStyle(MS.textSecondary)
                                    .lineLimit(1)
                            }
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                        Image(systemName: line.icon)
                            .font(.system(size: 18))
                            .foregroundStyle(MS.accent)
                            .frame(width: 24)
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 11)
                }
            }
        }
    }
}

/// «أهم اللاعبين» كما في 365: لكل خط لاعب من كل فريق متقابلين، بصورته وأرقامه هذا الموسم.
private struct TopPlayersCard: View {
    let top: TopPlayers
    let homeID: String?
    let awayID: String?
    let arabic: Bool
    @State private var names: [String: String] = [:]

    private static let lines = ["match_line_attack", "match_line_midfield", "match_line_defense"]

    var body: some View {
        let shown = Self.lines.indices.filter { index in
            (top.home.indices.contains(index) ? top.home[index] : nil) != nil
                || (top.away.indices.contains(index) ? top.away[index] : nil) != nil
        }
        Card365(title: L.s("match_top_players")) {
            ForEach(Array(shown.enumerated()), id: \.element) { order, index in
                if order > 0 {
                    Rectangle().fill(MS.hairline).frame(height: 1).padding(.horizontal, 14)
                }
                Text(L.s(Self.lines[index]))
                    .font(.system(size: 12))
                    .foregroundStyle(MS.textSecondary)
                    .frame(maxWidth: .infinity)
                    .padding(.top, 8)
                HStack(spacing: 8) {
                    TopPlayerCell(top: top.home.indices.contains(index) ? top.home[index] : nil,
                                  teamID: homeID, line: index, arabic: arabic, mirrored: false, names: names)
                    Rectangle().fill(MS.hairline).frame(width: 1, height: 44)
                    TopPlayerCell(top: top.away.indices.contains(index) ? top.away[index] : nil,
                                  teamID: awayID, line: index, arabic: arabic, mirrored: true, names: names)
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 8)
            }
        }
        .task(id: "\(homeID ?? "")-\(awayID ?? "")-\(arabic)") {
            names = arabic ? await PlayerPhotos.shared.arabicNames(teamIDs: [homeID, awayID]) : [:]
        }
    }
}

private struct TopPlayerCell: View {
    let top: TopPlayer?
    let teamID: String?
    let line: Int
    let arabic: Bool
    let mirrored: Bool
    var names: [String: String] = [:]
    @State private var info: PlayerInfo?

    var body: some View {
        Group {
            if let top {
                HStack(spacing: 8) {
                    if mirrored { Spacer(minLength: 0); text(top) }
                    RemoteImage(url: info?.photo, contentMode: .fill) {
                        Text(top.player.number ?? "")
                            .font(.system(size: 13, weight: .bold))
                            .foregroundStyle(MS.textSecondary)
                            .frame(maxWidth: .infinity, maxHeight: .infinity)
                            .background(MS.hairline)
                    }
                    .frame(width: 42, height: 42)
                    .clipShape(Circle())
                    if !mirrored { text(top); Spacer(minLength: 0) }
                }
                .task(id: top.player.id) {
                    info = await PlayerPhotos.shared.info(for: top.player, teamID: teamID)
                }
            } else {
                Color.clear.frame(height: 42)
            }
        }
        .frame(maxWidth: .infinity)
    }

    private func text(_ top: TopPlayer) -> some View {
        let goals = L.s("match_top_goals", top.goals ?? 0)
        let assists = L.s("match_top_assists", top.assists ?? 0)
        let stat = line == 0 ? "\(goals) · \(assists)" : line == 1 ? "\(assists) · \(goals)"
            : L.s("match_top_apps", top.appearances ?? 0)
        return VStack(alignment: mirrored ? .trailing : .leading, spacing: 2) {
            Text((arabic ? names[top.player.id].map(PlayerPhotos.shortArabic) : nil) ?? top.player.shortName)
                .font(.system(size: 13, weight: .bold))
                .foregroundStyle(MS.text)
                .lineLimit(1)
            Text(stat)
                .font(.system(size: 11))
                .foregroundStyle(MS.textSecondary)
                .lineLimit(1)
        }
    }
}

/// بطاقة المدرب كما في 365: صورته وعلم بلده في زاويتها، واسمه وتحته «المدرب».
private struct CoachCard: View {
    let teamID: String
    let arabic: Bool
    @State private var coach: CoachInfo?

    var body: some View {
        Group {
            if let coach {
                Card365(title: nil) {
                    HStack(spacing: 12) {
                        ZStack(alignment: .topLeading) {
                            RemoteImage(url: coach.photo, contentMode: .fill) {
                                Image(systemName: "person.fill")
                                    .font(.system(size: 24))
                                    .foregroundStyle(MS.textSecondary)
                                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                                    .background(MS.hairline)
                            }
                            .frame(width: 50, height: 50)
                            .clipShape(Circle())
                            .padding([.top, .leading], 4)
                            if let flag = coach.flag {
                                Text(flag).font(.system(size: 15))
                            }
                        }
                        VStack(alignment: .leading, spacing: 2) {
                            Text(coach.name)
                                .font(.system(size: 14, weight: .bold))
                                .foregroundStyle(MS.text)
                                .lineLimit(1)
                            Text(L.s("match_coach"))
                                .font(.system(size: 12))
                                .foregroundStyle(MS.textSecondary)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 10)
                }
            }
        }
        .task(id: "\(teamID)-\(arabic)") {
            coach = await PlayerPhotos.shared.coach(teamID: teamID, arabic: arabic)
        }
    }
}

/// «الأداء»: آخر خمس مباريات لكل فريق بشعار الخصم والنتيجة ملوّنة.
private struct PerformanceCard: View {
    let detail: MatchDetailData

    var body: some View {
        Card365(title: L.s("match_performance")) {
            HStack(spacing: 0) {
                strip(detail.homeForm)
                Rectangle().fill(MS.hairline).frame(width: 1, height: 44)
                strip(detail.awayForm)
            }
            .padding(.vertical, 12)
            HStack(spacing: 0) {
                ForEach(0..<2, id: \.self) { _ in
                    Text(L.s("match_last_five"))
                        .font(.system(size: 11))
                        .foregroundStyle(MS.textFaint)
                        .frame(maxWidth: .infinity)
                }
            }
            .padding(.bottom, 10)
        }
    }

    private func strip(_ games: [FormGame]) -> some View {
        HStack(spacing: 0) {
            ForEach(Array(games.prefix(5).enumerated()), id: \.offset) { _, game in
                VStack(spacing: 5) {
                    TeamBadge(name: game.opponent, url: game.opponentLogo, size: 22)
                    Text(game.score)
                        .font(.system(size: 10, weight: .bold))
                        .foregroundStyle(.white)
                        .lineLimit(1)
                        .fixedSize()
                        .padding(.horizontal, 4)
                        .padding(.vertical, 1)
                        .background(RoundedRectangle(cornerRadius: 4).fill(resultColor(game.result)))
                }
                .frame(maxWidth: .infinity)
            }
        }
        .padding(.horizontal, 4)
        .frame(maxWidth: .infinity)
    }
}

private func resultColor(_ result: String) -> Color {
    switch result {
    case "W": return MS.win
    case "L": return MS.live
    default: return MS.cardHigh
    }
}

/// المواجهات السابقة: شعار كل فريق في طرف، وبينهما انتصاراته والتعادلات.
private struct CompareCard: View {
    let match: Match
    let h2h: HeadToHead

    var body: some View {
        Card365(title: L.s("match_h2h_title")) {
            HStack(spacing: 0) {
                TeamBadge(name: match.homeName, url: match.homeBadge, size: 40)
                Spacer(minLength: 0)
                tally(h2h.homeWins, L.s("match_wins_many"))
                Rectangle().fill(MS.hairline).frame(width: 1, height: 30)
                tally(h2h.draws, L.s("match_draws_many"))
                Rectangle().fill(MS.hairline).frame(width: 1, height: 30)
                tally(h2h.awayWins, L.s("match_wins_many"))
                Spacer(minLength: 0)
                TeamBadge(name: match.awayName, url: match.awayBadge, size: 40)
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 16)
        }
    }

    private func tally(_ count: Int, _ label: String) -> some View {
        VStack(spacing: 0) {
            Text("\(count)")
                .font(.system(size: 22, weight: .bold))
                .foregroundStyle(MS.text)
            Text(label)
                .font(.system(size: 11))
                .foregroundStyle(MS.textSecondary)
                .lineLimit(1)
        }
        .frame(width: 72)
    }
}

/// آخر المواجهات مباراةً مباراة.
private struct H2HGamesCard: View {
    let h2h: HeadToHead
    let arabic: Bool

    var body: some View {
        if !h2h.games.isEmpty {
            Card365(title: L.s("match_h2h_last", h2h.games.count)) {
                ForEach(Array(h2h.games.enumerated()), id: \.offset) { index, game in
                    if index > 0 {
                        Rectangle().fill(MS.hairline).frame(height: 1).padding(.horizontal, 14)
                    }
                    VStack(spacing: 4) {
                        Text(game.date.map { yearDate.string(from: $0) } ?? "")
                            .font(.system(size: 11))
                            .foregroundStyle(MS.textFaint)
                            .frame(maxWidth: .infinity)
                        HStack(spacing: 6) {
                            Text(ArabicNames.team(game.homeName, enabled: arabic))
                                .font(.system(size: 13))
                                .foregroundStyle(MS.text)
                                .lineLimit(1)
                                .frame(maxWidth: .infinity, alignment: .leading)
                            TeamBadge(name: game.homeName, url: game.homeLogo, size: 22)
                            HStack(spacing: 4) {
                                Text(game.homeScore.map(String.init) ?? "-")
                                Text("-")
                                Text(game.awayScore.map(String.init) ?? "-")
                            }
                            .font(.system(size: 15, weight: .bold))
                            .foregroundStyle(MS.text)
                            .frame(width: 56)
                            TeamBadge(name: game.awayName, url: game.awayLogo, size: 22)
                            Text(ArabicNames.team(game.awayName, enabled: arabic))
                                .font(.system(size: 13))
                                .foregroundStyle(MS.text)
                                .lineLimit(1)
                                .frame(maxWidth: .infinity, alignment: .trailing)
                        }
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, 10)
                }
            }
        }
    }
}

/// «ترتيب الفريقين»، و«الترتيب كاملاً» يفتح الجدول كله.
private struct StandingsCard: View {
    let detail: MatchDetailData
    let arabic: Bool

    @State private var expanded = false

    private var ours: Set<String> { Set([detail.homeID, detail.awayID].compactMap { $0 }) }

    private var rows: [StandingRow] {
        expanded ? detail.standings : detail.standings.filter { ours.contains($0.teamID) }
    }

    var body: some View {
        if !rows.isEmpty {
            Card365(title: L.s("standings_both")) {
                VStack(spacing: 0) {
                    line(rank: "", name: detail.competition.map { ArabicNames.league($0, enabled: arabic) } ?? "",
                         logo: nil, played: L.s("standings_played"), goalDiff: L.s("standings_gd"),
                         points: L.s("standings_points"), header: true, highlight: false)
                    ForEach(rows, id: \.teamID) { row in
                        line(rank: row.rank > 0 ? "\(row.rank)" : "",
                             name: ArabicNames.team(row.name, enabled: arabic),
                             logo: row.logo,
                             played: "\(row.played)",
                             goalDiff: row.goalDiff,
                             points: "\(row.points)",
                             header: false,
                             highlight: ours.contains(row.teamID))
                    }
                }
                .padding(.horizontal, 8)
                .padding(.vertical, 6)
                if detail.standings.count > rows.count || expanded {
                    Rectangle().fill(MS.hairline).frame(height: 1)
                    Button {
                        withAnimation(.snappy) { expanded.toggle() }
                    } label: {
                        Text(L.s(expanded ? "standings_show_less" : "standings_show_all"))
                            .font(.system(size: 13, weight: .bold))
                            .foregroundStyle(MS.accent)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 11)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                }
            }
        }
    }

    private func line(rank: String, name: String, logo: URL?, played: String, goalDiff: String,
                      points: String, header: Bool, highlight: Bool) -> some View {
        let color = header ? MS.textFaint : MS.text
        let size: CGFloat = header ? 11 : 13
        return HStack(spacing: 6) {
            Text(rank).font(.system(size: size)).foregroundStyle(color).frame(width: 22)
            if !header {
                TeamBadge(name: name, url: logo, size: 20)
            }
            Text(name)
                .font(.system(size: size, weight: highlight ? .bold : .regular))
                .foregroundStyle(color)
                .lineLimit(1)
                .frame(maxWidth: .infinity, alignment: .leading)
            Text(played).font(.system(size: size)).foregroundStyle(color).frame(width: 30)
            Text(goalDiff).font(.system(size: size)).foregroundStyle(color).frame(width: 38)
                .environment(\.layoutDirection, .leftToRight)
            Text(points).font(.system(size: size, weight: .bold)).foregroundStyle(color).frame(width: 34)
        }
        .padding(.horizontal, 6)
        .padding(.vertical, header ? 4 : 7)
        .background(RoundedRectangle(cornerRadius: 8).fill(highlight ? MS.accent.opacity(0.14) : Color.clear))
    }
}

// MARK: - التشكيلة

struct LineupSectionView: View {
    let match: Match
    let detail: MatchDetailData
    let arabic: Bool
    var pending = false
    /// 0 المضيف و1 الضيف: فريق واحد على نصف ملعب في كل مرة.
    @Binding var side: Int?
    /// أسماء اللاعبين بالعربية من ملفات الفرق المنشورة: [رقم اللاعب: الاسم]
    @State private var names: [String: String] = [:]

    var body: some View {
        let home = detail.home
        let away = detail.away
        if home == nil && away == nil && pending {
            ProgressView().tint(MS.accent).frame(maxWidth: .infinity).padding(40)
        } else if home == nil && away == nil {
            MatchNotice(text: L.s("match_lineup_unavailable"))
        } else {
            let current = side ?? (home != nil ? 0 : 1)
            VStack(spacing: 12) {
                TeamToggle(home: match.homeTitle(arabic: arabic),
                           away: match.awayTitle(arabic: arabic),
                           selected: current) { pick in withAnimation(.easeOut(duration: 0.22)) { side = pick } }

                // كما في 365: سحب التشكيلة أفقياً ينقل لتشكيلة الفريق الآخر، وتنزلق إليها
                VStack(spacing: 12) {
                    teamBlock(current == 0 ? home : away)
                }
                .id(current)
                .transition(.push(from: current == 0 ? .leading : .trailing))
                .contentShape(Rectangle())
                .simultaneousGesture(
                    DragGesture(minimumDistance: 24)
                        .onEnded { drag in
                            let dx = drag.translation.width, dy = drag.translation.height
                            guard abs(dx) > 56, abs(dx) > abs(dy) * 1.5 else { return }
                            let other = current == 0 ? 1 : 0
                            guard (other == 0 ? home : away) != nil else { return }
                            withAnimation(.easeOut(duration: 0.22)) { side = other }
                        }
                )
            }
            .clipped()
            .task(id: "\(detail.homeID ?? "")-\(detail.awayID ?? "")-\(arabic)") {
                names = arabic ? await PlayerPhotos.shared.arabicNames(teamIDs: [detail.homeID, detail.awayID]) : [:]
            }
        }
    }

    @ViewBuilder
    private func teamBlock(_ lineup: TeamLineup?) -> some View {
        if let lineup {
            let color = TeamColor.from(lineup.color, fallback: .accent)
            if lineup.isPredicted {
                Text(L.s("match_lineup_predicted"))
                    .font(.system(size: 12))
                    .foregroundStyle(MS.gold)
                    .multilineTextAlignment(.center)
                    .frame(maxWidth: .infinity)
                    .padding(10)
                    .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(MS.gold.opacity(0.10)))
            }
            TeamPitch(lineup: lineup, color: color, names: names)
            if let from = lineup.predictedFrom {
                Text(L.s("match_lineup_from",
                         ArabicNames.team(from.opponent, enabled: arabic),
                         from.date.map { shortDate.string(from: $0) } ?? "–"))
                    .font(.system(size: 11))
                    .foregroundStyle(MS.textSecondary)
                    .multilineTextAlignment(.center)
                    .frame(maxWidth: .infinity)
            }
            CoachCard(teamID: lineup.teamID, arabic: arabic)
            if !lineup.subs.isEmpty {
                BenchCard(lineup: lineup, color: color, minutes: subMinutes, names: names)
            }
        } else {
            MatchNotice(text: L.s("match_lineup_missing_team"))
        }
    }

    /// دقيقة دخول البديل وخروج من خرج، من أحداث التبديل.
    private var subMinutes: [String: String] {
        var table: [String: String] = [:]
        for event in detail.events where event.kind == .substitution {
            if table[event.player] == nil { table[event.player] = event.minute }
            if let other = event.other, table[other] == nil { table[other] = event.minute }
        }
        return table
    }
}

private struct TeamToggle: View {
    let home: String
    let away: String
    let selected: Int
    let onSelect: (Int) -> Void

    var body: some View {
        HStack(spacing: 0) {
            ForEach(Array([home, away].enumerated()), id: \.offset) { index, name in
                let on = index == selected
                Button { onSelect(index) } label: {
                    Text(name)
                        .font(.system(size: 14, weight: on ? .bold : .medium))
                        .foregroundStyle(on ? Color.white : MS.textSecondary)
                        .lineLimit(1)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 9)
                        .background(Capsule().fill(on ? MS.accent : Color.clear))
                        .contentShape(Capsule())
                }
                .buttonStyle(.plain)
            }
        }
        .padding(4)
        .background(Capsule().fill(MS.card))
    }
}

/// عرض الملعب عند ارتفاع نسبي: ٨٠٪ في الأعلى و١٠٠٪ في الأسفل.
private func pitchScale(_ fraction: CGFloat) -> CGFloat { 0.80 + 0.20 * min(max(fraction, 0), 1) }

/// نصف ملعب بمنظور كما في 365: أعرض في الأسفل عند المرمى وأضيق نحو خط المنتصف،
/// والحارس أسفل والمهاجمون أعلى.
private struct TeamPitch: View {
    let lineup: TeamLineup
    let color: TeamColor
    var names: [String: String] = [:]

    private let chipWidth: CGFloat = 84

    var body: some View {
        GeometryReader { geo in
            let width = geo.size.width
            let height = geo.size.height
            let rows = FormationLayout.rows(lineup)
            let keeperY = height * 0.87
            let frontY = height * 0.11
            ZStack(alignment: .topLeading) {
                HalfPitchMarkings()
                ForEach(Array(rows.enumerated()), id: \.offset) { index, row in
                    let y = rows.count == 1
                        ? keeperY
                        : keeperY + (frontY - keeperY) * CGFloat(index) / CGFloat(rows.count - 1)
                    ForEach(Array(row.enumerated()), id: \.offset) { slot, player in
                        // كل خط مرتّب من يمين الفريق ليساره، والفريق يهاجم للأعلى
                        let fraction = CGFloat(row.count - slot) / CGFloat(row.count + 1)
                        let x = width / 2 + (width * fraction - width / 2) * pitchScale(y / height)
                        PlayerChip(player: player, teamID: lineup.teamID, color: color, arabicName: names[player.id])
                            .frame(width: chipWidth)
                            // مركز الدائرة على الخط، والاسم تحتها
                            .position(x: x, y: y + 10)
                    }
                }
                if let formation = lineup.formation {
                    Text(formation)
                        .font(.system(size: 13, weight: .bold))
                        .foregroundStyle(.white)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 10)
                        .frame(width: width, height: height, alignment: .bottomTrailing)
                }
            }
        }
        .aspectRatio(0.78, contentMode: .fit)
        // إحداثيات مطلقة: الملعب لا ينعكس مع اتجاه العربية
        .environment(\.layoutDirection, .leftToRight)
    }
}

private struct HalfPitchMarkings: View {
    var body: some View {
        Canvas { context, size in
            let w = size.width
            let h = size.height
            func at(_ x: CGFloat, _ y: CGFloat) -> CGPoint {
                CGPoint(x: w / 2 + (x - w / 2) * pitchScale(y / h), y: y)
            }
            func quad(_ left: CGFloat, _ top: CGFloat, _ right: CGFloat, _ bottom: CGFloat) -> Path {
                var path = Path()
                path.move(to: at(left, top))
                path.addLine(to: at(right, top))
                path.addLine(to: at(right, bottom))
                path.addLine(to: at(left, bottom))
                path.closeSubpath()
                return path
            }
            // العشب بأشرطة أفقية
            context.fill(quad(0, 0, w, h), with: .color(MS.pitch))
            let stripes = 8
            for index in 0..<stripes where index % 2 == 0 {
                context.fill(quad(0, h * CGFloat(index) / CGFloat(stripes), w, h * CGFloat(index + 1) / CGFloat(stripes)),
                             with: .color(MS.pitchStripe))
            }
            let line = GraphicsContext.Shading.color(.white.opacity(0.38))
            let stroke = StrokeStyle(lineWidth: 1.5)
            let inset: CGFloat = 12
            // الإطار وخط المنتصف في الأعلى
            context.stroke(quad(inset, inset, w - inset, h - inset), with: line, style: stroke)
            func arc(_ cx: CGFloat, _ cy: CGFloat, _ radius: CGFloat, from: Double, to: Double) {
                var path = Path()
                let steps = 32
                for step in 0...steps {
                    let angle = (from + (to - from) * Double(step) / Double(steps)) * .pi / 180
                    let point = at(cx + radius * CGFloat(cos(angle)), cy + radius * CGFloat(sin(angle)))
                    if step == 0 { path.move(to: point) } else { path.addLine(to: point) }
                }
                context.stroke(path, with: line, style: stroke)
            }
            // نصف دائرة الوسط تحت خط المنتصف
            arc(w / 2, inset, w * 0.15, from: 0, to: 180)
            // منطقة الجزاء ومنطقة المرمى وعلامة الجزاء في الأسفل
            let bottom = h - inset
            let boxH = h * 0.19
            let goalH = h * 0.07
            context.stroke(quad(w * 0.19, bottom - boxH, w * 0.81, bottom), with: line, style: stroke)
            context.stroke(quad(w * 0.35, bottom - goalH, w * 0.65, bottom), with: line, style: stroke)
            let spot = bottom - boxH * 0.68
            let center = at(w / 2, spot)
            context.fill(Path(ellipseIn: CGRect(x: center.x - 2.5, y: center.y - 2.5, width: 5, height: 5)), with: line)
            // قوس منطقة الجزاء خارج المنطقة فقط
            let radius = w * 0.12
            let outside = asin(Double(min(max((spot - (bottom - boxH)) / radius, -1), 1))) * 180 / .pi
            arc(w / 2, spot, radius, from: 180 + outside, to: 360 - outside)
        }
    }
}

/// لاعب كما في 365: صورته في دائرة بيضاء، ورقمه في الزاوية العليا اليسرى وعلم
/// بلده في اليمنى، واسمه تحتها. بلا صورة تبقى دائرة بلون فريقه ورقمه.
private struct PlayerChip: View {
    let player: LineupPlayer
    let teamID: String?
    let color: TeamColor
    /// الاسم الكامل بالعربية إن وُجد: يُعرض مختصره كما في 365
    var arabicName: String? = nil
    var size: CGFloat = 42
    var nameColor: Color = .white
    var showPosition = false

    @State private var info: PlayerInfo?

    var body: some View {
        VStack(spacing: 1) {
            circle
                .frame(width: size + 14, height: size + 14)
                .overlay(alignment: .topLeading) {
                    if info?.photo != nil, let number = player.number, !number.isEmpty {
                        Text(number)
                            .font(.system(size: 9, weight: .bold))
                            .foregroundStyle(Color(white: 0.07))
                            .frame(width: 17, height: 17)
                            .background(Circle().fill(Color.white))
                            .overlay(Circle().stroke(Color(white: 0.8), lineWidth: 1))
                    }
                }
                .overlay(alignment: .topTrailing) {
                    if let flag = info?.flag {
                        Text(flag).font(.system(size: 13))
                    }
                }
                .overlay(alignment: .bottomLeading) {
                    let goals = player.goals + player.ownGoals
                    if goals > 0 {
                        Text(goals > 1 ? "⚽\(goals)" : "⚽").font(.system(size: 10))
                    }
                }
                .overlay(alignment: .bottomTrailing) {
                    HStack(spacing: 2) {
                        if player.subbedOut {
                            Text("↓")
                                .font(.system(size: 12, weight: .heavy))
                                .foregroundStyle(MS.live)
                        }
                        if player.red > 0 || player.yellow > 0 {
                            CardMark(red: player.red > 0)
                        }
                    }
                    .padding(.trailing, 3)
                    .padding(.bottom, 2)
                }

            Text(arabicName.map(PlayerPhotos.shortArabic) ?? player.shortName)
                .font(.system(size: 11, weight: .semibold))
                .foregroundStyle(nameColor)
                .lineLimit(1)
                .truncationMode(.tail)
                .shadow(color: .black.opacity(nameColor == .white ? 0.7 : 0), radius: 2, y: 1)
            if showPosition, let position = info?.position {
                Text(position)
                    .font(.system(size: 11))
                    .foregroundStyle(MS.textSecondary)
                    .lineLimit(1)
            }
        }
        .task(id: player.id) {
            info = await PlayerPhotos.shared.info(for: player, teamID: teamID)
        }
    }

    @ViewBuilder
    private var circle: some View {
        ZStack {
            if let photo = info?.photo {
                // حتى تصل الصورة، أو إن لم تُحمَّل: الرقم في دائرة الفريق بدل دائرة فارغة
                RemoteImage(url: photo, contentMode: .fill) { numberCircle }
                    .frame(width: size, height: size, alignment: .top)
                    .background(Color(red: 0.902, green: 0.910, blue: 0.925))
                    .clipShape(Circle())
            } else {
                numberCircle
            }
        }
        .frame(width: size, height: size)
        .overlay(Circle().stroke(Color.white, lineWidth: 2))
    }

    private var numberCircle: some View {
        ZStack {
            Circle().fill(color.color)
            Text(player.number ?? "")
                .font(.system(size: 14, weight: .bold))
                .foregroundStyle(color.isLight ? Color(red: 0.043, green: 0.059, blue: 0.094) : Color.white)
        }
    }
}

/// «مقاعد البدلاء» شبكة من ثلاثة أعمدة بفواصل، وتحت كل اسم مركزه.
private struct BenchCard: View {
    let lineup: TeamLineup
    let color: TeamColor
    let minutes: [String: String]
    var names: [String: String] = [:]

    var body: some View {
        Card365(title: L.s("match_subs")) {
            VStack(spacing: 12) {
                ForEach(Array(stride(from: 0, to: lineup.subs.count, by: 3)), id: \.self) { start in
                    let row = Array(lineup.subs[start..<min(start + 3, lineup.subs.count)])
                    HStack(spacing: 0) {
                        ForEach(0..<3, id: \.self) { index in
                            if index > 0 {
                                Rectangle().fill(index < row.count ? MS.hairline : Color.clear).frame(width: 1, height: 56)
                            }
                            if index < row.count {
                                let player = row[index]
                                VStack(spacing: 2) {
                                    PlayerChip(player: player, teamID: lineup.teamID, color: color,
                                               arabicName: names[player.id], size: 46,
                                               nameColor: MS.text, showPosition: true)
                                        .environment(\.layoutDirection, .leftToRight)
                                    if player.subbedIn {
                                        Text("↑ " + L.s("match_sub_in_at", minutes[player.name] ?? ""))
                                            .font(.system(size: 11, weight: .bold))
                                            .foregroundStyle(MS.win)
                                            .lineLimit(1)
                                    }
                                }
                                .padding(.horizontal, 4)
                                .frame(maxWidth: .infinity)
                            } else {
                                Color.clear.frame(maxWidth: .infinity, maxHeight: 1)
                            }
                        }
                    }
                }
            }
            .padding(.vertical, 14)
        }
    }
}

// MARK: - الأحداث

struct EventsSectionView: View {
    let detail: MatchDetailData
    var arabic = true
    /// أسماء اللاعبين بالعربية من ملفي الفريقين، كما يعرضها 365.
    @State private var names: [String: String] = [:]

    var body: some View {
        content
            .task(id: "\(detail.homeID ?? "")-\(detail.awayID ?? "")-\(arabic)") {
                names = arabic ? await PlayerPhotos.shared.arabicNames(teamIDs: [detail.homeID, detail.awayID]) : [:]
            }
    }

    @ViewBuilder
    private var content: some View {
        if detail.events.isEmpty {
            MatchNotice(text: L.s("match_no_events"))
        } else {
            VStack(spacing: 0) {
                // الأحدث أولاً
                ForEach(Array(detail.events.reversed().enumerated()), id: \.offset) { _, event in
                    HStack(spacing: 6) {
                        Group {
                            if event.isHome { EventContent(event: event, names: names, alignEnd: false) }
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)

                        Text(event.minute)
                            .font(.system(size: 12, weight: .bold))
                            .foregroundStyle(MS.textSecondary)
                            .frame(width: 48)
                            .padding(.vertical, 4)
                            .background(RoundedRectangle(cornerRadius: 8).fill(MS.cardHigh))

                        Group {
                            if !event.isHome { EventContent(event: event, names: names, alignEnd: true) }
                        }
                        .frame(maxWidth: .infinity, alignment: .trailing)
                    }
                    .padding(.horizontal, 10)
                    .padding(.vertical, 8)
                }
            }
            .padding(.vertical, 6)
            .msCard(padding: 0, radius: 14)
        }
    }
}

private struct EventContent: View {
    let event: MatchEvent
    let names: [String: String]
    let alignEnd: Bool

    private var player: String { event.playerID.flatMap { names[$0] } ?? event.player }
    private var other: String? { event.otherID.flatMap { names[$0] } ?? event.other }

    var body: some View {
        HStack(spacing: 8) {
            if !alignEnd { EventIcon(kind: event.kind) }
            VStack(alignment: alignEnd ? .trailing : .leading, spacing: 2) {
                Text(player)
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(event.kind == .substitution ? MS.accent : MS.text)
                    .lineLimit(1)
                if let secondary {
                    Text(secondary)
                        .font(.system(size: 11))
                        .foregroundStyle(event.kind == .substitution ? MS.live.opacity(0.85) : MS.textFaint)
                        .lineLimit(1)
                }
            }
            if alignEnd { EventIcon(kind: event.kind) }
        }
    }

    private var secondary: String? {
        switch event.kind {
        case .goal: return other.map { L.s("match_assist", $0) }
        case .penaltyGoal: return L.s("match_event_penalty")
        case .ownGoal: return L.s("match_event_own_goal")
        case .penaltyMissed: return L.s("match_event_penalty_missed")
        case .red: return L.s("match_event_red")
        case .substitution: return other.map { L.s("match_sub_out", $0) }
        case .yellow: return nil
        }
    }
}

private struct EventIcon: View {
    let kind: MatchEventKind

    var body: some View {
        Group {
            switch kind {
            case .goal, .penaltyGoal, .ownGoal:
                Text("⚽").font(.system(size: 15))
            case .penaltyMissed:
                Text("✕").font(.system(size: 15, weight: .bold)).foregroundStyle(MS.live)
            case .yellow, .red:
                CardMark(red: kind == .red, width: 11, height: 15)
            case .substitution:
                Image(systemName: "arrow.up.arrow.down")
                    .font(.system(size: 13, weight: .bold))
                    .foregroundStyle(MS.accent)
            }
        }
        .frame(width: 22, height: 22)
    }
}

// MARK: - الإحصائيات

struct StatsSectionView: View {
    let detail: MatchDetailData

    var body: some View {
        if detail.stats.isEmpty {
            MatchNotice(text: L.s("match_no_stats"))
        } else {
            VStack(spacing: 14) {
                ForEach(detail.stats, id: \.key) { stat in
                    VStack(spacing: 6) {
                        HStack {
                            Text(stat.home)
                                .font(.system(size: 14, weight: .bold))
                                .foregroundStyle(MS.text)
                                .frame(width: 56, alignment: .leading)
                            Text(L.s("stat_" + stat.key))
                                .font(.system(size: 12))
                                .foregroundStyle(MS.textSecondary)
                                .frame(maxWidth: .infinity)
                            Text(stat.away)
                                .font(.system(size: 14, weight: .bold))
                                .foregroundStyle(MS.text)
                                .frame(width: 56, alignment: .trailing)
                        }
                        StatBar(stat: stat)
                    }
                }
            }
            .msCard(padding: 14, radius: 14)
        }
    }
}

private struct StatBar: View {
    let stat: StatLine

    var body: some View {
        let total = stat.homeValue + stat.awayValue
        let share = total > 0 ? stat.homeValue / total : 0.5
        let homeLeads = stat.homeValue >= stat.awayValue
        let level = stat.homeValue == stat.awayValue
        GeometryReader { geo in
            let usable = max(geo.size.width - 3, 0)
            HStack(spacing: 3) {
                Rectangle()
                    .fill(homeLeads ? MS.accent : MS.accent.opacity(0.35))
                    .frame(width: usable * share)
                Rectangle()
                    .fill(Color.white.opacity(!homeLeads || level ? 0.75 : 0.25))
                    .frame(width: usable * (1 - share))
            }
        }
        .frame(height: 6)
        .clipShape(RoundedRectangle(cornerRadius: 3))
    }
}

// MARK: - آخر المباريات

struct FormSectionView: View {
    let match: Match
    let detail: MatchDetailData
    let arabic: Bool

    var body: some View {
        if detail.headToHead == nil && detail.homeForm.isEmpty && detail.awayForm.isEmpty {
            MatchNotice(text: L.s("match_no_form"))
        } else {
            VStack(spacing: 12) {
                if let h2h = detail.headToHead {
                    CompareCard(match: match, h2h: h2h)
                    H2HGamesCard(h2h: h2h, arabic: arabic)
                }
                FormCard(rawName: match.homeName, badge: match.homeBadge, games: detail.homeForm, arabic: arabic)
                FormCard(rawName: match.awayName, badge: match.awayBadge, games: detail.awayForm, arabic: arabic)
            }
        }
    }
}

private struct FormCard: View {
    let rawName: String
    let badge: URL?
    let games: [FormGame]
    let arabic: Bool

    var body: some View {
        if !games.isEmpty {
            VStack(spacing: 10) {
                HStack(spacing: 8) {
                    TeamBadge(name: rawName, url: badge, size: 24)
                    Text(ArabicNames.team(rawName, enabled: arabic))
                        .font(.system(size: 14, weight: .bold))
                        .foregroundStyle(MS.text)
                        .lineLimit(1)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    ForEach(Array(games.enumerated()), id: \.offset) { _, game in
                        ResultPill(result: game.result)
                    }
                }
                ForEach(Array(games.enumerated()), id: \.offset) { _, game in
                    HStack(spacing: 8) {
                        Text(game.date.map { shortDate.string(from: $0) } ?? "")
                            .font(.system(size: 11))
                            .foregroundStyle(MS.textFaint)
                            .frame(width: 36, alignment: .leading)
                        TeamBadge(name: game.opponent, url: game.opponentLogo, size: 20)
                        VStack(alignment: .leading, spacing: 1) {
                            Text(ArabicNames.team(game.opponent, enabled: arabic))
                                .font(.system(size: 13))
                                .foregroundStyle(MS.text)
                                .lineLimit(1)
                            if let competition = game.competition {
                                Text(ArabicNames.league(competition, enabled: arabic))
                                    .font(.system(size: 10))
                                    .foregroundStyle(MS.textFaint)
                                    .lineLimit(1)
                            }
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                        Text(game.score)
                            .font(.system(size: 13, weight: .bold))
                            .foregroundStyle(MS.text)
                            .environment(\.layoutDirection, .leftToRight)
                        ResultPill(result: game.result)
                    }
                }
            }
            .msCard(padding: 12, radius: 14)
        }
    }
}

private struct ResultPill: View {
    let result: String

    var body: some View {
        Text(label)
            .font(.system(size: 10, weight: .bold))
            .foregroundStyle(.white)
            .frame(width: 20, height: 20)
            .background(RoundedRectangle(cornerRadius: 5).fill(color))
    }

    private var label: String {
        switch result {
        case "W": return L.s("form_W")
        case "L": return L.s("form_L")
        default: return L.s("form_D")
        }
    }

    private var color: Color {
        switch result {
        case "W": return MS.win
        case "L": return MS.live
        default: return MS.textFaint
        }
    }
}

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

    var body: some View {
        // خمسة أقسام لا تتّسع لها الشاشة الضيقة: الشريط يُسحب أفقياً
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 4) {
                ForEach(MatchDetailTab.allCases, id: \.self) { item in
                    let selected = item == selection
                    Button { selection = item } label: {
                        Text(item.title)
                            .font(.system(size: 13, weight: selected ? .bold : .medium))
                            .lineLimit(1)
                            .padding(.horizontal, 14)
                            .padding(.vertical, 10)
                            .background(
                                RoundedRectangle(cornerRadius: 12, style: .continuous)
                                    .fill(selected ? KT.accent.opacity(0.16) : Color.clear)
                            )
                            .foregroundStyle(selected ? KT.accent : KT.textSecondary)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                }
            }
            .padding(4)
        }
        .background(RoundedRectangle(cornerRadius: 16, style: .continuous).fill(KT.card))
    }
}

struct MatchNotice: View {
    let text: String
    var onRetry: (() -> Void)?

    var body: some View {
        VStack(spacing: 8) {
            Text(text)
                .font(.system(size: 13))
                .foregroundStyle(KT.textSecondary)
                .multilineTextAlignment(.center)
            if let onRetry {
                Button(L.s("retry"), action: onRetry)
                    .font(.system(size: 13, weight: .bold))
                    .foregroundStyle(KT.accent)
            }
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 28)
        .padding(.horizontal, 16)
    }
}

// MARK: - ألوان الفرق

/// لون قميص الفريق بمكوّناته، لنقيس قربه من العشب ومن لون الخصم.
struct TeamColor {
    let r: Double
    let g: Double
    let b: Double

    static let grass = TeamColor(r: 0x1B / 255, g: 0x64 / 255, b: 0x36 / 255)
    static let white = TeamColor(r: 0xF2 / 255, g: 0xF2 / 255, b: 0xF2 / 255)
    static let accent = TeamColor(r: 0.0, g: 0.839, b: 0.561)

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
            .fill(red ? KT.live : KT.gold)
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
            infoCard
            if let h2h = detail.headToHead {
                HeadToHeadCard(match: match, h2h: h2h, arabic: arabic)
            }
            if !detail.standings.isEmpty {
                StandingsCard(detail: detail, arabic: arabic)
            }
        }
    }

    private struct InfoLine: Identifiable {
        let id: String
        let icon: String
        let title: String
        let value: String
    }

    private var lines: [InfoLine] {
        var rows: [InfoLine] = []
        if let kickoff = match.kickoff ?? detail.kickoff {
            rows.append(InfoLine(id: "kickoff", icon: "calendar", title: L.s("detail_kickoff"),
                                 value: "\(KTDate.fullDay.string(from: kickoff)) — \(KTDate.time(kickoff))"))
        }
        let competition = match.competition.isEmpty
            ? ArabicNames.league(detail.competition ?? "", enabled: arabic)
            : match.competitionTitle(arabic: arabic)
        if !competition.isEmpty {
            rows.append(InfoLine(id: "competition", icon: "trophy", title: L.s("detail_competition"),
                                 value: competition))
        }
        let info = detail.info
        if let venue = info?.venue ?? match.venue, !venue.isEmpty {
            let place = [venue, info?.city].compactMap { $0 }.joined(separator: " · ")
            rows.append(InfoLine(id: "venue", icon: "mappin.and.ellipse", title: L.s("detail_venue"), value: place))
        }
        if let info {
            if let attendance = info.attendance {
                let formatter = NumberFormatter()
                formatter.numberStyle = .decimal
                formatter.locale = Locale(identifier: "en_US")
                rows.append(InfoLine(id: "attendance", icon: "person.3", title: L.s("detail_attendance"),
                                     value: formatter.string(from: NSNumber(value: attendance)) ?? "\(attendance)"))
            }
            if let referee = info.referee {
                rows.append(InfoLine(id: "referee", icon: "flag", title: L.s("detail_referee"), value: referee))
            }
        }
        return rows
    }

    private var infoCard: some View {
        VStack(spacing: 0) {
            ForEach(Array(lines.enumerated()), id: \.element.id) { index, line in
                if index > 0 {
                    Rectangle().fill(KT.hairline).frame(height: 1)
                }
                HStack(spacing: 10) {
                    Image(systemName: line.icon)
                        .font(.system(size: 13))
                        .foregroundStyle(KT.accent.opacity(0.85))
                        .frame(width: 20)
                    Text(line.title)
                        .font(.system(size: 13))
                        .foregroundStyle(KT.textSecondary)
                    Spacer(minLength: 8)
                    Text(line.value)
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundStyle(KT.text)
                        .multilineTextAlignment(.trailing)
                        .lineLimit(2)
                }
                .padding(.vertical, 11)
            }
        }
        .padding(.horizontal, 12)
        .ktCard(padding: 4, radius: 14)
    }
}

private struct HeadToHeadCard: View {
    let match: Match
    let h2h: HeadToHead
    let arabic: Bool

    private let awayTint = Color.white.opacity(0.8)

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(L.s("match_h2h_title"))
                .font(.system(size: 14, weight: .bold))
                .foregroundStyle(KT.text)
            HStack {
                tally(h2h.homeWins, label: L.s("match_h2h_wins"), color: KT.accent) {
                    TeamBadge(name: match.homeName, url: match.homeBadge, size: 26)
                }
                tally(h2h.draws, label: L.s("match_h2h_draws"), color: KT.textFaint) {
                    Color.clear.frame(width: 26, height: 26)
                }
                tally(h2h.awayWins, label: L.s("match_h2h_wins"), color: awayTint) {
                    TeamBadge(name: match.awayName, url: match.awayBadge, size: 26)
                }
            }
            bar
            Text(L.s("match_h2h_last", h2h.games.count))
                .font(.system(size: 12))
                .foregroundStyle(KT.textFaint)
            ForEach(Array(h2h.games.enumerated()), id: \.offset) { _, game in
                HStack(spacing: 6) {
                    Text(game.date.map { yearDate.string(from: $0) } ?? "")
                        .font(.system(size: 11))
                        .foregroundStyle(KT.textFaint)
                        .frame(width: 54, alignment: .leading)
                    Text(ArabicNames.team(game.homeName, enabled: arabic))
                        .font(.system(size: 12))
                        .foregroundStyle(KT.text)
                        .lineLimit(1)
                        .frame(maxWidth: .infinity, alignment: .trailing)
                    TeamBadge(name: game.homeName, url: game.homeLogo, size: 18)
                    Text("\(game.homeScore.map(String.init) ?? "-") - \(game.awayScore.map(String.init) ?? "-")")
                        .font(.system(size: 13, weight: .bold))
                        .foregroundStyle(KT.text)
                        .frame(width: 48)
                        .padding(.vertical, 2)
                        .background(RoundedRectangle(cornerRadius: 6).fill(KT.cardHigh))
                        .environment(\.layoutDirection, .leftToRight)
                    TeamBadge(name: game.awayName, url: game.awayLogo, size: 18)
                    Text(ArabicNames.team(game.awayName, enabled: arabic))
                        .font(.system(size: 12))
                        .foregroundStyle(KT.text)
                        .lineLimit(1)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .ktCard(padding: 12, radius: 14)
    }

    private func tally<Badge: View>(_ count: Int, label: String, color: Color, @ViewBuilder badge: () -> Badge) -> some View {
        VStack(spacing: 4) {
            badge()
            Text("\(count)")
                .font(.system(size: 22, weight: .heavy))
                .foregroundStyle(color)
            Text(label)
                .font(.system(size: 11))
                .foregroundStyle(KT.textSecondary)
        }
        .frame(maxWidth: .infinity)
    }

    private var bar: some View {
        let total = max(h2h.homeWins + h2h.draws + h2h.awayWins, 1)
        return GeometryReader { geo in
            let gaps = CGFloat([h2h.homeWins, h2h.draws, h2h.awayWins].filter { $0 > 0 }.count - 1) * 3
            let usable = max(geo.size.width - max(gaps, 0), 0)
            HStack(spacing: 3) {
                if h2h.homeWins > 0 {
                    Rectangle().fill(KT.accent).frame(width: usable * CGFloat(h2h.homeWins) / CGFloat(total))
                }
                if h2h.draws > 0 {
                    Rectangle().fill(KT.textFaint).frame(width: usable * CGFloat(h2h.draws) / CGFloat(total))
                }
                if h2h.awayWins > 0 {
                    Rectangle().fill(awayTint).frame(width: usable * CGFloat(h2h.awayWins) / CGFloat(total))
                }
            }
        }
        .frame(height: 6)
        .clipShape(RoundedRectangle(cornerRadius: 3))
    }
}

private struct StandingsCard: View {
    let detail: MatchDetailData
    let arabic: Bool

    @State private var expanded = false

    private var ours: Set<String> { Set([detail.homeID, detail.awayID].compactMap { $0 }) }

    private var title: String {
        guard let competition = detail.competition else { return L.s("standings_title") }
        return L.s("standings_title") + " · " + ArabicNames.league(competition, enabled: arabic)
    }

    private var rows: [StandingRow] {
        expanded ? detail.standings : detail.standings.filter { ours.contains($0.teamID) }
    }

    var body: some View {
        if !rows.isEmpty {
            VStack(spacing: 6) {
                Text(title)
                    .font(.system(size: 14, weight: .bold))
                    .foregroundStyle(KT.text)
                    .frame(maxWidth: .infinity, alignment: .leading)
                line(rank: "#", name: "", logo: nil, played: L.s("standings_played"),
                     goalDiff: L.s("standings_gd"), points: L.s("standings_points"), header: true, highlight: false)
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
                if detail.standings.count > rows.count || expanded {
                    Button {
                        withAnimation(.snappy) { expanded.toggle() }
                    } label: {
                        Text(L.s(expanded ? "standings_show_less" : "standings_show_all"))
                            .font(.system(size: 13, weight: .bold))
                            .foregroundStyle(KT.accent)
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 8)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                }
            }
            .ktCard(padding: 12, radius: 14)
        }
    }

    private func line(rank: String, name: String, logo: URL?, played: String, goalDiff: String,
                      points: String, header: Bool, highlight: Bool) -> some View {
        let color = header ? KT.textFaint : KT.text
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
        .padding(.vertical, header ? 2 : 6)
        .background(RoundedRectangle(cornerRadius: 8).fill(highlight ? KT.accent.opacity(0.12) : Color.clear))
    }
}

// MARK: - التشكيلة

struct LineupSectionView: View {
    let match: Match
    let detail: MatchDetailData
    let arabic: Bool

    var body: some View {
        let home = detail.home
        let away = detail.away
        if home == nil && away == nil {
            MatchNotice(text: L.s("match_lineup_unavailable"))
        } else {
            let homeColor = TeamColor.from(home?.color, fallback: .accent)
            let awayRaw = TeamColor.from(away?.color, fallback: .white)
            // لونان متقاربان على ملعب واحد يُربكان: الضيف يأخذ الأبيض حينها
            let awayColor = awayRaw.clashes(with: homeColor) ? TeamColor.white : awayRaw

            VStack(spacing: 12) {
                if home?.isPredicted == true || away?.isPredicted == true {
                    Text(L.s("match_lineup_predicted"))
                        .font(.system(size: 12))
                        .foregroundStyle(KT.gold)
                        .multilineTextAlignment(.center)
                        .frame(maxWidth: .infinity)
                        .padding(10)
                        .background(RoundedRectangle(cornerRadius: 12, style: .continuous).fill(KT.gold.opacity(0.10)))
                }

                // الضيف في الأعلى يهاجم للأسفل، والمضيف في الأسفل يهاجم للأعلى
                TeamStrip(rawName: match.awayName, badge: match.awayBadge, lineup: away, arabic: arabic)
                PitchView(home: home, away: away, homeColor: homeColor, awayColor: awayColor)
                TeamStrip(rawName: match.homeName, badge: match.homeBadge, lineup: home, arabic: arabic)

                let minutes = subMinutes
                if let home, !home.subs.isEmpty {
                    SubsList(rawName: match.homeName, lineup: home, minutes: minutes, arabic: arabic)
                }
                if let away, !away.subs.isEmpty {
                    SubsList(rawName: match.awayName, lineup: away, minutes: minutes, arabic: arabic)
                }
            }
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

private struct TeamStrip: View {
    let rawName: String
    let badge: URL?
    let lineup: TeamLineup?
    let arabic: Bool

    var body: some View {
        HStack(spacing: 8) {
            TeamBadge(name: rawName, url: badge, size: 24)
            VStack(alignment: .leading, spacing: 2) {
                Text(ArabicNames.team(rawName, enabled: arabic))
                    .font(.system(size: 14, weight: .bold))
                    .foregroundStyle(KT.text)
                    .lineLimit(1)
                if let note {
                    Text(note)
                        .font(.system(size: 11))
                        .foregroundStyle(lineup?.predictedFrom != nil ? KT.gold : KT.textFaint)
                        .lineLimit(2)
                }
            }
            Spacer(minLength: 8)
            if let formation = lineup?.formation {
                Text(formation)
                    .font(.system(size: 13, weight: .bold))
                    .foregroundStyle(KT.accent)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .background(RoundedRectangle(cornerRadius: 8).fill(KT.accent.opacity(0.12)))
                    .environment(\.layoutDirection, .leftToRight)
            }
        }
        .padding(.horizontal, 4)
    }

    private var note: String? {
        guard let lineup else { return L.s("match_lineup_missing_team") }
        guard let from = lineup.predictedFrom else { return nil }
        return L.s("match_lineup_from",
                   ArabicNames.team(from.opponent, enabled: arabic),
                   from.date.map { shortDate.string(from: $0) } ?? "–")
    }
}

private struct PitchView: View {
    let home: TeamLineup?
    let away: TeamLineup?
    let homeColor: TeamColor
    let awayColor: TeamColor

    var body: some View {
        GeometryReader { geo in
            let width = geo.size.width
            let height = geo.size.height
            ZStack(alignment: .topLeading) {
                PitchMarkings()
                if let away {
                    TeamOnPitch(lineup: away, top: true, width: width, height: height, color: awayColor)
                }
                if let home {
                    TeamOnPitch(lineup: home, top: false, width: width, height: height, color: homeColor)
                }
            }
        }
        .aspectRatio(0.56, contentMode: .fit)
        .background(TeamColor.grass.color)
        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        // إحداثيات مطلقة: الملعب لا ينعكس مع اتجاه العربية
        .environment(\.layoutDirection, .leftToRight)
    }
}

private struct PitchMarkings: View {
    var body: some View {
        Canvas { context, size in
            let w = size.width
            let h = size.height
            // خطوط عشبية أفقية
            let stripes = 12
            for index in 0..<stripes where index % 2 == 0 {
                let rect = CGRect(x: 0, y: h * CGFloat(index) / CGFloat(stripes), width: w, height: h / CGFloat(stripes))
                context.fill(Path(rect), with: .color(Color(red: 0x20 / 255, green: 0x70 / 255, blue: 0x3D / 255)))
            }
            let line = GraphicsContext.Shading.color(.white.opacity(0.32))
            let stroke = StrokeStyle(lineWidth: 1.5)
            let inset: CGFloat = 8
            context.stroke(Path(CGRect(x: inset, y: inset, width: w - 2 * inset, height: h - 2 * inset)), with: line, style: stroke)

            var middle = Path()
            middle.move(to: CGPoint(x: inset, y: h / 2))
            middle.addLine(to: CGPoint(x: w - inset, y: h / 2))
            context.stroke(middle, with: line, style: stroke)

            let radius = w * 0.13
            context.stroke(Path(ellipseIn: CGRect(x: w / 2 - radius, y: h / 2 - radius, width: radius * 2, height: radius * 2)),
                           with: line, style: stroke)
            context.fill(Path(ellipseIn: CGRect(x: w / 2 - 2.5, y: h / 2 - 2.5, width: 5, height: 5)), with: line)

            let boxW = w * 0.58
            let boxH = h * 0.13
            let goalW = w * 0.28
            let goalH = h * 0.05
            for top in [true, false] {
                let y = top ? inset : h - inset
                context.stroke(Path(CGRect(x: (w - boxW) / 2, y: top ? y : y - boxH, width: boxW, height: boxH)),
                               with: line, style: stroke)
                context.stroke(Path(CGRect(x: (w - goalW) / 2, y: top ? y : y - goalH, width: goalW, height: goalH)),
                               with: line, style: stroke)
                let spot = y + (top ? 1 : -1) * boxH * 0.72
                context.fill(Path(ellipseIn: CGRect(x: w / 2 - 2, y: spot - 2, width: 4, height: 4)), with: line)
            }
        }
    }
}

private struct TeamOnPitch: View {
    let lineup: TeamLineup
    let top: Bool
    let width: CGFloat
    let height: CGFloat
    let color: TeamColor

    private let chipWidth: CGFloat = 74

    var body: some View {
        let rows = FormationLayout.rows(lineup)
        // الحارس قرب المرمى وآخر خط قرب منتصف الملعب
        let keeperY = top ? height * 0.055 : height * 0.945
        let frontY = top ? height * 0.445 : height * 0.555
        ZStack(alignment: .topLeading) {
            ForEach(Array(rows.enumerated()), id: \.offset) { index, row in
                let y = rows.count == 1
                    ? keeperY
                    : keeperY + (frontY - keeperY) * CGFloat(index) / CGFloat(rows.count - 1)
                ForEach(Array(row.enumerated()), id: \.offset) { slot, player in
                    // كل خط مرتّب من يمين الفريق ليساره. المضيف يهاجم للأعلى فيمينه
                    // يمين الشاشة، والضيف يهاجم للأسفل فيمينه يسار الشاشة.
                    let fraction = top
                        ? CGFloat(slot + 1) / CGFloat(row.count + 1)
                        : CGFloat(row.count - slot) / CGFloat(row.count + 1)
                    PlayerChip(player: player, color: color)
                        .frame(width: chipWidth)
                        // مركز الدائرة على الخط، والاسم تحتها
                        .position(x: width * fraction, y: y + 8)
                }
            }
        }
        .frame(width: width, height: height)
    }
}

private struct PlayerChip: View {
    let player: LineupPlayer
    let color: TeamColor

    var body: some View {
        VStack(spacing: 1) {
            ZStack {
                Circle()
                    .fill(color.color)
                    .overlay(Circle().stroke(Color.white.opacity(0.85), lineWidth: 1.5))
                    .frame(width: 28, height: 28)
                Text(player.number ?? "")
                    .font(.system(size: 12, weight: .bold))
                    .foregroundStyle(color.isLight ? Color(red: 0.043, green: 0.122, blue: 0.090) : Color.white)
            }
            .frame(width: 36, height: 36)
            // الأهداف أعلى الدائرة، والبطاقة في الزاوية الأخرى، وسهم الخروج أسفلها
            .overlay(alignment: .topTrailing) {
                let goals = player.goals + player.ownGoals
                if goals > 0 {
                    Text(goals > 1 ? "⚽\(goals)" : "⚽").font(.system(size: 10))
                }
            }
            .overlay(alignment: .topLeading) {
                if player.red > 0 || player.yellow > 0 {
                    CardMark(red: player.red > 0).padding(.leading, 3).padding(.top, 2)
                }
            }
            .overlay(alignment: .bottomTrailing) {
                if player.subbedOut {
                    Text("↓")
                        .font(.system(size: 12, weight: .heavy))
                        .foregroundStyle(KT.live)
                }
            }

            Text(player.shortName)
                .font(.system(size: 10, weight: .semibold))
                .foregroundStyle(.white)
                .lineLimit(1)
                .truncationMode(.tail)
                .padding(.horizontal, 4)
                .padding(.vertical, 1)
                .background(RoundedRectangle(cornerRadius: 6).fill(Color.black.opacity(0.35)))
        }
    }
}

private struct SubsList: View {
    let rawName: String
    let lineup: TeamLineup
    let minutes: [String: String]
    let arabic: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("\(L.s("match_subs")) · \(ArabicNames.team(rawName, enabled: arabic))")
                .font(.system(size: 13, weight: .bold))
                .foregroundStyle(KT.text)
            ForEach(lineup.subs, id: \.id) { player in
                HStack(spacing: 10) {
                    Text(player.number ?? "")
                        .font(.system(size: 12, weight: .bold))
                        .foregroundStyle(KT.textSecondary)
                        .frame(width: 24)
                    Text(player.name)
                        .font(.system(size: 13))
                        .foregroundStyle(KT.text)
                        .lineLimit(1)
                        .frame(maxWidth: .infinity, alignment: .leading)
                    if player.goals > 0 {
                        Text(String(repeating: "⚽", count: min(player.goals, 3))).font(.system(size: 11))
                    }
                    if player.red > 0 || player.yellow > 0 {
                        CardMark(red: player.red > 0)
                    }
                    if player.subbedIn {
                        Text("↑ " + L.s("match_sub_in_at", minutes[player.name] ?? ""))
                            .font(.system(size: 11, weight: .bold))
                            .foregroundStyle(KT.accent)
                    }
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .ktCard(padding: 12, radius: 14)
    }
}

// MARK: - الأحداث

struct EventsSectionView: View {
    let detail: MatchDetailData

    var body: some View {
        if detail.events.isEmpty {
            MatchNotice(text: L.s("match_no_events"))
        } else {
            VStack(spacing: 0) {
                // الأحدث أولاً
                ForEach(Array(detail.events.reversed().enumerated()), id: \.offset) { _, event in
                    HStack(spacing: 6) {
                        Group {
                            if event.isHome { EventContent(event: event, alignEnd: false) }
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)

                        Text(event.minute)
                            .font(.system(size: 12, weight: .bold))
                            .foregroundStyle(KT.textSecondary)
                            .frame(width: 48)
                            .padding(.vertical, 4)
                            .background(RoundedRectangle(cornerRadius: 8).fill(KT.cardHigh))

                        Group {
                            if !event.isHome { EventContent(event: event, alignEnd: true) }
                        }
                        .frame(maxWidth: .infinity, alignment: .trailing)
                    }
                    .padding(.horizontal, 10)
                    .padding(.vertical, 8)
                }
            }
            .padding(.vertical, 6)
            .ktCard(padding: 0, radius: 14)
        }
    }
}

private struct EventContent: View {
    let event: MatchEvent
    let alignEnd: Bool

    var body: some View {
        HStack(spacing: 8) {
            if !alignEnd { EventIcon(kind: event.kind) }
            VStack(alignment: alignEnd ? .trailing : .leading, spacing: 2) {
                Text(event.player)
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(event.kind == .substitution ? KT.accent : KT.text)
                    .lineLimit(1)
                if let secondary {
                    Text(secondary)
                        .font(.system(size: 11))
                        .foregroundStyle(event.kind == .substitution ? KT.live.opacity(0.85) : KT.textFaint)
                        .lineLimit(1)
                }
            }
            if alignEnd { EventIcon(kind: event.kind) }
        }
    }

    private var secondary: String? {
        switch event.kind {
        case .goal: return event.other.map { L.s("match_assist", $0) }
        case .penaltyGoal: return L.s("match_event_penalty")
        case .ownGoal: return L.s("match_event_own_goal")
        case .penaltyMissed: return L.s("match_event_penalty_missed")
        case .red: return L.s("match_event_red")
        case .substitution: return event.other.map { L.s("match_sub_out", $0) }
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
                Text("✕").font(.system(size: 15, weight: .bold)).foregroundStyle(KT.live)
            case .yellow, .red:
                CardMark(red: kind == .red, width: 11, height: 15)
            case .substitution:
                Image(systemName: "arrow.up.arrow.down")
                    .font(.system(size: 13, weight: .bold))
                    .foregroundStyle(KT.accent)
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
                                .foregroundStyle(KT.text)
                                .frame(width: 56, alignment: .leading)
                            Text(L.s("stat_" + stat.key))
                                .font(.system(size: 12))
                                .foregroundStyle(KT.textSecondary)
                                .frame(maxWidth: .infinity)
                            Text(stat.away)
                                .font(.system(size: 14, weight: .bold))
                                .foregroundStyle(KT.text)
                                .frame(width: 56, alignment: .trailing)
                        }
                        StatBar(stat: stat)
                    }
                }
            }
            .ktCard(padding: 14, radius: 14)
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
                    .fill(homeLeads ? KT.accent : KT.accent.opacity(0.35))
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
        if detail.homeForm.isEmpty && detail.awayForm.isEmpty {
            MatchNotice(text: L.s("match_no_form"))
        } else {
            VStack(spacing: 12) {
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
                        .foregroundStyle(KT.text)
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
                            .foregroundStyle(KT.textFaint)
                            .frame(width: 36, alignment: .leading)
                        TeamBadge(name: game.opponent, url: game.opponentLogo, size: 20)
                        VStack(alignment: .leading, spacing: 1) {
                            Text(ArabicNames.team(game.opponent, enabled: arabic))
                                .font(.system(size: 13))
                                .foregroundStyle(KT.text)
                                .lineLimit(1)
                            if let competition = game.competition {
                                Text(ArabicNames.league(competition, enabled: arabic))
                                    .font(.system(size: 10))
                                    .foregroundStyle(KT.textFaint)
                                    .lineLimit(1)
                            }
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                        Text(game.score)
                            .font(.system(size: 13, weight: .bold))
                            .foregroundStyle(KT.text)
                            .environment(\.layoutDirection, .leftToRight)
                        ResultPill(result: game.result)
                    }
                }
            }
            .ktCard(padding: 12, radius: 14)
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
        case "W": return KT.accent
        case "L": return KT.live
        default: return KT.textFaint
        }
    }
}

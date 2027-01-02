import SwiftUI

/// أول تشغيل: يختار المستخدم دورياته ثم فرقه، فتُرتَّب المباريات وتُبنى
/// الأخبار عليها، ثم البطولات التي تظهر مبارياتها ونتائجها في الجدول.
/// الخطوات كلها تخطّيها ممكن — من رفض الاختيار يحصل على الترتيب الافتراضي
/// وكل المباريات، لا على شاشة فارغة.
///
/// `matchesOnly` يفتح الخطوة الأخيرة وحدها، من الإعدادات.
struct OnboardingView: View {

    @Bindable var settings: AppSettings
    var matchesOnly: Bool = false
    var onDone: () -> Void

    @State private var step = 0
    @State private var leagues: [String] = []
    @State private var teams: [String] = []
    @State private var shown: [String] = []
    /// أول مرة نقترح دوريات الخطوة الأولى، ويبقى للمستخدم أن يزيد أو يُنقص.
    @State private var suggested = false

    private var titleKey: String {
        switch step {
        case 0: return "onb_leagues_title"
        case 1: return "onb_teams_title"
        default: return "onb_match_leagues_title"
        }
    }

    private var subtitleKey: String {
        switch step {
        case 0: return "onb_leagues_sub"
        case 1: return "onb_teams_sub"
        default: return "onb_match_leagues_sub"
        }
    }

    private var primaryKey: String {
        if matchesOnly { return "save" }
        return step < 2 ? "next" : "start"
    }

    private var lang: Lang { settings.language }

    private let columns = [GridItem(.adaptive(minimum: 138), spacing: 8)]

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            VStack(alignment: .leading, spacing: 6) {
                Text(L.s(titleKey))
                    .font(.system(size: 24, weight: .heavy))
                    .foregroundStyle(KT.text)
                Text(L.s(subtitleKey))
                    .font(.system(size: 13))
                    .foregroundStyle(KT.textSecondary)
            }
            .padding(.top, 28)
            .padding(.bottom, 16)

            ScrollView {
                if step == 0 {
                    LazyVGrid(columns: columns, spacing: 8) {
                        ForEach(Catalog.leagues) { league in
                            chip(label: league.name(lang),
                                 isOn: leagues.contains(league.id)) {
                                toggleLeague(league)
                            }
                        }
                    }
                } else if step == 2 {
                    LazyVGrid(columns: columns, spacing: 8) {
                        ForEach(MatchLeagues.all) { league in
                            chip(label: league.name(lang),
                                 isOn: shown.contains(league.id)) {
                                toggle(&shown, league.id)
                            }
                        }
                    }
                } else {
                    let available = Catalog.teams(in: leagues)
                    if available.isEmpty {
                        Text(L.s("onb_no_teams"))
                            .font(.system(size: 13))
                            .foregroundStyle(KT.textFaint)
                            .padding(.top, 20)
                            .frame(maxWidth: .infinity, alignment: .leading)
                    } else {
                        LazyVGrid(columns: columns, spacing: 8) {
                            ForEach(available) { team in
                                chip(label: team.name(lang),
                                     isOn: teams.contains(team.ar)) {
                                    toggle(&teams, team.ar)
                                }
                            }
                        }
                    }
                }
            }

            HStack {
                // من الإعدادات «إلغاء» يرجع بلا حفظ؛ في أول تشغيل «تخطّي» يحفظ ما اختير
                Button(L.s(matchesOnly ? "cancel" : "skip")) {
                    if matchesOnly { onDone() } else { finish() }
                }
                    .font(.system(size: 14))
                    .foregroundStyle(KT.textFaint)
                Spacer()
                Button(L.s(primaryKey)) { next() }
                .font(.system(size: 15, weight: .bold))
                .foregroundStyle(KT.bg)
                .padding(.horizontal, 30)
                .padding(.vertical, 11)
                .background(KT.accent, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
            }
            .padding(.vertical, 16)
        }
        .padding(.horizontal, 18)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .background(KT.bg)
        .onAppear {
            leagues = settings.favoriteLeagues
            teams = settings.favoriteTeams
            shown = settings.matchLeagues
            suggested = !shown.isEmpty
            if matchesOnly { step = 2 }
        }
    }

    private func chip(label: String, isOn: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(label)
                .font(.system(size: 13, weight: isOn ? .bold : .medium))
                .foregroundStyle(isOn ? KT.accent : KT.textSecondary)
                .multilineTextAlignment(.center)
                .lineLimit(2)
                .frame(maxWidth: .infinity)
                .padding(.vertical, 13)
                .padding(.horizontal, 8)
                .background(isOn ? KT.accent.opacity(0.14) : KT.card,
                            in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                .overlay(
                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                        .stroke(isOn ? KT.accent.opacity(0.6) : KT.hairline, lineWidth: 1)
                )
        }
        .buttonStyle(.plain)
    }

    private func toggleLeague(_ league: League) {
        if leagues.contains(league.id) {
            leagues.removeAll { $0 == league.id }
            // إسقاط فرق دوري لم يعد مختاراً حتى لا تبقى معلّقة
            let dropped = Set(league.teams.map(\.ar))
            teams.removeAll { dropped.contains($0) }
        } else {
            leagues.append(league.id)
        }
    }

    private func toggle(_ list: inout [String], _ value: String) {
        if list.contains(value) {
            list.removeAll { $0 == value }
        } else {
            list.append(value)
        }
    }

    private func next() {
        switch step {
        case 0:
            step = 1
        case 1:
            if !suggested {
                shown.append(contentsOf: MatchLeagues.suggested(leagues).filter { !shown.contains($0) })
                suggested = true
            }
            step = 2
        default:
            finish()
        }
    }

    private func finish() {
        if !matchesOnly {
            settings.favoriteLeagues = leagues
            settings.favoriteTeams = teams
            settings.rebuildFeedsFromFavorites()
        }
        settings.matchLeagues = shown
        settings.onboarded = true
        onDone()
    }
}

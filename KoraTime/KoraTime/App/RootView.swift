import SwiftUI

/// شريط التبويبات: المباريات ثم القنوات ثم المقاطع ثم الأخبار.
/// في الاتجاه من اليمين لليسار يظهر أول عنصر في أقصى اليمين.
/// الإعدادات ترس في الشريط العلوي — أعلى اليسار بالعربية.
struct RootView: View {

    @Environment(AppRouter.self) private var router
    @Environment(UpdateChecker.self) private var updates
    @Environment(\.openURL) private var openURL

    var body: some View {
        @Bindable var router = router

        VStack(spacing: 0) {
            // شريط يُعلم ولا يحجب، ويُطوى بضغطة «لاحقاً» فلا يعود لهذا الإصدار.
            if updates.showsBanner, let info = updates.info {
                UpdateBanner(
                    info: info,
                    onUpdate: {
                        if let url = updates.storeURL { openURL(url) }
                    },
                    onLater: {
                        withAnimation(.snappy) { updates.dismiss() }
                    }
                )
            }

            if !router.isFullscreen && !(scoresLook && router.matchOpen) {
                topBar
            }

            TabView(selection: $router.tab) {
                MatchesView()
                    .tabItem { Label(AppRouter.Tab.matches.title, systemImage: AppRouter.Tab.matches.icon) }
                    .tag(AppRouter.Tab.matches)

                ChannelsView()
                    .tabItem { Label(AppRouter.Tab.channels.title, systemImage: AppRouter.Tab.channels.icon) }
                    .tag(AppRouter.Tab.channels)

                ClipsView()
                    .tabItem { Label(AppRouter.Tab.clips.title, systemImage: AppRouter.Tab.clips.icon) }
                    .tag(AppRouter.Tab.clips)

                NewsView()
                    .tabItem { Label(AppRouter.Tab.news.title, systemImage: AppRouter.Tab.news.icon) }
                    .tag(AppRouter.Tab.news)
            }
        }
        .animation(.snappy(duration: 0.25), value: updates.showsBanner)
        // تبويب المباريات بألوانه: خلفية سوداء وأزرق للتحديد. شريط التبويبات
        // نفسه أبيض للمختار ورمادي للبقية كما في 365 (KoraTimeApp)
        .tint(scoresLook ? MS.accent : KT.accent)
        .background(scoresLook ? MS.bg : KT.bg)
        .sheet(isPresented: $router.showSettings) {
            SettingsView()
                .overlay(alignment: .topTrailing) {
                    Button {
                        router.showSettings = false
                    } label: {
                        Image(systemName: "xmark.circle.fill")
                            .font(.system(size: 26))
                            .symbolRenderingMode(.hierarchical)
                            .foregroundStyle(KT.textSecondary)
                            .padding(14)
                    }
                    .accessibilityLabel(L.s("close"))
                }
        }
    }

    private var scoresLook: Bool { router.tab == .matches && !router.isFullscreen }

    /// كما في 365: من اليسار ترس الإعدادات واسم التطبيق، ومن اليمين أزرار
    /// التبويب (في المباريات: «مباشر» والتقويم والبحث). الترتيب نفسه بالعربية
    /// والإنجليزية.
    private var topBar: some View {
        HStack(spacing: 0) {
            Button {
                router.showSettings = true
            } label: {
                Image(systemName: "gearshape.fill")
                    .font(.system(size: 19))
                    .foregroundStyle(KT.textSecondary)
                    .frame(width: 44, height: 44)
            }
            .accessibilityLabel(L.s("tab_settings"))
            Text(L.s("app_name"))
                .font(.system(size: 17, weight: .heavy))
                .foregroundStyle(KT.text)
            Spacer()
            if scoresLook {
                MatchesTopActions()
                    .padding(.trailing, 12)
            }
        }
        .environment(\.layoutDirection, .leftToRight)
        .padding(.leading, 4)
        .frame(height: 44)
        .background(scoresLook ? MS.bg : KT.bg)
    }
}

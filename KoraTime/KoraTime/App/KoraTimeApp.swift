import AVFoundation
import SwiftUI
import UIKit

@main
struct KoraTimeApp: App {

    @State private var settings: AppSettings
    @State private var router: AppRouter
    @State private var matchesStore: MatchesStore
    @State private var channelsStore: ChannelsStore
    @State private var newsStore: NewsStore
    @State private var clipsStore: ClipsStore
    @State private var player: PlayerController
    @State private var updates: UpdateChecker
    /// شاشة البداية مرة واحدة لكل فتح للتطبيق.
    @State private var showSplash = true

    init() {
        let settings = AppSettings()
        _settings = State(initialValue: settings)
        _router = State(initialValue: AppRouter())
        _matchesStore = State(initialValue: MatchesStore(settings: settings))
        _channelsStore = State(initialValue: ChannelsStore(settings: settings))
        _newsStore = State(initialValue: NewsStore(settings: settings))
        _clipsStore = State(initialValue: ClipsStore())
        _player = State(initialValue: PlayerController())
        _updates = State(initialValue: UpdateChecker())
        KoraTimeApp.applyBarAppearance()
    }

    var body: some Scene {
        WindowGroup {
            ZStack {
                AppGate()
                    // تبديل اللغة يعيد بناء الشجرة كاملة، كما يفعل أندرويد
                    // بإعادة إنشاء النشاط — وإلا بقيت شاشات بنصّ اللغة السابقة.
                    .id(settings.language)

                if showSplash {
                    SplashView(onSkip: { withAnimation(.easeOut(duration: 0.3)) { showSplash = false } })
                        .transition(.opacity)
                        .zIndex(1)
                }
            }
            .task {
                // هتاف الجماهير مع الصورة، إلا إن أطفأه المستخدم
                if settings.splashSound { SplashSound.shared.start() }
                // مدة أطول لالتقاط صورة الشاشة في الفحص الآلي فقط
                // (-KTSplashSeconds 30 عند التشغيل)، وإلا ثلاث ثوانٍ.
                let override = UserDefaults.standard.double(forKey: "KTSplashSeconds")
                let seconds = override > 0 ? override : 3
                try? await Task.sleep(nanoseconds: UInt64(seconds * 1_000_000_000))
                withAnimation(.easeOut(duration: 0.45)) { showSplash = false }
            }
            // يخفت الهتاف مع اختفاء الشاشة، بانتهاء الوقت أو بلمسة
            .onChange(of: showSplash) { _, visible in
                if !visible { SplashSound.shared.fadeOut() }
            }
            .environment(settings)
            .environment(router)
            .environment(matchesStore)
            .environment(channelsStore)
            .environment(newsStore)
            .environment(clipsStore)
            .environment(player)
            .environment(updates)
            // الاتجاه يتبع اللغة: يمين‑يسار للعربية ويسار‑يمين للإنجليزية
            .environment(\.layoutDirection, settings.language.isRTL ? .rightToLeft : .leftToRight)
            .environment(\.locale, KTDate.locale)
            .preferredColorScheme(.dark)
            .tint(KT.accent)
        }
    }

    /// شريطا التبويب والتنقّل بلون التطبيق بدل الرمادي الافتراضي.
    private static func applyBarAppearance() {
        let background = UIColor(red: 0.078, green: 0.082, blue: 0.098, alpha: 1)

        let tabBar = UITabBarAppearance()
        tabBar.configureWithOpaqueBackground()
        // شريط التبويبات أسود كخلفية الصفحات، كما في 365
        tabBar.backgroundColor = .black
        tabBar.shadowColor = UIColor.white.withAlphaComponent(0.08)
        // كما في 365: المختار أبيض والبقية رمادية، بلا لون مميّز
        let selected = UIColor.white
        let normal = UIColor(red: 0.45, green: 0.46, blue: 0.49, alpha: 1)
        for item in [tabBar.stackedLayoutAppearance, tabBar.inlineLayoutAppearance, tabBar.compactInlineLayoutAppearance] {
            item.selected.iconColor = selected
            item.selected.titleTextAttributes = [.foregroundColor: selected]
            item.normal.iconColor = normal
            item.normal.titleTextAttributes = [.foregroundColor: normal]
        }
        UITabBar.appearance().standardAppearance = tabBar
        UITabBar.appearance().scrollEdgeAppearance = tabBar

        let navigationBar = UINavigationBarAppearance()
        navigationBar.configureWithOpaqueBackground()
        navigationBar.backgroundColor = background
        navigationBar.shadowColor = UIColor.white.withAlphaComponent(0.08)
        navigationBar.titleTextAttributes = [.foregroundColor: UIColor.white]
        navigationBar.largeTitleTextAttributes = [.foregroundColor: UIColor.white]
        UINavigationBar.appearance().standardAppearance = navigationBar
        UINavigationBar.appearance().scrollEdgeAppearance = navigationBar
        UINavigationBar.appearance().compactAppearance = navigationBar
    }
}


/// يفصل أول تشغيل عن بقية التطبيق: شاشة التفضيلات مرّة واحدة ثم التبويبات.
private struct AppGate: View {

    @Environment(AppSettings.self) private var settings
    @Environment(MatchesStore.self) private var matches
    @Environment(NewsStore.self) private var news
    @Environment(ChannelsStore.self) private var channels
    @Environment(PlayerController.self) private var player
    @Environment(UpdateChecker.self) private var updates
    @Environment(\.openURL) private var openURL
    @State private var onboarded: Bool?

    var body: some View {
        @Bindable var settings = settings
        Group {
            // الحجب لا يقع إلا إن رُفع أدنى إصدار مقبول عمداً لعطل حقيقي.
            if updates.isBlocking, let info = updates.info {
                UpdateRequiredView(info: info) { openStore() }
            } else if onboarded ?? settings.onboarded {
                RootView()
            } else {
                OnboardingView(settings: settings) {
                    onboarded = true
                    // التفضيلات الجديدة تعني ترتيباً وأخباراً مختلفة
                    matches.invalidate()
                    news.invalidate()
                    Task { await news.reload() }
                }
            }
        }
        // تحضير قناة البداية مع إقلاع التطبيق: البيان وأول مقطع يصلان
        // بينما المستخدم في تبويب المباريات، فيفتح البثّ عنده بلا انتظار.
        .task {
            // بوّابة التحديث أولاً وبلا انتظار: طلب صغير لا يؤخّر شيئاً،
            // وفشله صامت فلا يُقلق المستخدم بخطأ شبكة.
            Task { await updates.check() }

            guard settings.autoPlayOnOpen else { return }
            await channels.loadIfNeeded()
            if let channel = channels.startupChannel {
                player.preload(channel)
            }
        }
    }

    private func openStore() {
        if let url = updates.storeURL { openURL(url) }
    }
}


/// شاشة البداية: صورة ملعب وجماهير ولاعبين تملأ الشاشة كلها، تقترب ببطء،
/// وفي أسفلها الكرة الصغيرة واسم التطبيق فوق تدرّج داكن. تبقى لحظة ثم تختفي،
/// ولمسة واحدة تتخطّاها. التطبيق يحمّل خلفها في الأثناء.
private struct SplashView: View {

    let onSkip: () -> Void
    @State private var started = false

    var body: some View {
        GeometryReader { proxy in
            ZStack(alignment: .bottom) {
                Color("LaunchBackground")

                // الصورة بعرض الشاشة وطولها، والزائد يُقصّ من الأطراف. تظهر
                // بسرعة من الخلفية الداكنة وتقترب ببطء طوال ظهورها.
                Image("SplashPhoto")
                    .resizable()
                    .scaledToFill()
                    .frame(width: proxy.size.width, height: proxy.size.height)
                    .scaleEffect(started ? 1.08 : 1)
                    .animation(.linear(duration: 3.6), value: started)
                    .opacity(started ? 1 : 0)
                    .animation(.easeOut(duration: 0.35), value: started)
                    .frame(width: proxy.size.width, height: proxy.size.height)
                    .clipped()

                // تدرّج داكن في الأسفل حتى يُقرأ الاسم فوق أي جزء من الصورة
                LinearGradient(
                    stops: [
                        .init(color: .clear, location: 0),
                        .init(color: KT.bg.opacity(0.75), location: 0.55),
                        .init(color: KT.bg, location: 1),
                    ],
                    startPoint: .top,
                    endPoint: .bottom
                )
                .frame(height: proxy.size.height * 0.5)

                VStack(spacing: 8) {
                    (Text(L.s("brand_first")).foregroundColor(KT.text)
                        + Text(" ")
                        + Text(L.s("brand_second")).foregroundColor(KT.accent))
                        .font(.system(size: 40, weight: .black))
                    Text(L.s("splash_tagline"))
                        .font(.system(size: 14))
                        .foregroundColor(KT.text.opacity(0.8))
                }
                .padding(.bottom, proxy.safeAreaInsets.bottom + 56)
                .offset(y: started ? 0 : 16)
                .opacity(started ? 1 : 0)
                .animation(.easeOut(duration: 0.6).delay(0.25), value: started)
            }
        }
        .ignoresSafeArea()
        // لمسة واحدة تدخل التطبيق فوراً، ولا تمرّ اللمسات إلى ما خلفها
        .contentShape(Rectangle())
        .onTapGesture { onSkip() }
        .onAppear { started = true }
    }
}


/// هتاف الجماهير مع شاشة البداية.
///
/// فئة الجلسة «ambient» تحترم مفتاح الصامت وتختلط بما يعمل من صوت بدل أن
/// تقطعه، ويخفت الصوت تدريجياً حين تختفي الشاشة بدل أن ينقطع.
@MainActor
final class SplashSound {

    static let shared = SplashSound()
    private var player: AVAudioPlayer?

    func start() {
        guard player == nil, let asset = NSDataAsset(name: "SplashCrowd") else { return }
        try? AVAudioSession.sharedInstance().setCategory(.ambient, mode: .default, options: [.mixWithOthers])
        guard let created = try? AVAudioPlayer(data: asset.data) else { return }
        player = created
        created.prepareToPlay()
        created.play()
    }

    func fadeOut() {
        guard let current = player else { return }
        current.setVolume(0, fadeDuration: 0.5)
        Task { @MainActor [weak self] in
            try? await Task.sleep(nanoseconds: 600_000_000)
            current.stop()
            if self?.player === current { self?.player = nil }
        }
    }
}

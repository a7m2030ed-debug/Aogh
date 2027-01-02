import AVFoundation
import Foundation
import Observation
import UIKit

/// مشغّل البث المباشر: قناة واحدة في كل وقت، مع حالات التحميل والخطأ.
///
/// زمن بدء التشغيل هو الشكوى الأولى، ولذلك ثلاثة إجراءات هنا:
/// تحضير مسبق للقناة عند فتح التطبيق، وحاجز تشغيل قصير بدل انتظار AVPlayer
/// حتى يملأ مخزنه، وسقف مؤقّت لمعدّل البِتّ يجعل المشغّل يبدأ من أخفّ نسخة
/// ثم يرتقي بعد ثوانٍ. الثلاثة معاً تُقصّر الطريق من الضغط إلى الصورة.
@MainActor
@Observable
final class PlayerController {

    let player = AVPlayer()

    private(set) var channel: Channel?
    private(set) var isPlaying = false
    private(set) var isBuffering = false
    private(set) var errorText: String?
    /// البثّ معروض الآن على شاشة خارجية عبر AirPlay.
    private(set) var isCasting = false
    /// أثناء «دبلجة الشاشة» (AirPlay أو كيبل): القناة وحدها على التلفزيون
    /// بملء شاشته، يشغّلها الجوال نفسه (ExternalDisplaySceneDelegate).
    var presentingOnTV = false
    /// يزيد حين تُغلق شاشة التلفزيون، فتعيد طبقة الجوال ربط المشغّل وتظهر الصورة.
    private(set) var surfaceGeneration = 0

    /// للمشهد الخارجي، فالنظام ينشئه بنفسه خارج شجرة SwiftUI.
    static weak var shared: PlayerController?

    var isMuted = false {
        didSet { player.isMuted = isMuted }
    }

    /// اختيار المستخدم اليدوي (زرّ أو إصبعان). nil = التكبير الذكي (انظر
    /// VideoFit). يعود تلقائياً مع كل قناة.
    var videoModeOverride: VideoMode?

    var videoMode: VideoMode { videoModeOverride ?? .smart }

    /// نسبة عرض الصورة الفعلية كما يرسلها البثّ؛ nil قبل أول إطار.
    private(set) var videoAspect: CGFloat?

    /// سقف أوّلي لمعدّل البِتّ: يدفع HLS إلى اختيار نسخة خفيفة فيصل أول
    /// مقطع أسرع. يُرفع بعد أن تستقرّ الصورة فترتفع الجودة تلقائياً.
    private let openingBitrateCap: Double = 1_200_000
    private let bitrateCapSeconds: UInt64 = 6

    @ObservationIgnored private var statusObserver: NSKeyValueObservation?
    @ObservationIgnored private var sizeObserver: NSKeyValueObservation?
    @ObservationIgnored private var timeControlObserver: NSKeyValueObservation?
    @ObservationIgnored private var externalObserver: NSKeyValueObservation?
    @ObservationIgnored private var failureObserver: NSObjectProtocol?
    @ObservationIgnored private var stallObserver: NSObjectProtocol?
    @ObservationIgnored private var capLiftTask: Task<Void, Never>?
    @ObservationIgnored private var audioSessionReady = false
    /// القناة المحضَّرة مسبقاً بلا تشغيل — أول ضغطة عليها تبدأ فوراً.
    @ObservationIgnored private var preloadedID: String?
    /// العنصر الذي ضُبط قربه من المباشر؛ يُضبط مرة لكل قناة.
    @ObservationIgnored private weak var liveTunedItem: AVPlayerItem?

    init() {
        // الانتظار لتقليل التقطّع يعني تأخير البداية بضع مئات من الأجزاء؛
        // في بثّ مباشر البداية أهمّ، والمخزن القصير يعوّض.
        player.automaticallyWaitsToMinimizeStalling = false
        player.allowsExternalPlayback = true
        // دبلجة الشاشة لا تحوّل التشغيل إلى رابط يفتحه التلفزيون بنفسه (يفشل مع
        // القنوات التي تطلب ترويسات): الجوال يشغّل القناة كما هي، والتلفزيون
        // يعرض صورتها وحدها. زرّ AirPlay يبقى ينقل الرابط لمن يريده.
        player.usesExternalPlaybackWhileExternalScreenIsActive = false
        observePlayer()
        PlayerController.shared = self
    }

    deinit {
        statusObserver?.invalidate()
        sizeObserver?.invalidate()
        timeControlObserver?.invalidate()
        externalObserver?.invalidate()
        capLiftTask?.cancel()
        if let failureObserver = failureObserver { NotificationCenter.default.removeObserver(failureObserver) }
        if let stallObserver = stallObserver { NotificationCenter.default.removeObserver(stallObserver) }
    }

    // MARK: - التشغيل

    func play(_ channel: Channel) {
        guard channel.isPlayable, let url = channel.streamURL else {
            self.channel = channel
            errorText = L.s("channel_error")
            isBuffering = false
            isPlaying = false
            return
        }

        // القناة نفسها موقوفة أو محضَّرة مسبقاً: لا نُعيد بناء العنصر.
        if self.channel?.id == channel.id, player.currentItem != nil, errorText == nil {
            resume()
            return
        }

        activateAudioSession()

        self.channel = channel
        errorText = nil
        isBuffering = true
        videoModeOverride = nil

        player.replaceCurrentItem(with: item(for: url, headers: channel.headers))
        player.isMuted = isMuted
        preloadedID = nil
        player.play()
        isPlaying = true
        liftBitrateCapSoon()
    }

    /// يبني عنصر البث ويربط مراقبته دون أن يبدأ التشغيل.
    private func item(for url: URL, headers: [String: String]) -> AVPlayerItem {
        var options: [String: Any] = [AVURLAssetPreferPreciseDurationAndTimingKey: false]
        if !headers.isEmpty { options["AVURLAssetHTTPHeaderFieldsKey"] = headers }

        let item = AVPlayerItem(asset: AVURLAsset(url: url, options: options))
        // ثانيتان تكفيان لبدء بثّ مباشر؛ الأربع القديمة كانت انتظاراً زائداً.
        item.preferredForwardBufferDuration = 2
        item.preferredPeakBitRate = openingBitrateCap
        observe(item: item)
        return item
    }

    /// تحضير القناة الأولى عند فتح التطبيق: يُنزَّل البيان وأول مقطع بينما
    /// المستخدم لا يزال في تبويب آخر، فتبدأ الصورة عند دخوله بلا انتظار.
    func preload(_ channel: Channel) {
        guard self.channel == nil, player.currentItem == nil else { return }
        guard channel.isPlayable, let url = channel.streamURL else { return }

        self.channel = channel
        preloadedID = channel.id
        errorText = nil
        player.replaceCurrentItem(with: item(for: url, headers: channel.headers))
        // بلا `play()`: العنصر يملأ مخزنه وحده وتبقى الصورة ساكنة.
    }

    /// أُوقف البثّ كلياً لأجل تبويب المقاطع.
    private var stoppedForClips = false

    /// تبويب المقاطع مفتوح: يتوقف تنزيل البثّ كلياً لا الصوت وحده، فلا يأخذ
    /// من سرعة النت ما تحتاجه المقاطع — وهذا كان يقطّعها. AirPlay يُترك.
    func stopForClips() {
        guard !isCasting, player.currentItem != nil else { return }
        stop()
        stoppedForClips = true
    }

    /// عودة المستخدم إلى تبويب القنوات: يكمل ما كان يُعرض أو يُشغّل المحضَّر.
    /// إن طال التوقف أكثر من `liveSlack` ثانية يرجع للمباشر بدل أن يكمل متأخراً.
    func resume(liveSlack: TimeInterval = 6) {
        if stoppedForClips, player.currentItem == nil, let channel = channel {
            stoppedForClips = false
            play(channel)
            return
        }
        guard player.currentItem != nil, errorText == nil else { return }
        activateAudioSession()
        player.isMuted = isMuted
        catchUpAfterPause(slack: liveSlack)
        player.play()
        isPlaying = true
        if preloadedID != nil {
            preloadedID = nil
            liftBitrateCapSoon()
        }
    }

    func togglePlayPause() {
        guard player.currentItem != nil else {
            if let channel = channel { play(channel) }
            return
        }
        if isPlaying {
            player.pause()
            isPlaying = false
        } else {
            // إيقاف قصير يكمل من مكانه، والطويل يرجع للمباشر
            resume(liveSlack: 20)
        }
    }

    func retry() {
        guard let channel = channel else { return }
        player.replaceCurrentItem(with: nil)
        self.channel = nil
        play(channel)
    }

    func stop() {
        capLiftTask?.cancel()
        player.pause()
        player.replaceCurrentItem(with: nil)
        isPlaying = false
        isBuffering = false
        preloadedID = nil
    }

    /// يرفع سقف معدّل البِتّ بعد أن تستقرّ الصورة، فتعود الجودة الكاملة.
    private func liftBitrateCapSoon() {
        capLiftTask?.cancel()
        capLiftTask = Task { [weak self] in
            try? await Task.sleep(nanoseconds: (self?.bitrateCapSeconds ?? 6) * 1_000_000_000)
            guard !Task.isCancelled else { return }
            self?.player.currentItem?.preferredPeakBitRate = 0
        }
    }

    // MARK: - المراقبة

    private func observePlayer() {
        timeControlObserver = player.observe(\.timeControlStatus, options: [.new]) { [weak self] player, _ in
            let status = player.timeControlStatus
            Task { @MainActor [weak self] in
                guard let self = self else { return }
                // القناة المحضَّرة موقوفة عمداً، فلا نُظهر دوّارة انتظار لها.
                self.isBuffering = (status == .waitingToPlayAtSpecifiedRate) && self.preloadedID == nil
                self.isPlaying = (status == .playing)
            }
        }

        externalObserver = player.observe(\.isExternalPlaybackActive, options: [.new]) { [weak self] player, _ in
            let active = player.isExternalPlaybackActive
            Task { @MainActor [weak self] in
                self?.isCasting = active
            }
        }
    }

    private func observe(item: AVPlayerItem) {
        sizeObserver?.invalidate()
        sizeObserver = item.observe(\.presentationSize, options: [.new]) { [weak self] item, _ in
            let size = item.presentationSize
            guard size.width > 0, size.height > 0 else { return }
            Task { @MainActor [weak self] in
                self?.videoAspect = size.width / size.height
            }
        }

        statusObserver?.invalidate()
        statusObserver = item.observe(\.status, options: [.new]) { [weak self] item, _ in
            let status = item.status
            let failure = item.error?.localizedDescription
            Task { @MainActor [weak self] in
                guard let self = self else { return }
                switch status {
                case .failed:
                    self.isBuffering = false
                    self.isPlaying = false
                    self.errorText = failure ?? L.s("channel_error")
                case .readyToPlay:
                    self.errorText = nil
                    // العنصر الحالي لا الملتقَط: قد تكون القناة تغيّرت في الأثناء
                    if let current = self.player.currentItem, current.status == .readyToPlay {
                        self.tuneLive(current)
                    }
                default:
                    break
                }
            }
        }

        if let failureObserver = failureObserver { NotificationCenter.default.removeObserver(failureObserver) }
        failureObserver = NotificationCenter.default.addObserver(
            forName: .AVPlayerItemFailedToPlayToEndTime,
            object: item,
            queue: .main
        ) { [weak self] notification in
            let reason = (notification.userInfo?[AVPlayerItemFailedToPlayToEndTimeErrorKey] as? Error)?
                .localizedDescription
            Task { @MainActor [weak self] in
                guard let self = self else { return }
                self.isBuffering = false
                self.isPlaying = false
                self.errorText = reason ?? L.s("channel_error")
            }
        }

        if let stallObserver = stallObserver { NotificationCenter.default.removeObserver(stallObserver) }
        stallObserver = NotificationCenter.default.addObserver(
            forName: .AVPlayerItemPlaybackStalled,
            object: item,
            queue: .main
        ) { [weak self] _ in
            Task { @MainActor [weak self] in
                guard let self = self, self.preloadedID == nil else { return }
                self.isBuffering = true
                self.recoverFromStall()
            }
        }
    }

    // MARK: - القرب من المباشر

    /// يبدأ AVPlayer البث الحيّ خلف الحافة بما يوصي به البث (ثلاثة مقاطع عادةً،
    /// ١٨–٣٠ ثانية). نجلس أقرب بثلث تقريباً، ولا أقل من ٤ ثوانٍ، ونطلب منه أن
    /// يحافظ على هذه المسافة بعد أي تقطّع بدل أن يتراكم التأخير طول المباراة.
    private func tuneLive(_ item: AVPlayerItem) {
        guard liveTunedItem !== item, item.duration.isIndefinite else { return }
        liveTunedItem = item
        let recommended = CMTimeGetSeconds(item.recommendedTimeOffsetFromLive)
        guard recommended.isFinite, recommended > 0 else { return }
        let target = max(recommended * 2 / 3 + 1.5, 4)
        guard target < recommended - 0.5 else { return }
        item.configuredTimeOffsetFromLive = CMTime(seconds: target, preferredTimescale: 600)
        item.automaticallyPreservesTimeOffsetFromLive = true
        seekNearLive(item, offset: target)
    }

    /// قناة جُهّزت قبل دقائق أو أوقفها المستخدم طويلاً: ترجع قرب المباشر.
    private func catchUpAfterPause(slack: TimeInterval) {
        guard let item = player.currentItem, item.status == .readyToPlay,
              item.duration.isIndefinite,
              let range = item.seekableTimeRanges.last?.timeRangeValue
        else { return }
        let configured = CMTimeGetSeconds(item.configuredTimeOffsetFromLive)
        let recommended = CMTimeGetSeconds(item.recommendedTimeOffsetFromLive)
        let target = configured.isFinite && configured > 0 ? configured
            : (recommended.isFinite && recommended > 0 ? recommended : 12)
        let behind = CMTimeGetSeconds(CMTimeSubtract(CMTimeRangeGetEnd(range), item.currentTime()))
        guard behind.isFinite, behind > target + slack else { return }
        seekNearLive(item, offset: target)
    }

    private func seekNearLive(_ item: AVPlayerItem, offset: Double) {
        guard let range = item.seekableTimeRanges.last?.timeRangeValue else { return }
        let point = CMTimeSubtract(CMTimeRangeGetEnd(range), CMTime(seconds: offset, preferredTimescale: 600))
        guard CMTimeCompare(point, range.start) > 0 else { return }
        item.seek(to: point, completionHandler: nil)
    }

    /// مع إيقاف الانتظار التلقائي قد يبقى المشغّل ساكناً بعد تقطّع، فندفعه
    /// دفعة واحدة حين تعود البيانات بدل أن تبقى الصورة مجمّدة.
    private func recoverFromStall() {
        Task { @MainActor [weak self] in
            try? await Task.sleep(nanoseconds: 1_500_000_000)
            guard let self = self, self.isPlaying == false, self.errorText == nil else { return }
            guard self.player.currentItem != nil, self.preloadedID == nil else { return }
            self.player.play()
        }
    }

    private func activateAudioSession() {
        guard !audioSessionReady else { return }
        do {
            try AVAudioSession.sharedInstance().setCategory(.playback, mode: .moviePlayback)
            try AVAudioSession.sharedInstance().setActive(true)
            audioSessionReady = true
        } catch {
            // الصوت قد لا يعمل، لكن الصورة تكمل — لا داعي لإيقاف كل شيء.
            audioSessionReady = false
        }
    }
}

extension PlayerController {
    func externalScreenEnded() {
        presentingOnTV = false
        surfaceGeneration += 1
    }
}

// MARK: - شاشة التلفزيون أثناء دبلجة الشاشة

/// حين يدبلج المستخدم شاشة الآيفون أو الآيباد على التلفزيون (مركز التحكم ←
/// دبلجة الشاشة)، يطلب النظام مشهداً للشاشة الخارجية (Info.plist:
/// UIWindowSceneSessionRoleExternalDisplayNonInteractive). نعطيه القناة وحدها
/// بملء الشاشة بدل صورة الجوال كاملاً، والجوال يعرض «على التلفزيون».
@objc(ExternalDisplaySceneDelegate)
final class ExternalDisplaySceneDelegate: UIResponder, UIWindowSceneDelegate {
    var window: UIWindow?

    func scene(_ scene: UIScene, willConnectTo session: UISceneSession, options connectionOptions: UIScene.ConnectionOptions) {
        guard let windowScene = scene as? UIWindowScene, let controller = PlayerController.shared else { return }
        let window = UIWindow(windowScene: windowScene)
        window.rootViewController = ExternalPlayerViewController(player: controller.player)
        window.isHidden = false
        self.window = window
        controller.presentingOnTV = true
    }

    func sceneDidDisconnect(_ scene: UIScene) {
        window = nil
        PlayerController.shared?.externalScreenEnded()
    }
}

private final class ExternalPlayerViewController: UIViewController {
    private let playerLayer: AVPlayerLayer

    init(player: AVPlayer) {
        playerLayer = AVPlayerLayer(player: player)
        super.init(nibName: nil, bundle: nil)
    }

    required init?(coder: NSCoder) { nil }

    override func viewDidLoad() {
        super.viewDidLoad()
        view.backgroundColor = .black
        playerLayer.videoGravity = .resizeAspect
        view.layer.addSublayer(playerLayer)
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        playerLayer.frame = view.bounds
    }
}

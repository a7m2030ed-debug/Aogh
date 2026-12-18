import AVFoundation
import SwiftUI
import UIKit

/// طبقة عرض الفيديو. نستخدم AVPlayerLayer مباشرة بدل VideoPlayer
/// حتى نتحكّم بالأزرار وبنسبة العرض بأنفسنا.
final class PlayerLayerView: UIView {
    override class var layerClass: AnyClass { AVPlayerLayer.self }

    var fillOverride: Bool? { didSet { applyGravity() } }
    var videoAspect: CGFloat? { didSet { applyGravity() } }
    var onResolve: ((Bool) -> Void)?
    private var reported: Bool?

    override func layoutSubviews() {
        super.layoutSubviews()
        applyGravity()
    }

    /// القرار يُتّخذ هنا لأن الطبقة تعرف مقاسها الفعلي على الشاشة، أياً كان
    /// الجهاز واتجاهه.
    private func applyGravity() {
        let fill = fillOverride
            ?? VideoFit.shouldFill(container: bounds.size, videoAspect: videoAspect ?? 16.0 / 9.0)
        let gravity: AVLayerVideoGravity = fill ? .resizeAspectFill : .resizeAspect
        if playerLayer.videoGravity != gravity { playerLayer.videoGravity = gravity }
        if reported != fill {
            reported = fill
            let callback = onResolve
            // لا نغيّر حالة SwiftUI أثناء تحديث الواجهة نفسه
            DispatchQueue.main.async { callback?(fill) }
        }
    }

    var playerLayer: AVPlayerLayer {
        // نوع الطبقة مضمون من layerClass أعلاه.
        guard let layer = layer as? AVPlayerLayer else { return AVPlayerLayer() }
        return layer
    }
}

/// تدوير الشاشة عند ملء الشاشة، كما تفعل مشغّلات الفيديو المعروفة: البثّ
/// عرضه أكبر من طوله، فإبقاؤه طولياً يهدر نصف الشاشة.
///
/// النظام لا يقبل الطلب إلا إذا كان الاتجاه ضمن ما تدعمه الحزمة — وهي تدعم
/// الطولي والعرضيين في Info.plist. وإن رُفض الطلب تبقى الصورة كما هي.
enum ScreenOrientation {

    static func request(_ orientations: UIInterfaceOrientationMask) {
        let scenes = UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }
        guard let scene = scenes.first(where: { $0.activationState == .foregroundActive })
                ?? scenes.first else { return }

        scene.keyWindow?.rootViewController?.setNeedsUpdateOfSupportedInterfaceOrientations()
        scene.requestGeometryUpdate(.iOS(interfaceOrientations: orientations)) { _ in
            // الرفض ليس خطأً يستحقّ إزعاج المستخدم: تبقى الشاشة كما هي.
        }
    }
}

/// تغطية الشاشة أم الصورة كاملة؟ يُقرَّر من مقاس الشاشة الفعلي ونسبة البثّ
/// نفسه، فيصلح لأي آيفون أو آيباد دون قائمة بالموديلات:
///
/// - الشاشة أعرض من الصورة (الآيفون العرضي 19.5:9 مع بثّ 16:9): نغطّي ما
///   دام المقصوص من أعلى الصورة وأسفلها ٢٤٪ أو أقل.
/// - الشاشة أضيق (الآيباد 4:3): قصّ الجانبين يُخفي أطراف الملعب، فلا نغطّي
///   إلا إذا كان المقصوص ١٢٪ أو أقل.
/// - بثّ قديم 4:3 على جوال طويل يحتاج قصّ ٤٠٪، فيُعرض كاملاً.
///
/// القاعدة نفسها في نسخة أندرويد (VideoFit في Channels.kt).
enum VideoFit {
    static let maxTopBottomCrop: CGFloat = 0.24
    static let maxSideCrop: CGFloat = 0.12

    static func shouldFill(container: CGSize, videoAspect: CGFloat) -> Bool {
        guard container.width > 0, container.height > 0, videoAspect > 0 else { return false }
        let screen = container.width / container.height
        if screen >= videoAspect {
            return 1 - videoAspect / screen <= maxTopBottomCrop
        }
        return 1 - screen / videoAspect <= maxSideCrop
    }
}

struct VideoSurface: UIViewRepresentable {
    let player: AVPlayer
    var fillOverride: Bool?
    var videoAspect: CGFloat?
    var onResolve: (Bool) -> Void

    func makeUIView(context: Context) -> PlayerLayerView {
        let view = PlayerLayerView()
        view.backgroundColor = .black
        view.playerLayer.player = player
        view.onResolve = onResolve
        view.videoAspect = videoAspect
        view.fillOverride = fillOverride
        return view
    }

    func updateUIView(_ uiView: PlayerLayerView, context: Context) {
        if uiView.playerLayer.player !== player {
            uiView.playerLayer.player = player
        }
        uiView.onResolve = onResolve
        if uiView.videoAspect != videoAspect { uiView.videoAspect = videoAspect }
        if uiView.fillOverride != fillOverride { uiView.fillOverride = fillOverride }
    }
}

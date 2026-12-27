import AVFoundation
import SwiftUI
import UIKit

/// طرق عرض الصورة. الزرّ والإصبعان ينتقلان بينها، والتلقائي smart.
enum VideoMode {
    /// الصورة كاملة، وأشرطة سوداء حيث لا تملأ الشاشة.
    case fit
    /// أكبر ما يمكن دون أن يُقصّ من أي حافة أكثر من ٥٪ (انظر VideoFit).
    case smart
    /// تغطية الشاشة كلها ولو قُصّت النتيجة وشعار القناة.
    case cover

    var zoomedIn: VideoMode { self == .fit ? .smart : .cover }
    var zoomedOut: VideoMode { self == .cover ? .smart : .fit }
}

/// التكبير الذكي: يصلح لأي آيفون أو آيباد لأنه يُحسب من مقاس الشاشة الفعلي
/// ونسبة الصورة نفسها، لا من قائمة موديلات.
///
/// القنوات التلفزيونية تضع النتيجة والوقت وشعار القناة داخل ٩٠٪ الوسطى من
/// الصورة (منطقة العناوين الآمنة في معايير البثّ)، فنكبّر الصورة لتملأ الشاشة
/// ما أمكن، لكن لا نقصّ أكثر من ٥٪ من أي حافة.
///
/// القاعدة نفسها في نسخة أندرويد (VideoFit في Channels.kt).
enum VideoFit {
    static let safeCrop: CGFloat = 0.10

    /// مقاس الإطار الذي تُكبَّر الصورة لتغطيه، داخل مساحة العرض.
    static func smartFrame(container: CGSize, videoAspect: CGFloat) -> CGSize {
        let width = container.width, height = container.height
        guard width > 0, height > 0, videoAspect > 0 else { return container }
        let screen = width / height
        if screen >= videoAspect {
            // الشاشة أعرض: القصّ من أعلى الصورة وأسفلها
            if 1 - videoAspect / screen <= safeCrop { return container }
            return CGSize(width: height / (1 - safeCrop) * videoAspect, height: height)
        }
        // الشاشة أضيق: القصّ من الجانبين
        if 1 - screen / videoAspect <= safeCrop { return container }
        return CGSize(width: width, height: width / (1 - safeCrop) / videoAspect)
    }
}

/// طبقة الفيديو نفسها.
private final class VideoLayerView: UIView {
    override class var layerClass: AnyClass { AVPlayerLayer.self }

    var playerLayer: AVPlayerLayer {
        // نوع الطبقة مضمون من layerClass أعلاه.
        guard let layer = layer as? AVPlayerLayer else { return AVPlayerLayer() }
        return layer
    }
}

/// مساحة عرض الفيديو. نستخدم AVPlayerLayer مباشرة بدل VideoPlayer حتى
/// نتحكّم بالأزرار وبنسبة العرض بأنفسنا. الطبقة داخل حاوية تقصّ ما يفيض،
/// فيصير التكبير الذكي تحديداً لإطار الطبقة داخلها.
final class PlayerLayerView: UIView {
    private let videoView = VideoLayerView()

    var mode: VideoMode = .smart { didSet { if mode != oldValue { setNeedsLayout() } } }
    var videoAspect: CGFloat? { didSet { if videoAspect != oldValue { setNeedsLayout() } } }

    var playerLayer: AVPlayerLayer { videoView.playerLayer }

    override init(frame: CGRect) {
        super.init(frame: frame)
        setUp()
    }

    required init?(coder: NSCoder) {
        super.init(coder: coder)
        setUp()
    }

    private func setUp() {
        clipsToBounds = true
        videoView.isUserInteractionEnabled = false
        addSubview(videoView)
    }

    /// القرار هنا لأن الحاوية تعرف مقاسها الفعلي على الشاشة، أياً كان
    /// الجهاز واتجاهه.
    override func layoutSubviews() {
        super.layoutSubviews()
        let size = mode == .smart
            ? VideoFit.smartFrame(container: bounds.size, videoAspect: videoAspect ?? 16.0 / 9.0)
            : bounds.size
        videoView.frame = CGRect(
            x: (bounds.width - size.width) / 2,
            y: (bounds.height - size.height) / 2,
            width: size.width,
            height: size.height
        )
        let gravity: AVLayerVideoGravity = mode == .fit ? .resizeAspect : .resizeAspectFill
        if playerLayer.videoGravity != gravity { playerLayer.videoGravity = gravity }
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

struct VideoSurface: UIViewRepresentable {
    let player: AVPlayer
    var mode: VideoMode
    var videoAspect: CGFloat?
    /// يتغيّر حين تُغلق شاشة التلفزيون: تُربط الطبقة من جديد فتعود الصورة للجوال.
    var generation: Int = 0

    final class Coordinator {
        var generation = 0
    }

    func makeCoordinator() -> Coordinator { Coordinator() }

    func makeUIView(context: Context) -> PlayerLayerView {
        let view = PlayerLayerView()
        view.backgroundColor = .black
        view.playerLayer.player = player
        view.videoAspect = videoAspect
        view.mode = mode
        context.coordinator.generation = generation
        return view
    }

    func updateUIView(_ uiView: PlayerLayerView, context: Context) {
        if context.coordinator.generation != generation {
            context.coordinator.generation = generation
            uiView.playerLayer.player = nil
        }
        if uiView.playerLayer.player !== player {
            uiView.playerLayer.player = player
        }
        uiView.videoAspect = videoAspect
        uiView.mode = mode
    }
}

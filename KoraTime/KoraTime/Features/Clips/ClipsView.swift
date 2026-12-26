import SwiftUI
import WebKit

/// أهداف وملخصات المباريات: مقطع يملأ الشاشة، والسحب للأعلى يجيب اللي بعده،
/// الأحدث أولاً — اليوم ثم أمس ثم قبل أمس.
///
/// التشغيل بمشغّل يوتيوب الرسمي المضمَّن لا بتنزيل الفيديو، فتبقى المقاطع على
/// قنواتها الرسمية. المقطع الظاهر وحده يُنشأ له مشغّل؛ البقية صور مصغّرة.
struct ClipsView: View {

    @Environment(ClipsStore.self) private var store
    @Environment(PlayerController.self) private var channelPlayer

    var body: some View {
        @Bindable var store = store

        ZStack {
            Color.black.ignoresSafeArea()

            if store.isLoading && store.clips.isEmpty {
                ProgressView().tint(.white)
            } else if store.clips.isEmpty {
                KTEmptyState(
                    icon: "play.rectangle.on.rectangle",
                    title: L.s("clips_empty"),
                    message: store.failed ? L.s("clips_error") : nil,
                    actionTitle: L.s("retry"),
                    action: { Task { await store.reload() } }
                )
            } else {
                ScrollView(.vertical) {
                    LazyVStack(spacing: 0) {
                        ForEach(store.clips) { clip in
                            ClipPage(
                                clip: clip,
                                active: clip.id == store.currentID,
                                youtubeOnly: store.youtubeOnly.contains(clip.id),
                                onYoutubeOnly: { store.youtubeOnly.insert(clip.id) }
                            )
                            .containerRelativeFrame([.horizontal, .vertical])
                            .id(clip.id)
                        }
                    }
                    .scrollTargetLayout()
                }
                .scrollTargetBehavior(.paging)
                .scrollPosition(id: $store.currentID)
                .scrollIndicators(.hidden)
                .overlay(alignment: .topLeading) {
                    Button {
                        Task { await store.reload() }
                    } label: {
                        Image(systemName: "arrow.clockwise")
                            .font(.system(size: 17, weight: .semibold))
                            .foregroundStyle(.white)
                            .padding(12)
                    }
                    .accessibilityLabel(L.s("refresh"))
                }
            }
        }
        .task {
            // المقاطع تشغّل صوتها وتحتاج سرعة النت، فالقناة تتوقف ما دام التبويب ظاهراً
            channelPlayer.stopForClips()
            await store.loadIfNeeded()
        }
    }
}

private struct ClipPage: View {
    let clip: Clip
    let active: Bool
    let youtubeOnly: Bool
    let onYoutubeOnly: () -> Void

    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.openURL) private var openURL
    @State private var controller = ClipPlayerController()

    private var showPlayer: Bool { active && !youtubeOnly }

    var body: some View {
        ZStack {
            Color.black

            // المصغّرة تحت المشغّل حتى يبدأ: الطولي يملأ الشاشة، والعرضي يتوسّطها
            RemoteImage(url: clip.thumbnail, contentMode: clip.vertical ? .fill : .fit) { Color.black }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .clipped()

            if showPlayer {
                ClipPlayerView(videoID: clip.id, controller: controller, onUnplayable: onYoutubeOnly)
                    .allowsHitTesting(false)
                if !controller.isPlaying {
                    ProgressView().tint(.white).controlSize(.large)
                }
            }

            // لمسة توقف وتكمل؛ السحب يبقى للقائمة لا للمشغّل
            Color.clear
                .contentShape(Rectangle())
                .onTapGesture { controller.toggle() }

            if showPlayer && controller.isPaused {
                Image(systemName: "play.fill")
                    .font(.system(size: 34))
                    .foregroundStyle(.white)
                    .frame(width: 72, height: 72)
                    .background(Circle().fill(.black.opacity(0.45)))
                    .allowsHitTesting(false)
            }

            // صاحب المقطع منع تشغيله خارج يوتيوب: بدل أن نقفز عنه، نعرضه بزرّ يفتحه هناك
            if youtubeOnly {
                youtubeOnlyCard
            }

            VStack {
                Spacer()
                caption
            }
        }
        .onChange(of: showPlayer) { _, isShown in
            if !isShown { controller.reset() }
        }
        .onChange(of: scenePhase) { _, phase in
            guard showPlayer else { return }
            if phase == .active { controller.play() } else { controller.pause() }
        }
    }

    private var youtubeOnlyCard: some View {
        Button {
            if let url = clip.watchURL { openURL(url) }
        } label: {
            VStack(spacing: 10) {
                Image(systemName: "play.fill")
                    .font(.system(size: 30))
                    .foregroundStyle(.white)
                    .frame(width: 72, height: 72)
                    .background(Circle().fill(Color(red: 1, green: 0, blue: 0.2)))
                Text(L.s("clips_open_youtube"))
                    .font(.system(size: 15, weight: .bold))
                    .foregroundStyle(.white)
                Text(L.s("clips_youtube_only"))
                    .font(.system(size: 12))
                    .foregroundStyle(.white.opacity(0.75))
                    .multilineTextAlignment(.center)
                    .padding(.horizontal, 40)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(.black.opacity(0.55))
        }
        .buttonStyle(.plain)
    }

    private var caption: some View {
        VStack(alignment: .leading, spacing: 0) {
            VStack(alignment: .leading, spacing: 6) {
                HStack(spacing: 8) {
                    // شارة اليوم لمقاطع هذا الأسبوع؛ الأقدم يكفيه تاريخه بعد القناة
                    if let published = clip.published, Date().timeIntervalSince(published) < 6 * 24 * 3600 {
                        Text(KTDate.dayLabel(published))
                            .font(.system(size: 11, weight: .bold))
                            .foregroundStyle(.black)
                            .padding(.horizontal, 8)
                            .padding(.vertical, 2)
                            .background(Capsule().fill(KT.accent))
                    }
                    Text(clip.channel)
                        .font(.system(size: 14, weight: .bold))
                        .lineLimit(1)
                    if let published = clip.published {
                        Text("· " + KTDate.ago(published))
                            .font(.system(size: 12))
                            .foregroundStyle(.white.opacity(0.7))
                    }
                }
                Text(clip.title)
                    .font(.system(size: 13))
                    .lineLimit(3)
                if !youtubeOnly, let url = clip.watchURL {
                    Link(destination: url) {
                        Text(L.s("clips_open_youtube"))
                            .font(.system(size: 12, weight: .semibold))
                            .padding(.horizontal, 12)
                            .padding(.vertical, 6)
                            .background(Capsule().fill(.white.opacity(0.18)))
                    }
                }
            }
            .padding(.horizontal, 16)

            if showPlayer && controller.duration > 0 {
                SeekBar(position: controller.position, duration: controller.duration) { seconds in
                    controller.seek(to: seconds)
                }
            } else {
                Color.clear.frame(height: 14)
            }
        }
        .foregroundStyle(.white)
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.top, 40)
        .background(LinearGradient(colors: [.clear, .black.opacity(0.85)], startPoint: .top, endPoint: .bottom))
    }
}

/// شريط التقدّم أسفل المقطع: لمسة أو سحب أفقي يقدّم ويرجّع — الملخصات دقائق،
/// ومن يبغى هدفاً بعينه لا يلزم ينتظر. اتجاهه من اليسار لليمين حتى بالعربية،
/// مثل شريط يوتيوب.
private struct SeekBar: View {
    let position: Double
    let duration: Double
    let onSeek: (Double) -> Void

    @State private var dragFraction: Double?

    var body: some View {
        GeometryReader { geometry in
            let width = max(geometry.size.width, 1)
            let fraction = dragFraction ?? min(max(position / duration, 0), 1)
            let thickness: CGFloat = dragFraction == nil ? 3 : 5

            ZStack(alignment: .leading) {
                Rectangle().fill(.white.opacity(0.25)).frame(height: thickness)
                Rectangle().fill(KT.accent).frame(width: width * fraction, height: thickness)
            }
            .frame(maxHeight: .infinity)
            .contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: 0)
                    .onChanged { value in
                        dragFraction = min(max(value.location.x / width, 0), 1)
                    }
                    .onEnded { value in
                        let target = min(max(value.location.x / width, 0), 1)
                        dragFraction = nil
                        onSeek(target * duration)
                    }
            )
        }
        .frame(height: 28)
        .environment(\.layoutDirection, .leftToRight)
    }
}

/// حالة المشغّل وأوامره، يتشاركها العرض وصفحة الويب.
@MainActor
@Observable
final class ClipPlayerController {
    var isPlaying = false
    var isPaused = false
    var position: Double = 0
    var duration: Double = 0
    weak var webView: WKWebView?

    func play() { webView?.evaluateJavaScript("player && player.playVideo && player.playVideo()") }
    func pause() { webView?.evaluateJavaScript("player && player.pauseVideo && player.pauseVideo()") }
    func toggle() { webView?.evaluateJavaScript("toggle()") }

    func seek(to seconds: Double) {
        position = seconds
        webView?.evaluateJavaScript("player && player.seekTo && player.seekTo(\(seconds), true)")
    }

    func reset() {
        isPlaying = false
        isPaused = false
        position = 0
        duration = 0
    }
}

/// مشغّل يوتيوب الرسمي داخل WKWebView عبر واجهة iframe.
///
/// الصفحة تُحمَّل بعنوان أساس https://com.koratime ويُرسل نفسه لليوتيوب كـ origin:
/// يوتيوب صار يرفض التضمين بلا مصدر معروف (خطأ ١٥٢/١٥٣).
private struct ClipPlayerView: UIViewRepresentable {
    let videoID: String
    let controller: ClipPlayerController
    let onUnplayable: () -> Void

    static let origin = "https://com.koratime"

    func makeCoordinator() -> Coordinator {
        Coordinator(controller: controller, onUnplayable: onUnplayable)
    }

    func makeUIView(context: Context) -> WKWebView {
        let configuration = WKWebViewConfiguration()
        configuration.allowsInlineMediaPlayback = true
        configuration.mediaTypesRequiringUserActionForPlayback = []
        // معالج الرسائل يمسك المنسّق بإشارة ضعيفة، وإلا بقيت الصفحة في الذاكرة
        configuration.userContentController.add(WeakMessageHandler(context.coordinator), name: "KT")

        let webView = WKWebView(frame: .zero, configuration: configuration)
        // خلفية معتمة: الشفافة تُثقل رسم الفيديو
        webView.isOpaque = true
        webView.backgroundColor = .black
        webView.scrollView.backgroundColor = .black
        webView.scrollView.isScrollEnabled = false
        controller.webView = webView
        webView.loadHTMLString(Self.html(videoID), baseURL: URL(string: Self.origin))
        return webView
    }

    func updateUIView(_ webView: WKWebView, context: Context) {
        context.coordinator.onUnplayable = onUnplayable
    }

    static func dismantleUIView(_ webView: WKWebView, coordinator: Coordinator) {
        webView.stopLoading()
        webView.configuration.userContentController.removeScriptMessageHandler(forName: "KT")
        webView.loadHTMLString("", baseURL: nil)
    }

    final class Coordinator: NSObject, WKScriptMessageHandler {
        let controller: ClipPlayerController
        var onUnplayable: () -> Void

        init(controller: ClipPlayerController, onUnplayable: @escaping () -> Void) {
            self.controller = controller
            self.onUnplayable = onUnplayable
        }

        func userContentController(_ userContentController: WKUserContentController,
                                   didReceive message: WKScriptMessage) {
            guard let body = message.body as? [String: Any],
                  let kind = body["kind"] as? String else { return }
            let value = (body["value"] as? NSNumber)?.doubleValue ?? 0
            let total = (body["total"] as? NSNumber)?.doubleValue ?? 0
            Task { @MainActor in
                switch kind {
                case "state":
                    if value == 1 { self.controller.isPlaying = true; self.controller.isPaused = false }
                    if value == 2 { self.controller.isPaused = true }
                case "progress":
                    self.controller.position = value
                    self.controller.duration = total
                case "error":
                    // ٢ معرّف خاطئ، ١٠٠ محذوف، ١٠١/١٥٠ التضمين ممنوع
                    self.onUnplayable()
                default:
                    break
                }
            }
        }
    }

    private final class WeakMessageHandler: NSObject, WKScriptMessageHandler {
        weak var target: WKScriptMessageHandler?
        init(_ target: WKScriptMessageHandler) { self.target = target }
        func userContentController(_ controller: WKUserContentController, didReceive message: WKScriptMessage) {
            target?.userContentController(controller, didReceive: message)
        }
    }

    static func html(_ id: String) -> String {
        """
        <!DOCTYPE html>
        <html><head>
        <meta name="viewport" content="width=device-width, initial-scale=1, user-scalable=no">
        <style>
          html, body { margin: 0; padding: 0; background: #000; height: 100%; overflow: hidden; }
          #player { position: absolute; top: 0; left: 0; width: 100%; height: 100%; }
        </style>
        </head><body>
        <div id="player"></div>
        <script src="https://www.youtube.com/iframe_api"></script>
        <script>
          function post(kind, value, total) {
            window.webkit.messageHandlers.KT.postMessage({kind: kind, value: value, total: total || 0});
          }
          var player;
          function onYouTubeIframeAPIReady() {
            player = new YT.Player('player', {
              width: '100%', height: '100%', videoId: '\(id)',
              playerVars: {
                autoplay: 1, playsinline: 1, controls: 0, rel: 0, fs: 0,
                iv_load_policy: 3, disablekb: 1, loop: 1, playlist: '\(id)',
                origin: '\(origin)'
              },
              events: {
                onReady: function (e) {
                  e.target.playVideo();
                  setInterval(function () {
                    if (player.getDuration) post('progress', player.getCurrentTime() || 0, player.getDuration() || 0);
                  }, 500);
                },
                onStateChange: function (e) { post('state', e.data); },
                onError: function (e) { post('error', e.data); }
              }
            });
          }
          function toggle() {
            if (!player || !player.getPlayerState) return;
            if (player.getPlayerState() === 1) player.pauseVideo(); else player.playVideo();
          }
        </script>
        </body></html>
        """
    }
}

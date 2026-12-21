import SwiftUI
import WebKit

/// مقاطع الكورة القصيرة: مقطع يملأ الشاشة، والسحب للأعلى يجيب اللي بعده.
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
                                onUnplayable: { skip(after: clip) }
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
            // المقاطع تشغّل صوتها، فصوت القناة يسكت ما دام التبويب ظاهراً
            if channelPlayer.isPlaying { channelPlayer.togglePlayPause() }
            await store.loadIfNeeded()
        }
    }

    /// مقطع منع صاحبه تضمينه أو حُذف: ننتقل للّي بعده.
    private func skip(after clip: Clip) {
        guard store.currentID == clip.id,
              let index = store.clips.firstIndex(of: clip),
              index + 1 < store.clips.count else { return }
        withAnimation { store.currentID = store.clips[index + 1].id }
    }
}

private struct ClipPage: View {
    let clip: Clip
    let active: Bool
    let onUnplayable: () -> Void

    @Environment(\.scenePhase) private var scenePhase
    @State private var controller = ClipPlayerController()

    var body: some View {
        ZStack {
            Color.black

            // المصغّرة تبقى تحت المشغّل حتى يبدأ
            RemoteImage(url: clip.thumbnail, contentMode: .fill) { Color.black }
                .clipped()

            if active {
                ClipPlayerView(videoID: clip.id, controller: controller, onUnplayable: onUnplayable)
                    .allowsHitTesting(false)
                if !controller.isPlaying && !controller.isPaused {
                    ProgressView().tint(.white).controlSize(.large)
                }
            }

            // لمسة توقف وتكمل؛ السحب يبقى للقائمة لا للمشغّل
            Color.clear
                .contentShape(Rectangle())
                .onTapGesture { controller.toggle() }

            if active && controller.isPaused {
                Image(systemName: "play.fill")
                    .font(.system(size: 34))
                    .foregroundStyle(.white)
                    .frame(width: 72, height: 72)
                    .background(Circle().fill(.black.opacity(0.45)))
                    .allowsHitTesting(false)
            }

            VStack {
                Spacer()
                caption
            }
        }
        .onChange(of: active) { _, isActive in
            if !isActive { controller.reset() }
        }
        .onChange(of: scenePhase) { _, phase in
            guard active else { return }
            if phase == .active { controller.play() } else { controller.pause() }
        }
    }

    private var caption: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 6) {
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
            if let url = clip.watchURL {
                Link(destination: url) {
                    Text(L.s("clips_open_youtube"))
                        .font(.system(size: 12, weight: .semibold))
                        .padding(.horizontal, 12)
                        .padding(.vertical, 6)
                        .background(Capsule().fill(.white.opacity(0.18)))
                }
            }
        }
        .foregroundStyle(.white)
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 16)
        .padding(.top, 40)
        .padding(.bottom, 14)
        .background(LinearGradient(colors: [.clear, .black.opacity(0.8)], startPoint: .top, endPoint: .bottom))
    }
}

/// حالة المشغّل وأوامره، يتشاركها العرض وصفحة الويب.
@MainActor
@Observable
final class ClipPlayerController {
    var isPlaying = false
    var isPaused = false
    weak var webView: WKWebView?

    func play() { webView?.evaluateJavaScript("player && player.playVideo()") }
    func pause() { webView?.evaluateJavaScript("player && player.pauseVideo()") }
    func toggle() { webView?.evaluateJavaScript("toggle()") }

    func reset() {
        isPlaying = false
        isPaused = false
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
        webView.isOpaque = false
        webView.backgroundColor = .clear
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
            let value = body["value"] as? Int ?? 0
            Task { @MainActor in
                switch kind {
                case "state":
                    if value == 1 { self.controller.isPlaying = true; self.controller.isPaused = false }
                    if value == 2 { self.controller.isPaused = true }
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
          html, body { margin: 0; padding: 0; background: transparent; height: 100%; overflow: hidden; }
          #player { position: absolute; top: 0; left: 0; width: 100%; height: 100%; }
        </style>
        </head><body>
        <div id="player"></div>
        <script src="https://www.youtube.com/iframe_api"></script>
        <script>
          function post(kind, value) { window.webkit.messageHandlers.KT.postMessage({kind: kind, value: value}); }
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
                onReady: function (e) { e.target.playVideo(); },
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

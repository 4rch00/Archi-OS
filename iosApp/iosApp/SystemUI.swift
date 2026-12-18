import Combine
import UIKit
import ComposeApp

@MainActor
final class SystemUI: ObservableObject {
    static let shared = SystemUI()

    private(set) weak var activePlayer: UIViewController?
    @Published private(set) var isPlayerImmersive = false
    /// In-screen OneTube fullscreen hides the native tab bar and system overlays until it exits.
    @Published private(set) var isPageFullscreen = false
    @Published private(set) var pictureInPictureMessage: String?
    private var localizedPictureInPictureMessage: String?
    private var pageFullscreenObservers: [NSObjectProtocol] = []

    private init() {
        let center = NotificationCenter.default
        pageFullscreenObservers.append(
            center.addObserver(
                forName: Notification.Name("NuvioPageFullscreenOn"),
                object: nil,
                queue: .main
            ) { [weak self] _ in
                Task { @MainActor in
                    self?.isPageFullscreen = true
                }
            }
        )
        pageFullscreenObservers.append(
            center.addObserver(
                forName: Notification.Name("NuvioPageFullscreenOff"),
                object: nil,
                queue: .main
            ) { [weak self] _ in
                Task { @MainActor in
                    self?.isPageFullscreen = false
                }
            }
        )
    }

    func playerDidBecomeVisible(_ player: UIViewController) {
        guard activePlayer !== player else { return }
        activePlayer = player
        localizedPictureInPictureMessage = LocalizedUiTextKt.localizedPlayerPictureInPicture()
        pictureInPictureMessage = nil
        isPlayerImmersive = true
        refresh()
    }

    func playerDidBecomeHidden(_ player: UIViewController) {
        guard activePlayer === player || activePlayer == nil else { return }
        activePlayer = nil
        localizedPictureInPictureMessage = nil
        isPlayerImmersive = false
        pictureInPictureMessage = nil
        refresh()
    }

    func setPictureInPicturePlaceholder(_ player: UIViewController, visible: Bool) {
        guard activePlayer === player else { return }
        pictureInPictureMessage = visible ? localizedPictureInPictureMessage : nil
    }

    private func refresh() {
        for scene in UIApplication.shared.connectedScenes {
            guard let windowScene = scene as? UIWindowScene else { continue }
            for window in windowScene.windows {
                guard let root = window.rootViewController else { continue }
                markNeedsUpdate(root)
            }
        }
    }

    private func markNeedsUpdate(_ controller: UIViewController) {
        controller.setNeedsUpdateOfHomeIndicatorAutoHidden()
        controller.setNeedsUpdateOfScreenEdgesDeferringSystemGestures()
        controller.setNeedsStatusBarAppearanceUpdate()

        for child in controller.children {
            markNeedsUpdate(child)
        }
        if let presented = controller.presentedViewController {
            markNeedsUpdate(presented)
        }
    }
}

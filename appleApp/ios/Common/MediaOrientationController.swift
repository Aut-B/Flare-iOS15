import UIKit

@MainActor
enum MediaOrientationController {
    static var isLandscape: Bool {
        guard let scene = activeWindowScene else { return false }
        if #available(iOS 16.0, *) {
            return scene.effectiveGeometry.interfaceOrientation.isLandscape
        } else {
            return scene.interfaceOrientation.isLandscape
        }
    }

    static func setLandscape(_ enabled: Bool, onError: (@MainActor () -> Void)? = nil) {
        guard let scene = activeWindowScene else {
            onError?()
            return
        }

        let orientations: UIInterfaceOrientationMask = enabled ? .landscapeRight : .portrait
        if #available(iOS 16.0, *) {
            scene.mediaKeyWindow?.rootViewController?.setNeedsUpdateOfSupportedInterfaceOrientations()
            scene.requestGeometryUpdate(.iOS(interfaceOrientations: orientations)) { error in
                print("Media orientation request failed: \(error)")
                guard let onError else { return }
                Task { @MainActor in
                    onError()
                }
            }
        } else {
            // iOS 15 回退：requestGeometryUpdate 是 iOS 16 API。走 UIDevice 的方向 KVC
            // + attemptRotationToDeviceOrientation，效果等价。
            let deviceOrientation: UIInterfaceOrientation = enabled ? .landscapeRight : .portrait
            UIDevice.current.setValue(deviceOrientation.rawValue, forKey: "orientation")
            UIViewController.attemptRotationToDeviceOrientation()
        }
    }

    static func whenRotationCompletes(_ completion: @escaping @MainActor () -> Void) {
        guard let coordinator = activeWindowScene?.mediaKeyWindow?.rootViewController?.transitionCoordinator else {
            completion()
            return
        }
        coordinator.animate(alongsideTransition: nil) { _ in
            Task { @MainActor in
                completion()
            }
        }
    }

    private static var activeWindowScene: UIWindowScene? {
        UIApplication.shared.connectedScenes
            .compactMap { $0 as? UIWindowScene }
            .first { $0.activationState == .foregroundActive }
    }
}

private extension UIWindowScene {
    var mediaKeyWindow: UIWindow? {
        windows.first { $0.isKeyWindow }
    }
}

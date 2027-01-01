import SwiftUI
import SwiftUIIntrospect
import UIKit

@MainActor
final class TabBarTapTarget: NSObject, UIGestureRecognizerDelegate {
    private var onTap: (() -> Void)?
    private var onDoubleTap: () -> Void = {}
    private weak var tappedItem: UIView?
    private weak var doubleTappedItem: UIView?
    private(set) lazy var doubleTap = makeRecognizer(taps: 2, action: #selector(handleDoubleTap))
    private(set) lazy var singleTap: UITapGestureRecognizer = {
        let recognizer = makeRecognizer(taps: 1, action: #selector(handleTap))
        recognizer.require(toFail: doubleTap)
        return recognizer
    }()

    private func makeRecognizer(taps: Int, action: Selector) -> UITapGestureRecognizer {
        let recognizer = UITapGestureRecognizer(target: self, action: action)
        recognizer.numberOfTapsRequired = taps
        recognizer.cancelsTouchesInView = false
        recognizer.delaysTouchesEnded = false
        recognizer.delegate = self
        return recognizer
    }

    func install(on tabBar: UITabBar, onTap: (() -> Void)?, onDoubleTap: @escaping () -> Void) {
        self.onTap = onTap
        self.onDoubleTap = onDoubleTap
        if doubleTap.view !== tabBar { tabBar.addGestureRecognizer(doubleTap) }
        if onTap != nil, singleTap.view !== tabBar { tabBar.addGestureRecognizer(singleTap) }
    }

    @objc func handleTap() {
        guard isSelected(tappedItem, on: singleTap) else { return }
        onTap?()
    }

    @objc func handleDoubleTap() {
        DispatchQueue.main.async { [weak self, weak item = doubleTappedItem] in
            guard let self, onTap == nil || isSelected(item, on: doubleTap) else { return }
            onDoubleTap()
        }
    }

    private func isSelected(_ item: UIView?, on recognizer: UITapGestureRecognizer) -> Bool {
        guard let item,
              let tabBar = recognizer.view as? UITabBar,
              item.isDescendant(of: tabBar) else {
            return false
        }
        return selectedTabButton(in: tabBar) === item
    }

    private func selectedTabButton(in tabBar: UITabBar) -> UIControl? {
        guard let items = tabBar.items,
              let selectedItem = tabBar.selectedItem,
              let selectedIndex = items.firstIndex(where: { $0 === selectedItem }) else {
            return nil
        }
        let buttons = tabBar.subviews.compactMap { view -> UIControl? in
            guard let control = view as? UIControl,
                  !control.isHidden,
                  control.alpha > 0,
                  !control.frame.isEmpty else {
                return nil
            }
            return control
        }
        guard buttons.count == items.count else { return nil }
        let isRTL = tabBar.effectiveUserInterfaceLayoutDirection == .rightToLeft
        let ordered = buttons.sorted { lhs, rhs in
            isRTL ? lhs.frame.minX > rhs.frame.minX : lhs.frame.minX < rhs.frame.minX
        }
        return ordered[selectedIndex]
    }

    private func hitButton(for hitView: UIView?, in tabBar: UITabBar) -> UIControl? {
        var current = hitView
        while let view = current, view !== tabBar {
            if let control = view as? UIControl, control.superview === tabBar {
                return control
            }
            current = view.superview
        }
        return nil
    }

    func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer, shouldReceive touch: UITouch) -> Bool {
        guard onTap != nil else { return true }
        guard let tabBar = gestureRecognizer.view as? UITabBar,
              let selectedButton = selectedTabButton(in: tabBar),
              hitButton(for: touch.view, in: tabBar) === selectedButton else {
            return false
        }
        if gestureRecognizer === singleTap {
            tappedItem = selectedButton
        } else {
            doubleTappedItem = selectedButton
        }
        return true
    }

    func gestureRecognizer(
        _ gestureRecognizer: UIGestureRecognizer,
        shouldRecognizeSimultaneouslyWith otherGestureRecognizer: UIGestureRecognizer
    ) -> Bool {
        true
    }
}

struct TabBarTapModifier: ViewModifier {
    @State private var target = TabBarTapTarget()
    var onTap: (() -> Void)? = nil
    let onDoubleTap: () -> Void

    func body(content: Content) -> some View {
        content.introspect(.tabView, on: .iOS(.v17, .v18, .v26, .v27)) { tabBarController in
            target.install(on: tabBarController.tabBar, onTap: onTap, onDoubleTap: onDoubleTap)
        }
    }
}

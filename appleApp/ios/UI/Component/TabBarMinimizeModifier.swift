import SwiftUI
import SwiftUIBackports
import SwiftUIIntrospect
import UIKit

struct TabBarMinimizeModifier: ViewModifier {
    let minimizesOnScroll: Bool
    @State private var tabController = WeakTabController()

    func body(content: Content) -> some View {
        content
            .backport
            .tabBarMinimizeBehavior(minimizesOnScroll ? .onScrollDown : .never)
            .introspect(.tabView, on: .iOS(.v26, .v27)) { controller in
                tabController.value = controller
                if #available(iOS 26.0, *) {
                    Self.apply(minimizesOnScroll: minimizesOnScroll, to: controller)
                }
            }
            .onChange(of: minimizesOnScroll) { _, newValue in
                guard #available(iOS 26.0, *), let controller = tabController.value else { return }
                Self.apply(minimizesOnScroll: newValue, to: controller)
            }
    }

    @available(iOS 26.0, *)
    static func apply(minimizesOnScroll: Bool, to controller: UITabBarController) {
        let behavior: UITabBarController.MinimizeBehavior = minimizesOnScroll ? .onScrollDown : .never
        if controller.tabBarMinimizeBehavior != behavior {
            controller.tabBarMinimizeBehavior = behavior
        }
    }

    private final class WeakTabController {
        weak var value: UITabBarController?
    }
}

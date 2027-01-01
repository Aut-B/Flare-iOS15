import KotlinSharedUI
import SwiftUI

public struct ScrollMinimizingNavigationBar: ViewModifier {
    @Environment(\.globalAppearance) private var globalAppearance

    public init() {}

    @ViewBuilder
    public func body(content: Content) -> some View {
        #if os(iOS)
        if #available(iOS 27.0, *) {
            content.toolbarMinimizationBehavior(
                globalAppearance.bottomBarBehavior.minimizesBarsOnScroll ? .onScrollDown : .never,
                for: .navigationBar
            )
        } else {
            content
        }
        #else
        content
        #endif
    }
}

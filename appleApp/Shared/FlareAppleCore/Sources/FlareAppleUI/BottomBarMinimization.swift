import KotlinSharedUI

public extension BottomBarBehavior {
    nonisolated var minimizesBarsOnScroll: Bool {
        self != .alwaysShow
    }

    nonisolated static func forMinimizeOnScroll(_ enabled: Bool) -> BottomBarBehavior {
        enabled ? .minimizeOnScroll : .alwaysShow
    }
}

public enum BottomBarMinimizationCopy {
    public nonisolated static func descriptionKey(supportsNavigationBarMinimization: Bool) -> String {
        supportsNavigationBarMinimization
            ? "appearance_minimize_tab_bar_on_scroll_description_ios27"
            : "appearance_minimize_tab_bar_on_scroll_description"
    }
}

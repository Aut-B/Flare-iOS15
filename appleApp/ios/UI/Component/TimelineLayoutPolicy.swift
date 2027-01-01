import SwiftUI
#if canImport(FlareAppleUI)
import FlareAppleUI
#endif

extension EnvironmentValues {
    // Flare's font adjustment can shift the first accessibility size down to XXXL.
    @Entry var systemUsesAccessibilityText = false

    var splitColumnPolicy: TimelineColumnPolicy {
        systemUsesAccessibilityText || dynamicTypeSize.isAccessibilitySize ? .single : .adaptive
    }
}

nonisolated enum TimelineColumnPolicy {
    case adaptive
    case single

    func allowsUnfoldedSplit(isRegularWidth: Bool) -> Bool {
        isRegularWidth && self == .adaptive
    }

    func columnCount(for width: CGFloat) -> Int {
        guard case .adaptive = self, width.isFinite else { return 1 }
        let available = max(width - 32, 0)
        return max(Int((available + 8) / (320 + 8)), 1)
    }
}

nonisolated struct ProfileLayoutPolicy: Equatable {
    let mode: AdaptiveSplitMode
    let usesCard: Bool
    let profileWidth: CGFloat
    let columnSpacing: CGFloat
    let showsInlinePaneTabs: Bool
    let showsToolbarInlineTabs: Bool

    init(
        size: CGSize,
        isRegularWidth: Bool = true,
        columnPolicy: TimelineColumnPolicy = .adaptive,
        division: CGRect? = nil,
        layoutDirection: LayoutDirection = .leftToRight
    ) {
        let policy = AdaptiveSplitLayoutPolicy(
            size: size,
            division: division,
            isUnfoldedSplitEligible: columnPolicy.allowsUnfoldedSplit(isRegularWidth: isRegularWidth),
            primaryWidthStrategy: .profileDefault,
            unfoldedSpacing: 8,
            layoutDirection: layoutDirection,
            skipVerticalFoldForUnfoldedRemainingWidth: { remainingWidth in
                columnPolicy.columnCount(for: remainingWidth) > 1
            }
        )
        self.mode = policy.mode
        switch policy.mode {
        case let .horizontalSplit(primaryWidth, spacing, isFoldDriven):
            self.usesCard = !isFoldDriven && columnPolicy.columnCount(for: size.width - primaryWidth - spacing) > 1
            self.profileWidth = primaryWidth
            self.columnSpacing = spacing
            self.showsInlinePaneTabs = !isRegularWidth
            self.showsToolbarInlineTabs = isRegularWidth
        case .verticalSplit:
            self.usesCard = false
            self.profileWidth = 400
            self.columnSpacing = 8
            self.showsInlinePaneTabs = true
            self.showsToolbarInlineTabs = false
        case .compact:
            self.usesCard = false
            self.profileWidth = 400
            self.columnSpacing = 8
            self.showsInlinePaneTabs = false
            self.showsToolbarInlineTabs = false
        }
    }

    init(width: CGFloat, division: CGRect? = nil, layoutDirection: LayoutDirection = .leftToRight) {
        self.init(
            size: CGSize(width: width, height: 800),
            isRegularWidth: true,
            division: division,
            layoutDirection: layoutDirection
        )
    }
}

nonisolated struct StatusDetailPanePolicy: Equatable {
    let compactUsesHeaderState: Bool
    let hidesCompactList: Bool
    let hidesSplitSecondaryList: Bool

    init(
        hasHeader: Bool,
        isListEmpty: Bool,
        tabsEmpty: Bool,
        isFilteredEmpty: Bool,
        isCurrentError: Bool
    ) {
        let hidesForEmpty = hasHeader && isListEmpty && (tabsEmpty || isFilteredEmpty)
        self.compactUsesHeaderState = false
        self.hidesCompactList = hidesForEmpty
        self.hidesSplitSecondaryList = hidesForEmpty || (!hasHeader && isCurrentError)
    }
}

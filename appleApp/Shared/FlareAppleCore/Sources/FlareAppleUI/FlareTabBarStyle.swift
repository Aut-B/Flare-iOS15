import KotlinSharedUI
import SwiftUI

/// Tab chrome shared by post detail and profile tab rows.
///
/// Plain timelines keep the classic underline indicator with a divider. Card and
/// gallery timelines use a capsule "pill" behind the selected tab so the row reads
/// like the cards around it.
public enum FlareTabBarStyle: Hashable, Sendable {
    case underline
    case pill

    public init(timelineDisplayMode: TimelineDisplayMode) {
        self = timelineDisplayMode == .plain ? .underline : .pill
    }

    /// Plain rows separate themselves from the list with a hairline; pills float.
    public var showsDivider: Bool {
        self == .underline
    }
}

public enum FlarePillTabMetrics {
    /// Inner padding around a pill label.
    public static let labelHorizontalPadding: CGFloat = 14
    public static let labelVerticalPadding: CGFloat = 8
    /// Space between neighbouring pills.
    public static let spacing: CGFloat = 4
    /// Leading/trailing inset so the first pill lines up with card content.
    public static let edgeInset = TimelineHorizontalInsets.card + spacing
    /// Vertical breathing room above and below the pill row.
    public static let rowVerticalPadding: CGFloat = 8
    /// Space between a tab row and its neighboring card in the compact layout.
    public static let cardSpacing: CGFloat = 8
}

/// Selected-tab capsule. Uses the system fill hierarchy so it adapts to light,
/// dark, increased contrast and vibrancy like native segmented selections.
public struct FlarePillTabIndicator: View {
    private let isPlaceholder: Bool

    public init(isPlaceholder: Bool = false) {
        self.isPlaceholder = isPlaceholder
    }

    public var body: some View {
        if isPlaceholder {
            Capsule(style: .continuous)
                .fill(.placeholder)
        } else {
            Capsule(style: .continuous)
                .fill(.fill.secondary)
        }
    }
}

public extension View {
    /// Pads a tab label so its bounds match the pill indicator drawn behind it.
    func flarePillTabLabel() -> some View {
        padding(.horizontal, FlarePillTabMetrics.labelHorizontalPadding)
            .padding(.vertical, FlarePillTabMetrics.labelVerticalPadding)
            .contentShape(Capsule(style: .continuous))
    }

    /// Includes the vertical row padding in the iOS button's hit area.
    func flarePillTabRowItem() -> some View {
        let paddedLabel = padding(.vertical, FlarePillTabMetrics.rowVerticalPadding)
        #if os(iOS)
        return paddedLabel.frame(minWidth: 44, minHeight: 44).contentShape(Rectangle())
        #else
        return paddedLabel
        #endif
    }
}

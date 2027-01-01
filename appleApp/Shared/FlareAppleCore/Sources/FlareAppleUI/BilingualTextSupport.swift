import SwiftUI

public enum BilingualStyleMetrics {
    public static let spacing: CGFloat = 6
    public static let dividerWidth: CGFloat = 24
    public static let dividerHeight: CGFloat = 1
    public static let dividerOpacity: Double = 0.28
}

public struct BilingualDividerView: View {
    public init() {}

    public var body: some View {
        Capsule()
            .fill(Color.secondary.opacity(BilingualStyleMetrics.dividerOpacity))
            .frame(width: BilingualStyleMetrics.dividerWidth, height: BilingualStyleMetrics.dividerHeight)
            .accessibilityHidden(true)
    }
}

public extension View {
    func bilingualOriginalStyle(font: Font = .callout) -> some View {
        self
            .font(font)
            .flareSecondaryText()
    }
}

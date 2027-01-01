import SwiftUI
#if os(iOS)
import UIKit
#endif

public enum FlareDynamicType {
    public static let orderedSizes: [DynamicTypeSize] = [
        .xSmall,
        .small,
        .medium,
        .large,
        .xLarge,
        .xxLarge,
        .xxxLarge,
        .accessibility1,
        .accessibility2,
        .accessibility3,
        .accessibility4,
        .accessibility5,
    ]

    /// Flare's default Dynamic Type baseline (matches 1.8.0's `.medium` at iOS default `.large`).
    public static let defaultDynamicTypeSize: DynamicTypeSize = .medium
    public static let defaultBodyPointSize: CGFloat = 16
    /// Shifts system Dynamic Type by one step so system `.large` + `fontSizeDiff == 0` resolves to `.medium`.
    public static let baselineOffset: Int = -1

    /// Shifts an unadjusted system Dynamic Type size by `fontSizeDiff` relative to Flare's `.medium` baseline.
    public static func adjusted(_ base: DynamicTypeSize, fontSizeDiff: Float) -> DynamicTypeSize {
        guard let baseIndex = orderedSizes.firstIndex(of: base) else {
            return base
        }
        let offset = Int(fontSizeDiff.rounded()) + baselineOffset
        let targetIndex = min(max(baseIndex + offset, 0), orderedSizes.count - 1)
        return orderedSizes[targetIndex]
    }

    public static func bodyPointSize(for dynamicTypeSize: DynamicTypeSize) -> CGFloat {
        #if os(iOS)
        return UIFont.preferredFont(
            forTextStyle: .body,
            compatibleWith: UITraitCollection(preferredContentSizeCategory: contentSizeCategory(for: dynamicTypeSize))
        ).pointSize
        #else
        switch dynamicTypeSize {
        case .xSmall: return 14
        case .small: return 15
        case .medium: return 16
        case .large: return 17
        case .xLarge: return 19
        case .xxLarge: return 21
        case .xxxLarge: return 23
        case .accessibility1: return 28
        case .accessibility2: return 33
        case .accessibility3: return 40
        case .accessibility4: return 47
        case .accessibility5: return 53
        @unknown default: return defaultBodyPointSize
        }
        #endif
    }

    public static func fontScale(for dynamicTypeSize: DynamicTypeSize) -> CGFloat {
        #if os(iOS)
        return fontScale(for: contentSizeCategory(for: dynamicTypeSize))
        #else
        return bodyPointSize(for: dynamicTypeSize) / defaultBodyPointSize
        #endif
    }
}

#if os(iOS)
public extension FlareDynamicType {
    static let orderedContentSizeCategories: [UIContentSizeCategory] = [
        .extraSmall,
        .small,
        .medium,
        .large,
        .extraLarge,
        .extraExtraLarge,
        .extraExtraExtraLarge,
        .accessibilityMedium,
        .accessibilityLarge,
        .accessibilityExtraLarge,
        .accessibilityExtraExtraLarge,
        .accessibilityExtraExtraExtraLarge,
    ]

    static let defaultContentSizeCategory: UIContentSizeCategory = .medium

    static func normalized(_ category: UIContentSizeCategory) -> UIContentSizeCategory {
        orderedContentSizeCategories.contains(category) ? category : defaultContentSizeCategory
    }

    static func contentSizeCategory(for dynamicTypeSize: DynamicTypeSize) -> UIContentSizeCategory {
        switch dynamicTypeSize {
        case .xSmall: return .extraSmall
        case .small: return .small
        case .medium: return .medium
        case .large: return .large
        case .xLarge: return .extraLarge
        case .xxLarge: return .extraExtraLarge
        case .xxxLarge: return .extraExtraExtraLarge
        case .accessibility1: return .accessibilityMedium
        case .accessibility2: return .accessibilityLarge
        case .accessibility3: return .accessibilityExtraLarge
        case .accessibility4: return .accessibilityExtraExtraLarge
        case .accessibility5: return .accessibilityExtraExtraExtraLarge
        @unknown default: return defaultContentSizeCategory
        }
    }

    static func dynamicTypeSize(for category: UIContentSizeCategory) -> DynamicTypeSize {
        switch category {
        case .extraSmall: return .xSmall
        case .small: return .small
        case .medium: return .medium
        case .large: return .large
        case .extraLarge: return .xLarge
        case .extraExtraLarge: return .xxLarge
        case .extraExtraExtraLarge: return .xxxLarge
        case .accessibilityMedium: return .accessibility1
        case .accessibilityLarge: return .accessibility2
        case .accessibilityExtraLarge: return .accessibility3
        case .accessibilityExtraExtraLarge: return .accessibility4
        case .accessibilityExtraExtraExtraLarge: return .accessibility5
        default: return defaultDynamicTypeSize
        }
    }

    /// Shifts an unadjusted system `UIContentSizeCategory` (`.unspecified` treated as system `.large`)
    /// by `fontSizeDiff` relative to Flare's `.medium` baseline.
    static func adjusted(_ base: UIContentSizeCategory, fontSizeDiff: Float) -> UIContentSizeCategory {
        guard let baseIndex = orderedContentSizeCategories.firstIndex(of: base)
            ?? orderedContentSizeCategories.firstIndex(of: .large) else {
            return defaultContentSizeCategory
        }
        let offset = Int(fontSizeDiff.rounded()) + baselineOffset
        let targetIndex = min(max(baseIndex + offset, 0), orderedContentSizeCategories.count - 1)
        return orderedContentSizeCategories[targetIndex]
    }

    static func fontScale(for category: UIContentSizeCategory) -> CGFloat {
        let baseline = UIFont.preferredFont(
            forTextStyle: .body,
            compatibleWith: UITraitCollection(preferredContentSizeCategory: defaultContentSizeCategory)
        ).pointSize
        guard baseline > 0 else { return 1 }
        let current = UIFont.preferredFont(
            forTextStyle: .body,
            compatibleWith: UITraitCollection(preferredContentSizeCategory: normalized(category))
        ).pointSize
        return current / baseline
    }
}
#endif

public enum AvatarScaleRole: CaseIterable, Sendable {
    /// Primary timeline / post avatar (48pt base, clamped to 40...48pt).
    case post
    /// Standard user list / row avatar (44pt base, clamped to 36...44pt).
    case standard
    /// Direct message bubble avatar on iOS (40pt base, clamped to 34...40pt).
    case dmMessage
    /// Inline medium avatar for gallery tiles and manga author rows (24pt base, clamped to 20...24pt).
    case inlineMedium
    /// Inline small avatar for quotes and reply previews (20pt base, clamped to 16...20pt).
    case inline

    public var baseSize: CGFloat {
        switch self {
        case .post: return 48
        case .standard: return 44
        case .dmMessage: return 40
        case .inlineMedium: return 24
        case .inline: return 20
        }
    }

    public var damping: CGFloat {
        switch self {
        case .post, .standard, .dmMessage: return 0.45
        case .inlineMedium: return 0.65
        case .inline: return 0.7
        }
    }

    public var minSize: CGFloat {
        switch self {
        case .post: return 40
        case .standard: return 36
        case .dmMessage: return 34
        case .inlineMedium: return 20
        case .inline: return 16
        }
    }

    public var maxSize: CGFloat {
        baseSize
    }

    public func scaledSize(forFontScale fontScale: CGFloat) -> CGFloat {
        let safeScale = fontScale.isFinite && fontScale > 0 ? fontScale : 1
        let dampedScale = 1 + (safeScale - 1) * damping
        let raw = baseSize * dampedScale
        let clamped = min(max(raw, minSize), maxSize)
        return clamped.rounded()
    }

    public func scaledSize(for dynamicTypeSize: DynamicTypeSize) -> CGFloat {
        scaledSize(forFontScale: FlareDynamicType.fontScale(for: dynamicTypeSize))
    }

    #if os(iOS)
    public func scaledSize(for category: UIContentSizeCategory) -> CGFloat {
        scaledSize(forFontScale: FlareDynamicType.fontScale(for: category))
    }
    #endif
}

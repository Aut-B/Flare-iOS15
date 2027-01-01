import SwiftUI

#if os(iOS)
import UIKit

// iOS 15 没有 UITraitDefinition / UITraitBridgedEnvironmentKey / UIMutableTraits（均为 iOS 17 才引入）。
// 这里退化成普通 EnvironmentKey：环境里只存 UIColor? 背景，供主文字色在纯黑背景下微调。
private nonisolated struct FlareTextBackgroundKey: EnvironmentKey {
    static let defaultValue: UIColor? = nil
}

public extension EnvironmentValues {
    nonisolated var flareTextBackground: UIColor? {
        get { self[FlareTextBackgroundKey.self] }
        set { self[FlareTextBackgroundKey.self] = newValue }
    }
}

public extension UIColor {
    /// iOS 15 回退：直接返回系统 label 色（不再做纯黑背景下的 trait 桥接调暗）。
    nonisolated static var flareLabel: UIColor { .label }

    nonisolated fileprivate static func flareLabel(on background: UIColor) -> UIColor {
        UIColor { traits in flareLabel(on: background, traits: traits) }
    }

    nonisolated static let flarePostLabel = UIColor { traits in
        flarePostColor(on: nil, traits: traits, secondary: false)
    }

    nonisolated static let flarePostSecondaryLabel = UIColor { traits in
        flarePostColor(on: nil, traits: traits, secondary: true)
    }

    nonisolated private static func flarePostColor(on background: UIColor?, traits: UITraitCollection, secondary: Bool) -> UIColor {
        let fallback: UIColor = secondary ? .secondaryLabel : .label
        guard traits.userInterfaceStyle == .dark,
              traits.accessibilityContrast != .high,
              let background else { return fallback.resolvedColor(with: traits) }
        var red: CGFloat = 0, green: CGFloat = 0, blue: CGFloat = 0, alpha: CGFloat = 0
        guard background.resolvedColor(with: traits).getRed(&red, green: &green, blue: &blue, alpha: &alpha),
              alpha == 1, max(red, max(green, blue)) <= 0.5 else { return fallback.resolvedColor(with: traits) }
        if !secondary { return UIColor(white: 217.0 / 255, alpha: 1) }
        guard red == 0, green == 0, blue == 0 else { return fallback.resolvedColor(with: traits) }
        return UIColor(red: 113.0 / 255, green: 118.0 / 255, blue: 123.0 / 255, alpha: 1)
    }

    nonisolated private static func flareLabel(on background: UIColor?, traits: UITraitCollection) -> UIColor {
        guard traits.userInterfaceStyle == .dark,
              traits.accessibilityContrast != .high,
              let background else { return .label.resolvedColor(with: traits) }
        var red: CGFloat = 0, green: CGFloat = 0, blue: CGFloat = 0, alpha: CGFloat = 0
        guard background.resolvedColor(with: traits).getRed(&red, green: &green, blue: &blue, alpha: &alpha),
              red == 0, green == 0, blue == 0, alpha == 1 else {
            return .label.resolvedColor(with: traits)
        }
        return UIColor(white: 224.0 / 255, alpha: 1)
    }
}
#else
import AppKit

private nonisolated struct FlareTextBackgroundKey: EnvironmentKey {
    static let defaultValue: Color? = Color(nsColor: .windowBackgroundColor)
}

public extension EnvironmentValues {
    nonisolated var flareTextBackground: Color? {
        get { self[FlareTextBackgroundKey.self] }
        set { self[FlareTextBackgroundKey.self] = newValue }
    }
}
#endif

nonisolated enum FlareTextRole { case primary, secondary, tertiary }

private nonisolated struct FlareTextRoleKey: EnvironmentKey {
    static let defaultValue = FlareTextRole.primary
}

private nonisolated struct FlarePostContentKey: EnvironmentKey {
    static let defaultValue = false
}

public extension EnvironmentValues {
    nonisolated var isPostContent: Bool {
        get { self[FlarePostContentKey.self] }
        set { self[FlarePostContentKey.self] = newValue }
    }
}

extension EnvironmentValues {
    nonisolated var flareTextRole: FlareTextRole {
        get { self[FlareTextRoleKey.self] }
        set { self[FlareTextRoleKey.self] = newValue }
    }
}

@available(iOS 17.0, macOS 14.0, *)
private nonisolated func postTextBackground(in environment: EnvironmentValues) -> Color.Resolved? {
    guard environment.isPostContent, environment.colorScheme == .dark,
          environment.colorSchemeContrast != .increased,
          let background = environment.flareTextBackground else { return nil }
    #if os(iOS)
    let resolved = Color(uiColor: background).resolve(in: environment)
    #else
    let resolved = background.resolve(in: environment)
    #endif
    return resolved.opacity == 1 && max(resolved.red, max(resolved.green, resolved.blue)) <= 0.5 ? resolved : nil
}

@available(iOS 17.0, macOS 14.0, *)
private nonisolated struct FlareSecondaryTextStyle: ShapeStyle {
    func resolve(in environment: EnvironmentValues) -> some ShapeStyle {
        if let background = postTextBackground(in: environment),
           background.red == 0, background.green == 0, background.blue == 0 {
            return AnyShapeStyle(Color(red: 113.0 / 255, green: 118.0 / 255, blue: 123.0 / 255))
        }
        return AnyShapeStyle(.secondary)
    }
}

@available(iOS 17.0, macOS 14.0, *)
public nonisolated struct FlarePrimaryTextStyle: ShapeStyle {
    public init() {}

    public func resolve(in environment: EnvironmentValues) -> some ShapeStyle {
        switch environment.flareTextRole {
        case .secondary: return AnyShapeStyle(FlareSecondaryTextStyle())
        case .tertiary:
            #if os(iOS)
            return AnyShapeStyle(Color(uiColor: .tertiaryLabel))
            #else
            return AnyShapeStyle(.tertiary)
            #endif
        case .primary: break
        }
        if postTextBackground(in: environment) != nil {
            return AnyShapeStyle(Color(white: 217.0 / 255))
        }
        #if os(iOS)
        if let background = environment.flareTextBackground,
           Color(uiColor: .flareLabel(on: background)).resolve(in: environment)
            != Color(uiColor: .label).resolve(in: environment) {
            return AnyShapeStyle(Color(uiColor: .flareLabel(on: background)))
        }
        #endif
        return AnyShapeStyle(.primary)
    }
}

public extension Text {
    /// iOS 15 回退：`Text.foregroundStyle` 与自定义 `ShapeStyle.resolve(in:)` 都是 iOS 17 API。
    /// 这里用 iOS 13 起就有的 `Text.foregroundColor`，主文字统一用系统 label 色；
    /// 背景色自适应的柔化在 SwiftUI 路径上退化为普通 label 色（UIKit trait 路径本就已经退化）。
    func flarePrimaryText() -> Text {
        if #available(iOS 17.0, macOS 14.0, *) {
            return foregroundStyle(FlarePrimaryTextStyle())
        }
        #if os(iOS)
        return foregroundColor(Color(uiColor: .flareLabel))
        #else
        return self
        #endif
    }
}

public extension View {
    /// Describe the effective background without changing control or symbol foregrounds.
    func flareTextBackground(_ background: Color?) -> some View {
        #if os(iOS)
        environment(\.flareTextBackground, background.map { UIColor($0) })
        #else
        environment(\.flareTextBackground, background)
        #endif
    }

    @ViewBuilder
    func flareSecondaryText() -> some View {
        if #available(iOS 17.0, macOS 14.0, *) {
            foregroundStyle(FlareSecondaryTextStyle()).environment(\.flareTextRole, .secondary)
        } else {
            foregroundStyle(.secondary).environment(\.flareTextRole, .secondary)
        }
    }

    func flareTertiaryText() -> some View {
        foregroundStyle(.tertiary).environment(\.flareTextRole, .tertiary)
    }
}

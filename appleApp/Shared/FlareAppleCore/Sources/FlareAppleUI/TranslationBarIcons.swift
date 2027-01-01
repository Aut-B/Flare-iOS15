import SwiftUI

#if canImport(UIKit)
import UIKit
#endif

public nonisolated enum TranslationBarIconKind: Hashable, Sendable {
    case translate
    case warning
}

private nonisolated enum TranslationBarIconPaths {
    static func strokePath(for kind: TranslationBarIconKind, in rect: CGRect) -> Path {
        let sx = rect.width / 16.0
        let sy = rect.height / 16.0
        func pt(_ x: CGFloat, _ y: CGFloat) -> CGPoint {
            CGPoint(x: rect.minX + x * sx, y: rect.minY + y * sy)
        }

        var path = Path()
        switch kind {
        case .translate:
            path.move(to: pt(2, 3.5))
            path.addLine(to: pt(9, 3.5))

            path.move(to: pt(5.5, 2))
            path.addLine(to: pt(5.5, 3.5))

            path.move(to: pt(7.5, 3.5))
            path.addCurve(to: pt(3, 9.5), control1: pt(7.0, 5.9), control2: pt(5.5, 8.1))

            path.move(to: pt(3.5, 5.5))
            path.addCurve(to: pt(7.0, 9.3), control1: pt(4.3, 7.0), control2: pt(5.5, 8.4))

            path.move(to: pt(8.5, 14))
            path.addLine(to: pt(11.25, 7))
            path.addLine(to: pt(14, 14))

            path.move(to: pt(9.4, 11.75))
            path.addLine(to: pt(13.1, 11.75))
        case .warning:
            let radius = 1.0 * min(sx, sy)
            let top = pt(8, 1.8)
            let bottomRight = pt(14.5, 13.25)
            let bottomLeft = pt(1.5, 13.25)
            path.move(to: pt(8, 13.25))
            path.addArc(tangent1End: bottomLeft, tangent2End: top, radius: radius)
            path.addArc(tangent1End: top, tangent2End: bottomRight, radius: radius)
            path.addArc(tangent1End: bottomRight, tangent2End: bottomLeft, radius: radius)
            path.closeSubpath()

            path.move(to: pt(8, 6.0))
            path.addLine(to: pt(8, 9.0))
        }
        return path
    }

    static func fillPath(for kind: TranslationBarIconKind, in rect: CGRect) -> Path? {
        guard kind == .warning else { return nil }
        let sx = rect.width / 16.0
        let sy = rect.height / 16.0
        let r = 0.7 * min(sx, sy)
        let center = CGPoint(x: rect.minX + 8.0 * sx, y: rect.minY + 11.2 * sy)
        return Path(ellipseIn: CGRect(x: center.x - r, y: center.y - r, width: r * 2, height: r * 2))
    }
}

private nonisolated struct TranslationBarStrokeShape: Shape {
    let kind: TranslationBarIconKind

    func path(in rect: CGRect) -> Path {
        TranslationBarIconPaths.strokePath(for: kind, in: rect)
    }
}

private nonisolated struct TranslationBarFillShape: Shape {
    let kind: TranslationBarIconKind

    func path(in rect: CGRect) -> Path {
        TranslationBarIconPaths.fillPath(for: kind, in: rect) ?? Path()
    }
}

public struct TranslationBarIcon: View {
    private let kind: TranslationBarIconKind
    private let size: CGFloat

    public init(_ kind: TranslationBarIconKind, size: CGFloat = 13) {
        self.kind = kind
        self.size = size
    }

    public var body: some View {
        let lineWidth = 1.45 * (size / 16.0)
        ZStack {
            TranslationBarStrokeShape(kind: kind)
                .stroke(
                    style: StrokeStyle(
                        lineWidth: lineWidth,
                        lineCap: .round,
                        lineJoin: .round
                    )
                )
            if kind == .warning {
                TranslationBarFillShape(kind: kind)
                    .fill()
            }
        }
        .frame(width: size, height: size)
        .accessibilityHidden(true)
    }
}

#if canImport(UIKit)
@MainActor
public enum TranslationBarUIKitIcons {
    private struct CacheKey: Hashable {
        let kind: TranslationBarIconKind
        let roundedSize: Int
    }

    private static var cache: [CacheKey: UIImage] = [:]

    public static func templateImage(for kind: TranslationBarIconKind, side: CGFloat) -> UIImage {
        let clamped = max(ceil(side), 10)
        let key = CacheKey(kind: kind, roundedSize: Int(clamped))
        if let cached = cache[key] {
            return cached
        }
        let rect = CGRect(x: 0, y: 0, width: clamped, height: clamped)
        let format = UIGraphicsImageRendererFormat()
        format.opaque = false
        let renderer = UIGraphicsImageRenderer(size: rect.size, format: format)
        let image = renderer.image { context in
            let cgContext = context.cgContext
            cgContext.setStrokeColor(UIColor.black.cgColor)
            cgContext.setFillColor(UIColor.black.cgColor)
            cgContext.setLineWidth(1.45 * (clamped / 16.0))
            cgContext.setLineCap(.round)
            cgContext.setLineJoin(.round)

            let strokePath = TranslationBarIconPaths.strokePath(for: kind, in: rect).cgPath
            cgContext.addPath(strokePath)
            cgContext.strokePath()

            if let fillPath = TranslationBarIconPaths.fillPath(for: kind, in: rect)?.cgPath {
                cgContext.addPath(fillPath)
                cgContext.fillPath()
            }
        }
        .withRenderingMode(.alwaysTemplate)
        cache[key] = image
        return image
    }
}
#endif

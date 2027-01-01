import FlareAppleUI
import UIKit

/// Short, leading-aligned hairline divider placed between original and translated text in bilingual mode.
final class BilingualDividerUIView: UIView, ManualLayoutMeasurable, TimelineHeightProviding {
    private static let barWidth: CGFloat = BilingualStyleMetrics.dividerWidth
    private static let barHeight: CGFloat = BilingualStyleMetrics.dividerHeight

    private let barLayer = CALayer()

    override init(frame: CGRect) {
        super.init(frame: frame)
        commonInit()
    }

    required init?(coder: NSCoder) {
        super.init(coder: coder)
        commonInit()
    }

    private func commonInit() {
        isUserInteractionEnabled = false
        isAccessibilityElement = false
        setContentHuggingPriority(.required, for: .vertical)
        setContentCompressionResistancePriority(.required, for: .vertical)
        barLayer.cornerRadius = Self.barHeight / 2
        layer.addSublayer(barLayer)
        updateBarColor()
        registerForTraitChanges([
            UITraitUserInterfaceStyle.self,
            UITraitAccessibilityContrast.self,
            FlareTextBackgroundTrait.self,
        ]) { (view: BilingualDividerUIView, _) in
            view.updateBarColor()
        }
    }

    private func updateBarColor() {
        let resolved = UIColor.flarePostSecondaryLabel.resolvedColor(with: traitCollection)
        let alpha = min(resolved.cgColor.alpha * 0.45, BilingualStyleMetrics.dividerOpacity)
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        barLayer.backgroundColor = resolved.withAlphaComponent(alpha).cgColor
        CATransaction.commit()
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let width = min(Self.barWidth, bounds.width)
        let y = (bounds.height - Self.barHeight) / 2
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        barLayer.frame = CGRect(x: 0, y: y, width: width, height: Self.barHeight)
        CATransaction.commit()
        updateBarColor()
    }

    override var intrinsicContentSize: CGSize {
        CGSize(width: Self.barWidth, height: Self.barHeight)
    }

    override func sizeThatFits(_ size: CGSize) -> CGSize {
        let width = size.width.isFinite && size.width > 0 ? min(Self.barWidth, size.width) : Self.barWidth
        return CGSize(width: width, height: Self.barHeight)
    }

    func timelineHeight(for width: CGFloat) -> CGFloat? {
        guard width > 0, width.isFinite else { return nil }
        return Self.barHeight
    }

    override func systemLayoutSizeFitting(
        _ targetSize: CGSize,
        withHorizontalFittingPriority horizontalFittingPriority: UILayoutPriority,
        verticalFittingPriority: UILayoutPriority
    ) -> CGSize {
        let width = targetSize.width > 0 ? min(Self.barWidth, targetSize.width) : Self.barWidth
        return CGSize(width: width, height: Self.barHeight)
    }
}

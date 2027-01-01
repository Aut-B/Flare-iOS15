import FlareAppleCore
import FlareAppleUI
import KotlinSharedUI
import UIKit

/// Manual-layout inline translation action/status bar for UIKit timeline views.
final class TranslationBarUIView: UIView, ManualLayoutMeasurable, TimelineHeightProviding {
    private static let iconSpacing: CGFloat = 5
    private static let verticalPadding: CGFloat = 2
    private static let minimumHitHeight: CGFloat = 28
    private static let maxVerticalHitOutset: CGFloat = 2
    private static let actionAlpha: CGFloat = 0.85
    private static let errorAlpha: CGFloat = 0.90
    private static let pressedAlpha: CGFloat = 0.55

    private let iconView = UIImageView()
    private let spinner = UIActivityIndicatorView(style: .medium)
    private let titleLabel = UILabel()
    private lazy var tapRecognizer = UITapGestureRecognizer(target: self, action: #selector(handleTap))

    private var currentState: TranslationBarState?
    private var currentAnimationIdentity: String?
    private var currentCategory: UIContentSizeCategory = FlareDynamicType.defaultContentSizeCategory
    private var onTap: (() -> Void)?
    private var configuredIconKey: IconKey?

    private struct IconKey: Equatable {
        let kind: TranslationBarIconKind
        let side: Int
    }

    override init(frame: CGRect) {
        super.init(frame: frame)
        commonInit()
    }

    required init?(coder: NSCoder) {
        super.init(coder: coder)
        commonInit()
    }

    private func commonInit() {
        iconView.isUserInteractionEnabled = false
        iconView.contentMode = .scaleAspectFit
        iconView.isHidden = true

        spinner.hidesWhenStopped = false
        spinner.isUserInteractionEnabled = false
        spinner.isHidden = true

        titleLabel.numberOfLines = 1
        titleLabel.lineBreakMode = .byTruncatingTail
        titleLabel.adjustsFontForContentSizeCategory = false
        titleLabel.isUserInteractionEnabled = false

        addSubview(iconView)
        addSubview(spinner)
        addSubview(titleLabel)
        addGestureRecognizer(tapRecognizer)
        tapRecognizer.isEnabled = false
        isAccessibilityElement = true
    }

    func configure(
        state: TranslationBarState,
        preferredContentSizeCategory: UIContentSizeCategory,
        animationIdentity: String? = nil,
        onTap: @escaping () -> Void
    ) {
        let previousStatus = currentState?.status
        let previousIdentity = currentAnimationIdentity
        let normalizedCategory = FlareDynamicType.normalized(preferredContentSizeCategory)
        let parts = TranslationBarFormatting.displayParts(for: state)
        let font = captionFont(for: normalizedCategory)

        currentState = state
        currentAnimationIdentity = animationIdentity
        currentCategory = normalizedCategory
        self.onTap = onTap
        alpha = 1.0

        let applyAppearance = { [self] in
            let actionColor = UIColor.tintColor.withAlphaComponent(Self.actionAlpha)
            let errorColor = UIColor.systemRed.withAlphaComponent(Self.errorAlpha)

            switch state.status {
            case .idle:
                iconView.tintColor = actionColor
                titleLabel.attributedText = nil
                titleLabel.font = font
                titleLabel.text = parts.prefix
                titleLabel.textColor = actionColor
                applyIcon(kind: .translate, font: font)
                iconView.isHidden = false
                spinner.stopAnimating()
                spinner.isHidden = true
                tapRecognizer.isEnabled = true
                accessibilityTraits = .button

            case .translated:
                iconView.tintColor = .flarePostSecondaryLabel
                titleLabel.font = font
                titleLabel.attributedText = Self.translatedAttributedText(
                    prefix: parts.prefix,
                    showOriginal: parts.actionCue ?? TranslationBarFormatting.showOriginalLabel,
                    font: font,
                    actionColor: actionColor
                )
                applyIcon(kind: .translate, font: font)
                iconView.isHidden = false
                spinner.stopAnimating()
                spinner.isHidden = true
                tapRecognizer.isEnabled = true
                accessibilityTraits = .button

            case .translating:
                spinner.color = .flarePostSecondaryLabel
                titleLabel.attributedText = nil
                titleLabel.font = font
                titleLabel.text = parts.prefix
                titleLabel.textColor = .flarePostSecondaryLabel
                iconView.isHidden = true
                spinner.isHidden = false
                if !spinner.isAnimating {
                    spinner.startAnimating()
                }
                tapRecognizer.isEnabled = false
                accessibilityTraits = [.staticText, .notEnabled]

            case .failed:
                iconView.tintColor = errorColor
                titleLabel.attributedText = nil
                titleLabel.font = font
                titleLabel.text = parts.prefix
                titleLabel.textColor = errorColor
                applyIcon(kind: .warning, font: font)
                iconView.isHidden = false
                spinner.stopAnimating()
                spinner.isHidden = true
                tapRecognizer.isEnabled = true
                accessibilityTraits = .button
            }
        }

        let shouldAnimateTransition =
            window != nil &&
            animationIdentity != nil &&
            previousIdentity == animationIdentity &&
            previousStatus != nil &&
            previousStatus != state.status

        if shouldAnimateTransition {
            UIView.transition(
                with: self,
                duration: 0.16,
                options: [.transitionCrossDissolve, .allowUserInteraction, .beginFromCurrentState],
                animations: applyAppearance
            )
        } else {
            applyAppearance()
        }

        accessibilityLabel = parts.accessibilityLabel
        invalidateIntrinsicContentSize()
        setNeedsLayout()
    }

    func reset() {
        currentState = nil
        currentAnimationIdentity = nil
        onTap = nil
        configuredIconKey = nil
        alpha = 1.0
        tapRecognizer.isEnabled = false
        spinner.stopAnimating()
        spinner.transform = .identity
        spinner.isHidden = true
        iconView.image = nil
        iconView.isHidden = true
        titleLabel.attributedText = nil
        titleLabel.text = nil
        accessibilityLabel = nil
        accessibilityTraits = []
        invalidateIntrinsicContentSize()
        setNeedsLayout()
    }

    func prepareForPoolRemoval() {
        reset()
        removeFromSuperview()
    }

    override func didMoveToWindow() {
        super.didMoveToWindow()
        guard window != nil, currentState?.status == .translating else { return }
        spinner.startAnimating()
    }

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent?) {
        super.touchesBegan(touches, with: event)
        guard let status = currentState?.status, status != .translating else { return }
        alpha = Self.pressedAlpha
    }

    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent?) {
        super.touchesEnded(touches, with: event)
        restorePressedAlpha()
    }

    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent?) {
        super.touchesCancelled(touches, with: event)
        restorePressedAlpha()
    }

    private func restorePressedAlpha() {
        guard alpha < 1.0 else { return }
        UIView.animate(withDuration: 0.12, delay: 0, options: [.allowUserInteraction, .beginFromCurrentState]) {
            self.alpha = 1.0
        }
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        performLayout(width: bounds.width, assignFrames: true)
    }

    override func sizeThatFits(_ size: CGSize) -> CGSize {
        guard let state = currentState else { return .zero }
        let width = size.width.isFinite && size.width > 0 ? size.width : CGFloat.greatestFiniteMagnitude
        let metrics = layoutMetrics(width: width, status: state.status)
        let fittingWidth = size.width.isFinite && size.width < CGFloat.greatestFiniteMagnitude / 2
            ? size.width
            : metrics.interactiveWidth
        return CGSize(width: fittingWidth, height: metrics.totalHeight)
    }

    override var intrinsicContentSize: CGSize {
        guard let state = currentState else {
            return CGSize(width: UIView.noIntrinsicMetric, height: 0)
        }
        let width = bounds.width > 0 ? bounds.width : CGFloat.greatestFiniteMagnitude
        let metrics = layoutMetrics(width: width, status: state.status)
        return CGSize(width: metrics.interactiveWidth, height: metrics.totalHeight)
    }

    func timelineHeight(for width: CGFloat) -> CGFloat? {
        guard currentState != nil, width > 0, width.isFinite else { return nil }
        return ceil(performLayout(width: width, assignFrames: false))
    }

    override func systemLayoutSizeFitting(
        _ targetSize: CGSize,
        withHorizontalFittingPriority horizontalFittingPriority: UILayoutPriority,
        verticalFittingPriority: UILayoutPriority
    ) -> CGSize {
        let width = targetSize.width > 0 && targetSize.width.isFinite ? targetSize.width : bounds.width
        return CGSize(width: width, height: timelineHeight(for: width) ?? 0)
    }

    override func point(inside point: CGPoint, with event: UIEvent?) -> Bool {
        guard !isHidden, isUserInteractionEnabled, alpha > 0.01,
              let state = currentState, bounds.width > 0 else {
            return false
        }
        let metrics = layoutMetrics(width: bounds.width, status: state.status)
        let verticalOutset = max(0, min(Self.maxVerticalHitOutset, (Self.minimumHitHeight - metrics.totalHeight) / 2))
        let hitRect = CGRect(
            x: 0,
            y: -verticalOutset,
            width: metrics.interactiveWidth,
            height: bounds.height + verticalOutset * 2
        )
        return hitRect.contains(point)
    }

    override func accessibilityActivate() -> Bool {
        guard let state = currentState, state.status != .translating else {
            return false
        }
        onTap?()
        return true
    }

    @objc private func handleTap() {
        guard let state = currentState, state.status != .translating else { return }
        onTap?()
    }

    private func captionFont(for category: UIContentSizeCategory) -> UIFont {
        UIFont.preferredFont(
            forTextStyle: .caption1,
            compatibleWith: UITraitCollection(preferredContentSizeCategory: category)
        )
    }

    private func targetIconSide(for font: UIFont) -> CGFloat {
        max(ceil(font.capHeight) + 2, 13)
    }

    private func applyIcon(kind: TranslationBarIconKind, font: UIFont) {
        let side = targetIconSide(for: font)
        let key = IconKey(kind: kind, side: Int(ceil(side)))
        guard configuredIconKey != key else { return }
        configuredIconKey = key
        iconView.image = TranslationBarUIKitIcons.templateImage(for: kind, side: side)
    }

    private static func translatedAttributedText(
        prefix: String,
        showOriginal: String,
        font: UIFont,
        actionColor: UIColor
    ) -> NSAttributedString {
        let result = NSMutableAttributedString(
            string: prefix,
            attributes: [
                .font: font,
                .foregroundColor: UIColor.flarePostSecondaryLabel,
            ]
        )
        let separatorColor = UIColor { traits in
            let resolved = UIColor.flarePostSecondaryLabel.resolvedColor(with: traits)
            return resolved.withAlphaComponent(resolved.cgColor.alpha * 0.55)
        }
        result.append(NSAttributedString(
            string: " · ",
            attributes: [
                .font: font,
                .foregroundColor: separatorColor,
            ]
        ))
        result.append(NSAttributedString(
            string: showOriginal,
            attributes: [
                .font: font,
                .foregroundColor: actionColor,
            ]
        ))
        return result
    }

    private struct LayoutMetrics {
        let iconSize: CGSize
        let labelWidth: CGFloat
        let labelHeight: CGFloat
        let rowHeight: CGFloat
        let totalHeight: CGFloat
        let interactiveWidth: CGFloat
    }

    private func layoutMetrics(width: CGFloat, status: TranslationBarState.Status) -> LayoutMetrics {
        let font = captionFont(for: currentCategory)
        let side = targetIconSide(for: font)
        let iconSize = CGSize(width: side, height: side)

        let labelHeight = ceil(font.lineHeight)
        let availableLabelWidth = max(width - iconSize.width - Self.iconSpacing, 0)
        let measuredLabelWidth = min(
            ceil(titleLabel.sizeThatFits(CGSize(width: availableLabelWidth, height: labelHeight)).width),
            availableLabelWidth
        )
        let rowHeight = ceil(max(iconSize.height, labelHeight))
        let totalHeight = rowHeight + Self.verticalPadding * 2
        let interactiveWidth = min(width, ceil(iconSize.width + Self.iconSpacing + measuredLabelWidth))

        return LayoutMetrics(
            iconSize: iconSize,
            labelWidth: measuredLabelWidth,
            labelHeight: labelHeight,
            rowHeight: rowHeight,
            totalHeight: totalHeight,
            interactiveWidth: interactiveWidth
        )
    }

    @discardableResult
    private func performLayout(width: CGFloat, assignFrames: Bool) -> CGFloat {
        guard let state = currentState, width > 0, width.isFinite else { return 0 }
        let metrics = layoutMetrics(width: width, status: state.status)

        if assignFrames {
            let contentY = (bounds.height - metrics.rowHeight) / 2
            let iconFrame = CGRect(
                x: 0,
                y: contentY + (metrics.rowHeight - metrics.iconSize.height) / 2,
                width: metrics.iconSize.width,
                height: metrics.iconSize.height
            )
            if state.status == .translating {
                iconView.frame = .zero
                spinner.transform = .identity
                let nativeSize = spinner.intrinsicContentSize
                let baseWidth = max(nativeSize.width, 1)
                let baseHeight = max(nativeSize.height, 1)
                spinner.bounds = CGRect(origin: .zero, size: CGSize(width: baseWidth, height: baseHeight))
                spinner.center = CGPoint(x: iconFrame.midX, y: iconFrame.midY)
                spinner.transform = CGAffineTransform(
                    scaleX: metrics.iconSize.width / baseWidth,
                    y: metrics.iconSize.height / baseHeight
                )
            } else {
                spinner.transform = .identity
                spinner.frame = .zero
                iconView.frame = iconFrame
            }

            titleLabel.frame = CGRect(
                x: metrics.iconSize.width + Self.iconSpacing,
                y: contentY + (metrics.rowHeight - metrics.labelHeight) / 2,
                width: metrics.labelWidth,
                height: metrics.labelHeight
            )
        }

        return metrics.totalHeight
    }
}

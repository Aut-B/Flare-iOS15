import UIKit
import KotlinSharedUI
import SwiftUI
import FlareAppleCore
import FlareAppleUI

/// UIKit port of `FeedView`.
///
/// The rest of the UIKit timeline uses manual frame layout, so this view does
/// the same to keep the date and thumbnail anchored to the full timeline width.
final class FeedUIView: UIView, UIGestureRecognizerDelegate, ManualLayoutMeasurable, TimelineHeightProviding {
    var onOpenURL: ((URL) -> Void)?

    private var data: UiTimelineV2.Feed?
    private var showTranslate: Bool = true
    private var showOriginalWithTranslation: Bool = false

    private static let verticalSpacing: CGFloat = 4
    private static let horizontalSpacing: CGFloat = 8
    private static let sourceIconSize: CGFloat = 20
    private static let mediaSize: CGFloat = 72

    private let sourceIcon: NetworkImageView = {
        let v = NetworkImageView()
        v.contentMode = .scaleAspectFit
        v.clipsToBounds = true
        return v
    }()

    private let sourceName: UILabel = {
        let l = UILabel()
        l.textColor = .flareLabel
        l.font = .preferredFont(forTextStyle: .footnote)
        l.numberOfLines = 0
        l.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        return l
    }()

    private let translationBar = TranslationBarUIView()
    private lazy var articleAccessibilityElement: FeedArticleAccessibilityElement = {
        let element = FeedArticleAccessibilityElement(accessibilityContainer: self)
        element.accessibilityTraits = .button
        element.onActivate = { [weak self] in self?.onTap() }
        return element
    }()

    private let dateLabel: DateTimeUILabel = {
        let l = DateTimeUILabel()
        l.font = .preferredFont(forTextStyle: .footnote)
        l.textColor = .secondaryLabel
        return l
    }()

    private let titleLabel: UILabel = {
        let l = UILabel()
        l.textColor = .flareLabel
        l.font = .preferredFont(forTextStyle: .body)
        l.numberOfLines = 0
        return l
    }()

    private let originalDescriptionLabel: UILabel = {
        let l = UILabel()
        l.font = .preferredFont(forTextStyle: .caption2)
        l.textColor = UIColor { traits in
            let resolved = UIColor.secondaryLabel.resolvedColor(with: traits)
            return resolved.withAlphaComponent(resolved.cgColor.alpha * 0.75)
        }
        l.numberOfLines = 3
        l.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        l.isHidden = true
        return l
    }()

    private let descriptionBilingualDivider: BilingualDividerUIView = {
        let v = BilingualDividerUIView()
        v.isHidden = true
        return v
    }()

    private let descriptionLabel: UILabel = {
        let l = UILabel()
        l.font = .preferredFont(forTextStyle: .caption1)
        l.textColor = .secondaryLabel
        l.numberOfLines = 5
        l.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        return l
    }()

    private let mediaView: NetworkImageView = {
        let v = NetworkImageView()
        v.contentMode = .scaleAspectFill
        v.clipsToBounds = true
        v.layer.cornerRadius = 8
        return v
    }()

    override init(frame: CGRect) {
        super.init(frame: frame)
        addSubview(sourceIcon)
        addSubview(sourceName)
        addSubview(dateLabel)
        translationBar.isHidden = true
        addSubview(translationBar)
        addSubview(titleLabel)
        addSubview(originalDescriptionLabel)
        addSubview(descriptionBilingualDivider)
        addSubview(descriptionLabel)
        addSubview(mediaView)

        let tap = UITapGestureRecognizer(target: self, action: #selector(onTap))
        tap.cancelsTouchesInView = false
        tap.delegate = self
        addGestureRecognizer(tap)
        isAccessibilityElement = true
        registerForTraitChanges([UITraitPreferredContentSizeCategory.self]) { (view: FeedUIView, _) in
            view.refreshTranslationBarForTraitChange()
            view.invalidateIntrinsicContentSize()
            view.setNeedsLayout()
        }
    }

    private func refreshTranslationBarForTraitChange() {
        guard showTranslate, let bar = data?.translationBar else { return }
        configureTranslationBar(bar)
    }

    private func configureTranslationBar(_ bar: TranslationBarState) {
        let category = FlareDynamicType.normalized(traitCollection.preferredContentSizeCategory)
        translationBar.isHidden = false
        translationBar.configure(
            state: bar,
            preferredContentSizeCategory: category,
            animationIdentity: data?.itemKey
        ) { [weak self] in
            ClickContextKt.onClicked(bar.clickEvent)(
                ClickContext(launcher: AppleUriLauncher(openUrl: OpenURLAction { [weak self] url in
                    self?.onOpenURL?(url)
                    return .handled
                }))
            )
        }
    }

    required init?(coder: NSCoder) { fatalError("init(coder:) not supported") }

    override func layoutSubviews() {
        super.layoutSubviews()
        performLayout(width: bounds.width, assignFrames: true)
    }

    override var intrinsicContentSize: CGSize {
        guard bounds.width > 0 else {
            return CGSize(width: UIView.noIntrinsicMetric, height: UIView.noIntrinsicMetric)
        }
        return CGSize(width: UIView.noIntrinsicMetric, height: estimatedHeight(for: bounds.width))
    }

    override func systemLayoutSizeFitting(
        _ targetSize: CGSize,
        withHorizontalFittingPriority horizontalFittingPriority: UILayoutPriority,
        verticalFittingPriority: UILayoutPriority
    ) -> CGSize {
        let fittingWidth = targetSize.width > 0 ? targetSize.width : bounds.width
        guard fittingWidth > 0, fittingWidth.isFinite else {
            return super.systemLayoutSizeFitting(
                targetSize,
                withHorizontalFittingPriority: horizontalFittingPriority,
                verticalFittingPriority: verticalFittingPriority
            )
        }
        return CGSize(width: fittingWidth, height: estimatedHeight(for: fittingWidth))
    }

    override func sizeThatFits(_ size: CGSize) -> CGSize {
        CGSize(width: size.width, height: timelineHeight(for: size.width) ?? 0)
    }

    func timelineHeight(for width: CGFloat) -> CGFloat? {
        guard width > 0, width.isFinite else { return nil }
        return estimatedHeight(for: width)
    }

    func prepareForFitting(width: CGFloat) {
        guard width > 0, width.isFinite else { return }
        bounds = CGRect(x: bounds.minX, y: bounds.minY, width: width, height: bounds.height)
        setNeedsLayout()
    }

    func estimatedHeight(for width: CGFloat) -> CGFloat {
        guard width > 0, width.isFinite else { return 0 }
        return ceil(performLayout(width: width, assignFrames: false))
    }

    @discardableResult
    private func performLayout(width: CGFloat, assignFrames: Bool) -> CGFloat {
        guard width > 0, width.isFinite else { return 0 }

        let header = headerMetrics(width: width)
        var y: CGFloat = 0

        if assignFrames {
            if !sourceIcon.isHidden {
                sourceIcon.frame = CGRect(
                    x: 0,
                    y: y + (header.height - Self.sourceIconSize) / 2,
                    width: Self.sourceIconSize,
                    height: Self.sourceIconSize
                )
            }
            sourceName.frame = CGRect(
                x: header.sourceNameX,
                y: y + (header.height - header.sourceNameHeight) / 2,
                width: header.sourceNameWidth,
                height: header.sourceNameHeight
            )
            if !dateLabel.isHidden {
                dateLabel.frame = CGRect(
                    x: header.dateX,
                    y: y + (header.height - header.dateSize.height) / 2,
                    width: header.dateSize.width,
                    height: header.dateSize.height
                )
            }
        }
        y += header.height

        if !translationBar.isHidden {
            y += 6
            let barHeight = childHeight(of: translationBar, for: width)
            if assignFrames {
                translationBar.frame = CGRect(x: 0, y: y, width: width, height: barHeight)
            }
            y += barHeight
        }

        if !titleLabel.isHidden {
            y += translationBar.isHidden ? Self.verticalSpacing : 3
            let titleHeight = estimatedLabelHeight(titleLabel, width: width)
            if assignFrames {
                titleLabel.frame = CGRect(x: 0, y: y, width: width, height: titleHeight)
            }
            y += titleHeight
        }

        if hasVisibleBody {
            y += Self.verticalSpacing
            let descriptionWidth = bodyDescriptionWidth(for: width)
            let origDescHeight = originalDescriptionLabel.isHidden
                ? 0
                : estimatedLabelHeight(originalDescriptionLabel, width: descriptionWidth)
            let dividerHeight: CGFloat = descriptionBilingualDivider.isHidden ? 0 : BilingualStyleMetrics.dividerHeight
            let mainDescHeight = descriptionLabel.isHidden
                ? 0
                : estimatedLabelHeight(descriptionLabel, width: descriptionWidth)

            var descY = y
            if !originalDescriptionLabel.isHidden {
                if assignFrames {
                    originalDescriptionLabel.frame = CGRect(x: 0, y: descY, width: descriptionWidth, height: origDescHeight)
                }
                descY += origDescHeight
            }
            if !descriptionBilingualDivider.isHidden {
                descY += 4
                if assignFrames {
                    descriptionBilingualDivider.frame = CGRect(
                        x: 0,
                        y: descY,
                        width: min(BilingualStyleMetrics.dividerWidth, descriptionWidth),
                        height: dividerHeight
                    )
                }
                descY += dividerHeight + 4
            }
            if !descriptionLabel.isHidden {
                if assignFrames {
                    descriptionLabel.frame = CGRect(
                        x: 0,
                        y: descY,
                        width: descriptionWidth,
                        height: mainDescHeight
                    )
                }
                descY += mainDescHeight
            }
            let descriptionHeight = descY - y

            let mediaSize = bodyMediaSize(for: width)
            let bodyHeight = max(descriptionHeight, mediaView.isHidden ? 0 : mediaSize.height)

            if assignFrames && !mediaView.isHidden {
                let mediaX = !hasVisibleDescription ? 0 : max(width - mediaSize.width, 0)
                mediaView.frame = CGRect(
                    x: mediaX,
                    y: y,
                    width: mediaSize.width,
                    height: mediaSize.height
                )
            }
            y += bodyHeight
        }

        if assignFrames && !translationBar.isHidden {
            let bodyTop = translationBar.frame.maxY
            articleAccessibilityElement.accessibilityFrameInContainerSpace = CGRect(
                x: 0,
                y: bodyTop,
                width: width,
                height: max(0, ceil(y) - bodyTop)
            )
        }

        return ceil(y)
    }

    private var hasVisibleDescription: Bool {
        !originalDescriptionLabel.isHidden || !descriptionLabel.isHidden
    }

    private var hasVisibleBody: Bool {
        hasVisibleDescription || !mediaView.isHidden
    }

    private struct HeaderMetrics {
        let height: CGFloat
        let sourceNameX: CGFloat
        let sourceNameWidth: CGFloat
        let sourceNameHeight: CGFloat
        let dateX: CGFloat
        let dateSize: CGSize
    }

    private func headerMetrics(width: CGFloat) -> HeaderMetrics {
        var leadingX: CGFloat = 0
        if !sourceIcon.isHidden {
            leadingX += Self.sourceIconSize + Self.horizontalSpacing
        }

        let dateSize = dateLabel.isHidden ? .zero : dateLabel.intrinsicContentSize.ceilPositive()

        var trailingX = width
        let dateX: CGFloat
        if dateSize.width > 0 {
            trailingX -= dateSize.width
            dateX = trailingX
        } else {
            dateX = width
        }

        let trailingSpacing = dateSize.width > 0 ? Self.horizontalSpacing : 0
        let sourceNameWidth = max(trailingX - leadingX - trailingSpacing, 1)
        let sourceNameHeight = estimatedLabelHeight(sourceName, width: sourceNameWidth)
        let height = max(
            sourceIcon.isHidden ? 0 : Self.sourceIconSize,
            sourceNameHeight,
            dateSize.height
        )

        return HeaderMetrics(
            height: ceil(height),
            sourceNameX: leadingX,
            sourceNameWidth: sourceNameWidth,
            sourceNameHeight: sourceNameHeight,
            dateX: dateX,
            dateSize: dateSize
        )
    }

    private func bodyDescriptionWidth(for width: CGFloat) -> CGFloat {
        if mediaView.isHidden {
            return width
        }
        if !hasVisibleDescription {
            return width
        }
        return max(width - bodyMediaSize(for: width).width - Self.horizontalSpacing, 1)
    }

    private func bodyMediaSize(for width: CGFloat) -> CGSize {
        guard !mediaView.isHidden else { return .zero }
        if !hasVisibleDescription {
            return CGSize(width: width, height: width * 9 / 16)
        }
        return CGSize(width: Self.mediaSize, height: Self.mediaSize)
    }

    private func estimatedLabelHeight(_ label: UILabel, width: CGFloat) -> CGFloat {
        guard !label.isHidden, width > 0, width.isFinite, label.text?.isEmpty == false else { return 0 }
        label.preferredMaxLayoutWidth = width
        let size = label.sizeThatFits(
            CGSize(width: width, height: CGFloat.greatestFiniteMagnitude)
        )
        if label.numberOfLines > 0 {
            let lineHeight = label.font.lineHeight
            return ceil(min(size.height, lineHeight * CGFloat(label.numberOfLines)))
        }
        return ceil(size.height)
    }

    func configure(
        data: UiTimelineV2.Feed,
        showTranslate: Bool = true,
        showOriginalWithTranslation: Bool = false
    ) {
        self.data = data
        self.showTranslate = showTranslate
        self.showOriginalWithTranslation = showOriginalWithTranslation

        if let media = data.source.media {
            sourceIcon.isHidden = false
            sourceIcon.setImage(media: media)
        } else {
            sourceIcon.isHidden = true
            sourceIcon.cancelImageLoad()
        }
        sourceName.text = data.source.name

        if showTranslate, let bar = data.translationBar {
            configureTranslationBar(bar)
        } else {
            translationBar.reset()
            translationBar.isHidden = true
        }

        if let date = data.actualCreatedAt {
            dateLabel.isHidden = false
            dateLabel.set(data: date)
        } else {
            dateLabel.isHidden = true
        }

        let visibleTitleParts = data.visibleTitleParts(showOriginal: showOriginalWithTranslation)
        let visibleTitle = data.visibleTitle(showOriginal: showOriginalWithTranslation)
        if visibleTitleParts.count > 1 {
            titleLabel.isHidden = false
            titleLabel.attributedText = Self.bilingualAttributedText(
                original: visibleTitleParts[0],
                translated: visibleTitleParts[1],
                primaryFont: .preferredFont(forTextStyle: .body),
                primaryColor: .flareLabel,
                originalFont: .preferredFont(forTextStyle: .callout),
                originalColor: .flarePostSecondaryLabel,
                paragraphSpacing: BilingualStyleMetrics.spacing
            )
        } else if let title = visibleTitleParts.first {
            titleLabel.isHidden = false
            titleLabel.attributedText = nil
            titleLabel.font = .preferredFont(forTextStyle: .body)
            titleLabel.textColor = .flareLabel
            titleLabel.text = title
        } else {
            titleLabel.isHidden = true
            titleLabel.attributedText = nil
            titleLabel.text = nil
        }

        let visibleDescriptionParts = data.visibleDescriptionParts(showOriginal: showOriginalWithTranslation)
        let visibleDescription = data.visibleDescription(showOriginal: showOriginalWithTranslation)
        if visibleDescriptionParts.count > 1 {
            originalDescriptionLabel.isHidden = false
            originalDescriptionLabel.font = .preferredFont(forTextStyle: .caption2)
            originalDescriptionLabel.text = visibleDescriptionParts[0]
            descriptionBilingualDivider.isHidden = false
            descriptionLabel.isHidden = false
            descriptionLabel.attributedText = nil
            descriptionLabel.font = .preferredFont(forTextStyle: .caption1)
            descriptionLabel.textColor = .secondaryLabel
            descriptionLabel.numberOfLines = 4
            descriptionLabel.text = visibleDescriptionParts[1]
        } else if let description = visibleDescriptionParts.first {
            originalDescriptionLabel.isHidden = true
            originalDescriptionLabel.text = nil
            descriptionBilingualDivider.isHidden = true
            descriptionLabel.isHidden = false
            descriptionLabel.attributedText = nil
            descriptionLabel.font = .preferredFont(forTextStyle: .caption1)
            descriptionLabel.textColor = .secondaryLabel
            descriptionLabel.numberOfLines = 5
            descriptionLabel.text = description
        } else {
            originalDescriptionLabel.isHidden = true
            originalDescriptionLabel.text = nil
            descriptionBilingualDivider.isHidden = true
            descriptionLabel.isHidden = true
            descriptionLabel.attributedText = nil
            descriptionLabel.text = nil
        }

        if let media = data.media {
            mediaView.isHidden = false
            mediaView.setImage(media: media)
        } else {
            mediaView.isHidden = true
            mediaView.cancelImageLoad()
        }

        let feedAccessibilityLabel = [
            data.source.name,
            visibleTitle,
            visibleDescription,
            data.media?.accessibleDescription,
            dateLabel.isHidden ? nil : (dateLabel.accessibilityLabel ?? dateLabel.text),
        ]
        .compactMap { $0?.trimmingCharacters(in: .whitespacesAndNewlines) }
        .filter { !$0.isEmpty }
        .joined(separator: ", ")

        isAccessibilityElement = translationBar.isHidden
        if isAccessibilityElement {
            accessibilityLabel = feedAccessibilityLabel
            accessibilityTraits = .button
            accessibilityElements = nil
        } else {
            accessibilityLabel = nil
            accessibilityTraits = []
            articleAccessibilityElement.accessibilityLabel = feedAccessibilityLabel
            articleAccessibilityElement.accessibilityFrameInContainerSpace = .zero
            accessibilityElements = [translationBar, articleAccessibilityElement]
        }

        invalidateIntrinsicContentSize()
        setNeedsLayout()
    }

    func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer, shouldReceive touch: UITouch) -> Bool {
        var current = touch.view
        while let view = current, view !== self {
            if view is TranslationBarUIView || view is UIControl {
                return false
            }
            current = view.superview
        }
        return true
    }

    private static func bilingualAttributedText(
        original: String,
        translated: String,
        primaryFont: UIFont,
        primaryColor: UIColor,
        originalFont: UIFont,
        originalColor: UIColor,
        paragraphSpacing: CGFloat
    ) -> NSAttributedString {
        let originalStyle = NSMutableParagraphStyle()
        originalStyle.paragraphSpacing = paragraphSpacing
        let result = NSMutableAttributedString(
            string: "\(original)\n",
            attributes: [
                .font: originalFont,
                .foregroundColor: originalColor,
                .paragraphStyle: originalStyle,
            ]
        )
        result.append(NSAttributedString(
            string: translated,
            attributes: [
                .font: primaryFont,
                .foregroundColor: primaryColor,
            ]
        ))
        return result
    }

    @objc private func onTap() {
        guard let data = data else { return }
        data.onClicked(ClickContext(launcher: AppleUriLauncher(openUrl: OpenURLAction { [weak self] url in
            self?.onOpenURL?(url)
            return .handled
        })))
    }
}

private final class FeedArticleAccessibilityElement: UIAccessibilityElement {
    var onActivate: (() -> Void)?

    override func accessibilityActivate() -> Bool {
        guard let onActivate else { return false }
        onActivate()
        return true
    }
}

private extension CGSize {
    func ceilPositive() -> CGSize {
        CGSize(width: ceil(max(width, 0)), height: ceil(max(height, 0)))
    }
}

import UIKit
import Kingfisher
import FlareAppleUI
import KotlinSharedUI
import FlareAppleCore

extension UIView {
    func useSeparatorBorderColor() {
        updateSeparatorBorderColor()
        if #available(iOS 17.0, *) {
            registerForTraitChanges(UITraitCollection.systemTraitsAffectingColorAppearance) { (view: UIView, _) in
                view.updateSeparatorBorderColor()
            }
        }
    }

    private func updateSeparatorBorderColor() {
        layer.borderColor = UIColor.separator.resolvedColor(with: traitCollection).cgColor
    }
}

extension UILabel {
    func setPostText(_ text: String?, preferredContentSizeCategory: UIContentSizeCategory = FlareDynamicType.defaultContentSizeCategory,
                     fontSizeAdjustment: CGFloat = 0) {
        // Post sizing is driven by appearance; UIKit must not rescale it a second time.
        adjustsFontForContentSizeCategory = false
        if #available(iOS 17.0, *) {
            traitOverrides.preferredContentSizeCategory = preferredContentSizeCategory
        }
        let preferredFont = UIFont.preferredFont(forTextStyle: .body,
            compatibleWith: UITraitCollection(preferredContentSizeCategory: preferredContentSizeCategory))
        let bodyFont = fontSizeAdjustment == 0 ? preferredFont : preferredFont.withSize(preferredFont.pointSize + fontSizeAdjustment)
        font = bodyFont
        let paragraph = NSMutableParagraphStyle()
        paragraph.lineSpacing = bodyFont.leading + 1
        paragraph.alignment = textAlignment
        paragraph.lineBreakMode = lineBreakMode
        attributedText = text.map { NSAttributedString(string: $0, attributes: [.font: bodyFont, .paragraphStyle: paragraph]) }
    }
}

// MARK: - AvatarUIView
// Mirrors AvatarView.swift (NetworkImage + clipShape by avatarShape).
final class AvatarUIView: UIView {
    private let imageView: NetworkImageView = {
        let v = NetworkImageView()
        v.contentMode = .scaleAspectFill
        v.clipsToBounds = true
        v.backgroundColor = .secondarySystemBackground
        return v
    }()

    var avatarShape: AvatarShape = .circle {
        didSet { setNeedsLayout() }
    }

    override init(frame: CGRect) {
        super.init(frame: frame)
        addSubview(imageView)
    }
    required init(coder: NSCoder) { fatalError("init(coder:) not supported") }

    func set(media: UiMedia?) {
        imageView.setImage(media: media)
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        imageView.frame = bounds
        switch avatarShape {
        case .circle:
            imageView.layer.cornerRadius = min(bounds.width, bounds.height) / 2
        default:
            imageView.layer.cornerRadius = 8
        }
    }

    override func sizeThatFits(_ size: CGSize) -> CGSize {
        size
    }
}

// MARK: - DateTimeUILabel
// Mirrors DateTimeText.swift. For relative display we snapshot `data.relative`;
// SwiftUI's live-updating `Text(_:style:.relative)` would require a timer.
final class DateTimeUILabel: UILabel {
    var absoluteTimestamp: Bool = false
    var fullTime: Bool = false
    var postTextContentSizeCategory: UIContentSizeCategory?
    var postFontSizeAdjustment: CGFloat = 0
    private var nonPostAppearance: (font: UIFont, color: UIColor)?

    private static let fullFormatter: DateFormatter = {
        let f = DateFormatter()
        f.dateStyle = .long
        f.timeStyle = .short
        return f
    }()

    private static let dateOnlyFormatter: DateFormatter = {
        let f = DateFormatter()
        f.dateStyle = .medium
        f.timeStyle = .none
        return f
    }()

    override init(frame: CGRect) {
        super.init(frame: frame)
        font = .preferredFont(forTextStyle: .caption1)
        textColor = .secondaryLabel
        adjustsFontForContentSizeCategory = true
        numberOfLines = 1
        lineBreakMode = .byTruncatingTail
        setContentHuggingPriority(.required, for: .horizontal)
        setContentCompressionResistancePriority(.required, for: .horizontal)
    }
    required init?(coder: NSCoder) { fatalError("init(coder:) not supported") }

    func set(data: UiDateTime) {
        if postTextContentSizeCategory == nil, let appearance = nonPostAppearance {
            attributedText = nil
            adjustsFontForContentSizeCategory = true
            if #available(iOS 17.0, *) {
                traitOverrides.remove(UITraitPreferredContentSizeCategory.self)
            }
            font = appearance.font
            textColor = appearance.color
            nonPostAppearance = nil
        }
        guard let date = data.displayDate else {
            attributedText = nil
            text = nil
            return
        }
        if fullTime {
            text = Self.fullFormatter.string(from: date)
        } else if data.shouldShowFull {
            text = Self.dateOnlyFormatter.string(from: date)
        } else if absoluteTimestamp {
            text = data.absolute
        } else {
            text = data.relative
        }
        if let postTextContentSizeCategory {
            if nonPostAppearance == nil {
                nonPostAppearance = (font, textColor)
            }
            textColor = .flarePostSecondaryLabel
            setPostText(text, preferredContentSizeCategory: postTextContentSizeCategory,
                        fontSizeAdjustment: postFontSizeAdjustment)
        }
    }
}

// MARK: - FontAwesomeOpticalMetrics
// Static tight-glyph geometry derived from FontAwesome.xcassets symbol templates so
// UIKit can size native SF Symbols directly via SymbolConfiguration with zero caches.
struct FontAwesomeOpticalMetrics {
    // SF Symbol template Capline-S to Baseline-S ratio (70.459 / 100).
    static let symbolCapHeightRatio: CGFloat = 0.70459

    let aspectRatio: CGFloat
    let heightRatio: CGFloat

    func symbolConfiguration(forTargetHeight height: CGFloat) -> UIImage.SymbolConfiguration {
        let pointSize = max(height, 1) / (Self.symbolCapHeightRatio * heightRatio)
        return UIImage.SymbolConfiguration(pointSize: pointSize, weight: .regular, scale: .small)
    }

    func size(forTargetHeight height: CGFloat) -> CGSize {
        CGSize(width: height * aspectRatio, height: height)
    }
}

extension FontAwesomeIcon {
    var opticalMetrics: FontAwesomeOpticalMetrics {
        switch self {
        case .globe, .at, .circleExclamation:
            return FontAwesomeOpticalMetrics(aspectRatio: 1.0, heightRatio: 1.0)
        case .lock:
            return FontAwesomeOpticalMetrics(aspectRatio: 0.875, heightRatio: 1.0)
        case .lockOpen:
            return FontAwesomeOpticalMetrics(aspectRatio: 1.125, heightRatio: 1.0)
        case .tv, .robot:
            return FontAwesomeOpticalMetrics(aspectRatio: 1.25, heightRatio: 1.0)
        case .heart:
            return FontAwesomeOpticalMetrics(aspectRatio: 1.1709, heightRatio: 0.8540)
        case .language:
            return FontAwesomeOpticalMetrics(aspectRatio: 1.6667, heightRatio: 0.75)
        case .xTwitter:
            return FontAwesomeOpticalMetrics(aspectRatio: 1.1062, heightRatio: 0.8125)
        case .twitter:
            return FontAwesomeOpticalMetrics(aspectRatio: 1.2312, heightRatio: 0.8122)
        case .bluesky:
            return FontAwesomeOpticalMetrics(aspectRatio: 1.1369, heightRatio: 0.8744)
        case .mastodon:
            return FontAwesomeOpticalMetrics(aspectRatio: 0.9329, heightRatio: 0.8751)
        case .misskey:
            return FontAwesomeOpticalMetrics(aspectRatio: 1.4269, heightRatio: 0.8811)
        case .nostr:
            return FontAwesomeOpticalMetrics(aspectRatio: 1.0076, heightRatio: 1.0)
        case .pixiv, .squareRss:
            return FontAwesomeOpticalMetrics(aspectRatio: 1.0, heightRatio: 0.875)
        case .weibo:
            return FontAwesomeOpticalMetrics(aspectRatio: 1.2347, heightRatio: 0.8099)
        default:
            return FontAwesomeOpticalMetrics(aspectRatio: 1.0, heightRatio: 1.0)
        }
    }
}

// MARK: - StatusVisibilityImageView
// Mirrors StatusVisibilityView.swift — asset mapping per enum case.
final class StatusVisibilityImageView: UIImageView {
    private var currentVisibility: UiTimelineV2.PostVisibility?
    private var currentIcon: FontAwesomeIcon?
    private var configuredHeight: CGFloat?

    var preferredIconSize: CGSize {
        let height = configuredHeight ?? 11
        return (currentIcon ?? .globe).opticalMetrics.size(forTargetHeight: height)
    }

    convenience init() {
        self.init(frame: .zero)
    }

    override init(frame: CGRect) {
        super.init(frame: frame)
        contentMode = .scaleAspectFit
        setContentHuggingPriority(.required, for: .horizontal)
        setContentCompressionResistancePriority(.required, for: .horizontal)
        tintColor = .flarePostSecondaryLabel
        isAccessibilityElement = true
    }
    required init(coder: NSCoder) { fatalError("init(coder:) not supported") }

    func set(visibility: UiTimelineV2.PostVisibility, height: CGFloat? = nil) {
        guard currentVisibility != visibility || configuredHeight != height else { return }
        currentVisibility = visibility
        let icon: FontAwesomeIcon
        switch visibility {
        case .public:
            icon = .globe
            accessibilityLabel = String(localized: "status_visibility_public")
        case .home:
            icon = .lockOpen
            accessibilityLabel = String(localized: "status_visibility_unlisted")
        case .followers:
            icon = .lock
            accessibilityLabel = String(localized: "status_visibility_fans")
        case .specified:
            icon = .at
            accessibilityLabel = String(localized: "status_visibility_specified")
        case .channel:
            icon = .tv
            accessibilityLabel = String(localized: "channel_title")
        case .friends:
            icon = .heart
            accessibilityLabel = String(localized: "visibility_friends")
        case .selfOnly:
            icon = .lock
            accessibilityLabel = String(localized: "visibility_self")
        default:
            icon = .globe
            accessibilityLabel = String(localized: "status_visibility_public")
        }
        let iconChanged = currentIcon != icon
        currentIcon = icon
        configuredHeight = height
        if let height {
            contentMode = .center
            preferredSymbolConfiguration = icon.opticalMetrics.symbolConfiguration(forTargetHeight: height)
        } else {
            contentMode = .scaleAspectFit
            preferredSymbolConfiguration = nil
        }
        if iconChanged {
            image = UIImage(fontAwesome: icon)
        }
    }
}

// MARK: - UserOnelineUIView / UserCompatUIView
// Mirror UserOnelineView.swift / UserCompatView.swift.

final class UserOnelineUIView: UIView, ManualLayoutMeasurable, TimelineHeightProviding {
    private let showsAvatar: Bool
    let avatar = AvatarUIView()
    let name = RichTextUIView()
    let handleLabel: UILabel = {
        let l = UILabel()
        l.font = .preferredFont(forTextStyle: .caption1)
        l.textColor = .secondaryLabel
        l.adjustsFontForContentSizeCategory = true
        l.numberOfLines = 1
        l.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        return l
    }()
    private var trailingView: UIView?
    private var avatarSize: CGFloat = AvatarScaleRole.inline.baseSize
    private var bodyLineHeight: CGFloat = 0
    private var bodyAscender: CGFloat = 0

    var onTapped: (() -> Void)?

    init(showAvatar: Bool) {
        self.showsAvatar = showAvatar
        super.init(frame: .zero)
        name.lineLimit = 1
        name.setContentHuggingPriority(.required, for: .horizontal)
        name.setContentCompressionResistancePriority(UILayoutPriority(900), for: .horizontal)
        handleLabel.setContentHuggingPriority(.defaultLow, for: .horizontal)
        handleLabel.setContentCompressionResistancePriority(UILayoutPriority(100), for: .horizontal)

        if showAvatar {
            addSubview(avatar)
            let tap = UITapGestureRecognizer(target: self, action: #selector(onTapFired))
            avatar.isUserInteractionEnabled = true
            avatar.addGestureRecognizer(tap)
        }
        addSubview(name)
        addSubview(handleLabel)

    }
    required init(coder: NSCoder) { fatalError("init(coder:) not supported") }

    override func layoutSubviews() {
        super.layoutSubviews()
        layout(width: bounds.width, assignFrames: true)
    }

    override func sizeThatFits(_ size: CGSize) -> CGSize {
        CGSize(width: size.width, height: timelineHeight(for: size.width) ?? 0)
    }

    override var intrinsicContentSize: CGSize {
        CGSize(width: UIView.noIntrinsicMetric, height: preferredSingleLineHeight(width: bounds.width))
    }

    func timelineHeight(for width: CGFloat) -> CGFloat? {
        guard width.isFinite else { return nil }
        return preferredSingleLineHeight(width: width)
    }

    private func preferredSingleLineHeight(width: CGFloat) -> CGFloat {
        let nameHeight = name.singleLineContentSize().height
        let handleHeight = handleLabel.font?.lineHeight ?? 0
        let fittingWidth = width > 0 ? width : 1
        let trailingHeight = trailingView.map { $0.isHidden ? 0 : childHeight(of: $0, for: fittingWidth) } ?? 0
        let avatarHeight: CGFloat = showsAvatar ? avatarSize : 0
        return ceil(max(avatarHeight, nameHeight, handleHeight, trailingHeight))
    }

    override func systemLayoutSizeFitting(
        _ targetSize: CGSize,
        withHorizontalFittingPriority horizontalFittingPriority: UILayoutPriority,
        verticalFittingPriority: UILayoutPriority
    ) -> CGSize {
        let width = targetSize.width > 0 && targetSize.width.isFinite
            ? targetSize.width
            : (bounds.width > 0 ? bounds.width : 1)
        return CGSize(width: horizontalFittingPriority == .required ? width : UIView.noIntrinsicMetric,
                      height: preferredSingleLineHeight(width: width))
    }

    func configure(data: UiProfile, subtitle: String? = nil, trailing: UIView?, onClicked: (() -> Void)?,
                   preferredContentSizeCategory: UIContentSizeCategory = FlareDynamicType.defaultContentSizeCategory) {
        let bodyFont = UIFont.preferredFont(
            forTextStyle: .body,
            compatibleWith: UITraitCollection(preferredContentSizeCategory: preferredContentSizeCategory)
        )
        bodyLineHeight = bodyFont.lineHeight
        bodyAscender = bodyFont.ascender
        avatarSize = AvatarScaleRole.inline.scaledSize(for: preferredContentSizeCategory)
        avatar.set(media: data.avatar)
        name.configure(text: data.name, lineLimit: 1, isTextSelectionEnabled: false, onOpenURL: nil,
                       baseTextWeight: .bold, lineSpacing: 1, baseTextColor: .flarePostLabel,
                       preferredContentSizeCategory: preferredContentSizeCategory)
        handleLabel.textColor = .flarePostSecondaryLabel
        handleLabel.setPostText(subtitle ?? data.handle.display, preferredContentSizeCategory: preferredContentSizeCategory,
                                fontSizeAdjustment: -2)
        if trailingView !== trailing {
            trailingView?.removeFromSuperview()
            trailingView = trailing
            if let trailing {
                addSubview(trailing)
            }
        }
        if let trailing {
            trailing.setContentHuggingPriority(.required, for: .horizontal)
            trailing.setContentCompressionResistancePriority(.required, for: .horizontal)
        }
        onTapped = onClicked
        avatar.isAccessibilityElement = showsAvatar && onClicked != nil
        avatar.accessibilityLabel = openProfileAccessibilityLabel(handle: data.handle.display)
        invalidateIntrinsicContentSize()
        setNeedsLayout()
    }

    @objc private func onTapFired() { onTapped?() }

    @discardableResult
    private func layout(width: CGFloat, assignFrames: Bool) -> CGFloat {
        let rowHeight = preferredSingleLineHeight(width: width)
        let rowWidth = max(width, 1)
        let edgeSpacing: CGFloat = 4
        let nameSpacing: CGFloat = 4

        var leadingX: CGFloat = 0
        if showsAvatar {
            if assignFrames {
                let avatarY = ((rowHeight - avatarSize) / 2).rounded(.down)
                avatar.frame = CGRect(x: 0, y: avatarY, width: avatarSize, height: avatarSize)
            }
            leadingX = avatarSize + edgeSpacing
        }

        let trailingSize = preferredTrailingSize(height: rowHeight)
        if let trailing = trailingView, !trailing.isHidden, assignFrames {
            trailing.frame = CGRect(
                x: max(rowWidth - trailingSize.width, leadingX),
                y: (rowHeight - trailingSize.height) / 2,
                width: trailingSize.width,
                height: trailingSize.height
            ).integral
        }

        let trailingReserved = trailingSize.width > 0 ? trailingSize.width + edgeSpacing : 0
        let available = max(rowWidth - leadingX - trailingReserved, 1)
        let handleIntrinsic = handleLabel.sizeThatFits(CGSize(width: CGFloat.greatestFiniteMagnitude, height: rowHeight)).width
        let nameIntrinsic = name.singleLineContentSize().width
        let handleWidth: CGFloat
        let nameWidth: CGFloat
        if nameIntrinsic + nameSpacing + handleIntrinsic <= available {
            nameWidth = nameIntrinsic
            handleWidth = handleIntrinsic
        } else if nameIntrinsic < available {
            nameWidth = nameIntrinsic
            handleWidth = max(available - nameWidth - nameSpacing, 0)
        } else {
            nameWidth = available
            handleWidth = 0
        }

        if assignFrames {
            let nameHeight = childHeight(of: name, for: max(nameWidth, 1))
            name.frame = CGRect(x: leadingX, y: (rowHeight - nameHeight) / 2, width: max(nameWidth, 1), height: nameHeight).integral
            let handleHeight = handleLabel.font?.lineHeight ?? rowHeight
            let baselineY: CGFloat = if let handleFont = handleLabel.font, bodyLineHeight > 0 {
                name.frame.minY + max(0, (nameHeight - bodyLineHeight) / 2) + (bodyAscender - handleFont.ascender)
            } else {
                (rowHeight - handleHeight) / 2
            }
            let clampedHandleY = min(max(0, baselineY), max(0, rowHeight - handleHeight))
            handleLabel.frame = CGRect(
                x: name.frame.maxX + (handleWidth > 0 ? nameSpacing : 0),
                y: clampedHandleY,
                width: handleWidth,
                height: handleHeight
            ).integral
        }

        return rowHeight
    }

    private func preferredTrailingSize(height: CGFloat) -> CGSize {
        guard let trailing = trailingView, !trailing.isHidden else { return .zero }
        let trailingHeight = max(childHeight(of: trailing, for: CGFloat.greatestFiniteMagnitude), 1)
        let trailingWidth = childWidth(of: trailing, for: max(height, trailingHeight))
        return CGSize(width: trailingWidth, height: trailingHeight)
    }
}

final class UserCompatUIView: UIStackView {
    let avatar = AvatarUIView()
    let name = RichTextUIView()
    let handleLabel: UILabel = {
        let l = UILabel()
        l.font = .preferredFont(forTextStyle: .caption1)
        l.textColor = .secondaryLabel
        l.adjustsFontForContentSizeCategory = true
        l.numberOfLines = 1
        return l
    }()

    private let column = UIStackView()
    private let flexibleSpace = UIView()
    private let trailingContainer = UIStackView()
    private var avatarSizeConstraints: [NSLayoutConstraint] = []

    var onTapped: (() -> Void)?

    override init(frame: CGRect) {
        super.init(frame: frame)
        axis = .horizontal
        spacing = 8
        alignment = .center

        name.lineLimit = 1
        name.setContentHuggingPriority(.required, for: .horizontal)
        name.setContentCompressionResistancePriority(UILayoutPriority(900), for: .horizontal)
        handleLabel.setContentHuggingPriority(.defaultLow, for: .horizontal)
        handleLabel.setContentCompressionResistancePriority(UILayoutPriority(100), for: .horizontal)

        avatarSizeConstraints = [
            avatar.widthAnchor.constraint(equalToConstant: 44),
            avatar.heightAnchor.constraint(equalToConstant: 44),
        ]
        NSLayoutConstraint.activate(avatarSizeConstraints)
        addArrangedSubview(avatar)

        column.axis = .vertical
        column.alignment = .leading
        column.spacing = 0
        column.setContentHuggingPriority(.required, for: .horizontal)
        column.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        column.addArrangedSubview(name)
        column.addArrangedSubview(handleLabel)
        addArrangedSubview(column)

        flexibleSpace.setContentHuggingPriority(.defaultLow, for: .horizontal)
        flexibleSpace.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        addArrangedSubview(flexibleSpace)

        trailingContainer.axis = .horizontal
        trailingContainer.spacing = 8
        trailingContainer.alignment = .top
        trailingContainer.setContentHuggingPriority(.required, for: .horizontal)
        trailingContainer.setContentCompressionResistancePriority(.required, for: .horizontal)
        addArrangedSubview(trailingContainer)

        let avatarTap = UITapGestureRecognizer(target: self, action: #selector(onTapFired))
        avatar.isUserInteractionEnabled = true
        avatar.addGestureRecognizer(avatarTap)

        let colTap = UITapGestureRecognizer(target: self, action: #selector(onTapFired))
        column.isUserInteractionEnabled = true
        column.addGestureRecognizer(colTap)
    }
    required init(coder: NSCoder) { fatalError("init(coder:) not supported") }

    func configure(data: UiProfile, subtitle: String? = nil, trailing: UIView?, onClicked: (() -> Void)?,
                   postTextContentSizeCategory: UIContentSizeCategory? = nil,
                   contentSizeCategory: UIContentSizeCategory? = nil) {
        avatar.set(media: data.avatar)
        if let category = postTextContentSizeCategory {
            let avatarSize = AvatarScaleRole.post.scaledSize(for: category)
            avatarSizeConstraints.forEach { $0.constant = avatarSize }
            name.configure(text: data.name, lineLimit: 1, isTextSelectionEnabled: false, onOpenURL: nil,
                           baseTextWeight: .bold, lineSpacing: 1, baseTextColor: .flarePostLabel,
                           preferredContentSizeCategory: category)
            handleLabel.textColor = .flarePostSecondaryLabel
            handleLabel.setPostText(subtitle ?? data.handle.display, preferredContentSizeCategory: category,
                                    fontSizeAdjustment: -2)
        } else {
            let effectiveCategory = FlareDynamicType.normalized(contentSizeCategory ?? traitCollection.preferredContentSizeCategory)
            let avatarSize = AvatarScaleRole.standard.scaledSize(for: effectiveCategory)
            avatarSizeConstraints.forEach { $0.constant = avatarSize }
            name.configure(text: data.name, lineLimit: 1, isTextSelectionEnabled: false, onOpenURL: nil,
                           baseTextWeight: .bold, preferredContentSizeCategory: effectiveCategory)
            handleLabel.attributedText = nil
            handleLabel.adjustsFontForContentSizeCategory = contentSizeCategory == nil
            if contentSizeCategory != nil {
                if #available(iOS 17.0, *) {
                    handleLabel.traitOverrides.preferredContentSizeCategory = effectiveCategory
                }
                handleLabel.font = .preferredFont(
                    forTextStyle: .caption1,
                    compatibleWith: UITraitCollection(preferredContentSizeCategory: effectiveCategory)
                )
            } else {
                if #available(iOS 17.0, *) {
                    handleLabel.traitOverrides.remove(UITraitPreferredContentSizeCategory.self)
                }
                handleLabel.font = .preferredFont(forTextStyle: .caption1)
            }
            handleLabel.textColor = .secondaryLabel
            handleLabel.text = subtitle ?? data.handle.display
        }
        if let trailing = trailing {
            trailing.setContentHuggingPriority(.required, for: .horizontal)
            trailing.setContentCompressionResistancePriority(.required, for: .horizontal)
            trailingContainer.flareSyncArrangedSubviews([trailing])
        } else {
            trailingContainer.flareSyncArrangedSubviews([])
        }
        onTapped = onClicked
        avatar.isAccessibilityElement = onClicked != nil
        avatar.accessibilityLabel = openProfileAccessibilityLabel(handle: data.handle.display)
    }

    @objc private func onTapFired() { onTapped?() }
}

private final class StatusTopEndIconButton: UIButton {
    var minimumHitSize: CGFloat = 24

    private var hitBounds: CGRect {
        let dx = max(0, (minimumHitSize - bounds.width) / 2)
        let dy = max(0, (minimumHitSize - bounds.height) / 2)
        return bounds.insetBy(dx: -dx, dy: -dy)
    }

    override var accessibilityFrame: CGRect {
        get { UIAccessibility.convertToScreenCoordinates(hitBounds, in: self) }
        set { super.accessibilityFrame = newValue }
    }

    override func point(inside point: CGPoint, with event: UIEvent?) -> Bool {
        hitBounds.contains(point)
    }
}

// MARK: - StatusTopEndView
// Mirrors `topEndContent` in StatusView.swift — visibility + optional platform logo
// + timestamp + optional insight button in an HStack.
final class StatusTopEndView: UIView, ManualLayoutMeasurable, TimelineHeightProviding {
    private let visibility = StatusVisibilityImageView()
    private let platformLogo = UIImageView()
    private var platformIcon: IconType?
    private var platformSymbolIcon: FontAwesomeIcon?
    private var configuredPlatformHeight: CGFloat = 0
    private let time = DateTimeUILabel()
    private let insightButton = StatusTopEndIconButton(type: .system)
    private var configuredInsightHeight: CGFloat = 0
    private let editButton = UIButton(type: .system)
    private let manageButton = UIButton(type: .system)
    private let screenshotButton = UIButton(type: .system)
    private var onInsightTapped: (() -> Void)?
    private var onEditTapped: (() -> Void)?
    private var onManageTapped: (() -> Void)?
    private var onScreenshotTapped: (() -> Void)?
    private var iconHeight: CGFloat = 11

    private func applyPlatformSymbol(_ icon: UiIcon) {
        let faIcon = icon.fontAwesomeIcon
        let iconChanged = platformSymbolIcon != faIcon
        platformSymbolIcon = faIcon
        platformLogo.contentMode = .center
        platformLogo.preferredSymbolConfiguration =
            faIcon.opticalMetrics.symbolConfiguration(forTargetHeight: iconHeight)
        if iconChanged {
            platformLogo.image = UIImage(fontAwesome: faIcon)
        }
    }

    private func setPlatformIcon(_ icon: IconType?) {
        if platformIcon == icon && (icon == nil || configuredPlatformHeight == iconHeight) {
            return
        }
        if platformIcon is IconType.Url { platformLogo.cancelMediaLoad() }
        platformIcon = icon
        configuredPlatformHeight = iconHeight
        guard let icon else {
            platformSymbolIcon = nil
            platformLogo.preferredSymbolConfiguration = nil
            platformLogo.image = nil
            return
        }
        switch onEnum(of: icon) {
        case .material(let material):
            applyPlatformSymbol(material.icon)
        case .mixed(let mixed):
            applyPlatformSymbol(mixed.icon)
        case .url(let url):
            platformSymbolIcon = nil
            platformLogo.contentMode = .scaleAspectFit
            platformLogo.preferredSymbolConfiguration = nil
            let scale = max(traitCollection.displayScale, 2)
            platformLogo.setMedia(
                UiMediaImage(url: url.url, proxy: ProxyRef.Global.shared),
                options: [
                    .processor(ImageDownsamplingProcessor(pixelSize: CGSize(width: iconHeight * scale, height: iconHeight * scale), fillsBounds: false)),
                    .scaleFactor(scale), .backgroundDecode, .asyncCacheTypeCheck,
                ]
            )
        default:
            platformSymbolIcon = nil
            platformLogo.preferredSymbolConfiguration = nil
            platformLogo.image = nil
        }
    }

    override init(frame: CGRect) {
        super.init(frame: frame)
        setContentHuggingPriority(.required, for: .horizontal)
        setContentCompressionResistancePriority(.required, for: .horizontal)
        platformLogo.contentMode = .center
        platformLogo.tintColor = .flarePostSecondaryLabel
        platformLogo.setContentHuggingPriority(.required, for: .horizontal)
        platformLogo.setContentCompressionResistancePriority(.required, for: .horizontal)
        insightButton.tintColor = .flarePostSecondaryLabel
        insightButton.setImage(UIImage(fontAwesome: .robot), for: .normal)
        insightButton.imageView?.contentMode = .center
        insightButton.contentHorizontalAlignment = .fill
        insightButton.contentVerticalAlignment = .fill
        insightButton.accessibilityLabel = String(localized: "status_insight_title")
        insightButton.addAction(
            UIAction { [weak self] _ in
                self?.onInsightTapped?()
            },
            for: .touchUpInside
        )
        insightButton.setContentHuggingPriority(.required, for: .horizontal)
        insightButton.setContentCompressionResistancePriority(.required, for: .horizontal)
        // 自己发的帖子：时间后面多一个「编辑」和「更多」。
        // 编辑只有毛象 / Misskey 才有 —— 这两个平台的服务端支持改正文，
        // 所有官方和第三方客户端都带，没有它打错字只能删了重发。
        editButton.tintColor = .secondaryLabel
        editButton.setImage(UIImage(fontAwesome: .penToSquare), for: .normal)
        editButton.imageView?.contentMode = .scaleAspectFit
        editButton.accessibilityLabel = String(localized: "status_manage_edit")
        editButton.addAction(
            UIAction { [weak self] _ in
                self?.onEditTapped?()
            },
            for: .touchUpInside
        )
        editButton.setContentHuggingPriority(.required, for: .horizontal)
        editButton.setContentCompressionResistancePriority(.required, for: .horizontal)
        editButton.isHidden = true
        manageButton.tintColor = .secondaryLabel
        manageButton.setImage(UIImage(fontAwesome: .ellipsis), for: .normal)
        manageButton.imageView?.contentMode = .scaleAspectFit
        manageButton.accessibilityLabel = String(localized: "status_manage_title")
        manageButton.addAction(
            UIAction { [weak self] _ in
                self?.onManageTapped?()
            },
            for: .touchUpInside
        )
        manageButton.setContentHuggingPriority(.required, for: .horizontal)
        manageButton.setContentCompressionResistancePriority(.required, for: .horizontal)
        manageButton.isHidden = true
        // 右上角「截图」小图标：点它直接对该帖生成并保存长图（所有平台通用）。
        screenshotButton.tintColor = .secondaryLabel
        screenshotButton.setImage(UIImage(systemName: "camera", withConfiguration: UIImage.SymbolConfiguration(pointSize: 11, weight: .regular)), for: .normal)
        screenshotButton.imageView?.contentMode = .scaleAspectFit
        screenshotButton.accessibilityLabel = String(localized: "截图")
        screenshotButton.addAction(
            UIAction { [weak self] _ in
                self?.onScreenshotTapped?()
            },
            for: .touchUpInside
        )
        screenshotButton.setContentHuggingPriority(.required, for: .horizontal)
        screenshotButton.setContentCompressionResistancePriority(.required, for: .horizontal)
        addSubview(visibility)
        addSubview(platformLogo)
        addSubview(time)
        addSubview(insightButton)
        addSubview(editButton)
        addSubview(manageButton)
        addSubview(screenshotButton)
    }
    required init(coder: NSCoder) { fatalError("init(coder:) not supported") }

    override func point(inside point: CGPoint, with event: UIEvent?) -> Bool {
        if super.point(inside: point, with: event) { return true }
        guard !insightButton.isHidden, insightButton.isUserInteractionEnabled else { return false }
        return insightButton.point(inside: convert(point, to: insightButton), with: event)
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        layout(width: bounds.width, assignFrames: true)
    }

    override func sizeThatFits(_ size: CGSize) -> CGSize {
        let preferred = preferredSize()
        let width = size.width.isFinite && size.width < CGFloat.greatestFiniteMagnitude / 2 ? size.width : preferred.width
        return CGSize(width: width, height: preferred.height)
    }

    override var intrinsicContentSize: CGSize {
        preferredSize()
    }

    func timelineHeight(for width: CGFloat) -> CGFloat? {
        guard width.isFinite else { return nil }
        return preferredSingleLineHeight()
    }

    private func preferredSingleLineHeight() -> CGFloat {
        var height: CGFloat = 0
        if !visibility.isHidden {
            height = max(height, iconHeight)
        }
        if !platformLogo.isHidden {
            height = max(height, iconHeight)
        }
        if !time.isHidden {
            height = max(height, time.font?.lineHeight ?? 0)
        }
        if !insightButton.isHidden {
            height = max(height, iconHeight)
        }
        if !editButton.isHidden {
            height = max(height, 18)
        }
        if !manageButton.isHidden {
            height = max(height, 18)
        }
        if !screenshotButton.isHidden {
            height = max(height, 18)
        }
        return ceil(height)
    }

    override func systemLayoutSizeFitting(
        _ targetSize: CGSize,
        withHorizontalFittingPriority horizontalFittingPriority: UILayoutPriority,
        verticalFittingPriority: UILayoutPriority
    ) -> CGSize {
        let width = targetSize.width > 0 && targetSize.width.isFinite
            ? targetSize.width
            : preferredSize().width
        return CGSize(width: horizontalFittingPriority == .required ? width : UIView.noIntrinsicMetric,
                      height: preferredSingleLineHeight())
    }

    func configure(
        post: UiTimelineV2.Post,
        showPlatformLogo: Bool,
        absoluteTimestamp: Bool,
        isDetail: Bool,
        showAgentInsight: Bool,
        showEditButton: Bool = false,
        showManageButton: Bool = false,
        onInsightTapped: (() -> Void)?,
        onEditTapped: (() -> Void)? = nil,
        onManageTapped: (() -> Void)? = nil,
        showScreenshotButton: Bool = true,
        onScreenshotTapped: (() -> Void)? = nil,
        preferredContentSizeCategory: UIContentSizeCategory = FlareDynamicType.defaultContentSizeCategory
    ) {
        self.onInsightTapped = onInsightTapped
        self.onEditTapped = onEditTapped
        self.onManageTapped = onManageTapped
        self.onScreenshotTapped = onScreenshotTapped
        screenshotButton.isHidden = !showScreenshotButton
        let fontSizeAdjustment: CGFloat = -2
        let bodyFont = UIFont.preferredFont(forTextStyle: .body,
            compatibleWith: UITraitCollection(preferredContentSizeCategory: preferredContentSizeCategory))
        let topEndFont = bodyFont.withSize(bodyFont.pointSize + fontSizeAdjustment)
        iconHeight = topEndFont.capHeight
        if let v = post.visibility {
            visibility.isHidden = false
            visibility.set(visibility: v, height: iconHeight)
        } else {
            visibility.isHidden = true
        }

        if showPlatformLogo {
            platformLogo.isHidden = false
            setPlatformIcon(post.platformIcon)
            platformLogo.isAccessibilityElement = true
            platformLogo.accessibilityLabel = String(
                format: String(localized: "status_platform", defaultValue: "Platform: %@"),
                post.platformId
            )
        } else {
            setPlatformIcon(nil)
            platformLogo.isHidden = true
            platformLogo.isAccessibilityElement = false
            platformLogo.accessibilityLabel = nil
        }

        if isDetail {
            time.isHidden = true
        } else {
            time.isHidden = false
            time.postTextContentSizeCategory = preferredContentSizeCategory
            time.postFontSizeAdjustment = fontSizeAdjustment
            time.absoluteTimestamp = absoluteTimestamp
            time.fullTime = false
            time.set(data: post.createdAt)
        }
        insightButton.isHidden = !showAgentInsight
        editButton.isHidden = !showEditButton
        manageButton.isHidden = !showManageButton
        if showAgentInsight, configuredInsightHeight != iconHeight {
            configuredInsightHeight = iconHeight
            let robotMetrics = FontAwesomeIcon.robot.opticalMetrics
            insightButton.setPreferredSymbolConfiguration(
                robotMetrics.symbolConfiguration(forTargetHeight: iconHeight),
                forImageIn: .normal
            )
            let robotSize = robotMetrics.size(forTargetHeight: iconHeight)
            insightButton.minimumHitSize = max(24, max(robotSize.width, iconHeight) + 4)
        }
        invalidateIntrinsicContentSize()
        setNeedsLayout()
    }

    @discardableResult
    private func layout(width: CGFloat, assignFrames: Bool) -> CGFloat {
        let height = preferredSingleLineHeight()
        let items = visibleItems()
        var x: CGFloat = 0
        for (index, item) in items.enumerated() {
            let size = item.size
            if assignFrames {
                item.view.frame = CGRect(x: x, y: (height - size.height) / 2, width: size.width, height: size.height)
            }
            x += size.width
            if index < items.count - 1 {
                x += 4
            }
        }
        return height
    }

    private func preferredSize() -> CGSize {
        let items = visibleItems()
        let width = items.reduce(CGFloat(0)) { partial, item in
            partial + item.size.width
        } + CGFloat(max(items.count - 1, 0)) * 4
        return CGSize(width: ceil(width), height: preferredSingleLineHeight())
    }

    private func visibleItems() -> [(view: UIView, size: CGSize)] {
        var items: [(UIView, CGSize)] = []
        if !visibility.isHidden {
            items.append((visibility, visibility.preferredIconSize))
        }
        if !platformLogo.isHidden {
            let size = platformSymbolIcon.map { $0.opticalMetrics.size(forTargetHeight: iconHeight) }
                ?? CGSize(width: iconHeight, height: iconHeight)
            items.append((platformLogo, size))
        }
        if !screenshotButton.isHidden {
            // 视觉上缩到与 🔒 锁/m 徽章完全等高（16×16）；点中热区也收到 16×16，避免比相邻图标大一圈。
            items.append((screenshotButton, CGSize(width: 16, height: 16)))
        }
        if !time.isHidden {
            let size = time.sizeThatFits(CGSize(width: CGFloat.greatestFiniteMagnitude, height: CGFloat.greatestFiniteMagnitude))
            items.append((time, CGSize(width: ceil(size.width), height: ceil(size.height))))
        }
        if !insightButton.isHidden {
            items.append((insightButton, FontAwesomeIcon.robot.opticalMetrics.size(forTargetHeight: iconHeight)))
        }
        if !editButton.isHidden {
            // 同上，热区放宽到 26×18。
            items.append((editButton, CGSize(width: 26, height: 18)))
        }
        if !manageButton.isHidden {
            // 比图标本身宽一点：18pt 宽的可点区域在手机上很难点中，
            // 用户会以为「点了没反应」。
            items.append((manageButton, CGSize(width: 28, height: 18)))
        }
        return items
    }
}

import UIKit
import SwiftUI
import KotlinSharedUI
import FlareAppleCore
import FlareAppleUI

/// UIKit port of the SwiftUI `ReplyPreviewView` used inside `StatusUIKitView`.
///
/// Height is measured synchronously through `timelineHeight(for:)`, so the
/// containing cell never depends on an asynchronous SwiftUI size report.
final class ReplyPreviewUIView: UIView, TimelineHeightProviding {
    struct Configuration: Equatable {
        var showMedia: Bool
        var showSensitiveContent: Bool
        var expandContentWarning: Bool
        var showOriginalWithTranslation: Bool
        var showTranslate: Bool = true
        var absoluteTimestamp: Bool
        var postLineSpacing: PostLineSpacing
        var avatarShape: AvatarShape
        var preferredContentSizeCategory: UIContentSizeCategory
    }

    fileprivate static func typography(for category: UIContentSizeCategory) -> (body: UIFont, secondary: UIFont) {
        let normalized = FlareDynamicType.normalized(category)
        let traits = UITraitCollection(preferredContentSizeCategory: normalized)
        let body = UIFont.preferredFont(forTextStyle: .body, compatibleWith: traits)
        let secondary = body.withSize(max(body.pointSize - 2, 1))
        return (body, secondary)
    }

    private static let leadingPadding: CGFloat = 12
    private static let verticalPadding: CGFloat = 2
    private static let rowSpacing: CGFloat = 6
    private static let actionVerticalPadding: CGFloat = 4

    var onOpenURL: ((URL) -> Void)?
    /// Called after a local toggle (inline expansion or content warning) changed the height.
    var onLocalHeightChanged: (() -> Void)?

    private let separator = UIView()
    private let actionButton = UIButton(type: .system)
    private var rowsByKey: [String: ReplyPreviewRowView] = [:]
    private var visibleRows: [ReplyPreviewRowView] = []
    private var preview: UiTimelineV2.ReplyPreview?
    private var configuration: Configuration?
    private var ownerKey: String?
    private var expanded = false
    private var revealedWarnings: [String: StatusReadingContent] = [:]

    override init(frame: CGRect) {
        super.init(frame: frame)
        separator.backgroundColor = .separator
        separator.isUserInteractionEnabled = false
        separator.isAccessibilityElement = false
        addSubview(separator)

        actionButton.contentHorizontalAlignment = .leading
        actionButton.addAction(UIAction { [weak self] _ in self?.onActionTapped() }, for: .primaryActionTriggered)
        addSubview(actionButton)
    }

    required init?(coder: NSCoder) { fatalError("init(coder:) not supported") }

    /// - Parameter ownerKey: Identity of the post that owns the preview; local
    ///   expansion state resets when it changes, like SwiftUI's `.id(_:)`.
    func configure(preview: UiTimelineV2.ReplyPreview, ownerKey: String, configuration: Configuration) {
        if self.ownerKey != ownerKey {
            self.ownerKey = ownerKey
            expanded = false
            revealedWarnings = [:]
        }
        self.preview = preview
        self.configuration = configuration
        rebuild()
    }

    func prepareForReuse() {
        preview = nil
        configuration = nil
        ownerKey = nil
        expanded = false
        revealedWarnings = [:]
        visibleRows.forEach { $0.removeFromSuperview() }
        visibleRows = []
        rowsByKey = [:]
    }

    private var isExpanded: Bool {
        expanded && preview?.canExpandInline == true
    }

    private func rebuild() {
        guard let preview, let configuration else { return }
        let target = preview.target as? ClickEventDeeplink
        let allItems = Array(preview.items)
        let items = isExpanded ? allItems : Array(allItems.prefix(Int(preview.collapsedItemCount)))

        var nextRows: [String: ReplyPreviewRowView] = [:]
        var desired: [ReplyPreviewRowView] = []
        for reply in items {
            let key = reply.stableItemKey
            guard nextRows[key] == nil else { continue }
            let row = rowsByKey[key] ?? ReplyPreviewRowView()
            let readingContent = StatusReadingContent(reply)
            row.configure(
                reply: reply,
                limitText: target != nil,
                warningRevealed: revealedWarnings[key] == readingContent,
                configuration: configuration,
                onOpenURL: { [weak self] url in self?.onOpenURL?(url) },
                onToggleWarning: { [weak self] in self?.toggleWarning(key: key, content: readingContent) }
            )
            nextRows[key] = row
            desired.append(row)
        }
        rowsByKey = nextRows
        for row in visibleRows where !desired.contains(where: { $0 === row }) {
            row.removeFromSuperview()
        }
        for row in desired where row.superview !== self {
            addSubview(row)
        }
        visibleRows = desired
        separator.isHidden = desired.isEmpty

        if target != nil || preview.canExpandInline {
            actionButton.isHidden = false
            let (_, secondaryFont) = Self.typography(for: configuration.preferredContentSizeCategory)
            let title = actionTitle(preview: preview, hasTarget: target != nil)
            actionButton.setAttributedTitle(NSAttributedString(string: title, attributes: [
                .font: UIFont.systemFont(ofSize: secondaryFont.pointSize, weight: .medium),
                .foregroundColor: UIColor.tintColor,
            ]), for: .normal)
            actionButton.accessibilityLabel = title
        } else {
            actionButton.isHidden = true
        }

        invalidateIntrinsicContentSize()
        setNeedsLayout()
    }

    private func actionTitle(preview: UiTimelineV2.ReplyPreview, hasTarget: Bool) -> String {
        if isExpanded {
            return String(localized: "mastodon_item_show_less")
        } else if let count = preview.actionCount {
            return String(localized: "reply_preview_view_all_count \(count.int64Value)")
        } else if hasTarget {
            return String(localized: "reply_preview_view_all")
        } else {
            return String(localized: "reply_preview_show_more")
        }
    }

    private func onActionTapped() {
        guard let preview else { return }
        if let target = preview.target as? ClickEventDeeplink {
            if let url = URL(string: target.url) { onOpenURL?(url) }
        } else if preview.canExpandInline {
            expanded.toggle()
            rebuild()
            onLocalHeightChanged?()
        }
    }

    private func toggleWarning(key: String, content: StatusReadingContent) {
        if revealedWarnings[key] == content {
            revealedWarnings[key] = nil
        } else {
            revealedWarnings[key] = content
        }
        rebuild()
        onLocalHeightChanged?()
    }

    // MARK: - Layout

    override func layoutSubviews() {
        super.layoutSubviews()
        performLayout(width: bounds.width, assignFrames: true)
    }

    override func sizeThatFits(_ size: CGSize) -> CGSize {
        CGSize(width: size.width, height: timelineHeight(for: size.width) ?? 0)
    }

    func timelineHeight(for width: CGFloat) -> CGFloat? {
        guard width.isFinite, width > 0 else { return nil }
        return ceil(performLayout(width: width, assignFrames: false))
    }

    @discardableResult
    private func performLayout(width: CGFloat, assignFrames: Bool) -> CGFloat {
        let contentX = Self.leadingPadding
        let contentWidth = max(width - contentX, 1)
        var y = Self.verticalPadding
        var hasPrevious = false
        for row in visibleRows {
            if hasPrevious { y += Self.rowSpacing }
            let h = row.height(for: contentWidth)
            if assignFrames { row.frame = CGRect(x: contentX, y: y, width: contentWidth, height: h) }
            y += h
            hasPrevious = true
        }
        if !actionButton.isHidden {
            if hasPrevious { y += Self.rowSpacing }
            let titleSize = actionButton.attributedTitle(for: .normal)?.size() ?? .zero
            let h = ceil(titleSize.height) + Self.actionVerticalPadding * 2
            if assignFrames {
                actionButton.frame = CGRect(x: contentX, y: y, width: min(ceil(titleSize.width), contentWidth), height: h)
            }
            y += h
        }
        y += Self.verticalPadding
        if assignFrames {
            separator.frame = CGRect(x: 0, y: 0, width: 1, height: y)
        }
        return y
    }
}

// MARK: - Row

private final class ReplyPreviewRowView: UIView, UIGestureRecognizerDelegate {
    private static let headerSpacing: CGFloat = 6
    private static let nameSpacing: CGFloat = 4
    private static let columnSpacing: CGFloat = 2
    private static let thumbnailSize: CGFloat = 42
    private static let thumbnailSpacing: CGFloat = 8
    private static let toggleVerticalPadding: CGFloat = 4

    private let avatar = AvatarUIView()
    private let nameView = RichTextUIView()
    private let subtitleLabel = UILabel()
    private let translationBar = TranslationBarUIView()
    private let bilingualDivider = BilingualDividerUIView()
    private var bodyViews: [RichTextUIView] = []
    private let warningToggle = UIButton(type: .system)
    private let dateLabel = DateTimeUILabel()
    private let thumbnail = NetworkImageView()

    private var reply: UiTimelineV2.Post?
    private var avatarSize: CGFloat = AvatarScaleRole.inline.baseSize
    private var hasUser = false
    private var activeBodyCount = 0
    private var showsToggle = false
    private var showsDate = false
    private var showsThumbnail = false
    private var onOpenURL: ((URL) -> Void)?
    private var onToggleWarning: (() -> Void)?
    private lazy var tap: UITapGestureRecognizer = {
        let tap = UITapGestureRecognizer(target: self, action: #selector(onRowTapped))
        tap.cancelsTouchesInView = false
        tap.delegate = self
        return tap
    }()

    override init(frame: CGRect) {
        super.init(frame: frame)
        avatar.isAccessibilityElement = false
        addSubview(avatar)
        nameView.lineLimit = 1
        addSubview(nameView)
        subtitleLabel.numberOfLines = 1
        subtitleLabel.lineBreakMode = .byTruncatingTail
        subtitleLabel.textColor = .flarePostSecondaryLabel
        addSubview(subtitleLabel)
        translationBar.isHidden = true
        addSubview(translationBar)
        bilingualDivider.isHidden = true
        addSubview(bilingualDivider)

        warningToggle.contentHorizontalAlignment = .leading
        warningToggle.addAction(UIAction { [weak self] _ in self?.onToggleWarning?() }, for: .primaryActionTriggered)
        addSubview(warningToggle)

        dateLabel.textColor = .flarePostSecondaryLabel
        dateLabel.adjustsFontForContentSizeCategory = false
        addSubview(dateLabel)

        thumbnail.contentMode = .scaleAspectFill
        thumbnail.clipsToBounds = true
        thumbnail.layer.cornerRadius = 6
        thumbnail.layer.cornerCurve = .continuous
        thumbnail.backgroundColor = .secondarySystemBackground
        addSubview(thumbnail)

        addGestureRecognizer(tap)
    }

    required init?(coder: NSCoder) { fatalError("init(coder:) not supported") }

    // swiftlint:disable:next function_parameter_count
    func configure(
        reply: UiTimelineV2.Post,
        limitText: Bool,
        warningRevealed: Bool,
        configuration: ReplyPreviewUIView.Configuration,
        onOpenURL: @escaping (URL) -> Void,
        onToggleWarning: @escaping () -> Void
    ) {
        self.reply = reply
        self.onOpenURL = onOpenURL
        self.onToggleWarning = onToggleWarning
        let category = FlareDynamicType.normalized(configuration.preferredContentSizeCategory)
        avatarSize = AvatarScaleRole.inline.scaledSize(for: category)
        let (bodyFont, secondaryFont) = ReplyPreviewUIView.typography(for: category)

        // Header
        if let user = reply.user {
            hasUser = true
            avatar.isHidden = false
            nameView.isHidden = false
            avatar.avatarShape = configuration.avatarShape
            avatar.set(media: user.avatar)
            nameView.configure(
                text: user.name,
                lineLimit: 1,
                isTextSelectionEnabled: false,
                onOpenURL: nil,
                baseTextStyle: .body,
                baseTextWeight: .semibold,
                baseTextColor: .flarePostLabel,
                preferredContentSizeCategory: category
            )
            let subtitle = reply.authorSubtitle.trimmingCharacters(in: .whitespacesAndNewlines)
            subtitleLabel.font = secondaryFont
            subtitleLabel.text = subtitle.isEmpty ? nil : reply.authorSubtitle
            subtitleLabel.isHidden = subtitle.isEmpty
        } else {
            hasUser = false
            avatar.isHidden = true
            nameView.isHidden = true
            subtitleLabel.isHidden = true
        }

        // Translation bar (directly below header and above body text)
        if configuration.showTranslate, let bar = reply.translationBar {
            translationBar.isHidden = false
            translationBar.configure(
                state: bar,
                preferredContentSizeCategory: category,
                animationIdentity: reply.stableItemKey
            ) { [weak self] in
                ClickContextKt.onClicked(bar.clickEvent)(
                    ClickContext(launcher: AppleUriLauncher(openUrl: OpenURLAction { [weak self] url in
                        self?.onOpenURL?(url)
                        return .handled
                    }))
                )
            }
        } else {
            translationBar.reset()
            translationBar.isHidden = true
        }

        // Body / content warning
        let translated = reply.translationDisplayState == .translated
        let warnings: [StatusTextContent<UiRichText>] = if let warning = reply.contentWarning {
            StatusTextContent.visible(
                original: warning.original,
                translation: warning.translation,
                translationDisplayed: translated,
                showOriginalWithTranslation: configuration.showOriginalWithTranslation
            ).filter { !$0.text.isEmpty }
        } else {
            []
        }
        let canRevealWarning = !configuration.expandContentWarning && !warnings.isEmpty
        let bodyVisible = !canRevealWarning || warningRevealed
        let contents = bodyVisible
            ? StatusTextContent.visible(
                original: reply.content.original,
                translation: reply.content.translation,
                translationDisplayed: translated,
                showOriginalWithTranslation: configuration.showOriginalWithTranslation
            ).filter { !$0.text.isEmpty }
            : warnings
        let lineSpacing = configuration.postLineSpacing.richTextLineSpacing(fontSize: bodyFont.pointSize)
        let isBilingual = contents.count > 1
        bilingualDivider.isHidden = !isBilingual
        while bodyViews.count < contents.count {
            let view = RichTextUIView()
            bodyViews.append(view)
            addSubview(view)
        }
        for (index, view) in bodyViews.enumerated() {
            guard index < contents.count else {
                view.isHidden = true
                continue
            }
            let isOriginalInBilingual = isBilingual && index == 0
            view.isHidden = false
            view.configure(
                text: contents[index].text,
                lineLimit: limitText ? 3 : nil,
                isTextSelectionEnabled: false,
                onOpenURL: onOpenURL,
                baseTextStyle: .body,
                fontSizeAdjustment: isOriginalInBilingual ? -1 : 0,
                lineSpacing: lineSpacing,
                baseTextColor: isOriginalInBilingual ? .flarePostSecondaryLabel : .flarePostLabel,
                preferredContentSizeCategory: category
            )
        }
        activeBodyCount = contents.count

        showsToggle = canRevealWarning
        warningToggle.isHidden = !canRevealWarning
        if canRevealWarning {
            let title = warningRevealed
                ? String(localized: "mastodon_item_show_less")
                : String(localized: "mastodon_item_show_more")
            warningToggle.setAttributedTitle(NSAttributedString(string: title, attributes: [
                .font: UIFont.systemFont(ofSize: bodyFont.pointSize, weight: .semibold),
                .foregroundColor: UIColor.tintColor,
            ]), for: .normal)
        }

        // Timestamp; abridged replies without a real date hide it, like `DateTimeText`.
        dateLabel.absoluteTimestamp = configuration.absoluteTimestamp
        dateLabel.font = secondaryFont
        dateLabel.set(data: reply.createdAt)
        showsDate = !(dateLabel.text?.isEmpty ?? true)
        dateLabel.isHidden = !showsDate

        // Thumbnail
        let image: UiMediaImage? = bodyVisible && configuration.showMedia &&
            (configuration.showSensitiveContent || !reply.sensitive)
            ? reply.images.compactMap { $0 as? UiMediaImage }
                .first { configuration.showSensitiveContent || !$0.sensitive }
            : nil
        showsThumbnail = image != nil
        thumbnail.isHidden = image == nil
        if let image {
            thumbnail.setImage(media: image.preview ?? image)
            let altText = image.description_?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            thumbnail.isAccessibilityElement = !altText.isEmpty
            thumbnail.accessibilityLabel = altText.isEmpty ? nil : altText
        } else {
            thumbnail.cancelImageLoad()
        }

        let clickable = reply.clickEvent is ClickEventDeeplink
        tap.isEnabled = clickable
        accessibilityTraits = clickable ? .button : []
        setNeedsLayout()
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        layout(width: bounds.width, assignFrames: true)
    }

    func height(for width: CGFloat) -> CGFloat {
        ceil(layout(width: width, assignFrames: false))
    }

    @discardableResult
    private func layout(width: CGFloat, assignFrames: Bool) -> CGFloat {
        let columnWidth = max(width - (showsThumbnail ? Self.thumbnailSize + Self.thumbnailSpacing : 0), 1)
        var y: CGFloat = 0
        var hasPrevious = false
        func advance() {
            if hasPrevious { y += Self.columnSpacing }
            hasPrevious = true
        }

        if hasUser {
            advance()
            let nameSize = nameView.singleLineContentSize()
            let subtitleFont = subtitleLabel.font ?? .preferredFont(forTextStyle: .body)
            let subtitleHeight = subtitleLabel.isHidden ? 0 : ceil(subtitleFont.lineHeight)
            let rowHeight = ceil(max(avatarSize, nameSize.height, subtitleHeight))
            if assignFrames {
                let avatarY = y + ((rowHeight - avatarSize) / 2).rounded(.down)
                avatar.frame = CGRect(x: 0, y: avatarY, width: avatarSize, height: avatarSize)
                let textX = avatarSize + Self.headerSpacing
                let available = max(columnWidth - textX, 1)
                let subtitleWidth = subtitleLabel.isHidden ? 0 : ceil(subtitleLabel.sizeThatFits(
                    CGSize(width: CGFloat.greatestFiniteMagnitude, height: rowHeight)
                ).width)
                let nameWidth = min(ceil(nameSize.width), available)
                // Align baselines approximately by centering both runs in the row.
                nameView.frame = CGRect(x: textX, y: y + (rowHeight - nameSize.height) / 2,
                                        width: nameWidth, height: ceil(nameSize.height))
                let subtitleX = textX + nameWidth + Self.nameSpacing
                subtitleLabel.frame = CGRect(
                    x: subtitleX,
                    y: y + (rowHeight - subtitleHeight) / 2,
                    width: max(min(subtitleWidth, columnWidth - subtitleX), 0),
                    height: subtitleHeight
                )
            }
            y += rowHeight
        }

        if !translationBar.isHidden {
            if hasPrevious { y += 6 }
            hasPrevious = true
            let h = childHeight(of: translationBar, for: columnWidth)
            if assignFrames { translationBar.frame = CGRect(x: 0, y: y, width: columnWidth, height: h) }
            y += h
        }

        for (index, view) in bodyViews.prefix(activeBodyCount).enumerated() {
            advance()
            let h = childHeight(of: view, for: columnWidth)
            if assignFrames { view.frame = CGRect(x: 0, y: y, width: columnWidth, height: h) }
            y += h
            if index == 0 && !bilingualDivider.isHidden {
                y += 4
                let dividerHeight = BilingualStyleMetrics.dividerHeight
                if assignFrames {
                    bilingualDivider.frame = CGRect(
                        x: 0,
                        y: y,
                        width: min(BilingualStyleMetrics.dividerWidth, columnWidth),
                        height: dividerHeight
                    )
                }
                y += dividerHeight + 2
            }
        }

        if showsToggle {
            advance()
            let titleSize = warningToggle.attributedTitle(for: .normal)?.size() ?? .zero
            let h = ceil(titleSize.height) + Self.toggleVerticalPadding * 2
            if assignFrames {
                warningToggle.frame = CGRect(x: 0, y: y, width: min(ceil(titleSize.width), columnWidth), height: h)
            }
            y += h
        }

        if showsDate {
            advance()
            let h = ceil(dateLabel.font.lineHeight)
            if assignFrames { dateLabel.frame = CGRect(x: 0, y: y, width: columnWidth, height: h) }
            y += h
        }

        if showsThumbnail {
            if assignFrames {
                thumbnail.frame = CGRect(x: width - Self.thumbnailSize, y: 0,
                                         width: Self.thumbnailSize, height: Self.thumbnailSize)
            }
            y = max(y, Self.thumbnailSize)
        }
        return y
    }

    func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer, shouldReceive touch: UITouch) -> Bool {
        var current = touch.view
        while let view = current, view !== self {
            if view is UIControl || view is TranslationBarUIView { return false }
            current = view.superview
        }
        return true
    }

    @objc private func onRowTapped() {
        guard let reply else { return }
        reply.onClicked(ClickContext(launcher: AppleUriLauncher(openUrl: OpenURLAction { [weak self] url in
            self?.onOpenURL?(url)
            return .handled
        })))
    }
}

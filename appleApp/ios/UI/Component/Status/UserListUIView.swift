import UIKit
import SwiftUI
import KotlinSharedUI
import FlareAppleCore
import FlareAppleUI

/// Native iOS grouped notification view (`UiTimelineV2.UserList`).
///
/// Renders:
/// - Single user (`users.count == 1`): borderless `UserCompatUIView` row.
/// - Multiple users (`users.count > 1`): compact horizontal scrollable avatar strip
///   plus a non-duplicating actor summary label when the top message lacks an actor name.
/// - Optional target post (`post != nil`): soft `.tertiarySystemFill` continuous-corner
///   nested quote preview.
final class UserListUIView: UIView, ManualLayoutMeasurable, TimelineHeightProviding {
    var onOpenURL: ((URL) -> Void)? {
        didSet {
            quoteView.openURL = { [weak self] url in self?.onOpenURL?(url) }
            for button in activeAvatarButtons {
                button.onOpenURL = { [weak self] url in self?.onOpenURL?(url) }
            }
        }
    }
    var appearance = StatusUIKitAppearance(timeline: TimelineAppearance.companion.Default) {
        didSet {
            guard appearance != oldValue, data != nil else { return }
            rebuild()
        }
    }

    private static let sectionSpacing: CGFloat = 8
    private static let summarySpacing: CGFloat = 6
    private static let avatarSpacing: CGFloat = 8
    private static let baseAvatarSize: CGFloat = 32
    private static let minimumHitTargetHeight: CGFloat = 44
    private static let quoteInset = StatusQuoteLayout.padding

    private var data: UiTimelineV2.UserList?
    private var lastConfiguredItemIdentity: String?
    private var needsAvatarScrollOffsetReset = false

    private let singleUserView = UserCompatUIView()
    private let avatarScrollView: UIScrollView = {
        let scroll = UIScrollView()
        scroll.showsHorizontalScrollIndicator = false
        scroll.showsVerticalScrollIndicator = false
        scroll.alwaysBounceHorizontal = false
        scroll.clipsToBounds = true
        return scroll
    }()
    private let actorSummaryLabel: UILabel = {
        let label = UILabel()
        label.numberOfLines = 1
        label.lineBreakMode = .byTruncatingTail
        label.textColor = .flarePostLabel
        label.adjustsFontForContentSizeCategory = false
        return label
    }()
    private let quoteContainer = UIView()
    private let quoteView = StatusUIKitView()

    private var avatarButtons: [NotificationAvatarButton] = []
    private var activeAvatarCount: Int = 0
    private var showsSingleUserRow = false
    private var showsActorSummary = false

    // MARK: - Testing inspection

    var isShowingSingleUserRowForTesting: Bool {
        showsSingleUserRow && !singleUserView.isHidden
    }

    var activeAvatarCountForTesting: Int {
        activeAvatarCount
    }

    var actorSummaryTextForTesting: String? {
        showsActorSummary && !actorSummaryLabel.isHidden ? actorSummaryLabel.text : nil
    }

    var quoteContainerBackgroundColorForTesting: UIColor? {
        quoteContainer.backgroundColor
    }

    var quoteContainerCornerCurveForTesting: CALayerCornerCurve {
        quoteContainer.layer.cornerCurve
    }

    override init(frame: CGRect) {
        super.init(frame: frame)

        singleUserView.isHidden = true
        avatarScrollView.isHidden = true
        actorSummaryLabel.isHidden = true

        quoteContainer.backgroundColor = .tertiarySystemFill
        quoteContainer.layer.cornerRadius = StatusQuoteLayout.cornerRadius
        quoteContainer.layer.cornerCurve = .continuous
        quoteContainer.layer.borderWidth = 1.0 / UIScreen.main.scale
        quoteContainer.layer.masksToBounds = true
        quoteContainer.isHidden = true
        quoteContainer.addSubview(quoteView)
        updateQuoteBorderColor()

        registerForTraitChanges(UITraitCollection.systemTraitsAffectingColorAppearance) { (view: UserListUIView, _) in
            view.updateQuoteBorderColor()
        }

        addSubview(singleUserView)
        addSubview(avatarScrollView)
        addSubview(actorSummaryLabel)
        addSubview(quoteContainer)

        quoteView.openURL = { [weak self] url in self?.onOpenURL?(url) }
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) not supported")
    }

    func configure(data: UiTimelineV2.UserList) {
        let identity = data.stableItemKey
        if lastConfiguredItemIdentity != identity {
            lastConfiguredItemIdentity = identity
            needsAvatarScrollOffsetReset = true
        }
        self.data = data
        rebuild()
    }

    func prepareForFitting(width: CGFloat) {
        guard width > 0, width.isFinite else { return }
        bounds = CGRect(x: bounds.minX, y: bounds.minY, width: width, height: bounds.height)
        if showsSingleUserRow {
            singleUserView.bounds = CGRect(
                x: singleUserView.bounds.minX,
                y: singleUserView.bounds.minY,
                width: width,
                height: singleUserView.bounds.height
            )
        }
        if data?.post != nil {
            quoteView.prepareForFitting(width: quoteContentWidth(for: width))
        }
    }

    override func sizeThatFits(_ size: CGSize) -> CGSize {
        CGSize(width: size.width, height: timelineHeight(for: size.width) ?? 0)
    }

    func timelineHeight(for width: CGFloat) -> CGFloat? {
        guard width > 0, width.isFinite, let data else { return nil }
        prepareForFitting(width: width)

        var height: CGFloat = 0
        if showsSingleUserRow {
            height += singleUserHeight(for: width)
        } else if activeAvatarCount > 0 {
            height += resolvedAvatarStripHeight()
            if showsActorSummary {
                height += Self.summarySpacing + actorSummaryHeight(for: width)
            }
        }

        if data.post != nil {
            if height > 0 {
                height += Self.sectionSpacing
            }
            height += quoteHeight(for: width)
        }

        return ceil(height)
    }

    override func systemLayoutSizeFitting(
        _ targetSize: CGSize,
        withHorizontalFittingPriority horizontalFittingPriority: UILayoutPriority,
        verticalFittingPriority: UILayoutPriority
    ) -> CGSize {
        let width: CGFloat
        if horizontalFittingPriority == .required, targetSize.width > 0, targetSize.width.isFinite {
            width = targetSize.width
        } else if bounds.width > 0 {
            width = bounds.width
        } else {
            return super.systemLayoutSizeFitting(
                targetSize,
                withHorizontalFittingPriority: horizontalFittingPriority,
                verticalFittingPriority: verticalFittingPriority
            )
        }
        return CGSize(width: width, height: timelineHeight(for: width) ?? 0)
    }

    func prepareForPoolRemoval() {
        data = nil
        lastConfiguredItemIdentity = nil
        needsAvatarScrollOffsetReset = true
        showsSingleUserRow = false
        showsActorSummary = false
        activeAvatarCount = 0
        clearSingleUserView()
        avatarScrollView.isHidden = true
        avatarScrollView.setContentOffset(.zero, animated: false)
        actorSummaryLabel.isHidden = true
        actorSummaryLabel.text = nil
        quoteContainer.isHidden = true
        quoteView.prepareForPoolRemoval()
        trimAvatarButtons(activeCount: 0)
        invalidateIntrinsicContentSize()
        setNeedsLayout()
    }

    func performDeferredPoolCleanup() {
        if data?.post != nil {
            quoteView.performDeferredPoolCleanup()
        } else {
            quoteView.prepareForPoolRemoval()
        }
        trimAvatarButtons(activeCount: activeAvatarCount)
    }

    func performLightweightPoolCleanup() {
        if data?.post != nil {
            quoteView.performLightweightPoolCleanup()
        } else {
            quoteView.prepareForPoolRemoval()
        }
        trimAvatarButtons(activeCount: activeAvatarCount)
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let width = bounds.width
        guard width > 0, width.isFinite else { return }

        var y: CGFloat = 0

        if showsSingleUserRow {
            let rowHeight = singleUserHeight(for: width)
            singleUserView.frame = CGRect(x: 0, y: y, width: width, height: rowHeight)
            y += rowHeight
        } else {
            singleUserView.frame = .zero
        }

        if activeAvatarCount > 0 {
            let avatarSize = resolvedAvatarSize()
            let stripHeight = resolvedAvatarStripHeight()
            avatarScrollView.frame = CGRect(x: 0, y: y, width: width, height: stripHeight)
            layoutAvatarStrip(avatarSize: avatarSize, stripHeight: stripHeight, containerWidth: width)
            y += stripHeight

            if showsActorSummary {
                y += Self.summarySpacing
                let summaryH = actorSummaryHeight(for: width)
                actorSummaryLabel.frame = CGRect(x: 0, y: y, width: width, height: summaryH)
                y += summaryH
            } else {
                actorSummaryLabel.frame = .zero
            }
        } else {
            avatarScrollView.frame = .zero
            actorSummaryLabel.frame = .zero
        }

        if data?.post != nil {
            if y > 0 {
                y += Self.sectionSpacing
            }
            let qHeight = quoteHeight(for: width)
            quoteContainer.frame = CGRect(x: 0, y: y, width: width, height: qHeight)
            quoteView.frame = quoteContainer.bounds.insetBy(dx: Self.quoteInset, dy: Self.quoteInset)
        } else {
            quoteContainer.frame = .zero
            quoteView.frame = .zero
        }
    }

    // MARK: - Private

    private var activeAvatarButtons: ArraySlice<NotificationAvatarButton> {
        avatarButtons.prefix(activeAvatarCount)
    }

    private func rebuild() {
        guard let data else {
            prepareForPoolRemoval()
            return
        }

        let users = data.users
        if users.count == 1, let user = users.first {
            showsSingleUserRow = true
            activeAvatarCount = 0
            showsActorSummary = false

            singleUserView.isHidden = false
            singleUserView.avatar.avatarShape = appearance.avatarShape
            singleUserView.configure(
                data: user,
                trailing: nil,
                onClicked: { [weak self] in
                    user.onClicked(ClickContext(launcher: AppleUriLauncher(openUrl: SwiftUI.OpenURLAction { [weak self] url in
                        self?.onOpenURL?(url)
                        return .handled
                    })))
                },
                contentSizeCategory: appearance.preferredContentSizeCategory
            )

            avatarScrollView.isHidden = true
            avatarScrollView.setContentOffset(.zero, animated: false)
            for button in avatarButtons {
                button.isHidden = true
                button.prepareForPoolRemoval()
            }
            actorSummaryLabel.isHidden = true
            actorSummaryLabel.text = nil
        } else if users.count > 1 {
            showsSingleUserRow = false
            clearSingleUserView()

            activeAvatarCount = users.count
            while avatarButtons.count < users.count {
                let button = NotificationAvatarButton()
                avatarButtons.append(button)
                avatarScrollView.addSubview(button)
            }
            for (index, button) in avatarButtons.enumerated() {
                if index < users.count {
                    button.isHidden = false
                    button.configure(
                        user: users[index],
                        avatarShape: appearance.avatarShape,
                        onOpenURL: { [weak self] url in
                            self?.onOpenURL?(url)
                        }
                    )
                } else {
                    button.isHidden = true
                    button.prepareForPoolRemoval()
                }
            }
            avatarScrollView.isHidden = false

            let shouldShowSummary = NotificationActorSummary.shouldDisplayActorSummary(
                userCount: users.count,
                messageHasUser: data.message?.user != nil,
                messageIsRaw: data.message?.type is UiTimelineV2.MessageTypeRaw
            )
            if shouldShowSummary,
               let formatted = NotificationActorSummary.formatNames(
                users.map { user in
                    let inner = user.name.innerText.trimmingCharacters(in: .whitespacesAndNewlines)
                    return inner.isEmpty ? user.handle.display : inner
                },
                andOthersFormat: { leading, othersCount in
                    if othersCount == 1 {
                        return FlareAppleUILocalization.string(
                            "notification_actor_summary_one_other",
                            fallback: "%@ and 1 other",
                            arguments: [leading]
                        )
                    }
                    return FlareAppleUILocalization.string(
                        "notification_actor_summary_others",
                        fallback: "%@ and %lld others",
                        arguments: [leading, Int64(othersCount)]
                    )
                }
               ) {
                showsActorSummary = true
                actorSummaryLabel.isHidden = false
                actorSummaryLabel.font = resolvedSummaryFont()
                actorSummaryLabel.text = formatted
            } else {
                showsActorSummary = false
                actorSummaryLabel.isHidden = true
                actorSummaryLabel.text = nil
            }
        } else {
            showsSingleUserRow = false
            activeAvatarCount = 0
            showsActorSummary = false
            clearSingleUserView()
            avatarScrollView.isHidden = true
            avatarScrollView.setContentOffset(.zero, animated: false)
            actorSummaryLabel.isHidden = true
            actorSummaryLabel.text = nil
            for button in avatarButtons {
                button.isHidden = true
                button.prepareForPoolRemoval()
            }
        }

        if let post = data.post {
            quoteContainer.isHidden = false
            quoteView.configure(data: post, appearance: appearance, isQuote: true, forceHideActions: true)
        } else {
            quoteContainer.isHidden = true
            quoteView.prepareForPoolRemoval()
        }

        invalidateIntrinsicContentSize()
        setNeedsLayout()
    }

    private func trimAvatarButtons(activeCount: Int) {
        guard avatarButtons.count > activeCount else { return }
        for button in avatarButtons[activeCount...] {
            button.prepareForPoolRemoval()
            button.removeFromSuperview()
        }
        avatarButtons.removeLast(avatarButtons.count - activeCount)
    }

    private func clearSingleUserView() {
        singleUserView.isHidden = true
        singleUserView.onTapped = nil
        singleUserView.avatar.set(media: nil)
    }

    private func resolvedAvatarSize() -> CGFloat {
        let standard = AvatarScaleRole.standard
        let scale = standard.scaledSize(for: appearance.preferredContentSizeCategory) / standard.baseSize
        return max((Self.baseAvatarSize * scale).rounded(), 24)
    }

    private func resolvedAvatarStripHeight() -> CGFloat {
        max(resolvedAvatarSize(), Self.minimumHitTargetHeight)
    }

    private func resolvedSummaryFont() -> UIFont {
        let traits = UITraitCollection(preferredContentSizeCategory: appearance.preferredContentSizeCategory)
        let base = UIFont.preferredFont(forTextStyle: .subheadline, compatibleWith: traits)
        return UIFont.systemFont(ofSize: base.pointSize, weight: .semibold)
    }

    private func singleUserHeight(for width: CGFloat) -> CGFloat {
        let size = singleUserView.systemLayoutSizeFitting(
            CGSize(width: width, height: UIView.layoutFittingCompressedSize.height),
            withHorizontalFittingPriority: .required,
            verticalFittingPriority: .fittingSizeLevel
        )
        let minimum = AvatarScaleRole.standard.scaledSize(for: appearance.preferredContentSizeCategory)
        return ceil(max(size.height, minimum))
    }

    private func actorSummaryHeight(for width: CGFloat) -> CGFloat {
        guard showsActorSummary else { return 0 }
        let size = actorSummaryLabel.sizeThatFits(CGSize(width: width, height: CGFloat.greatestFiniteMagnitude))
        return ceil(max(size.height, resolvedSummaryFont().lineHeight))
    }

    private func quoteContentWidth(for width: CGFloat) -> CGFloat {
        max(width - Self.quoteInset * 2, 1)
    }

    private func quoteHeight(for width: CGFloat) -> CGFloat {
        guard data?.post != nil else { return 0 }
        let contentWidth = quoteContentWidth(for: width)
        let contentHeight = quoteView.timelineHeight(for: contentWidth)
            ?? quoteView.sizeThatFits(CGSize(width: contentWidth, height: .greatestFiniteMagnitude)).height
        return ceil(contentHeight) + Self.quoteInset * 2
    }

    private func layoutAvatarStrip(avatarSize: CGFloat, stripHeight: CGFloat, containerWidth: CGFloat) {
        let count = activeAvatarCount
        guard count > 0 else {
            avatarScrollView.contentSize = .zero
            return
        }
        let totalWidth = CGFloat(count) * avatarSize + CGFloat(max(count - 1, 0)) * Self.avatarSpacing
        let contentWidth = max(totalWidth, containerWidth)
        let isRTL = effectiveUserInterfaceLayoutDirection == .rightToLeft

        for (index, button) in activeAvatarButtons.enumerated() {
            let offset = CGFloat(index) * (avatarSize + Self.avatarSpacing)
            let x = isRTL ? (contentWidth - avatarSize - offset) : offset
            button.avatarSize = avatarSize
            button.frame = CGRect(x: x, y: 0, width: avatarSize, height: stripHeight)
        }
        avatarScrollView.contentSize = CGSize(width: isRTL ? contentWidth : totalWidth, height: stripHeight)

        if needsAvatarScrollOffsetReset {
            needsAvatarScrollOffsetReset = false
            let initialX = isRTL ? max(contentWidth - containerWidth, 0) : 0
            avatarScrollView.setContentOffset(CGPoint(x: initialX, y: 0), animated: false)
        }
    }

    private func updateQuoteBorderColor() {
        quoteContainer.layer.borderColor = UIColor.separator
            .withAlphaComponent(0.25)
            .resolvedColor(with: traitCollection)
            .cgColor
    }
}

private final class NotificationAvatarButton: UIControl {
    var onOpenURL: ((URL) -> Void)?
    var avatarSize: CGFloat = 32 {
        didSet {
            guard oldValue != avatarSize else { return }
            setNeedsLayout()
        }
    }

    private let avatarView = AvatarUIView()
    private var user: UiProfile?

    override init(frame: CGRect) {
        super.init(frame: frame)
        avatarView.isUserInteractionEnabled = false
        addSubview(avatarView)
        isAccessibilityElement = true
        accessibilityTraits = .button
        addTarget(self, action: #selector(handleTap), for: .touchUpInside)
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) not supported")
    }

    func configure(
        user: UiProfile,
        avatarShape: AvatarShape,
        onOpenURL: ((URL) -> Void)?
    ) {
        self.user = user
        self.onOpenURL = onOpenURL
        avatarView.avatarShape = avatarShape
        avatarView.set(media: user.avatar)
        let name = user.name.innerText.trimmingCharacters(in: .whitespacesAndNewlines)
        accessibilityLabel = name.isEmpty ? user.handle.display : "\(name), \(user.handle.display)"
    }

    func prepareForPoolRemoval() {
        user = nil
        onOpenURL = nil
        avatarView.set(media: nil)
        accessibilityLabel = nil
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let size = min(avatarSize, bounds.width, bounds.height)
        let x = (bounds.width - size) / 2
        let y = (bounds.height - size) / 2
        avatarView.frame = CGRect(x: x, y: y, width: size, height: size)
    }

    override func point(inside point: CGPoint, with event: UIEvent?) -> Bool {
        let horizontalSlop = max((44 - bounds.width) / 2, 0)
        return bounds.insetBy(dx: -min(horizontalSlop, 4), dy: 0).contains(point)
    }

    override var isHighlighted: Bool {
        didSet {
            alpha = isHighlighted ? 0.65 : 1.0
        }
    }

    @objc private func handleTap() {
        guard let user else { return }
        user.onClicked(ClickContext(launcher: AppleUriLauncher(openUrl: SwiftUI.OpenURLAction { [weak self] url in
            self?.onOpenURL?(url)
            return .handled
        })))
    }
}

import UIKit
import SwiftUI
import KotlinSharedUI
import FlareAppleCore
import FlareAppleUI
import Drops

/// UIKit port of the SwiftUI `StatusView`.
///
/// Layout is fully manual (frame-based) for performance — no UIStackView or
/// Auto Layout constraints. The view hierarchy is flat: all visible children
/// are direct subviews of this view, positioned in `layoutSubviews()`.
///
/// `rebuild()` determines which children should be visible and updates the
/// managed arrays via `syncManagedSubviews`. `layoutSubviews()` then assigns
/// frames based on the current `bounds.width`.
final class StatusUIKitView: UIView, UIGestureRecognizerDelegate, ManualLayoutMeasurable, TimelineHeightProviding {
    // MARK: - Environment mirrors (inputs that were `@Environment` in SwiftUI)

    /// Forwarded to all URL-clicking machinery.
    var openURL: ((URL) -> Void)?
    var onLocalHeightInvalidated: (() -> Void)?

    // MARK: - SwiftUI `var` parameters

    private var data: UiTimelineV2.Post?
    private var isDetail: Bool = false
    private var isQuote: Bool = false
    private var withLeadingPadding: Bool = false
    private var showMediaInput: Bool = true
    private var maxLine: Int = 5
    private var showExpandTextButton: Bool = true
    private var forceHideActions: Bool = false
    private var showTranslate: Bool = true
    private var aiTldrEnabled: Bool = false
    private var showParents: Bool = true
    private var inlineParents: [UiTimelineV2.TimelinePostItem] = []
    private var quotes: [UiTimelineV2.Post] = []
    private var replyPreview: UiTimelineV2.ReplyPreview?
    private var allowsMediaCarousel: Bool = false
    private var carouselOuterHorizontalPadding: CGFloat = 0
    private var appearance = StatusUIKitAppearance(timeline: TimelineAppearance.companion.Default)
    private var lastConfigureSignature: ConfigureSignature?
    private var lastPreparedFittingWidthKey: Int?

    private struct ConfigureSignature: Equatable {
        let statusKey: MicroBlogKey
        let renderHash: Int32
        let isDetail: Bool
        let isQuote: Bool
        let withLeadingPadding: Bool
        let showMedia: Bool
        let maxLine: Int
        let showExpandTextButton: Bool
        let forceHideActions: Bool
        let showTranslate: Bool
        let aiTldrEnabled: Bool
        let showParents: Bool
        let parentKeys: [MicroBlogKey]
        let parentRenderHashes: [Int32]
        let quoteKeys: [MicroBlogKey]
        let quoteRenderHashes: [Int32]
        let replyPreviewRenderHash: Int32?
        let allowsMediaCarousel: Bool
        let carouselOuterHorizontalPadding: CGFloat
        let appearance: StatusUIKitAppearance

        init(
            data: UiTimelineV2.Post,
            inlineParents: [UiTimelineV2.TimelinePostItem],
            quotes: [UiTimelineV2.Post],
            replyPreview: UiTimelineV2.ReplyPreview?,
            appearance: StatusUIKitAppearance,
            isDetail: Bool,
            isQuote: Bool,
            withLeadingPadding: Bool,
            showMedia: Bool,
            maxLine: Int,
            showExpandTextButton: Bool,
            forceHideActions: Bool,
            showTranslate: Bool,
            aiTldrEnabled: Bool,
            showParents: Bool,
            allowsMediaCarousel: Bool,
            carouselOuterHorizontalPadding: CGFloat
        ) {
            var now: KotlinInstant?
            statusKey = data.statusKey
            renderHash = data.liveRenderHash(now: &now)
            self.isDetail = isDetail
            self.isQuote = isQuote
            self.withLeadingPadding = withLeadingPadding
            self.showMedia = showMedia
            self.maxLine = maxLine
            self.showExpandTextButton = showExpandTextButton
            self.forceHideActions = forceHideActions
            self.showTranslate = showTranslate
            self.aiTldrEnabled = aiTldrEnabled
            self.showParents = showParents
            self.parentKeys = inlineParents.map(\.statusKey)
            self.parentRenderHashes = inlineParents.map { $0.liveRenderHash(now: &now) }
            self.quoteKeys = quotes.map(\.statusKey)
            self.quoteRenderHashes = quotes.map { $0.liveRenderHash(now: &now) }
            self.replyPreviewRenderHash = replyPreview?.renderHash
            self.allowsMediaCarousel = allowsMediaCarousel
            self.carouselOuterHorizontalPadding = carouselOuterHorizontalPadding
            self.appearance = appearance
        }
    }

    // MARK: - @State

    private var expand: Bool = false

    // MARK: - Managed child arrays (replaces UIStackViews)

    /// Parents displayed before the main row (vertical, spacing 0)
    private var activeParents: [UIView] = []
    /// The current header view (one of userHeaderFull/userHeaderQuote/userHeaderCompat), or nil
    private var currentHeaderView: UIView?
    /// Content column children; layout applies text, attachment, and action gaps.
    private var contentColumnChildren: [UIView] = []
    /// Whether avatar is currently displayed
    private var wantsAvatar: Bool = false

    // MARK: - Layout constants

    private static let mainRowSpacing: CGFloat = 8
    private static let replyIconSize: CGFloat = 12
    private static let sourceIconSize: CGFloat = 12

    fileprivate var avatarSize: CGFloat {
        AvatarScaleRole.post.scaledSize(for: appearance.preferredContentSizeCategory)
    }

    // MARK: - Cached leaves (created on first use, reconfigured per `rebuild`)

    private var avatarViewStorage: AvatarUIView?
    private var userHeaderFullStorage: UserOnelineUIView?
    private var userHeaderQuoteStorage: UserOnelineUIView?
    private var userHeaderCompatStorage: UserCompatUIView?
    private var topEndViewStorage: StatusTopEndView?

    private var replyToContainerStorage: ReplyToRowView?
    private var translationBarViewStorage: TranslationBarUIView?

    private var contentWarningTextStorage: RichTextUIView?
    private var contentWarningBilingualDividerStorage: BilingualDividerUIView?
    private var contentWarningTranslationTextStorage: RichTextUIView?
    private var contentWarningToggleStorage: UIButton?

    private var bodyTextStorage: RichTextUIView?
    private var bodyBilingualDividerStorage: BilingualDividerUIView?
    private var bodyTranslationTextStorage: RichTextUIView?
    private var expandMoreButtonStorage: UIButton?

    private var translateViewStorage: StatusTranslateUIView?
    private var pollViewStorage: StatusPollUIView?
    private var mediaViewStorage: StatusMediaContentUIView?
    private var normalCardViewStorage: StatusCardUIView?
    private var compatCardViewStorage: StatusCompatCardUIView?
    private var communityNoteViewStorage: CommunityNoteUIView?
    private var pluginWidgetHostViewStorage: TimelineHostedAccessoryView?
    private var replyPreviewViewStorage: ReplyPreviewUIView?

    private struct PluginWidgetHostKey: Hashable {
        let accountTypeKey: String
        let statusKey: MicroBlogKey
        let renderHash: Int32
        let preferredContentSizeCategory: UIContentSizeCategory
        let width: Int
    }

    private var quotesContainerStorage: QuotesContainerView?
    private var quoteChildren: [StatusUIKitView] = []
    private var quoteDividers: [UIView] = []

    private var sourceChannelContainerStorage: SourceChannelRowView?

    private var reactionViewStorage: StatusReactionUIView?
    private var detailTimestampViewStorage: DateTimeUILabel?

    private var actionsViewStorage: StatusActionsUIView?
    private var actionsContainerStorage: ActionsContainerView?

    private var parentContainers: [ParentContainerView] = []

    // MARK: - Init

    override init(frame: CGRect) {
        super.init(frame: frame)
        commonInit()
    }
    required init?(coder: NSCoder) {
        super.init(coder: coder)
        commonInit()
    }

    private func commonInit() {
        let tap = UITapGestureRecognizer(target: self, action: #selector(onRootTapped))
        tap.cancelsTouchesInView = false
        tap.delegate = self
        addGestureRecognizer(tap)
    }

    private func setupAvatar(_ avatarView: AvatarUIView) {
        guard avatarView.gestureRecognizers?.isEmpty ?? true else { return }
        avatarView.isUserInteractionEnabled = true
        avatarView.isAccessibilityElement = true
        let tap = UITapGestureRecognizer(target: self, action: #selector(onAvatarTapped))
        avatarView.addGestureRecognizer(tap)
    }

    private func setupContentWarningToggle(_ contentWarningToggle: UIButton) {
        guard contentWarningToggle.actions(forTarget: nil, forControlEvent: .touchUpInside)?.isEmpty ?? true else { return }
        contentWarningToggle.contentHorizontalAlignment = .leading
        contentWarningToggle.addAction(
            UIAction { [weak self] _ in
                guard let self else { return }
                self.setExpanded(!self.expand)
            },
            for: .touchUpInside
        )
    }

    private func setupExpandMoreButton(_ expandMoreButton: UIButton) {
        guard expandMoreButton.actions(forTarget: nil, forControlEvent: .touchUpInside)?.isEmpty ?? true else { return }
        expandMoreButton.contentHorizontalAlignment = .leading
        expandMoreButton.setTitle(String(localized: "mastodon_item_show_more"), for: .normal)
        expandMoreButton.addAction(
            UIAction { [weak self] _ in self?.setExpanded(true) },
            for: .touchUpInside
        )
    }

    private func resolvedAvatarView() -> AvatarUIView {
        if let avatarViewStorage { return avatarViewStorage }
        let view = AvatarUIView()
        setupAvatar(view)
        avatarViewStorage = view
        return view
    }

    private func resolvedUserHeaderFull() -> UserOnelineUIView {
        if let userHeaderFullStorage { return userHeaderFullStorage }
        let view = UserOnelineUIView(showAvatar: false)
        userHeaderFullStorage = view
        return view
    }

    private func resolvedUserHeaderQuote() -> UserOnelineUIView {
        if let userHeaderQuoteStorage { return userHeaderQuoteStorage }
        let view = UserOnelineUIView(showAvatar: true)
        userHeaderQuoteStorage = view
        return view
    }

    private func resolvedUserHeaderCompat() -> UserCompatUIView {
        if let userHeaderCompatStorage { return userHeaderCompatStorage }
        let view = UserCompatUIView()
        userHeaderCompatStorage = view
        return view
    }

    private func resolvedTopEndView() -> StatusTopEndView {
        if let topEndViewStorage { return topEndViewStorage }
        let view = StatusTopEndView()
        topEndViewStorage = view
        return view
    }

    private func resolvedReplyToContainer() -> ReplyToRowView {
        if let replyToContainerStorage { return replyToContainerStorage }
        let view = ReplyToRowView()
        replyToContainerStorage = view
        return view
    }

    private func resolvedTranslationBarView() -> TranslationBarUIView {
        if let translationBarViewStorage { return translationBarViewStorage }
        let view = TranslationBarUIView()
        translationBarViewStorage = view
        return view
    }

    private func resolvedContentWarningText() -> RichTextUIView {
        if let contentWarningTextStorage { return contentWarningTextStorage }
        let view = RichTextUIView()
        contentWarningTextStorage = view
        return view
    }

    private func resolvedContentWarningBilingualDivider() -> BilingualDividerUIView {
        if let contentWarningBilingualDividerStorage { return contentWarningBilingualDividerStorage }
        let view = BilingualDividerUIView()
        contentWarningBilingualDividerStorage = view
        return view
    }

    private func resolvedContentWarningTranslationText() -> RichTextUIView {
        if let contentWarningTranslationTextStorage { return contentWarningTranslationTextStorage }
        let view = RichTextUIView()
        contentWarningTranslationTextStorage = view
        return view
    }

    private func resolvedContentWarningToggle() -> UIButton {
        if let contentWarningToggleStorage { return contentWarningToggleStorage }
        let button = UIButton(type: .system)
        setupContentWarningToggle(button)
        contentWarningToggleStorage = button
        return button
    }

    private func resolvedBodyText() -> RichTextUIView {
        if let bodyTextStorage { return bodyTextStorage }
        let view = RichTextUIView()
        bodyTextStorage = view
        return view
    }

    private func resolvedBodyBilingualDivider() -> BilingualDividerUIView {
        if let bodyBilingualDividerStorage { return bodyBilingualDividerStorage }
        let view = BilingualDividerUIView()
        bodyBilingualDividerStorage = view
        return view
    }

    private func resolvedBodyTranslationText() -> RichTextUIView {
        if let bodyTranslationTextStorage { return bodyTranslationTextStorage }
        let view = RichTextUIView()
        bodyTranslationTextStorage = view
        return view
    }

    private func resolvedExpandMoreButton() -> UIButton {
        if let expandMoreButtonStorage { return expandMoreButtonStorage }
        let button = UIButton(type: .system)
        setupExpandMoreButton(button)
        expandMoreButtonStorage = button
        return button
    }

    private func resolvedTranslateView() -> StatusTranslateUIView {
        if let translateViewStorage { return translateViewStorage }
        let view = StatusTranslateUIView()
        translateViewStorage = view
        return view
    }

    private func resolvedPollView() -> StatusPollUIView {
        if let pollViewStorage { return pollViewStorage }
        let view = StatusPollUIView()
        pollViewStorage = view
        return view
    }

    private func resolvedMediaView() -> StatusMediaContentUIView {
        if let mediaViewStorage { return mediaViewStorage }
        let view = StatusMediaContentUIView()
        mediaViewStorage = view
        return view
    }

    private func resolvedNormalCardView(cornerRadius: CGFloat) -> StatusCardUIView {
        if let normalCardViewStorage { return normalCardViewStorage }
        let view = StatusCardUIView(cornerRadius: cornerRadius)
        normalCardViewStorage = view
        return view
    }

    private func resolvedCompatCardView(cornerRadius: CGFloat) -> StatusCompatCardUIView {
        if let compatCardViewStorage { return compatCardViewStorage }
        let view = StatusCompatCardUIView(cornerRadius: cornerRadius)
        compatCardViewStorage = view
        return view
    }

    private func resolvedQuotesContainer() -> QuotesContainerView {
        if let quotesContainerStorage { return quotesContainerStorage }
        let view = QuotesContainerView()
        quotesContainerStorage = view
        return view
    }

    private func resolvedSourceChannelContainer() -> SourceChannelRowView {
        if let sourceChannelContainerStorage { return sourceChannelContainerStorage }
        let view = SourceChannelRowView()
        sourceChannelContainerStorage = view
        return view
    }

    private func resolvedReactionView() -> StatusReactionUIView {
        if let reactionViewStorage { return reactionViewStorage }
        let view = StatusReactionUIView()
        view.onLocalHeightInvalidated = { [weak self] in
            self?.notifyLocalHeightInvalidated()
        }
        reactionViewStorage = view
        return view
    }

    private func resolvedDetailTimestampView() -> DateTimeUILabel {
        if let detailTimestampViewStorage { return detailTimestampViewStorage }
        let view = DateTimeUILabel()
        view.fullTime = true
        detailTimestampViewStorage = view
        return view
    }

    private func resolvedActionsView() -> StatusActionsUIView {
        if let actionsViewStorage { return actionsViewStorage }
        let view = StatusActionsUIView()
        actionsViewStorage = view
        return view
    }

    private func resolvedActionsContainer() -> ActionsContainerView {
        if let actionsContainerStorage { return actionsContainerStorage }
        let container = ActionsContainerView()
        container.content = resolvedActionsView()
        actionsContainerStorage = container
        return container
    }

    // MARK: - Public API

    func configure(
        data: UiTimelineV2.Post,
        appearance: StatusUIKitAppearance,
        isDetail: Bool = false,
        isQuote: Bool = false,
        withLeadingPadding: Bool = false,
        showMedia: Bool = true,
        maxLine: Int = 5,
        showExpandTextButton: Bool = true,
        forceHideActions: Bool = false,
        showTranslate: Bool = true,
        aiTldrEnabled: Bool = false,
        showParents: Bool = true,
        inlineParents: [UiTimelineV2.TimelinePostItem] = [],
        quotes: [UiTimelineV2.Post] = [],
        replyPreview: UiTimelineV2.ReplyPreview? = nil,
        allowsMediaCarousel: Bool = false,
        carouselOuterHorizontalPadding: CGFloat = 0
    ) {
        let shouldCollapse = expand && self.data.map(StatusReadingContent.init) != StatusReadingContent(data)
        if shouldCollapse {
            expand = false
        }
        if self.data?.statusKey != data.statusKey || self.data?.accountType != data.accountType {
            reactionViewStorage?.resetExpansion()
        }
        let signature = ConfigureSignature(
            data: data,
            inlineParents: inlineParents,
            quotes: quotes,
            replyPreview: replyPreview,
            appearance: appearance,
            isDetail: isDetail,
            isQuote: isQuote,
            withLeadingPadding: withLeadingPadding,
            showMedia: showMedia,
            maxLine: maxLine,
            showExpandTextButton: showExpandTextButton,
            forceHideActions: forceHideActions,
            showTranslate: showTranslate,
            aiTldrEnabled: aiTldrEnabled,
            showParents: showParents,
            allowsMediaCarousel: allowsMediaCarousel,
            carouselOuterHorizontalPadding: carouselOuterHorizontalPadding
        )
        let signatureUnchanged = lastConfigureSignature == signature
        self.data = data
        if signatureUnchanged && !shouldCollapse {
            forwardOpenURL()
            return
        }
        self.isDetail = isDetail
        self.isQuote = isQuote
        self.withLeadingPadding = withLeadingPadding
        self.showMediaInput = showMedia
        self.maxLine = maxLine
        self.showExpandTextButton = showExpandTextButton
        self.forceHideActions = forceHideActions
        self.showTranslate = showTranslate
        self.aiTldrEnabled = aiTldrEnabled
        self.showParents = showParents
        self.inlineParents = inlineParents
        self.quotes = quotes
        self.replyPreview = replyPreview
        self.allowsMediaCarousel = allowsMediaCarousel
        self.carouselOuterHorizontalPadding = carouselOuterHorizontalPadding
        self.appearance = appearance
        lastConfigureSignature = signature
        lastPreparedFittingWidthKey = nil
        rebuild()
    }

    func prepareForPoolRemoval() {
        data = nil
        lastConfigureSignature = nil
        lastPreparedFittingWidthKey = nil
        expand = false
        inlineParents = []
        quotes = []
        replyPreview = nil

        mediaViewStorage?.prepareForPoolRemoval()
        actionsViewStorage?.prepareForPoolRemoval()
        translationBarViewStorage?.prepareForPoolRemoval()
        translateViewStorage?.prepareForPoolRemoval()
        reactionViewStorage?.resetExpansion()

        // Remove all managed children
        for view in contentColumnChildren { view.removeFromSuperview() }
        contentColumnChildren = []
        currentHeaderView?.removeFromSuperview()
        currentHeaderView = nil
        avatarViewStorage?.removeFromSuperview()
        avatarViewStorage?.accessibilityLabel = nil
        wantsAvatar = false

        for parent in activeParents { parent.removeFromSuperview() }
        activeParents = []

        for container in parentContainers {
            container.child.prepareForPoolRemoval()
            container.removeFromSuperview()
        }
        parentContainers.removeAll()

        for child in quoteChildren {
            child.prepareForPoolRemoval()
            child.removeFromSuperview()
        }
        quoteChildren.removeAll()

        for divider in quoteDividers {
            divider.removeFromSuperview()
        }
        quoteDividers.removeAll()

        pluginWidgetHostViewStorage?.removeFromSuperview()
        pluginWidgetHostViewStorage = nil
        replyPreviewViewStorage?.prepareForReuse()

        invalidateIntrinsicContentSize()
        setNeedsLayout()
    }

    func prepareForFitting(width: CGFloat) {
        guard width.isFinite, width > 0 else { return }
        updateSingleMediaHeightLimit()
        let widthKey = Self.fittingWidthKey(width)
        guard lastPreparedFittingWidthKey != widthKey else { return }
        lastPreparedFittingWidthKey = widthKey
        bounds = CGRect(x: bounds.minX, y: bounds.minY, width: width, height: bounds.height)

        let contentWidth = fittingContentColumnWidth(for: width)
        contentWarningTextStorage?.prepareForFitting(width: contentWidth)
        contentWarningTranslationTextStorage?.prepareForFitting(width: contentWidth)
        bodyTextStorage?.prepareForFitting(width: contentWidth)
        bodyTranslationTextStorage?.prepareForFitting(width: contentWidth)
        if let mediaViewStorage {
            let mediaWidth = mediaViewStorage.isShowingCarousel
                ? width + carouselEdgePadding * 2
                : mediaViewStorage.fittingWidth(for: contentWidth)
            mediaViewStorage.bounds = CGRect(x: 0, y: 0, width: mediaWidth, height: mediaViewStorage.bounds.height)
        }
        if let normalCardViewStorage {
            normalCardViewStorage.bounds = CGRect(x: 0, y: 0, width: contentWidth, height: normalCardViewStorage.bounds.height)
        }
        if let compatCardViewStorage {
            compatCardViewStorage.bounds = CGRect(x: 0, y: 0, width: contentWidth, height: compatCardViewStorage.bounds.height)
        }
        if let pluginWidgetHostViewStorage,
           pluginWidgetHostViewStorage.superview === self,
           !isQuote,
           let data,
           !data.pluginWidgets.isEmpty {
            updatePluginWidgetHostView(pluginWidgetHostViewStorage, data: data, width: width)
            pluginWidgetHostViewStorage.bounds = CGRect(x: 0, y: 0, width: contentWidth, height: pluginWidgetHostViewStorage.bounds.height)
        }

        for container in parentContainers where container.superview != nil {
            container.prepareForFitting(width: width)
        }

        let quoteWidth = max(contentWidth - StatusQuoteLayout.padding * 2, 1)
        if let quotesContainerStorage {
            quotesContainerStorage.bounds = CGRect(x: 0, y: 0, width: contentWidth, height: quotesContainerStorage.bounds.height)
        }
        for child in quoteChildren where child.superview != nil {
            child.prepareForFitting(width: quoteWidth)
        }

        invalidateIntrinsicContentSize()
        setNeedsLayout()
    }

    private static func fittingWidthKey(_ width: CGFloat) -> Int {
        Int((width * UIScreen.main.scale).rounded(.toNearestOrAwayFromZero))
    }

    // MARK: - Layout

    override func layoutSubviews() {
        super.layoutSubviews()
        performLayout(width: bounds.width, assignFrames: true)
    }

    override func hitTest(_ point: CGPoint, with event: UIEvent?) -> UIView? {
        hitTestOutsetControls(at: point, with: event) ?? super.hitTest(point, with: event)
    }

    func hitTestOutsetControls(at point: CGPoint, with event: UIEvent?) -> UIView? {
        guard isUserInteractionEnabled, !isHidden, alpha > 0.01 else { return nil }
        if let header = currentHeaderView, header.superview === self,
           !header.isHidden, header.alpha > 0.01, header.isUserInteractionEnabled,
           let topEnd = topEndViewStorage, topEnd.isDescendant(of: header),
           isInteractiveInHierarchy(topEnd, upTo: header),
           let control = topEnd.hitTest(convert(point, to: topEnd), with: event) as? UIControl {
            return control
        }
        // Action slots extend 4pt into the post padding and must remain tappable there.
        if let container = actionsContainerStorage, container.superview === self,
           !container.isHidden, container.alpha > 0.01, container.isUserInteractionEnabled,
           let actions = actionsViewStorage,
           let control = actions.hitTest(convert(point, to: actions), with: event) as? UIControl {
            return control
        }
        for case let parent as ParentContainerView in activeParents.reversed()
            where !parent.isHidden && parent.alpha > 0.01 && parent.isUserInteractionEnabled {
            if let control = parent.child.hitTestOutsetControls(at: convert(point, to: parent.child), with: event) {
                return control
            }
        }
        return nil
    }

    private func isInteractiveInHierarchy(_ view: UIView, upTo ancestor: UIView) -> Bool {
        var current: UIView? = view
        while let node = current {
            guard !node.isHidden, node.alpha > 0.01, node.isUserInteractionEnabled else { return false }
            if node === ancestor { return true }
            current = node.superview
        }
        return false
    }

    override func sizeThatFits(_ size: CGSize) -> CGSize {
        CGSize(width: size.width, height: timelineHeight(for: size.width) ?? 0)
    }

    func timelineHeight(for width: CGFloat) -> CGFloat? {
        guard width > 0, width.isFinite else { return nil }
        return ceil(performLayout(width: width, assignFrames: false))
    }

    override func systemLayoutSizeFitting(
        _ targetSize: CGSize,
        withHorizontalFittingPriority horizontalFittingPriority: UILayoutPriority,
        verticalFittingPriority: UILayoutPriority
    ) -> CGSize {
        let w: CGFloat
        if horizontalFittingPriority == .required, targetSize.width.isFinite, targetSize.width > 0 {
            w = targetSize.width
        } else if bounds.width > 0 {
            w = bounds.width
        } else {
            return super.systemLayoutSizeFitting(
                targetSize,
                withHorizontalFittingPriority: horizontalFittingPriority,
                verticalFittingPriority: verticalFittingPriority
            )
        }
        prepareForFitting(width: w)
        let h = performLayout(width: w, assignFrames: false)
        return CGSize(width: w, height: ceil(h))
    }

    override var intrinsicContentSize: CGSize {
        guard bounds.width > 0 else { return CGSize(width: UIView.noIntrinsicMetric, height: UIView.noIntrinsicMetric) }
        return sizeThatFits(CGSize(width: bounds.width, height: .greatestFiniteMagnitude))
    }

    /// Core layout routine. When `assignFrames` is true, sets child frames.
    /// Always returns the total height.
    @discardableResult
    private func performLayout(width: CGFloat, assignFrames: Bool) -> CGFloat {
        guard width > 0 else { return 0 }
        updateSingleMediaHeightLimit()
        var y: CGFloat = 0

        // Parents (vertical, spacing 0)
        for parent in activeParents {
            let h = childHeight(of: parent, for: width)
            if assignFrames { parent.frame = CGRect(x: 0, y: y, width: width, height: h) }
            y += h // spacing 0
        }

        // Main row
        let avatarSize = self.avatarSize
        let contentX: CGFloat = wantsAvatar ? avatarSize + Self.mainRowSpacing : 0
        let contentWidth = max(width - contentX, 1)

        let avatarBottom = y + (sideAvatarBottom ?? 0)
        if wantsAvatar, let avatarView = avatarViewStorage, assignFrames {
            avatarView.frame = CGRect(x: 0, y: avatarBottom - avatarSize, width: avatarSize, height: avatarSize)
        }

        var innerY = y

        // Header
        if let header = currentHeaderView {
            let h = childHeight(of: header, for: contentWidth)
            if assignFrames { header.frame = CGRect(x: contentX, y: innerY, width: contentWidth, height: h) }
            innerY += h
        }

        updateExpandMoreButtonVisibility(contentWidth: contentWidth)
        var previousChild = currentHeaderView
        for child in contentColumnChildren where !child.isHidden {
            if let previousChild {
                innerY += contentSpacing(before: child, after: previousChild)
            }
            let isCarousel = child === mediaViewStorage && mediaViewStorage?.isShowingCarousel == true
            if isCarousel, wantsAvatar {
                innerY = max(innerY, avatarBottom)
            }
            let childWidth = isCarousel ? width + carouselEdgePadding * 2
                : child === mediaViewStorage ? mediaViewStorage!.fittingWidth(for: contentWidth) : contentWidth
            let childX = isCarousel ? -carouselEdgePadding : contentX
            let h: CGFloat
            if let hosted = child as? TimelineHostedAccessoryView {
                if hosted === pluginWidgetHostViewStorage, assignFrames, !isQuote, let data, !data.pluginWidgets.isEmpty {
                    updatePluginWidgetHostView(hosted, data: data, width: width)
                }
                let fitted = hosted.fittingHeight(for: childWidth)
                h = fitted.isFinite && fitted > 0 ? ceil(fitted) : 0
            } else {
                h = childHeight(of: child, for: childWidth)
            }
            if assignFrames { child.frame = CGRect(x: childX, y: innerY, width: childWidth, height: h) }
            innerY += h
            previousChild = child
        }

        return max(innerY, avatarBottom)
    }

    private func contentSpacing(before child: UIView, after previousChild: UIView) -> CGFloat {
        if child === actionsContainerStorage {
            if previousChild === replyToContainerStorage {
                return max(0, StatusPostLayoutMetrics.actionsSpacing - 4)
            }
            return StatusPostLayoutMetrics.actionsSpacing
        }
        if child === replyToContainerStorage || previousChild === replyToContainerStorage { return 0 }
        if child === contentWarningBilingualDividerStorage || previousChild === contentWarningBilingualDividerStorage ||
            child === bodyBilingualDividerStorage || previousChild === bodyBilingualDividerStorage {
            return BilingualStyleMetrics.spacing
        }
        if previousChild === translationBarViewStorage { return 3 }
        let followsHeader = previousChild === currentHeaderView
        if followsHeader && child === translationBarViewStorage {
            return (!usesSideAvatar && !isQuote) ? 8 : 6
        }
        let isText = child is RichTextUIView || child === translationBarViewStorage || child === translateViewStorage
        let isPrecedingAttachment = previousChild === mediaViewStorage || previousChild === normalCardViewStorage ||
            previousChild === compatCardViewStorage || previousChild === quotesContainerStorage ||
            previousChild === replyPreviewViewStorage || previousChild === communityNoteViewStorage
        let isAttachment = child === mediaViewStorage || child === normalCardViewStorage ||
            child === compatCardViewStorage || child === quotesContainerStorage ||
            child === replyPreviewViewStorage || child === communityNoteViewStorage || child === pluginWidgetHostViewStorage
        if followsHeader && !usesSideAvatar && !isQuote { return 8 }
        if followsHeader && (isText || child === pollViewStorage) { return 4 }
        if child === pluginWidgetHostViewStorage && isPrecedingAttachment { return 8 }
        if isAttachment && !(child === quotesContainerStorage && previousChild === mediaViewStorage) { return 10 }
        return 8
    }

    private func updateExpandMoreButtonVisibility(contentWidth: CGFloat) {
        guard let button = expandMoreButtonStorage,
              contentColumnChildren.contains(where: { $0 === button }) else {
            return
        }
        let bodyViews = [bodyTextStorage, bodyTranslationTextStorage].compactMap { $0 }
        button.isHidden = !bodyViews.contains { bodyView in
            contentColumnChildren.contains(where: { $0 === bodyView }) &&
                bodyView.hasCollapsedOverflow(for: contentWidth)
        }
    }

    // MARK: - SwiftUI-equivalent computed

    private var postBodyFont: UIFont {
        .preferredFont(forTextStyle: .body, compatibleWith: UITraitCollection(
            preferredContentSizeCategory: appearance.preferredContentSizeCategory
        ))
    }

    fileprivate var sideAvatarBottom: CGFloat? {
        guard wantsAvatar else { return nil }
        let font = postBodyFont
        return avatarSize + ceil(font.ascender - font.capHeight)
    }

    private var usesSideAvatar: Bool {
        (!appearance.fullWidthPost || withLeadingPadding) && !isQuote && !isDetail
    }

    private var carouselEdgePadding: CGFloat {
        isQuote ? StatusQuoteLayout.padding : carouselOuterHorizontalPadding
    }

    private var showsReplyContext: Bool {
        data?.replyToHandle != nil && !withLeadingPadding && (!showParents || inlineParents.isEmpty)
    }

    private func updateSingleMediaHeightLimit() {
        guard let mediaViewStorage else { return }
        let maximumHeight: CGFloat? = appearance.expandMediaSize && appearance.limitSingleMediaHeight
            ? appearance.singleMediaMaxHeight ?? CGFloat(TimelineSingleMediaLayout.shared.maximumHeight(
            viewportHeight: Float(window.map { $0.bounds.inset(by: $0.safeAreaInsets).height } ?? 0)
        )) : nil
        if mediaViewStorage.singleMediaMaxHeight != maximumHeight {
            mediaViewStorage.singleMediaMaxHeight = maximumHeight
            lastPreparedFittingWidthKey = nil
        }
    }

    private func fittingContentColumnWidth(for width: CGFloat) -> CGFloat {
        let wantsAvatar = usesSideAvatar && data?.user != nil
        let avatarWidth = wantsAvatar ? avatarSize + Self.mainRowSpacing : 0
        return max(width - avatarWidth, 1)
    }

    // MARK: - Rebuild (incremental diff)

    private func rebuild() {
        guard let data = data else {
            removeAllManaged()
            return
        }

        // Avatar
        let newWantsAvatar = usesSideAvatar && data.user != nil
        if newWantsAvatar, let user = data.user {
            let avatarView = resolvedAvatarView()
            avatarView.avatarShape = appearance.avatarShape
            avatarView.set(media: user.avatar)
            avatarView.accessibilityLabel = openProfileAccessibilityLabel(handle: user.handle.display)
            if avatarView.superview !== self { addSubview(avatarView) }
        } else if avatarViewStorage?.superview === self {
            avatarViewStorage?.removeFromSuperview()
        }
        wantsAvatar = newWantsAvatar

        // Header
        let newHeader = selectAndConfigureHeader(data: data)
        if currentHeaderView !== newHeader {
            currentHeaderView?.removeFromSuperview()
            currentHeaderView = newHeader
            if let h = newHeader, h.superview !== self { addSubview(h) }
        }

        // Content column children
        let contentItems = buildContentColumnList(data: data)
        syncManagedSubviews(parent: self, current: &contentColumnChildren, desired: contentItems)

        // Parents
        let parents = resolveActiveParentContainers(data: data)
        syncManagedSubviews(parent: self, current: &activeParents, desired: parents)

        lastPreparedFittingWidthKey = nil
        invalidateIntrinsicContentSize()
        setNeedsLayout()
    }

    private func removeAllManaged() {
        for view in contentColumnChildren { view.removeFromSuperview() }
        contentColumnChildren = []
        currentHeaderView?.removeFromSuperview()
        currentHeaderView = nil
        avatarViewStorage?.removeFromSuperview()
        wantsAvatar = false
        for parent in activeParents { parent.removeFromSuperview() }
        activeParents = []
        lastPreparedFittingWidthKey = nil
        invalidateIntrinsicContentSize()
        setNeedsLayout()
    }

    /// 只在自己发的帖子右上角显示「更多」入口。
    private func isOwnPost(_ data: UiTimelineV2.Post) -> Bool {
        guard case .specific(let specific) = onEnum(of: data.accountType) else { return false }
        guard let userKey = data.user?.key else { return false }
        return specific.accountKey.id == userKey.id && specific.accountKey.host == userKey.host
    }

    /// 找最合适的展示者：先沿 responder 链找 VC，找不到就退回 window 的 root，
    /// 再逐层取「最上层已展示」的那个 —— 从子 VC 上 present 时，
    /// 如果它本身不在 window 里（例如被 SwiftUI 托管），alert 会静默失败。
    private var hostViewController: UIViewController? {
        var responder: UIResponder? = self
        while let current = responder {
            if let controller = current as? UIViewController {
                return controller.topmostPresented
            }
            responder = current.next
        }
        return window?.rootViewController?.topmostPresented
    }

    /// 服务端支持「改正文」的平台。微博是隐藏接口、Bluesky 只能删了重发，
    /// 都不在这里；毛象（含 Pleroma）和 Misskey 是全平台都带这个功能。
    private func supportsEditing(_ data: UiTimelineV2.Post) -> Bool {
        switch data.platformId.lowercased() {
        case "mastodon", "misskey":
            return true
        default:
            return false
        }
    }

    private func presentManageMenu(for data: UiTimelineV2.Post) {
        guard let host = hostViewController else { return }
        let sheet = UIAlertController(
            title: String(localized: "status_manage_title"),
            message: nil,
            preferredStyle: .actionSheet
        )
        let accountType = data.accountType
        let statusKey = data.statusKey
        // 置顶是微博的接口，毛象和 Misskey 上点了一定报错，
        // 干脆按平台分菜单，别让用户点了才发现不支持。
        let isWeibo = data.platformId.lowercased() == "vvo"

        if supportsEditing(data) {
            sheet.addAction(
                UIAlertAction(title: String(localized: "status_manage_edit"), style: .default) { [weak self] _ in
                    guard let self, let host = self.hostViewController else { return }
                    StatusEditPresenter.present(
                        from: host,
                        accountType: accountType,
                        statusKey: statusKey
                    )
                }
            )
        }
        if isWeibo {
            sheet.addAction(
                UIAlertAction(title: String(localized: "status_manage_pin"), style: .default) { _ in
                    StatusManageActions.shared.pin(
                        accountType: accountType,
                        statusKey: statusKey,
                        pinned: true
                    ) { error in
                        Self.showManageResult(error, success: String(localized: "status_manage_done_pin"))
                    }
                }
            )
            sheet.addAction(
                UIAlertAction(title: String(localized: "status_manage_unpin"), style: .default) { _ in
                    StatusManageActions.shared.pin(
                        accountType: accountType,
                        statusKey: statusKey,
                        pinned: false
                    ) { error in
                        Self.showManageResult(error, success: String(localized: "status_manage_done_unpin"))
                    }
                }
            )
        }
        sheet.addAction(
            UIAlertAction(title: String(localized: "delete"), style: .destructive) { [weak self] _ in
                self?.presentDeleteConfirm(for: data)
            }
        )
        sheet.addAction(UIAlertAction(title: String(localized: "Cancel"), style: .cancel))
        if let popover = sheet.popoverPresentationController {
            popover.sourceView = self
            popover.sourceRect = CGRect(x: bounds.midX, y: bounds.midY, width: 1, height: 1)
        }
        host.present(sheet, animated: true)
    }

    /// 右上角「截图」入口：直接对该帖弹出长截图面板（离屏全帖渲染 + 保存/分享），
    /// 所有平台通用。用 hosting controller 直接 present，复用现有 StatusShareSheet。
    private func presentScreenshot(for data: UiTimelineV2.Post) {
        guard let host = hostViewController else { return }
        let sheet = StatusShareSheet(
            statusKey: data.statusKey,
            accountType: data.accountType,
            // 长截图渲染只依赖 statusKey/accountType；UiTimelineV2.Post 没有 shareUrl 字段，
            // 这里传空字符串（复制链接/分享文案会为空，截图+保存不受影响）。
            shareUrl: "",
            fxShareUrl: nil,
            fixvxShareUrl: nil,
            onCrossPost: { _ in }
        )
        let controller = UIHostingController(rootView: sheet)
        controller.modalPresentationStyle = .pageSheet
        host.present(controller, animated: true)
    }

    /// 置顶都是网络请求，成败都要让用户看见：
    /// 成功给个轻提示（列表要下拉刷新才会变），失败把微博返回的原因原样带出来。
    private static func showManageResult(_ error: String?, success: String) {
        DispatchQueue.main.async {
            if let error, !error.isEmpty {
                Drops.show(
                    .init(
                        title: String(localized: "status_manage_failed"),
                        subtitle: error,
                        subtitleNumberOfLines: 3,
                        icon: UIImage(fontAwesome: .circleExclamation),
                        duration: .seconds(5)
                    )
                )
            } else {
                Drops.show(
                    .init(
                        title: success,
                        icon: UIImage(fontAwesome: .circleCheck)
                    )
                )
            }
        }
    }

    /// 「点转发 → 用哪个账号」弹层（仅毛象/Misskey 帖）：列出两平台全部已登录账号，逐账号转发/取消。
    /// Post 本身没有 url 字段，这里用 statusKey 的 host+id 按平台构造帖子链接（毛象 web 永久链接 / Misskey note URI），
    /// 交给各账号实例 search(resolve)/ap-show 解析出本地 id 再转发。
    private func presentRepostPicker(for data: UiTimelineV2.Post) {
        guard let host = hostViewController else { return }
        let hostName = data.statusKey.host
        let id = data.statusKey.id
        let statusUrl: String
        if data.platformId.lowercased() == "misskey" {
            statusUrl = "https://\(hostName)/notes/\(id)"
        } else {
            statusUrl = "https://\(hostName)/web/statuses/\(id)"
        }
        let sheet = RepostAccountPickerSheet(
            statusUrl: statusUrl,
            onClose: { [weak host] in host?.dismiss(animated: true) }
        )
        let controller = UIHostingController(rootView: sheet)
        controller.modalPresentationStyle = .pageSheet
        host.present(controller, animated: true)
    }

    private func presentDeleteConfirm(for data: UiTimelineV2.Post) {
        guard let host = hostViewController else { return }
        let alert = UIAlertController(
            title: String(localized: "status_manage_delete_confirm"),
            message: nil,
            preferredStyle: .alert
        )
        alert.addAction(
            UIAlertAction(title: String(localized: "delete"), style: .destructive) { _ in
                DeleteStatusPresenter(accountType: data.accountType, statusKey: data.statusKey)
                    .models.value.delete()
            }
        )
        alert.addAction(UIAlertAction(title: String(localized: "Cancel"), style: .cancel))
        host.present(alert, animated: true)
    }

    private func selectAndConfigureHeader(data: UiTimelineV2.Post) -> UIView? {
        guard let user = data.user else { return nil }
        let topEndView = resolvedTopEndView()
        let showsManage = isOwnPost(data) && !isQuote && !isDetail
        let showsEdit = showsManage && supportsEditing(data)
        topEndView.configure(
            post: data,
            showPlatformLogo: appearance.showPlatformLogo,
            absoluteTimestamp: appearance.absoluteTimestamp,
            isDetail: isDetail,
            showAgentInsight: appearance.aiAgentEnabled && !isQuote,
            showEditButton: showsEdit,
            showManageButton: showsManage,
            onInsightTapped: { [weak self] in
                guard let self else { return }
                let route = DeeplinkRoute.StatusInsight(
                    accountType: data.accountType,
                    statusKey: data.statusKey
                )
                if let url = URL(string: route.toUri()) {
                    self.openURL?(url)
                }
            },
            onEditTapped: { [weak self] in
                guard let self, let host = self.hostViewController else { return }
                StatusEditPresenter.present(
                    from: host,
                    accountType: data.accountType,
                    statusKey: data.statusKey
                )
            },
            onManageTapped: { [weak self] in
                self?.presentManageMenu(for: data)
            },
            onScreenshotTapped: { [weak self] in
                self?.presentScreenshot(for: data)
            },
            preferredContentSizeCategory: appearance.preferredContentSizeCategory
        )
        let onClicked: () -> Void = { [weak self] in self?.onUserTapped() }

        if usesSideAvatar {
            let userHeaderFull = resolvedUserHeaderFull()
            userHeaderFull.avatar.avatarShape = appearance.avatarShape
            userHeaderFull.configure(data: user, subtitle: data.authorSubtitle, trailing: topEndView, onClicked: onClicked,
                                     preferredContentSizeCategory: appearance.preferredContentSizeCategory)
            return userHeaderFull
        } else if isQuote {
            let userHeaderQuote = resolvedUserHeaderQuote()
            userHeaderQuote.avatar.avatarShape = appearance.avatarShape
            userHeaderQuote.configure(data: user, subtitle: data.authorSubtitle, trailing: topEndView, onClicked: onClicked,
                                      preferredContentSizeCategory: appearance.preferredContentSizeCategory)
            return userHeaderQuote
        } else {
            let userHeaderCompat = resolvedUserHeaderCompat()
            userHeaderCompat.avatar.avatarShape = appearance.avatarShape
            userHeaderCompat.configure(data: user, subtitle: data.authorSubtitle, trailing: topEndView, onClicked: onClicked,
                                       postTextContentSizeCategory: appearance.preferredContentSizeCategory)
            return userHeaderCompat
        }
    }

    private func buildContentColumnList(data: UiTimelineV2.Post) -> [UIView] {
        var items: [UIView] = []
        let translationDisplayed = data.translationDisplayState == .translated
        let contentWarnings: [StatusTextContent<UiRichText>] = if let warning = data.contentWarning {
            StatusTextContent.visible(
                original: warning.original,
                translation: warning.translation,
                translationDisplayed: translationDisplayed,
                showOriginalWithTranslation: appearance.showOriginalWithTranslation
            )
        } else {
            []
        }
        let contents = StatusTextContent.visible(
            original: data.content.original,
            translation: data.content.translation,
            translationDisplayed: translationDisplayed,
            showOriginalWithTranslation: appearance.showOriginalWithTranslation
        )
        let hasCW = contentWarnings.contains { !$0.text.isEmpty }
        let showsBody = expand || appearance.expandContentWarning || !hasCW

        // reply-to
        if showsReplyContext, let replyToHandle = data.replyToHandle {
            let replyToContainer = resolvedReplyToContainer()
            replyToContainer.configure(text: String(localized: "Reply to \(replyToHandle)"),
                                       preferredContentSizeCategory: appearance.preferredContentSizeCategory)
            items.append(replyToContainer)
        }

        // translation bar (directly below reply-to and above CW / body text)
        if showTranslate, let bar = data.translationBar {
            let barView = resolvedTranslationBarView()
            barView.configure(
                state: bar,
                preferredContentSizeCategory: appearance.preferredContentSizeCategory,
                animationIdentity: data.stableItemKey
            ) { [weak self] in
                guard let self else { return }
                ClickContextKt.onClicked(bar.clickEvent)(
                    ClickContext(launcher: self.makeLauncher())
                )
            }
            items.append(barView)
        }

        // content warning
        if hasCW {
            let nonEmptyWarnings = contentWarnings.filter { !$0.text.isEmpty }
            let isBilingualCW = nonEmptyWarnings.count > 1
            for contentWarning in nonEmptyWarnings {
                let isOriginalInBilingual = isBilingualCW && contentWarning.cacheKeyOffset == 0
                let contentWarningText = contentWarning.cacheKeyOffset == 0
                    ? resolvedContentWarningText()
                    : resolvedContentWarningTranslationText()
                contentWarningText.configure(
                    text: contentWarning.text,
                    lineLimit: nil,
                    isTextSelectionEnabled: isDetail,
                    onOpenURL: openURL,
                    baseTextStyle: isOriginalInBilingual ? .callout : .body,
                    lineSpacing: 1,
                    baseTextColor: isOriginalInBilingual ? .flarePostSecondaryLabel : .flarePostLabel,
                    preferredContentSizeCategory: appearance.preferredContentSizeCategory
                )
                items.append(contentWarningText)
                if isOriginalInBilingual {
                    items.append(resolvedContentWarningBilingualDivider())
                }
            }
            if !appearance.expandContentWarning {
                let contentWarningToggle = resolvedContentWarningToggle()
                contentWarningToggle.titleLabel?.font = postBodyFont
                contentWarningToggle.setTitle(
                    expand
                        ? String(localized: "mastodon_item_show_less")
                        : String(localized: "mastodon_item_show_more"),
                    for: .normal
                )
                items.append(contentWarningToggle)
            }
        }

        // main body
        let postLineSpacing = appearance.postLineSpacing.richTextLineSpacing(fontSize: postBodyFont.pointSize)
        if showsBody {
            let bodyLineLimit: Int?
            let collapseAboveLineCount: Int?
            let bodySelectionEnabled: Bool
            if isDetail {
                bodySelectionEnabled = true
                bodyLineLimit = nil
                collapseAboveLineCount = nil
            } else if expand {
                bodySelectionEnabled = false
                bodyLineLimit = nil
                collapseAboveLineCount = nil
            } else {
                bodySelectionEnabled = false
                bodyLineLimit = max(maxLine, 1)
                collapseAboveLineCount = maxLine >= 5 ? max(15, maxLine) : max(maxLine, 1)
            }
            let nonEmptyContents = contents.filter { !$0.text.isEmpty }
            let isBilingualBody = nonEmptyContents.count > 1
            for content in nonEmptyContents {
                let isOriginalInBilingual = isBilingualBody && content.cacheKeyOffset == 0
                let bodyText = content.cacheKeyOffset == 0 ? resolvedBodyText() : resolvedBodyTranslationText()
                // X(xQt) 英文长文在 6S 上特别占地方：单独更紧一档行高(1.2)，其余平台走全局 1.3。
                bodyText.lineHeightMultipleOverride = (self.data?.platformId == "xQt") ? 1.1 : nil
                bodyText.clipsToVisibleHeight = expand
                bodyText.configure(
                    text: content.text,
                    lineLimit: bodyLineLimit,
                    isTextSelectionEnabled: bodySelectionEnabled,
                    onOpenURL: openURL,
                    baseTextStyle: isOriginalInBilingual ? .callout : .body,
                    lineSpacing: postLineSpacing,
                    baseTextColor: isOriginalInBilingual ? .flarePostSecondaryLabel : .flarePostLabel,
                    preferredContentSizeCategory: appearance.preferredContentSizeCategory,
                    collapseAboveLineCount: collapseAboveLineCount
                )
                items.append(bodyText)
                if isOriginalInBilingual {
                    items.append(resolvedBodyBilingualDivider())
                }
            }
            if contents.contains(where: { !$0.text.isEmpty }),
               !isDetail,
               !expand,
                showExpandTextButton {
                let expandMoreButton = resolvedExpandMoreButton()
                expandMoreButton.titleLabel?.font = postBodyFont
                items.append(expandMoreButton)
            }
        }

        // poll
        if let poll = data.poll, showMediaInput {
            let pollView = resolvedPollView()
            pollView.configure(data: poll, absoluteTimestamp: appearance.absoluteTimestamp,
                               preferredContentSizeCategory: appearance.preferredContentSizeCategory)
            pollView.onVote = { [weak self] indices in
                guard let self = self else { return }
                poll.onVote(
                    ClickContext(launcher: self.makeLauncher()),
                    indices.map { KotlinInt(value: Int32($0)) }
                )
            }
            items.append(pollView)
        }

        // TLDR (detail-only), after StatusContent (including its poll)
        if isDetail, showTranslate, aiTldrEnabled, data.content.original.isLongText {
            let translateView = resolvedTranslateView()
            translateView.preferredContentSizeCategory = appearance.preferredContentSizeCategory
            translateView.content = data.content.original
            translateView.contentWarning = data.contentWarning?.original
            translateView.isSummaryAvailable = true
            translateView.onLocalHeightInvalidated = { [weak self] in
                self?.notifyLocalHeightInvalidated()
            }
            items.append(translateView)
        }

        let attachmentCornerRadius = isQuote ? StatusQuoteLayout.attachmentCornerRadius : 16

        // media grid
        if !data.images.isEmpty, showMediaInput {
            let mediaView = resolvedMediaView()
            updateSingleMediaHeightLimit()
            mediaView.configure(
                data: data.images,
                sensitive: data.sensitive,
                cornerRadius: attachmentCornerRadius,
                appearanceShowMedia: appearance.showMedia,
                appearanceShowSensitive: appearance.showSensitiveContent,
                appearanceExpandMediaSize: appearance.expandMediaSize,
                appearanceLimitMediaGridToNine: appearance.limitMediaGridToNine,
                appearanceMediaLayout: allowsMediaCarousel ? appearance.mediaLayout.resolve(preferred: data.preferredMediaLayout) : .grid,
                carouselLeadingPadding: carouselEdgePadding + (wantsAvatar ? avatarSize + Self.mainRowSpacing : 0),
                carouselTrailingPadding: carouselEdgePadding
            )
            mediaView.onMediaClicked = { [weak self] media, index in
                guard let self else { return }
                let preview: String? = switch onEnum(of: media) {
                case .image(let image): image.previewUrl
                case .video(let video): video.thumbnailUrl
                case .ugoira(let animation): animation.previewUrl
                case .gif(let gif): gif.previewUrl
                case .audio: nil
                }
                IOSTimelineMediaActions.open(
                    post: data,
                    statusKey: data.statusKey,
                    index: Int32(index),
                    preview: preview,
                    openURL: { [weak self] url in self?.openURL?(url) }
                )
            }
            mediaView.onMediaMenuAction = { media, action in
                IOSTimelineMediaActions.handler(data, media, action)
            }
            mediaView.onLocalHeightInvalidated = { [weak self] in
                self?.notifyLocalHeightInvalidated()
            }
            items.append(mediaView)
        }

        // card (only when no images & no quote & enabled)
        if let card = data.card,
           showMediaInput,
           data.images.isEmpty,
           quotes.isEmpty,
           appearance.showLinkPreview {
            if appearance.compatLinkPreview {
                let compatCardView = resolvedCompatCardView(cornerRadius: attachmentCornerRadius)
                compatCardView.layer.cornerRadius = attachmentCornerRadius
                compatCardView.configure(data: card, preferredContentSizeCategory: appearance.preferredContentSizeCategory)
                compatCardView.onOpenURL = { [weak self] in self?.openURL?($0) }
                items.append(compatCardView)
            } else {
                let normalCardView = resolvedNormalCardView(cornerRadius: attachmentCornerRadius)
                normalCardView.layer.cornerRadius = attachmentCornerRadius
                normalCardView.configure(data: card, preferredContentSizeCategory: appearance.preferredContentSizeCategory)
                normalCardView.onOpenURL = { [weak self] in self?.openURL?($0) }
                items.append(normalCardView)
            }
        }

        // quotes (not when self is quote)
        if !quotes.isEmpty, !isQuote {
            updateQuotes(quotes: quotes)
            items.append(resolvedQuotesContainer())
        } else {
            updateQuotes(quotes: [])
        }

        if let replyPreview, showsBody, !isQuote {
            let view = resolvedReplyPreviewView()
            view.configure(
                preview: replyPreview,
                ownerKey: data.stableItemKey,
                configuration: ReplyPreviewUIView.Configuration(
                    showMedia: showMediaInput && appearance.showMedia,
                    showSensitiveContent: appearance.showSensitiveContent,
                    expandContentWarning: appearance.expandContentWarning,
                    showOriginalWithTranslation: appearance.showOriginalWithTranslation,
                    showTranslate: showTranslate,
                    absoluteTimestamp: appearance.absoluteTimestamp,
                    postLineSpacing: appearance.postLineSpacing,
                    avatarShape: appearance.avatarShape,
                    preferredContentSizeCategory: appearance.preferredContentSizeCategory
                )
            )
            items.append(view)
        } else {
            replyPreviewViewStorage?.prepareForReuse()
        }

        if let note = data.communityNote {
            let view = communityNoteViewStorage ?? CommunityNoteUIView()
            communityNoteViewStorage = view
            view.configure(
                note,
                isDetail: isDetail,
                cornerRadius: isQuote ? StatusQuoteLayout.attachmentCornerRadius : 12,
                preferredContentSizeCategory: appearance.preferredContentSizeCategory,
                onOpenURL: { [weak self] url in self?.openURL?(url) }
            )
            items.append(view)
        }

        if showsBody, !isQuote, !data.pluginWidgets.isEmpty {
            let view = pluginWidgetHostViewStorage ?? makeHostedAccessory()
            pluginWidgetHostViewStorage = view
            updatePluginWidgetHostView(view, data: data, width: bounds.width)
            items.append(view)
        } else {
            pluginWidgetHostViewStorage = nil
        }

        // source channel + reactions
        if showMediaInput, !isQuote {
            if let channel = data.sourceChannel {
                let sourceChannelContainer = resolvedSourceChannelContainer()
                sourceChannelContainer.configure(text: channel.name, preferredContentSizeCategory: appearance.preferredContentSizeCategory)
                items.append(sourceChannelContainer)
            }
            if appearance.showEmojiReactions, !data.emojiReactions.isEmpty {
                let reactionView = resolvedReactionView()
                reactionView.configure(data: Array(data.emojiReactions), isDetail: isDetail,
                                       preferredContentSizeCategory: appearance.preferredContentSizeCategory)
                reactionView.onReactionTapped = { [weak self] reaction in
                    guard let self = self else { return }
                    reaction.onClicked(ClickContext(launcher: self.makeLauncher()))
                }
                items.append(reactionView)
            }
        }

        // detail-only full timestamp
        if isDetail {
            let detailTimestampView = resolvedDetailTimestampView()
            detailTimestampView.postTextContentSizeCategory = appearance.preferredContentSizeCategory
            detailTimestampView.absoluteTimestamp = appearance.absoluteTimestamp
            detailTimestampView.set(data: data.createdAt)
            items.append(detailTimestampView)
        }

        // actions
        let hideActions = (appearance.postActionStyle == .hidden && !isDetail) || forceHideActions
        if !hideActions {
            let actionsView = resolvedActionsView()
            actionsView.onOpenURL = { [weak self] in self?.openURL?($0) }
            let lowerPlatform = data.platformId.lowercased()
            if lowerPlatform == "mastodon" || lowerPlatform == "misskey" {
                actionsView.onRepostTapped = { [weak self] in
                    guard let self else { return }
                    self.presentRepostPicker(for: data)
                }
            } else {
                actionsView.onRepostTapped = nil
            }
            actionsView.configure(
                data: Array(data.actions),
                useText: false,
                allowSpacer: true,
                postActionStyle: appearance.postActionStyle,
                postActionLayout: appearance.postActionLayout,
                postActionFixedWidth: appearance.postActionFixedWidth,
                showNumbers: appearance.showNumbers,
                isDetail: isDetail,
                postKey: String(describing: data.statusKey),
                isPostContent: true,
                preferredContentSizeCategory: appearance.preferredContentSizeCategory
            )
            if actionsView.hasVisibleActions {
                let actionsContainer = resolvedActionsContainer()
                actionsContainer.content = actionsView
                items.append(actionsContainer)
            }
        }

        return items
    }

    // MARK: - Pools

    private func resolveActiveParentContainers(data: UiTimelineV2.Post) -> [ParentContainerView] {
        let parentData = showParents ? inlineParents : []
        while parentContainers.count < parentData.count {
            parentContainers.append(ParentContainerView())
        }
        for (i, parent) in parentData.enumerated() {
            let container = parentContainers[i]
            let parentShowsActions = StatusPostLayoutMetrics.hasVisiblePostActions(
                actions: Array(parent.displayPost.actions),
                postActionStyle: appearance.postActionStyle,
                postActionLayout: appearance.postActionLayout,
                isDetail: false
            )
            container.bottomSpacing = StatusPostLayoutMetrics.bottomPadding(showsActions: parentShowsActions) + 14
            container.child.openURL = openURL
            container.child.onLocalHeightInvalidated = { [weak self] in
                self?.notifyLocalHeightInvalidated()
            }
            container.child.configure(
                data: parent.displayPost,
                appearance: appearance,
                withLeadingPadding: true,
                showTranslate: showTranslate,
                quotes: Array(parent.presentation.quotes),
                allowsMediaCarousel: allowsMediaCarousel,
                carouselOuterHorizontalPadding: carouselOuterHorizontalPadding
            )
        }
        return Array(parentContainers.prefix(parentData.count))
    }

    private func updateQuotes(quotes: [UiTimelineV2.Post]) {
        while quoteChildren.count < quotes.count {
            quoteChildren.append(StatusUIKitView())
        }
        while quoteDividers.count < max(0, quotes.count - 1) {
            let d = UIView()
            d.backgroundColor = .separator
            quoteDividers.append(d)
        }
        var desired: [UIView] = []
        for (i, quote) in quotes.enumerated() {
            let child = quoteChildren[i]
            child.openURL = openURL
            child.onLocalHeightInvalidated = { [weak self] in
                self?.notifyLocalHeightInvalidated()
            }
            child.configure(
                data: quote,
                appearance: appearance,
                isQuote: true,
                forceHideActions: true,
                showTranslate: showTranslate,
                allowsMediaCarousel: allowsMediaCarousel
            )
            desired.append(child)
            if i != quotes.count - 1 {
                desired.append(quoteDividers[i])
            }
        }
        if !desired.isEmpty || quotesContainerStorage != nil {
            resolvedQuotesContainer().setChildren(desired)
        }
    }

    func performLightweightPoolCleanup() {
        let activeParentCount: Int
        let activeQuoteCount: Int
        if let data {
            activeParentCount = showParents ? inlineParents.count : 0
            activeQuoteCount = !isQuote ? quotes.count : 0
        } else {
            activeParentCount = 0
            activeQuoteCount = 0
        }

        if let data, !data.images.isEmpty, showMediaInput {
            mediaViewStorage?.performLightweightPoolCleanup()
        } else {
            mediaViewStorage?.prepareForPoolRemoval()
        }

        let hideActions = (appearance.postActionStyle == .hidden && !isDetail) || forceHideActions
        if data != nil, !hideActions {
            actionsViewStorage?.performLightweightPoolCleanup()
        } else {
            actionsViewStorage?.prepareForPoolRemoval()
        }
        if !(showTranslate && data?.translationBar != nil) {
            translationBarViewStorage?.prepareForPoolRemoval()
        }
        if !(data != nil && isDetail && showTranslate && aiTldrEnabled && data?.content.original.isLongText == true) {
            translateViewStorage?.prepareForPoolRemoval()
        }
        if replyPreview == nil || isQuote {
            replyPreviewViewStorage?.prepareForReuse()
        }
        trimParentContainers(activeCount: activeParentCount)
        trimQuoteChildren(activeCount: activeQuoteCount)
        trimQuoteDividers(activeCount: max(0, activeQuoteCount - 1))
    }

    func performDeferredPoolCleanup() {
        let activeParentCount: Int
        let activeQuoteCount: Int
        if let data {
            activeParentCount = showParents ? inlineParents.count : 0
            activeQuoteCount = !isQuote ? quotes.count : 0
        } else {
            activeParentCount = 0
            activeQuoteCount = 0
        }

        for container in parentContainers.prefix(activeParentCount) {
            container.child.performDeferredPoolCleanup()
        }
        for child in quoteChildren.prefix(activeQuoteCount) {
            child.performDeferredPoolCleanup()
        }
        if let data, !data.images.isEmpty, showMediaInput {
            mediaViewStorage?.performDeferredPoolCleanup()
        } else {
            mediaViewStorage?.prepareForPoolRemoval()
        }

        let hideActions = (appearance.postActionStyle == .hidden && !isDetail) || forceHideActions
        if data != nil, !hideActions {
            actionsViewStorage?.performDeferredPoolCleanup()
        } else {
            actionsViewStorage?.prepareForPoolRemoval()
        }
        if !(showTranslate && data?.translationBar != nil) {
            translationBarViewStorage?.prepareForPoolRemoval()
        }
        if !(data != nil && isDetail && showTranslate && aiTldrEnabled && data?.content.original.isLongText == true) {
            translateViewStorage?.prepareForPoolRemoval()
        }
        if replyPreview == nil || isQuote {
            replyPreviewViewStorage?.prepareForReuse()
        }
        trimParentContainers(activeCount: activeParentCount)
        trimQuoteChildren(activeCount: activeQuoteCount)
        trimQuoteDividers(activeCount: max(0, activeQuoteCount - 1))
    }

    private func trimParentContainers(activeCount: Int) {
        guard parentContainers.count > activeCount else { return }
        for container in parentContainers[activeCount...] {
            container.child.prepareForPoolRemoval()
            container.removeFromSuperview()
        }
        parentContainers.removeLast(parentContainers.count - activeCount)
    }

    private func trimQuoteChildren(activeCount: Int) {
        guard quoteChildren.count > activeCount else { return }
        for child in quoteChildren[activeCount...] {
            child.prepareForPoolRemoval()
            child.removeFromSuperview()
        }
        quoteChildren.removeLast(quoteChildren.count - activeCount)
    }

    private func trimQuoteDividers(activeCount: Int) {
        guard quoteDividers.count > activeCount else { return }
        for divider in quoteDividers[activeCount...] {
            divider.removeFromSuperview()
        }
        quoteDividers.removeLast(quoteDividers.count - activeCount)
    }

    private func forwardOpenURL() {
        contentWarningTextStorage?.onOpenURL = openURL
        contentWarningTranslationTextStorage?.onOpenURL = openURL
        bodyTextStorage?.onOpenURL = openURL
        bodyTranslationTextStorage?.onOpenURL = openURL
        normalCardViewStorage?.onOpenURL = { [weak self] in self?.openURL?($0) }
        compatCardViewStorage?.onOpenURL = { [weak self] in self?.openURL?($0) }
        actionsViewStorage?.onOpenURL = { [weak self] in self?.openURL?($0) }
        for container in parentContainers {
            container.child.openURL = openURL
            container.child.forwardOpenURL()
        }
        for child in quoteChildren {
            child.openURL = openURL
            child.forwardOpenURL()
        }
    }

    func autoplayCandidates(prefix: String = "status") -> [TimelineVideoAutoplayCandidate] {
        guard let data, !isHidden, window != nil else { return [] }

        let statusPrefix = "\(prefix):\(String(describing: data.statusKey))"
        var candidates: [TimelineVideoAutoplayCandidate] = []

        if showMediaInput {
            candidates.append(contentsOf: mediaViewStorage?.autoplayCandidates(prefix: statusPrefix) ?? [])
        }

        if showParents {
            for container in parentContainers where container.superview != nil {
                candidates.append(contentsOf: container.child.autoplayCandidates(prefix: "\(statusPrefix):parent"))
            }
        }

        if !isQuote {
            for child in quoteChildren where child.superview != nil {
                candidates.append(contentsOf: child.autoplayCandidates(prefix: "\(statusPrefix):quote"))
            }
        }

        return candidates
    }

    // MARK: - Actions & state transitions

    func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer, shouldReceive touch: UITouch) -> Bool {
        guard gestureRecognizer.view === self,
              let touchedView = touch.view else {
            return true
        }

        if touchedView.firstSuperview(of: UIControl.self) != nil {
            return false
        }

        if touchedView.firstSuperview(of: TranslationBarUIView.self) != nil {
            return false
        }

        if touchedView.firstSuperview(of: CommunityNoteUIView.self) != nil {
            return false
        }

        if touchedView.firstSuperview(of: TimelineHostedAccessoryView.self) != nil {
            return false
        }

        if touchedView.firstSuperview(of: ReplyPreviewUIView.self) != nil {
            return false
        }

        if let nestedStatus = touchedView.firstSuperview(of: StatusUIKitView.self),
           nestedStatus !== self {
            return false
        }

        return true
    }

    @objc private func onRootTapped() {
        guard let data = data else { return }
        data.onClicked(ClickContext(launcher: makeLauncher()))
    }

    @objc private func onAvatarTapped() {
        guard let user = data?.user else { return }
        user.onClicked(ClickContext(launcher: makeLauncher()))
    }

    private func onUserTapped() {
        guard let user = data?.user else { return }
        user.onClicked(ClickContext(launcher: makeLauncher()))
    }

    private func setExpanded(_ expanded: Bool) {
        guard expand != expanded else { return }
        layoutIfNeeded()
        let hiddenBodyTop = contentColumnChildren.first { $0 === contentWarningToggleStorage }
            .map { $0.frame.maxY + 8 }
        expand = expanded
        UIView.performWithoutAnimation {
            rebuild()
            if expanded {
                let width = fittingContentColumnWidth(for: bounds.width)
                // Lay out the full text before animating its clipped viewport.
                for case let body as RichTextUIView in contentColumnChildren
                    where body === bodyTextStorage || body === bodyTranslationTextStorage {
                    if let hiddenBodyTop {
                        body.frame = CGRect(x: bounds.width - width, y: hiddenBodyTop, width: width, height: 0)
                    }
                    body.prepareForFitting(width: width)
                    body.layoutIfNeeded()
                }
            }
        }

        let cell = onLocalHeightInvalidated == nil ? nil : firstSuperview(of: UICollectionViewCell.self)
        let timeline = cell?.firstSuperview(of: TimelineCollectionView.self)
        UIView.animate(withDuration: UIAccessibility.isReduceMotionEnabled ? 0 : 0.25,
                       delay: 0, options: [.beginFromCurrentState, .allowUserInteraction]) {
            self.notifyLocalHeightInvalidated()
            self.layoutIfNeeded()
            if let cell { timeline?.layoutAfterLocalHeightChange(in: cell) }
        } completion: { [weak self] _ in
            if timeline == nil { self?.invalidateContainingCollectionLayout() }
        }
    }

    private func invalidateContainingCollectionLayout() {
        invalidateIntrinsicContentSize()
        setNeedsLayout()
        var responder: UIResponder? = self
        var cellRef: UICollectionViewCell?
        while let current = responder {
            if cellRef == nil, let cell = current as? UICollectionViewCell {
                cellRef = cell
            }
            if let collectionView = current as? UICollectionView {
                if let cell = cellRef, let indexPath = collectionView.indexPath(for: cell) {
                    let context = UICollectionViewLayoutInvalidationContext()
                    context.invalidateItems(at: [indexPath])
                    collectionView.collectionViewLayout.invalidateLayout(with: context)
                }
                // iOS 15 回退：早年这里用 performBatchUpdates(nil) 强制立即重排，但在
                // 展开/收起动画的 completion 里再次进入 performBatchUpdates 会触发
                // UICollectionView 重入断言崩溃（崩溃栈：_performBatchUpdates 的
                // completion 中再进一次）。invalidateLayout(with:) 已足以让瀑布流布局
                // 重新查询单元高度，移除这个冗余且危险的空批次更新。
                return
            }
            responder = current.next
        }
    }

    private func notifyLocalHeightInvalidated() {
        lastPreparedFittingWidthKey = nil
        invalidateIntrinsicContentSize()
        setNeedsLayout()
        onLocalHeightInvalidated?()
    }

    private func resolvedReplyPreviewView() -> ReplyPreviewUIView {
        if let view = replyPreviewViewStorage { return view }
        let view = ReplyPreviewUIView()
        view.onOpenURL = { [weak self] url in self?.openURL?(url) }
        view.onLocalHeightChanged = { [weak self] in
            guard let self else { return }
            self.notifyLocalHeightInvalidated()
            if let cell = self.firstSuperview(of: UICollectionViewCell.self),
               let timeline = cell.firstSuperview(of: TimelineCollectionView.self) {
                timeline.layoutAfterLocalHeightChange(in: cell)
            } else {
                self.invalidateContainingCollectionLayout()
            }
        }
        replyPreviewViewStorage = view
        return view
    }

    private func makeHostedAccessory() -> TimelineHostedAccessoryView {
        let hosted = TimelineHostedAccessoryView()
        hosted.onHeightChanged = { [weak self, weak hosted] in
            guard let self, let hosted, hosted.superview === self, hosted.bounds.width > 1 else { return }
            let fitted = ceil(hosted.fittingHeight(for: hosted.bounds.width))
            guard fitted.isFinite, fitted > 0, abs(fitted - hosted.bounds.height) > 0.5 else { return }
            self.notifyLocalHeightInvalidated()
            if let cell = self.firstSuperview(of: UICollectionViewCell.self),
               let timeline = cell.firstSuperview(of: TimelineCollectionView.self) {
                timeline.layoutAfterLocalHeightChange(in: cell)
            } else {
                self.invalidateContainingCollectionLayout()
            }
        }
        return hosted
    }

    private func updatePluginWidgetHostView(
        _ view: TimelineHostedAccessoryView,
        data: UiTimelineV2.Post,
        width: CGFloat
    ) {
        let accountTypeKey = String(describing: data.accountType)
        let key = PluginWidgetHostKey(
            accountTypeKey: accountTypeKey,
            statusKey: data.statusKey,
            renderHash: data.renderHash,
            preferredContentSizeCategory: appearance.preferredContentSizeCategory,
            width: Int(width)
        )
        let dynamicSize = FlareDynamicType.dynamicTypeSize(for: appearance.preferredContentSizeCategory)
        let cards = Array(data.pluginWidgets)
        let postIdentity = "\(accountTypeKey):\(data.statusKey)"
        view.update(
            AnyView(
                PluginWidgetStackView(cards: cards, postIdentity: postIdentity)
                    .dynamicTypeSize(dynamicSize)
                    .environment(\.openURL, OpenURLAction { [weak self] url in
                        self?.openURL?(url)
                        return .handled
                    })
            ),
            key: AnyHashable(key)
        )
    }

    fileprivate func makeLauncher() -> AppleUriLauncher {
        AppleUriLauncher(openUrl: OpenURLAction { [weak self] url in
            self?.openURL?(url)
            return .handled
        })
    }
}

// MARK: - ReplyToRowView (replaces replyToRow UIStackView)

private final class ReplyToRowView: UIView, ManualLayoutMeasurable, TimelineHeightProviding {
    private let icon = UIImageView(image: UIImage(fontAwesome: .reply))
    private let label = UILabel()
    private static let iconSize: CGFloat = 12
    private static let spacing: CGFloat = 4
    private static let verticalPadding: CGFloat = 4

    override init(frame: CGRect) {
        super.init(frame: frame)
        icon.tintColor = .flarePostSecondaryLabel
        icon.contentMode = .scaleAspectFit
        addSubview(icon)

        label.font = .preferredFont(forTextStyle: .caption1)
        label.textColor = .flarePostSecondaryLabel
        label.adjustsFontForContentSizeCategory = true
        label.numberOfLines = 0
        addSubview(label)
    }
    required init?(coder: NSCoder) { fatalError("init(coder:) not supported") }

    func configure(text: String, preferredContentSizeCategory: UIContentSizeCategory) {
        label.setPostText(text, preferredContentSizeCategory: preferredContentSizeCategory)
        invalidateIntrinsicContentSize()
        setNeedsLayout()
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let s = Self.iconSize
        let labelX = s + Self.spacing
        let labelW = max(bounds.width - labelX, 0)
        let labelHeight = ceil(label.textRect(
            forBounds: CGRect(x: 0, y: 0, width: labelW, height: .greatestFiniteMagnitude),
            limitedToNumberOfLines: 0
        ).height)
        let contentCenterY = Self.verticalPadding + max(labelHeight, s) / 2
        icon.frame = CGRect(x: 0, y: contentCenterY - s / 2, width: s, height: s)
        label.frame = CGRect(x: labelX, y: contentCenterY - labelHeight / 2, width: labelW, height: labelHeight)
    }

    override func sizeThatFits(_ size: CGSize) -> CGSize {
        CGSize(width: size.width, height: timelineHeight(for: size.width) ?? 0)
    }

    func timelineHeight(for width: CGFloat) -> CGFloat? {
        guard width > 0, width.isFinite else { return nil }
        let labelW = max(width - Self.iconSize - Self.spacing, 0)
        let labelH = label.textRect(
            forBounds: CGRect(x: 0, y: 0, width: labelW, height: .greatestFiniteMagnitude),
            limitedToNumberOfLines: 0
        ).height
        return ceil(max(labelH, Self.iconSize)) + Self.verticalPadding * 2
    }

    override func systemLayoutSizeFitting(
        _ targetSize: CGSize,
        withHorizontalFittingPriority horizontalFittingPriority: UILayoutPriority,
        verticalFittingPriority: UILayoutPriority
    ) -> CGSize {
        sizeThatFits(CGSize(width: targetSize.width, height: .greatestFiniteMagnitude))
    }
}

// MARK: - SourceChannelRowView (replaces sourceChannelRow UIStackView)

private final class SourceChannelRowView: UIView, ManualLayoutMeasurable, TimelineHeightProviding {
    private let icon = UIImageView(image: UIImage(fontAwesome: .tv))
    private let label = UILabel()
    private static let iconSize: CGFloat = 12
    private static let spacing: CGFloat = 4

    override init(frame: CGRect) {
        super.init(frame: frame)
        icon.tintColor = .flarePostSecondaryLabel
        icon.contentMode = .scaleAspectFit
        addSubview(icon)

        label.font = .preferredFont(forTextStyle: .footnote)
        label.textColor = .flarePostSecondaryLabel
        label.adjustsFontForContentSizeCategory = true
        label.numberOfLines = 0
        addSubview(label)
    }
    required init?(coder: NSCoder) { fatalError("init(coder:) not supported") }

    func configure(
        text: String,
        icon: FontAwesomeIcon = .tv,
        preferredContentSizeCategory: UIContentSizeCategory
    ) {
        self.icon.image = UIImage(fontAwesome: icon)
        label.setPostText(text, preferredContentSizeCategory: preferredContentSizeCategory)
        invalidateIntrinsicContentSize()
        setNeedsLayout()
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let s = Self.iconSize
        let labelX = s + Self.spacing
        let labelW = max(bounds.width - labelX, 0)
        let labelH = label.textRect(
            forBounds: CGRect(x: 0, y: 0, width: labelW, height: .greatestFiniteMagnitude),
            limitedToNumberOfLines: 0
        ).height
        icon.frame = CGRect(x: 0, y: (ceil(labelH) - s) / 2, width: s, height: s)
        label.frame = CGRect(x: labelX, y: 0, width: labelW, height: ceil(labelH))
    }

    override func sizeThatFits(_ size: CGSize) -> CGSize {
        CGSize(width: size.width, height: timelineHeight(for: size.width) ?? 0)
    }

    func timelineHeight(for width: CGFloat) -> CGFloat? {
        guard width > 0, width.isFinite else { return nil }
        let labelW = max(width - Self.iconSize - Self.spacing, 0)
        let labelH = label.textRect(
            forBounds: CGRect(x: 0, y: 0, width: labelW, height: .greatestFiniteMagnitude),
            limitedToNumberOfLines: 0
        ).height
        return ceil(max(labelH, Self.iconSize))
    }

    override func systemLayoutSizeFitting(
        _ targetSize: CGSize,
        withHorizontalFittingPriority horizontalFittingPriority: UILayoutPriority,
        verticalFittingPriority: UILayoutPriority
    ) -> CGSize {
        sizeThatFits(CGSize(width: targetSize.width, height: .greatestFiniteMagnitude))
    }
}

// MARK: - ActionsContainerView

private final class ActionsContainerView: UIView, ManualLayoutMeasurable, TimelineHeightProviding {
    var content: UIView? {
        didSet {
            guard oldValue !== content else { return }
            oldValue?.removeFromSuperview()
            if let c = content, c.superview !== self { addSubview(c) }
            setNeedsLayout()
        }
    }
    private static let topPadding: CGFloat = 0

    override func layoutSubviews() {
        super.layoutSubviews()
        guard let content else { return }
        content.frame = CGRect(
            x: -4,
            y: Self.topPadding,
            width: bounds.width + 8,
            height: max(bounds.height - Self.topPadding, 0)
        )
    }

    override func sizeThatFits(_ size: CGSize) -> CGSize {
        CGSize(width: size.width, height: timelineHeight(for: size.width) ?? 0)
    }

    func timelineHeight(for width: CGFloat) -> CGFloat? {
        guard width > 0, width.isFinite else { return nil }
        guard let content else { return .zero }
        let h = childHeight(of: content, for: width)
        return ceil(h + Self.topPadding)
    }

    override func systemLayoutSizeFitting(
        _ targetSize: CGSize,
        withHorizontalFittingPriority horizontalFittingPriority: UILayoutPriority,
        verticalFittingPriority: UILayoutPriority
    ) -> CGSize {
        sizeThatFits(CGSize(width: targetSize.width, height: .greatestFiniteMagnitude))
    }
}

// MARK: - QuotesContainerView (replaces quotesContainer + quotesStack)

private final class QuotesContainerView: UIView, ManualLayoutMeasurable, TimelineHeightProviding {
    private var managedChildren: [UIView] = []
    private static let spacing: CGFloat = 8
    private static let dividerHeight: CGFloat = 1.0 / UIScreen.main.scale

    override init(frame: CGRect) {
        super.init(frame: frame)
        layer.cornerRadius = StatusQuoteLayout.cornerRadius
        layer.borderWidth = 1
        useSeparatorBorderColor()
        clipsToBounds = true
    }
    required init?(coder: NSCoder) { fatalError("init(coder:) not supported") }

    func setChildren(_ desired: [UIView]) {
        syncManagedSubviews(parent: self, current: &managedChildren, desired: desired)
        invalidateIntrinsicContentSize()
        setNeedsLayout()
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let p = StatusQuoteLayout.padding
        let contentWidth = max(bounds.width - p * 2, 0)
        var y = p
        for (i, child) in managedChildren.enumerated() {
            // Dividers get fixed height
            if child.backgroundColor == .separator && !(child is StatusUIKitView) {
                child.frame = CGRect(x: p, y: y, width: contentWidth, height: Self.dividerHeight)
                y += Self.dividerHeight
            } else {
                let h = childHeight(of: child, for: contentWidth)
                if i == managedChildren.count - 1 {
                    // Place any fractional point left by the dividers before the final quote.
                    let fittedHeight = y + h + p
                    y += max(0, min(bounds.height, ceil(fittedHeight)) - fittedHeight)
                }
                child.frame = CGRect(x: p, y: y, width: contentWidth, height: h)
                y += h
            }
            if i < managedChildren.count - 1 {
                y += Self.spacing
            }
        }
    }

    override func sizeThatFits(_ size: CGSize) -> CGSize {
        CGSize(width: size.width, height: timelineHeight(for: size.width) ?? 0)
    }

    func timelineHeight(for width: CGFloat) -> CGFloat? {
        guard width > 0, width.isFinite else { return nil }
        let p = StatusQuoteLayout.padding
        let contentWidth = max(width - p * 2, 0)
        var h = p
        for (i, child) in managedChildren.enumerated() {
            if child.backgroundColor == .separator && !(child is StatusUIKitView) {
                h += Self.dividerHeight
            } else {
                h += childHeight(of: child, for: contentWidth)
            }
            if i < managedChildren.count - 1 {
                h += Self.spacing
            }
        }
        h += p
        return ceil(h)
    }

    override func systemLayoutSizeFitting(
        _ targetSize: CGSize,
        withHorizontalFittingPriority horizontalFittingPriority: UILayoutPriority,
        verticalFittingPriority: UILayoutPriority
    ) -> CGSize {
        sizeThatFits(CGSize(width: targetSize.width, height: .greatestFiniteMagnitude))
    }
}

private final class CommunityNoteUIView: UIView, TimelineHeightProviding {
    private static let borderWidth: CGFloat = 1
    private static let padding: CGFloat = 12
    private static let titleVerticalPadding: CGFloat = 8

    private let titleBand = UIButton(type: .custom)
    private let titleLabel = UILabel()
    private let noteBody = RichTextUIView()
    private var openTitle: (() -> Void)?

    override init(frame: CGRect) {
        super.init(frame: frame)
        layer.borderWidth = Self.borderWidth
        useSeparatorBorderColor()
        clipsToBounds = true

        titleBand.backgroundColor = .separator
        titleBand.layer.maskedCorners = [.layerMinXMinYCorner, .layerMaxXMinYCorner]
        titleBand.clipsToBounds = true
        titleBand.accessibilityTraits = [.header, .link]
        titleBand.addAction(UIAction { [weak self] _ in self?.openTitle?() }, for: .primaryActionTriggered)

        titleLabel.numberOfLines = 0
        titleLabel.textColor = .flarePostLabel
        titleLabel.accessibilityTraits = .header
        titleBand.addSubview(titleLabel)
        addSubview(titleBand)
        addSubview(noteBody)
    }

    required init?(coder: NSCoder) { fatalError("init(coder:) not supported") }

    func configure(
        _ note: UiCommunityNote,
        isDetail: Bool,
        cornerRadius: CGFloat,
        preferredContentSizeCategory: UIContentSizeCategory,
        onOpenURL: @escaping (URL) -> Void
    ) {
        layer.cornerRadius = cornerRadius
        titleBand.layer.cornerRadius = max(0, cornerRadius - Self.borderWidth)
        let titleURL = note.url.flatMap(URL.init(string:))
        openTitle = titleURL.map { url in { onOpenURL(url) } }
        titleBand.isUserInteractionEnabled = titleURL != nil
        titleBand.isAccessibilityElement = titleURL != nil
        titleBand.accessibilityLabel = note.title
        titleLabel.isAccessibilityElement = titleURL == nil
        titleLabel.text = note.title
        let bodyFont = UIFont.preferredFont(forTextStyle: .body, compatibleWith: UITraitCollection(
            preferredContentSizeCategory: preferredContentSizeCategory
        ))
        titleLabel.font = .boldSystemFont(ofSize: bodyFont.pointSize)
        noteBody.configure(
            text: note.body,
            lineLimit: nil,
            isTextSelectionEnabled: isDetail,
            onOpenURL: onOpenURL,
            baseTextColor: .flarePostLabel,
            preferredContentSizeCategory: preferredContentSizeCategory
        )
        setNeedsLayout()
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let padding = Self.padding
        let border = Self.borderWidth
        let titlePadding = Self.titleVerticalPadding
        let contentWidth = max(bounds.width - padding * 2, 0)
        let titleHeight = titleHeight(for: contentWidth)
        let bandBottom = titleHeight + titlePadding * 2
        titleBand.frame = CGRect(x: border, y: border, width: max(bounds.width - border * 2, 0), height: bandBottom - border)
        titleLabel.frame = CGRect(x: padding - border, y: titlePadding - border, width: contentWidth, height: titleHeight)
        noteBody.frame = CGRect(x: padding, y: bandBottom + padding, width: contentWidth,
                               height: max(bounds.height - bandBottom - padding * 2, 0))
    }

    func timelineHeight(for width: CGFloat) -> CGFloat? {
        guard width.isFinite, width > 0 else { return nil }
        let contentWidth = max(width - Self.padding * 2, 0)
        return titleHeight(for: contentWidth) + Self.titleVerticalPadding * 2
            + childHeight(of: noteBody, for: contentWidth) + Self.padding * 2
    }

    private func titleHeight(for width: CGFloat) -> CGFloat {
        ceil(titleLabel.sizeThatFits(CGSize(width: width, height: .greatestFiniteMagnitude)).height)
    }
}

// MARK: - Parent container

/// Wraps a `StatusUIKitView` with SwiftUI-equivalent leading line overlay and
/// the rendered parent-to-parent/main gap (post bottom + 2pt connector + 12pt top).
private final class ParentContainerView: UIView, ManualLayoutMeasurable, TimelineHeightProviding {
    let child = StatusUIKitView()
    private let line = UIView()
    var bottomSpacing: CGFloat = StatusPostLayoutMetrics.bottomPadding(showsActions: true) + 14 {
        didSet {
            guard bottomSpacing != oldValue else { return }
            invalidateIntrinsicContentSize()
            setNeedsLayout()
        }
    }

    override init(frame: CGRect) {
        super.init(frame: frame)
        line.backgroundColor = .separator
        addSubview(line)
        addSubview(child)
    }
    required init?(coder: NSCoder) { fatalError("init(coder:) not supported") }

    override func layoutSubviews() {
        super.layoutSubviews()
        let w = bounds.width
        let childH = max(bounds.height - bottomSpacing, 0)
        child.frame = CGRect(x: 0, y: 0, width: w, height: childH)
        let avatarSize = child.avatarSize
        let avatarBottom = child.sideAvatarBottom ?? avatarSize
        line.frame = CGRect(x: avatarSize / 2, y: avatarBottom, width: 1, height: max(bounds.height - avatarBottom, 0))
    }

    override func sizeThatFits(_ size: CGSize) -> CGSize {
        CGSize(width: size.width, height: timelineHeight(for: size.width) ?? 0)
    }

    func timelineHeight(for width: CGFloat) -> CGFloat? {
        guard width > 0, width.isFinite else { return nil }
        let childH = childHeight(of: child, for: width)
        return ceil(childH + bottomSpacing)
    }

    override func systemLayoutSizeFitting(
        _ targetSize: CGSize,
        withHorizontalFittingPriority horizontalFittingPriority: UILayoutPriority,
        verticalFittingPriority: UILayoutPriority
    ) -> CGSize {
        sizeThatFits(CGSize(width: targetSize.width, height: .greatestFiniteMagnitude))
    }

    func prepareForFitting(width: CGFloat) {
        bounds = CGRect(x: bounds.minX, y: bounds.minY, width: width, height: bounds.height)
        child.prepareForFitting(width: width)
        invalidateIntrinsicContentSize()
        setNeedsLayout()
    }
}

// MARK: - Helpers

private extension UIView {
    func firstSuperview<T: UIView>(of type: T.Type) -> T? {
        var current: UIView? = self
        while let view = current {
            if let matched = view as? T {
                return matched
            }
            current = view.superview
        }
        return nil
    }
}

private extension UIViewController {
    /// 一直找到最上层已展示的 VC，避免「已经 present 了别的东西」时弹不出来。
    var topmostPresented: UIViewController {
        var controller: UIViewController = self
        while let presented = controller.presentedViewController, !presented.isBeingDismissed {
            controller = presented
        }
        return controller
    }
}

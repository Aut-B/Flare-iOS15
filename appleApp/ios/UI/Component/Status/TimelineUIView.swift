import UIKit
import KotlinSharedUI
import FlareAppleUI

/// UIKit port of `TimelineView`. Manual frame-based layout.
final class TimelineUIView: UIView, ManualLayoutMeasurable, TimelineHeightProviding {
    var appearance = StatusUIKitAppearance(timeline: TimelineAppearance.companion.Default) {
        didSet {
            guard appearance != oldValue else { return }
            rebuildIfNeeded()
        }
    }
    var detailStatusKey: MicroBlogKey? {
        didSet {
            guard detailStatusKey != oldValue else { return }
            rebuildIfNeeded()
        }
    }
    var showTranslate: Bool = true {
        didSet {
            guard showTranslate != oldValue else { return }
            rebuildIfNeeded()
        }
    }
    var aiTldrEnabled: Bool = false {
        didSet {
            guard aiTldrEnabled != oldValue else { return }
            rebuildIfNeeded()
        }
    }
    var onOpenURL: ((URL) -> Void)? {
        didSet { if !isBatchConfiguring { forwardOpenURL() } }
    }
    var onLocalHeightInvalidated: (() -> Void)?

    private var data: UiTimelineV2?
    private var isBatchConfiguring = false
    private var lastRenderSignature: RenderSignature?
    private var lastPreparedFittingWidthKey: Int?
    private var statusViewPreparedForReuse = true
    private var userViewPreparedForReuse = true
    private var userListViewPreparedForReuse = true

    private struct RenderSignature: Equatable {
        let itemKey: String
        let itemType: String
        let renderHash: Int32
        let detailStatusKey: MicroBlogKey?
        let showTranslate: Bool
        let aiTldrEnabled: Bool
        let appearance: StatusUIKitAppearance

        init(
            data: UiTimelineV2,
            appearance: StatusUIKitAppearance,
            detailStatusKey: MicroBlogKey?,
            showTranslate: Bool,
            aiTldrEnabled: Bool
        ) {
            itemKey = data.itemKey ?? ""
            itemType = data.itemType
            renderHash = data.liveRenderHash
            self.detailStatusKey = detailStatusKey
            self.showTranslate = showTranslate
            self.aiTldrEnabled = aiTldrEnabled
            self.appearance = appearance
        }
    }

    private var managedChildren: [UIView] = []
    private var spacing: CGFloat { data is UiTimelineV2.TimelinePostItem ? 2 : 8 }

    private lazy var messageView = StatusTopMessageUIView()
    private lazy var messageContainer = MutablePaddingContainerView(content: messageView)
    private lazy var gapView = TimelineGapUIView()
    private lazy var feedView = FeedUIView()
    private lazy var statusView = StatusUIKitView()
    private lazy var userView = TimelineUserUIView()
    private lazy var userListView = UserListUIView()

    override init(frame: CGRect) {
        super.init(frame: frame)
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) not supported")
    }

    // MARK: - Layout

    override func layoutSubviews() {
        super.layoutSubviews()
        let w = bounds.width
        manualLayoutVertical(views: managedChildren, x: 0, y: 0, width: w, spacing: spacing)
    }

    override func hitTest(_ point: CGPoint, with event: UIEvent?) -> UIView? {
        guard isUserInteractionEnabled, !isHidden, alpha > 0.01 else { return nil }
        if let status = managedChildren.last as? StatusUIKitView,
           let control = status.hitTestOutsetControls(at: convert(point, to: status), with: event) {
            return control
        }
        return super.hitTest(point, with: event)
    }

    override func sizeThatFits(_ size: CGSize) -> CGSize {
        CGSize(width: size.width, height: timelineHeight(for: size.width) ?? 0)
    }

    func timelineHeight(for width: CGFloat) -> CGFloat? {
        guard width > 0, width.isFinite else { return nil }
        return ceil(manualHeightForVertical(views: managedChildren, width: width, spacing: spacing))
    }

    override func systemLayoutSizeFitting(
        _ targetSize: CGSize,
        withHorizontalFittingPriority horizontalFittingPriority: UILayoutPriority,
        verticalFittingPriority: UILayoutPriority
    ) -> CGSize {
        guard horizontalFittingPriority == .required,
              targetSize.width.isFinite,
              targetSize.width > 0 else {
            let w = bounds.width > 0 ? bounds.width : targetSize.width
            if w > 0, w.isFinite {
                prepareForFitting(width: w)
                return sizeThatFits(CGSize(width: w, height: .greatestFiniteMagnitude))
            }
            return super.systemLayoutSizeFitting(
                targetSize,
                withHorizontalFittingPriority: horizontalFittingPriority,
                verticalFittingPriority: verticalFittingPriority
            )
        }
        prepareForFitting(width: targetSize.width)
        return sizeThatFits(CGSize(width: targetSize.width, height: .greatestFiniteMagnitude))
    }

    override var intrinsicContentSize: CGSize {
        guard bounds.width > 0 else { return CGSize(width: UIView.noIntrinsicMetric, height: UIView.noIntrinsicMetric) }
        return sizeThatFits(CGSize(width: bounds.width, height: .greatestFiniteMagnitude))
    }

    // MARK: - Configure

    func configure(data: UiTimelineV2) {
        let signature = RenderSignature(
            data: data,
            appearance: appearance,
            detailStatusKey: detailStatusKey,
            showTranslate: showTranslate,
            aiTldrEnabled: aiTldrEnabled
        )
        self.data = data
        guard lastRenderSignature != signature else {
            forwardOpenURL()
            return
        }
        lastRenderSignature = signature
        lastPreparedFittingWidthKey = nil
        rebuild()
    }

    func configure(
        data: UiTimelineV2,
        appearance: StatusUIKitAppearance,
        detailStatusKey: MicroBlogKey?,
        showTranslate: Bool = true,
        aiTldrEnabled: Bool = false,
        onOpenURL: ((URL) -> Void)?
    ) {
        isBatchConfiguring = true
        self.appearance = appearance
        self.detailStatusKey = detailStatusKey
        self.showTranslate = showTranslate
        self.aiTldrEnabled = aiTldrEnabled
        self.onOpenURL = onOpenURL
        self.data = data
        isBatchConfiguring = false
        let signature = RenderSignature(
            data: data,
            appearance: appearance,
            detailStatusKey: detailStatusKey,
            showTranslate: showTranslate,
            aiTldrEnabled: aiTldrEnabled
        )
        guard lastRenderSignature != signature else {
            forwardOpenURL()
            return
        }
        lastRenderSignature = signature
        lastPreparedFittingWidthKey = nil
        rebuild()
    }

    private func rebuildIfNeeded() {
        guard !isBatchConfiguring, data != nil else { return }
        rebuild()
    }

    private func rebuild() {
        guard let data else {
            syncManagedSubviews(parent: self, current: &managedChildren, desired: [])
            return
        }

        var desired: [UIView] = []
        switch onEnum(of: data) {
        case .gap(let gap):
            gapView.configure(gap: gap)
            desired.append(gapView)
        case .feed(let feed):
            feedView.onOpenURL = onOpenURL
            feedView.configure(
                data: feed,
                showTranslate: showTranslate,
                showOriginalWithTranslation: appearance.showOriginalWithTranslation
            )
            desired.append(feedView)

        case .post(let post):
            statusViewPreparedForReuse = false
            statusView.openURL = onOpenURL
            statusView.onLocalHeightInvalidated = { [weak self] in
                self?.handleLocalHeightInvalidated()
            }
            statusView.configure(
                data: post,
                appearance: appearance,
                isDetail: detailStatusKey == post.statusKey,
                showTranslate: showTranslate,
                aiTldrEnabled: aiTldrEnabled,
                allowsMediaCarousel: true,
                carouselOuterHorizontalPadding: TimelineHorizontalInsets.content
            )
            desired.append(statusView)

        case .timelinePostItem(let item):
            statusViewPreparedForReuse = false
            if let message = item.presentation.message {
                configureMessage(message, topMessageOnly: false, isPost: true)
                desired.append(messageContainer)
            }
            let bodyPost = item.presentation.repost ?? item.post
            statusView.openURL = onOpenURL
            statusView.onLocalHeightInvalidated = { [weak self] in
                self?.handleLocalHeightInvalidated()
            }
            statusView.configure(
                data: bodyPost,
                appearance: appearance,
                isDetail: detailStatusKey == bodyPost.statusKey,
                showTranslate: showTranslate,
                aiTldrEnabled: aiTldrEnabled,
                inlineParents: Array(item.presentation.inlineParents),
                quotes: Array(item.presentation.quotes),
                replyPreview: item.presentation.replyPreview,
                allowsMediaCarousel: true,
                carouselOuterHorizontalPadding: TimelineHorizontalInsets.content
            )
            desired.append(statusView)

        case .user(let user):
            userViewPreparedForReuse = false
            if let message = user.message {
                configureMessage(message, topMessageOnly: false)
                desired.append(messageContainer)
            }
            userView.appearance = appearance
            userView.onOpenURL = onOpenURL
            userView.configure(data: user)
            desired.append(userView)

        case .userList(let userList):
            userListViewPreparedForReuse = false
            if let message = userList.message {
                configureMessage(message, topMessageOnly: false)
                desired.append(messageContainer)
            }
            userListView.appearance = appearance
            userListView.onOpenURL = onOpenURL
            userListView.configure(data: userList)
            desired.append(userListView)

        case .message(let message):
            configureMessage(message, topMessageOnly: true)
            desired.append(messageContainer)
        }
        syncManagedSubviews(parent: self, current: &managedChildren, desired: desired)
        lastPreparedFittingWidthKey = nil
        invalidateIntrinsicContentSize()
        setNeedsLayout()
    }

    private func handleLocalHeightInvalidated() {
        lastPreparedFittingWidthKey = nil
        invalidateIntrinsicContentSize()
        setNeedsLayout()
        onLocalHeightInvalidated?()
    }

    func prepareForReuse() {
        data = nil
        lastRenderSignature = nil
        lastPreparedFittingWidthKey = nil
        invalidateIntrinsicContentSize()
        setNeedsLayout()
    }

    func prepareForDeferredReuseCleanup() {
        data = nil
        lastRenderSignature = nil
        lastPreparedFittingWidthKey = nil
        syncManagedSubviews(parent: self, current: &managedChildren, desired: [])
        performDeferredPoolCleanup()
        invalidateIntrinsicContentSize()
        setNeedsLayout()
    }

    func performLightweightPoolCleanup() {
        let activeStatus: Bool
        let activeUser: Bool
        let activeUserList: Bool
        if let data {
            switch onEnum(of: data) {
            case .post, .timelinePostItem:
                activeStatus = true
                activeUser = false
                activeUserList = false
            case .user:
                activeStatus = false
                activeUser = true
                activeUserList = false
            case .userList:
                activeStatus = false
                activeUser = false
                activeUserList = true
            default:
                activeStatus = false
                activeUser = false
                activeUserList = false
            }
        } else {
            activeStatus = false
            activeUser = false
            activeUserList = false
        }

        if activeStatus {
            statusView.performLightweightPoolCleanup()
            statusViewPreparedForReuse = false
        } else if !statusViewPreparedForReuse {
            statusView.prepareForPoolRemoval()
            statusViewPreparedForReuse = true
        }
        if activeUser {
            userView.performLightweightPoolCleanup()
            userViewPreparedForReuse = false
        } else if !userViewPreparedForReuse {
            userView.prepareForPoolRemoval()
            userViewPreparedForReuse = true
        }
        if activeUserList {
            userListView.performLightweightPoolCleanup()
            userListViewPreparedForReuse = false
        } else if !userListViewPreparedForReuse {
            userListView.prepareForPoolRemoval()
            userListViewPreparedForReuse = true
        }
    }

    func performDeferredPoolCleanup() {
        let activeStatus: Bool
        let activeUser: Bool
        let activeUserList: Bool
        if let data {
            switch onEnum(of: data) {
            case .post, .timelinePostItem:
                activeStatus = true
                activeUser = false
                activeUserList = false
            case .user:
                activeStatus = false
                activeUser = true
                activeUserList = false
            case .userList:
                activeStatus = false
                activeUser = false
                activeUserList = true
            default:
                activeStatus = false
                activeUser = false
                activeUserList = false
            }
        } else {
            activeStatus = false
            activeUser = false
            activeUserList = false
        }

        if activeStatus {
            statusView.performDeferredPoolCleanup()
            statusViewPreparedForReuse = false
        } else if !statusViewPreparedForReuse {
            statusView.prepareForPoolRemoval()
            statusViewPreparedForReuse = true
        }
        if activeUser {
            userView.performDeferredPoolCleanup()
            userViewPreparedForReuse = false
        } else if !userViewPreparedForReuse {
            userView.prepareForPoolRemoval()
            userViewPreparedForReuse = true
        }
        if activeUserList {
            userListView.performDeferredPoolCleanup()
            userListViewPreparedForReuse = false
        } else if !userListViewPreparedForReuse {
            userListView.prepareForPoolRemoval()
            userListViewPreparedForReuse = true
        }
    }

    private func configureMessage(_ message: UiTimelineV2.Message, topMessageOnly: Bool, isPost: Bool = false) {
        messageView.onOpenURL = onOpenURL
        messageView.configure(message: message, topMessageOnly: topMessageOnly,
                              postTextContentSizeCategory: appearance.preferredContentSizeCategory, isAbovePost: isPost,
                              usesSemanticIconTint: appearance.usesSemanticMessageIconTint)

        let leading: CGFloat
        if !appearance.fullWidthPost && !topMessageOnly {
            let traits = UITraitCollection(preferredContentSizeCategory: appearance.preferredContentSizeCategory)
            let iconSize = UIFontMetrics(forTextStyle: .body).scaledValue(for: 15, compatibleWith: traits)
            let avatarWidth = (isPost ? AvatarScaleRole.post : AvatarScaleRole.standard)
                .scaledSize(for: appearance.preferredContentSizeCategory)
            leading = max(0, avatarWidth - iconSize)
        } else {
            leading = 0
        }
        messageContainer.insets = UIEdgeInsets(top: 0, left: leading, bottom: 0, right: 0)
    }

    private func forwardOpenURL() {
        for child in managedChildren {
            switch child {
            case is MutablePaddingContainerView: messageView.onOpenURL = onOpenURL
            case let feed as FeedUIView: feed.onOpenURL = onOpenURL
            case let status as StatusUIKitView: status.openURL = onOpenURL
            case let user as TimelineUserUIView: user.onOpenURL = onOpenURL
            case let list as UserListUIView: list.onOpenURL = onOpenURL
            default: break
            }
        }
    }

    func prepareForFitting(width: CGFloat) {
        guard let data else { return }
        let widthKey = Self.fittingWidthKey(width)
        guard lastPreparedFittingWidthKey != widthKey else { return }
        lastPreparedFittingWidthKey = widthKey
        bounds = CGRect(x: bounds.minX, y: bounds.minY, width: width, height: bounds.height)
        switch onEnum(of: data) {
        case .feed:
            feedView.prepareForFitting(width: width)
        case .post:
            statusView.prepareForFitting(width: width)
        case .timelinePostItem:
            statusView.prepareForFitting(width: width)
        case .userList:
            userListView.prepareForFitting(width: width)
        default:
            break
        }
    }

    private static func fittingWidthKey(_ width: CGFloat) -> Int {
        Int((width * UIScreen.main.scale).rounded(.toNearestOrAwayFromZero))
    }

    func estimatedHeightForFitting(width: CGFloat) -> CGFloat? {
        guard let data else { return nil }
        switch onEnum(of: data) {
        case .feed:
            return feedView.estimatedHeight(for: width)
        case .timelinePostItem(let item) where !item.presentation.quotes.isEmpty || item.presentation.replyPreview != nil:
            prepareForFitting(width: width)
            return sizeThatFits(CGSize(width: width, height: .greatestFiniteMagnitude)).height + 1
        case .userList:
            prepareForFitting(width: width)
            return sizeThatFits(CGSize(width: width, height: .greatestFiniteMagnitude)).height + 1
        default:
            return nil
        }
    }

    func autoplayCandidates(prefix: String) -> [TimelineVideoAutoplayCandidate] {
        guard let data, !isHidden, window != nil else { return [] }
        switch onEnum(of: data) {
        case .post, .timelinePostItem:
            return statusView.autoplayCandidates(prefix: prefix)
        default:
            return []
        }
    }

}

// MARK: - Padding containers (manual layout)

extension UIView {
    static func padding(_ content: UIView, insets: UIEdgeInsets) -> UIView {
        PaddingContainerView(content: content, insets: insets)
    }
}

private final class PaddingContainerView: UIView, ManualLayoutMeasurable, TimelineHeightProviding {
    private let content: UIView
    private let insets: UIEdgeInsets

    init(content: UIView, insets: UIEdgeInsets) {
        self.content = content
        self.insets = insets
        super.init(frame: .zero)
        addSubview(content)
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) not supported")
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        content.frame = bounds.inset(by: insets)
    }

    override func sizeThatFits(_ size: CGSize) -> CGSize {
        CGSize(width: size.width, height: timelineHeight(for: size.width) ?? 0)
    }

    func timelineHeight(for width: CGFloat) -> CGFloat? {
        guard width > 0, width.isFinite else { return nil }
        let innerWidth = max(width - insets.left - insets.right, 0)
        let innerH = childHeight(of: content, for: innerWidth)
        return ceil(innerH + insets.top + insets.bottom)
    }

    override func systemLayoutSizeFitting(
        _ targetSize: CGSize,
        withHorizontalFittingPriority horizontalFittingPriority: UILayoutPriority,
        verticalFittingPriority: UILayoutPriority
    ) -> CGSize {
        sizeThatFits(CGSize(width: targetSize.width, height: .greatestFiniteMagnitude))
    }
}

final class MutablePaddingContainerView: UIView, ManualLayoutMeasurable, TimelineHeightProviding {
    var insets: UIEdgeInsets = .zero {
        didSet {
            invalidateIntrinsicContentSize()
            setNeedsLayout()
        }
    }

    private let content: UIView

    init(content: UIView) {
        self.content = content
        super.init(frame: .zero)
        addSubview(content)
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) not supported")
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        content.frame = bounds.inset(by: insets)
    }

    override func sizeThatFits(_ size: CGSize) -> CGSize {
        CGSize(width: size.width, height: timelineHeight(for: size.width) ?? 0)
    }

    func timelineHeight(for width: CGFloat) -> CGFloat? {
        guard width > 0, width.isFinite else { return nil }
        let innerWidth = max(width - insets.left - insets.right, 0)
        let innerH = childHeight(of: content, for: innerWidth)
        return ceil(innerH + insets.top + insets.bottom)
    }

    override func systemLayoutSizeFitting(
        _ targetSize: CGSize,
        withHorizontalFittingPriority horizontalFittingPriority: UILayoutPriority,
        verticalFittingPriority: UILayoutPriority
    ) -> CGSize {
        sizeThatFits(CGSize(width: targetSize.width, height: .greatestFiniteMagnitude))
    }
}

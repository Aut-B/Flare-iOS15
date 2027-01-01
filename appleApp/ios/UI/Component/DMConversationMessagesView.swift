import ChatLayout
import Kingfisher
import SwiftUI
import FlareAppleUI
import FlareAppleCore
@preconcurrency import KotlinSharedUI

struct DMConversationInput {
    enum LoadState {
        case loading
        case empty
        case error(String?)
        case loaded(itemCount: Int)
    }

    let loadState: LoadState
    let sourceObject: AnyObject?
    let peekItem: (Int) -> UiDMItem?
    let markAccessed: (Int) -> Void

    init(pagingState: PagingState<UiDMItem>) {
        self.sourceObject = pagingState
        switch onEnum(of: pagingState) {
        case .loading:
            self.loadState = .loading
            self.peekItem = { _ in nil }
            self.markAccessed = { _ in }
        case .empty:
            self.loadState = .empty
            self.peekItem = { _ in nil }
            self.markAccessed = { _ in }
        case .error(let error):
            self.loadState = .error(error.error.message)
            self.peekItem = { _ in nil }
            self.markAccessed = { _ in }
        case .success(let success):
            self.loadState = .loaded(itemCount: Int(success.itemCount))
            self.peekItem = { index in success.peek(index: Int32(index)) }
            self.markAccessed = { index in _ = success.get(index: Int32(index)) }
        }
    }

    init(
        loadState: LoadState,
        items: [UiDMItem?],
        onAccessItem: ((Int) -> Void)? = nil,
        sourceObject: AnyObject? = nil
    ) {
        self.loadState = loadState
        self.sourceObject = sourceObject
        self.peekItem = { index in
            guard items.indices.contains(index) else { return nil }
            return items[index]
        }
        self.markAccessed = { index in
            onAccessItem?(index)
        }
    }
}

struct DMConversationMessagesView: UIViewControllerRepresentable {
    let data: PagingState<UiDMItem>
    let onRetry: (MicroBlogKey) -> Void
    let onOpenURL: (URL) -> Void

    @Environment(\.timelineAppearance) private var timelineAppearance
    @Environment(\.globalAppearance) private var globalAppearance
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    func makeUIViewController(context: Context) -> DMConversationMessagesController {
        let controller = DMConversationMessagesController()
        apply(to: controller)
        return controller
    }

    func updateUIViewController(_ controller: DMConversationMessagesController, context: Context) {
        apply(to: controller)
    }

    private func apply(to controller: DMConversationMessagesController) {
        controller.appearance = StatusUIKitAppearance(
            timeline: timelineAppearance,
            preferredContentSizeCategory: FlareDynamicType.contentSizeCategory(for: dynamicTypeSize),
            postLineSpacing: globalAppearance.postLineSpacing
        )
        controller.onRetry = onRetry
        controller.onOpenURL = onOpenURL
        controller.update(data: data)
    }
}

@MainActor
final class DMConversationMessagesController: UIViewController, UICollectionViewDelegate, ChatLayoutDelegate {
    var onRetry: ((MicroBlogKey) -> Void)?
    var onOpenURL: ((URL) -> Void)?
    var appearance = StatusUIKitAppearance(timeline: TimelineAppearance.companion.Default) {
        didSet {
            if #available(iOS 17.0, *) {
                traitOverrides.preferredContentSizeCategory = appearance.preferredContentSizeCategory
            }
            guard oldValue != appearance, isViewLoaded else { return }
            clearAllHeightCache()
            reconfigureVisibleCells()
            collectionView.collectionViewLayout.invalidateLayout()
            collectionView.performBatchUpdates(nil)
        }
    }

    private enum ItemID {
        static let section = 0
        static let empty = "__dm_empty__"
        static let error = "__dm_error__"
        static let loadingPrefix = "__dm_loading_"
        static let messagePrefix = "__dm_message_"
        static let placeholderPrefix = "__dm_placeholder_"
    }

    private struct SnapshotPlan {
        let ids: [String]
        let renderHashes: [String: Int]
        let hasRealContent: Bool
    }

    private let chatLayout = CollectionViewChatLayout()
    private var collectionView: UICollectionView!
    private var dataSource: UICollectionViewDiffableDataSource<Int, String>!
    private var currentInput: DMConversationInput?
    private weak var lastAppliedSourceObject: AnyObject?
    private var itemIndexMap: [String: Int] = [:]
    private var lastAppliedIDs: [String] = []
    private var lastAppliedRenderHashes: [String: Int] = [:]
    private var heightCache: [String: CGFloat] = [:]
    private var heightCacheKeysByItemID: [String: Set<String>] = [:]
    private var hasScrolledToInitialBottom = false
    private var needsInitialScrollToBottom = false
    private var isApplyingSnapshot = false
    private var pendingLayoutInvalidationAfterSnapshot = false
    private var snapshotGeneration = 0

    override func viewDidLoad() {
        super.viewDidLoad()
        if #available(iOS 17.0, *) {
            traitOverrides.preferredContentSizeCategory = appearance.preferredContentSizeCategory
        }
        setupCollectionView()
        setupDataSource()
        view.backgroundColor = .systemGroupedBackground
        view.flareSetTextBackground(.systemGroupedBackground)
        if let currentInput {
            applySnapshot(input: currentInput)
        }
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        if needsInitialScrollToBottom,
           collectionView.bounds.height > 0,
           !isApplyingSnapshot {
            completeInitialScrollToBottom()
        }
    }

    func update(data: PagingState<UiDMItem>) {
        update(input: DMConversationInput(pagingState: data))
    }

    func update(input: DMConversationInput) {
        if isViewLoaded,
           let source = input.sourceObject,
           let lastSource = lastAppliedSourceObject,
           source === lastSource {
            return
        }
        currentInput = input
        guard isViewLoaded else { return }
        applySnapshot(input: input)
    }

    private func setupCollectionView() {
        chatLayout.settings.interItemSpacing = 8
        chatLayout.settings.additionalInsets = UIEdgeInsets(top: 8, left: 0, bottom: 8, right: 0)
        chatLayout.keepContentAtBottomOfVisibleArea = true
        chatLayout.keepContentOffsetAtBottomOnBatchUpdates = true
        chatLayout.processOnlyVisibleItemsOnAnimatedBatchUpdates = true
        chatLayout.delegate = self

        collectionView = UICollectionView(frame: .zero, collectionViewLayout: chatLayout)
        collectionView.translatesAutoresizingMaskIntoConstraints = false
        collectionView.alwaysBounceVertical = true
        collectionView.backgroundColor = .systemGroupedBackground
        collectionView.keyboardDismissMode = .interactive
        collectionView.contentInsetAdjustmentBehavior = .always
        collectionView.automaticallyAdjustsScrollIndicatorInsets = true
        collectionView.delegate = self
        collectionView.register(DMMessageCollectionViewCell.self, forCellWithReuseIdentifier: DMMessageCollectionViewCell.reuseIdentifier)

        view.addSubview(collectionView)
        NSLayoutConstraint.activate([
            collectionView.topAnchor.constraint(equalTo: view.topAnchor),
            collectionView.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            collectionView.trailingAnchor.constraint(equalTo: view.trailingAnchor),
            collectionView.bottomAnchor.constraint(equalTo: view.bottomAnchor),
        ])
    }

    private func setupDataSource() {
        dataSource = UICollectionViewDiffableDataSource<Int, String>(
            collectionView: collectionView
        ) { [weak self] collectionView, indexPath, id in
            guard let self else { return nil }
            let cell = collectionView.dequeueReusableCell(
                withReuseIdentifier: DMMessageCollectionViewCell.reuseIdentifier,
                for: indexPath
            ) as! DMMessageCollectionViewCell
            self.configure(cell, id: id)
            return cell
        }
    }

    private func configure(_ cell: DMMessageCollectionViewCell, id: String) {
        if id.hasPrefix(ItemID.loadingPrefix) || id.hasPrefix(ItemID.placeholderPrefix) {
            cell.configure(
                mode: .placeholder,
                appearance: appearance,
                onRetry: nil,
                onOpenURL: onOpenURL,
                cachedPreferredHeight: nil,
                onPreferredHeightChanged: nil,
                onLocalHeightInvalidated: nil
            )
            return
        }

        if id == ItemID.empty {
            cell.configure(
                mode: .system(text: localized("dm_list_empty", fallback: "No direct messages")),
                appearance: appearance,
                onRetry: nil,
                onOpenURL: onOpenURL,
                cachedPreferredHeight: nil,
                onPreferredHeightChanged: nil,
                onLocalHeightInvalidated: nil
            )
            return
        }

        if id == ItemID.error {
            let message = currentErrorMessage ?? localized("dm_list_error", fallback: "Failed to load direct messages")
            cell.configure(
                mode: .system(text: message),
                appearance: appearance,
                onRetry: nil,
                onOpenURL: onOpenURL,
                cachedPreferredHeight: nil,
                onPreferredHeightChanged: nil,
                onLocalHeightInvalidated: nil
            )
            return
        }

        guard let currentInput,
              let pagingIndex = itemIndexMap[id] else {
            cell.configure(
                mode: .placeholder,
                appearance: appearance,
                onRetry: nil,
                onOpenURL: onOpenURL,
                cachedPreferredHeight: cachedPreferredHeightProvider(for: id),
                onPreferredHeightChanged: nil,
                onLocalHeightInvalidated: nil
            )
            return
        }

        guard let item = currentInput.peekItem(pagingIndex) else {
            cell.configure(
                mode: .placeholder,
                appearance: appearance,
                onRetry: nil,
                onOpenURL: onOpenURL,
                cachedPreferredHeight: nil,
                onPreferredHeightChanged: nil,
                onLocalHeightInvalidated: nil
            )
            return
        }

        cell.configure(
            mode: .message(item),
            appearance: appearance,
            onRetry: { [weak self] key in self?.onRetry?(key) },
            onOpenURL: onOpenURL,
            cachedPreferredHeight: cachedPreferredHeightProvider(for: id),
            onPreferredHeightChanged: { [weak self] width, height in
                self?.applyMeasuredHeight(
                    itemID: id,
                    width: width,
                    height: height
                )
            },
            onLocalHeightInvalidated: { [weak self, weak cell] in
                guard let self, let cell else { return }
                self.handleLocalHeightInvalidated(itemID: id, cell: cell)
            }
        )
    }

    private var currentErrorMessage: String? {
        guard let currentInput,
              case .error(let message) = currentInput.loadState else {
            return nil
        }
        return message
    }

    func collectionView(
        _ collectionView: UICollectionView,
        willDisplay cell: UICollectionViewCell,
        forItemAt indexPath: IndexPath
    ) {
        guard hasScrolledToInitialBottom,
              !isApplyingSnapshot,
              let id = dataSource.itemIdentifier(for: indexPath),
              let pagingIndex = itemIndexMap[id] else {
            return
        }
        currentInput?.markAccessed(pagingIndex)
    }

    private func notifyVisibleItemsAccessed() {
        guard let currentInput else { return }
        for indexPath in collectionView.indexPathsForVisibleItems {
            guard let id = dataSource.itemIdentifier(for: indexPath),
                  let pagingIndex = itemIndexMap[id] else {
                continue
            }
            currentInput.markAccessed(pagingIndex)
        }
    }

    private func applySnapshot(input: DMConversationInput) {
        let wasNearBottom = isNearBottom
        let previousIDs = lastAppliedIDs
        let previousRenderHashes = lastAppliedRenderHashes
        let plan = makeSnapshotPlan(input: input)
        let ids = plan.ids
        lastAppliedSourceObject = input.sourceObject
        clearChangedHeightCache(previousRenderHashes: previousRenderHashes, newRenderHashes: plan.renderHashes)

        if previousIDs == ids {
            if previousRenderHashes == plan.renderHashes {
                return
            }
            let changedIDs = changedItemIDs(
                previousRenderHashes: previousRenderHashes,
                newRenderHashes: plan.renderHashes
            )
            lastAppliedRenderHashes = plan.renderHashes
            reconfigureVisibleCells(onlyIDs: changedIDs)
            invalidateLayoutPreservingPosition(wasNearBottom: wasNearBottom)
            return
        }

        let isRealContent = plan.hasRealContent
        let needsInitialScroll = isRealContent && !hasScrolledToInitialBottom
        let isPrepend = isPrependUpdate(previousIDs: previousIDs, newIDs: ids)
        let shouldAnimate = hasScrolledToInitialBottom && wasNearBottom && !isPrepend

        let translatedSnapshot: ChatLayoutPositionSnapshot? = {
            guard !needsInitialScroll,
                  hasScrolledToInitialBottom,
                  !wasNearBottom,
                  !previousIDs.isEmpty else {
                return nil
            }
            let rawSnapshot = chatLayout.getContentOffsetSnapshot(from: .top)
                ?? chatLayout.getContentOffsetSnapshot(from: .bottom)
            guard let rawSnapshot,
                  previousIDs.indices.contains(rawSnapshot.indexPath.item) else {
                return nil
            }
            let anchorID = previousIDs[rawSnapshot.indexPath.item]
            guard let newIndex = ids.firstIndex(of: anchorID) else {
                return nil
            }
            return ChatLayoutPositionSnapshot(
                indexPath: IndexPath(item: newIndex, section: ItemID.section),
                edge: rawSnapshot.edge,
                offset: rawSnapshot.offset
            )
        }()

        lastAppliedIDs = ids
        lastAppliedRenderHashes = plan.renderHashes
        if !isRealContent, !hasScrolledToInitialBottom {
            needsInitialScrollToBottom = false
        }

        snapshotGeneration += 1
        let generation = snapshotGeneration
        isApplyingSnapshot = true

        var snapshot = NSDiffableDataSourceSnapshot<Int, String>()
        snapshot.appendSections([ItemID.section])
        snapshot.appendItems(ids, toSection: ItemID.section)

        // iOS 15 回退：diffable 动画更新在内存压力下会触发 UICollectionView
        // performBatchUpdates 在动画完成块内重入的断言（长文/长会话阅读闪退），
        // iOS 16 以下一律无动画。
        let animatesDifferences: Bool
        if #available(iOS 16.0, *) {
            animatesDifferences = shouldAnimate
        } else {
            animatesDifferences = false
        }
        dataSource.apply(snapshot, animatingDifferences: animatesDifferences) { [weak self] in
            guard let self, self.snapshotGeneration == generation else { return }
            if needsInitialScroll {
                if self.collectionView.bounds.height > 0 {
                    self.completeInitialScrollToBottom()
                } else {
                    self.needsInitialScrollToBottom = true
                    self.isApplyingSnapshot = false
                }
            } else {
                if wasNearBottom {
                    self.scrollToBottom(animated: false)
                    self.collectionView.layoutIfNeeded()
                } else if let translatedSnapshot,
                          translatedSnapshot.indexPath.item < self.collectionView.numberOfItems(inSection: ItemID.section) {
                    self.chatLayout.restoreContentOffset(with: translatedSnapshot)
                } else {
                    self.collectionView.layoutIfNeeded()
                }
                let shouldPreserveBottom = wasNearBottom || self.isNearBottom
                self.isApplyingSnapshot = false
                if self.pendingLayoutInvalidationAfterSnapshot {
                    self.pendingLayoutInvalidationAfterSnapshot = false
                    self.invalidateLayoutPreservingPosition(wasNearBottom: shouldPreserveBottom)
                }
                if self.hasScrolledToInitialBottom {
                    self.notifyVisibleItemsAccessed()
                }
            }
        }
    }

    private func completeInitialScrollToBottom() {
        needsInitialScrollToBottom = false
        collectionView.layoutIfNeeded()
        scrollToBottom(animated: false)
        collectionView.layoutIfNeeded()
        let maxOffsetY = max(
            -collectionView.adjustedContentInset.top,
            collectionView.contentSize.height - collectionView.bounds.height + collectionView.adjustedContentInset.bottom
        )
        if collectionView.contentOffset.y < maxOffsetY - 1 {
            scrollToBottom(animated: false)
            collectionView.layoutIfNeeded()
        }
        hasScrolledToInitialBottom = true
        isApplyingSnapshot = false
        if pendingLayoutInvalidationAfterSnapshot {
            pendingLayoutInvalidationAfterSnapshot = false
            invalidateLayoutPreservingPosition(wasNearBottom: true)
        }
        notifyVisibleItemsAccessed()
    }

    private func changedItemIDs(
        previousRenderHashes: [String: Int],
        newRenderHashes: [String: Int]
    ) -> Set<String> {
        var changed = Set<String>()
        for (itemID, hash) in newRenderHashes where previousRenderHashes[itemID] != hash {
            changed.insert(itemID)
        }
        for itemID in previousRenderHashes.keys where newRenderHashes[itemID] == nil {
            changed.insert(itemID)
        }
        return changed
    }

    private func isPrependUpdate(previousIDs: [String], newIDs: [String]) -> Bool {
        guard let previousFirst = previousIDs.first(where: { $0.hasPrefix(ItemID.messagePrefix) }),
              let newIndex = newIDs.firstIndex(of: previousFirst) else {
            return false
        }
        return newIndex > 0
    }

    private func makeSnapshotPlan(input: DMConversationInput) -> SnapshotPlan {
        itemIndexMap.removeAll(keepingCapacity: true)
        switch input.loadState {
        case .loading:
            let ids = (0..<5).map { "\(ItemID.loadingPrefix)\($0)" }
            return SnapshotPlan(ids: ids, renderHashes: [:], hasRealContent: false)
        case .error:
            return SnapshotPlan(ids: [ItemID.error], renderHashes: [:], hasRealContent: false)
        case .empty:
            return SnapshotPlan(ids: [ItemID.empty], renderHashes: [:], hasRealContent: false)
        case .loaded(let itemCount):
            guard itemCount > 0 else {
                return SnapshotPlan(ids: [ItemID.empty], renderHashes: [:], hasRealContent: false)
            }

            // Iterate newest-to-oldest (pagingIndex 0..<itemCount) so page overlap retains
            // the freshest entry and never introduces duplicate diffable snapshot identifiers.
            var seenIDs = Set<String>()
            var uniqueEntries: [(id: String, pagingIndex: Int, renderHash: Int?)] = []
            uniqueEntries.reserveCapacity(itemCount)

            for pagingIndex in 0..<itemCount {
                if let item = input.peekItem(pagingIndex) {
                    let id = messageItemID(for: item)
                    guard seenIDs.insert(id).inserted else { continue }
                    uniqueEntries.append((id: id, pagingIndex: pagingIndex, renderHash: item.hash))
                } else {
                    let id = "\(ItemID.placeholderPrefix)\(pagingIndex)"
                    guard seenIDs.insert(id).inserted else { continue }
                    uniqueEntries.append((id: id, pagingIndex: pagingIndex, renderHash: nil))
                }
            }

            var ids: [String] = []
            var renderHashes: [String: Int] = [:]
            ids.reserveCapacity(uniqueEntries.count)

            for entry in uniqueEntries.reversed() {
                ids.append(entry.id)
                itemIndexMap[entry.id] = entry.pagingIndex
                if let renderHash = entry.renderHash {
                    renderHashes[entry.id] = renderHash
                }
            }

            let currentIDs = Set(ids)
            pruneHeightCache(keepingItemIDs: currentIDs)
            return SnapshotPlan(ids: ids, renderHashes: renderHashes, hasRealContent: true)
        }
    }

    private func messageItemID(for item: UiDMItem) -> String {
        "\(ItemID.messagePrefix)\(item.id)"
    }

    private func clearAllHeightCache() {
        heightCache.removeAll(keepingCapacity: true)
        heightCacheKeysByItemID.removeAll(keepingCapacity: true)
    }

    private func heightCacheWidthKey(for width: CGFloat) -> Int {
        Int((width * UIScreen.main.scale).rounded(.toNearestOrAwayFromZero))
    }

    private func messageHeightCacheKey(itemID: String, width: CGFloat) -> String {
        "\(itemID):\(heightCacheWidthKey(for: width))"
    }

    private func cachedPreferredHeightProvider(for itemID: String) -> ((CGFloat) -> CGFloat?)? {
        guard itemID.hasPrefix(ItemID.messagePrefix) else { return nil }
        return { [weak self] width in
            guard let self else { return nil }
            return self.heightCache[self.messageHeightCacheKey(itemID: itemID, width: width)]
        }
    }

    private func applyMeasuredHeight(itemID: String, width: CGFloat, height: CGFloat) {
        guard width > 1, width.isFinite, height > 0, height.isFinite else { return }
        let key = messageHeightCacheKey(itemID: itemID, width: width)
        let correctedHeight = max(ceil(height), 1)
        if let cachedHeight = heightCache[key],
           abs(cachedHeight - correctedHeight) <= 1 {
            return
        }
        heightCache[key] = correctedHeight
        heightCacheKeysByItemID[itemID, default: []].insert(key)
    }

    private func clearChangedHeightCache(previousRenderHashes: [String: Int], newRenderHashes: [String: Int]) {
        for (itemID, newRenderHash) in newRenderHashes {
            guard let previousRenderHash = previousRenderHashes[itemID],
                  previousRenderHash != newRenderHash else {
                continue
            }
            removeHeightCache(for: itemID)
        }
    }

    private func removeHeightCache(for itemID: String) {
        guard let keys = heightCacheKeysByItemID.removeValue(forKey: itemID) else { return }
        for key in keys {
            heightCache.removeValue(forKey: key)
        }
    }

    private func pruneHeightCache(keepingItemIDs: Set<String>) {
        let existing = Set(heightCacheKeysByItemID.keys)
        let removed = existing.subtracting(keepingItemIDs)
        guard !removed.isEmpty else { return }
        for itemID in removed {
            guard let keys = heightCacheKeysByItemID.removeValue(forKey: itemID) else { continue }
            for key in keys {
                heightCache.removeValue(forKey: key)
            }
        }
    }

    private var isNearBottom: Bool {
        guard collectionView.bounds.height > 0 else { return true }
        let maxOffsetY = max(
            -collectionView.adjustedContentInset.top,
            collectionView.contentSize.height - collectionView.bounds.height + collectionView.adjustedContentInset.bottom
        )
        return collectionView.contentOffset.y >= maxOffsetY - 60
    }

    private func scrollToBottom(animated: Bool) {
        let itemCount = collectionView.numberOfItems(inSection: ItemID.section)
        guard itemCount > 0 else { return }
        let indexPath = IndexPath(item: itemCount - 1, section: ItemID.section)
        collectionView.scrollToItem(at: indexPath, at: .bottom, animated: animated)
    }

    private func reconfigureVisibleCells(onlyIDs: Set<String>? = nil) {
        for cell in collectionView.visibleCells {
            guard let indexPath = collectionView.indexPath(for: cell),
                  let id = dataSource.itemIdentifier(for: indexPath),
                  onlyIDs == nil || onlyIDs!.contains(id),
                  let dmCell = cell as? DMMessageCollectionViewCell else {
                continue
            }
            configure(dmCell, id: id)
        }
    }

    func sizeForItem(_ chatLayout: CollectionViewChatLayout, at indexPath: IndexPath) -> ItemSize {
        let width = chatLayout.layoutFrame.width
        guard let id = dataSource.itemIdentifier(for: indexPath) else {
            return .estimated(CGSize(width: width, height: 64))
        }
        if let height = cachedPreferredHeightProvider(for: id)?(width),
           height > 0,
           height.isFinite {
            return .estimated(CGSize(width: width, height: height))
        }
        switch id {
        case ItemID.empty, ItemID.error:
            return .estimated(CGSize(width: width, height: 96))
        default:
            return .estimated(CGSize(width: width, height: 64))
        }
    }

    func alignmentForItem(_ chatLayout: CollectionViewChatLayout, at indexPath: IndexPath) -> ChatItemAlignment {
        .fullWidth
    }

    private func handleLocalHeightInvalidated(itemID: String, cell: DMMessageCollectionViewCell) {
        guard let indexPath = collectionView.indexPath(for: cell),
              dataSource.itemIdentifier(for: indexPath) == itemID else {
            removeHeightCache(for: itemID)
            return
        }
        let width = cell.contentView.bounds.width > 1 ? cell.contentView.bounds.width : chatLayout.layoutFrame.width
        let previousHeight = cachedPreferredHeightProvider(for: itemID)?(width) ?? cell.bounds.height
        removeHeightCache(for: itemID)
        guard width > 1, width.isFinite else { return }
        let newHeight = cell.refreshMeasuredHeight(width: width)
        guard abs(newHeight - previousHeight) > 0.5 else { return }
        if isApplyingSnapshot {
            pendingLayoutInvalidationAfterSnapshot = true
        } else {
            invalidateLayoutPreservingPosition(wasNearBottom: isNearBottom)
        }
    }

    private func invalidateLayoutPreservingPosition(wasNearBottom: Bool) {
        let positionSnapshot = wasNearBottom ? nil : chatLayout.getContentOffsetSnapshot(from: .top)
        collectionView.collectionViewLayout.invalidateLayout()
        collectionView.performBatchUpdates(nil) { [weak self] _ in
            guard let self else { return }
            if wasNearBottom {
                self.scrollToBottom(animated: false)
            } else if let positionSnapshot {
                self.chatLayout.restoreContentOffset(with: positionSnapshot)
            }
        }
    }
}

private final class DMMessageCollectionViewCell: UICollectionViewCell {
    static let reuseIdentifier = "DMMessageCollectionViewCell"

    var cachedPreferredHeight: ((CGFloat) -> CGFloat?)?
    var onPreferredHeightChanged: ((CGFloat, CGFloat) -> Void)?
    var onLocalHeightInvalidated: (() -> Void)?

    private let messageView = DMMessageUIView()
    private var lastPreferredHeightReport: (widthKey: Int, height: CGFloat)?

    override init(frame: CGRect) {
        super.init(frame: frame)
        contentView.addSubview(messageView)
        contentView.backgroundColor = .clear
        backgroundColor = .clear
        messageView.onLocalHeightInvalidated = { [weak self] in
            self?.handleLocalHeightInvalidated()
        }
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) not supported")
    }

    override func prepareForReuse() {
        super.prepareForReuse()
        messageView.prepareForReuse()
        cachedPreferredHeight = nil
        onPreferredHeightChanged = nil
        onLocalHeightInvalidated = nil
        lastPreferredHeightReport = nil
    }

    func configure(
        mode: DMMessageUIView.Mode,
        appearance: StatusUIKitAppearance,
        onRetry: ((MicroBlogKey) -> Void)?,
        onOpenURL: ((URL) -> Void)?,
        cachedPreferredHeight: ((CGFloat) -> CGFloat?)?,
        onPreferredHeightChanged: ((CGFloat, CGFloat) -> Void)?,
        onLocalHeightInvalidated: (() -> Void)?
    ) {
        self.cachedPreferredHeight = cachedPreferredHeight
        self.onPreferredHeightChanged = onPreferredHeightChanged
        self.onLocalHeightInvalidated = onLocalHeightInvalidated
        let didChange = messageView.configure(mode: mode, appearance: appearance, onRetry: onRetry, onOpenURL: onOpenURL)
        if didChange {
            lastPreferredHeightReport = nil
            setNeedsLayout()
        }
    }

    func refreshMeasuredHeight(width: CGFloat) -> CGFloat {
        lastPreferredHeightReport = nil
        let height = measuredHeight(width: width)
        reportPreferredHeight(width: width, height: height)
        return height
    }

    private func handleLocalHeightInvalidated() {
        lastPreferredHeightReport = nil
        contentView.invalidateIntrinsicContentSize()
        setNeedsLayout()
        onLocalHeightInvalidated?()
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        messageView.frame = contentView.bounds
        reportPreferredHeightIfNeeded()
    }

    override func preferredLayoutAttributesFitting(_ layoutAttributes: UICollectionViewLayoutAttributes) -> UICollectionViewLayoutAttributes {
        guard let attributes = layoutAttributes.copy() as? ChatLayoutAttributes else {
            return super.preferredLayoutAttributesFitting(layoutAttributes)
        }
        let width = attributes.layoutFrame.width > 0 ? attributes.layoutFrame.width : layoutAttributes.size.width
        let height: CGFloat
        if let cachedHeight = cachedPreferredHeight?(width),
           cachedHeight > 0,
           cachedHeight.isFinite {
            height = cachedHeight
        } else {
            height = measuredHeight(width: width)
            reportPreferredHeight(width: width, height: height)
        }
        attributes.size = CGSize(width: width, height: max(ceil(height), 1))
        attributes.alignment = .fullWidth
        return attributes
    }

    private func measuredHeight(width: CGFloat) -> CGFloat {
        guard width > 1, width.isFinite else { return 1 }
        return max(ceil(messageView.timelineHeight(for: width) ?? 1), 1)
    }

    private func reportPreferredHeightIfNeeded() {
        let width = contentView.bounds.width
        guard onPreferredHeightChanged != nil,
              width > 1,
              width.isFinite else {
            return
        }
        let widthKey = Int((width * UIScreen.main.scale).rounded(.toNearestOrAwayFromZero))
        if lastPreferredHeightReport?.widthKey == widthKey || cachedPreferredHeight?(width) != nil {
            return
        }
        let height = measuredHeight(width: width)
        reportPreferredHeight(width: width, height: height)
    }

    private func reportPreferredHeight(width: CGFloat, height: CGFloat) {
        guard let onPreferredHeightChanged,
              width > 1,
              width.isFinite,
              height > 0,
              height.isFinite else {
            return
        }
        let widthKey = Int((width * UIScreen.main.scale).rounded(.toNearestOrAwayFromZero))
        if let lastPreferredHeightReport,
           lastPreferredHeightReport.widthKey == widthKey,
           abs(lastPreferredHeightReport.height - height) < 0.5 {
            return
        }
        lastPreferredHeightReport = (widthKey, height)
        onPreferredHeightChanged(width, height)
    }
}

private final class DMMessageUIView: UIView, TimelineHeightProviding {
    enum Mode {
        case placeholder
        case system(text: String)
        case message(UiDMItem?)
    }

    private static let horizontalPadding: CGFloat = 16
    private static let retryButtonSize: CGFloat = 32
    private static let rowSpacing: CGFloat = 6
    private static let metadataSpacing: CGFloat = 4
    private static let maxBubbleWidthFraction: CGFloat = 0.75

    private var avatarSize: CGFloat {
        AvatarScaleRole.dmMessage.scaledSize(for: appearance.preferredContentSizeCategory)
    }

    private let avatarView = AvatarUIView()
    private let retryButton = UIButton(type: .system)
    private let bubbleView = DMBubbleView()
    private let senderNameView = RichTextUIView()
    private let dateLabel = DateTimeUILabel()
    private let statusLabel = UILabel()
    private let systemLabel = UILabel()
    private let placeholderView = DMPlaceholderBubbleView()

    private enum ConfiguredSignature: Equatable {
        case placeholder
        case system(text: String)
        case message(id: String, hash: Int)
    }

    private var mode: Mode = .placeholder
    private var appearance = StatusUIKitAppearance(timeline: TimelineAppearance.companion.Default)
    private var onRetry: ((MicroBlogKey) -> Void)?
    private var onOpenURL: ((URL) -> Void)?
    var onLocalHeightInvalidated: (() -> Void)?
    private var messageKeyForRetry: MicroBlogKey?
    private var lastConfiguredSignature: ConfiguredSignature?
    private var lastConfiguredAppearance: StatusUIKitAppearance?

    override init(frame: CGRect) {
        super.init(frame: frame)
        isOpaque = false
        setupSubviews()
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) not supported")
    }

    private func setupSubviews() {
        avatarView.isHidden = true
        retryButton.isHidden = true
        retryButton.tintColor = .systemRed
        retryButton.setImage(UIImage(fontAwesome: .circleExclamation), for: .normal)
        retryButton.accessibilityLabel = String(
            localized: "dm_retry_message",
            defaultValue: "Retry sending message"
        )
        retryButton.addTarget(self, action: #selector(retryTapped), for: .touchUpInside)

        senderNameView.lineLimit = 1
        senderNameView.baseTextStyle = .caption1
        senderNameView.baseTextColor = .secondaryLabel
        senderNameView.fixedVertical = true
        senderNameView.isHidden = true
        senderNameView.onLocalHeightInvalidated = { [weak self] in
            self?.handleLocalHeightInvalidated()
        }
        bubbleView.onLocalHeightInvalidated = { [weak self] in
            self?.handleLocalHeightInvalidated()
        }

        dateLabel.isHidden = true

        statusLabel.font = .preferredFont(forTextStyle: .caption1)
        statusLabel.adjustsFontForContentSizeCategory = true
        statusLabel.textColor = .secondaryLabel
        statusLabel.numberOfLines = 1
        statusLabel.isHidden = true

        systemLabel.font = .preferredFont(forTextStyle: .body)
        systemLabel.adjustsFontForContentSizeCategory = true
        systemLabel.textColor = .secondaryLabel
        systemLabel.textAlignment = .center
        systemLabel.numberOfLines = 0
        systemLabel.isHidden = true

        placeholderView.isHidden = true

        addSubview(avatarView)
        addSubview(retryButton)
        addSubview(bubbleView)
        addSubview(senderNameView)
        addSubview(dateLabel)
        addSubview(statusLabel)
        addSubview(systemLabel)
        addSubview(placeholderView)
    }

    func prepareForReuse() {
        bubbleView.prepareForReuse()
        messageKeyForRetry = nil
        onRetry = nil
        onOpenURL = nil
        lastConfiguredSignature = nil
        lastConfiguredAppearance = nil
    }

    private func handleLocalHeightInvalidated() {
        invalidateIntrinsicContentSize()
        setNeedsLayout()
        onLocalHeightInvalidated?()
    }

    @discardableResult
    func configure(
        mode: Mode,
        appearance: StatusUIKitAppearance,
        onRetry: ((MicroBlogKey) -> Void)?,
        onOpenURL: ((URL) -> Void)?
    ) -> Bool {
        self.onRetry = onRetry
        self.onOpenURL = onOpenURL

        let signature: ConfiguredSignature
        switch mode {
        case .placeholder:
            signature = .placeholder
        case .system(let text):
            signature = .system(text: text)
        case .message(let item):
            if let item {
                signature = .message(id: item.id, hash: item.hash)
            } else {
                signature = .placeholder
            }
        }

        if lastConfiguredSignature == signature,
           lastConfiguredAppearance == appearance {
            bubbleView.updateCallbacks(onOpenURL: onOpenURL)
            return false
        }

        lastConfiguredSignature = signature
        lastConfiguredAppearance = appearance
        self.mode = mode
        self.appearance = appearance
        dateLabel.absoluteTimestamp = appearance.absoluteTimestamp
        avatarView.avatarShape = appearance.avatarShape

        switch mode {
        case .placeholder:
            configurePlaceholder()
        case .system(let text):
            configureSystem(text: text)
        case .message(let item):
            guard let item else {
                configurePlaceholder()
                setNeedsLayout()
                invalidateIntrinsicContentSize()
                return true
            }
            configureMessage(item)
        }
        setNeedsLayout()
        invalidateIntrinsicContentSize()
        return true
    }

    private func configurePlaceholder() {
        avatarView.isHidden = true
        retryButton.isHidden = true
        bubbleView.isHidden = true
        senderNameView.isHidden = true
        dateLabel.isHidden = true
        statusLabel.isHidden = true
        systemLabel.isHidden = true
        placeholderView.isHidden = false
    }

    private func configureSystem(text: String) {
        avatarView.isHidden = true
        retryButton.isHidden = true
        bubbleView.isHidden = true
        senderNameView.isHidden = true
        dateLabel.isHidden = true
        statusLabel.isHidden = true
        placeholderView.isHidden = true
        systemLabel.isHidden = false
        systemLabel.text = text
    }

    private func configureMessage(_ item: UiDMItem) {
        placeholderView.isHidden = true
        systemLabel.isHidden = true
        bubbleView.isHidden = false
        avatarView.isHidden = !(item.showSender && !item.isFromMe)
        retryButton.isHidden = item.sendState != .failed
        senderNameView.isHidden = !(item.showSender && !item.isFromMe)
        dateLabel.isHidden = item.sendState == .failed || item.sendState == .sending
        statusLabel.isHidden = item.sendState != .sending

        if !avatarView.isHidden {
            avatarView.set(media: item.user.avatar)
        }
        if !senderNameView.isHidden {
            senderNameView.configure(
                text: item.user.name,
                lineLimit: 1,
                isTextSelectionEnabled: false,
                onOpenURL: onOpenURL,
                baseTextStyle: .caption1,
                baseTextColor: .secondaryLabel,
                preferredContentSizeCategory: appearance.preferredContentSizeCategory
            )
        }
        if !dateLabel.isHidden {
            dateLabel.set(data: item.timestamp)
        }
        if !statusLabel.isHidden {
            statusLabel.text = localized("dm_sending", fallback: "Sending")
        }

        messageKeyForRetry = item.key
        bubbleView.configure(
            item: item,
            appearance: appearance,
            onOpenURL: onOpenURL
        )
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        _ = layout(width: bounds.width, assignFrames: true)
    }

    func timelineHeight(for width: CGFloat) -> CGFloat? {
        guard width > 0, width.isFinite else { return nil }
        return layout(width: width, assignFrames: false).height
    }

    private func layout(width: CGFloat, assignFrames: Bool) -> CGSize {
        switch mode {
        case .placeholder:
            let targetWidth = max(width * Self.maxBubbleWidthFraction, 120)
            let size = placeholderView.sizeThatFits(CGSize(width: targetWidth, height: .greatestFiniteMagnitude))
            if assignFrames {
                placeholderView.frame = CGRect(
                    x: Self.horizontalPadding,
                    y: 8,
                    width: min(size.width, targetWidth),
                    height: size.height
                )
            }
            return CGSize(width: width, height: size.height + 16)

        case .system:
            let labelWidth = max(width - Self.horizontalPadding * 2, 1)
            let size = systemLabel.sizeThatFits(CGSize(width: labelWidth, height: .greatestFiniteMagnitude))
            if assignFrames {
                systemLabel.frame = CGRect(
                    x: Self.horizontalPadding,
                    y: 16,
                    width: labelWidth,
                    height: ceil(size.height)
                )
            }
            return CGSize(width: width, height: ceil(size.height) + 32)

        case .message(let item):
            guard let item else {
                return CGSize(width: width, height: 56)
            }
            let availableWidth = max(width - Self.horizontalPadding * 2, 1)
            let maxBubbleWidth = floor(availableWidth * Self.maxBubbleWidthFraction)
            let bubbleSize = bubbleView.sizeThatFits(
                CGSize(width: maxBubbleWidth, height: .greatestFiniteMagnitude)
            )

            let hasAvatar = item.showSender && !item.isFromMe
            let hasRetry = item.sendState == .failed
            let avatarSize = self.avatarSize
            let contentRowHeight = max(bubbleSize.height, hasAvatar ? avatarSize : 0)
            let avatarWidth = hasAvatar ? avatarSize + Self.rowSpacing : 0
            let retryWidth = hasRetry ? Self.retryButtonSize + Self.rowSpacing : 0
            let rowWidth = min(avatarWidth + retryWidth + bubbleSize.width, availableWidth)
            let rowX = item.isFromMe ? width - Self.horizontalPadding - rowWidth : Self.horizontalPadding
            var x = rowX
            let rowY: CGFloat = 4

            if assignFrames {
                if hasAvatar {
                    avatarView.frame = CGRect(x: x, y: rowY + max(contentRowHeight - avatarSize, 0), width: avatarSize, height: avatarSize)
                    x += avatarSize + Self.rowSpacing
                } else {
                    avatarView.frame = .zero
                }

                if hasRetry {
                    retryButton.frame = CGRect(x: x, y: rowY + max((contentRowHeight - Self.retryButtonSize) / 2, 0), width: Self.retryButtonSize, height: Self.retryButtonSize)
                    x += Self.retryButtonSize + Self.rowSpacing
                } else {
                    retryButton.frame = .zero
                }

                bubbleView.frame = CGRect(x: x, y: rowY + max(contentRowHeight - bubbleSize.height, 0), width: bubbleSize.width, height: bubbleSize.height)
            }

            let metadataWidth = max(min(bubbleSize.width, maxBubbleWidth), 1)
            var metadataHeight: CGFloat = 0
            let metadataX = item.isFromMe
                ? width - Self.horizontalPadding - metadataWidth
                : rowX + avatarWidth
            let metadataY = rowY + contentRowHeight + Self.metadataSpacing

            if item.showSender && !item.isFromMe {
                let nameHeight = senderNameView.timelineHeight(for: metadataWidth) ?? 0
                if assignFrames {
                    senderNameView.frame = CGRect(x: metadataX, y: metadataY, width: metadataWidth, height: nameHeight)
                }
                metadataHeight = max(metadataHeight, nameHeight)
            } else if assignFrames {
                senderNameView.frame = .zero
            }

            if item.sendState == .sending {
                let size = statusLabel.sizeThatFits(CGSize(width: metadataWidth, height: .greatestFiniteMagnitude))
                if assignFrames {
                    statusLabel.frame = CGRect(
                        x: metadataX,
                        y: metadataY + metadataHeight,
                        width: metadataWidth,
                        height: ceil(size.height)
                    )
                }
                metadataHeight += ceil(size.height)
            } else if item.sendState != .failed {
                let size = dateLabel.sizeThatFits(CGSize(width: metadataWidth, height: .greatestFiniteMagnitude))
                if assignFrames {
                    dateLabel.frame = CGRect(
                        x: metadataX,
                        y: metadataY + metadataHeight,
                        width: min(size.width, metadataWidth),
                        height: ceil(size.height)
                    )
                }
                metadataHeight += ceil(size.height)
            } else if assignFrames {
                dateLabel.frame = .zero
                statusLabel.frame = .zero
            }

            return CGSize(width: width, height: rowY + contentRowHeight + (metadataHeight > 0 ? Self.metadataSpacing + metadataHeight : 0) + 4)
        }
    }

    @objc private func retryTapped() {
        guard let messageKeyForRetry else { return }
        onRetry?(messageKeyForRetry)
    }
}

private final class DMBubbleView: UIView {
    private enum Content {
        case none
        case text(RichTextUIView)
        case label(UILabel)
        case media(DMMediaPreviewView)
        case status(StatusUIKitView)
    }

    var onLocalHeightInvalidated: (() -> Void)?

    private var content: Content = .none
    private var isOutgoing = false
    private var usesBubbleBackground = true
    private var statusShowsActions = false

    override init(frame: CGRect) {
        super.init(frame: frame)
        isOpaque = false
        layer.cornerRadius = 18
        layer.cornerCurve = .continuous
        clipsToBounds = true
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) not supported")
    }

    func prepareForReuse() {
        switch content {
        case .media(let mediaView):
            mediaView.prepareForReuse()
        case .status:
            removeCurrentContent()
        case .none, .text, .label:
            break
        }
    }

    func updateCallbacks(onOpenURL: ((URL) -> Void)?) {
        switch content {
        case .none, .label:
            break
        case .text(let view):
            view.onOpenURL = onOpenURL
        case .media(let mediaView):
            mediaView.updateOnOpenURL(onOpenURL)
        case .status(let statusView):
            statusView.openURL = onOpenURL
        }
    }

    func configure(
        item: UiDMItem,
        appearance: StatusUIKitAppearance,
        onOpenURL: ((URL) -> Void)?
    ) {
        isOutgoing = item.isFromMe

        switch onEnum(of: item.content) {
        case .text(let message):
            usesBubbleBackground = true
            let textView: RichTextUIView
            if case .text(let existing) = content {
                textView = existing
            } else {
                removeCurrentContent()
                textView = RichTextUIView()
                content = .text(textView)
                addSubview(textView)
            }
            textView.onLocalHeightInvalidated = { [weak self] in
                self?.onLocalHeightInvalidated?()
            }
            textView.configure(
                text: message.text,
                lineLimit: nil,
                isTextSelectionEnabled: false,
                onOpenURL: onOpenURL,
                baseTextStyle: .body,
                lineSpacing: 1,
                baseTextColor: item.isFromMe ? .white : .flareLabel,
                preferredContentSizeCategory: appearance.preferredContentSizeCategory,
                contentKey: item.hash
            )

        case .deleted:
            usesBubbleBackground = false
            let label: UILabel
            if case .label(let existing) = content {
                label = existing
            } else {
                removeCurrentContent()
                label = UILabel()
                content = .label(label)
                addSubview(label)
            }
            label.font = .preferredFont(forTextStyle: .caption1)
            label.adjustsFontForContentSizeCategory = true
            label.textColor = .secondaryLabel
            label.text = localized("dm_deleted", fallback: "Deleted")

        case .media(let message):
            usesBubbleBackground = false
            let mediaView: DMMediaPreviewView
            if case .media(let existing) = content {
                mediaView = existing
            } else {
                removeCurrentContent()
                mediaView = DMMediaPreviewView()
                content = .media(mediaView)
                addSubview(mediaView)
            }
            mediaView.configure(media: message.media, onOpenURL: onOpenURL)

        case .status(let message):
            usesBubbleBackground = true
            statusShowsActions = StatusPostLayoutMetrics.hasVisiblePostActions(
                actions: Array(message.status.actions),
                postActionStyle: appearance.postActionStyle,
                postActionLayout: appearance.postActionLayout,
                isDetail: false
            )
            let statusView: StatusUIKitView
            if case .status(let existing) = content {
                statusView = existing
            } else {
                removeCurrentContent()
                statusView = StatusUIKitView()
                content = .status(statusView)
                addSubview(statusView)
            }
            statusView.onLocalHeightInvalidated = { [weak self] in
                self?.onLocalHeightInvalidated?()
            }
            statusView.openURL = onOpenURL
            statusView.configure(
                data: message.status,
                appearance: appearance,
                isDetail: false,
                isQuote: false,
                withLeadingPadding: false,
                showMedia: appearance.showMedia,
                maxLine: 5,
                showExpandTextButton: true,
                forceHideActions: false,
                showTranslate: true,
                aiTldrEnabled: false,
                showParents: true
            )
        }

        updateBackground()
        setNeedsLayout()
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        let insets = contentInsets
        let contentFrame = bounds.inset(by: insets)
        switch content {
        case .none:
            break
        case .text(let view):
            view.prepareForFitting(width: contentFrame.width)
            view.frame = contentFrame
        case .label(let label):
            label.frame = contentFrame
        case .media(let media):
            media.frame = bounds
        case .status(let status):
            status.frame = contentFrame
        }
    }

    override func sizeThatFits(_ size: CGSize) -> CGSize {
        let maxWidth = max(size.width, 1)
        let insets = contentInsets
        let contentWidth = max(maxWidth - insets.left - insets.right, 1)
        let contentSize: CGSize
        switch content {
        case .none:
            contentSize = .zero
        case .text(let view):
            contentSize = CGSize(width: contentWidth, height: view.timelineHeight(for: contentWidth) ?? 0)
        case .label(let label):
            contentSize = label.sizeThatFits(CGSize(width: contentWidth, height: .greatestFiniteMagnitude))
        case .media(let media):
            contentSize = media.sizeThatFits(CGSize(width: maxWidth, height: .greatestFiniteMagnitude))
            return CGSize(width: contentSize.width, height: contentSize.height)
        case .status(let status):
            contentSize = CGSize(width: contentWidth, height: status.timelineHeight(for: contentWidth) ?? 0)
        }

        let width = min(maxWidth, ceil(contentSize.width + insets.left + insets.right))
        let height = ceil(contentSize.height + insets.top + insets.bottom)
        return CGSize(width: max(width, 44), height: max(height, 24))
    }

    private var contentInsets: UIEdgeInsets {
        guard usesBubbleBackground else { return .zero }
        if case .status = content {
            return UIEdgeInsets(
                top: StatusPostLayoutMetrics.topPadding,
                left: 14,
                bottom: StatusPostLayoutMetrics.bottomPadding(showsActions: statusShowsActions),
                right: 14
            )
        }
        return UIEdgeInsets(top: 8, left: 14, bottom: 8, right: 14)
    }

    private func updateBackground() {
        if usesBubbleBackground {
            backgroundColor = isOutgoing ? .systemBlue : .secondarySystemGroupedBackground
            self.flareSetTextBackground(backgroundColor)
            layer.cornerRadius = 18
        } else {
            backgroundColor = .clear
            self.flareSetTextBackground(nil)
            layer.cornerRadius = 12
        }
    }

    private func removeCurrentContent() {
        switch content {
        case .none:
            break
        case .text(let view):
            view.removeFromSuperview()
        case .label(let label):
            label.removeFromSuperview()
        case .media(let media):
            media.removeFromSuperview()
        case .status(let status):
            status.removeFromSuperview()
        }
        content = .none
    }
}

private final class DMMediaPreviewView: UIView {
    private struct MediaSignature: Equatable {
        let imageURL: String
        let customHeaders: [String: String]?
        let proxyDescription: String
        let isGif: Bool
        let aspectRatio: CGFloat
        let playIconHidden: Bool
    }

    private let imageView = UIImageView()
    private let playIconView = UIImageView(image: UIImage(fontAwesome: .circlePlay))
    private var aspectRatio: CGFloat = 1
    private var onOpenURL: ((URL) -> Void)?
    private var imageRouteURL: URL?
    private var lastSignature: MediaSignature?

    override init(frame: CGRect) {
        super.init(frame: frame)
        clipsToBounds = true
        layer.cornerRadius = 12
        layer.cornerCurve = .continuous
        backgroundColor = .secondarySystemGroupedBackground
        imageView.contentMode = .scaleAspectFill
        imageView.clipsToBounds = true
        playIconView.tintColor = .white
        playIconView.contentMode = .scaleAspectFit
        playIconView.isHidden = true
        addSubview(imageView)
        addSubview(playIconView)
        let tap = UITapGestureRecognizer(target: self, action: #selector(tapped))
        addGestureRecognizer(tap)
        isUserInteractionEnabled = true
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) not supported")
    }

    func prepareForReuse() {
        lastSignature = nil
        onOpenURL = nil
        imageRouteURL = nil
        imageView.cancelMediaLoad()
        imageView.image = nil
        playIconView.isHidden = true
    }

    func updateOnOpenURL(_ onOpenURL: ((URL) -> Void)?) {
        self.onOpenURL = onOpenURL
    }

    func configure(media: UiMedia, onOpenURL: ((URL) -> Void)?) {
        self.onOpenURL = onOpenURL

        let imageURL: String
        let customHeaders: [String: String]?
        let resolvedAspectRatio: CGFloat
        let playIconHidden: Bool
        let resolvedRouteURL: URL?
        switch onEnum(of: media) {
        case .image(let image):
            imageURL = image.previewUrl
            customHeaders = image.customHeaders
            resolvedAspectRatio = boundedAspectRatio(CGFloat(image.aspectRatio))
            playIconHidden = true
            resolvedRouteURL = URL(string: DeeplinkRoute.Media.MediaImage(uri: image.url, previewUrl: image.previewUrl, customHeaders: image.customHeaders, proxy: image.proxy).toUri())
        case .ugoira(let animation):
            imageURL = animation.previewUrl
            customHeaders = animation.customHeaders
            resolvedAspectRatio = boundedAspectRatio(CGFloat(animation.aspectRatio))
            playIconHidden = false
            resolvedRouteURL = nil
        case .gif(let gif):
            imageURL = gif.url
            customHeaders = gif.customHeaders
            resolvedAspectRatio = boundedAspectRatio(CGFloat(gif.aspectRatio))
            playIconHidden = false
            resolvedRouteURL = URL(string: DeeplinkRoute.OpenLinkDirectly(url: gif.url).toUri())
        case .video(let video):
            imageURL = video.thumbnailUrl
            customHeaders = video.customHeaders
            resolvedAspectRatio = boundedAspectRatio(CGFloat(video.aspectRatio))
            playIconHidden = false
            resolvedRouteURL = URL(string: DeeplinkRoute.OpenLinkDirectly(url: video.url).toUri())
        case .audio(let audio):
            imageURL = audio.previewUrl ?? ""
            customHeaders = audio.customHeaders
            resolvedAspectRatio = 1.6
            playIconHidden = true
            resolvedRouteURL = URL(string: DeeplinkRoute.OpenLinkDirectly(url: audio.url).toUri())
        }

        imageRouteURL = resolvedRouteURL
        let signature = MediaSignature(
            imageURL: imageURL,
            customHeaders: customHeaders,
            proxyDescription: String(describing: media.proxy),
            isGif: media is UiMediaGif,
            aspectRatio: resolvedAspectRatio,
            playIconHidden: playIconHidden
        )
        guard lastSignature != signature else { return }
        lastSignature = signature

        aspectRatio = resolvedAspectRatio
        playIconView.isHidden = playIconHidden
        imageView.cancelMediaLoad()
        imageView.image = nil

        if URL(string: imageURL) != nil {
            imageView.setMedia(media is UiMediaGif ? media : media.preview, options: kingfisherOptions(customHeaders: customHeaders))
        }
        setNeedsLayout()
    }

    private func kingfisherOptions(customHeaders: [String: String]?) -> KingfisherOptionsInfo {
        var options: KingfisherOptionsInfo = [.transition(.fade(0.2)), .cacheOriginalImage, .backgroundDecode]
        if let customHeaders, !customHeaders.isEmpty {
            options.append(.requestModifier(AnyModifier { request in
                var request = request
                for (key, value) in customHeaders {
                    request.setValue(value, forHTTPHeaderField: key)
                }
                return request
            }))
        }
        return options
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        imageView.frame = bounds
        let playSize: CGFloat = 42
        playIconView.frame = CGRect(
            x: (bounds.width - playSize) / 2,
            y: (bounds.height - playSize) / 2,
            width: playSize,
            height: playSize
        )
    }

    override func sizeThatFits(_ size: CGSize) -> CGSize {
        let width = min(max(size.width, 160), 360)
        let height = min(max(width / aspectRatio, 120), 320)
        return CGSize(width: width, height: height)
    }

    private func boundedAspectRatio(_ rawValue: CGFloat) -> CGFloat {
        guard rawValue.isFinite, rawValue > 0 else { return 1 }
        return min(max(rawValue, 0.75), 2.2)
    }

    @objc private func tapped() {
        guard let imageRouteURL else { return }
        onOpenURL?(imageRouteURL)
    }
}

private final class DMPlaceholderBubbleView: UIView {
    override init(frame: CGRect) {
        super.init(frame: frame)
        isOpaque = false
        backgroundColor = .secondarySystemGroupedBackground
        layer.cornerRadius = 18
        layer.cornerCurve = .continuous
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) not supported")
    }

    override func sizeThatFits(_ size: CGSize) -> CGSize {
        CGSize(width: min(max(size.width * 0.72, 180), 320), height: 44)
    }
}

private func localized(_ key: String, fallback: String) -> String {
    NSLocalizedString(key, tableName: nil, bundle: .main, value: fallback, comment: "")
}

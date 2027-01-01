import SwiftUI
import FlareAppleUI
import UIKit
import KotlinSharedUI
import CHTCollectionViewWaterfallLayoutObjC
import FlareAppleCore

// MARK: - SwiftUI Wrapper

struct UIGalleryTimelinePagingView: UIViewControllerRepresentable {
    let data: PagingState<UiTimelineV2>?
    var topContentInset: CGFloat = 0
    var suppressInitialRefreshIndicator = false
    var onIsAtTopChanged: (Bool) -> Void = { _ in }
    // 仅主页时间线开启：滚动时联动隐藏/显示顶栏+底栏。
    var autoHideChrome = false
    @Environment(\.timelineAppearance) private var timelineAppearance
    @Environment(\.globalAppearance.postLineSpacing) private var postLineSpacing
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @Environment(\.translateConfig) private var translateConfig
    @Environment(\.openURL) private var openURL
    @Environment(\.launchSessionChallenge) private var launchSessionChallenge
    @Environment(\.refresh) private var refreshAction: RefreshAction?
    @Environment(\.timelineReading) private var reading
    @Environment(\.tabBarNotificationCenter) private var tabBarNotificationCenter

    func makeCoordinator() -> TabBarScrollToTopObserver { TabBarScrollToTopObserver() }

    func makeUIViewController(context: Context) -> UIGalleryTimelineController {
        let controller = UIGalleryTimelineController()
        apply(to: controller)
        if let data {
            controller.update(data: data)
        }
        return controller
    }

    func updateUIViewController(_ controller: UIGalleryTimelineController, context: Context) {
        controller.refreshCallback = refreshAction.map { action in
            { await action() }
        }
        controller.openURL = { url in openURL.callAsFunction(url) }
        controller.onSessionChallenge = launchSessionChallenge
        controller.onIsAtTopChanged = onIsAtTopChanged
        controller.autoHidesChrome = autoHideChrome
        controller.reading = reading
        controller.topContentInset = topContentInset
        controller.suppressInitialRefreshIndicator = suppressInitialRefreshIndicator
        // Apply data before appearance so the appearance setter's reconfigure
        // sees a coherent itemIndexMap / currentSuccess pair.
        if let data {
            controller.update(data: data)
        }
        controller.appearance = GalleryUIKitAppearance(
            timeline: timelineAppearance,
            preferredContentSizeCategory: FlareDynamicType.contentSizeCategory(for: dynamicTypeSize),
            postLineSpacing: postLineSpacing,
            showOriginalWithTranslation: translateConfig.showOriginalWithTranslation
        )
        context.coordinator.observe(tabBarNotificationCenter) { [weak controller] in
            controller?.scrollToTop()
        }
    }

    private func apply(to controller: UIGalleryTimelineController) {
        controller.refreshCallback = refreshAction.map { action in
            { await action() }
        }
        controller.appearance = GalleryUIKitAppearance(
            timeline: timelineAppearance,
            preferredContentSizeCategory: FlareDynamicType.contentSizeCategory(for: dynamicTypeSize),
            postLineSpacing: postLineSpacing,
            showOriginalWithTranslation: translateConfig.showOriginalWithTranslation
        )
        controller.openURL = { url in openURL.callAsFunction(url) }
        controller.onSessionChallenge = launchSessionChallenge
        controller.onIsAtTopChanged = onIsAtTopChanged
        controller.autoHidesChrome = autoHideChrome
        controller.reading = reading
        controller.topContentInset = topContentInset
        controller.suppressInitialRefreshIndicator = suppressInitialRefreshIndicator
    }
}

// MARK: - Controller

final class UIGalleryTimelineController: UIViewController, UICollectionViewDelegate, CHTCollectionViewDelegateWaterfallLayout, TimelineGapActionObserver {

    private static let sectionMain = 0
    private static let sectionFooter = 1

    private static let itemPrefix = "g:"
    private static let placeholderPrefix = "gp:"
    private static let emptyID = "__g_empty__"
    private static let errorID = "__g_error__"
    private static let footerLoadingID = "__g_fl__"
    private static let footerErrorID = "__g_fe__"
    private static let footerEndID = "__g_fend__"

    private static func itemIdentityKey(for item: UiTimelineV2) -> String {
        if let itemKey = item.itemKey, !itemKey.isEmpty {
            return itemKey
        }
        return [
            item.itemType,
            String(describing: item.accountType),
            String(describing: item.statusKey),
        ].joined(separator: ":")
    }

    private var pendingContent: TimelineContent?
    private var isPendingContentFlushScheduled = false
    private var needsAppearanceReconfigure = false
    private var currentData: TimelineContent?
    private var currentSuccess: TimelineContent? {
        currentData?.state == .loaded ? currentData : nil
    }
    private var itemIndexMap: [String: Int] = [:]
    private var lastAppliedSignature: SnapshotSignature?
    private var lastRenderHashMap: [String: Int32] = [:]
    private var lastLoadedItemIDs: Set<String> = []

    // Filling a gap can replace the local paging window several times. Keep its
    // successor until the reader moves, even while the gap is outside the window.
    private var gapScrollAnchor: ScrollAnchor?
    private var leadingGap: (key: String, revision: Int64, insertedKeys: Set<String>?, offset: CGFloat)?

    func willLoadTimelineGap(_ message: UiTimelineV2.Gap) {
        guard let success = currentSuccess,
              let gapIndex = (0..<success.items.count).first(where: { success.post(at: Int32($0))?.stableItemKey == message.stableItemKey }) else { return }
        gapScrollAnchor = nil
        leadingGap = nil
        let successor = ((gapIndex + 1)..<success.items.count).first { success.post(at: Int32($0))?.isPaginationGap == false }
        let visible = captureScrollAnchor().flatMap { itemIndexMap[$0.itemID] }
        for index in [successor, visible, gapIndex].compactMap({ $0 }) {
            guard let id = itemIndexMap.first(where: { $0.value == index })?.key,
                  let path = dataSource.indexPath(for: id),
                  let frame = collectionView.layoutAttributesForItem(at: path)?.frame else { continue }
            let offset = frame.minY - effectiveViewportTop
            if index == gapIndex {
                leadingGap = (message.stableItemKey, message.revision, nil, offset)
            } else {
                gapScrollAnchor = ScrollAnchor(itemID: id, distanceFromViewportTop: offset, keepVisible: false,
                    itemOrder: collectionView.readingItemIDs?() ?? [id])
                if frame.intersects(collectionView.bounds) {
                    reading?.positionChanged(index: Int32(index), offset: offset, itemKey: success.post(at: Int32(index))?.stableItemKey)
                }
            }
            return
        }
    }

    func didLoadTimelineGap(_ message: UiTimelineV2.Gap, insertedKeys: [String]) {
        guard leadingGap?.key == message.stableItemKey, leadingGap?.revision == message.revision else { return }
        guard !insertedKeys.isEmpty else { leadingGap = nil; return }
        leadingGap?.insertedKeys = Set(insertedKeys)
        if let content = pendingContent ?? currentData { submit(content) }
    }

    var reading: TimelineReadingState? {
        didSet { if oldValue == nil { reading?.restoreCurrentPosition() } }
    }
    private var restoredBookmark: TimelineReadingPosition?
    private var didScrollForReading = false

    private func restoreBookmarkIfReady() {
        guard let target = reading?.restorePosition, target !== restoredBookmark,
              isViewLoaded, !isApplyingSnapshot, !isRestoringScrollAnchor, pendingScrollAnchor == nil, allowsScrollAnchorRestoration,
              let index = currentSuccess?.bookmarkIndex(for: target),
              let id = itemIndexMap.first(where: { $0.value == index })?.key else { return }
        gapScrollAnchor = nil
        leadingGap = nil
        collectionView.interruptRefreshForScrolling()
        if restoreScrollAnchorIfNeeded(ScrollAnchor(itemID: id, distanceFromViewportTop: target.offset)) {
            restoredBookmark = target
        }
    }

    @objc private func saveReadingBookmark() {
        updateReadingBookmark()
        reading?.savePosition()
    }

    private func updateReadingBookmark() {
        guard reading != nil, reading?.restorePosition == nil, !isApplyingSnapshot, pendingScrollAnchor == nil,
              !collectionView.isScrollInteractionActive,
              isViewLoaded, view.window?.isKeyWindow == true, !isRestoringScrollAnchor,
              let anchor = captureScrollAnchor(requireIdle: false), let index = itemIndexMap[anchor.itemID],
              let item = currentSuccess?.post(at: Int32(index)), !item.isPaginationGap else { return }
        if didScrollForReading {
            reading?.positionChanged(index: Int32(index), offset: anchor.distanceFromViewportTop, itemKey: item.stableItemKey)
        } else {
            reading?.viewportChanged(index: Int32(index), offset: anchor.distanceFromViewportTop, itemKey: item.stableItemKey)
        }
        didScrollForReading = false
    }

    override func viewWillDisappear(_ animated: Bool) {
        if autoHidesChrome { ScrollChromeHider.shared.deactivate(owner: self) }
        saveReadingBookmark()
        super.viewWillDisappear(animated)
    }

    override func viewDidAppear(_ animated: Bool) {
        super.viewDidAppear(animated)
        if autoHidesChrome { ScrollChromeHider.shared.activate(owner: self) }
    }

    override func viewWillTransition(
        to size: CGSize,
        with coordinator: UIViewControllerTransitionCoordinator
    ) {
        super.viewWillTransition(to: size, with: coordinator)
        if autoHidesChrome { ScrollChromeHider.shared.reset(owner: self) }
    }

    var refreshCallback: (() async -> Void)?
    var suppressInitialRefreshIndicator = false
    var openURL: ((URL) -> Void)?
    var onSessionChallenge: ((SessionChallengeException, @escaping () -> Void) -> Void)?
    var onIsAtTopChanged: ((Bool) -> Void)?
    // 仅主页时间线为 true：滚动联动隐藏/显示顶栏+底栏。
    var autoHidesChrome = false
    var appearance = GalleryUIKitAppearance(timeline: TimelineAppearance.companion.Default) {
        didSet {
            if #available(iOS 17.0, *) {
                traitOverrides.preferredContentSizeCategory = appearance.preferredContentSizeCategory
            }
            guard isViewLoaded else { return }
            guard oldValue != appearance else {
                return
            }
            removeAllHeightCache()
            needsAppearanceReconfigure = true
            if let content = pendingContent ?? currentData { submit(content) }
        }
    }

    private var collectionView: TimelineCollectionView!
    private var dataSource: UICollectionViewDiffableDataSource<Int, String>!
    private let refreshControl = UIRefreshControl()
    private let sizingPostTile = GalleryPostTileUIView()
    private let sizingFeedTile = GalleryFeedTileUIView()
    private let sizingPlaceholderTile = GalleryPlaceholderTileUIView()
    private let actionMenuBuilder = StatusActionsUIView()
    private var heightCache: [String: CGFloat] = [:]
    private var heightCacheKeysByItemID: [String: Set<String>] = [:]
    private var isUserRefreshing = false
    private var pendingRefreshEnd = false
    private var hasCompletedInitialRefreshCycle = false
    private var pendingScrollAnchor: ScrollAnchor?
    private var isApplyingSnapshot = false
    private var isRestoringScrollAnchor = false
    private var scrollingState = IsScrollingState()
    private var lastReportedIsAtTop: Bool?

    private struct SnapshotSignature: Equatable {
        let itemIDs: [String]
        let footerIDs: [String]
    }

    private struct ItemSnapshotState {
        let itemIDs: [String]
        let indexMap: [String: Int]
        let renderHashMap: [String: Int32]
        let loadedItemIDs: Set<String>
    }

    private struct ScrollAnchor: Equatable {
        let itemID: String
        let distanceFromViewportTop: CGFloat
        var keepVisible = true
        var itemOrder: [String] = []
    }

    var topContentInset: CGFloat = 0 {
        didSet {
            guard oldValue != topContentInset, isViewLoaded else { return }
            updateContentInsets()
        }
    }

    override func viewDidLoad() {
        super.viewDidLoad()
        if #available(iOS 17.0, *) {
            traitOverrides.preferredContentSizeCategory = appearance.preferredContentSizeCategory
        }
        NotificationCenter.default.addObserver(self, selector: #selector(saveReadingBookmark),
            name: UIApplication.willResignActiveNotification, object: nil)
        view.backgroundColor = .systemGroupedBackground
        view.flareSetTextBackground(.systemGroupedBackground)
        setupCollectionView()
        setupDataSource()
        setupRefreshControl()
        updateContentInsets()
        if let data = currentData {
            applySnapshot(data: data)
        }
    }

    private func updateContentInsets() {
        guard collectionView != nil else { return }
        let oldAdjustedTopInset = collectionView.restingAdjustedTopInset
        let wasPinnedToTop = abs(collectionView.contentOffset.y + oldAdjustedTopInset) < 1
        collectionView.setTopContentInset(topContentInset)
        collectionView.verticalScrollIndicatorInsets.top = topContentInset
        if wasPinnedToTop, !collectionView.isPresentingRefresh, !refreshControl.isRefreshing {
            let topOffset = -collectionView.restingAdjustedTopInset
            if abs(collectionView.contentOffset.y - topOffset) > 0.5 {
                collectionView.setContentOffset(
                    CGPoint(x: collectionView.contentOffset.x, y: topOffset),
                    animated: false
                )
            }
        }
    }

    override func viewWillAppear(_ animated: Bool) {
        super.viewWillAppear(animated)
        finishPendingRefreshIfReady()
        schedulePendingContentFlushIfReady()
    }

    override func viewDidLayoutSubviews() {
        super.viewDidLayoutSubviews()
        updateColumnCount()
        restoreBookmarkIfReady()
        updateReadingBookmark()
        scheduleVisiblePagingAccess()
        reportIsAtTop()
        if autoHidesChrome { ScrollChromeHider.shared.syncTabBarWithNavigationBar() }
        schedulePendingContentFlushIfReady()
    }

    // MARK: - Setup

    private func setupCollectionView() {
        let layout = CHTCollectionViewWaterfallLayout()
        layout.columnCount = 2
        layout.minimumColumnSpacing = 8
        layout.minimumInteritemSpacing = 8
        layout.sectionInset = UIEdgeInsets(top: 16, left: 16, bottom: 16, right: 16)
        layout.itemRenderDirection = .shortestFirst

        collectionView = TimelineCollectionView(frame: .zero, collectionViewLayout: layout)
        collectionView.accessibilityIdentifier = "timeline-list"
        collectionView.backgroundColor = .systemGroupedBackground
        collectionView.delegate = self
        collectionView.onProgrammaticScrollEnded = { [weak self] in
            self?.finishPendingRefreshIfReady()
            self?.schedulePendingContentFlushIfReady()
        }
        collectionView.onSnapshotDeferralEnded = { [weak self] in
            self?.schedulePendingContentFlushIfReady()
        }
        collectionView.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(collectionView)
        NSLayoutConstraint.activate([
            collectionView.topAnchor.constraint(equalTo: view.topAnchor),
            collectionView.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            collectionView.trailingAnchor.constraint(equalTo: view.trailingAnchor),
            collectionView.bottomAnchor.constraint(equalTo: view.bottomAnchor),
        ])
    }

    private func setupDataSource() {
        let cellReg = UICollectionView.CellRegistration<GalleryTimelineCollectionViewCell, String> {
            [weak self] cell, _, itemID in
            guard let self else { return }
            self.configureCell(cell, itemID: itemID)
        }
        dataSource = UICollectionViewDiffableDataSource<Int, String>(
            collectionView: collectionView
        ) { (collectionView: UICollectionView, indexPath: IndexPath, itemID: String) -> UICollectionViewCell? in
            collectionView.dequeueConfiguredReusableCell(using: cellReg, for: indexPath, item: itemID)
        }
        collectionView.readingItemID = { [weak self] path in
            guard let self, let id = dataSource.itemIdentifier(for: path), isGalleryDataItemID(id) else { return nil }
            return id
        }
        collectionView.isReadingLayoutReady = { [weak self] _ in self?.isApplyingSnapshot == false }
        collectionView.onReadingLayoutChanged = { [weak self] in self?.scheduleVisiblePagingAccess() }
        collectionView.readingIndexPath = { [weak self] id in self?.dataSource.indexPath(for: id) }
        collectionView.readingItemIDs = { [weak self] in
            guard let self else { return [] }
            return dataSource.snapshot().itemIdentifiers.filter(isGalleryDataItemID)
        }
    }

    private func setupRefreshControl() {
        refreshControl.addTarget(self, action: #selector(handleRefresh), for: .valueChanged)
        collectionView.refreshControl = refreshControl
    }

    private func updateColumnCount() {
        guard let layout = collectionView.collectionViewLayout as? CHTCollectionViewWaterfallLayout else { return }
        let width = collectionView.bounds.width
        guard width > 0 else { return }
        let isWide = width >= 600
        let target: CGFloat = isWide ? 240 : 160
        let columns = max(Int((width / target).rounded(.down)), 2)
        if layout.columnCount != columns {
            layout.columnCount = columns
            removeAllHeightCache()
            layout.invalidateLayout()
        }
    }

    // MARK: - Cell configuration

    private func configureCell(_ cell: GalleryTimelineCollectionViewCell, itemID: String) {
        cell.accessibilityIdentifier = itemIndexMap[itemID].flatMap {
            currentSuccess?.post(at: Int32($0)).map { "timeline-item:\($0.stableItemKey)" }
        }
        if itemID.hasPrefix(Self.itemPrefix) {
            if let index = itemIndexMap[itemID],
               let success = currentSuccess,
               index >= 0,
               index < success.items.count,
               let item = success.post(at: Int32(index)) {
                cell.configureTile(item: item, appearance: appearance, openURL: openURL)
            } else {
                cell.configurePlaceholder(variant: placeholderVariant(for: itemID), appearance: appearance)
            }
        } else if itemID.hasPrefix(Self.placeholderPrefix) {
            cell.configurePlaceholder(variant: placeholderVariant(for: itemID), appearance: appearance)
        } else if itemID == Self.emptyID {
            cell.setHostedView(ListEmptyUIView())
        } else if itemID == Self.errorID, let errorState = currentData?.failure {
            let view = ListErrorUIView()
            view.onOpenURL = openURL
            view.onSessionChallenge = onSessionChallenge
            view.configure(error: errorState.error) { errorState.retry() }
            cell.setHostedView(view)
        } else if itemID == Self.footerLoadingID {
            cell.setHostedView(GalleryLoadingFooterUIView())
        } else if itemID == Self.footerErrorID, let error = currentData?.appendFailure {
            let view = ListErrorUIView()
            view.onOpenURL = openURL
            view.onSessionChallenge = onSessionChallenge
            view.configure(error: error.error) { error.retry() }
            cell.setHostedView(view)
        } else if itemID == Self.footerEndID {
            cell.setHostedView(GalleryEndFooterUIView())
        }
    }

    // MARK: - Refresh

    @objc private func handleRefresh() {
        isUserRefreshing = true
        if pendingContent == nil, !isApplyingSnapshot {
            accessCurrentVisiblePagingItems()
        }
        collectionView.beginRefreshing(revealingIndicator: false)
        Task { @MainActor in
            if let refreshCallback {
                await refreshCallback()
            }
            isUserRefreshing = false
            if let data = currentData, !data.isRefreshing {
                pendingRefreshEnd = true
                finishPendingRefreshIfReady()
            }
        }
    }

    private func syncRefreshControl(for data: TimelineContent) {
        let isRefreshing = data.isRefreshing
        if !isRefreshing {
            if data.state != .loading && data.state != .unbound { hasCompletedInitialRefreshCycle = true }
        }

        if isRefreshing {
            guard !suppressInitialRefreshIndicator || hasCompletedInitialRefreshCycle || isUserRefreshing else {
                pendingRefreshEnd = false
                if refreshControl.isRefreshing || collectionView.isPresentingRefresh {
                    collectionView.cancelRefresh()
                }
                return
            }
            pendingRefreshEnd = false
            if !refreshControl.isRefreshing, !isUserRefreshing {
                collectionView.beginRefreshing(revealingIndicator: true)
            }
        } else if !isUserRefreshing {
            pendingRefreshEnd = refreshControl.isRefreshing || collectionView.isPresentingRefresh
        }
    }

    private func finishPendingRefreshIfReady() {
        guard pendingRefreshEnd, pendingContent == nil, !isApplyingSnapshot, !isUserRefreshing,
              allowsScrollAnchorRestoration else { return }
        pendingRefreshEnd = false
        collectionView.endRefreshing()
    }

    // MARK: - State

    func update(data: PagingState<UiTimelineV2>) {
        submit(.timeline(data, header: nil, key: nil))
    }

    private var canApplySnapshotNow: Bool {
        allowsScrollAnchorRestoration && !isApplyingSnapshot && !collectionView.shouldDeferSnapshotChanges
    }

    func submit(_ content: TimelineContent) {
        guard !isViewLoaded || canApplySnapshotNow else {
            pendingContent = content
            return
        }
        pendingContent = nil
        guard isViewLoaded else {
            currentData = content
            return
        }
        applySnapshot(data: content)
    }

    private func schedulePendingContentFlushIfReady() {
        guard pendingContent != nil, !isPendingContentFlushScheduled, canApplySnapshotNow else { return }
        isPendingContentFlushScheduled = true
        DispatchQueue.main.async { [weak self] in
            guard let self else { return }
            self.isPendingContentFlushScheduled = false
            guard let pendingContent = self.pendingContent else { return }
            self.submit(pendingContent)
        }
    }

    private func finishScrollInteraction() {
        scrollingState.isScrolling = false
        collectionView.endScrollInteraction()
        updateReadingBookmark()
        scheduleVisiblePagingAccess()
        finishPendingRefreshIfReady()
        if let pendingContent { submit(pendingContent) }
    }

    private func makeItemSnapshotState(for success: TimelineContent) -> ItemSnapshotState {
        let itemCount = success.items.count
        var loadedIDsByIndex: [Int: String] = [:]
        var loadedRenderHashByItemID: [String: Int32] = [:]
        var loadedItemIDs = Set<String>()

        for i in 0..<itemCount {
            guard let peeked = success.post(at: Int32(i)) else {
                continue
            }
            let itemKey = Self.itemIdentityKey(for: peeked)
            let id = "\(Self.itemPrefix)\(itemKey)"
            loadedIDsByIndex[i] = id
            loadedRenderHashByItemID[id] = peeked.renderHash
            loadedItemIDs.insert(id)
        }

        var itemIDs: [String] = []
        var indexMap: [String: Int] = [:]
        var renderHashMap: [String: Int32] = [:]
        itemIDs.reserveCapacity(itemCount)

        for i in 0..<itemCount {
            let id: String
            if let loadedID = loadedIDsByIndex[i] {
                id = loadedID
                renderHashMap[id] = loadedRenderHashByItemID[id]
            } else {
                id = "\(Self.placeholderPrefix)\(i)"
            }
            itemIDs.append(id)
            indexMap[id] = i
        }

        return ItemSnapshotState(
            itemIDs: itemIDs,
            indexMap: indexMap,
            renderHashMap: renderHashMap,
            loadedItemIDs: loadedItemIDs
        )
    }

    private var effectiveViewportTop: CGFloat {
        collectionView.contentOffset.y + collectionView.restingAdjustedTopInset
    }

    private func reportIsAtTop() {
        let isAtTop = effectiveViewportTop <= 1
        guard lastReportedIsAtTop != isAtTop else { return }
        lastReportedIsAtTop = isAtTop
        onIsAtTopChanged?(isAtTop)
    }

    private var allowsScrollAnchorRestoration: Bool {
        !collectionView.isTracking &&
            !collectionView.isDragging &&
            !collectionView.isDecelerating &&
            !scrollingState.isScrolling
    }

    private func isGalleryDataItemID(_ itemID: String) -> Bool {
        guard itemID.hasPrefix(Self.itemPrefix), let index = itemIndexMap[itemID] else { return false }
        return currentSuccess?.post(at: Int32(index))?.isPaginationGap == false
    }

    private func captureScrollAnchor(requireIdle: Bool = true) -> ScrollAnchor? {
        guard isViewLoaded,
              currentSuccess != nil,
              !requireIdle || allowsScrollAnchorRestoration,
              let position = collectionView.captureViewportPosition() else {
            return nil
        }
        return ScrollAnchor(itemID: position.itemID, distanceFromViewportTop: position.offset)
    }

    private func captureSnapshotAnchor(keepingItemIDs: Set<String>) -> ScrollAnchor? {
        collectionView.prepareForSnapshotChange()
        if case .item(let id, let offset, _, let keepVisible) = collectionView.captureReadingPosition(),
           keepingItemIDs.contains(id) {
            return ScrollAnchor(itemID: id, distanceFromViewportTop: offset, keepVisible: keepVisible)
        }
        collectionView.resetReadingPosition()
        return captureScrollAnchor()
    }

    @discardableResult
    private func restoreScrollAnchorIfNeeded(_ anchor: ScrollAnchor?) -> Bool {
        guard let anchor,
              isViewLoaded, !isRestoringScrollAnchor,
              allowsScrollAnchorRestoration,
              let indexPath = dataSource.indexPath(for: anchor.itemID) else {
            return false
        }

        isRestoringScrollAnchor = true
        defer { isRestoringScrollAnchor = false }
        view.layoutIfNeeded()
        collectionView.layoutIfNeeded()

        guard collectionView.layoutAttributesForItem(at: indexPath) != nil else {
            return false
        }
        collectionView.restoreReadingPosition(.item(id: anchor.itemID, distanceFromTop: anchor.distanceFromViewportTop,
            itemOrder: collectionView.readingItemIDs?() ?? [anchor.itemID], keepVisible: anchor.keepVisible))
        collectionView.layoutIfNeeded()
        return true
    }

    private func restorePendingScrollAnchorIfNeeded() {
        guard !isRestoringScrollAnchor,
              allowsScrollAnchorRestoration,
              let pendingScrollAnchor else {
            return
        }
        if restoreScrollAnchorIfNeeded(pendingScrollAnchor) {
            collectionView.layer.removeAllAnimations()
        }
    }

    private func applySnapshot(data: TimelineContent) {
        var snapshot = NSDiffableDataSourceSnapshot<Int, String>()
        var newIndexMap: [String: Int] = [:]
        var newRenderHashMap: [String: Int32] = [:]
        var newLoadedItemIDs = Set<String>()
        var itemIDs: [String] = []
        var footerIDs: [String] = []

        switch data.state {
        case .unbound, .loading:
            snapshot.appendSections([Self.sectionMain])
            let items = (0..<GalleryPlaceholderMetrics.loadingCount).map { "\(Self.placeholderPrefix)\($0)" }
            itemIDs = items
            snapshot.appendItems(itemIDs, toSection: Self.sectionMain)
        case .error:
            snapshot.appendSections([Self.sectionMain])
            itemIDs = [Self.errorID]
            snapshot.appendItems(itemIDs, toSection: Self.sectionMain)
        case .empty:
            snapshot.appendSections([Self.sectionMain])
            itemIDs = [Self.emptyID]
            snapshot.appendItems(itemIDs, toSection: Self.sectionMain)
        case .loaded:
            let success = data
            snapshot.appendSections([Self.sectionMain])
            let itemState = makeItemSnapshotState(for: success)
            itemIDs = itemState.itemIDs
            newIndexMap = itemState.indexMap
            newRenderHashMap = itemState.renderHashMap
            newLoadedItemIDs = itemState.loadedItemIDs
            snapshot.appendItems(itemIDs, toSection: Self.sectionMain)

            let footer = footerItemIDs(for: success)
            footerIDs = footer
            if !footer.isEmpty {
                snapshot.appendSections([Self.sectionFooter])
                snapshot.appendItems(footer, toSection: Self.sectionFooter)
            }
        }

        let newSignature = SnapshotSignature(itemIDs: itemIDs, footerIDs: footerIDs)
        let previousSignature = lastAppliedSignature
        let existing = Set(dataSource.snapshot().itemIdentifiers)
        let toReconfigure = snapshot.itemIdentifiers.filter {
            existing.contains($0) && (needsAppearanceReconfigure || itemNeedsReconfigure(
                $0,
                newRenderHashMap: newRenderHashMap,
                newLoadedItemIDs: newLoadedItemIDs
            ))
        }
        if data.state == .empty {
            gapScrollAnchor = nil
            leadingGap = nil
        } else if data.state == .loaded,
           let anchor = gapScrollAnchor, !newLoadedItemIDs.contains(anchor.itemID),
           let index = anchor.itemOrder.firstIndex(of: anchor.itemID),
           anchor.itemOrder[..<index].contains(where: newLoadedItemIDs.contains),
           anchor.itemOrder.dropFirst(index + 1).contains(where: newLoadedItemIDs.contains) {
            gapScrollAnchor = nil
            leadingGap = nil
        }
        if let leadingGap, let insertedKeys = leadingGap.insertedKeys,
           let id = itemIDs.first(where: { id in
               guard let index = newIndexMap[id], let item = data.post(at: Int32(index)) else { return false }
               return !item.isPaginationGap && insertedKeys.contains(item.stableItemKey)
           }) {
            gapScrollAnchor = ScrollAnchor(itemID: id, distanceFromViewportTop: leadingGap.offset, keepVisible: false,
                itemOrder: itemIDs.filter { newIndexMap[$0].flatMap { data.post(at: Int32($0)) }?.isPaginationGap == false })
            self.leadingGap = nil
        }
        let activeGapAnchor = gapScrollAnchor.flatMap { newLoadedItemIDs.contains($0.itemID) ? $0 : nil }
        func commitSnapshotState() {
            currentData = data
            itemIndexMap = newIndexMap
            pruneHeightCache(keepingItemIDs: Set(newIndexMap.keys))
            lastAppliedSignature = newSignature
            lastRenderHashMap = newRenderHashMap
            lastLoadedItemIDs = newLoadedItemIDs
        }
        guard previousSignature != newSignature || !toReconfigure.isEmpty || needsAppearanceReconfigure else {
            commitSnapshotState()
            if let activeGapAnchor { restoreScrollAnchorIfNeeded(activeGapAnchor) }
            restoreBookmarkIfReady()
            syncRefreshControl(for: data)
            finishPendingRefreshIfReady()
            scheduleVisiblePagingAccess()
            return
        }
        let scrollAnchor = activeGapAnchor ?? (previousSignature != nil
            ? captureSnapshotAnchor(keepingItemIDs: newLoadedItemIDs) : nil)
        commitSnapshotState()
        snapshot.reconfigureItems(toReconfigure)
        // Content-only and footer changes can also reflow the waterfall. Use the
        // same restoration/completion path for every actual snapshot update.
        let shouldAnimate = !data.isRefreshing && !data.isInitialLoading &&
            !refreshControl.isRefreshing && !collectionView.isPresentingRefresh &&
            scrollAnchor == nil && allowsScrollAnchorRestoration
        isApplyingSnapshot = true
        if needsAppearanceReconfigure {
            needsAppearanceReconfigure = false
            removeAllHeightCache()
            collectionView.collectionViewLayout.invalidateLayout()
        }
        pendingScrollAnchor = scrollAnchor
        var isInsideApplyCall = true
        var completionRanDuringApply = false
        let finalizeAfterApply = { [weak self] in
            guard let self else { return }
            self.syncRefreshControl(for: data)
            self.finishPendingRefreshIfReady()
            if let pendingContent = self.pendingContent { self.submit(pendingContent) }
        }
        let completion = { [weak self] in
            guard let self else { return }
            self.isApplyingSnapshot = false
            if self.pendingScrollAnchor == scrollAnchor {
                self.restoreScrollAnchorIfNeeded(scrollAnchor)
                self.pendingScrollAnchor = nil
            }
            self.restoreBookmarkIfReady()
            self.scheduleVisiblePagingAccess()
            if isInsideApplyCall {
                completionRanDuringApply = true
            } else {
                finalizeAfterApply()
            }
        }
        if let scrollAnchor {
            UIView.performWithoutAnimation {
                CATransaction.begin()
                CATransaction.setDisableActions(true)
                dataSource.apply(snapshot, animatingDifferences: false, completion: completion)
                restoreScrollAnchorIfNeeded(scrollAnchor)
                collectionView.layer.removeAllAnimations()
                CATransaction.commit()
            }
        } else {
            // iOS 15 回退：动画更新 + 内存压力会触发 UICollectionView
            // performBatchUpdates 重入断言（画廊/长文阅读闪退），iOS 16 以下无动画。
            if #available(iOS 16.0, *) {
                dataSource.apply(snapshot, animatingDifferences: shouldAnimate, completion: completion)
            } else {
                dataSource.apply(snapshot, animatingDifferences: false, completion: completion)
            }
        }
        isInsideApplyCall = false
        if completionRanDuringApply {
            finalizeAfterApply()
        }
    }

    private func itemNeedsReconfigure(
        _ itemID: String,
        newRenderHashMap: [String: Int32],
        newLoadedItemIDs: Set<String>
    ) -> Bool {
        itemID == Self.errorID || itemID == Self.footerErrorID ||
            lastRenderHashMap[itemID] != newRenderHashMap[itemID] ||
            lastLoadedItemIDs.contains(itemID) != newLoadedItemIDs.contains(itemID)
    }

    private func footerItemIDs(for success: TimelineContent) -> [String] {
        switch success.footer {
        case .error: return [Self.footerErrorID]
        case .loading: return [Self.footerLoadingID]
        case .end: return [Self.footerEndID]
        case .none: return []
        }
    }

    // MARK: - CHT sizing

    func collectionView(
        _ collectionView: UICollectionView,
        layout collectionViewLayout: UICollectionViewLayout,
        sizeForItemAt indexPath: IndexPath
    ) -> CGSize {
        guard let layout = collectionViewLayout as? CHTCollectionViewWaterfallLayout else {
            return CGSize(width: collectionView.bounds.width, height: 200)
        }
        let section = indexPath.section
        let columns = section == Self.sectionFooter ? 1 : max(layout.columnCount, 1)
        let insets = layout.sectionInset
        let available = collectionView.bounds.width - insets.left - insets.right
        let totalSpacing = CGFloat(columns - 1) * layout.minimumColumnSpacing
        let width = max((available - totalSpacing) / CGFloat(columns), 1)

        guard let itemID = dataSource.itemIdentifier(for: indexPath) else {
            return CGSize(width: width, height: 200)
        }

        switch itemID {
        case Self.emptyID, Self.errorID:
            return CGSize(width: width, height: 240)
        case Self.footerLoadingID, Self.footerErrorID, Self.footerEndID:
            return CGSize(width: width, height: 60)
        default: break
        }

        if itemID.hasPrefix(Self.placeholderPrefix) {
            let variant = placeholderVariant(for: itemID)
            return CGSize(width: width, height: estimatedPlaceholderHeight(variant: variant, itemID: itemID, width: width))
        }

        if itemID.hasPrefix(Self.itemPrefix) {
            if let index = itemIndexMap[itemID],
               let success = currentSuccess,
               index >= 0,
               index < success.items.count,
               let item = success.post(at: Int32(index)) {
                return CGSize(width: width, height: estimatedHeight(for: item, itemID: itemID, width: width))
            }
            let variant = placeholderVariant(for: itemID)
            return CGSize(width: width, height: estimatedPlaceholderHeight(variant: variant, itemID: itemID, width: width))
        }

        return CGSize(width: width, height: 200)
    }

    func collectionView(
        _ collectionView: UICollectionView,
        layout collectionViewLayout: UICollectionViewLayout,
        columnCountFor section: Int
    ) -> Int {
        guard let layout = collectionViewLayout as? CHTCollectionViewWaterfallLayout else { return 2 }
        return section == Self.sectionFooter ? 1 : max(layout.columnCount, 1)
    }

    private func placeholderVariant(for itemID: String, fallback: Int = 0) -> Int {
        if itemID.hasPrefix(Self.placeholderPrefix),
           let parsed = Int(itemID.dropFirst(Self.placeholderPrefix.count)) {
            return parsed
        }
        return itemIndexMap[itemID] ?? fallback
    }

    private func estimatedPlaceholderHeight(variant: Int, itemID: String, width: CGFloat) -> CGFloat {
        let cacheKey = heightCacheKey(itemID: itemID, renderHash: Int32(variant), width: width)
        if let cached = heightCache[cacheKey] {
            return cached
        }
        sizingPlaceholderTile.configure(variant: variant, appearance: appearance)
        let measuredHeight = measuredTileHeight(sizingPlaceholderTile, width: width)
        setCachedHeight(measuredHeight, for: cacheKey, itemID: itemID)
        return measuredHeight
    }

    private func estimatedHeight(for item: UiTimelineV2, itemID: String, width: CGFloat) -> CGFloat {
        let cacheKey = heightCacheKey(for: item, itemID: itemID, width: width)
        if let cached = heightCache[cacheKey] {
            return cached
        }

        let measuredHeight: CGFloat
        switch onEnum(of: item) {
        case .post(let post):
            sizingPostTile.configure(post: post, appearance: appearance, loadsRemoteImages: false)
            measuredHeight = measuredTileHeight(sizingPostTile, width: width)
        case .timelinePostItem:
            if let post = item.timelineContentPost {
                sizingPostTile.configure(post: post, appearance: appearance, loadsRemoteImages: false)
                measuredHeight = measuredTileHeight(sizingPostTile, width: width)
            } else {
                measuredHeight = 180
            }
        case .feed(let feed):
            sizingFeedTile.configure(feed: feed, appearance: appearance, loadsRemoteImages: false)
            measuredHeight = measuredTileHeight(sizingFeedTile, width: width)
        default:
            measuredHeight = 180
        }

        setCachedHeight(measuredHeight, for: cacheKey, itemID: itemID)
        return measuredHeight
    }

    private func heightCacheKey(for item: UiTimelineV2, itemID: String, width: CGFloat) -> String {
        heightCacheKey(itemID: itemID, renderHash: item.renderHash, width: width)
    }

    private func heightCacheKey(itemID: String, renderHash: Int32, width: CGFloat) -> String {
        let scaledWidth = Int((width * UIScreen.main.scale).rounded(.toNearestOrAwayFromZero))
        return [
            itemID,
            String(renderHash),
            String(scaledWidth),
            appearance.showMedia ? "media" : "text",
            appearance.galleryContentDisplayID,
            appearance.expandContentWarning ? "cw-open" : "cw-closed",
            appearance.postLineSpacing.name,
            appearance.showOriginalWithTranslation ? "bilingual" : "single",
            appearance.avatarShapeID,
            appearance.preferredContentSizeCategoryID,
        ].joined(separator: "|")
    }

    private func setCachedHeight(_ height: CGFloat, for key: String, itemID: String) {
        heightCache[key] = height
        heightCacheKeysByItemID[itemID, default: []].insert(key)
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

    private func removeAllHeightCache() {
        heightCache.removeAll(keepingCapacity: true)
        heightCacheKeysByItemID.removeAll(keepingCapacity: true)
    }

    private func measuredTileHeight(_ tile: UIView, width: CGFloat) -> CGFloat {
        let fittingHeight = UIView.layoutFittingCompressedSize.height
        tile.bounds = CGRect(x: 0, y: 0, width: width, height: fittingHeight)
        tile.setNeedsLayout()
        let size = tile.systemLayoutSizeFitting(
            CGSize(width: width, height: fittingHeight),
            withHorizontalFittingPriority: .required,
            verticalFittingPriority: .fittingSizeLevel
        )
        return ceil(size.height) + 1
    }

    // MARK: - Delegate

    func collectionView(
        _ collectionView: UICollectionView,
        contextMenuConfigurationForItemAt indexPath: IndexPath,
        point: CGPoint
    ) -> UIContextMenuConfiguration? {
        guard let itemID = dataSource.itemIdentifier(for: indexPath),
              let index = itemIndexMap[itemID],
              let success = currentSuccess,
              index >= 0,
              index < success.items.count,
              let post = success.post(at: Int32(index))?.timelineContentPost,
              !post.actions.isEmpty else {
            return nil
        }
        return UIContextMenuConfiguration(identifier: nil, previewProvider: nil) { [weak self] _ in
            guard let self else { return UIMenu() }
            self.actionMenuBuilder.onOpenURL = self.openURL
            return self.actionMenuBuilder.contextMenu(
                data: Array(post.actions),
                postActionLayout: self.appearance.postActionLayout,
                showNumbers: self.appearance.showNumbers
            )
        }
    }

    private var isPagingAccessScheduled = false

    private func accessCurrentVisiblePagingItems() {
        guard isViewLoaded, !isApplyingSnapshot, let success = currentSuccess else { return }
        for path in collectionView.orderedVisibleIndexPathsForPaging(itemID: { dataSource.itemIdentifier(for: $0) }) {
            guard let id = dataSource.itemIdentifier(for: path),
                  let index = itemIndexMap[id], index < success.items.count else { continue }
            success.access(index)
        }
    }

    private func scheduleVisiblePagingAccess() {
        guard !isPagingAccessScheduled else { return }
        isPagingAccessScheduled = true
        DispatchQueue.main.async { [weak self] in
            guard let self else { return }
            self.isPagingAccessScheduled = false
            guard !self.isApplyingSnapshot, self.pendingContent == nil,
                  self.pendingScrollAnchor == nil,
                  !self.collectionView.hasReadingPosition,
                  self.currentSuccess != nil else { return }
            let pendingTarget = self.reading?.restorePosition
            if let pendingTarget {
                guard pendingTarget === self.restoredBookmark else { return }
            }
            self.accessCurrentVisiblePagingItems()
            if pendingTarget != nil {
                self.reading?.restorationFinished()
            }
        }
    }

    func collectionView(_ collectionView: UICollectionView, willDisplay cell: UICollectionViewCell, forItemAt indexPath: IndexPath) {
        scheduleVisiblePagingAccess()
    }

    // MARK: - UIScrollViewDelegate

    func scrollViewWillBeginDragging(_ scrollView: UIScrollView) {
        didScrollForReading = true
        collectionView.beginExternalScrollInteraction()
        gapScrollAnchor = nil
        leadingGap = nil
        if pendingContent == nil, !isApplyingSnapshot {
            accessCurrentVisiblePagingItems()
        }
        reading?.restorationFinished()
        scrollingState.isScrolling = true
        pendingScrollAnchor = nil
    }

    func scrollViewDidScroll(_ scrollView: UIScrollView) {
        if scrollingState.isScrolling, let anchor = captureScrollAnchor(requireIdle: false),
           let index = itemIndexMap[anchor.itemID], let item = currentSuccess?.post(at: Int32(index)), !item.isPaginationGap {
            reading?.viewportChanged(index: Int32(index), offset: anchor.distanceFromViewportTop, itemKey: item.stableItemKey)
        }
        restorePendingScrollAnchorIfNeeded()
        reportIsAtTop()
        // 顶栏由原生 hidesBarsOnSwipe 自行隐藏；这里只同步底栏可见性。
        if autoHidesChrome { ScrollChromeHider.shared.syncTabBarWithNavigationBar() }
    }

    func scrollViewDidEndDragging(_ scrollView: UIScrollView, willDecelerate decelerate: Bool) {
        if !decelerate {
            finishScrollInteraction()
        }
    }

    func scrollViewDidEndDecelerating(_ scrollView: UIScrollView) {
        finishScrollInteraction()
    }

    func scrollViewDidEndScrollingAnimation(_ scrollView: UIScrollView) {
        finishScrollInteraction()
    }

    func scrollToTop() {
        guard let collectionView else { return }
        collectionView.scrollToTopFromTabBar {
            reading == nil || scrollViewShouldScrollToTop(collectionView)
        }
    }

    func scrollViewShouldScrollToTop(_ scrollView: UIScrollView) -> Bool {
        guard let reading else { return true }
        gapScrollAnchor = nil
        leadingGap = nil
        pendingScrollAnchor = nil
        reading.showLatest()
        return false
    }
}

// MARK: - UIKit tile views

private final class GalleryTimelineCollectionViewCell: UICollectionViewCell {
    private var hostedView: UIView?
    private var hostedConstraints: [NSLayoutConstraint] = []
    private let tileView = GalleryTimelineTileUIView()
    private let placeholderView = GalleryPlaceholderTileUIView()

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = .clear
        contentView.backgroundColor = .clear
    }

    required init?(coder: NSCoder) {
        fatalError("init(coder:) not supported")
    }

    override func prepareForReuse() {
        super.prepareForReuse()
        tileView.prepareForReuse()
    }

    func configureTile(item: UiTimelineV2, appearance: GalleryUIKitAppearance, openURL: ((URL) -> Void)?) {
        tileView.onOpenURL = openURL
        tileView.configure(item: item, appearance: appearance)
        setHostedView(tileView)
    }

    func configurePlaceholder(variant: Int, appearance: GalleryUIKitAppearance) {
        placeholderView.configure(variant: variant, appearance: appearance)
        setHostedView(placeholderView)
    }

    func setHostedView(_ view: UIView?) {
        contentConfiguration = nil
        backgroundConfiguration = .clear()

        if hostedView === view {
            view?.invalidateIntrinsicContentSize()
            view?.setNeedsLayout()
            contentView.setNeedsLayout()
            setNeedsLayout()
            return
        }

        NSLayoutConstraint.deactivate(hostedConstraints)
        hostedConstraints = []
        hostedView?.removeFromSuperview()
        hostedView = view

        guard let view else { return }
        view.translatesAutoresizingMaskIntoConstraints = false
        contentView.addSubview(view)
        let bottomConstraint = view.bottomAnchor.constraint(equalTo: contentView.bottomAnchor)
        bottomConstraint.priority = .init(999)
        hostedConstraints = [
            view.topAnchor.constraint(equalTo: contentView.topAnchor),
            view.leadingAnchor.constraint(equalTo: contentView.leadingAnchor),
            view.trailingAnchor.constraint(equalTo: contentView.trailingAnchor),
            bottomConstraint,
        ]
        NSLayoutConstraint.activate(hostedConstraints)
    }
}

private final class GalleryTimelineTileUIView: UIView {
    var onOpenURL: ((URL) -> Void)? {
        didSet {
            postTile.onOpenURL = onOpenURL
            feedTile.onOpenURL = onOpenURL
            messageView.onOpenURL = onOpenURL
        }
    }

    private let gapView = TimelineGapUIView()
    private let messageView = StatusTopMessageUIView()
    private let postTile = GalleryPostTileUIView()
    private let feedTile = GalleryFeedTileUIView()
    private var installedTile: UIView?
    private var installedConstraints: [NSLayoutConstraint] = []

    func prepareForReuse() {
        setInstalledTile(nil)
        onOpenURL = nil
        postTile.prepareForReuse()
        feedTile.prepareForReuse()
    }

    func configure(item: UiTimelineV2, appearance: GalleryUIKitAppearance) {
        switch onEnum(of: item) {
        case .post(let post):
            postTile.configure(post: post, appearance: appearance)
            setInstalledTile(postTile)
        case .timelinePostItem:
            if let post = item.timelineContentPost {
                postTile.configure(post: post, appearance: appearance)
                setInstalledTile(postTile)
            } else {
                setInstalledTile(nil)
            }
        case .feed(let feed):
            feedTile.configure(feed: feed, appearance: appearance)
            setInstalledTile(feedTile)
        case .gap(let gap):
            gapView.configure(gap: gap)
            setInstalledTile(gapView)
        case .message(let message):
            messageView.configure(message: message, topMessageOnly: true)
            setInstalledTile(messageView)
        default:
            setInstalledTile(nil)
        }
    }

    private func setInstalledTile(_ tile: UIView?) {
        if installedTile === tile {
            tile?.invalidateIntrinsicContentSize()
            tile?.setNeedsLayout()
            return
        }

        NSLayoutConstraint.deactivate(installedConstraints)
        installedConstraints = []
        installedTile?.removeFromSuperview()
        installedTile = tile

        guard let tile else { return }
        tile.translatesAutoresizingMaskIntoConstraints = false
        addSubview(tile)
        installedConstraints = [
            tile.topAnchor.constraint(equalTo: topAnchor),
            tile.leadingAnchor.constraint(equalTo: leadingAnchor),
            tile.trailingAnchor.constraint(equalTo: trailingAnchor),
            tile.bottomAnchor.constraint(equalTo: bottomAnchor),
        ]
        NSLayoutConstraint.activate(installedConstraints)
    }
}

private final class GalleryPostTileUIView: UIView, UIGestureRecognizerDelegate {
    var onOpenURL: ((URL) -> Void)? {
        didSet {
            bodyText.onOpenURL = onOpenURL
            bodyTranslationText.onOpenURL = onOpenURL
            userName.onOpenURL = onOpenURL
        }
    }

    private var post: UiTimelineV2.Post?
    private var mediaPreviewURL: String?

    private let stack = UIStackView()
    private let imageView = GalleryNetworkImageView(frame: .zero)
    private let playBadge: UIImageView = {
        let imageView = UIImageView(image: UIImage(fontAwesome: .circlePlay))
        imageView.contentMode = .scaleAspectFit
        imageView.tintColor = .white
        imageView.translatesAutoresizingMaskIntoConstraints = false
        return imageView
    }()
    private let playBadgeBackground: UIView = {
        let view = UIView()
        view.backgroundColor = .black
        view.layer.cornerRadius = 16
        view.translatesAutoresizingMaskIntoConstraints = false
        view.isHidden = true
        return view
    }()
    private let textContainer = UIView()
    private let textStack = UIStackView()
    private let bodyText = RichTextUIView()
    private let bilingualDivider = BilingualDividerUIView()
    private let bodyTranslationText = RichTextUIView()
    private let userRow = UIStackView()
    private let avatar = AvatarUIView()
    private let userName = RichTextUIView()
    private var avatarSizeConstraints: [NSLayoutConstraint] = []
    private var imageAspectConstraint: NSLayoutConstraint?
    private var textStackBottomConstraint: NSLayoutConstraint?

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = .secondarySystemGroupedBackground
        self.flareSetTextBackground(.secondarySystemGroupedBackground)
        layer.cornerRadius = 12
        clipsToBounds = true

        stack.axis = .vertical
        stack.alignment = .fill
        stack.distribution = .fill
        stack.spacing = 0
        stack.translatesAutoresizingMaskIntoConstraints = false
        addSubview(stack)
        NSLayoutConstraint.activate([
            stack.topAnchor.constraint(equalTo: topAnchor),
            stack.leadingAnchor.constraint(equalTo: leadingAnchor),
            stack.trailingAnchor.constraint(equalTo: trailingAnchor),
            stack.bottomAnchor.constraint(equalTo: bottomAnchor),
        ])

        imageView.isUserInteractionEnabled = true
        stack.addArrangedSubview(imageView)
        imageView.addSubview(playBadgeBackground)
        playBadgeBackground.addSubview(playBadge)
        NSLayoutConstraint.activate([
            playBadgeBackground.leadingAnchor.constraint(equalTo: imageView.leadingAnchor, constant: 12),
            playBadgeBackground.bottomAnchor.constraint(equalTo: imageView.bottomAnchor, constant: -12),
            playBadgeBackground.widthAnchor.constraint(equalToConstant: 32),
            playBadgeBackground.heightAnchor.constraint(equalToConstant: 32),
            playBadge.centerXAnchor.constraint(equalTo: playBadgeBackground.centerXAnchor),
            playBadge.centerYAnchor.constraint(equalTo: playBadgeBackground.centerYAnchor),
            playBadge.widthAnchor.constraint(equalToConstant: 16),
            playBadge.heightAnchor.constraint(equalToConstant: 16),
        ])

        bodyText.baseTextStyle = .body
        bodyText.lineLimit = 5
        bodyText.fixedVertical = true
        bodyText.setContentHuggingPriority(.required, for: .vertical)
        bodyText.setContentCompressionResistancePriority(.required, for: .vertical)
        bodyTranslationText.baseTextStyle = .body
        bodyTranslationText.lineLimit = 5
        bodyTranslationText.fixedVertical = true
        bodyTranslationText.setContentHuggingPriority(.required, for: .vertical)
        bodyTranslationText.setContentCompressionResistancePriority(.required, for: .vertical)
        textContainer.setContentHuggingPriority(.required, for: .vertical)
        textContainer.setContentCompressionResistancePriority(.required, for: .vertical)
        textStack.axis = .vertical
        textStack.alignment = .fill
        textStack.spacing = 4
        textStack.translatesAutoresizingMaskIntoConstraints = false
        bodyText.translatesAutoresizingMaskIntoConstraints = false
        bilingualDivider.translatesAutoresizingMaskIntoConstraints = false
        bilingualDivider.isHidden = true
        bodyTranslationText.translatesAutoresizingMaskIntoConstraints = false
        textStack.addArrangedSubview(bodyText)
        textStack.addArrangedSubview(bilingualDivider)
        textStack.addArrangedSubview(bodyTranslationText)
        textContainer.addSubview(textStack)
        let bottomConstraint = textStack.bottomAnchor.constraint(equalTo: textContainer.bottomAnchor, constant: -8)
        textStackBottomConstraint = bottomConstraint
        NSLayoutConstraint.activate([
            textStack.topAnchor.constraint(equalTo: textContainer.topAnchor, constant: 8),
            textStack.leadingAnchor.constraint(equalTo: textContainer.leadingAnchor, constant: 8),
            textStack.trailingAnchor.constraint(equalTo: textContainer.trailingAnchor, constant: -8),
            bottomConstraint,
        ])
        stack.addArrangedSubview(textContainer)

        userRow.axis = .horizontal
        userRow.alignment = .center
        userRow.spacing = 6
        userRow.isLayoutMarginsRelativeArrangement = true
        userRow.directionalLayoutMargins = NSDirectionalEdgeInsets(top: 4, leading: 8, bottom: 8, trailing: 8)
        userRow.setContentHuggingPriority(.required, for: .vertical)
        userRow.setContentCompressionResistancePriority(.required, for: .vertical)
        userRow.addArrangedSubview(avatar)
        userRow.addArrangedSubview(userName)
        avatarSizeConstraints = [
            avatar.widthAnchor.constraint(equalToConstant: AvatarScaleRole.inline.baseSize),
            avatar.heightAnchor.constraint(equalToConstant: AvatarScaleRole.inline.baseSize),
        ]
        NSLayoutConstraint.activate(avatarSizeConstraints)
        avatar.setContentHuggingPriority(.required, for: .vertical)
        avatar.setContentCompressionResistancePriority(.required, for: .vertical)
        userName.baseTextStyle = .body
        userName.baseTextColor = .flarePostSecondaryLabel
        userName.lineLimit = 1
        userName.fixedVertical = true
        userName.setContentHuggingPriority(.required, for: .vertical)
        userName.setContentCompressionResistancePriority(.required, for: .vertical)
        stack.addArrangedSubview(userRow)

        let rootTap = UITapGestureRecognizer(target: self, action: #selector(onRootTapped))
        rootTap.delegate = self
        addGestureRecognizer(rootTap)

        let imageTap = UITapGestureRecognizer(target: self, action: #selector(onImageTapped))
        imageView.addGestureRecognizer(imageTap)
    }
    required init?(coder: NSCoder) { fatalError("init(coder:) not supported") }

    func prepareForReuse() {
        post = nil
        mediaPreviewURL = nil
        imageAspectConstraint?.isActive = false
        imageAspectConstraint = nil
        imageView.cancel()
        playBadgeBackground.isHidden = true
        avatar.set(media: nil)
        bodyText.text = nil
        bilingualDivider.isHidden = true
        bodyTranslationText.text = nil
        bodyTranslationText.isHidden = true
        userName.text = nil
        onOpenURL = nil
    }

    func configure(post: UiTimelineV2.Post, appearance: GalleryUIKitAppearance, loadsRemoteImages: Bool = true) {
        self.post = post
        avatar.avatarShape = appearance.avatarShape
        let avatarSize = AvatarScaleRole.inline.scaledSize(for: appearance.preferredContentSizeCategory)
        avatarSizeConstraints.forEach { $0.constant = avatarSize }
        bodyText.preferredContentSizeCategory = appearance.preferredContentSizeCategory
        bodyTranslationText.preferredContentSizeCategory = appearance.preferredContentSizeCategory
        userName.preferredContentSizeCategory = appearance.preferredContentSizeCategory

        imageView.isHidden = true
        playBadgeBackground.isHidden = true
        imageView.cancel()
        textContainer.isHidden = true
        bodyText.text = nil
        bilingualDivider.isHidden = true
        bodyTranslationText.text = nil
        bodyTranslationText.isHidden = true
        mediaPreviewURL = nil
        imageAspectConstraint?.isActive = false
        imageAspectConstraint = nil

        var hasMedia = false
        if appearance.showMedia, let media = post.images.first {
            let preview = previewURL(for: media)
            mediaPreviewURL = preview
            if let preview {
                hasMedia = true
                imageView.isHidden = false
                playBadgeBackground.isHidden = !isVideo(media)
                if loadsRemoteImages {
                    imageView.set(media: media.preview)
                }
                let ratio = max(media.aspectRatio ?? 1.0, 0.3)
                imageAspectConstraint = imageView.heightAnchor.constraint(equalTo: imageView.widthAnchor, multiplier: 1 / ratio)
                imageAspectConstraint?.isActive = true
            }
        }

        let traits = UITraitCollection(preferredContentSizeCategory: appearance.preferredContentSizeCategory)
        let postBodyFont = UIFont.preferredFont(forTextStyle: .body, compatibleWith: traits)
        let postLineSpacing = appearance.postLineSpacing.richTextLineSpacing(fontSize: postBodyFont.pointSize)

        let showText = !hasMedia || appearance.galleryContentDisplay.resolve(preferred: post.preferredShowGalleryContent)
        if showText {
            let nonEmptyContents = resolveGalleryPostTextContent(
                post: post,
                showOriginalWithTranslation: appearance.showOriginalWithTranslation,
                expandContentWarning: appearance.expandContentWarning
            )
            if !nonEmptyContents.isEmpty {
                let isBilingual = nonEmptyContents.count > 1
                let lineLimit = hasMedia ? 2 : 5
                textContainer.isHidden = false
                textStackBottomConstraint?.constant = hasMedia ? -4 : -8
                textStack.spacing = isBilingual ? BilingualStyleMetrics.spacing : 4
                bodyText.configure(
                    text: nonEmptyContents[0],
                    lineLimit: lineLimit,
                    isTextSelectionEnabled: false,
                    onOpenURL: onOpenURL,
                    baseTextStyle: isBilingual ? .callout : .body,
                    baseTextWeight: nil,
                    fontSizeAdjustment: 0,
                    lineSpacing: postLineSpacing,
                    baseTextColor: isBilingual ? .flarePostSecondaryLabel : .flarePostLabel,
                    preferredContentSizeCategory: appearance.preferredContentSizeCategory
                )
                if isBilingual {
                    bilingualDivider.isHidden = false
                    bodyTranslationText.configure(
                        text: nonEmptyContents[1],
                        lineLimit: lineLimit,
                        isTextSelectionEnabled: false,
                        onOpenURL: onOpenURL,
                        baseTextStyle: .body,
                        baseTextWeight: nil,
                        fontSizeAdjustment: 0,
                        lineSpacing: postLineSpacing,
                        baseTextColor: .flarePostLabel,
                        preferredContentSizeCategory: appearance.preferredContentSizeCategory
                    )
                    bodyTranslationText.isHidden = false
                } else {
                    bilingualDivider.isHidden = true
                    bodyTranslationText.isHidden = true
                }
            }
        }

        if let user = post.user {
            userRow.isHidden = false
            avatar.set(
                media: loadsRemoteImages ? user.avatar : nil
            )
            userName.configure(
                text: user.name,
                lineLimit: 1,
                isTextSelectionEnabled: false,
                onOpenURL: onOpenURL,
                baseTextStyle: .body,
                baseTextWeight: nil,
                fontSizeAdjustment: -2,
                lineSpacing: 0,
                baseTextColor: .flarePostSecondaryLabel,
                preferredContentSizeCategory: appearance.preferredContentSizeCategory
            )
        } else {
            userRow.isHidden = true
            avatar.set(media: nil)
            userName.text = nil
        }
    }

    private func isVideo(_ media: any UiMedia) -> Bool {
        if media is UiMediaVideo || media is UiMediaUgoira {
            return true
        }
        return false
    }

    private func previewURL(for media: any UiMedia) -> String? {
        switch onEnum(of: media) {
        case .image(let image): return image.previewUrl
        case .video(let video): return video.thumbnailUrl
        case .ugoira(let animation): return animation.previewUrl
        case .gif(let gif): return gif.previewUrl
        case .audio: return nil
        }
    }

    @objc private func onImageTapped() {
        guard let post, let mediaPreviewURL else { return }
        IOSTimelineMediaActions.open(
            post: post,
            statusKey: post.statusKey,
            index: 0,
            preview: mediaPreviewURL,
            openURL: { [weak self] url in self?.onOpenURL?(url) }
        )
    }

    @objc private func onRootTapped() {
        guard let post else { return }
        post.onClicked(ClickContext(launcher: makeLauncher()))
    }

    func gestureRecognizer(_ gestureRecognizer: UIGestureRecognizer, shouldReceive touch: UITouch) -> Bool {
        guard mediaPreviewURL != nil, touch.view?.isDescendant(of: imageView) == true else {
            return true
        }
        return false
    }

    private func makeLauncher() -> AppleUriLauncher {
        AppleUriLauncher(openUrl: OpenURLAction { [weak self] url in
            self?.onOpenURL?(url)
            return .handled
        })
    }
}

private final class GalleryFeedTileUIView: UIView {
    var onOpenURL: ((URL) -> Void)?

    private var feed: UiTimelineV2.Feed?

    private let stack = UIStackView()
    private let imageView = GalleryNetworkImageView(frame: .zero)
    private let textStack = UIStackView()
    private let originalTitleLabel = UILabel()
    private let titleBilingualDivider = BilingualDividerUIView()
    private let titleLabel = UILabel()
    private let descriptionLabel = UILabel()
    private let sourceRow = UIStackView()
    private let sourceIcon = GalleryNetworkImageView(frame: .zero)
    private let sourceName = UILabel()
    private var sourceIconSizeConstraints: [NSLayoutConstraint] = []
    private var imageAspectConstraint: NSLayoutConstraint?

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = .secondarySystemGroupedBackground
        self.flareSetTextBackground(.secondarySystemGroupedBackground)
        layer.cornerRadius = 12
        clipsToBounds = true

        stack.axis = .vertical
        stack.alignment = .fill
        stack.spacing = 0
        stack.translatesAutoresizingMaskIntoConstraints = false
        addSubview(stack)
        NSLayoutConstraint.activate([
            stack.topAnchor.constraint(equalTo: topAnchor),
            stack.leadingAnchor.constraint(equalTo: leadingAnchor),
            stack.trailingAnchor.constraint(equalTo: trailingAnchor),
            stack.bottomAnchor.constraint(equalTo: bottomAnchor),
        ])

        stack.addArrangedSubview(imageView)

        textStack.axis = .vertical
        textStack.alignment = .fill
        textStack.spacing = 4
        textStack.isLayoutMarginsRelativeArrangement = true
        textStack.directionalLayoutMargins = NSDirectionalEdgeInsets(top: 8, leading: 8, bottom: 8, trailing: 8)
        stack.addArrangedSubview(textStack)

        originalTitleLabel.textColor = .flarePostSecondaryLabel
        originalTitleLabel.font = .preferredFont(forTextStyle: .callout)
        originalTitleLabel.numberOfLines = 2
        originalTitleLabel.isHidden = true
        textStack.addArrangedSubview(originalTitleLabel)

        titleBilingualDivider.isHidden = true
        textStack.addArrangedSubview(titleBilingualDivider)

        titleLabel.textColor = .flareLabel
        titleLabel.font = .preferredFont(forTextStyle: .body)
        titleLabel.numberOfLines = 2
        textStack.addArrangedSubview(titleLabel)

        descriptionLabel.font = .preferredFont(forTextStyle: .caption1)
        descriptionLabel.textColor = .secondaryLabel
        descriptionLabel.numberOfLines = 3
        textStack.addArrangedSubview(descriptionLabel)

        sourceRow.axis = .horizontal
        sourceRow.alignment = .center
        sourceRow.spacing = 6
        sourceRow.isLayoutMarginsRelativeArrangement = true
        sourceRow.directionalLayoutMargins = NSDirectionalEdgeInsets(top: 4, leading: 8, bottom: 8, trailing: 8)
        sourceRow.addArrangedSubview(sourceIcon)
        sourceRow.addArrangedSubview(sourceName)
        sourceIconSizeConstraints = [
            sourceIcon.widthAnchor.constraint(equalToConstant: AvatarScaleRole.inline.baseSize),
            sourceIcon.heightAnchor.constraint(equalToConstant: AvatarScaleRole.inline.baseSize),
        ]
        NSLayoutConstraint.activate(sourceIconSizeConstraints)
        sourceIcon.layer.cornerRadius = 4
        sourceIcon.clipsToBounds = true
        let defaultBodyFont = UIFont.preferredFont(forTextStyle: .body)
        sourceName.font = defaultBodyFont.withSize(max(defaultBodyFont.pointSize - 2, 1))
        sourceName.textColor = .flarePostSecondaryLabel
        sourceName.numberOfLines = 1
        stack.addArrangedSubview(sourceRow)

        addGestureRecognizer(UITapGestureRecognizer(target: self, action: #selector(onRootTapped)))
    }
    required init?(coder: NSCoder) { fatalError("init(coder:) not supported") }

    func prepareForReuse() {
        feed = nil
        imageAspectConstraint?.isActive = false
        imageAspectConstraint = nil
        imageView.cancel()
        sourceIcon.cancel()
        originalTitleLabel.text = nil
        originalTitleLabel.isHidden = true
        titleBilingualDivider.isHidden = true
        titleLabel.attributedText = nil
        titleLabel.text = nil
        descriptionLabel.attributedText = nil
        descriptionLabel.text = nil
        sourceName.text = nil
        onOpenURL = nil
    }

    func configure(feed: UiTimelineV2.Feed, appearance: GalleryUIKitAppearance, loadsRemoteImages: Bool = true) {
        self.feed = feed
        let traits = UITraitCollection(preferredContentSizeCategory: appearance.preferredContentSizeCategory)
        let bodyFont = UIFont.preferredFont(forTextStyle: .body, compatibleWith: traits)
        let calloutFont = UIFont.preferredFont(forTextStyle: .callout, compatibleWith: traits)
        let captionFont = UIFont.preferredFont(forTextStyle: .caption1, compatibleWith: traits)
        let authorFont = bodyFont.withSize(max(bodyFont.pointSize - 2, 1))
        titleLabel.attributedText = nil
        titleLabel.font = bodyFont
        titleLabel.textColor = .flareLabel
        originalTitleLabel.font = calloutFont
        originalTitleLabel.textColor = .flarePostSecondaryLabel
        originalTitleLabel.text = nil
        originalTitleLabel.isHidden = true
        titleBilingualDivider.isHidden = true
        descriptionLabel.attributedText = nil
        descriptionLabel.font = captionFont
        descriptionLabel.textColor = .secondaryLabel
        sourceName.font = authorFont
        sourceName.textColor = .flarePostSecondaryLabel
        let iconSize = AvatarScaleRole.inline.scaledSize(for: appearance.preferredContentSizeCategory)
        sourceIconSizeConstraints.forEach { $0.constant = iconSize }
        imageView.isHidden = true
        imageView.cancel()
        imageAspectConstraint?.isActive = false
        imageAspectConstraint = nil
        textStack.isHidden = true
        titleLabel.text = nil
        titleLabel.isHidden = true
        descriptionLabel.text = nil
        descriptionLabel.isHidden = true

        let hasMedia = appearance.showMedia && feed.media != nil
        if hasMedia, let media = feed.media {
            imageView.isHidden = false
            if loadsRemoteImages {
                imageView.set(media: media)
            }
            let ratio = max(CGFloat(media.aspectRatio), 0.3)
            imageAspectConstraint = imageView.heightAnchor.constraint(equalTo: imageView.widthAnchor, multiplier: 1 / ratio)
            imageAspectConstraint?.isActive = true
        }

        let showText = !hasMedia || appearance.galleryContentDisplay.resolve(preferred: feed.preferredShowGalleryContent)
        let titleParts = feed.visibleTitleParts(showOriginal: appearance.showOriginalWithTranslation)
            .filter { !$0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
        let descriptionText = feed.visibleDescription(showOriginal: appearance.showOriginalWithTranslation)
        let hasDescription = !(descriptionText?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ?? true)
        textStack.directionalLayoutMargins = NSDirectionalEdgeInsets(
            top: 8,
            leading: 8,
            bottom: hasMedia ? 4 : 8,
            trailing: 8
        )
        if hasMedia && showText {
            if !titleParts.isEmpty {
                configureTitleLabel(parts: titleParts, maxLinesPerPart: 2, bodyFont: bodyFont, calloutFont: calloutFont)
                textStack.isHidden = false
            } else if hasDescription, let descriptionText {
                descriptionLabel.numberOfLines = 2
                descriptionLabel.text = descriptionText
                descriptionLabel.isHidden = false
                textStack.isHidden = false
            }
        } else if !hasMedia {
            if !titleParts.isEmpty {
                configureTitleLabel(parts: titleParts, maxLinesPerPart: 2, bodyFont: bodyFont, calloutFont: calloutFont)
            }
            descriptionLabel.numberOfLines = 3
            descriptionLabel.text = hasDescription ? descriptionText : nil
            descriptionLabel.isHidden = !hasDescription
            textStack.isHidden = titleParts.isEmpty && !hasDescription
        }

        if let icon = feed.source.icon, !icon.isEmpty {
            sourceIcon.isHidden = false
            if loadsRemoteImages {
                sourceIcon.set(media: feed.source.media)
            } else {
                sourceIcon.cancel()
            }
        } else {
            sourceIcon.isHidden = true
            sourceIcon.cancel()
        }
        sourceName.text = feed.source.name
    }

    private func configureTitleLabel(
        parts: [String],
        maxLinesPerPart: Int,
        bodyFont: UIFont,
        calloutFont: UIFont
    ) {
        if parts.count > 1 {
            originalTitleLabel.font = calloutFont
            originalTitleLabel.textColor = .flarePostSecondaryLabel
            originalTitleLabel.numberOfLines = maxLinesPerPart
            originalTitleLabel.text = parts[0]
            originalTitleLabel.isHidden = false
            titleBilingualDivider.isHidden = false
            titleLabel.numberOfLines = maxLinesPerPart
            titleLabel.attributedText = nil
            titleLabel.font = bodyFont
            titleLabel.textColor = .flareLabel
            titleLabel.text = parts[1]
        } else {
            originalTitleLabel.text = nil
            originalTitleLabel.isHidden = true
            titleBilingualDivider.isHidden = true
            titleLabel.numberOfLines = maxLinesPerPart
            titleLabel.attributedText = nil
            titleLabel.font = bodyFont
            titleLabel.textColor = .flareLabel
            titleLabel.text = parts[0]
        }
        titleLabel.isHidden = false
    }

    @objc private func onRootTapped() {
        guard let feed else { return }
        feed.onClicked(ClickContext(launcher: makeLauncher()))
    }

    private func makeLauncher() -> AppleUriLauncher {
        AppleUriLauncher(openUrl: OpenURLAction { [weak self] url in
            self?.onOpenURL?(url)
            return .handled
        })
    }
}

private final class GalleryPlaceholderTileUIView: UIView {
    private let stack = UIStackView()
    private let imageBlock = UIView()
    private let captionStack = UIStackView()
    private let captionBarRows: [UIView]
    private let captionBarHeightConstraints: [NSLayoutConstraint]
    private let authorRow = UIStackView()
    private let avatarBlock = UIView()
    private let nameContainer = UIView()
    private let labelBlock = UIView()
    private var avatarSizeConstraints: [NSLayoutConstraint] = []
    private var imageAspectConstraint: NSLayoutConstraint?
    private var labelHeightConstraint: NSLayoutConstraint?
    private var labelWidthConstraint: NSLayoutConstraint?
    private var appliedAuthorWidthFraction: CGFloat?

    override init(frame: CGRect) {
        let barFractions: [CGFloat] = [1.0, 0.92, 0.68]
        var rows: [UIView] = []
        var heightConstraints: [NSLayoutConstraint] = []
        for fraction in barFractions {
            let row = UIView()
            let bar = UIView()
            bar.backgroundColor = .tertiarySystemFill
            bar.layer.cornerRadius = 4
            bar.translatesAutoresizingMaskIntoConstraints = false
            row.addSubview(bar)
            let heightConstraint = bar.heightAnchor.constraint(equalToConstant: 14)
            heightConstraint.priority = .init(999)
            let bottomConstraint = bar.bottomAnchor.constraint(equalTo: row.bottomAnchor)
            bottomConstraint.priority = .init(999)
            heightConstraints.append(heightConstraint)
            NSLayoutConstraint.activate([
                bar.topAnchor.constraint(equalTo: row.topAnchor),
                bottomConstraint,
                bar.leadingAnchor.constraint(equalTo: row.leadingAnchor),
                bar.widthAnchor.constraint(equalTo: row.widthAnchor, multiplier: fraction),
                heightConstraint,
            ])
            row.isHidden = true
            rows.append(row)
        }
        captionBarRows = rows
        captionBarHeightConstraints = heightConstraints

        super.init(frame: frame)
        backgroundColor = .secondarySystemGroupedBackground
        self.flareSetTextBackground(.secondarySystemGroupedBackground)
        layer.cornerRadius = 12
        clipsToBounds = true

        stack.axis = .vertical
        stack.alignment = .fill
        stack.distribution = .fill
        stack.spacing = 0
        stack.translatesAutoresizingMaskIntoConstraints = false
        addSubview(stack)
        NSLayoutConstraint.activate([
            stack.topAnchor.constraint(equalTo: topAnchor),
            stack.leadingAnchor.constraint(equalTo: leadingAnchor),
            stack.trailingAnchor.constraint(equalTo: trailingAnchor),
            stack.bottomAnchor.constraint(equalTo: bottomAnchor),
        ])

        imageBlock.backgroundColor = .tertiarySystemFill
        stack.addArrangedSubview(imageBlock)

        captionStack.axis = .vertical
        captionStack.alignment = .fill
        captionStack.spacing = 6
        captionStack.isLayoutMarginsRelativeArrangement = true
        captionStack.directionalLayoutMargins = NSDirectionalEdgeInsets(top: 8, leading: 8, bottom: 4, trailing: 8)
        captionBarRows.forEach { captionStack.addArrangedSubview($0) }
        captionStack.isHidden = true
        stack.addArrangedSubview(captionStack)

        authorRow.axis = .horizontal
        authorRow.alignment = .center
        authorRow.spacing = 6
        authorRow.isLayoutMarginsRelativeArrangement = true
        authorRow.directionalLayoutMargins = NSDirectionalEdgeInsets(top: 4, leading: 8, bottom: 8, trailing: 8)
        stack.addArrangedSubview(authorRow)

        avatarBlock.backgroundColor = .tertiarySystemFill
        avatarBlock.layer.cornerRadius = AvatarScaleRole.inline.baseSize / 2
        avatarSizeConstraints = [
            avatarBlock.widthAnchor.constraint(equalToConstant: AvatarScaleRole.inline.baseSize),
            avatarBlock.heightAnchor.constraint(equalToConstant: AvatarScaleRole.inline.baseSize),
        ]
        NSLayoutConstraint.activate(avatarSizeConstraints)
        avatarBlock.setContentHuggingPriority(.required, for: .horizontal)
        avatarBlock.setContentCompressionResistancePriority(.required, for: .horizontal)
        authorRow.addArrangedSubview(avatarBlock)

        nameContainer.setContentHuggingPriority(.defaultLow, for: .horizontal)
        labelBlock.backgroundColor = .tertiarySystemFill
        labelBlock.layer.cornerRadius = 4
        labelBlock.translatesAutoresizingMaskIntoConstraints = false
        nameContainer.addSubview(labelBlock)
        let labelHeight = labelBlock.heightAnchor.constraint(equalToConstant: 11)
        labelHeightConstraint = labelHeight
        NSLayoutConstraint.activate([
            labelBlock.topAnchor.constraint(equalTo: nameContainer.topAnchor),
            labelBlock.bottomAnchor.constraint(equalTo: nameContainer.bottomAnchor),
            labelBlock.leadingAnchor.constraint(equalTo: nameContainer.leadingAnchor),
            labelHeight,
        ])
        authorRow.addArrangedSubview(nameContainer)

        configure(variant: 0, appearance: GalleryUIKitAppearance(timeline: TimelineAppearance.companion.Default))
    }
    required init?(coder: NSCoder) { fatalError("init(coder:) not supported") }

    func configure(variant: Int, appearance: GalleryUIKitAppearance) {
        let traits = UITraitCollection(preferredContentSizeCategory: appearance.preferredContentSizeCategory)
        let bodyFont = UIFont.preferredFont(forTextStyle: .body, compatibleWith: traits)
        let authorFontSize = max(bodyFont.pointSize - 2, 1)
        let bodyBarHeight = ceil(bodyFont.pointSize * 0.85)
        let authorBarHeight = ceil(authorFontSize * 0.78)
        let avatarSize = AvatarScaleRole.inline.scaledSize(for: appearance.preferredContentSizeCategory)

        imageAspectConstraint?.isActive = false
        imageAspectConstraint = nil
        if appearance.showMedia {
            imageBlock.isHidden = false
            let ratio = GalleryPlaceholderMetrics.aspectRatio(for: variant)
            let aspectConstraint = imageBlock.heightAnchor.constraint(equalTo: imageBlock.widthAnchor, multiplier: 1 / ratio)
            aspectConstraint.priority = .init(999)
            imageAspectConstraint = aspectConstraint
            aspectConstraint.isActive = true
        } else {
            imageBlock.isHidden = true
        }

        let showCaption = GalleryPlaceholderMetrics.showsCaptionPlaceholder(
            showMedia: appearance.showMedia,
            galleryContentDisplay: appearance.galleryContentDisplay
        )
        captionStack.isHidden = !showCaption
        captionStack.directionalLayoutMargins = NSDirectionalEdgeInsets(
            top: 8,
            leading: 8,
            bottom: appearance.showMedia ? 4 : 8,
            trailing: 8
        )
        captionBarHeightConstraints.forEach { $0.constant = bodyBarHeight }
        if showCaption {
            let lineCount = GalleryPlaceholderMetrics.captionLineCount(for: variant, showMedia: appearance.showMedia)
            captionBarRows[0].isHidden = false
            captionBarRows[1].isHidden = lineCount < 3
            captionBarRows[2].isHidden = lineCount < 2
        } else {
            captionBarRows.forEach { $0.isHidden = true }
        }

        avatarSizeConstraints.forEach { $0.constant = avatarSize }
        avatarBlock.layer.cornerRadius = appearance.avatarShape == .circle ? avatarSize / 2 : 8
        labelHeightConstraint?.constant = authorBarHeight

        let authorFraction = GalleryPlaceholderMetrics.authorWidthFraction(for: variant)
        if appliedAuthorWidthFraction != authorFraction {
            labelWidthConstraint?.isActive = false
            let widthConstraint = labelBlock.widthAnchor.constraint(equalTo: nameContainer.widthAnchor, multiplier: authorFraction)
            labelWidthConstraint = widthConstraint
            widthConstraint.isActive = true
            appliedAuthorWidthFraction = authorFraction
        }
    }
}

private final class GalleryNetworkImageView: NetworkImageView {
    override init(frame: CGRect) {
        super.init(frame: frame)
        contentMode = .scaleAspectFill
        clipsToBounds = true
        backgroundColor = .placeholderText.withAlphaComponent(0.12)
    }
    required init?(coder: NSCoder) { fatalError("init(coder:) not supported") }

    func set(media: UiMedia?) {
        setImage(media: media)
    }

    func cancel() {
        cancelImageLoad()
    }
}

private final class GalleryLoadingFooterUIView: UIView {
    private let indicator = UIActivityIndicatorView(style: .medium)

    override init(frame: CGRect) {
        super.init(frame: frame)
        indicator.translatesAutoresizingMaskIntoConstraints = false
        addSubview(indicator)
        NSLayoutConstraint.activate([
            indicator.centerXAnchor.constraint(equalTo: centerXAnchor),
            indicator.centerYAnchor.constraint(equalTo: centerYAnchor),
        ])
        indicator.startAnimating()
    }
    required init?(coder: NSCoder) { fatalError("init(coder:) not supported") }
}

private final class GalleryEndFooterUIView: UIView {
    private let label = UILabel()

    override init(frame: CGRect) {
        super.init(frame: frame)
        label.text = String(localized: "end_of_list")
        label.font = .preferredFont(forTextStyle: .footnote)
        label.textColor = .secondaryLabel
        label.textAlignment = .center
        label.translatesAutoresizingMaskIntoConstraints = false
        addSubview(label)
        NSLayoutConstraint.activate([
            label.centerXAnchor.constraint(equalTo: centerXAnchor),
            label.centerYAnchor.constraint(equalTo: centerYAnchor),
            label.leadingAnchor.constraint(greaterThanOrEqualTo: leadingAnchor, constant: 8),
            label.trailingAnchor.constraint(lessThanOrEqualTo: trailingAnchor, constant: -8),
        ])
    }
    required init?(coder: NSCoder) { fatalError("init(coder:) not supported") }
}

private extension TimelineContent {
    func post(at index: Int32) -> UiTimelineV2? {
        guard items.indices.contains(Int(index)) else { return nil }
        return items[Int(index)]?.post
    }
}

import SwiftUI
import UIKit
import KotlinSharedUI
import FlareAppleUI

struct UITimelinePagingView: View {
    @Environment(\.timelineAppearance.timelineDisplayMode) private var timelineDisplayMode
    @Environment(\.refresh) private var refreshAction: RefreshAction?
    let data: PagingState<UiTimelineV2>
    let detailStatusKey: MicroBlogKey?
    let key: String
    @Environment(\.timelineAccountID) private var accountID
    let topContentInset: CGFloat
    let allowGalleryMode: Bool
    let accessoryItems: [UITimelineCollectionViewAccessoryItem]
    let suppressInitialRefreshIndicator: Bool
    let columnPolicy: TimelineColumnPolicy
    let contentKey: AnyHashable?
    let retainsScrollPositionOnContentSwitch: Bool
    let emptyState: TimelineEmptyState
    let usesSemanticMessageIconTint: Bool
    let onIsAtTopChanged: (Bool) -> Void
    // 仅主页时间线开启：滚动时联动隐藏/显示顶栏+底栏。
    let autoHideChrome: Bool

    init(
        data: PagingState<UiTimelineV2>,
        detailStatusKey: MicroBlogKey?,
        key: String,
        topContentInset: CGFloat = 0,
        allowGalleryMode: Bool = false,
        accessoryItems: [UITimelineCollectionViewAccessoryItem] = [],
        suppressInitialRefreshIndicator: Bool = false,
        columnPolicy: TimelineColumnPolicy = .adaptive,
        contentKey: AnyHashable? = nil,
        retainsScrollPositionOnContentSwitch: Bool = true,
        emptyState: TimelineEmptyState = .default,
        usesSemanticMessageIconTint: Bool = false,
        onIsAtTopChanged: @escaping (Bool) -> Void = { _ in },
        autoHideChrome: Bool = false
    ) {
        self.data = data
        self.detailStatusKey = detailStatusKey
        self.key = key
        self.topContentInset = topContentInset
        self.allowGalleryMode = allowGalleryMode
        self.accessoryItems = accessoryItems
        self.suppressInitialRefreshIndicator = suppressInitialRefreshIndicator
        self.columnPolicy = columnPolicy
        self.contentKey = contentKey
        self.retainsScrollPositionOnContentSwitch = retainsScrollPositionOnContentSwitch
        self.emptyState = emptyState
        self.usesSemanticMessageIconTint = usesSemanticMessageIconTint
        self.onIsAtTopChanged = onIsAtTopChanged
        self.autoHideChrome = autoHideChrome
    }

    var body: some View {
        if allowGalleryMode && timelineDisplayMode == .gallery {
            UIGalleryTimelinePagingView(
                data: data,
                suppressInitialRefreshIndicator: suppressInitialRefreshIndicator,
                onIsAtTopChanged: onIsAtTopChanged,
                autoHideChrome: autoHideChrome
            )
                .id("\(accountID):\(key)")
                .ignoresSafeArea(edges: .vertical)
        } else {
            GeometryReader { proxy in
                UITimelineCollectionView(
                    data: data,
                    detailStatusKey: detailStatusKey,
                    topContentInset: topContentInset,
                    columnCount: columnPolicy.columnCount(for: proxy.size.width),
                    accessoryItems: accessoryItems,
                    suppressInitialRefreshIndicator: suppressInitialRefreshIndicator,
                    contentKey: contentKey,
                    retainsScrollPositionOnContentSwitch: retainsScrollPositionOnContentSwitch,
                    emptyState: emptyState,
                    usesSemanticMessageIconTint: usesSemanticMessageIconTint,
                    onIsAtTopChanged: onIsAtTopChanged,
                    autoHideChrome: autoHideChrome
                )
                .id("\(accountID):\(key)")
                .ignoresSafeArea(edges: .vertical)
            }
            .modifier(TimelineListBackground(columnPolicy: columnPolicy))
        }
    }
}

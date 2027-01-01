import FlareAppleCore
import FlareAppleUI
import Foundation
@preconcurrency import KotlinSharedUI
import SwiftUI
import UIKit

struct MangaDetailScreen: View {
    @State private var presenter: KotlinPresenter<MangaDetailPresenterState>

    private let accountType: AccountType
    private let mangaKey: MicroBlogKey
    private let onNavigate: (Route) -> Void

    init(
        accountType: AccountType,
        mangaKey: MicroBlogKey,
        onNavigate: @escaping (Route) -> Void
    ) {
        self.accountType = accountType
        self.mangaKey = mangaKey
        self.onNavigate = onNavigate
        self._presenter = State(
            initialValue: KotlinPresenter(
                presenter: MangaDetailPresenter(accountType: accountType, mangaKey: mangaKey)
            )
        )
    }

    var body: some View {
        MangaDetailContentView(
            state: presenter.state,
            onNavigate: onNavigate,
            onRetry: {
                presenter.state.refresh()
            }
        )
    }
}

struct MangaCommentsScreen: View {
    let accountType: AccountType
    let mangaKey: MicroBlogKey
    @Environment(\.timelineAppearance) private var timelineAppearance
    @State private var presenter: KotlinPresenter<MangaDetailPresenterState>

    init(accountType: AccountType, mangaKey: MicroBlogKey) {
        self.accountType = accountType
        self.mangaKey = mangaKey
        self._presenter = State(
            initialValue: KotlinPresenter(
                presenter: MangaDetailPresenter(accountType: accountType, mangaKey: mangaKey)
            )
        )
    }

    var body: some View {
        UITimelinePagingView(
            data: presenter.state.comments,
            detailStatusKey: nil,
            key: "manga_comments_\(mangaKey.description())",
            suppressInitialRefreshIndicator: true
        )
        .environment(\.timelineAppearance, timelineAppearance.mangaCardTimeline())
        .flareTextBackground(.flareSystemGroupedBackground)
        .background(Color(.systemGroupedBackground))
        .navigationTitle(
            FlareAppleUILocalization.string("manga_detail_tab_comments", fallback: "Comments")
        )
        .navigationBarTitleDisplayMode(.inline)
    }
}

struct MangaDetailContentView: View {
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Environment(\.timelineAppearance) private var timelineAppearance
    @Environment(\.openURL) private var openURL
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    let detail: UiState<UiMangaDetail>
    let translation: (any MangaTranslatePresenterState)?
    let selectedGroupId: String?
    let chapterSortDescending: Bool
    let chapters: [UiMangaChapterItem]
    let primaryReadTarget: PrimaryReadTarget?
    let supportsComments: Bool
    let supportsRecommendations: Bool
    let comments: PagingState<UiTimelineV2>?
    let recommendations: PagingState<UiTimelineV2>?
    let isRefreshing: Bool
    let onRefresh: () -> Void
    let onSelectGroup: (String) -> Void
    let onToggleSort: () -> Void
    let onSetChapterRead: (String, Bool) -> Void
    let onNavigate: (Route) -> Void
    let onOpenExternalURL: ((String) -> Void)?
    let onRetry: () -> Void

    @State private var selectedTab: IOSMangaDetailTab = .chapters
    @State private var lockedPromptChapter: UiMangaChapter?
    @State private var isHeroVisible = true
    @State private var compactHeroRowHeight: CGFloat = 0
    @State private var compactScrolledPastTop: CGFloat = 0
    @State private var compactSafeTopMinY: CGFloat = 0
    @State private var regularRightPaneWidth: CGFloat = 0

    init(
        state: any MangaDetailPresenterState,
        onNavigate: @escaping (Route) -> Void,
        onOpenExternalURL: ((String) -> Void)? = nil,
        onRetry: (() -> Void)? = nil
    ) {
        self.detail = state.detail
        self.translation = state.translation
        self.selectedGroupId = state.selectedGroupId
        self.chapterSortDescending = state.chapterSortDescending
        self.chapters = state.chapters
        self.primaryReadTarget = state.primaryReadTarget
        self.supportsComments = state.supportsComments
        self.supportsRecommendations = state.supportsRecommendations
        self.comments = state.comments
        self.recommendations = state.recommendations
        self.isRefreshing = state.isRefreshing
        self.onRefresh = { state.refresh() }
        self.onSelectGroup = { state.selectGroup(groupId: $0) }
        self.onToggleSort = { state.toggleChapterSort() }
        self.onSetChapterRead = { state.setChapterRead(chapterId: $0, isRead: $1) }
        self.onNavigate = onNavigate
        self.onOpenExternalURL = onOpenExternalURL
        self.onRetry = onRetry ?? { state.refresh() }
    }

    init(
        detail: UiState<UiMangaDetail>,
        translation: (any MangaTranslatePresenterState)? = nil,
        selectedGroupId: String? = nil,
        chapterSortDescending: Bool = false,
        chapters: [UiMangaChapterItem] = [],
        primaryReadTarget: PrimaryReadTarget? = nil,
        supportsComments: Bool = false,
        supportsRecommendations: Bool = false,
        comments: PagingState<UiTimelineV2>? = nil,
        recommendations: PagingState<UiTimelineV2>? = nil,
        isRefreshing: Bool = false,
        onRefresh: @escaping () -> Void = {},
        onSelectGroup: @escaping (String) -> Void = { _ in },
        onToggleSort: @escaping () -> Void = {},
        onSetChapterRead: @escaping (String, Bool) -> Void = { _, _ in },
        onNavigate: @escaping (Route) -> Void = { _ in },
        onOpenExternalURL: ((String) -> Void)? = nil,
        onRetry: @escaping () -> Void = {}
    ) {
        self.detail = detail
        self.translation = translation
        self.selectedGroupId = selectedGroupId
        self.chapterSortDescending = chapterSortDescending
        self.chapters = chapters
        self.primaryReadTarget = primaryReadTarget
        self.supportsComments = supportsComments
        self.supportsRecommendations = supportsRecommendations
        self.comments = comments
        self.recommendations = recommendations
        self.isRefreshing = isRefreshing
        self.onRefresh = onRefresh
        self.onSelectGroup = onSelectGroup
        self.onToggleSort = onToggleSort
        self.onSetChapterRead = onSetChapterRead
        self.onNavigate = onNavigate
        self.onOpenExternalURL = onOpenExternalURL
        self.onRetry = onRetry
    }

    private var isRegularWidth: Bool {
        horizontalSizeClass == .regular
    }

    private var loadedDetail: UiMangaDetail? {
        if case .success(let success) = onEnum(of: detail) {
            return success.data
        }
        return nil
    }

    private var shareURL: String? {
        guard let raw = loadedDetail?.url?.trimmingCharacters(in: .whitespacesAndNewlines),
              !raw.isEmpty else {
            return nil
        }
        return raw
    }

    private var availableTabs: [IOSMangaDetailTab] {
        var tabs: [IOSMangaDetailTab] = [.chapters]
        if supportsComments {
            tabs.append(.comments)
        }
        if supportsRecommendations {
            tabs.append(.recommendations)
        }
        return tabs
    }

    private var activeTab: IOSMangaDetailTab {
        availableTabs.contains(selectedTab) ? selectedTab : .chapters
    }

    private var readChapterCount: Int {
        chapters.reduce(0) { $0 + ($1.isRead ? 1 : 0) }
    }

    private var showsCompactNavReadCTA: Bool {
        !isRegularWidth && !isHeroVisible && loadedDetail != nil && primaryReadTarget != nil
    }

    private var moreToolbarIconName: String {
        if #available(iOS 26.0, *) {
            return "ellipsis"
        }
        return "ellipsis.circle"
    }

    private func hasSynopsisOrTags(_ detail: UiMangaDetail) -> Bool {
        detail.content?.innerText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false ||
            detail.tagGroups.contains(where: { !$0.tags.isEmpty }) ||
            translation?.translationBar != nil
    }

    var body: some View {
        StateView(state: detail) { loaded in
            if isRegularWidth {
                regularSplitBody(detail: loaded)
            } else {
                compactBody(detail: loaded)
            }
        } errorContent: { error in
            ListErrorView(error: error, onRetry: onRetry)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        } loadingContent: {
            IOSMangaDetailLoadingView(isRegularWidth: isRegularWidth)
        }
        .environment(\.timelineAppearance, timelineAppearance.mangaCardTimeline())
        .flareTextBackground(.flareSystemGroupedBackground)
        .background(Color(.systemGroupedBackground))
        .toolbarBackground(
            !isRegularWidth && isHeroVisible && loadedDetail != nil ? Visibility.hidden : Visibility.automatic,
            for: .navigationBar
        )
        .navigationTitle(isRegularWidth ? (loadedDetail?.title ?? "") : "")
        .navigationBarTitleDisplayMode(.inline)
        .preference(key: IOSMangaCompactHeroVisiblePreferenceKey.self, value: isHeroVisible)
        .preference(key: IOSMangaCompactNavReadCTAVisiblePreferenceKey.self, value: showsCompactNavReadCTA)
        .onAppear {
            if !availableTabs.contains(selectedTab) {
                selectedTab = .chapters
            }
        }
        .onChange(of: availableTabs) { _, newTabs in
            if !newTabs.contains(selectedTab) {
                selectedTab = .chapters
            }
        }
        .onChange(of: loadedDetail == nil) { _, isNil in
            if isNil {
                isHeroVisible = true
                compactHeroRowHeight = 0
                compactScrolledPastTop = 0
            }
        }
        .onChange(of: isRegularWidth) { _, _ in
            isHeroVisible = true
            compactScrolledPastTop = 0
        }
        .toolbar {
            if !isRegularWidth, let title = loadedDetail?.title, !title.isEmpty {
                if #available(iOS 27.1, *) {
                    MangaCompactNavigationTitle(title: title, isVisible: !isHeroVisible)
                } else {
                    ToolbarItem(placement: .principal) {
                        Text(verbatim: title)
                            .font(.headline)
                            .lineLimit(1)
                            .opacity(isHeroVisible ? 0 : 1)
                            .accessibilityHidden(isHeroVisible)
                            .accessibilityIdentifier("manga_compact_nav_title")
                    }
                }
            }

            if showsCompactNavReadCTA, let loadedDetail, let target = primaryReadTarget {
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        onNavigate(
                            .mangaReader(
                                loadedDetail.accountType,
                                loadedDetail.mangaKey,
                                target.chapterId,
                                Int(target.initialPage)
                            )
                        )
                    } label: {
                        Text(verbatim: MangaDetailFormatting.compactPrimaryReadButtonTitle(for: target))
                            .fontWeight(.semibold)
                    }
                    .buttonStyle(.borderedProminent)
                    .buttonBorderShape(.capsule)
                    .controlSize(.small)
                    .accessibilityIdentifier("manga_nav_read_cta")
                }

                ToolbarItem(placement: .topBarTrailing) {
                    moreToolbarMenu(includesShare: true)
                }
            } else {
                ToolbarItemGroup(placement: .primaryAction) {
                    Button {
                        if let loadedDetail, let shareURL {
                            openShareSheet(detail: loadedDetail, url: shareURL)
                        }
                    } label: {
                        Image(systemName: "square.and.arrow.up")
                    }
                    .disabled(loadedDetail == nil || shareURL == nil)
                    .accessibilityLabel(
                        Text(
                            verbatim: FlareAppleUILocalization.string("fx_share", fallback: "Share")
                        )
                    )

                    moreToolbarMenu(includesShare: false)
                }
            }
        }
        .alert(
            FlareAppleUILocalization.string("manga_locked_chapter_title", fallback: "Locked chapter"),
            isPresented: Binding(
                get: { lockedPromptChapter != nil },
                set: { if !$0 { lockedPromptChapter = nil } }
            ),
            presenting: lockedPromptChapter
        ) { chapter in
            if let openUrl = MangaDetailFormatting.resolveLockedChapterURL(
                chapter: chapter,
                detailURL: loadedDetail?.url
            ) {
                Button(
                    FlareAppleUILocalization.string("manga_open_in_browser", fallback: "Open in browser")
                ) {
                    lockedPromptChapter = nil
                    openExternal(openUrl)
                }
            }
            Button(FlareAppleUILocalization.string("Cancel", fallback: "Cancel"), role: .cancel) {
                lockedPromptChapter = nil
            }
        } message: { chapter in
            Text(
                verbatim: FlareAppleUILocalization.string(
                    "manga_locked_chapter_message",
                    fallback: "%@ is locked. Open in browser to view on the original site?",
                    arguments: [chapter.title]
                )
            )
        }
    }

    enum MoreMenuItem: Hashable {
        case share
        case openInBrowser
        case refresh
    }

    static func moreMenuItems(
        includesShare: Bool,
        hasLoadedDetail: Bool,
        shareURL: String?
    ) -> [MoreMenuItem] {
        var items: [MoreMenuItem] = []
        if includesShare, hasLoadedDetail, shareURL != nil {
            items.append(.share)
        }
        items.append(.openInBrowser)
        items.append(.refresh)
        return items
    }

    private func openShareSheet(detail: UiMangaDetail, url: String) {
        onNavigate(
            .statusShareSheet(
                detail.accountType,
                detail.mangaKey,
                url,
                nil,
                nil
            )
        )
    }

    private func openChapter(_ chapter: UiMangaChapter, detail: UiMangaDetail) {
        if chapter.locked {
            lockedPromptChapter = chapter
        } else {
            onNavigate(.mangaReader(detail.accountType, detail.mangaKey, chapter.id, nil))
        }
    }

    private func moreToolbarMenu(includesShare: Bool) -> some View {
        let items = Self.moreMenuItems(
            includesShare: includesShare,
            hasLoadedDetail: loadedDetail != nil,
            shareURL: shareURL
        )
        return Menu {
            ForEach(items, id: \.self) { item in
                switch item {
                case .share:
                    Button {
                        if let loadedDetail, let shareURL {
                            openShareSheet(detail: loadedDetail, url: shareURL)
                        }
                    } label: {
                        Label(
                            FlareAppleUILocalization.string("fx_share", fallback: "Share"),
                            systemImage: "square.and.arrow.up"
                        )
                    }
                case .openInBrowser:
                    Button {
                        if let shareURL {
                            openExternal(shareURL)
                        }
                    } label: {
                        Label(
                            FlareAppleUILocalization.string(
                                "manga_open_in_browser",
                                fallback: "Open in browser"
                            ),
                            systemImage: "safari"
                        )
                    }
                    .disabled(shareURL == nil)
                case .refresh:
                    Button {
                        onRefresh()
                    } label: {
                        Label(
                            FlareAppleUILocalization.string("Refresh", fallback: "Refresh"),
                            systemImage: "arrow.clockwise"
                        )
                    }
                }
            }
            .disabled(isRefreshing)
        } label: {
            Image(systemName: moreToolbarIconName)
        }
        .accessibilityIdentifier("manga_more_menu")
        .accessibilityLabel(
            Text(verbatim: FlareAppleUILocalization.string("more", fallback: "More"))
        )
    }

    private func updateCompactHeroVisibility(heroHeight: CGFloat, scrolledPastTop: CGFloat) {
        let remainingHero = heroHeight - scrolledPastTop
        if isHeroVisible && remainingHero < 20 {
            withAnimation(reduceMotion ? nil : .easeInOut(duration: 0.2)) {
                isHeroVisible = false
            }
        } else if !isHeroVisible && remainingHero > 40 {
            withAnimation(reduceMotion ? nil : .easeInOut(duration: 0.2)) {
                isHeroVisible = true
            }
        }
    }

    private func compactBody(detail: UiMangaDetail) -> some View {
        ZStack(alignment: .top) {
            Color.clear
                .frame(height: 0)
                .onGeometryChange(for: CGFloat.self) { proxy in
                    proxy.frame(in: .global).minY
                } action: { minY in
                    compactSafeTopMinY = minY
                }
                .allowsHitTesting(false)
                .accessibilityHidden(true)

            GeometryReader { backdropProxy in
                let backdropMinY = backdropProxy.frame(in: .global).minY
                let topInset = max(compactSafeTopMinY - backdropMinY, 0)
                let baseHeight = topInset + compactHeroRowHeight
                let visibleBottom = compactHeroRowHeight > 0
                    ? max(baseHeight - compactScrolledPastTop, 0)
                    : 0
                if visibleBottom > 0 {
                    let renderHeight = max(baseHeight, visibleBottom)
                    let offsetY = min(visibleBottom - baseHeight, 0)
                    MangaBlurredCoverBackdropView(
                        cover: detail.cover,
                        targetBackgroundColor: .flareSystemGroupedBackground,
                        style: .atmospheric
                    )
                    .frame(width: backdropProxy.size.width, height: renderHeight)
                    .accessibilityIdentifier("manga_compact_hero_backdrop")
                    .background {
                        GeometryReader { innerProxy in
                            Color.clear.preference(
                                key: IOSMangaCompactBackdropFramePreferenceKey.self,
                                value: innerProxy.frame(in: .global)
                            )
                        }
                    }
                    .offset(y: offsetY)
                }
            }
            .clipped()
            .ignoresSafeArea(edges: .top)
            .allowsHitTesting(false)
            .accessibilityHidden(true)

            List {
                heroHeader(detail: detail, coverSize: CGSize(width: 152, height: 228))
                    .onGeometryChange(for: CGRect.self) { proxy in
                        proxy.frame(in: .global)
                    } action: { frame in
                        guard frame.height > 0 else { return }
                        compactHeroRowHeight = frame.height
                        if #unavailable(iOS 18.0) {
                            compactScrolledPastTop = compactSafeTopMinY - frame.minY
                        }
                        updateCompactHeroVisibility(
                            heroHeight: frame.height,
                            scrolledPastTop: compactScrolledPastTop
                        )
                    }
                    .listRowSeparator(.hidden)
                    .listRowInsets(EdgeInsets())
                    .listRowBackground(Color.clear)

                if hasSynopsisOrTags(detail) {
                    IOSMangaEditorialSynopsisAndTagsView(detail: detail, translation: translation)
                        .listRowSeparator(.hidden)
                        .listRowInsets(
                            EdgeInsets(
                                top: 4,
                                leading: 16,
                                bottom: 12,
                                trailing: 16
                            )
                        )
                        .listRowBackground(Color.clear)
                }

                if availableTabs.count > 1 {
                    Section {
                        compactTabRows(detail: detail, tab: activeTab)
                    } header: {
                        stickyTabPickerHeader
                    }
                    .id("manga_compact_tabs_multi")
                } else {
                    Section {
                        compactTabRows(detail: detail, tab: .chapters)
                    }
                    .id("manga_compact_tabs_single")
                }
            }
            .listStyle(.plain)
            .scrollContentBackground(.hidden)
            .listRowSpacing(activeTab == .chapters ? 0 : 2)
            .onCompactMangaScrollOffsetChange { scrolledPastTop in
                compactScrolledPastTop = scrolledPastTop
                if compactHeroRowHeight > 0 {
                    updateCompactHeroVisibility(
                        heroHeight: compactHeroRowHeight,
                        scrolledPastTop: scrolledPastTop
                    )
                }
            }
            .refreshable {
                onRefresh()
            }
            .detectScrolling()
        }
    }

    private var stickyTabPickerHeader: some View {
        Picker("", selection: $selectedTab) {
            ForEach(availableTabs) { tab in
                Text(verbatim: tab.localizedTitle).tag(tab)
            }
        }
        .pickerStyle(.segmented)
        .labelsHidden()
        .padding(.vertical, 6)
        .frame(maxWidth: .infinity)
        .background {
            ClearSectionHeaderPlate()
        }
        .textCase(nil)
        .listRowInsets(EdgeInsets(top: 0, leading: 16, bottom: 0, trailing: 16))
        .listRowBackground(Color.clear)
    }

    @ViewBuilder
    private func compactTabRows(detail: UiMangaDetail, tab: IOSMangaDetailTab) -> some View {
        switch tab {
        case .chapters:
            chaptersListRows(detail: detail)

        case .comments:
            if let comments {
                TimelinePagingListContent(data: comments)
            }

        case .recommendations:
            if let recommendations {
                IOSMangaRecommendationsSection(
                    recommendations: recommendations,
                    showTitle: false,
                    onOpenMedia: { post, media in
                        openPostMedia(post: post, media: media)
                    }
                )
                .padding(.horizontal, TimelineHorizontalInsets.card)
                .padding(.vertical, 6)
                .listRowSeparator(.hidden)
                .listRowInsets(EdgeInsets())
                .listRowBackground(Color.clear)
            }
        }
    }

    @ViewBuilder
    private func chaptersListRows(detail: UiMangaDetail) -> some View {
        IOSMangaChaptersHeaderView(
            chapterGroups: detail.chapterGroups,
            selectedGroupId: selectedGroupId,
            chapterSortDescending: chapterSortDescending,
            chapterCount: chapters.count,
            onSelectGroup: onSelectGroup,
            onToggleSort: onToggleSort
        )
        .padding(.horizontal, 16)
        .padding(.top, 10)
        .padding(.bottom, 8)
        .listRowSeparator(.hidden)
        .listRowInsets(EdgeInsets())
        .listRowBackground(Color.clear)

        if chapters.isEmpty {
            Text(
                verbatim: FlareAppleUILocalization.string(
                    "manga_detail_empty_chapters",
                    fallback: "No chapters available"
                )
            )
            .font(.subheadline)
            .flareSecondaryText()
            .padding(.horizontal, 16)
            .padding(.vertical, 16)
            .listRowSeparator(.hidden)
            .listRowInsets(EdgeInsets())
            .listRowBackground(Color.clear)
        } else {
            ForEach(Array(chapters.enumerated()), id: \.element.chapter.id) { index, item in
                let markToggleLabel = IOSMangaChapterFormatting.markToggleLabel(isRead: item.isRead)

                IOSMangaChapterRowView(
                    item: item,
                    index: index,
                    totalCount: chapters.count,
                    onClick: {
                        openChapter(item.chapter, detail: detail)
                    }
                )
                .listRowSeparator(.hidden)
                .listRowInsets(
                    EdgeInsets(
                        top: 0,
                        leading: 16,
                        bottom: index == chapters.count - 1 ? 16 : 0,
                        trailing: 16
                    )
                )
                .listRowBackground(Color.clear)
                .swipeActions(edge: .trailing, allowsFullSwipe: true) {
                    Button {
                        onSetChapterRead(item.chapter.id, !item.isRead)
                    } label: {
                        Label(
                            markToggleLabel,
                            systemImage: item.isRead ? "circle" : "checkmark.circle.fill"
                        )
                    }
                    .tint(item.isRead ? .secondary : .accentColor)
                }
                .contextMenu {
                    IOSMangaChapterContextMenuItems(
                        item: item,
                        detailURL: detail.url,
                        onSetRead: { isRead in
                            onSetChapterRead(item.chapter.id, isRead)
                        },
                        onOpenExternal: openExternal
                    )
                }
                .accessibilityAction(named: Text(verbatim: markToggleLabel)) {
                    onSetChapterRead(item.chapter.id, !item.isRead)
                }
            }
        }
    }

    private func regularSplitBody(detail: UiMangaDetail) -> some View {
        GeometryReader { proxy in
            let metaWidth = min(max(proxy.size.width * 0.36, 320), 380)
            let estimatedRightWidth = max(proxy.size.width - metaWidth - 1, 0)
            let effectiveRightWidth = regularRightPaneWidth > 0 ? regularRightPaneWidth : estimatedRightWidth
            let usesChapterGrid = IOSMangaChapterGridLayout.usesMultiColumnGrid(forPaneWidth: effectiveRightWidth)

            HStack(spacing: 0) {
                ScrollView {
                    VStack(alignment: .leading, spacing: 0) {
                        heroHeader(detail: detail, coverSize: CGSize(width: 136, height: 204))
                            .background {
                                MangaBlurredCoverBackdropView(
                                    cover: detail.cover,
                                    targetBackgroundColor: .flareSystemGroupedBackground,
                                    style: .atmospheric
                                )
                            }

                        if hasSynopsisOrTags(detail) {
                            Divider()
                                .padding(.horizontal, 16)

                            IOSMangaEditorialSynopsisAndTagsView(detail: detail, translation: translation)
                                .padding(16)
                        }
                    }
                }
                .detectScrolling()
                .frame(width: metaWidth)
                .frame(maxHeight: .infinity)

                Divider()

                VStack(spacing: 0) {
                    if availableTabs.count > 1 {
                        Picker("", selection: $selectedTab) {
                            ForEach(availableTabs) { tab in
                                Text(verbatim: tab.localizedTitle).tag(tab)
                            }
                        }
                        .pickerStyle(.segmented)
                        .labelsHidden()
                        .padding(.horizontal, 16)
                        .padding(.vertical, 10)
                    }

                    switch activeTab {
                    case .chapters:
                        if usesChapterGrid {
                            ScrollView {
                                VStack(alignment: .leading, spacing: 10) {
                                    IOSMangaChaptersHeaderView(
                                        chapterGroups: detail.chapterGroups,
                                        selectedGroupId: selectedGroupId,
                                        chapterSortDescending: chapterSortDescending,
                                        chapterCount: chapters.count,
                                        onSelectGroup: onSelectGroup,
                                        onToggleSort: onToggleSort
                                    )

                                    if chapters.isEmpty {
                                        Text(
                                            verbatim: FlareAppleUILocalization.string(
                                                "manga_detail_empty_chapters",
                                                fallback: "No chapters available"
                                            )
                                        )
                                        .font(.subheadline)
                                        .flareSecondaryText()
                                        .padding(.vertical, 16)
                                    } else {
                                        LazyVGrid(
                                            columns: IOSMangaChapterGridLayout.columns,
                                            alignment: .leading,
                                            spacing: IOSMangaChapterGridLayout.columnSpacing
                                        ) {
                                            ForEach(chapters, id: \.chapter.id) { item in
                                                IOSMangaChapterGridCardView(
                                                    item: item,
                                                    detailURL: detail.url,
                                                    onClick: {
                                                        openChapter(item.chapter, detail: detail)
                                                    },
                                                    onSetRead: { isRead in
                                                        onSetChapterRead(item.chapter.id, isRead)
                                                    },
                                                    onOpenExternal: openExternal
                                                )
                                            }
                                        }
                                    }
                                }
                                .padding(IOSMangaChapterGridLayout.horizontalPadding)
                            }
                            .refreshable {
                                onRefresh()
                            }
                            .detectScrolling()
                        } else {
                            List {
                                chaptersListRows(detail: detail)
                            }
                            .listStyle(.plain)
                            .scrollContentBackground(.hidden)
                            .listRowSpacing(0)
                            .refreshable {
                                onRefresh()
                            }
                            .detectScrolling()
                        }

                    case .comments:
                        if let comments {
                            UITimelinePagingView(
                                data: comments,
                                detailStatusKey: nil,
                                key: "manga_comments_tab_\(detail.mangaKey.description())",
                                suppressInitialRefreshIndicator: true
                            )
                        } else {
                            Spacer()
                        }

                    case .recommendations:
                        if let recommendations {
                            UIGalleryTimelinePagingView(
                                data: recommendations,
                                suppressInitialRefreshIndicator: true
                            )
                        } else {
                            Spacer()
                        }
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .onGeometryChange(for: CGFloat.self) { rightProxy in
                    rightProxy.size.width
                } action: { width in
                    regularRightPaneWidth = width
                }
            }
        }
    }

    private func heroHeader(detail: UiMangaDetail, coverSize: CGSize) -> some View {
        IOSMangaHeroHeaderView(
            detail: detail,
            primaryReadTarget: primaryReadTarget,
            readChapterCount: readChapterCount,
            totalChapterCount: chapters.count,
            coverSize: coverSize,
            onOpenCover: { cover in
                onNavigate(.mediaRaw([cover], 0, cover.previewUrl))
            },
            onOpenProfile: { accountType, userKey in
                onNavigate(.profileUser(accountType, userKey))
            },
            onOpenReader: { chapterId, initialPage in
                onNavigate(.mangaReader(detail.accountType, detail.mangaKey, chapterId, initialPage))
            }
        )
    }

    private func openPostMedia(post: UiTimelineV2.Post, media: UiMedia) {
        let medias = Array(post.images)
        let index = medias.firstIndex { $0.url == media.url } ?? 0
        onNavigate(.mediaRaw(medias, index, media.mediaPreviewURL))
    }

    private func openExternal(_ rawURL: String) {
        if let onOpenExternalURL {
            onOpenExternalURL(rawURL)
            return
        }
        let uri = DeeplinkRoute.OpenLinkDirectly(url: rawURL).toUri()
        if let url = URL(string: uri) {
            openURL(url)
        } else if let direct = URL(string: rawURL) {
            openURL(direct)
        }
    }
}

@available(iOS 27.1, *)
private struct MangaCompactNavigationTitle: ToolbarContent {
    @Environment(\.toolbarVerticalEdge) private var toolbarVerticalEdge
    let title: String
    let isVisible: Bool

    var body: some ToolbarContent {
        if toolbarVerticalEdge == nil {
            ToolbarItem(placement: .principal) {
                Text(verbatim: title)
                    .font(.headline)
                    .lineLimit(1)
                    .opacity(isVisible ? 1 : 0)
                    .accessibilityHidden(!isVisible)
                    .accessibilityIdentifier("manga_compact_nav_title")
            }
        }
    }
}

private extension View {
    @ViewBuilder
    func onCompactMangaScrollOffsetChange(
        _ onScrolledPastTopChange: @escaping (CGFloat) -> Void
    ) -> some View {
        if #available(iOS 18.0, *) {
            self.onScrollGeometryChange(for: CGFloat.self) { geometry in
                geometry.contentOffset.y + geometry.contentInsets.top
            } action: { _, scrolledPastTop in
                onScrolledPastTopChange(scrolledPastTop)
            }
        } else {
            self
        }
    }
}

struct IOSMangaCompactBackdropFramePreferenceKey: PreferenceKey {
    static var defaultValue: CGRect? { nil }

    static func reduce(value: inout CGRect?, nextValue: () -> CGRect?) {
        if let next = nextValue() {
            value = next
        }
    }
}

struct IOSMangaCompactHeroVisiblePreferenceKey: PreferenceKey {
    static var defaultValue: Bool? { nil }

    static func reduce(value: inout Bool?, nextValue: () -> Bool?) {
        if let next = nextValue() {
            value = next
        }
    }
}

struct IOSMangaCompactNavReadCTAVisiblePreferenceKey: PreferenceKey {
    static var defaultValue: Bool? { nil }

    static func reduce(value: inout Bool?, nextValue: () -> Bool?) {
        if let next = nextValue() {
            value = next
        }
    }
}

private enum IOSMangaDetailTab: String, Identifiable {
    case chapters
    case comments
    case recommendations

    var id: String { rawValue }

    var localizedTitle: String {
        switch self {
        case .chapters:
            FlareAppleUILocalization.string("manga_detail_chapters_title", fallback: "Chapters")
        case .comments:
            FlareAppleUILocalization.string("manga_detail_tab_comments", fallback: "Comments")
        case .recommendations:
            FlareAppleUILocalization.string("manga_detail_tab_recommendations", fallback: "Recommendations")
        }
    }
}

private struct IOSMangaRecommendationsSection: View {
    let recommendations: PagingState<UiTimelineV2>
    var showTitle: Bool = true
    let onOpenMedia: (UiTimelineV2.Post, UiMedia) -> Void
    private let columnCount = 2

    private var sectionTitle: String {
        FlareAppleUILocalization.string("manga_detail_tab_recommendations", fallback: "Recommendations")
    }

    var body: some View {
        switch onEnum(of: recommendations) {
        case .empty:
            VStack(alignment: .leading, spacing: 8) {
                if showTitle {
                    Text(verbatim: sectionTitle)
                        .flarePrimaryText()
                        .font(.headline)
                        .fontWeight(.semibold)
                }
                Text(
                    verbatim: FlareAppleUILocalization.string(
                        "manga_detail_empty_recommendations",
                        fallback: "No recommended works yet"
                    )
                )
                .font(.subheadline)
                .flareSecondaryText()
                .padding(.vertical, 16)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        case .error(let error):
            VStack(alignment: .leading, spacing: 8) {
                if showTitle {
                    Text(verbatim: sectionTitle)
                        .flarePrimaryText()
                        .font(.headline)
                        .fontWeight(.semibold)
                }
                ListErrorView(error: error.error) {
                    error.onRetry()
                }
            }
        case .loading:
            VStack(alignment: .leading, spacing: 8) {
                if showTitle {
                    Text(verbatim: sectionTitle)
                        .flarePrimaryText()
                        .font(.headline)
                        .fontWeight(.semibold)
                }
                HStack(alignment: .top, spacing: 8) {
                    ForEach(0..<columnCount, id: \.self) { column in
                        LazyVStack(spacing: 8) {
                            ForEach(0..<2, id: \.self) { index in
                                TimelineGalleryItemView(
                                    item: nil,
                                    placeholderVariant: index * columnCount + column,
                                    onOpenMedia: onOpenMedia
                                )
                            }
                        }
                        .frame(maxWidth: .infinity)
                    }
                }
            }
        case .success(let success):
            let itemCount = Int(success.itemCount)
            if itemCount > 0 {
                VStack(alignment: .leading, spacing: 8) {
                    if showTitle {
                        Text(verbatim: sectionTitle)
                            .flarePrimaryText()
                            .font(.headline)
                            .fontWeight(.semibold)
                    }
                    HStack(alignment: .top, spacing: 8) {
                        ForEach(0..<columnCount, id: \.self) { column in
                            LazyVStack(spacing: 8) {
                                ForEach(Array(stride(from: column, to: itemCount, by: columnCount)), id: \.self) { index in
                                    TimelineGalleryItemView(
                                        item: success.peek(index: Int32(index)),
                                        placeholderVariant: index,
                                        onOpenMedia: onOpenMedia
                                    )
                                    .onAppear {
                                        _ = success.get(index: Int32(index))
                                    }
                                }
                            }
                            .frame(maxWidth: .infinity)
                        }
                    }
                }
            }
        }
    }
}

private extension TimelineAppearance {
    func mangaCardTimeline() -> TimelineAppearance {
        doCopy(
            avatarShape: avatarShape,
            showMedia: showMedia,
            showSensitiveContent: showSensitiveContent,
            expandContentWarning: expandContentWarning,
            expandMediaSize: expandMediaSize,
            limitSingleMediaHeight: limitSingleMediaHeight,
            mediaLayout: mediaLayout,
            limitMediaGridToNine: limitMediaGridToNine,
            videoAutoplay: videoAutoplay,
            showLinkPreview: showLinkPreview,
            compatLinkPreview: compatLinkPreview,
            showEmojiReactions: showEmojiReactions,
            showNumbers: showNumbers,
            postActionStyle: postActionStyle,
            postActionLayout: postActionLayout,
            postActionFixedWidth: postActionFixedWidth,
            fullWidthPost: fullWidthPost,
            absoluteTimestamp: absoluteTimestamp,
            showPlatformLogo: showPlatformLogo,
            timelineDisplayMode: .card,
            galleryContentDisplay: galleryContentDisplay,
            aiConfig: aiConfig,
            lineLimit: lineLimit,
            showTranslateButton: showTranslateButton
        )
    }
}

private struct ClearSectionHeaderPlate: UIViewRepresentable {
    func makeUIView(context: Context) -> PlateClearingView {
        let view = PlateClearingView()
        view.isUserInteractionEnabled = false
        view.backgroundColor = .clear
        return view
    }

    func updateUIView(_ uiView: PlateClearingView, context: Context) {
        uiView.clearEnclosingHeader()
    }

    final class PlateClearingView: UIView {
        override func didMoveToWindow() {
            super.didMoveToWindow()
            clearEnclosingHeader()
        }

        override func didMoveToSuperview() {
            super.didMoveToSuperview()
            clearEnclosingHeader()
        }

        override func layoutSubviews() {
            super.layoutSubviews()
            clearEnclosingHeader()
        }

        func clearEnclosingHeader() {
            guard let reusable = sequence(first: superview, next: \.?.superview)
                .compactMap({ $0 })
                .first(where: { $0 is UICollectionReusableView }) else {
                return
            }
            reusable.backgroundColor = .clear
            if let cell = reusable as? UICollectionViewCell {
                cell.automaticallyUpdatesBackgroundConfiguration = false
                cell.backgroundConfiguration = .clear()
                cell.backgroundView = nil
                cell.selectedBackgroundView = nil
            }
        }
    }
}

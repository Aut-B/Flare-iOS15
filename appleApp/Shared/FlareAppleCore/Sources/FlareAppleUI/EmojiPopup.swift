import FlareAppleCore
@preconcurrency import KotlinSharedUI
import SwiftUI
#if os(iOS)
import UIKit
#endif

public struct EmojiPopup: View {
    @StateObject private var presenter: KotlinPresenter<EmojiHistoryPresenterState>

    private let data: EmojiData
    private let dismissAction: EmojiPopupDismissAction
    private let onItemClicked: (UiEmoji) -> Void

    public init(
        data: EmojiData,
        dismissAction: EmojiPopupDismissAction = .none,
        onItemClicked: @escaping (UiEmoji) -> Void
    ) {
        self.data = data
        self.dismissAction = dismissAction
        self.onItemClicked = onItemClicked
        _presenter = .init(
            wrappedValue: .init(
                presenter: EmojiHistoryPresenter(
                    accountType: data.accountType,
                    emojis: data.data.values.flatMap { $0 }
                )
            )
        )
    }

    public var body: some View {
        let resolvedHistory = resolveHistoryState()
        EmojiPopupContent(
            categories: data.data,
            recent: resolvedHistory.items,
            historyLoaded: resolvedHistory.loaded,
            dataIdentity: ObjectIdentifier(data),
            dismissAction: dismissAction
        ) { item in
            Self.dispatchSelection(
                item,
                onItemClicked: onItemClicked,
                recordHistory: { presenter.state.addHistory(emoji: $0) }
            )
        }
    }

    static func dispatchSelection(
        _ item: UiEmoji,
        onItemClicked: (UiEmoji) -> Void,
        recordHistory: (UiEmoji) -> Void
    ) {
        recordHistory(item)
        onItemClicked(item)
    }

    private func resolveHistoryState() -> (items: [UiEmoji], loaded: Bool) {
        switch onEnum(of: presenter.state.history) {
        case .success(let history):
            return (history.data.cast(UiEmoji.self), true)
        case .error:
            return ([], true)
        case .loading:
            return ([], false)
        }
    }
}

struct EmojiPopupContent: View {
    private static let scrollCoordinateSpace = "emoji-picker-scroll"

    let categories: [String: [UiEmoji]]
    let recent: [UiEmoji]
    let historyLoaded: Bool
    let dataIdentity: AnyHashable
    let dismissAction: EmojiPopupDismissAction
    let onSelect: (UiEmoji) -> Void

    @State private var filterText = ""
    @State private var cachedSnapshot: EmojiPickerSnapshot
    @State private var snapshotVersion = 0
    @State private var activeSectionID: EmojiPickerSectionID?
    #if os(iOS)
    @State private var scrollRequest: EmojiScrollRequest?
    @State private var topSearchBarHeight: CGFloat = 62
    #else
    @State private var scrollTracker = EmojiPickerScrollTracker()
    #endif
    @State private var selectionFeedback = EmojiSelectionFeedback()

    init(
        categories: [String: [UiEmoji]],
        recent: [UiEmoji],
        historyLoaded: Bool,
        dataIdentity: AnyHashable? = nil,
        dismissAction: EmojiPopupDismissAction = .none,
        onSelect: @escaping (UiEmoji) -> Void
    ) {
        self.categories = categories
        self.recent = recent
        self.historyLoaded = historyLoaded
        self.dataIdentity = dataIdentity ?? AnyHashable(Self.fallbackIdentity(categories: categories))
        self.dismissAction = dismissAction
        self.onSelect = onSelect
        let initialSnapshot = Self.buildSnapshot(
            categories: categories,
            recent: recent,
            query: "",
            historyLoaded: historyLoaded
        )
        _cachedSnapshot = State(initialValue: initialSnapshot)
        _activeSectionID = State(initialValue: initialSnapshot.navigableSectionIDs.first)
    }

    private var snapshotRebuildKey: SnapshotRebuildKey {
        SnapshotRebuildKey(
            dataIdentity: dataIdentity,
            recentShortcodes: recent.prefix(EmojiPickerCatalog.defaultRecentLimit).map(\.shortcode),
            historyLoaded: historyLoaded,
            filterText: filterText
        )
    }

    var body: some View {
        let snapshot = cachedSnapshot
        let currentActiveSection = activeSectionID ?? snapshot.navigableSectionIDs.first

        #if os(iOS)
        ZStack {
            EmojiCollectionGridView(
                snapshot: snapshot,
                snapshotVersion: snapshotVersion,
                topContentInset: topSearchBarHeight,
                bottomContentInset: snapshot.showsCategoryDock ? 58 : 8,
                scrollRequest: scrollRequest,
                onSelect: handleSelect,
                onActiveSectionChange: { newID in
                    if activeSectionID != newID {
                        activeSectionID = newID
                    }
                }
            )
            .ignoresSafeArea(.container, edges: .all)

            if snapshot.showsEmptyState {
                ListEmptyView(
                    LocalizedStringKey(snapshot.emptyStateKey),
                    icon: .faceSmile
                )
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .allowsHitTesting(false)
            }
        }
        .overlay(alignment: .top) {
            EmojiSearchHeader(
                text: $filterText,
                dismissAction: dismissAction
            )
            .flareOnGeometry({ proxy in
                proxy.size.height
            }) { height in
                if height > 0, abs(topSearchBarHeight - height) > 0.5 {
                    topSearchBarHeight = height
                }
            }
        }
        .overlay(alignment: .bottom) {
            if snapshot.showsCategoryDock {
                EmojiCategoryDock(
                    sections: snapshot.sections,
                    activeSectionID: currentActiveSection,
                    showsDirectoryMenu: snapshot.showsDirectoryMenu
                ) { targetID in
                    activeSectionID = targetID
                    scrollRequest = EmojiScrollRequest(sectionID: targetID)
                }
            }
        }
        .backportOnChange(of: snapshotRebuildKey) { _, _ in
            rebuildSnapshot()
        }
        #else
        VStack(spacing: 0) {
            EmojiSearchHeader(
                text: $filterText,
                dismissAction: dismissAction
            )

            macOSBody(snapshot: snapshot, currentActiveSection: currentActiveSection)
        }
        .backportOnChange(of: snapshotRebuildKey) { _, _ in
            rebuildSnapshot()
        }
        #endif
    }

    private func rebuildSnapshot() {
        let updated = Self.buildSnapshot(
            categories: categories,
            recent: recent,
            query: filterText,
            historyLoaded: historyLoaded
        )
        cachedSnapshot = updated
        snapshotVersion &+= 1
        #if os(iOS)
        if let active = activeSectionID, !updated.navigableSectionIDs.contains(active) {
            activeSectionID = updated.navigableSectionIDs.first
        } else if activeSectionID == nil {
            activeSectionID = updated.navigableSectionIDs.first
        }
        #else
        if let fallback = scrollTracker.prune(keeping: updated.navigableSectionIDs) {
            activeSectionID = fallback
        }
        #endif
    }

    private static func buildSnapshot(
        categories: [String: [UiEmoji]],
        recent: [UiEmoji],
        query: String,
        historyLoaded: Bool
    ) -> EmojiPickerSnapshot {
        EmojiPickerCatalog.build(
            categories: categories,
            recent: recent,
            query: query,
            historyLoaded: historyLoaded,
            uncategorizedTitle: FlareAppleUILocalization.string(
                "emoji_category_other",
                fallback: "Other"
            ),
            recentTitle: FlareAppleUILocalization.string(
                "emoji_recently_used",
                fallback: "Recently used"
            )
        )
    }

    private static func fallbackIdentity(categories: [String: [UiEmoji]]) -> Int {
        var hasher = Hasher()
        hasher.combine(categories.count)
        for (key, items) in categories.sorted(by: { $0.key < $1.key }) {
            hasher.combine(key)
            hasher.combine(items.count)
            hasher.combine(items.first?.shortcode)
        }
        return hasher.finalize()
    }

    private func handleSelect(_ item: UiEmoji) {
        selectionFeedback.trigger()
        onSelect(item)
    }

    #if !os(iOS)
    private func macOSBody(
        snapshot: EmojiPickerSnapshot,
        currentActiveSection: EmojiPickerSectionID?
    ) -> some View {
        ScrollViewReader { scrollProxy in
            ScrollView {
                if snapshot.isSearching {
                    searchResultsGrid(snapshot.searchResults)
                } else {
                    sectionedGrid(snapshot: snapshot)
                }
            }
            .coordinateSpace(name: Self.scrollCoordinateSpace)
            .overlay {
                if snapshot.showsEmptyState {
                    ListEmptyView(
                        LocalizedStringKey(snapshot.emptyStateKey),
                        icon: .faceSmile
                    )
                }
            }
            .safeAreaInset(edge: .bottom, spacing: 0) {
                if snapshot.showsCategoryDock {
                    EmojiCategoryDock(
                        sections: snapshot.sections,
                        activeSectionID: currentActiveSection,
                        showsDirectoryMenu: snapshot.showsDirectoryMenu
                    ) { targetID in
                        scrollTracker.lock(
                            activeSection: targetID,
                            until: Date().addingTimeInterval(0.35)
                        )
                        activeSectionID = targetID
                        withAnimation(.easeInOut(duration: 0.22)) {
                            scrollProxy.scrollTo(targetID, anchor: .top)
                        }
                    }
                }
            }
        }
    }

    private func searchResultsGrid(_ matches: [EmojiPickerSearchMatch]) -> some View {
        let indexedMatches = matches.enumerated().map { index, match in
            (
                id: EmojiPickerCatalog.tileIdentity(
                    sectionID: .category("search"),
                    index: index,
                    shortcode: match.emoji.shortcode
                ),
                match: match
            )
        }
        return LazyVGrid(columns: macGridColumns, spacing: 4) {
            ForEach(indexedMatches, id: \.id) { entry in
                EmojiTileButton(
                    item: entry.match.emoji,
                    categoryTitle: entry.match.categoryTitle
                ) {
                    handleSelect(entry.match.emoji)
                }
            }
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 8)
    }

    private func sectionedGrid(snapshot: EmojiPickerSnapshot) -> some View {
        LazyVStack(alignment: .leading, spacing: 0) {
            ForEach(snapshot.sections) { section in
                let indexedItems = section.items.enumerated().map { index, item in
                    (
                        id: EmojiPickerCatalog.tileIdentity(
                            sectionID: section.id,
                            index: index,
                            shortcode: item.shortcode
                        ),
                        item: item
                    )
                }

                Color.clear
                    .frame(height: 0)
                    .id(section.id)

                Section {
                    LazyVGrid(columns: macGridColumns, spacing: 4) {
                        ForEach(indexedItems, id: \.id) { entry in
                            EmojiTileButton(
                                item: entry.item,
                                categoryTitle: section.displayTitle
                            ) {
                                handleSelect(entry.item)
                            }
                        }
                    }
                    .padding(.horizontal, 10)
                    .padding(.top, 4)
                    .padding(.bottom, 10)
                    .flareOnGeometry({ proxy in
                        proxy.frame(in: .named(Self.scrollCoordinateSpace)).minY
                    }) { minY in
                        updateSectionMinY(
                            minY,
                            for: section.id,
                            orderedIDs: snapshot.navigableSectionIDs
                        )
                    }
                    .onDisappear {
                        scrollTracker.remove(sectionID: section.id)
                    }
                } header: {
                    if section.showsHeader {
                        EmojiStickySectionHeader(
                            title: section.displayTitle,
                            count: section.items.count
                        )
                    }
                }
            }
        }
    }

    private func updateSectionMinY(
        _ minY: CGFloat,
        for sectionID: EmojiPickerSectionID,
        orderedIDs: [EmojiPickerSectionID]
    ) {
        if let resolved = scrollTracker.record(
            minY: minY,
            for: sectionID,
            orderedIDs: orderedIDs,
            threshold: 44
        ), resolved != activeSectionID {
            activeSectionID = resolved
        }
    }

    private var macGridColumns: [GridItem] {
        [GridItem(.adaptive(minimum: 38, maximum: 46), spacing: 4)]
    }
    #endif
}

private struct SnapshotRebuildKey: Equatable {
    let dataIdentity: AnyHashable
    let recentShortcodes: [String]
    let historyLoaded: Bool
    let filterText: String
}

private final class EmojiSelectionFeedback {
    #if os(iOS)
    private let generator = UISelectionFeedbackGenerator()
    #endif

    func trigger() {
        #if os(iOS)
        generator.selectionChanged()
        #endif
    }
}

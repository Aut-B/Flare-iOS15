import FlareAppleCore
import FlareAppleUI
@preconcurrency import KotlinSharedUI
import SwiftUI

struct IOSSearchResultsView: View {
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass

    let state: SearchState
    let onSelectHashtag: (String) -> Void
    let onSelectUser: (UiProfile) -> Void
    let onRefresh: () async -> Void

    @State private var scopeBarHeight: CGFloat = 44

    private var showsScopeBar: Bool {
        SearchTabBarLayout.shouldShowTabStrip(tabCount: state.tabs.count)
    }

    private var effectiveTopInset: CGFloat {
        showsScopeBar ? scopeBarHeight : 0
    }

    private var selectedTabBinding: Binding<String> {
        Binding(
            get: {
                state.selectedTabId
                    ?? state.tabs.first?.id
                    ?? ""
            },
            set: { newTabId in
                guard !newTabId.isEmpty, newTabId != state.selectedTabId else { return }
                state.selectTab(tabId: newTabId)
            }
        )
    }

    var body: some View {
        contentArea
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .safeAreaInset(edge: .top, spacing: 0) {
                if showsScopeBar {
                    searchScopeBar
                        .background {
                            GeometryReader { proxy in
                                Color.clear
                                    .onAppear {
                                        scopeBarHeight = proxy.size.height
                                    }
                                    .onChange(of: proxy.size.height) { _, height in
                                        scopeBarHeight = height
                                    }
                            }
                        }
                }
            }
    }

    @ViewBuilder
    private var searchScopeBar: some View {
        Group {
            if state.tabs.count <= 4 {
                Picker("", selection: selectedTabBinding) {
                    ForEach(state.tabs, id: \.id) { tab in
                        Text(tab.title.text)
                            .tag(tab.id)
                    }
                }
                .pickerStyle(.segmented)
                .labelsHidden()
                .frame(maxWidth: horizontalSizeClass == .regular ? 440 : .infinity)
                .padding(.horizontal, 16)
            } else {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(state.tabs, id: \.id) { tab in
                            let isSelected = tab.id == selectedTabBinding.wrappedValue
                            Button {
                                selectedTabBinding.wrappedValue = tab.id
                            } label: {
                                Text(tab.title.text)
                                    .font(.subheadline.weight(isSelected ? .semibold : .medium))
                                    .foregroundStyle(isSelected ? Color.primary : Color.secondary)
                                    .padding(.horizontal, 14)
                                    .padding(.vertical, 7)
                                    .background(
                                        Capsule(style: .continuous)
                                            .fill(isSelected ? Color.primary.opacity(0.12) : Color.secondary.opacity(0.08))
                                    )
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.horizontal, 16)
                }
            }
        }
        .padding(.top, 4)
        .padding(.bottom, 8)
        .frame(maxWidth: .infinity)
        .background(.bar)
    }

    @ViewBuilder
    private var contentArea: some View {
        if state.isSearchUnavailable || state.isSelectedTabEmpty {
            ScrollView {
                Color.clear
                    .frame(maxWidth: .infinity, minHeight: 1)
            }
            .overlay {
                ListEmptyView(
                    state.isSearchUnavailable ? "search_unavailable_title" : "search_empty_title",
                    icon: .magnifyingGlass
                )
                .allowsHitTesting(false)
            }
            .modifier(TimelineListBackground(columnPolicy: .adaptive))
            .refreshable {
                await onRefresh()
            }
        } else {
            let viewId = "\(searchAccountIdentity(state.selectedAccountType)):\(state.query):\(state.selectedTabId ?? ""):\(state.selectedFilterId ?? "")"
            switch state.selectedTabKind {
            case .timeline:
                GeometryReader { proxy in
                    let columnCount = TimelineColumnPolicy.adaptive.columnCount(for: proxy.size.width)
                    UITimelineCollectionView(
                        data: state.selectedTimeline,
                        detailStatusKey: nil,
                        topContentInset: effectiveTopInset,
                        columnCount: columnCount
                    )
                    .id("timeline:\(viewId)")
                    .ignoresSafeArea(edges: .vertical)
                }
                .modifier(TimelineListBackground(columnPolicy: .adaptive))
                .refreshable {
                    await onRefresh()
                }
            case .gallery:
                UIGalleryTimelinePagingView(
                    data: state.selectedTimeline,
                    topContentInset: effectiveTopInset
                )
                .id("gallery:\(viewId)")
                .ignoresSafeArea(edges: .vertical)
                .background(Color.flareSystemGroupedBackground.ignoresSafeArea())
                .refreshable {
                    await onRefresh()
                }
            case .users:
                GeometryReader { proxy in
                    let columnCount = TimelineColumnPolicy.adaptive.columnCount(for: proxy.size.width)
                    UITimelineCollectionView(
                        detailStatusKey: nil,
                        userData: state.selectedUsers,
                        topContentInset: effectiveTopInset,
                        columnCount: columnCount,
                        onUserSelected: onSelectUser
                    )
                    .id("users:\(viewId)")
                    .ignoresSafeArea(edges: .vertical)
                }
                .modifier(TimelineListBackground(columnPolicy: .adaptive))
                .refreshable {
                    await onRefresh()
                }
            case .hashtags:
                IOSSearchHashtagListView(
                    data: state.selectedHashtags,
                    onSelect: onSelectHashtag
                )
                .id("hashtags:\(viewId)")
                .refreshable {
                    await onRefresh()
                }
            default:
                Color.clear
                    .modifier(TimelineListBackground(columnPolicy: .adaptive))
            }
        }
    }
}

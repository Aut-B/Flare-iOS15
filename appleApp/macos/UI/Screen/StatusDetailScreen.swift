import AppKit
import FlareAppleCore
import FlareAppleUI
@preconcurrency import KotlinSharedUI
import SwiftUI

struct StatusDetailScreen: View {
    @Environment(\.timelineAppearance.timelineDisplayMode) private var timelineDisplayMode
    @Environment(\.timelineAppearance.postActionStyle) private var postActionStyle
    @Environment(\.timelineAppearance.postActionLayout) private var postActionLayout

    @State private var presenter: KotlinPresenter<StatusContextPresenterState>
    private let statusKey: MicroBlogKey

    init(accountType: AccountType, statusKey: MicroBlogKey) {
        self.statusKey = statusKey
        _presenter = .init(
            wrappedValue: .init(
                presenter: StatusContextPresenter(accountType: accountType, statusKey: statusKey)
            )
        )
    }

    var body: some View {
        let state = presenter.state
        let header = Array(state.header)
        let replies = state.listState as? PagingStateSuccess<UiTimelineV2>
        let replyItems = replies.map { replies in
            (0..<Int(replies.itemCount)).compactMap { replies.peek(index: Int32($0)) }
        } ?? []

        AdaptiveSplitContainer(
            isUnfoldedSplitEligible: { $0.width >= 840 },
            primaryWidthStrategy: .postDetailDefault,
            unfoldedSpacing: 1,
            separator: { _ in
                Divider()
            },
            primaryPane: { _ in
                ScrollView {
                    LazyVStack(spacing: 0) {
                        headerItems(header, current: state.current, state: state, splitFallback: true)
                    }
                }
                .detectScrolling()
            },
            secondaryPane: { mode in
                TimelineReadingScrollView(
                    itemKeys: (mode.isSplit ? [] : header.map(\.stableItemKey)) + replyItems.map(\.stableItemKey),
                    gaps: replyItems.compactMap { $0 as? UiTimelineV2.Gap },
                    isEmpty: header.isEmpty && state.listState is PagingStateEmpty<UiTimelineV2>
                ) {
                    LazyVStack(spacing: 0, pinnedViews: [.sectionHeaders]) {
                        if !mode.isSplit {
                            headerItems(header, current: state.current, state: state, splitFallback: false)
                        }
                        replySection(state, hasHeader: !header.isEmpty, suppressMirroredHeaderError: mode.isSplit)
                    }
                }
                .detectScrolling()
            }
        )
        .id(presenter.key)
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(detailBackground)
        .navigationTitle("status_detail_title")
    }

    @ViewBuilder
    private func headerItems(
        _ header: [UiTimelineV2],
        current: UiState<UiTimelineV2>,
        state: StatusContextPresenterState,
        splitFallback: Bool
    ) -> some View {
        if !header.isEmpty {
            ForEach(Array(header.enumerated()), id: \.element.stableItemKey) { index, item in
                let post = item.timelineContentPost
                AdaptiveTimelineCard(index: index, totalCount: header.count) {
                    TimelineView(data: item, detailStatusKey: statusKey)
                        .padding(.horizontal, TimelineHorizontalInsets.content)
                        .padding(.top, post == nil ? 8 : StatusPostLayoutMetrics.topPadding)
                        .padding(.bottom, headerBottomPadding(for: post))
                }
                .timelineReadingItem(item)
            }
        } else if splitFallback {
            switch onEnum(of: current) {
            case .loading:
                AdaptiveTimelineCard(index: 0, totalCount: 1) {
                    TimelinePlaceholderView()
                        .padding(.horizontal, TimelineHorizontalInsets.content)
                        .padding(.top, StatusPostLayoutMetrics.topPadding)
                        .padding(.bottom, StatusPostLayoutMetrics.bottomPaddingWithoutActions)
                }
            case .error(let error):
                ListErrorView(error: error.throwable) {
                    state.refreshAsync()
                }
                .padding(16)
                .frame(maxWidth: .infinity, alignment: .center)
            case .success(let success):
                let post = success.data.timelineContentPost
                AdaptiveTimelineCard(index: 0, totalCount: 1) {
                    TimelineView(data: success.data, detailStatusKey: statusKey)
                        .padding(.horizontal, TimelineHorizontalInsets.content)
                        .padding(.top, post == nil ? 8 : StatusPostLayoutMetrics.topPadding)
                        .padding(.bottom, headerBottomPadding(for: post))
                }
            }
        }
    }

    private func headerBottomPadding(for post: UiTimelineV2.Post?) -> CGFloat {
        guard let post else { return 8 }
        return StatusPostLayoutMetrics.bottomPadding(
            showsActions: StatusPostLayoutMetrics.hasVisiblePostActions(
                actions: Array(post.actions),
                postActionStyle: postActionStyle,
                postActionLayout: postActionLayout,
                isDetail: statusKey == post.statusKey
            )
        )
    }

    @ViewBuilder
    private func replySection(
        _ state: StatusContextPresenterState,
        hasHeader: Bool,
        suppressMirroredHeaderError: Bool
    ) -> some View {
        let isMirroredHeaderError: Bool = {
            if !hasHeader, case .error = onEnum(of: state.current) { return true }
            return false
        }()
        Section {
            if suppressMirroredHeaderError && isMirroredHeaderError {
                EmptyView()
            } else {
                switch onEnum(of: state.listState) {
                case .empty where hasHeader && state.selectedFilterId != state.defaultFilterId:
                    Text("status_detail_filter_empty")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .multilineTextAlignment(.center)
                        .padding(16)
                        .frame(maxWidth: .infinity)
                case .empty where hasHeader && state.tabs.isEmpty:
                    EmptyView()
                default:
                    TimelinePagingContent(data: state.listState, detailStatusKey: statusKey)
                }
            }
        } header: {
            if hasHeader, state.tabs.count > 1 || !state.filters.isEmpty {
                controls(state)
            }
        }
    }

    private func controls(_ state: StatusContextPresenterState) -> some View {
        let style = FlareTabBarStyle(timelineDisplayMode: timelineDisplayMode)
        return HStack(spacing: 8) {
            if state.tabs.count > 1 {
                ScrollView(.horizontal) {
                    HStack(spacing: style == .pill ? FlarePillTabMetrics.spacing : 16) {
                        ForEach(state.tabs, id: \.id) { tab in
                            let selected = tab.id == state.selectedTabId
                            Button {
                                state.selectTab(id: tab.id)
                            } label: {
                                tabLabel(tab.title.text, selected: selected, style: style)
                            }
                            .buttonStyle(.plain)
                            .accessibilityAddTraits(selected ? .isSelected : [])
                        }
                    }
                    .padding(.horizontal, style == .pill ? FlarePillTabMetrics.edgeInset : 16)
                    .padding(.vertical, style == .pill ? FlarePillTabMetrics.rowVerticalPadding : 0)
                }
                .scrollIndicators(.hidden)
            } else {
                Spacer(minLength: 0)
            }

            if let selection = state.filters.first(where: { $0.id == state.selectedFilterId }) {
                Menu {
                    ForEach(state.filters, id: \.id) { option in
                        Button {
                            state.selectFilter(id: option.id)
                        } label: {
                            if option.id == selection.id {
                                Label(option.title.text, systemImage: "checkmark")
                            } else {
                                Text(verbatim: option.title.text)
                            }
                        }
                    }
                } label: {
                    Text(verbatim: selection.title.text)
                        .lineLimit(1)
                }
                .menuStyle(.borderlessButton)
                .accessibilityLabel(Text("status_detail_filter"))
                .accessibilityValue(Text(verbatim: selection.title.text))
                .padding(.trailing, 16)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .frame(minHeight: 40)
        .background(.bar)
        .overlay(alignment: .bottom) {
            if style.showsDivider {
                Divider()
            }
        }
    }

    @ViewBuilder
    private func tabLabel(_ title: String, selected: Bool, style: FlareTabBarStyle) -> some View {
        switch style {
        case .underline:
            Text(verbatim: title)
                .foregroundStyle(selected ? Color.primary : Color.secondary)
                .padding(.vertical, 12)
                .overlay(alignment: .bottom) {
                    if selected {
                        Capsule()
                            .fill(Color.accentColor)
                            .frame(height: 3)
                    }
                }
        case .pill:
            Text(verbatim: title)
                .foregroundStyle(selected ? Color.primary : Color.secondary)
                .flarePillTabLabel()
                .background {
                    if selected {
                        FlarePillTabIndicator()
                    }
                }
        }
    }

    private var detailBackground: Color {
        timelineDisplayMode == .plain
            ? .clear
            : Color(nsColor: .windowBackgroundColor)
    }
}

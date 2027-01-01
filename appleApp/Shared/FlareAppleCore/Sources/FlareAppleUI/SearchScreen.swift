import FlareAppleCore
@preconcurrency import KotlinSharedUI
import SwiftUI

public nonisolated enum SearchTabBarLayout {
    public static func shouldShowBar(tabCount: Int, filterCount: Int) -> Bool {
        tabCount > 1 || filterCount > 1
    }

    public static func shouldShowTabStrip(tabCount: Int) -> Bool {
        tabCount > 1
    }

    public static func shouldShowFilterPicker(filterCount: Int) -> Bool {
        filterCount > 1
    }
}

public struct SearchScreen: View {
    @Environment(\.openURL) private var openURL
    @Environment(\.timelineAppearance.aiConfig.agent) private var agentEnabled
    private let onAskAi: (String?) -> Void
    @StateObject private var searchPresenter: KotlinPresenter<SearchState>
    @StateObject private var searchSuggestionsPresenter: KotlinPresenter<SearchSuggestionsState>
    @State private var searchText: String
    @State private var committedSearchText: String
    @State private var isSearchPresented = false
    @State private var didRecordInitialQuery = false
    #if os(macOS)
    @State private var isMacAccountPopoverPresented = false
    #endif

    public init(
        accountType: AccountType,
        initialQuery: String,
        onAskAi: @escaping (String?) -> Void = { _ in }
    ) {
        self.onAskAi = onAskAi
        self._searchPresenter = .init(
            wrappedValue: .init(
                presenter: SearchPresenter(
                    accountType: accountType,
                    initialQuery: initialQuery,
                    initialTabId: nil,
                    initialFilterId: nil
                )
            )
        )
        self._searchSuggestionsPresenter = .init(
            wrappedValue: .init(
                presenter: SearchSuggestionsPresenter(initialAccountType: accountType)
            )
        )
        self._searchText = .init(initialValue: initialQuery)
        self._committedSearchText = .init(initialValue: initialQuery)
    }

    public var body: some View {
        #if os(iOS)
        content
            .askAiSearchOverlay(
                agentEnabled: agentEnabled,
                isSearchPresented: isSearchPresented
            ) {
                askAi()
            }
        #else
        content
        #endif
    }

    private var content: some View {
        SearchResultsView(
            state: searchPresenter.state,
            onSelectKeyword: commitSearch,
            onSelectUser: openSearchResultUser
        )
        .refreshable {
            try? await searchPresenter.state.refreshSuspend()
        }
        .background(Color.flareSystemGroupedBackground)
        .navigationTitle(Text("search", bundle: FlareAppleUILocalization.bundle))
        .toolbar {
            #if os(macOS)
            askAiToolbarItem
            #endif
            accountToolbarItem
        }
        .flareSearchable(text: $searchText, isPresented: $isSearchPresented)
        .flareSearchSuggestions {
            SearchHistorySuggestions(
                state: searchSuggestionsPresenter.state,
                onSelectKeyword: commitSearch,
                onDeleteKeyword: searchSuggestionsPresenter.state.deleteKeyword,
                onClearKeywords: searchSuggestionsPresenter.state.clearKeywords,
                onSelectProfile: openSuggestedProfile,
                onDeleteProfile: searchSuggestionsPresenter.state.deleteSearchedProfile,
                onClearProfiles: searchSuggestionsPresenter.state.clearSearchedProfiles
            )
        }
        .onSubmit(of: .search) {
            commitSearch(searchText)
        }
        .detectScrolling()
        .backportOnChange(of: searchText) { _ in
            if isSearchPresented {
                searchSuggestionsPresenter.state.updateDraftQuery(query: searchText)
            }
            if isSearchPresented && searchText.isEmpty {
                committedSearchText = ""
                searchPresenter.state.search(query: "")
            } else if !isSearchPresented && searchText.isEmpty && !committedSearchText.isEmpty {
                DispatchQueue.main.async {
                    searchText = committedSearchText
                }
            }
        }
        .backportOnChange(of: isSearchPresented) { _, presented in
            if presented {
                searchSuggestionsPresenter.state.updateDraftQuery(query: searchText)
            }
        }
        .backportOnChange(of: searchPresenter.state.selectedAccountType) { _, newAccountType in
            searchSuggestionsPresenter.state.updateAccountType(accountType: newAccountType)
        }
        .onAppear {
            searchSuggestionsPresenter.state.updateAccountType(accountType: searchPresenter.state.selectedAccountType)
            if isSearchPresented || searchText.isEmpty {
                searchSuggestionsPresenter.state.updateDraftQuery(query: searchText)
            }
            guard !didRecordInitialQuery else { return }
            didRecordInitialQuery = true
            let query = searchText.trimmingCharacters(in: .whitespacesAndNewlines)
            if !query.isEmpty {
                searchSuggestionsPresenter.state.recordKeyword(keyword: query)
            }
        }
    }

    private func commitSearch(_ rawQuery: String) {
        let query = rawQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !query.isEmpty else { return }

        isSearchPresented = false
        searchText = query
        committedSearchText = query
        searchSuggestionsPresenter.state.recordKeyword(keyword: query)
        searchPresenter.state.search(query: query)
    }

    private func openSuggestedProfile(_ profile: UiProfile) {
        searchSuggestionsPresenter.state.recordSearchedProfile(profile: profile)
        isSearchPresented = false
        profile.onClicked(ClickContext(launcher: AppleUriLauncher(openUrl: openURL)))
    }

    private func openSearchResultUser(_ profile: UiProfile) {
        searchPresenter.state.recordSelectedUserByKey(userKey: profile.key)
        profile.onClicked(ClickContext(launcher: AppleUriLauncher(openUrl: openURL)))
    }

    private func askAi() {
        let query = searchText.trimmingCharacters(in: .whitespacesAndNewlines)
        isSearchPresented = false
        onAskAi(query.isEmpty ? nil : query)
    }

    #if os(iOS)
    @ToolbarContentBuilder
    private var accountToolbarItem: some ToolbarContent {
        // iOS 15 的 ToolbarContentBuilder 没有 buildIf：条件搬进 ToolbarItem 内部
        ToolbarItem(placement: .primaryAction) {
            if case .success(let data) = onEnum(of: searchPresenter.state.accounts) {
                let accounts = data.data
                if accounts.count > 1 {
                    Menu {
                        ForEach(0..<accounts.count, id: \.self) { index in
                            let account = accounts[index] as! UiProfile
                            Toggle(isOn: Binding(get: {
                                searchPresenter.state.selectedAccount?.key == account.key
                            }, set: { value in
                                if value {
                                    searchPresenter.state.setAccount(profile: account)
                                }
                            })) {
                                Label {
                                    Text(account.handle.display)
                                } icon: {
                                    AvatarView(data: account.avatar)
                                }
                            }
                        }
                    } label: {
                        if let selectedAccount = searchPresenter.state.selectedAccount {
                            HStack {
                                AvatarView(data: selectedAccount.avatar)
                                    .frame(width: 24, height: 24)
                                Text(selectedAccount.handle.display)
                                Image(fontAwesome: .chevronDown)
                                    .font(.footnote)
                                    .flareSecondaryText()
                                    .scaledToFit()
                                    .frame(width: 8, height: 8)
                                    .padding(8)
                                    .background(
                                        Circle()
                                            .fill(Color.secondary.opacity(0.2))
                                    )
                                    .scaleEffect(0.66)
                            }
                        }
                    }
                }
            }
        }
    }
    #endif

    #if os(macOS)
    @ToolbarContentBuilder
    private var askAiToolbarItem: some ToolbarContent {
        if agentEnabled {
            ToolbarItem(placement: .primaryAction) {
                AskAiSearchToolbarButton(action: askAi)
            }
        }
    }

    @ToolbarContentBuilder
    private var accountToolbarItem: some ToolbarContent {
        if case .success(let data) = onEnum(of: searchPresenter.state.accounts) {
            let rawAccounts = data.data
            let accounts: [UiProfile] = (0..<rawAccounts.count).compactMap { index in
                rawAccounts[index] as? UiProfile
            }
            if !accounts.isEmpty, let toolbarAccount = searchPresenter.state.selectedAccount ?? accounts.first {
                ToolbarItem(placement: .primaryAction) {
                    Button {
                        isMacAccountPopoverPresented.toggle()
                    } label: {
                        AvatarView(
                            data: toolbarAccount.avatar
                        )
                        .frame(width: 26, height: 26)
                    }
                    .buttonStyle(.plain)
                    .help(toolbarAccount.handle.display)
                    .popover(isPresented: $isMacAccountPopoverPresented, arrowEdge: .top) {
                        MacSearchAccountPopover(
                            accounts: accounts,
                            selectedAccount: searchPresenter.state.selectedAccount,
                            onSelect: selectMacAccount
                        )
                    }
                }
            }
        }
    }

    private func selectMacAccount(_ account: UiProfile) {
        searchPresenter.state.setAccount(profile: account)
        isMacAccountPopoverPresented = false
    }
    #endif
}

struct SearchResultsView: View {
    let state: SearchState
    let onSelectKeyword: (String) -> Void
    let onSelectUser: (UiProfile) -> Void

    var body: some View {
        VStack(spacing: 0) {
            SearchTabBar(
                tabs: state.tabs,
                selectedTabId: state.selectedTabId,
                filters: state.selectedTabFilters,
                selectedFilterId: state.selectedFilterId,
                onSelectTab: state.selectTab,
                onSelectFilter: state.selectFilter
            )

            activeContent
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .overlay {
                    if state.isSearchUnavailable || state.isSelectedTabEmpty {
                        ListEmptyView(
                            state.isSearchUnavailable ? "search_unavailable_title" : "search_empty_title",
                            icon: .magnifyingGlass
                        )
                        .allowsHitTesting(false)
                    }
                }
        }
    }

    @ViewBuilder
    private var activeContent: some View {
        if state.isSearchUnavailable || state.isSelectedTabEmpty {
            ScrollView {
                Color.clear
                    .frame(maxWidth: .infinity, minHeight: 1)
            }
        } else {
            switch state.selectedTabKind {
            case .timeline:
                List {
                    TimelinePagingListContent(data: state.selectedTimeline)
                }
                .modifier(SearchResultsListStyle())
            case .gallery:
                ScrollView {
                    SearchGalleryGrid(data: state.selectedTimeline)
                        .padding(16)
                }
                .environment(\.isMultipleColumn, true)
            case .users:
                List {
                    PagingView(
                        data: state.selectedUsers,
                        id: { $0.key },
                        successContent: { user in
                            SearchResultProfileRow(user: user, showBio: true) {
                                onSelectUser(user)
                            }
                        },
                        loadingContent: {
                            UserLoadingView()
                                .padding(.vertical, 4)
                        },
                        errorContent: { error, retry in
                            ListErrorView(error: error, onRetry: retry)
                        },
                        emptyContent: {
                            EmptyView()
                        }
                    )
                }
                .modifier(SearchResultsListStyle())
            case .hashtags:
                List {
                    PagingView(
                        data: state.selectedHashtags,
                        id: { $0.hashtag },
                        successContent: { item in
                            SearchResultHashtagRow(item: item) {
                                onSelectKeyword(item.searchContent)
                            }
                        },
                        loadingContent: {
                            SearchResultHashtagLoadingRow()
                        },
                        errorContent: { error, retry in
                            ListErrorView(error: error, onRetry: retry)
                        },
                        emptyContent: {
                            EmptyView()
                        }
                    )
                }
                .modifier(SearchResultsListStyle())
            default:
                ScrollView {
                    Color.clear
                        .frame(maxWidth: .infinity, minHeight: 1)
                }
            }
        }
    }
}

private struct SearchTabBar: View {
    let tabs: [SearchTabDescriptor]
    let selectedTabId: String?
    let filters: [SearchTabFilterOption]
    let selectedFilterId: String?
    let onSelectTab: (String) -> Void
    let onSelectFilter: (String) -> Void

    var body: some View {
        if SearchTabBarLayout.shouldShowBar(tabCount: tabs.count, filterCount: filters.count) {
            VStack(spacing: 0) {
                HStack(spacing: 12) {
                    if SearchTabBarLayout.shouldShowTabStrip(tabCount: tabs.count) {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: FlarePillTabMetrics.spacing) {
                                ForEach(tabs, id: \.id) { tab in
                                    let isSelected = tab.id == selectedTabId
                                    Button {
                                        onSelectTab(tab.id)
                                    } label: {
                                        Text(tab.title.text)
                                            .font(.subheadline.weight(isSelected ? .semibold : .regular))
                                            .foregroundStyle(isSelected ? Color.primary : Color.secondary)
                                            .lineLimit(1)
                                            .flarePillTabLabel()
                                            .background {
                                                if isSelected {
                                                    FlarePillTabIndicator()
                                                }
                                            }
                                    }
                                    .buttonStyle(.plain)
                                    .accessibilityAddTraits(isSelected ? [.isSelected] : [])
                                }
                            }
                        }
                    }

                    Spacer(minLength: 0)

                    if SearchTabBarLayout.shouldShowFilterPicker(filterCount: filters.count) {
                        Picker(
                            FlareAppleUILocalization.string("status_detail_filter", fallback: "Sort and filter"),
                            selection: Binding(
                                get: { selectedFilterId ?? filters.first?.id ?? "" },
                                set: { onSelectFilter($0) }
                            )
                        ) {
                            ForEach(filters, id: \.id) { option in
                                Text(option.title.text)
                                    .tag(option.id)
                            }
                        }
                        .labelsHidden()
                        .pickerStyle(.menu)
                        .fixedSize()
                    }
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 8)

                Divider()
            }
            .background(Color.flareSystemGroupedBackground)
        }
    }
}

private struct SearchGalleryGrid: View {
    let data: PagingState<UiTimelineV2>
    private let columns = [
        GridItem(.adaptive(minimum: 220, maximum: 320), spacing: 12, alignment: .top),
    ]
    private let placeholderCount = GalleryPlaceholderMetrics.loadingCount

    var body: some View {
        switch onEnum(of: data) {
        case .empty:
            Color.clear
                .frame(maxWidth: .infinity, minHeight: 1)
        case .error(let error):
            ListErrorView(error: error.error) {
                _ = error.onRetry()
            }
            .frame(maxWidth: .infinity, alignment: .center)
            .padding(.vertical, 24)
        case .loading:
            LazyVGrid(columns: columns, spacing: 12) {
                ForEach(0..<placeholderCount, id: \.self) { index in
                    TimelineGalleryItemView(item: nil, placeholderVariant: index)
                }
            }
        case .success(let success):
            let rows = (0..<Int(success.itemCount)).map { index in
                let item = success.peek(index: Int32(index))
                return SearchGalleryRow(
                    id: item?.itemKey ?? "placeholder-\(index)",
                    index: index,
                    item: item
                )
            }
            VStack(spacing: 12) {
                LazyVGrid(columns: columns, spacing: 12) {
                    ForEach(rows) { row in
                        TimelineGalleryItemView(item: row.item, placeholderVariant: row.index)
                            .onAppear {
                                _ = success.get(index: Int32(row.index))
                            }
                    }
                }

                switch onEnum(of: success.appendState) {
                case .error(let error):
                    ListErrorView(error: error.error) {
                        success.retry()
                    }
                    .frame(maxWidth: .infinity, alignment: .center)
                case .loading:
                    ProgressView()
                        .padding(.vertical, 8)
                        .frame(maxWidth: .infinity, alignment: .center)
                case .notLoading:
                    EmptyView()
                }
            }
        }
    }
}

private struct SearchGalleryRow: Identifiable {
    let id: String
    let index: Int
    let item: UiTimelineV2?
}

struct SearchResultProfileRow: View {
    let user: UiProfile
    let showBio: Bool
    let onTap: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            UserCompatView(data: user)
            if showBio, let description = user.description_, !description.isEmpty {
                RichText(text: description)
                    .font(.callout)
                    .flareSecondaryText()
                    .lineLimit(2)
            }
        }
        .padding(.vertical, 4)
        .contentShape(Rectangle())
        .onTapGesture(perform: onTap)
    }
}

private struct SearchResultHashtagRow: View {
    let item: UiHashtag
    let onSelect: () -> Void

    var body: some View {
        Button(action: onSelect) {
            HStack(spacing: 10) {
                Image(systemName: "number")
                    .foregroundStyle(.secondary)
                    .frame(width: 18)
                VStack(alignment: .leading, spacing: 2) {
                    Text(item.hashtag)
                        .font(.body.weight(.medium))
                        .flarePrimaryText()
                        .lineLimit(1)
                    if let description = distinctHashtagDescription(item) {
                        Text(description)
                            .font(.caption)
                            .flareSecondaryText()
                            .lineLimit(2)
                    }
                }
                Spacer(minLength: 0)
            }
            .padding(.vertical, 4)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

private struct SearchResultHashtagLoadingRow: View {
    var body: some View {
        HStack(spacing: 10) {
            Image(systemName: "number")
                .foregroundStyle(.secondary)
                .frame(width: 18)
            Text("#loading", bundle: FlareAppleUILocalization.bundle)
                .lineLimit(1)
            Spacer(minLength: 0)
        }
        .padding(.vertical, 4)
        .redacted(reason: .placeholder)
    }
}

private struct SearchResultsListStyle: ViewModifier {
    func body(content: Content) -> some View {
        content
            .searchListRowSpacing(2)
            .flareTextBackground(.flareSystemBackground)
            .listStyle(.plain)
    }
}

private extension View {
    @ViewBuilder
    func searchListRowSpacing(_ spacing: CGFloat?) -> some View {
        #if os(iOS)
        if #available(iOS 16.0, *) {
            listRowSpacing(spacing)
        } else {
            self
        }
        #else
        self
        #endif
    }
}

#if os(macOS)
private struct MacSearchAccountPopover: View {
    let accounts: [UiProfile]
    let selectedAccount: UiProfile?
    let onSelect: (UiProfile) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            ForEach(0..<accounts.count, id: \.self) { index in
                let account = accounts[index]
                MacSearchAccountRow(
                    account: account,
                    isSelected: selectedAccount?.key == account.key,
                    action: {
                        onSelect(account)
                    }
                )
            }
        }
        .padding(8)
        .frame(width: 280)
    }
}

private struct MacSearchAccountRow: View {
    let account: UiProfile
    let isSelected: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 10) {
                Image(systemName: isSelected ? "largecircle.fill.circle" : "circle")
                    .foregroundStyle(isSelected ? Color.accentColor : Color.secondary)
                    .frame(width: 18)

                AvatarView(data: account.avatar)
                    .frame(width: 28, height: 28)

                Text(account.handle.display)
                    .lineLimit(1)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.horizontal, 8)
            .padding(.vertical, 6)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .flareTextBackground(isSelected ? nil : .flareSystemGroupedBackground)
        .background(
            isSelected ? Color.accentColor.opacity(0.12) : Color.clear,
            in: RoundedRectangle(cornerRadius: 6, style: .continuous)
        )
    }
}
#endif

public struct AskAiSearchOverlayModifier: ViewModifier {
    private let agentEnabled: Bool
    private let isSearchPresented: Bool
    private let bottomInset: CGFloat
    private let action: () -> Void

    public init(
        agentEnabled: Bool,
        isSearchPresented: Bool,
        bottomInset: CGFloat,
        action: @escaping () -> Void
    ) {
        self.agentEnabled = agentEnabled
        self.isSearchPresented = isSearchPresented
        self.bottomInset = bottomInset
        self.action = action
    }

    private var isVisible: Bool {
        agentEnabled && isSearchPresented
    }

    public func body(content: Content) -> some View {
        content
            .overlay(alignment: .bottom) {
                if isVisible {
                    AskAiSearchAccessory(action: action)
                        .padding(.bottom, bottomInset)
                        .transition(.move(edge: .bottom).combined(with: .opacity))
                        .zIndex(1)
                }
            }
            .animation(.easeInOut(duration: 0.2), value: isVisible)
    }
}

public extension View {
    func askAiSearchOverlay(
        agentEnabled: Bool,
        isSearchPresented: Bool,
        bottomInset: CGFloat = 16,
        action: @escaping () -> Void
    ) -> some View {
        modifier(
            AskAiSearchOverlayModifier(
                agentEnabled: agentEnabled,
                isSearchPresented: isSearchPresented,
                bottomInset: bottomInset,
                action: action
            )
        )
    }
}

public struct AskAiSearchAccessory: View {
    private let action: () -> Void

    public init(action: @escaping () -> Void) {
        self.action = action
    }

    public var body: some View {
        HStack {
            Button(action: action) {
                Label {
                    Text("ask_ai", bundle: FlareAppleUILocalization.bundle)
                } icon: {
                    Image(fontAwesome: .robot)
                }
                .frame(maxWidth: .infinity)
            }
            .buttonStyle(.borderedProminent)
            .controlSize(.large)
        }
        .padding(.horizontal)
    }
}

public struct AskAiSearchToolbarButton: View {
    private let action: () -> Void

    public init(action: @escaping () -> Void) {
        self.action = action
    }

    public var body: some View {
        Button(action: action) {
            Label {
                Text("ask_ai", bundle: FlareAppleUILocalization.bundle)
            } icon: {
                Image(fontAwesome: .robot)
            }
        }
        .buttonStyle(.borderedProminent)
        .help(String(localized: "ask_ai", bundle: FlareAppleUILocalization.bundle))
        .accessibilityLabel(Text("ask_ai", bundle: FlareAppleUILocalization.bundle))
    }
}

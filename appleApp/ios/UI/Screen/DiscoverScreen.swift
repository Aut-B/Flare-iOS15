import FlareAppleCore
import FlareAppleUI
@preconcurrency import KotlinSharedUI
import SwiftUI
import UIKit

struct DiscoverScreen: View {
    @Environment(\.openURL) private var openURL
    @Environment(\.self) private var environment
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Environment(\.tabBarNotificationCenter) private var tabBarNotificationCenter
    @Environment(\.timelineAppearance.aiConfig.agent) private var agentEnabled
    @Environment(\.timelineAppearance.timelineDisplayMode) private var timelineDisplayMode

    @State private var presenter = KotlinPresenter(presenter: DiscoverPresenter())
    @State private var searchPresenter = KotlinPresenter(
        presenter: SearchPresenter(
            accountType: AccountType.Guest.shared,
            initialQuery: "",
            initialTabId: nil,
            initialFilterId: nil
        )
    )
    @State private var searchSuggestionsPresenter = KotlinPresenter(
        presenter: SearchSuggestionsPresenter(initialAccountType: AccountType.Guest.shared)
    )
    @State private var phaseMachine = DiscoverSearchPhaseMachine()
    @State private var searchBarText = ""
    @State private var isSearchPresented = false
    @State private var isUserEditingSearchField = false
    @State private var pendingClearTask: Task<Void, Never>?
    @State private var initializedSearchAccountId: String?
    @State private var usersAccessoryView = TimelineHostedAccessoryView()
    @State private var hashtagsAccessoryView = TimelineHostedAccessoryView()
    @State private var postsHeaderAccessoryView = TimelineHostedAccessoryView()
    @State private var isAtTop = true
    @State private var isTabRefreshInFlight = false

    private let onAskAi: (String?) -> Void

    init(onAskAi: @escaping (String?) -> Void = { _ in }) {
        self.onAskAi = onAskAi
    }

    private var presenterAccountIdentity: String {
        searchAccountIdentity(presenter.state.selectedAccountType)
    }

    private var isDiscoverRefreshing: Bool {
        if case .success(let state) = onEnum(of: presenter.state.status), state.isRefreshing {
            return true
        }
        if case .success(let state) = onEnum(of: presenter.state.users), state.isRefreshing {
            return true
        }
        if case .success(let state) = onEnum(of: presenter.state.hashtags), state.isRefreshing {
            return true
        }
        return false
    }

    private var searchBarPlacement: SearchFieldPlacement {
        horizontalSizeClass == .regular
            ? .automatic
            : .navigationBarDrawer(displayMode: .always)
    }

    var body: some View {
        phaseContent
            .navigationTitle(Text("discover_title", bundle: FlareAppleUILocalization.bundle))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                searchFilterToolbarItem
                accountToolbarItem
            }
            .searchable(
                text: $searchBarText,
                isPresented: $isSearchPresented,
                placement: searchBarPlacement
            )
            .modifier(AvoidHidingToolbarDuringSearchModifier())
            .searchSuggestions {
                if phaseMachine.phase == .suggestions {
                    IOSSearchSuggestionContent(
                        state: searchSuggestionsPresenter.state,
                        agentEnabled: agentEnabled,
                        onSubmitQuery: commitSearch,
                        onSelectProfile: openSuggestedProfile,
                        onAskAi: askAi
                    )
                }
            }
            .onSubmit(of: .search) {
                commitSearch(searchBarText)
            }
            .onChange(of: searchBarText) { _, newValue in
                pendingClearTask?.cancel()
                pendingClearTask = nil
                guard isSearchPresented else { return }
                if newValue.isEmpty && phaseMachine.isShowingResults {
                    if SearchKeyboardDismissal.isDismissing {
                        if case .restoreCommittedQuery(let query) = phaseMachine.applySearchTextChange("", isSettlingCommit: true) {
                            restoreCommittedSearchBarTextIfStillPresented(query)
                        }
                        return
                    }
                    if isUserEditingSearchField {
                        clearResultsToSuggestions()
                        return
                    }
                    pendingClearTask = Task { @MainActor in
                        await Task.yield()
                        guard !Task.isCancelled,
                              isSearchPresented,
                              searchBarText.isEmpty,
                              phaseMachine.isShowingResults,
                              !SearchKeyboardDismissal.isDismissing else { return }
                        clearResultsToSuggestions()
                    }
                    return
                }
                if case .beganEditing(let draft) = phaseMachine.applySearchTextChange(
                    newValue,
                    isSettlingCommit: SearchKeyboardDismissal.isDismissing
                ) {
                    SearchKeyboardDismissal.cancel()
                    searchSuggestionsPresenter.state.updateDraftQuery(query: draft)
                }
            }
            .onChange(of: isSearchPresented) { _, presented in
                if presented {
                    if !phaseMachine.isShowingResults {
                        SearchKeyboardDismissal.cancel()
                        phaseMachine.beginEditing()
                        searchSuggestionsPresenter.state.updateDraftQuery(query: searchBarText)
                    }
                } else {
                    cancelSearch()
                }
            }
            .onReceive(NotificationCenter.default.publisher(for: UITextField.textDidBeginEditingNotification)) { notification in
                guard isSearchPresented,
                      notification.object is UISearchTextField,
                      !SearchKeyboardDismissal.isDismissing else { return }
                isUserEditingSearchField = true
            }
            .onReceive(NotificationCenter.default.publisher(for: UITextField.textDidEndEditingNotification)) { notification in
                guard notification.object is UISearchTextField else { return }
                isUserEditingSearchField = false
            }
            .onChange(of: presenterAccountIdentity, initial: true) { _, _ in
                syncSearchAccount()
            }
            .onChange(of: presenter.state.isAccountReady) { _, ready in
                if ready {
                    syncSearchAccount()
                }
            }
            .onReceive((tabBarNotificationCenter ?? .default).publisher(for: .tabDoubleTapped)) { notification in
                guard notification.object as? String == HomeTabsPresenterStateHomeTabs.discover.name.lowercased(),
                      phaseMachine.phase == .discover,
                      isAtTop,
                      !isTabRefreshInFlight,
                      !isDiscoverRefreshing else { return }
                isTabRefreshInFlight = true
                UIImpactFeedbackGenerator(style: .medium).impactOccurred()
                Task {
                    defer { isTabRefreshInFlight = false }
                    try? await presenter.state.refreshSuspend()
                }
            }
            .detectScrolling()
            .onAppear {
                if phaseMachine.phase == .suggestions || phaseMachine.searchText.isEmpty {
                    searchSuggestionsPresenter.state.updateDraftQuery(query: phaseMachine.searchText)
                }
            }
            .onDisappear {
                pendingClearTask?.cancel()
                pendingClearTask = nil
                isUserEditingSearchField = false
                SearchKeyboardDismissal.cancel()
            }
    }

    @ViewBuilder
    private var phaseContent: some View {
        ZStack {
            discoverContent
                .opacity(phaseMachine.isShowingResults ? 0 : 1)
                .allowsHitTesting(!phaseMachine.isShowingResults)
                .accessibilityHidden(phaseMachine.isShowingResults)
            if phaseMachine.isShowingResults {
                IOSSearchResultsView(
                    state: searchPresenter.state,
                    onSelectHashtag: commitSearch,
                    onSelectUser: openSearchResultUser,
                    onRefresh: {
                        try? await searchPresenter.state.refreshSuspend()
                    }
                )
            }
        }
    }

    private var discoverContent: some View {
        let state = presenter.state
        return GeometryReader { proxy in
            let columnCount = TimelineColumnPolicy.adaptive.columnCount(for: proxy.size.width)
            let accessories = discoverAccessories(for: state, isMultipleColumn: columnCount > 1)
            UITimelineCollectionView(
                data: state.status.isEmpty ? nil : state.status,
                detailStatusKey: nil,
                columnCount: columnCount,
                accessoryItems: accessories,
                contentKey: "discover:\(presenterAccountIdentity)",
                onIsAtTopChanged: { isAtTop = $0 }
            )
            .ignoresSafeArea(edges: .vertical)
        }
        .modifier(TimelineListBackground(columnPolicy: .adaptive))
        .overlay {
            if state.hasNoRecommendations {
                ListEmptyView("discover_empty_title", icon: .globe)
                    .allowsHitTesting(false)
            }
        }
        .refreshable {
            try? await presenter.state.refreshSuspend()
        }
    }

    private func discoverAccessories(
        for state: DiscoverState,
        isMultipleColumn: Bool
    ) -> [UITimelineCollectionViewAccessoryItem] {
        var items: [UITimelineCollectionViewAccessoryItem] = []
        let isPlainStyle = !isMultipleColumn && timelineDisplayMode == .plain
        let envKey: [AnyHashable] = [
            presenterAccountIdentity,
            timelineDisplayMode,
            isPlainStyle,
            environment.colorScheme,
            environment.colorSchemeContrast,
            environment.dynamicTypeSize,
            environment.locale,
            environment.layoutDirection,
        ]

        if !state.users.isEmpty {
            let usersKey = envKey + [
                pagingStateSignature(state.users, itemKey: { "\($0.key.host):\($0.key.id)" }),
            ]
            usersAccessoryView.update(
                AnyView(
                    DiscoverUserCarouselView(titleKey: "discover_users", state: state.users)
                        .environment(\.self, environment)
                        .environment(\.searchUsesPlainStyle, isPlainStyle)
                ),
                key: usersKey
            )
            items.append(UITimelineCollectionViewAccessoryItem(id: "discover_users", view: usersAccessoryView))
        }

        if !state.hashtags.isEmpty {
            let hashtagsKey = envKey + [
                state.canSearch,
                pagingStateSignature(state.hashtags, itemKey: { $0.hashtag }),
            ]
            hashtagsAccessoryView.update(
                AnyView(
                    DiscoverHashtagFlowView(
                        state: state.hashtags,
                        canSearch: state.canSearch,
                        onSelect: commitHashtag
                    )
                    .environment(\.self, environment)
                    .environment(\.searchUsesPlainStyle, isPlainStyle)
                ),
                key: hashtagsKey
            )
            items.append(UITimelineCollectionViewAccessoryItem(id: "discover_hashtags", view: hashtagsAccessoryView))
        }

        if !state.status.isEmpty {
            postsHeaderAccessoryView.update(
                AnyView(
                    VStack(alignment: .leading, spacing: 0) {
                        Text("discover_status", bundle: FlareAppleUILocalization.bundle)
                            .font(.subheadline.weight(.semibold))
                            .flareSecondaryText()
                            .padding(.horizontal, 16)
                            .padding(.top, 10)
                            .padding(.bottom, isPlainStyle ? 8 : 4)
                            .frame(maxWidth: .infinity, alignment: .leading)
                        if isPlainStyle {
                            Divider()
                        }
                    }
                    .environment(\.self, environment)
                ),
                key: envKey
            )
            items.append(UITimelineCollectionViewAccessoryItem(id: "discover_status_header", view: postsHeaderAccessoryView))
        }

        return items
    }

    @ToolbarContentBuilder
    private var searchFilterToolbarItem: some ToolbarContent {
        if phaseMachine.isShowingResults,
           SearchTabBarLayout.shouldShowFilterPicker(filterCount: searchPresenter.state.selectedTabFilters.count),
           let selectedFilter = searchPresenter.state.selectedTabFilters.first(where: {
               $0.id == searchPresenter.state.selectedFilterId
           }) ?? searchPresenter.state.selectedTabFilters.first {
            ToolbarItem(placement: .primaryAction) {
                SearchFilterToolbarMenu(
                    filters: searchPresenter.state.selectedTabFilters,
                    selectedFilter: selectedFilter,
                    onSelectFilter: searchPresenter.state.selectFilter
                )
            }
        }
    }

    @ToolbarContentBuilder
    private var accountToolbarItem: some ToolbarContent {
        if case .success(let data) = onEnum(of: presenter.state.accounts) {
            let accounts = data.data
            if presenter.state.canSwitchAccount {
                ToolbarItem(placement: .primaryAction) {
                    Menu {
                        ForEach(0..<accounts.count, id: \.self) { index in
                            let account = accounts[index] as! UiProfile
                            Toggle(isOn: Binding(get: {
                                presenter.state.selectedAccountKey == account.key
                            }, set: { value in
                                if value {
                                    presenter.state.setAccount(profile: account)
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
                        if let selectedAccount = presenter.state.selectedAccount {
                            HStack(spacing: 8) {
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
                        } else {
                            Label {
                                Text("discover_title", bundle: FlareAppleUILocalization.bundle)
                            } icon: {
                                Image(systemName: "person.crop.circle")
                            }
                        }
                    }
                }
            }
        }
    }

    private func syncSearchAccount() {
        guard presenter.state.isAccountReady else { return }
        let accountType = presenter.state.selectedAccountType
        let accountId = searchAccountIdentity(accountType)
        searchSuggestionsPresenter.state.updateAccountType(accountType: accountType)
        guard initializedSearchAccountId != accountId else { return }
        let preservedTabId = initializedSearchAccountId != nil ? searchPresenter.state.selectedTabId : nil
        initializedSearchAccountId = accountId
        searchPresenter = KotlinPresenter(
            presenter: SearchPresenter(
                accountType: accountType,
                initialQuery: phaseMachine.committedQuery,
                initialTabId: preservedTabId,
                initialFilterId: nil
            )
        )
    }

    private func commitSearch(_ rawQuery: String) {
        guard phaseMachine.commitSearch(rawQuery) else { return }
        finishCommitSearch()
    }

    private func commitHashtag(_ rawHashtag: String) {
        guard phaseMachine.selectHashtag(rawHashtag) else { return }
        finishCommitSearch()
    }

    private func finishCommitSearch() {
        pendingClearTask?.cancel()
        pendingClearTask = nil
        isUserEditingSearchField = false
        let query = phaseMachine.committedQuery
        searchSuggestionsPresenter.state.recordKeyword(keyword: query)
        presenter.state.setSearchActive(active: true)
        if presenter.state.isAccountReady {
            searchPresenter.state.search(query: query)
        }
        let wasPresented = isSearchPresented
        SearchKeyboardDismissal.dismiss(deferForPresentation: !wasPresented)
        searchBarText = query
        if !wasPresented {
            isSearchPresented = true
        }
    }

    private func clearResultsToSuggestions() {
        SearchKeyboardDismissal.cancel()
        _ = phaseMachine.applySearchTextChange("", isSettlingCommit: false)
        presenter.state.setSearchActive(active: false)
        if presenter.state.isAccountReady {
            searchPresenter.state.search(query: "")
        }
        searchSuggestionsPresenter.state.updateDraftQuery(query: "")
    }

    private func restoreCommittedSearchBarTextIfStillPresented(_ query: String) {
        pendingClearTask?.cancel()
        pendingClearTask = Task { @MainActor in
            await Task.yield()
            guard !Task.isCancelled,
                  isSearchPresented,
                  phaseMachine.isShowingResults,
                  phaseMachine.committedQuery == query,
                  searchBarText.isEmpty else { return }
            searchBarText = query
        }
    }

    private func cancelSearch() {
        pendingClearTask?.cancel()
        pendingClearTask = nil
        isUserEditingSearchField = false
        SearchKeyboardDismissal.cancel()
        phaseMachine.cancelSearch()
        if !searchBarText.isEmpty {
            searchBarText = ""
        }
        searchSuggestionsPresenter.state.updateDraftQuery(query: "")
        presenter.state.setSearchActive(active: false)
        if presenter.state.isAccountReady {
            searchPresenter.state.search(query: "")
        }
    }

    private func openSuggestedProfile(_ profile: UiProfile) {
        searchSuggestionsPresenter.state.recordSearchedProfile(profile: profile)
        SearchKeyboardDismissal.dismiss()
        profile.onClicked(ClickContext(launcher: AppleUriLauncher(openUrl: openURL)))
    }

    private func openSearchResultUser(_ profile: UiProfile) {
        searchPresenter.state.recordSelectedUserByKey(userKey: profile.key)
    }

    private func askAi(_ query: String?) {
        let trimmed = query?.trimmingCharacters(in: .whitespacesAndNewlines)
        SearchKeyboardDismissal.dismiss()
        onAskAi(trimmed?.isEmpty == false ? trimmed : nil)
    }
}

struct AvoidHidingToolbarDuringSearchModifier: ViewModifier {
    func body(content: Content) -> some View {
        if #available(iOS 17.1, *) {
            content.searchPresentationToolbarBehavior(.avoidHidingContent)
        } else {
            content
        }
    }
}

struct SearchFilterToolbarMenu: View {
    let filters: [SearchTabFilterOption]
    let selectedFilter: SearchTabFilterOption
    let onSelectFilter: (String) -> Void

    var body: some View {
        Menu {
            ForEach(filters, id: \.id) { option in
                Button {
                    onSelectFilter(option.id)
                } label: {
                    if option.id == selectedFilter.id {
                        Label(option.title.text, systemImage: "checkmark")
                    } else {
                        Text(option.title.text)
                    }
                }
            }
        } label: {
            Label {
                Text(selectedFilter.title.text)
            } icon: {
                Image(systemName: "line.3.horizontal.decrease.circle")
            }
        }
        .accessibilityLabel(Text("status_detail_filter", bundle: FlareAppleUILocalization.bundle))
        .accessibilityValue(Text(selectedFilter.title.text))
    }
}

@MainActor
enum SearchKeyboardDismissal {
    private static var pendingTask: Task<Void, Never>?
    private static var generation: UInt64 = 0

    static var isDismissing: Bool {
        pendingTask != nil
    }

    static func dismiss(deferForPresentation: Bool = false) {
        pendingTask?.cancel()
        generation &+= 1
        let currentGeneration = generation
        resignFirstResponder()
        pendingTask = Task { @MainActor in
            defer {
                if generation == currentGeneration {
                    pendingTask = nil
                }
            }
            await Task.yield()
            guard !Task.isCancelled else { return }
            resignFirstResponder()
            guard deferForPresentation else { return }
            do {
                try await Task.sleep(for: .milliseconds(150))
                guard !Task.isCancelled else { return }
                resignFirstResponder()
                try await Task.sleep(for: .milliseconds(250))
                guard !Task.isCancelled else { return }
                resignFirstResponder()
            } catch {
                return
            }
        }
    }

    static func cancel() {
        generation &+= 1
        pendingTask?.cancel()
        pendingTask = nil
    }

    private static func resignFirstResponder() {
        UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
    }
}

func searchAccountIdentity(_ accountType: AccountType) -> String {
    switch onEnum(of: accountType) {
    case .guest:
        "guest"
    case .guestHost(let guestHost):
        "guest_host:\(guestHost.host)"
    case .guestPlugin(let guestPlugin):
        "guest_plugin:\(guestPlugin.platformId):\(guestPlugin.host)"
    case .specific(let specific):
        "specific:\(specific.accountKey.host):\(specific.accountKey.id)"
    }
}

private func pagingStateSignature<Item: AnyObject>(
    _ state: PagingState<Item>,
    itemKey: (Item) -> String
) -> String {
    switch onEnum(of: state) {
    case .empty:
        return "empty"
    case .loading:
        return "loading"
    case .error(let error):
        return "error:\(error.error.hash):\(error.error.message ?? "")"
    case .success(let success):
        let count = Int(success.itemCount)
        let sampleCount = min(count, 60)
        var loadedCount = 0
        var firstKey = "none"
        var lastKey = "none"
        for index in 0..<sampleCount {
            if let item = success.peek(index: Int32(index)) {
                let key = itemKey(item)
                if loadedCount == 0 {
                    firstKey = key
                }
                lastKey = key
                loadedCount += 1
            }
        }
        let appendKey: String
        switch onEnum(of: success.appendState) {
        case .notLoading:
            appendKey = "idle"
        case .loading:
            appendKey = "loading"
        case .error(let error):
            appendKey = "error:\(error.error.hash)"
        }
        return "success:\(count):\(loadedCount):\(success.isRefreshing):\(firstKey):\(lastKey):\(appendKey)"
    }
}

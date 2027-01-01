import FlareAppleCore
import FlareAppleUI
@preconcurrency import KotlinSharedUI
import SwiftUI
import UIKit

struct SearchScreen: View {
    @Environment(\.openURL) private var openURL
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass
    @Environment(\.timelineAppearance.aiConfig.agent) private var agentEnabled

    private let onAskAi: (String?) -> Void
    @State private var searchPresenter: KotlinPresenter<SearchState>
    @State private var searchSuggestionsPresenter: KotlinPresenter<SearchSuggestionsState>
    @State private var phaseMachine: DiscoverSearchPhaseMachine
    @State private var searchBarText: String
    @State private var isSearchPresented: Bool
    @State private var isUserEditingSearchField = false
    @State private var pendingClearTask: Task<Void, Never>?
    @State private var didRecordInitialQuery = false

    init(
        accountType: AccountType,
        initialQuery: String,
        onAskAi: @escaping (String?) -> Void = { _ in }
    ) {
        let machine = DiscoverSearchPhaseMachine(
            initialQuery: initialQuery,
            startsInSuggestionsWhenEmpty: true
        )
        self.onAskAi = onAskAi
        self._phaseMachine = .init(initialValue: machine)
        self._searchBarText = .init(initialValue: machine.searchText)
        self._isSearchPresented = .init(initialValue: true)
        self._searchPresenter = .init(
            wrappedValue: .init(
                presenter: SearchPresenter(
                    accountType: accountType,
                    initialQuery: machine.committedQuery,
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
    }

    private var searchAccountId: String {
        searchAccountIdentity(searchPresenter.state.selectedAccountType)
    }

    private var searchBarPlacement: SearchFieldPlacement {
        horizontalSizeClass == .regular
            ? .automatic
            : .navigationBarDrawer(displayMode: .always)
    }

    var body: some View {
        phaseContent
            .navigationTitle(Text("search", bundle: FlareAppleUILocalization.bundle))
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
                    pendingClearTask?.cancel()
                    pendingClearTask = nil
                    isUserEditingSearchField = false
                    SearchKeyboardDismissal.cancel()
                    phaseMachine.clearSearch()
                    if !searchBarText.isEmpty {
                        searchBarText = ""
                    }
                    searchSuggestionsPresenter.state.updateDraftQuery(query: "")
                    searchPresenter.state.search(query: "")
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
            .onChange(of: searchAccountId) { _, _ in
                searchSuggestionsPresenter.state.updateAccountType(
                    accountType: searchPresenter.state.selectedAccountType
                )
            }
            .detectScrolling()
            .onAppear {
                searchSuggestionsPresenter.state.updateAccountType(
                    accountType: searchPresenter.state.selectedAccountType
                )
                if phaseMachine.phase == .suggestions || phaseMachine.searchText.isEmpty {
                    searchSuggestionsPresenter.state.updateDraftQuery(query: phaseMachine.searchText)
                }
                if !didRecordInitialQuery {
                    didRecordInitialQuery = true
                    if !phaseMachine.committedQuery.isEmpty {
                        searchSuggestionsPresenter.state.recordKeyword(keyword: phaseMachine.committedQuery)
                        SearchKeyboardDismissal.dismiss(deferForPresentation: true)
                    }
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
            ListEmptyView("search", icon: .magnifyingGlass)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .modifier(TimelineListBackground(columnPolicy: .adaptive))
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
        if case .success(let data) = onEnum(of: searchPresenter.state.accounts) {
            let accounts = data.data
            if accounts.count > 1 {
                ToolbarItem(placement: .primaryAction) {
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

    private func commitSearch(_ rawQuery: String) {
        guard phaseMachine.commitSearch(rawQuery) else { return }
        pendingClearTask?.cancel()
        pendingClearTask = nil
        isUserEditingSearchField = false
        let query = phaseMachine.committedQuery
        searchSuggestionsPresenter.state.recordKeyword(keyword: query)
        searchPresenter.state.search(query: query)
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
        searchPresenter.state.search(query: "")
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

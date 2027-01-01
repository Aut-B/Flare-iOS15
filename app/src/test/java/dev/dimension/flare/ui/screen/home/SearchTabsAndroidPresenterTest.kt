package dev.dimension.flare.ui.screen.home

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.SearchBarValue
import dev.dimension.flare.common.PagingState
import dev.dimension.flare.data.datasource.microblog.SearchTabFilterOption
import dev.dimension.flare.data.datasource.microblog.SearchTabKind
import dev.dimension.flare.data.model.TimelineDisplayMode
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.component.createSearchBarState
import dev.dimension.flare.ui.component.formatHashtagSubtitle
import dev.dimension.flare.ui.component.resolveQueryAfterSearchBarCollapse
import dev.dimension.flare.ui.component.resolveSelectedSearchFilter
import dev.dimension.flare.ui.component.shouldShowClearSearchButton
import dev.dimension.flare.ui.component.shouldShowRecentSuggestions
import dev.dimension.flare.ui.component.shouldShowSearchAccountChipsInTopBar
import dev.dimension.flare.ui.component.shouldShowSearchFilterMenu
import dev.dimension.flare.ui.component.shouldShowSearchTabBar
import dev.dimension.flare.ui.component.shouldShowSearchTabStrip
import dev.dimension.flare.ui.component.shouldSyncCollapsedSearchQuery
import dev.dimension.flare.ui.component.shouldUseDockedSearchBar
import dev.dimension.flare.ui.component.shouldUseSurfaceForSearchTabBar
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.UiHandle
import dev.dimension.flare.ui.model.UiHashtag
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiSearchHistory
import dev.dimension.flare.ui.model.UiState
import dev.dimension.flare.ui.model.UiText
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.presenter.home.DiscoverState
import dev.dimension.flare.ui.presenter.home.SearchState
import dev.dimension.flare.ui.presenter.home.SearchSuggestionsState
import dev.dimension.flare.ui.presenter.home.SearchTabDescriptor
import dev.dimension.flare.ui.render.toUiPlainText
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchTabsAndroidPresenterTest {
    @Test
    fun searchBarStateDelegatesSuggestionActionsAndUpdatesQuery() {
        val suggestions = FakeSearchSuggestionsState()
        val queryTextState = TextFieldState(initialText = "initial")
        val searchBarState = createSearchBarState(suggestions, queryTextState)
        val profile = sampleProfile("alice", "example.com")
        val accountType = AccountType.Specific(MicroBlogKey("me", "example.com"))

        searchBarState.updateDraftQuery("kot")
        searchBarState.updateAccountType(accountType)
        searchBarState.recordKeyword("kotlin")
        searchBarState.deleteKeyword("old")
        searchBarState.clearKeywords()
        searchBarState.recordSearchedProfile(profile)
        searchBarState.recordSearchedProfileByKey(profile.key)
        searchBarState.deleteSearchedProfile(profile.key)
        searchBarState.clearSearchedProfiles()
        searchBarState.setQuery("compose")

        assertEquals(listOf("kot"), suggestions.draftQueries)
        assertEquals(listOf(accountType), suggestions.accountTypes)
        assertEquals(listOf("kotlin"), suggestions.recordedKeywords)
        assertEquals(listOf("old"), suggestions.deletedKeywords)
        assertEquals(1, suggestions.clearKeywordsCalls)
        assertEquals(listOf(profile), suggestions.recordedProfiles)
        assertEquals(listOf(profile.key), suggestions.recordedProfileKeys)
        assertEquals(listOf(profile.key), suggestions.deletedProfileKeys)
        assertEquals(1, suggestions.clearProfilesCalls)
        assertEquals("compose", queryTextState.text.toString())

        searchBarState.setQuery("compose")
        assertEquals("compose", queryTextState.text.toString())
    }

    @Test
    fun searchTabBarVisibilityFollowsMultiTabAndMultiFilterRule() {
        assertFalse(shouldShowSearchTabBar(tabCount = 0, filterCount = 0))
        assertFalse(shouldShowSearchTabBar(tabCount = 1, filterCount = 0))
        assertFalse(shouldShowSearchTabBar(tabCount = 1, filterCount = 1))
        assertFalse(shouldShowSearchTabStrip(tabCount = 1))
        assertFalse(shouldShowSearchFilterMenu(filterCount = 1))

        assertTrue(shouldShowSearchTabBar(tabCount = 1, filterCount = 2))
        assertFalse(shouldShowSearchTabStrip(tabCount = 1))
        assertTrue(shouldShowSearchFilterMenu(filterCount = 2))

        assertTrue(shouldShowSearchTabBar(tabCount = 2, filterCount = 1))
        assertTrue(shouldShowSearchTabStrip(tabCount = 2))
        assertFalse(shouldShowSearchFilterMenu(filterCount = 1))

        assertTrue(shouldShowSearchTabBar(tabCount = 2, filterCount = 2))
        assertTrue(shouldShowSearchTabStrip(tabCount = 2))
        assertTrue(shouldShowSearchFilterMenu(filterCount = 2))
    }

    @Test
    fun resolveSelectedSearchFilterMatchesIdOrFallsBackToFirst() {
        val newest = SearchTabFilterOption(id = "date_desc", title = UiText.Raw("Newest"))
        val popular = SearchTabFilterOption(id = "popular", title = UiText.Raw("Popular"))
        val filters = listOf(newest, popular)

        assertEquals(popular, resolveSelectedSearchFilter(filters, "popular"))
        assertEquals(newest, resolveSelectedSearchFilter(filters, "missing"))
        assertEquals(newest, resolveSelectedSearchFilter(filters, null))
        assertNull(resolveSelectedSearchFilter(emptyList(), "popular"))
    }

    @Test
    fun formatHashtagSubtitleHidesBlankAndDuplicateDescriptions() {
        assertNull(formatHashtagSubtitle(UiHashtag("#art", null, "art")))
        assertNull(formatHashtagSubtitle(UiHashtag("#art", "   ", "art")))
        assertNull(formatHashtagSubtitle(UiHashtag("#art", "#art", "art")))
        assertNull(formatHashtagSubtitle(UiHashtag("#art", "  #ART  ", "art")))
        assertNull(formatHashtagSubtitle(UiHashtag("#art", "Art", "#art")))
        assertEquals("艺术", formatHashtagSubtitle(UiHashtag("#art", " 艺术 ", "art")))
    }

    @Test
    fun discoverScreenStateTracksSelectedTabKindRefreshingAndTabActions() {
        val discover = FakeDiscoverState()
        val suggestions = FakeSearchSuggestionsState()
        val queryTextState = TextFieldState()
        val searchBar = createSearchBarState(suggestions, queryTextState)
        val search =
            FakeSearchState(
                searching = true,
                selectedTabKind = SearchTabKind.Gallery,
                isRefreshing = true,
            )
        val screenState =
            createDiscoverScreenState(
                discoverState = discover,
                searchBarState = searchBar,
                searchState = search,
                scope = CoroutineScope(SupervisorJob()),
            )

        assertEquals(SearchTabKind.Gallery, screenState.selectedTabKind)
        assertTrue(screenState.refreshing)

        screenState.selectTab("users")
        screenState.selectFilter("popular")
        screenState.commitSearch("  cats  ")

        assertEquals(listOf("users"), search.selectedTabs)
        assertEquals(listOf("popular"), search.selectedFilters)
        assertEquals("cats", queryTextState.text.toString())
        assertEquals(listOf("cats"), suggestions.recordedKeywords)
        assertEquals(listOf("cats"), search.queries)

        screenState.clearSearch()
        assertEquals("", queryTextState.text.toString())
        assertEquals("", search.queries.last())

        val browsingState =
            createDiscoverScreenState(
                discoverState = discover,
                searchBarState = searchBar,
                searchState = FakeSearchState(searching = false, isRefreshing = true),
                scope = CoroutineScope(SupervisorJob()),
            )
        assertFalse(browsingState.refreshing)
    }

    @Test
    fun searchScreenStateTracksSelectedTabKindRefreshingAndIgnoresBlankCommit() {
        val suggestions = FakeSearchSuggestionsState()
        val queryTextState = TextFieldState(initialText = "rust")
        val searchBar = createSearchBarState(suggestions, queryTextState)
        val search =
            FakeSearchState(
                searching = true,
                selectedTabKind = SearchTabKind.Hashtags,
                isRefreshing = true,
            )
        val screenState =
            createSearchScreenState(
                searchBarState = searchBar,
                searchState = search,
                scope = CoroutineScope(SupervisorJob()),
            )

        assertEquals(SearchTabKind.Hashtags, screenState.selectedTabKind)
        assertTrue(screenState.refreshing)

        screenState.selectTab("media")
        screenState.selectFilter("date_asc")
        screenState.commitSearch("   ")
        assertTrue(search.queries.isEmpty())
        assertTrue(suggestions.recordedKeywords.isEmpty())

        screenState.commitSearch("  compose  ")
        assertEquals(listOf("media"), search.selectedTabs)
        assertEquals(listOf("date_asc"), search.selectedFilters)
        assertEquals("compose", queryTextState.text.toString())
        assertEquals(listOf("compose"), suggestions.recordedKeywords)
        assertEquals(listOf("compose"), search.queries)
    }

    @Test
    fun searchTabBarSurfaceAndRecentSuggestionsVisibility() {
        assertTrue(shouldUseSurfaceForSearchTabBar(TimelineDisplayMode.Plain, isLightTheme = true, isCompactScreen = true))
        assertFalse(shouldUseSurfaceForSearchTabBar(TimelineDisplayMode.Plain, isLightTheme = false, isCompactScreen = true))
        assertFalse(shouldUseSurfaceForSearchTabBar(TimelineDisplayMode.Plain, isLightTheme = true, isCompactScreen = false))
        assertFalse(shouldUseSurfaceForSearchTabBar(TimelineDisplayMode.Card, isLightTheme = true, isCompactScreen = true))
        assertFalse(shouldUseSurfaceForSearchTabBar(TimelineDisplayMode.Gallery, isLightTheme = true, isCompactScreen = true))

        assertTrue(shouldShowRecentSuggestions(hasDraft = false, hasRemoteSuggestions = false))
        assertTrue(shouldShowRecentSuggestions(hasDraft = false, hasRemoteSuggestions = true))
        assertTrue(shouldShowRecentSuggestions(hasDraft = true, hasRemoteSuggestions = false))
        assertFalse(shouldShowRecentSuggestions(hasDraft = true, hasRemoteSuggestions = true))
    }

    @Test
    fun wideScreenDockedSearchCollapseSyncClearButtonAndTopBarChipsRules() {
        assertFalse(shouldUseDockedSearchBar(isCompactScreen = true))
        assertTrue(shouldUseDockedSearchBar(isCompactScreen = false))

        assertTrue(
            shouldSyncCollapsedSearchQuery(
                currentValue = SearchBarValue.Collapsed,
                targetValue = SearchBarValue.Collapsed,
            ),
        )
        assertFalse(
            shouldSyncCollapsedSearchQuery(
                currentValue = SearchBarValue.Expanded,
                targetValue = SearchBarValue.Collapsed,
            ),
        )
        assertFalse(
            shouldSyncCollapsedSearchQuery(
                currentValue = SearchBarValue.Collapsed,
                targetValue = SearchBarValue.Expanded,
            ),
        )
        assertFalse(
            shouldSyncCollapsedSearchQuery(
                currentValue = SearchBarValue.Expanded,
                targetValue = SearchBarValue.Expanded,
            ),
        )

        assertEquals("miku", resolveQueryAfterSearchBarCollapse("  miku  "))
        assertEquals("", resolveQueryAfterSearchBarCollapse("   "))

        assertFalse(shouldShowClearSearchButton(""))
        assertTrue(shouldShowClearSearchButton(" "))
        assertTrue(shouldShowClearSearchButton("miku"))

        assertTrue(shouldShowSearchAccountChipsInTopBar(isBigScreen = true, canSwitchAccount = true))
        assertFalse(shouldShowSearchAccountChipsInTopBar(isBigScreen = true, canSwitchAccount = false))
        assertFalse(shouldShowSearchAccountChipsInTopBar(isBigScreen = false, canSwitchAccount = true))
    }

    private class FakeSearchSuggestionsState : SearchSuggestionsState {
        val draftQueries = mutableListOf<String>()
        val accountTypes = mutableListOf<AccountType>()
        val recordedKeywords = mutableListOf<String>()
        val deletedKeywords = mutableListOf<String>()
        var clearKeywordsCalls = 0
        val recordedProfiles = mutableListOf<UiProfile>()
        val recordedProfileKeys = mutableListOf<MicroBlogKey>()
        val deletedProfileKeys = mutableListOf<MicroBlogKey>()
        var clearProfilesCalls = 0

        override val draftQuery: String = ""
        override val recentProfiles: ImmutableList<UiProfile> = persistentListOf()
        override val recentKeywords: ImmutableList<UiSearchHistory> = persistentListOf()
        override val suggestedUsers: ImmutableList<UiProfile> = persistentListOf()
        override val suggestedHashtags: ImmutableList<UiHashtag> = persistentListOf()
        override val isLoadingSuggestions: Boolean = false
        override val canSuggest: Boolean = true

        override fun updateDraftQuery(query: String) {
            draftQueries += query
        }

        override fun updateAccountType(accountType: AccountType) {
            accountTypes += accountType
        }

        override fun recordKeyword(keyword: String) {
            recordedKeywords += keyword
        }

        override fun deleteKeyword(keyword: String) {
            deletedKeywords += keyword
        }

        override fun clearKeywords() {
            clearKeywordsCalls += 1
        }

        override fun recordSearchedProfile(profile: UiProfile) {
            recordedProfiles += profile
        }

        override fun recordSearchedProfileByKey(userKey: MicroBlogKey) {
            recordedProfileKeys += userKey
        }

        override fun deleteSearchedProfile(userKey: MicroBlogKey) {
            deletedProfileKeys += userKey
        }

        override fun clearSearchedProfiles() {
            clearProfilesCalls += 1
        }
    }

    private class FakeDiscoverState : DiscoverState {
        override val users: PagingState<UiProfile> = emptyPagingState()
        override val status: PagingState<UiTimelineV2> = emptyPagingState()
        override val hashtags: PagingState<UiHashtag> = emptyPagingState()
        override val canSearch: Boolean = true
        override val canSearchPosts: Boolean = true
        override val hasNoRecommendations: Boolean = false
        override val accounts: UiState<ImmutableList<UiProfile>> = UiState.Success(persistentListOf())
        override val selectedAccount: UiProfile? = null
        override val selectedAccountKey: MicroBlogKey? = null
        override val selectedAccountType: AccountType = AccountType.Guest
        override val isAccountReady: Boolean = true
        override val canSwitchAccount: Boolean = false

        override suspend fun refreshSuspend() {}

        override fun setAccount(profile: UiProfile) {}

        override fun setAccountKey(key: MicroBlogKey) {}

        override fun setSearchActive(active: Boolean) {}
    }

    private class FakeSearchState(
        override val searching: Boolean,
        override val selectedTabKind: SearchTabKind? = SearchTabKind.Timeline,
        override val isRefreshing: Boolean = false,
    ) : SearchState {
        val queries = mutableListOf<String>()
        val selectedTabs = mutableListOf<String>()
        val selectedFilters = mutableListOf<String>()

        override val query: String = ""
        override val tabs: ImmutableList<SearchTabDescriptor> = persistentListOf()
        override val selectedTabId: String? = null
        override val selectedTabFilters: ImmutableList<SearchTabFilterOption> = persistentListOf()
        override val selectedFilterId: String? = null
        override val selectedTimeline: PagingState<UiTimelineV2> = emptyPagingState()
        override val selectedUsers: PagingState<UiProfile> = emptyPagingState()
        override val selectedHashtags: PagingState<UiHashtag> = emptyPagingState()
        override val isSearchUnavailable: Boolean = false
        override val isSelectedTabEmpty: Boolean = false
        override val accounts: UiState<ImmutableList<UiProfile>> = UiState.Success(persistentListOf())
        override val defaultAccountType: UiState<AccountType> = UiState.Success(AccountType.Guest)
        override val selectedAccount: UiProfile? = null
        override val selectedAccountType: AccountType = AccountType.Guest

        override fun search(query: String) {
            queries += query
        }

        override fun selectTab(tabId: String) {
            selectedTabs += tabId
        }

        override fun selectFilter(filterId: String) {
            selectedFilters += filterId
        }

        override suspend fun refreshSuspend() {}

        override fun setAccount(profile: UiProfile) {}

        override fun setAccountKey(key: MicroBlogKey) {}

        override fun recordSelectedUserByKey(userKey: MicroBlogKey) {}
    }

    @Suppress("UNCHECKED_CAST")
    private companion object {
        fun <T : Any> emptyPagingState(): PagingState<T> {
            val constructor =
                PagingState.Empty::class.java
                    .getDeclaredConstructor(Function0::class.java)
            constructor.isAccessible = true
            return constructor.newInstance({}) as PagingState<T>
        }
    }

    private fun sampleProfile(
        raw: String,
        host: String,
    ) = UiProfile(
        key = MicroBlogKey(raw, host),
        handle = UiHandle(raw, host),
        avatar = null,
        nameInternal = raw.toUiPlainText(),
        platformId = "mastodon",
        clickEvent = ClickEvent.Noop,
        banner = null,
        description = null,
        matrices = UiProfile.Matrices(0, 0, 0),
        mark = persistentListOf(),
        bottomContent = null,
    )
}

package dev.dimension.flare.ui.screen.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import dev.dimension.flare.LocalWindowPadding
import dev.dimension.flare.data.datasource.microblog.SearchTabFilterOption
import dev.dimension.flare.data.datasource.microblog.SearchTabKind
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.component.FlareScrollBar
import dev.dimension.flare.ui.model.UiHashtag
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiSearchHistory
import dev.dimension.flare.ui.model.UiText
import dev.dimension.flare.ui.presenter.home.SearchSuggestionsState
import dev.dimension.flare.ui.presenter.home.SearchTabDescriptor
import io.github.composefluent.FluentTheme
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SearchTabsDesktopTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun normalizeSearchQueryTrimsSurroundingWhitespace() {
        assertEquals("", normalizeSearchQuery("   \t\n  "))
        assertEquals("flare", normalizeSearchQuery("  flare  "))
    }

    @Test
    fun tabAndFilterBarVisibilityRequiresMoreThanOneOption() {
        assertFalse(shouldShowSearchTabStrip(0))
        assertFalse(shouldShowSearchTabStrip(1))
        assertTrue(shouldShowSearchTabStrip(2))

        assertFalse(shouldShowSearchFilterMenu(0))
        assertFalse(shouldShowSearchFilterMenu(1))
        assertTrue(shouldShowSearchFilterMenu(2))

        assertFalse(shouldShowSearchTabBar(tabCount = 0, filterCount = 0))
        assertFalse(shouldShowSearchTabBar(tabCount = 1, filterCount = 0))
        assertFalse(shouldShowSearchTabBar(tabCount = 1, filterCount = 1))
        assertTrue(shouldShowSearchTabBar(tabCount = 2, filterCount = 0))
        assertTrue(shouldShowSearchTabBar(tabCount = 2, filterCount = 1))
        assertTrue(shouldShowSearchTabBar(tabCount = 1, filterCount = 2))
        assertTrue(shouldShowSearchTabBar(tabCount = 3, filterCount = 3))
    }

    @Test
    fun resolveSelectedSearchTabMatchesIdOrFallsBackToFirst() {
        val top = SearchTabDescriptor(id = "top", title = UiText.Raw("Top"), kind = SearchTabKind.Timeline)
        val users = SearchTabDescriptor(id = "users", title = UiText.Raw("Users"), kind = SearchTabKind.Users)
        val tabs = listOf(top, users)

        assertNull(resolveSelectedSearchTab(emptyList(), "top"))
        assertEquals(top, resolveSelectedSearchTab(tabs, null))
        assertEquals(top, resolveSelectedSearchTab(tabs, "missing"))
        assertEquals(users, resolveSelectedSearchTab(tabs, "users"))
    }

    @Test
    fun resolveSelectedSearchFilterMatchesIdOrFallsBackToFirst() {
        val newest = SearchTabFilterOption(id = "date_desc", title = UiText.Raw("Newest"))
        val popular = SearchTabFilterOption(id = "popular", title = UiText.Raw("Popular"))
        val filters = persistentListOf(newest, popular)

        assertNull(resolveSelectedSearchFilter(emptyList(), "popular"))
        assertEquals(newest, resolveSelectedSearchFilter(filters, null))
        assertEquals(newest, resolveSelectedSearchFilter(filters, "missing"))
        assertEquals(popular, resolveSelectedSearchFilter(filters, "popular"))
    }

    @Test
    fun resolveSearchEmptyMessagePrioritizesUnavailableOverEmpty() {
        assertNull(resolveSearchEmptyMessage(isSearchUnavailable = false, isSelectedTabEmpty = false))
        assertEquals(
            SearchEmptyMessage.Empty,
            resolveSearchEmptyMessage(isSearchUnavailable = false, isSelectedTabEmpty = true),
        )
        assertEquals(
            SearchEmptyMessage.Unavailable,
            resolveSearchEmptyMessage(isSearchUnavailable = true, isSelectedTabEmpty = false),
        )
        assertEquals(
            SearchEmptyMessage.Unavailable,
            resolveSearchEmptyMessage(isSearchUnavailable = true, isSelectedTabEmpty = true),
        )
    }

    @Test
    fun formatHashtagSubtitleOmitsBlankAndDuplicateDescriptions() {
        assertNull(formatHashtagSubtitle(UiHashtag(hashtag = "cats", description = null, searchContent = "#cats")))
        assertNull(formatHashtagSubtitle(UiHashtag(hashtag = "cats", description = "   ", searchContent = "#cats")))
        assertNull(formatHashtagSubtitle(UiHashtag(hashtag = "cats", description = " cats ", searchContent = "#cats")))
        assertNull(formatHashtagSubtitle(UiHashtag(hashtag = "#cats", description = "CATS", searchContent = "#cats")))
        assertNull(formatHashtagSubtitle(UiHashtag(hashtag = "cats", description = "#Cats", searchContent = "#cats")))
        assertEquals(
            "猫",
            formatHashtagSubtitle(UiHashtag(hashtag = "cats", description = "  猫  ", searchContent = "#cats")),
        )
    }

    @Test
    fun suggestionSectionsForEmptyQueryOrderProfilesThenKeywordsWithClearAll() {
        assertEquals(
            emptyList<SearchSuggestionSection>(),
            buildSearchSuggestionSections(
                draftQuery = "   ",
                recentProfilesCount = 0,
                recentKeywordsCount = 0,
                suggestedHashtagsCount = 2,
                suggestedUsersCount = 2,
                isLoadingSuggestions = true,
                canSuggest = true,
                canSearch = true,
            ),
        )

        assertEquals(
            listOf(
                SearchSuggestionSection(SearchSuggestionSectionKind.RecentProfiles, showClearAll = true),
                SearchSuggestionSection(SearchSuggestionSectionKind.RecentKeywords, showClearAll = true),
            ),
            buildSearchSuggestionSections(
                draftQuery = "",
                recentProfilesCount = 2,
                recentKeywordsCount = 3,
                suggestedHashtagsCount = 4,
                suggestedUsersCount = 5,
                isLoadingSuggestions = true,
                canSuggest = true,
                canSearch = true,
            ),
        )
    }

    @Test
    fun suggestionSectionsForNonEmptyQueryHideRecentsWhenLiveSuggestionsExist() {
        assertEquals(
            listOf(
                SearchSuggestionSection(SearchSuggestionSectionKind.SearchAction, showClearAll = false),
                SearchSuggestionSection(SearchSuggestionSectionKind.SuggestedHashtags, showClearAll = false, showLoading = true),
                SearchSuggestionSection(SearchSuggestionSectionKind.SuggestedUsers, showClearAll = false),
            ),
            buildSearchSuggestionSections(
                draftQuery = "  cat  ",
                recentProfilesCount = 1,
                recentKeywordsCount = 2,
                suggestedHashtagsCount = 1,
                suggestedUsersCount = 2,
                isLoadingSuggestions = true,
                canSuggest = true,
                canSearch = true,
            ),
        )

        assertEquals(
            listOf(
                SearchSuggestionSection(SearchSuggestionSectionKind.SearchAction, showClearAll = false),
                SearchSuggestionSection(SearchSuggestionSectionKind.SuggestedUsers, showClearAll = false),
            ),
            buildSearchSuggestionSections(
                draftQuery = "cat",
                recentProfilesCount = 1,
                recentKeywordsCount = 2,
                suggestedHashtagsCount = 0,
                suggestedUsersCount = 1,
                isLoadingSuggestions = false,
                canSuggest = true,
                canSearch = true,
            ),
        )

        assertEquals(
            listOf(
                SearchSuggestionSection(SearchSuggestionSectionKind.SearchAction, showClearAll = false),
                SearchSuggestionSection(SearchSuggestionSectionKind.RecentProfiles, showClearAll = false),
                SearchSuggestionSection(SearchSuggestionSectionKind.RecentKeywords, showClearAll = false),
                SearchSuggestionSection(SearchSuggestionSectionKind.SuggestedHashtags, showClearAll = false, showLoading = true),
            ),
            buildSearchSuggestionSections(
                draftQuery = "cat",
                recentProfilesCount = 1,
                recentKeywordsCount = 2,
                suggestedHashtagsCount = 0,
                suggestedUsersCount = 0,
                isLoadingSuggestions = true,
                canSuggest = true,
                canSearch = true,
            ),
        )

        assertEquals(
            listOf(
                SearchSuggestionSection(SearchSuggestionSectionKind.RecentProfiles, showClearAll = false),
            ),
            buildSearchSuggestionSections(
                draftQuery = "cat",
                recentProfilesCount = 1,
                recentKeywordsCount = 0,
                suggestedHashtagsCount = 0,
                suggestedUsersCount = 0,
                isLoadingSuggestions = true,
                canSuggest = false,
                canSearch = false,
            ),
        )
    }

    @Test
    fun resolveSearchResultGridKindUsesCardsGridForUsersAndHashtags() {
        assertEquals(SearchResultGridKind.Timeline, resolveSearchResultGridKind(null))
        assertEquals(SearchResultGridKind.Timeline, resolveSearchResultGridKind(SearchTabKind.Timeline))
        assertEquals(SearchResultGridKind.Gallery, resolveSearchResultGridKind(SearchTabKind.Gallery))
        assertEquals(SearchResultGridKind.Cards, resolveSearchResultGridKind(SearchTabKind.Users))
        assertEquals(SearchResultGridKind.Cards, resolveSearchResultGridKind(SearchTabKind.Hashtags))
    }

    @Test
    fun searchAutoSuggestionFieldDoesNotRestartEffectsWhenSuggestionsObjectChanges() {
        var accountUpdates = 0
        var queryUpdates = 0
        var generation by mutableIntStateOf(0)

        compose.setContent {
            FluentTheme {
                val textState = rememberTextFieldState(initialText = "flare")
                // Capture generation so recomposition produces a fresh SearchSuggestionsState instance.
                val currentGeneration = generation
                val suggestions =
                    object : SearchSuggestionsState {
                        override val draftQuery = "$currentGeneration"
                        override val recentProfiles: ImmutableList<UiProfile> = persistentListOf()
                        override val recentKeywords: ImmutableList<UiSearchHistory> = persistentListOf()
                        override val suggestedUsers: ImmutableList<UiProfile> = persistentListOf()
                        override val suggestedHashtags: ImmutableList<UiHashtag> = persistentListOf()
                        override val isLoadingSuggestions = false
                        override val canSuggest = false

                        override fun updateDraftQuery(query: String) {
                            queryUpdates += 1
                        }

                        override fun updateAccountType(accountType: AccountType) {
                            accountUpdates += 1
                        }

                        override fun recordKeyword(keyword: String) = Unit

                        override fun deleteKeyword(keyword: String) = Unit

                        override fun clearKeywords() = Unit

                        override fun recordSearchedProfile(profile: UiProfile) = Unit

                        override fun recordSearchedProfileByKey(userKey: MicroBlogKey) = Unit

                        override fun deleteSearchedProfile(userKey: MicroBlogKey) = Unit

                        override fun clearSearchedProfiles() = Unit
                    }
                SearchAutoSuggestionField(
                    textState = textState,
                    suggestions = suggestions,
                    accountType = AccountType.Guest,
                    canSearch = true,
                    expanded = false,
                    onExpandedChange = {},
                    onSubmit = {},
                )
            }
        }

        compose.waitForIdle()
        assertEquals(1, accountUpdates)
        assertEquals(1, queryUpdates)

        compose.runOnIdle { generation = 1 }
        compose.waitForIdle()
        assertEquals(1, accountUpdates)
        assertEquals(1, queryUpdates)

        compose.runOnIdle { generation = 2 }
        compose.waitForIdle()
        assertEquals(1, accountUpdates)
        assertEquals(1, queryUpdates)
    }

    @Test
    fun flareScrollBarFillsWeightedColumnSlotAndRespectsApplyWindowTopPadding() {
        var containerHeightPx = 0
        var childHeightPx = 0
        var headerHeightPx = 0
        var contentTopPx = -1f
        var applyTopPadding by mutableStateOf(false)
        val headerHeight = 60.dp
        val windowTop = 48.dp

        compose.setContent {
            val density = LocalDensity.current
            headerHeightPx = with(density) { headerHeight.roundToPx() }
            val gridState = remember { LazyStaggeredGridState() }
            FluentTheme {
                CompositionLocalProvider(LocalWindowPadding provides PaddingValues(top = windowTop)) {
                    Column(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(400.dp)
                                .onGloballyPositioned { containerHeightPx = it.size.height },
                    ) {
                        Box(modifier = Modifier.fillMaxWidth().height(headerHeight))
                        FlareScrollBar(
                            state = gridState,
                            modifier = Modifier.fillMaxWidth().weight(1f),
                            applyWindowTopPadding = applyTopPadding,
                        ) {
                            LazyVerticalStaggeredGrid(
                                columns = StaggeredGridCells.Fixed(1),
                                state = gridState,
                                modifier =
                                    Modifier
                                        .fillMaxSize()
                                        .onGloballyPositioned {
                                            childHeightPx = it.size.height
                                            contentTopPx = it.positionInRoot().y
                                        },
                            ) {
                                items(40) {
                                    Box(modifier = Modifier.fillMaxWidth().height(40.dp))
                                }
                            }
                        }
                    }
                }
            }
        }

        compose.waitForIdle()
        assertEquals(containerHeightPx - headerHeightPx, childHeightPx)
        assertEquals(headerHeightPx.toFloat(), contentTopPx, 0.5f)
        val trackTopWithoutWindowInset =
            compose.onNodeWithTag("flare_scrollbar_track", useUnmergedTree = true).getUnclippedBoundsInRoot().top
        assertTrue(trackTopWithoutWindowInset >= headerHeight)
        assertTrue(trackTopWithoutWindowInset < headerHeight + windowTop)

        compose.runOnIdle { applyTopPadding = true }
        compose.waitForIdle()
        val trackTopWithWindowInset =
            compose.onNodeWithTag("flare_scrollbar_track", useUnmergedTree = true).getUnclippedBoundsInRoot().top
        assertEquals(windowTop.value, (trackTopWithWindowInset - trackTopWithoutWindowInset).value, 0.5f)
    }
}

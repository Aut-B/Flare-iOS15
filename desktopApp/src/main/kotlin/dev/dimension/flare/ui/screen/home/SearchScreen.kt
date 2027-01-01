package dev.dimension.flare.ui.screen.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridScope
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import compose.icons.FontAwesomeIcons
import compose.icons.fontawesomeicons.Solid
import compose.icons.fontawesomeicons.solid.ClockRotateLeft
import compose.icons.fontawesomeicons.solid.Hashtag
import compose.icons.fontawesomeicons.solid.MagnifyingGlass
import compose.icons.fontawesomeicons.solid.Trash
import dev.dimension.flare.LocalWindowPadding
import dev.dimension.flare.RegisterTabCallback
import dev.dimension.flare.Res
import dev.dimension.flare.common.PagingState
import dev.dimension.flare.common.onLoading
import dev.dimension.flare.common.onSuccess
import dev.dimension.flare.data.datasource.microblog.SearchTabFilterOption
import dev.dimension.flare.data.datasource.microblog.SearchTabKind
import dev.dimension.flare.delete
import dev.dimension.flare.hashtags
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.search_clear_all
import dev.dimension.flare.search_empty
import dev.dimension.flare.search_for_query
import dev.dimension.flare.search_recent_accounts
import dev.dimension.flare.search_recent_keywords
import dev.dimension.flare.search_unavailable
import dev.dimension.flare.ui.component.AvatarComponent
import dev.dimension.flare.ui.component.AvatarComponentDefaults
import dev.dimension.flare.ui.component.FAIcon
import dev.dimension.flare.ui.component.FlareScrollBar
import dev.dimension.flare.ui.component.LocalTimelineAppearance
import dev.dimension.flare.ui.component.RichText
import dev.dimension.flare.ui.component.placeholder
import dev.dimension.flare.ui.component.status.CommonStatusHeaderComponent
import dev.dimension.flare.ui.component.status.GalleryTimelineItem
import dev.dimension.flare.ui.component.status.LazyStatusVerticalStaggeredGrid
import dev.dimension.flare.ui.component.status.ListEmptyView
import dev.dimension.flare.ui.component.status.ProfileGalleryGridCells
import dev.dimension.flare.ui.component.status.UserPlaceholder
import dev.dimension.flare.ui.component.status.appendStateUI
import dev.dimension.flare.ui.component.status.pagingError
import dev.dimension.flare.ui.component.status.status
import dev.dimension.flare.ui.model.ClickContext
import dev.dimension.flare.ui.model.UiHashtag
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.onSuccess
import dev.dimension.flare.ui.presenter.home.SearchPresenter
import dev.dimension.flare.ui.presenter.home.SearchState
import dev.dimension.flare.ui.presenter.home.SearchSuggestionsPresenter
import dev.dimension.flare.ui.presenter.home.SearchSuggestionsState
import dev.dimension.flare.ui.presenter.home.SearchTabDescriptor
import dev.dimension.flare.ui.presenter.invoke
import dev.dimension.flare.ui.theme.screenHorizontalPadding
import dev.dimension.flare.users
import io.github.composefluent.ExperimentalFluentApi
import io.github.composefluent.FluentTheme
import io.github.composefluent.component.AutoSuggestBoxDefaults
import io.github.composefluent.component.AutoSuggestionBox
import io.github.composefluent.component.DropDownButton
import io.github.composefluent.component.FlyoutPlacement
import io.github.composefluent.component.ListItem
import io.github.composefluent.component.LiteFilter
import io.github.composefluent.component.MenuFlyoutContainer
import io.github.composefluent.component.MenuFlyoutItem
import io.github.composefluent.component.PillButton
import io.github.composefluent.component.ProgressBar
import io.github.composefluent.component.ProgressRing
import io.github.composefluent.component.SubtleButton
import io.github.composefluent.component.Text
import io.github.composefluent.component.TextField
import io.github.composefluent.surface.Card
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import moe.tlaster.precompose.molecule.producePresenter
import org.jetbrains.compose.resources.stringResource
import dev.dimension.flare.ui.component.Text as UiTextLabel

internal enum class SearchEmptyMessage {
    Unavailable,
    Empty,
}

internal enum class SearchResultGridKind {
    Timeline,
    Gallery,
    Cards,
}

internal fun resolveSearchResultGridKind(kind: SearchTabKind?): SearchResultGridKind =
    when (kind) {
        SearchTabKind.Gallery -> SearchResultGridKind.Gallery
        SearchTabKind.Users, SearchTabKind.Hashtags -> SearchResultGridKind.Cards
        SearchTabKind.Timeline, null -> SearchResultGridKind.Timeline
    }

internal enum class SearchSuggestionSectionKind {
    SearchAction,
    RecentProfiles,
    RecentKeywords,
    SuggestedHashtags,
    SuggestedUsers,
}

internal data class SearchSuggestionSection(
    val kind: SearchSuggestionSectionKind,
    val showClearAll: Boolean,
    val showLoading: Boolean = false,
)

internal fun normalizeSearchQuery(raw: CharSequence): String = raw.toString().trim()

internal fun shouldShowSearchTabStrip(tabCount: Int): Boolean = tabCount > 1

internal fun shouldShowSearchFilterMenu(filterCount: Int): Boolean = filterCount > 1

internal fun shouldShowSearchTabBar(
    tabCount: Int,
    filterCount: Int,
): Boolean = shouldShowSearchTabStrip(tabCount) || shouldShowSearchFilterMenu(filterCount)

internal fun resolveSelectedSearchTab(
    tabs: List<SearchTabDescriptor>,
    selectedTabId: String?,
): SearchTabDescriptor? = tabs.firstOrNull { it.id == selectedTabId } ?: tabs.firstOrNull()

internal fun resolveSelectedSearchFilter(
    filters: List<SearchTabFilterOption>,
    selectedFilterId: String?,
): SearchTabFilterOption? = filters.firstOrNull { it.id == selectedFilterId } ?: filters.firstOrNull()

internal fun resolveSearchEmptyMessage(
    isSearchUnavailable: Boolean,
    isSelectedTabEmpty: Boolean,
): SearchEmptyMessage? =
    when {
        isSearchUnavailable -> SearchEmptyMessage.Unavailable
        isSelectedTabEmpty -> SearchEmptyMessage.Empty
        else -> null
    }

internal fun formatHashtagSubtitle(hashtag: UiHashtag): String? {
    val subtitle = hashtag.description?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val title = hashtag.hashtag.trim()
    if (subtitle.equals(title, ignoreCase = true)) return null
    val bareTag = title.trimStart('#').trim()
    if (bareTag.isNotEmpty() && subtitle.equals(bareTag, ignoreCase = true)) return null
    val searchContent = hashtag.searchContent.trim()
    if (searchContent.isNotEmpty() && subtitle.equals(searchContent, ignoreCase = true)) return null
    return subtitle
}

internal fun buildSearchSuggestionSections(
    draftQuery: String,
    recentProfilesCount: Int,
    recentKeywordsCount: Int,
    suggestedHashtagsCount: Int,
    suggestedUsersCount: Int,
    isLoadingSuggestions: Boolean,
    canSuggest: Boolean,
    canSearch: Boolean,
): List<SearchSuggestionSection> {
    val trimmed = normalizeSearchQuery(draftQuery)
    return if (trimmed.isEmpty()) {
        buildList {
            if (recentProfilesCount > 0) {
                add(SearchSuggestionSection(SearchSuggestionSectionKind.RecentProfiles, showClearAll = true))
            }
            if (recentKeywordsCount > 0) {
                add(SearchSuggestionSection(SearchSuggestionSectionKind.RecentKeywords, showClearAll = true))
            }
        }
    } else {
        val hasRemoteSuggestions = suggestedHashtagsCount > 0 || suggestedUsersCount > 0
        buildList {
            if (canSearch) {
                add(SearchSuggestionSection(SearchSuggestionSectionKind.SearchAction, showClearAll = false))
            }
            if (!hasRemoteSuggestions && recentProfilesCount > 0) {
                add(SearchSuggestionSection(SearchSuggestionSectionKind.RecentProfiles, showClearAll = false))
            }
            if (!hasRemoteSuggestions && recentKeywordsCount > 0) {
                add(SearchSuggestionSection(SearchSuggestionSectionKind.RecentKeywords, showClearAll = false))
            }
            val showLoading = canSuggest && isLoadingSuggestions
            if (suggestedHashtagsCount > 0 || showLoading) {
                add(
                    SearchSuggestionSection(
                        kind = SearchSuggestionSectionKind.SuggestedHashtags,
                        showClearAll = false,
                        showLoading = showLoading,
                    ),
                )
            }
            if (suggestedUsersCount > 0) {
                add(SearchSuggestionSection(SearchSuggestionSectionKind.SuggestedUsers, showClearAll = false))
            }
        }
    }
}

@OptIn(ExperimentalFluentApi::class)
@Composable
fun SearchScreen(
    initialQuery: String?,
    accountType: AccountType,
    toAskAi: (String?) -> Unit,
) {
    val state by producePresenter("search_${accountType}_$initialQuery") {
        presenter(initialQuery, accountType)
    }
    val lazyListState =
        remember(state.selectedTabId, state.selectedFilterId) {
            LazyStaggeredGridState()
        }
    RegisterTabCallback(lazyListState = lazyListState, onRefresh = state::refresh)
    val windowPadding = LocalWindowPadding.current
    val layoutDirection = LocalLayoutDirection.current
    val contentPadding =
        PaddingValues(
            start = windowPadding.calculateStartPadding(layoutDirection),
            end = windowPadding.calculateEndPadding(layoutDirection),
            top = 8.dp,
            bottom = windowPadding.calculateBottomPadding(),
        )
    val galleryContentPadding =
        PaddingValues(
            start = windowPadding.calculateStartPadding(layoutDirection) + screenHorizontalPadding,
            end = windowPadding.calculateEndPadding(layoutDirection) + screenHorizontalPadding,
            top = 8.dp,
            bottom = windowPadding.calculateBottomPadding() + 8.dp,
        )

    Box(
        modifier = Modifier.fillMaxSize(),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(
                            start = windowPadding.calculateStartPadding(layoutDirection) + screenHorizontalPadding,
                            end = windowPadding.calculateEndPadding(layoutDirection) + screenHorizontalPadding,
                            top = windowPadding.calculateTopPadding(),
                        ),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SearchAutoSuggestionField(
                        textState = state.textState,
                        suggestions = state.suggestions,
                        accountType = state.selectedAccountType,
                        canSearch = !state.isSearchUnavailable,
                        expanded = state.isHistoryExpanded,
                        onExpandedChange = state::setHistoryExpanded,
                        onSubmit = state::commitSearch,
                    )
                    if (LocalTimelineAppearance.current.aiConfig.agent) {
                        AskAiButton(
                            onClick = {
                                toAskAi(
                                    normalizeSearchQuery(state.textState.text).takeIf { it.isNotEmpty() },
                                )
                            },
                        )
                    }
                }
                state.accounts.onSuccess { accounts ->
                    if (accounts.size > 1) {
                        LiteFilter(
                            modifier = Modifier.padding(top = 8.dp),
                        ) {
                            accounts.forEach { profile ->
                                PillButton(
                                    selected = state.selectedAccount?.key == profile.key,
                                    onSelectedChanged = { selected ->
                                        if (selected) {
                                            state.setAccount(profile)
                                        }
                                    },
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        AvatarComponent(
                                            data = profile.avatar,
                                            size = AvatarComponentDefaults.compatSize,
                                        )
                                        Text(
                                            profile.handle.display,
                                            maxLines = 1,
                                            modifier = Modifier.padding(start = 8.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                SearchTabBar(state = state)
            }

            FlareScrollBar(
                state = lazyListState,
                modifier = Modifier.fillMaxWidth().weight(1f),
                applyWindowTopPadding = false,
            ) {
                when (resolveSearchResultGridKind(state.selectedTabKind)) {
                    SearchResultGridKind.Gallery -> {
                        LazyVerticalStaggeredGrid(
                            columns = ProfileGalleryGridCells,
                            state = lazyListState,
                            contentPadding = galleryContentPadding,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalItemSpacing = 8.dp,
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            searchResultContent(
                                state = state,
                                onSelectHashtag = state::commitSearch,
                                onUserClick = { user -> state.recordSelectedUserByKey(user.key) },
                            )
                        }
                    }

                    SearchResultGridKind.Cards -> {
                        LazyVerticalStaggeredGrid(
                            columns = StaggeredGridCells.Adaptive(320.dp),
                            state = lazyListState,
                            contentPadding = galleryContentPadding,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalItemSpacing = 8.dp,
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            searchResultContent(
                                state = state,
                                onSelectHashtag = state::commitSearch,
                                onUserClick = { user -> state.recordSelectedUserByKey(user.key) },
                            )
                        }
                    }

                    SearchResultGridKind.Timeline -> {
                        LazyStatusVerticalStaggeredGrid(
                            modifier = Modifier.fillMaxSize(),
                            state = lazyListState,
                            contentPadding = contentPadding,
                        ) {
                            searchResultContent(
                                state = state,
                                onSelectHashtag = state::commitSearch,
                                onUserClick = { user -> state.recordSelectedUserByKey(user.key) },
                            )
                        }
                    }
                }
            }
        }

        if (state.isRefreshing) {
            ProgressBar(
                modifier =
                    Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth(),
            )
        }
    }
}

@OptIn(ExperimentalFluentApi::class)
@Composable
internal fun SearchAutoSuggestionField(
    textState: TextFieldState,
    suggestions: SearchSuggestionsState,
    accountType: AccountType,
    canSearch: Boolean,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onSubmit: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val uriHandler = LocalUriHandler.current
    val currentSuggestions by rememberUpdatedState(suggestions)
    LaunchedEffect(accountType) {
        currentSuggestions.updateAccountType(accountType)
    }
    LaunchedEffect(textState) {
        snapshotFlow { textState.text.toString() }
            .distinctUntilChanged()
            .collect { query -> currentSuggestions.updateDraftQuery(query) }
    }
    val trimmedQuery = normalizeSearchQuery(textState.text)
    val sections =
        buildSearchSuggestionSections(
            draftQuery = trimmedQuery,
            recentProfilesCount = suggestions.recentProfiles.size,
            recentKeywordsCount = suggestions.recentKeywords.size,
            suggestedHashtagsCount = suggestions.suggestedHashtags.size,
            suggestedUsersCount = suggestions.suggestedUsers.size,
            isLoadingSuggestions = suggestions.isLoadingSuggestions,
            canSuggest = suggestions.canSuggest,
            canSearch = canSearch,
        )
    val showFlyout = expanded && sections.isNotEmpty()

    AutoSuggestionBox(
        expanded = expanded,
        onExpandedChange = onExpandedChange,
        modifier = modifier,
    ) {
        TextField(
            state = textState,
            shape = AutoSuggestBoxDefaults.textFieldShape(showFlyout),
            modifier = Modifier.widthIn(300.dp).flyoutAnchor(),
            lineLimits = TextFieldLineLimits.SingleLine,
            onKeyboardAction = {
                val query = normalizeSearchQuery(textState.text)
                if (query.isNotEmpty() && canSearch) {
                    onSubmit(query)
                    onExpandedChange(false)
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            trailing = {
                FAIcon(
                    FontAwesomeIcons.Solid.MagnifyingGlass,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
            },
        )
        AutoSuggestBoxDefaults.suggestFlyout(
            expanded = showFlyout,
            onDismissRequest = { onExpandedChange(false) },
            itemsContent = {
                sections.forEach { section ->
                    when (section.kind) {
                        SearchSuggestionSectionKind.SearchAction -> {
                            item {
                                ListItem(
                                    onClick = {
                                        onSubmit(trimmedQuery)
                                        onExpandedChange(false)
                                    },
                                    text = {
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            FAIcon(
                                                FontAwesomeIcons.Solid.MagnifyingGlass,
                                                contentDescription = null,
                                                modifier = Modifier.size(14.dp),
                                            )
                                            Text(
                                                text = stringResource(Res.string.search_for_query, trimmedQuery),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }

                        SearchSuggestionSectionKind.RecentProfiles -> {
                            item {
                                SearchSuggestionSectionHeader(
                                    title = stringResource(Res.string.search_recent_accounts),
                                    showClearAll = section.showClearAll,
                                    onClearAll = suggestions::clearSearchedProfiles,
                                )
                            }
                            items(suggestions.recentProfiles) { profile ->
                                SearchSuggestionUserItem(
                                    profile = profile,
                                    onClick = {
                                        suggestions.recordSearchedProfile(profile)
                                        profile.onClicked(ClickContext(launcher = uriHandler::openUri))
                                        onExpandedChange(false)
                                    },
                                    onDelete = {
                                        suggestions.deleteSearchedProfile(profile.key)
                                    },
                                )
                            }
                        }

                        SearchSuggestionSectionKind.RecentKeywords -> {
                            item {
                                SearchSuggestionSectionHeader(
                                    title = stringResource(Res.string.search_recent_keywords),
                                    showClearAll = section.showClearAll,
                                    onClearAll = suggestions::clearKeywords,
                                )
                            }
                            items(suggestions.recentKeywords) { history ->
                                ListItem(
                                    onClick = {
                                        if (canSearch) {
                                            onSubmit(history.keyword)
                                        }
                                        onExpandedChange(false)
                                    },
                                    text = {
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            FAIcon(
                                                FontAwesomeIcons.Solid.ClockRotateLeft,
                                                contentDescription = null,
                                                modifier = Modifier.size(14.dp),
                                            )
                                            Text(
                                                text = history.keyword,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    trailing = {
                                        SubtleButton(
                                            onClick = {
                                                suggestions.deleteKeyword(history.keyword)
                                            },
                                        ) {
                                            FAIcon(
                                                FontAwesomeIcons.Solid.Trash,
                                                contentDescription = stringResource(Res.string.delete),
                                            )
                                        }
                                    },
                                )
                            }
                        }

                        SearchSuggestionSectionKind.SuggestedHashtags -> {
                            item {
                                SearchSuggestionSectionHeader(
                                    title = stringResource(Res.string.hashtags),
                                    showLoading = section.showLoading,
                                )
                            }
                            items(suggestions.suggestedHashtags) { hashtag ->
                                val subtitle = formatHashtagSubtitle(hashtag)
                                ListItem(
                                    onClick = {
                                        val query = hashtag.searchContent.ifBlank { hashtag.hashtag }
                                        if (canSearch && query.isNotBlank()) {
                                            onSubmit(query)
                                        }
                                        onExpandedChange(false)
                                    },
                                    text = {
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            FAIcon(
                                                FontAwesomeIcons.Solid.Hashtag,
                                                contentDescription = null,
                                                modifier = Modifier.size(14.dp),
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = hashtag.hashtag,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                if (subtitle != null) {
                                                    Text(
                                                        text = subtitle,
                                                        style = FluentTheme.typography.caption,
                                                        color = FluentTheme.colors.text.text.secondary,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                            }
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }

                        SearchSuggestionSectionKind.SuggestedUsers -> {
                            item {
                                SearchSuggestionSectionHeader(
                                    title = stringResource(Res.string.users),
                                )
                            }
                            items(suggestions.suggestedUsers) { profile ->
                                SearchSuggestionUserItem(
                                    profile = profile,
                                    onClick = {
                                        suggestions.recordSearchedProfile(profile)
                                        profile.onClicked(ClickContext(launcher = uriHandler::openUri))
                                        onExpandedChange(false)
                                    },
                                )
                            }
                        }
                    }
                }
            },
            modifier = Modifier.flyoutSize(matchAnchorWidth = true).heightIn(max = 420.dp),
        )
    }
}

@Composable
private fun SearchSuggestionSectionHeader(
    title: String,
    showClearAll: Boolean = false,
    showLoading: Boolean = false,
    onClearAll: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = FluentTheme.typography.caption,
                color = FluentTheme.colors.text.text.secondary,
                maxLines = 1,
            )
            if (showLoading) {
                ProgressRing(modifier = Modifier.size(14.dp))
            }
        }
        if (showClearAll && onClearAll != null) {
            SubtleButton(onClick = onClearAll) {
                Text(
                    text = stringResource(Res.string.search_clear_all),
                    style = FluentTheme.typography.caption,
                )
            }
        }
    }
}

@Composable
private fun SearchSuggestionUserItem(
    profile: UiProfile,
    onClick: () -> Unit,
    onDelete: (() -> Unit)? = null,
) {
    ListItem(
        onClick = onClick,
        text = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AvatarComponent(
                    data = profile.avatar,
                    size = 24.dp,
                )
                Column(modifier = Modifier.weight(1f)) {
                    RichText(
                        text = profile.name,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = profile.handle.display,
                        style = FluentTheme.typography.caption,
                        color = FluentTheme.colors.text.text.secondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        modifier = Modifier.fillMaxWidth(),
        trailing =
            onDelete?.let { delete ->
                {
                    SubtleButton(onClick = delete) {
                        FAIcon(
                            FontAwesomeIcons.Solid.Trash,
                            contentDescription = stringResource(Res.string.delete),
                        )
                    }
                }
            },
    )
}

@Composable
private fun SearchTabBar(
    state: SearchState,
    modifier: Modifier = Modifier,
) {
    if (!shouldShowSearchTabBar(state.tabs.size, state.selectedTabFilters.size)) return
    val showsTabStrip = shouldShowSearchTabStrip(state.tabs.size)
    val showsFilter = shouldShowSearchFilterMenu(state.selectedTabFilters.size)
    val selectedTab = resolveSelectedSearchTab(state.tabs, state.selectedTabId)
    val selectedFilter = resolveSelectedSearchFilter(state.selectedTabFilters, state.selectedFilterId)

    Row(
        modifier = modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showsTabStrip) {
            LiteFilter(modifier = Modifier.weight(1f)) {
                state.tabs.forEach { tab ->
                    PillButton(
                        selected = tab.id == selectedTab?.id,
                        onSelectedChanged = { selected ->
                            if (selected) {
                                state.selectTab(tab.id)
                            }
                        },
                    ) {
                        UiTextLabel(tab.title)
                    }
                }
            }
        } else {
            Spacer(modifier = Modifier.weight(1f))
        }
        if (showsFilter && selectedFilter != null) {
            androidx.compose.runtime.key(state.selectedTabId) {
                MenuFlyoutContainer(
                    adaptivePlacement = true,
                    placement = FlyoutPlacement.BottomAlignedEnd,
                    flyout = {
                        state.selectedTabFilters.forEach { option ->
                            MenuFlyoutItem(
                                selected = option.id == selectedFilter.id,
                                onSelectedChanged = { selected ->
                                    if (selected) {
                                        state.selectFilter(option.id)
                                        isFlyoutVisible = false
                                    }
                                },
                                text = { UiTextLabel(option.title) },
                            )
                        }
                    },
                    content = {
                        DropDownButton(
                            onClick = { isFlyoutVisible = !isFlyoutVisible },
                            content = { UiTextLabel(selectedFilter.title) },
                        )
                    },
                )
            }
        }
    }
}

private fun LazyStaggeredGridScope.searchResultContent(
    state: SearchState,
    onSelectHashtag: (String) -> Unit,
    onUserClick: (UiProfile) -> Unit,
) {
    val emptyMessage = resolveSearchEmptyMessage(state.isSearchUnavailable, state.isSelectedTabEmpty)
    if (emptyMessage != null) {
        val textRes =
            when (emptyMessage) {
                SearchEmptyMessage.Unavailable -> Res.string.search_unavailable
                SearchEmptyMessage.Empty -> Res.string.search_empty
            }
        item(span = StaggeredGridItemSpan.FullLine) {
            ListEmptyView(
                modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                text = stringResource(textRes),
                icon = FontAwesomeIcons.Solid.MagnifyingGlass,
            )
        }
        return
    }
    when (state.selectedTabKind) {
        SearchTabKind.Timeline -> {
            status(state.selectedTimeline)
        }

        SearchTabKind.Gallery -> {
            galleryStatus(state.selectedTimeline)
        }

        SearchTabKind.Users -> {
            searchUsers(
                users = state.selectedUsers,
                onUserClick = onUserClick,
            )
        }

        SearchTabKind.Hashtags -> {
            searchHashtags(
                hashtags = state.selectedHashtags,
                onSelectHashtag = onSelectHashtag,
            )
        }

        null -> {}
    }
}

private fun LazyStaggeredGridScope.galleryStatus(pagingState: PagingState<UiTimelineV2>) {
    pagingState.onSuccess {
        items(
            count = itemCount,
            span = { if (peek(it)?.isPaginationGap == true) StaggeredGridItemSpan.FullLine else StaggeredGridItemSpan.SingleLane },
            key = itemKey { it.stableItemKey },
            contentType = itemContentType { it.itemType },
        ) { index ->
            GalleryTimelineItem(item = get(index), placeholderVariant = index)
        }
        appendStateUI(this)
    }
    pagingError(pagingState)
    pagingState.onLoading {
        items(12) { index ->
            GalleryTimelineItem(item = null, placeholderVariant = index)
        }
    }
}

private fun LazyStaggeredGridScope.searchUsers(
    users: PagingState<UiProfile>,
    onUserClick: (UiProfile) -> Unit,
) {
    users.onSuccess {
        items(count = itemCount) { index ->
            val user = get(index)
            val uriHandler = LocalUriHandler.current
            if (user == null) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    UserPlaceholder(modifier = Modifier.padding(12.dp))
                }
            } else {
                val openUser = {
                    onUserClick(user)
                    user.onClicked(ClickContext(launcher = uriHandler::openUri))
                }
                Card(
                    onClick = openUser,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                    ) {
                        CommonStatusHeaderComponent(
                            data = user,
                            onUserClick = { openUser() },
                        )
                        val description =
                            user
                                .visibleDescriptions(showOriginal = false)
                                .firstOrNull()
                                ?.takeUnless { it.isEmpty }
                        if (description != null) {
                            Spacer(modifier = Modifier.height(6.dp))
                            RichText(
                                text = description,
                                textStyle = FluentTheme.typography.caption,
                                color = FluentTheme.colors.text.text.secondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
        appendStateUI(this)
    }
    pagingError(users)
    users.onLoading {
        items(10) {
            Card(modifier = Modifier.fillMaxWidth()) {
                UserPlaceholder(modifier = Modifier.padding(12.dp))
            }
        }
    }
}

private fun LazyStaggeredGridScope.searchHashtags(
    hashtags: PagingState<UiHashtag>,
    onSelectHashtag: (String) -> Unit,
) {
    hashtags.onSuccess {
        items(count = itemCount) { index ->
            val hashtag = get(index)
            if (hashtag == null) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Box(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = "#hashtag",
                            modifier = Modifier.placeholder(true),
                            maxLines = 1,
                        )
                    }
                }
            } else {
                val subtitle = formatHashtagSubtitle(hashtag)
                Card(
                    onClick = {
                        val query = hashtag.searchContent.ifBlank { hashtag.hashtag }
                        if (query.isNotBlank()) {
                            onSelectHashtag(query)
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FAIcon(
                            imageVector = FontAwesomeIcons.Solid.Hashtag,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = hashtag.hashtag,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (subtitle != null) {
                                Text(
                                    text = subtitle,
                                    style = FluentTheme.typography.caption,
                                    color = FluentTheme.colors.text.text.secondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
        appendStateUI(this)
    }
    pagingError(hashtags)
    hashtags.onLoading {
        items(10) {
            Card(modifier = Modifier.fillMaxWidth()) {
                Box(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = "#hashtag",
                        modifier = Modifier.placeholder(true),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun presenter(
    initialQuery: String?,
    accountType: AccountType,
) = run {
    val scope = rememberCoroutineScope()
    val textState = rememberTextFieldState(initialText = initialQuery.orEmpty())
    val searchState =
        remember(initialQuery, accountType) {
            SearchPresenter(accountType = accountType, initialQuery.orEmpty())
        }.invoke()
    val suggestions =
        remember(accountType) {
            SearchSuggestionsPresenter(initialAccountType = accountType)
        }.invoke()
    var isHistoryExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(initialQuery) {
        if (initialQuery != null) {
            suggestions.recordKeyword(initialQuery)
        }
    }

    object : SearchState by searchState {
        val textState = textState
        val suggestions = suggestions
        val isHistoryExpanded = isHistoryExpanded

        fun setHistoryExpanded(expanded: Boolean) {
            isHistoryExpanded = expanded
        }

        fun refresh() {
            scope.launch { searchState.refreshSuspend() }
        }

        fun commitSearch(new: String) {
            val normalized = normalizeSearchQuery(new)
            if (normalized.isEmpty()) return
            textState.edit {
                replace(0, length, normalized)
            }
            suggestions.recordKeyword(normalized)
            searchState.search(normalized)
        }
    }
}

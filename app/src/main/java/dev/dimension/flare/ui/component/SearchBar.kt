package dev.dimension.flare.ui.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridScope
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.delete
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExpandedDockedSearchBar
import androidx.compose.material3.ExpandedFullScreenSearchBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.SearchBarValue
import androidx.compose.material3.SecondaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSearchBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import compose.icons.FontAwesomeIcons
import compose.icons.fontawesomeicons.Solid
import compose.icons.fontawesomeicons.solid.Check
import compose.icons.fontawesomeicons.solid.ChevronDown
import compose.icons.fontawesomeicons.solid.ClockRotateLeft
import compose.icons.fontawesomeicons.solid.Hashtag
import compose.icons.fontawesomeicons.solid.MagnifyingGlass
import compose.icons.fontawesomeicons.solid.Xmark
import dev.dimension.flare.R
import dev.dimension.flare.common.PagingState
import dev.dimension.flare.common.onLoading
import dev.dimension.flare.common.onSuccess
import dev.dimension.flare.data.datasource.microblog.SearchTabFilterOption
import dev.dimension.flare.data.datasource.microblog.SearchTabKind
import dev.dimension.flare.data.model.TimelineDisplayMode
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.component.platform.isCompatScreen
import dev.dimension.flare.ui.component.status.AdaptiveCard
import dev.dimension.flare.ui.component.status.CommonStatusHeaderComponent
import dev.dimension.flare.ui.component.status.GalleryTimelineItem
import dev.dimension.flare.ui.component.status.ListEmptyView
import dev.dimension.flare.ui.component.status.UserPlaceholder
import dev.dimension.flare.ui.component.status.appendStateUI
import dev.dimension.flare.ui.component.status.pagingError
import dev.dimension.flare.ui.component.status.status
import dev.dimension.flare.ui.model.ClickContext
import dev.dimension.flare.ui.model.UiHashtag
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiState
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.onSuccess
import dev.dimension.flare.ui.presenter.home.SearchState
import dev.dimension.flare.ui.presenter.home.SearchSuggestionsPresenter
import dev.dimension.flare.ui.presenter.home.SearchSuggestionsState
import dev.dimension.flare.ui.presenter.invoke
import dev.dimension.flare.ui.theme.isLightTheme
import dev.dimension.flare.ui.theme.screenHorizontalPadding
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import androidx.compose.material3.SearchBarState as MaterialSearchBarState
import dev.dimension.flare.ui.component.Text as FlareText

internal val DockedSearchBarMaxWidth: Dp = 720.dp

internal fun shouldUseDockedSearchBar(isCompactScreen: Boolean): Boolean = !isCompactScreen

internal fun shouldSyncCollapsedSearchQuery(
    currentValue: SearchBarValue,
    targetValue: SearchBarValue,
): Boolean = currentValue == SearchBarValue.Collapsed && targetValue == SearchBarValue.Collapsed

internal fun resolveQueryAfterSearchBarCollapse(committedQuery: String): String = normalizeSearchQuery(committedQuery)

internal fun shouldShowClearSearchButton(draftQuery: CharSequence): Boolean = draftQuery.isNotEmpty()

internal fun shouldShowSearchAccountChipsInTopBar(
    isBigScreen: Boolean,
    canSwitchAccount: Boolean,
): Boolean = isBigScreen && canSwitchAccount

internal fun shouldShowRecentSuggestions(
    hasDraft: Boolean,
    hasRemoteSuggestions: Boolean,
): Boolean = !hasDraft || !hasRemoteSuggestions

internal fun shouldUseSurfaceForSearchTabBar(
    displayMode: TimelineDisplayMode,
    isLightTheme: Boolean,
    isCompactScreen: Boolean,
): Boolean = displayMode == TimelineDisplayMode.Plain && isLightTheme && isCompactScreen

@Composable
internal fun searchTabBarContainerColor(): Color =
    if (
        shouldUseSurfaceForSearchTabBar(
            displayMode = LocalTimelineAppearance.current.timelineDisplayMode,
            isLightTheme = isLightTheme(),
            isCompactScreen = isCompatScreen(),
        )
    ) {
        MaterialTheme.colorScheme.surface
    } else {
        MaterialTheme.colorScheme.background
    }

internal fun shouldShowSearchTabStrip(tabCount: Int): Boolean = tabCount > 1

internal fun shouldShowSearchFilterMenu(filterCount: Int): Boolean = filterCount > 1

internal fun shouldShowSearchTabBar(
    tabCount: Int,
    filterCount: Int,
): Boolean = shouldShowSearchTabStrip(tabCount) || shouldShowSearchFilterMenu(filterCount)

internal fun resolveSelectedSearchFilter(
    filters: List<SearchTabFilterOption>,
    selectedFilterId: String?,
): SearchTabFilterOption? = filters.firstOrNull { it.id == selectedFilterId } ?: filters.firstOrNull()

internal fun normalizeSearchQuery(raw: CharSequence): String = raw.toString().trim()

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

@Composable
internal fun SearchBar(
    state: SearchBarState,
    onSearch: (String) -> Unit,
    modifier: Modifier = Modifier,
    committedQuery: String = "",
    onClearSearch: (() -> Unit)? = null,
    canSearch: Boolean = true,
    accountType: AccountType? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    historyFloatingActionButton: @Composable (() -> Unit)? = null,
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    val uriHandler = LocalUriHandler.current
    val searchBarState = rememberSearchBarState()
    val scope = rememberCoroutineScope()
    LaunchedEffect(accountType) {
        if (accountType != null) {
            state.updateAccountType(accountType)
        }
    }
    LaunchedEffect(searchBarState.currentValue, searchBarState.targetValue, committedQuery) {
        if (
            shouldSyncCollapsedSearchQuery(
                currentValue = searchBarState.currentValue,
                targetValue = searchBarState.targetValue,
            )
        ) {
            state.setQuery(resolveQueryAfterSearchBarCollapse(committedQuery))
        }
    }
    SearchContent(
        state = state,
        canSearch = canSearch,
        onSearch = { rawQuery ->
            val normalized = normalizeSearchQuery(rawQuery)
            if (normalized.isEmpty()) {
                if (onClearSearch != null && resolveQueryAfterSearchBarCollapse(committedQuery).isNotEmpty()) {
                    onClearSearch()
                    scope.launch { searchBarState.animateToCollapsed() }
                    keyboardController?.hide()
                }
                return@SearchContent
            }
            if (!canSearch) return@SearchContent
            onSearch.invoke(normalized)
            state.setQuery(normalized)
            scope.launch { searchBarState.animateToCollapsed() }
            keyboardController?.hide()
        },
        onUserClick = { user ->
            state.recordSearchedProfile(user)
            user.onClicked(ClickContext(launcher = uriHandler::openUri))
            scope.launch { searchBarState.animateToCollapsed() }
            keyboardController?.hide()
        },
        searchBarState = searchBarState,
        onBack = {
            state.setQuery(resolveQueryAfterSearchBarCollapse(committedQuery))
            scope.launch { searchBarState.animateToCollapsed() }
            keyboardController?.hide()
        },
        onClearClick = {
            val isExpanded =
                searchBarState.currentValue == SearchBarValue.Expanded ||
                    searchBarState.targetValue == SearchBarValue.Expanded
            if (isExpanded) {
                state.setQuery("")
            } else if (onClearSearch != null) {
                onClearSearch()
            } else {
                state.setQuery("")
                scope.launch { searchBarState.animateToExpanded() }
            }
        },
        modifier = modifier,
        trailingIcon = trailingIcon,
        historyFloatingActionButton = historyFloatingActionButton,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchContent(
    state: SearchBarState,
    canSearch: Boolean,
    onSearch: (String) -> Unit,
    onUserClick: (UiProfile) -> Unit,
    searchBarState: MaterialSearchBarState,
    onBack: () -> Unit,
    onClearClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailingIcon: @Composable (() -> Unit)? = null,
    historyFloatingActionButton: @Composable (() -> Unit)? = null,
) {
    val queryTextState = state.queryTextState
    val trimmedQuery = normalizeSearchQuery(queryTextState.text)
    val useDocked = shouldUseDockedSearchBar(isCompactScreen = isCompatScreen())
    val showClearButton = shouldShowClearSearchButton(queryTextState.text)
    val resolvedTrailingIcon: (@Composable () -> Unit)? =
        if (showClearButton || trailingIcon != null) {
            {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (showClearButton) {
                        IconButton(onClick = onClearClick) {
                            FAIcon(
                                imageVector = FontAwesomeIcons.Solid.Xmark,
                                contentDescription = stringResource(R.string.clear_search),
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                    trailingIcon?.invoke()
                }
            }
        } else {
            null
        }
    val inputField =
        @Composable {
            SearchBarDefaults.InputField(
                searchBarState = searchBarState,
                textFieldState = queryTextState,
                onSearch = onSearch,
                modifier = Modifier.fillMaxWidth(),
                placeholder = {
                    Text(text = stringResource(R.string.discover_search_placeholder))
                },
                leadingIcon = {
                    AnimatedContent(
                        searchBarState.currentValue == SearchBarValue.Expanded,
                        transitionSpec = {
                            fadeIn() togetherWith fadeOut()
                        },
                    ) { expanded ->
                        if (expanded) {
                            BackButton(onBack = onBack)
                        } else {
                            FAIcon(
                                imageVector = FontAwesomeIcons.Solid.MagnifyingGlass,
                                contentDescription = null,
                            )
                        }
                    }
                },
                trailingIcon = resolvedTrailingIcon,
            )
        }
    if (useDocked) {
        val density = LocalDensity.current
        var collapsedWidthPx by remember { mutableIntStateOf(0) }
        Box(
            modifier =
                modifier
                    .windowInsetsPadding(SearchBarDefaults.windowInsets)
                    .padding(horizontal = screenHorizontalPadding, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            androidx.compose.material3.SearchBar(
                state = searchBarState,
                inputField = inputField,
                modifier =
                    Modifier
                        .widthIn(max = DockedSearchBarMaxWidth)
                        .fillMaxWidth()
                        .onSizeChanged { size ->
                            if (size.width > 0) {
                                collapsedWidthPx = size.width
                            }
                        },
            )
        }
        ExpandedDockedSearchBar(
            state = searchBarState,
            inputField = inputField,
            modifier =
                if (collapsedWidthPx > 0) {
                    Modifier.width(with(density) { collapsedWidthPx.toDp() })
                } else {
                    Modifier
                        .widthIn(max = DockedSearchBarMaxWidth)
                        .fillMaxWidth()
                },
            shadowElevation = 6.dp,
        ) {
            SearchSuggestionsBody(
                state = state,
                canSearch = canSearch,
                trimmedQuery = trimmedQuery,
                isDocked = true,
                onSearch = onSearch,
                onUserClick = onUserClick,
                historyFloatingActionButton = historyFloatingActionButton,
            )
        }
    } else {
        androidx.compose.material3.SearchBar(
            state = searchBarState,
            inputField = inputField,
            modifier =
                modifier
                    .windowInsetsPadding(SearchBarDefaults.windowInsets)
                    .padding(horizontal = screenHorizontalPadding, vertical = 8.dp),
        )
        ExpandedFullScreenSearchBar(
            state = searchBarState,
            inputField = inputField,
        ) {
            SearchSuggestionsBody(
                state = state,
                canSearch = canSearch,
                trimmedQuery = trimmedQuery,
                isDocked = false,
                onSearch = onSearch,
                onUserClick = onUserClick,
                historyFloatingActionButton = historyFloatingActionButton,
            )
        }
    }
}

@Composable
private fun SearchSuggestionsBody(
    state: SearchBarState,
    canSearch: Boolean,
    trimmedQuery: String,
    isDocked: Boolean,
    onSearch: (String) -> Unit,
    onUserClick: (UiProfile) -> Unit,
    historyFloatingActionButton: @Composable (() -> Unit)? = null,
) {
    Box(
        modifier =
            if (isDocked) {
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = if (historyFloatingActionButton != null) 160.dp else 0.dp)
            } else {
                Modifier
                    .fillMaxSize()
                    .imePadding()
            },
    ) {
        LazyColumn(
            modifier = if (isDocked) Modifier.fillMaxWidth() else Modifier.fillMaxSize(),
            contentPadding =
                PaddingValues(
                    bottom =
                        when {
                            historyFloatingActionButton != null -> 88.dp
                            isDocked -> 12.dp
                            else -> 16.dp
                        },
                ),
        ) {
            if (trimmedQuery.isEmpty()) {
                if (state.recentProfiles.isEmpty() && state.recentKeywords.isEmpty()) {
                    item(key = "empty_history") {
                        ListEmptyView(
                            modifier =
                                if (isDocked) {
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 48.dp)
                                } else {
                                    Modifier.fillParentMaxSize()
                                },
                            text =
                                stringResource(
                                    if (canSearch) R.string.empty_search_history else R.string.search_unavailable,
                                ),
                            icon =
                                if (canSearch) {
                                    FontAwesomeIcons.Solid.ClockRotateLeft
                                } else {
                                    FontAwesomeIcons.Solid.MagnifyingGlass
                                },
                        )
                    }
                } else {
                    if (state.recentProfiles.isNotEmpty()) {
                        item(key = "recent_profiles_header") {
                            SuggestionSectionHeader(
                                title = stringResource(R.string.search_recent_accounts),
                                onClearClick = state::clearSearchedProfiles,
                            )
                        }
                        items(
                            items = state.recentProfiles,
                            key = { "recent_profile:${it.key}" },
                        ) { profile ->
                            SearchSuggestionUserListItem(
                                user = profile,
                                onClick = { onUserClick(profile) },
                                onDelete = { state.deleteSearchedProfile(profile.key) },
                            )
                        }
                    }
                    if (state.recentKeywords.isNotEmpty()) {
                        item(key = "recent_keywords_header") {
                            SuggestionSectionHeader(
                                title = stringResource(R.string.search_recent_keywords),
                                onClearClick = state::clearKeywords,
                            )
                        }
                        items(
                            items = state.recentKeywords,
                            key = { "keyword:${it.keyword}" },
                        ) { item ->
                            SearchRecentKeywordListItem(
                                keyword = item.keyword,
                                canSearch = canSearch,
                                onClick = { onSearch(item.keyword) },
                                onDelete = { state.deleteKeyword(item.keyword) },
                            )
                        }
                    }
                }
            } else {
                item(key = "quick_search_action") {
                    ListItem(
                        modifier =
                            Modifier.clickable(enabled = canSearch) {
                                onSearch(trimmedQuery)
                            },
                        leadingContent = {
                            FAIcon(
                                imageVector = FontAwesomeIcons.Solid.MagnifyingGlass,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        elevation = ListItemDefaults.elevation(),
                        content = {
                            Text(
                                text =
                                    if (canSearch) {
                                        stringResource(R.string.search_for_query, trimmedQuery)
                                    } else {
                                        stringResource(R.string.search_unavailable)
                                    },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                    )
                }
                val hasRemoteSuggestions = state.suggestedHashtags.isNotEmpty() || state.suggestedUsers.isNotEmpty()
                val showRecentSections =
                    shouldShowRecentSuggestions(
                        hasDraft = true,
                        hasRemoteSuggestions = hasRemoteSuggestions,
                    )
                if (showRecentSections && state.recentProfiles.isNotEmpty()) {
                    item(key = "matched_profiles_header") {
                        SuggestionSectionHeader(title = stringResource(R.string.search_recent_accounts))
                    }
                    items(
                        items = state.recentProfiles,
                        key = { "matched_profile:${it.key}" },
                    ) { profile ->
                        SearchSuggestionUserListItem(
                            user = profile,
                            onClick = { onUserClick(profile) },
                            onDelete = { state.deleteSearchedProfile(profile.key) },
                        )
                    }
                }
                if (showRecentSections && state.recentKeywords.isNotEmpty()) {
                    item(key = "matched_keywords_header") {
                        SuggestionSectionHeader(title = stringResource(R.string.search_recent_keywords))
                    }
                    items(
                        items = state.recentKeywords,
                        key = { "matched_keyword:${it.keyword}" },
                    ) { item ->
                        SearchRecentKeywordListItem(
                            keyword = item.keyword,
                            canSearch = canSearch,
                            onClick = { onSearch(item.keyword) },
                            onDelete = { state.deleteKeyword(item.keyword) },
                        )
                    }
                }
                if (state.suggestedHashtags.isNotEmpty() || (state.isLoadingSuggestions && state.canSuggest)) {
                    item(key = "suggested_hashtags_header") {
                        SuggestionSectionHeader(
                            title = stringResource(R.string.search_hashtags),
                            isLoading = state.isLoadingSuggestions,
                        )
                    }
                    items(
                        items = state.suggestedHashtags,
                        key = { "suggested_hashtag:${it.hashtag}" },
                    ) { hashtag ->
                        val subtitle = formatHashtagSubtitle(hashtag)
                        ListItem(
                            modifier =
                                Modifier.clickable(enabled = canSearch) {
                                    onSearch(hashtag.searchContent.ifBlank { hashtag.hashtag })
                                },
                            leadingContent = {
                                FAIcon(
                                    imageVector = FontAwesomeIcons.Solid.Hashtag,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                            supportingContent =
                                subtitle?.let {
                                    {
                                        Text(
                                            text = it,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            elevation = ListItemDefaults.elevation(),
                            content = {
                                Text(
                                    text = hashtag.hashtag,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                        )
                    }
                }
                if (state.suggestedUsers.isNotEmpty()) {
                    item(key = "suggested_users_header") {
                        SuggestionSectionHeader(title = stringResource(R.string.search_users))
                    }
                    items(
                        items = state.suggestedUsers,
                        key = { "suggested_user:${it.key}" },
                    ) { user ->
                        SearchSuggestionUserListItem(
                            user = user,
                            onClick = { onUserClick(user) },
                        )
                    }
                }
            }
        }
        historyFloatingActionButton?.let { fab ->
            Box(
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 16.dp),
            ) {
                fab()
            }
        }
    }
}

@Composable
internal fun SearchAccountChipsRow(
    accounts: UiState<ImmutableList<UiProfile>>,
    selectedAccountKey: MicroBlogKey?,
    onSelectAccount: (UiProfile) -> Unit,
    modifier: Modifier = Modifier,
    bottomPadding: Dp = 4.dp,
) {
    accounts.onSuccess { accountList ->
        if (accountList.isNotEmpty()) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(horizontal = screenHorizontalPadding),
                modifier =
                    modifier
                        .fillMaxWidth()
                        .padding(bottom = bottomPadding),
            ) {
                items(
                    items = accountList,
                    key = { it.key.toString() },
                ) { profile ->
                    FilterChip(
                        selected = selectedAccountKey == profile.key,
                        onClick = { onSelectAccount(profile) },
                        label = {
                            Text(profile.handle.display)
                        },
                        leadingIcon = {
                            AvatarComponent(
                                data = profile.avatar,
                                size = 18.dp,
                            )
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun SuggestionSectionHeader(
    title: String,
    isLoading: Boolean = false,
    onClearClick: (() -> Unit)? = null,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (isLoading) {
            CircularProgressIndicator(
                modifier =
                    Modifier
                        .padding(start = 8.dp)
                        .size(16.dp),
                strokeWidth = 2.dp,
            )
        }
        Spacer(modifier = Modifier.weight(1f))
        if (onClearClick != null) {
            TextButton(onClick = onClearClick) {
                Text(text = stringResource(R.string.search_clear_all))
            }
        }
    }
}

@Composable
private fun SearchRecentKeywordListItem(
    keyword: String,
    canSearch: Boolean,
    onClick: () -> Unit,
    onDelete: () -> Unit,
) {
    ListItem(
        modifier = Modifier.clickable(enabled = canSearch, onClick = onClick),
        leadingContent = {
            FAIcon(
                imageVector = FontAwesomeIcons.Solid.ClockRotateLeft,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
        },
        trailingContent = {
            IconButton(onClick = onDelete) {
                FAIcon(
                    imageVector = FontAwesomeIcons.Solid.Xmark,
                    contentDescription = stringResource(R.string.delete),
                )
            }
        },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        elevation = ListItemDefaults.elevation(),
        content = {
            Text(
                text = keyword,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
    )
}

@Composable
private fun SearchSuggestionUserListItem(
    user: UiProfile,
    onClick: () -> Unit,
    onDelete: (() -> Unit)? = null,
) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        leadingContent = {
            AvatarComponent(
                data = user.avatar,
                size = 40.dp,
            )
        },
        supportingContent = {
            Text(
                text = user.handle.display,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        trailingContent =
            onDelete?.let { delete ->
                {
                    IconButton(onClick = delete) {
                        FAIcon(
                            imageVector = FontAwesomeIcons.Solid.Xmark,
                            contentDescription = stringResource(R.string.delete),
                        )
                    }
                }
            },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        elevation = ListItemDefaults.elevation(),
        content = {
            RichText(
                text = user.name,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SearchTabBar(
    state: SearchState,
    modifier: Modifier = Modifier,
    pillTabs: Boolean = LocalTimelineAppearance.current.timelineDisplayMode != TimelineDisplayMode.Plain,
) {
    if (!shouldShowSearchTabBar(state.tabs.size, state.selectedTabFilters.size)) return
    val showsTabStrip = shouldShowSearchTabStrip(state.tabs.size)
    val showsFilter = shouldShowSearchFilterMenu(state.selectedTabFilters.size)
    val selectedIndex = state.tabs.indexOfFirst { it.id == state.selectedTabId }
    val selectedFilter = resolveSelectedSearchFilter(state.selectedTabFilters, state.selectedFilterId)
    val containerColor = searchTabBarContainerColor()
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .background(containerColor),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = Modifier.weight(1f)) {
                if (showsTabStrip) {
                    SecondaryScrollableTabRow(
                        selectedTabIndex = selectedIndex.coerceAtLeast(0),
                        modifier = if (pillTabs) Modifier.padding(vertical = 8.dp) else Modifier,
                        containerColor = Color.Transparent,
                        edgePadding = if (pillTabs) screenHorizontalPadding else 4.dp,
                        minTabWidth = 48.dp,
                        divider = {},
                        indicator = {
                            if (selectedIndex >= 0) {
                                if (pillTabs) {
                                    TabRowIndicator(selectedIndex)
                                } else {
                                    TabRowDefaults.SecondaryIndicator(
                                        modifier = Modifier.tabIndicatorOffset(selectedIndex),
                                        height = 2.dp,
                                    )
                                }
                            }
                        },
                    ) {
                        state.tabs.forEachIndexed { index, tab ->
                            val selected = index == selectedIndex
                            if (pillTabs) {
                                PillTab(
                                    title = tab.title,
                                    selected = selected,
                                    onClick = { state.selectTab(tab.id) },
                                )
                            } else {
                                Tab(
                                    selected = selected,
                                    onClick = { state.selectTab(tab.id) },
                                    selectedContentColor = MaterialTheme.colorScheme.onSurface,
                                    unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    text = {
                                        FlareText(
                                            text = tab.title,
                                            style =
                                                MaterialTheme.typography.bodyMedium.copy(
                                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                                ),
                                        )
                                    },
                                )
                            }
                        }
                    }
                }
            }
            if (showsFilter && selectedFilter != null) {
                var expanded by remember(state.selectedTabId) { mutableStateOf(false) }
                Box(modifier = Modifier.padding(horizontal = 8.dp)) {
                    TextButton(onClick = { expanded = true }) {
                        FlareText(
                            text = selectedFilter.title,
                            modifier = Modifier.widthIn(max = 112.dp),
                        )
                        FAIcon(
                            imageVector = FontAwesomeIcons.Solid.ChevronDown,
                            contentDescription = stringResource(R.string.search_filter),
                            modifier = Modifier.padding(start = 6.dp).size(10.dp),
                        )
                    }
                    FlareDropdownMenu(
                        expanded = expanded,
                        onDismissRequest = { expanded = false },
                    ) {
                        state.selectedTabFilters.forEach { option ->
                            DropdownMenuItem(
                                text = { FlareText(text = option.title) },
                                trailingIcon =
                                    if (option.id == selectedFilter.id) {
                                        {
                                            FAIcon(
                                                imageVector = FontAwesomeIcons.Solid.Check,
                                                contentDescription = null,
                                                modifier = Modifier.size(12.dp),
                                            )
                                        }
                                    } else {
                                        null
                                    },
                                onClick = {
                                    state.selectFilter(option.id)
                                    expanded = false
                                },
                            )
                        }
                    }
                }
            }
        }
        if (!pillTabs) {
            HorizontalDivider()
        }
    }
}

internal fun LazyStaggeredGridScope.searchContent(
    state: SearchState,
    showControls: Boolean = true,
    onSelectHashtag: (String) -> Unit = state::search,
    onUserClick: (UiProfile) -> Unit = { state.recordSelectedUserByKey(it.key) },
) {
    if (showControls && shouldShowSearchTabBar(state.tabs.size, state.selectedTabFilters.size)) {
        item(key = "search_controls", span = StaggeredGridItemSpan.FullLine) {
            SearchTabBar(state = state)
        }
    }
    if (state.isSearchUnavailable || state.isSelectedTabEmpty) {
        item(key = "search_empty", span = StaggeredGridItemSpan.FullLine) {
            ListEmptyView(
                modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                text = stringResource(if (state.isSearchUnavailable) R.string.search_unavailable else R.string.empty_search_results),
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
        items(
            count = itemCount,
        ) { index ->
            val user = get(index)
            val uriHandler = LocalUriHandler.current
            AdaptiveCard(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .let { cardModifier ->
                            if (user != null) {
                                cardModifier.clickable {
                                    onUserClick(user)
                                    user.onClicked(ClickContext(launcher = uriHandler::openUri))
                                }
                            } else {
                                cardModifier
                            }
                        },
                index = index,
                totalCount = itemCount,
                respectTimelineMode = true,
            ) {
                if (user == null) {
                    UserPlaceholder(modifier = Modifier.padding(12.dp))
                } else {
                    SearchUserCardContent(
                        user = user,
                        onOpenUser = {
                            onUserClick(user)
                            user.onClicked(ClickContext(launcher = uriHandler::openUri))
                        },
                    )
                }
            }
        }
        appendStateUI(this)
    }
    pagingError(users)
    users.onLoading {
        val placeholderCount = 10
        items(placeholderCount) { index ->
            AdaptiveCard(
                index = index,
                totalCount = placeholderCount,
                respectTimelineMode = true,
            ) {
                UserPlaceholder(modifier = Modifier.padding(12.dp))
            }
        }
    }
}

@Composable
private fun SearchUserCardContent(
    user: UiProfile,
    onOpenUser: () -> Unit,
) {
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(12.dp),
    ) {
        CommonStatusHeaderComponent(
            data = user,
            onUserClick = { onOpenUser() },
        )
        val description = user.visibleDescriptions(showOriginal = false).firstOrNull()?.takeUnless { it.isEmpty }
        if (description != null) {
            Spacer(modifier = Modifier.height(6.dp))
            RichText(
                text = description,
                textStyle = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun LazyStaggeredGridScope.searchHashtags(
    hashtags: PagingState<UiHashtag>,
    onSelectHashtag: (String) -> Unit,
) {
    hashtags.onSuccess {
        items(
            count = itemCount,
        ) { index ->
            val hashtag = get(index)
            AdaptiveCard(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .let { cardModifier ->
                            if (hashtag != null) {
                                cardModifier.clickable {
                                    onSelectHashtag(hashtag.searchContent.ifBlank { hashtag.hashtag })
                                }
                            } else {
                                cardModifier
                            }
                        },
                index = index,
                totalCount = itemCount,
                respectTimelineMode = true,
            ) {
                if (hashtag == null) {
                    ListItem(
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        content = {
                            Text(
                                text = "#hashtag",
                                modifier = Modifier.placeholder(true),
                            )
                        },
                    )
                } else {
                    val subtitle = formatHashtagSubtitle(hashtag)
                    ListItem(
                        leadingContent = {
                            FAIcon(
                                imageVector = FontAwesomeIcons.Solid.Hashtag,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        supportingContent =
                            subtitle?.let {
                                {
                                    Text(
                                        text = it,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        content = {
                            Text(
                                text = hashtag.hashtag,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                    )
                }
            }
        }
        appendStateUI(this)
    }
    pagingError(hashtags)
    hashtags.onLoading {
        val placeholderCount = 10
        items(placeholderCount) { index ->
            AdaptiveCard(
                index = index,
                totalCount = placeholderCount,
                respectTimelineMode = true,
            ) {
                ListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    content = {
                        Text(
                            text = "#hashtag",
                            modifier = Modifier.placeholder(true),
                        )
                    },
                )
            }
        }
    }
}

@Composable
internal fun searchBarPresenter(
    initialQuery: String = "",
    accountType: AccountType = AccountType.Guest,
): SearchBarState {
    val suggestionsState =
        remember {
            SearchSuggestionsPresenter(initialAccountType = accountType)
        }.invoke()
    val queryTextState = rememberTextFieldState(initialText = initialQuery)
    LaunchedEffect(initialQuery) {
        if (initialQuery.isNotBlank()) {
            suggestionsState.recordKeyword(initialQuery)
        }
    }
    LaunchedEffect(accountType) {
        suggestionsState.updateAccountType(accountType)
    }
    LaunchedEffect(queryTextState) {
        snapshotFlow { queryTextState.text.toString() }
            .distinctUntilChanged()
            .collect(suggestionsState::updateDraftQuery)
    }
    return createSearchBarState(suggestionsState, queryTextState)
}

internal fun createSearchBarState(
    suggestionsState: SearchSuggestionsState,
    queryTextState: TextFieldState,
): SearchBarState =
    object :
        SearchBarState,
        SearchSuggestionsState by suggestionsState {
        override val queryTextState: TextFieldState
            get() = queryTextState

        override fun setQuery(query: String) {
            if (queryTextState.text.toString() == query) return
            queryTextState.edit {
                delete(0, queryTextState.text.length)
                append(query)
            }
        }
    }

internal interface SearchBarState : SearchSuggestionsState {
    val queryTextState: TextFieldState

    fun setQuery(query: String)
}

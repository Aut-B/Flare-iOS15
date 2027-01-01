package dev.dimension.flare.ui.screen.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import compose.icons.FontAwesomeIcons
import compose.icons.fontawesomeicons.Solid
import compose.icons.fontawesomeicons.solid.MagnifyingGlass
import compose.icons.fontawesomeicons.solid.Robot
import compose.icons.fontawesomeicons.solid.User
import dev.dimension.flare.R
import dev.dimension.flare.common.isEmpty
import dev.dimension.flare.common.isLoading
import dev.dimension.flare.common.isRefreshing
import dev.dimension.flare.common.isSuccess
import dev.dimension.flare.common.onSuccess
import dev.dimension.flare.data.datasource.microblog.SearchTabKind
import dev.dimension.flare.data.model.TimelineDisplayMode
import dev.dimension.flare.ui.common.items
import dev.dimension.flare.ui.common.plus
import dev.dimension.flare.ui.component.AvatarComponent
import dev.dimension.flare.ui.component.FAIcon
import dev.dimension.flare.ui.component.FlareDropdownMenu
import dev.dimension.flare.ui.component.FlareScaffold
import dev.dimension.flare.ui.component.LocalTimelineAppearance
import dev.dimension.flare.ui.component.RefreshContainer
import dev.dimension.flare.ui.component.SearchAccountChipsRow
import dev.dimension.flare.ui.component.SearchBar
import dev.dimension.flare.ui.component.SearchBarState
import dev.dimension.flare.ui.component.SearchTabBar
import dev.dimension.flare.ui.component.formatHashtagSubtitle
import dev.dimension.flare.ui.component.normalizeSearchQuery
import dev.dimension.flare.ui.component.placeholder
import dev.dimension.flare.ui.component.platform.isBigScreen
import dev.dimension.flare.ui.component.searchBarPresenter
import dev.dimension.flare.ui.component.searchContent
import dev.dimension.flare.ui.component.searchTabBarContainerColor
import dev.dimension.flare.ui.component.shouldShowSearchAccountChipsInTopBar
import dev.dimension.flare.ui.component.shouldShowSearchTabBar
import dev.dimension.flare.ui.component.status.AdaptiveOutlinedCard
import dev.dimension.flare.ui.component.status.CommonStatusHeaderComponent
import dev.dimension.flare.ui.component.status.CompactGalleryRecommendationGridCells
import dev.dimension.flare.ui.component.status.LazyStatusVerticalStaggeredGrid
import dev.dimension.flare.ui.component.status.ListEmptyView
import dev.dimension.flare.ui.component.status.UserPlaceholder
import dev.dimension.flare.ui.component.status.pagingError
import dev.dimension.flare.ui.component.status.status
import dev.dimension.flare.ui.model.onSuccess
import dev.dimension.flare.ui.presenter.home.DiscoverPresenter
import dev.dimension.flare.ui.presenter.home.DiscoverState
import dev.dimension.flare.ui.presenter.home.SearchState
import dev.dimension.flare.ui.presenter.home.rememberDiscoverSearchState
import dev.dimension.flare.ui.presenter.invoke
import dev.dimension.flare.ui.theme.screenHorizontalPadding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import moe.tlaster.precompose.molecule.producePresenter

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DiscoverScreen(onAskAiClick: (String?) -> Unit) {
    val state by producePresenter("discover") { discoverPresenter() }
    val lazyListState = rememberLazyStaggeredGridState()
    val isBigScreen = isBigScreen()
    val showAskAi = LocalTimelineAppearance.current.aiConfig.agent
    RegisterTabCallback(
        lazyListState = lazyListState,
        onRefresh = {
            state.refresh()
        },
    )
    BackHandler(enabled = state.isInSearchMode) {
        state.clearSearch()
    }
    FlareScaffold(
        topBar = {
            val showAccountChips =
                shouldShowSearchAccountChipsInTopBar(
                    isBigScreen = isBigScreen,
                    canSwitchAccount = state.canSwitchAccount,
                )
            val showSearchTabBar =
                state.isInSearchMode &&
                    shouldShowSearchTabBar(
                        tabCount = state.searchState.tabs.size,
                        filterCount = state.searchState.selectedTabFilters.size,
                    )
            val topBarContainerColor = searchTabBarContainerColor()
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .let {
                            if (showSearchTabBar || showAccountChips) it.background(topBarContainerColor) else it
                        },
            ) {
                SearchBar(
                    state = state,
                    committedQuery = state.searchState.query,
                    onClearSearch = {
                        state.clearSearch()
                    },
                    canSearch = state.canSearch,
                    accountType = state.selectedAccountType,
                    onSearch = {
                        state.commitSearch(it)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    trailingIcon =
                        if (!isBigScreen && (state.selectedAccount != null || state.canSwitchAccount)) {
                            {
                                state.accounts.onSuccess { accounts ->
                                    var showMenu by remember { mutableStateOf(false) }
                                    val account = state.selectedAccount
                                    IconButton(onClick = { if (state.canSwitchAccount) showMenu = true }) {
                                        if (account != null) {
                                            AvatarComponent(
                                                data = account.avatar,
                                                contentDescription =
                                                    stringResource(
                                                        R.string.select_account_current,
                                                        account.handle.display,
                                                    ),
                                            )
                                        } else {
                                            FAIcon(
                                                FontAwesomeIcons.Solid.User,
                                                contentDescription = stringResource(R.string.home_tab_discover_title),
                                            )
                                        }
                                    }
                                    FlareDropdownMenu(
                                        expanded = showMenu,
                                        onDismissRequest = { showMenu = false },
                                    ) {
                                        accounts.forEach { profile ->
                                            DropdownMenuItem(
                                                text = { Text(profile.handle.display) },
                                                leadingIcon = { AvatarComponent(data = profile.avatar, size = 18.dp) },
                                                onClick = {
                                                    state.setAccount(profile)
                                                    showMenu = false
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        } else {
                            null
                        },
                    historyFloatingActionButton =
                        if (showAskAi) {
                            {
                                ExtendedFloatingActionButton(
                                    onClick = {
                                        onAskAiClick(
                                            state.queryTextState
                                                .text
                                                .toString()
                                                .trim()
                                                .takeIf { it.isNotEmpty() },
                                        )
                                    },
                                    icon = {
                                        FAIcon(
                                            imageVector = FontAwesomeIcons.Solid.Robot,
                                            contentDescription = null,
                                        )
                                    },
                                    text = {
                                        Text(text = stringResource(id = R.string.ask_ai))
                                    },
                                )
                            }
                        } else {
                            null
                        },
                )
                if (showAccountChips) {
                    SearchAccountChipsRow(
                        accounts = state.accounts,
                        selectedAccountKey = state.selectedAccountKey,
                        onSelectAccount = state::setAccount,
                        bottomPadding = if (showSearchTabBar) 0.dp else 4.dp,
                    )
                }
                if (state.isInSearchMode) {
                    SearchTabBar(state = state.searchState)
                }
            }
        },
    ) { contentPadding ->
        RefreshContainer(
            modifier =
                Modifier
                    .fillMaxSize(),
            indicatorPadding = contentPadding,
            isRefreshing = state.refreshing,
            onRefresh = state::refresh,
            content = {
                if (state.isInSearchMode && state.selectedTabKind == SearchTabKind.Gallery) {
                    LazyVerticalStaggeredGrid(
                        columns = CompactGalleryRecommendationGridCells,
                        state = lazyListState,
                        contentPadding =
                            contentPadding +
                                PaddingValues(
                                    start = screenHorizontalPadding,
                                    end = screenHorizontalPadding,
                                    top = 8.dp,
                                    bottom = 8.dp,
                                ),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalItemSpacing = 8.dp,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        searchContent(
                            state = state.searchState,
                            showControls = false,
                            onSelectHashtag = state::commitSearch,
                            onUserClick = { state.searchState.recordSelectedUserByKey(it.key) },
                        )
                    }
                } else {
                    LazyStatusVerticalStaggeredGrid(
                        state = lazyListState,
                        contentPadding = contentPadding,
                    ) {
                        if (state.isInSearchMode) {
                            searchContent(
                                state = state.searchState,
                                showControls = false,
                                onSelectHashtag = state::commitSearch,
                                onUserClick = { state.searchState.recordSelectedUserByKey(it.key) },
                            )
                        } else {
                            if (state.hasNoRecommendations) {
                                item(span = StaggeredGridItemSpan.FullLine) {
                                    ListEmptyView(
                                        modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                                        text = stringResource(R.string.empty_discover),
                                        icon = FontAwesomeIcons.Solid.MagnifyingGlass,
                                    )
                                }
                            }
                            if (state.users.isLoading || state.users.isSuccess()) {
                                item(
                                    span = StaggeredGridItemSpan.FullLine,
                                ) {
                                    ListItem(
                                        colors =
                                            ListItemDefaults
                                                .colors(
                                                    containerColor = Color.Transparent,
                                                ),
                                        elevation = ListItemDefaults.elevation(),
                                        content = {
                                            Text(text = stringResource(R.string.discover_users))
                                        },
                                    )
                                }
                                item(
                                    span = StaggeredGridItemSpan.FullLine,
                                ) {
                                    LazyRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier =
                                            Modifier
                                                .let {
                                                    if (!isBigScreen &&
                                                        LocalTimelineAppearance.current.timelineDisplayMode == TimelineDisplayMode.Plain
                                                    ) {
                                                        it.padding(horizontal = screenHorizontalPadding)
                                                    } else {
                                                        it
                                                    }
                                                },
                                    ) {
                                        items(
                                            state.users,
                                            loadingContent = {
                                                AdaptiveOutlinedCard(
                                                    modifier =
                                                        Modifier
                                                            .width(256.dp),
                                                ) {
                                                    UserPlaceholder(
                                                        modifier = Modifier.padding(8.dp),
                                                    )
                                                }
                                            },
                                        ) { item ->
                                            AdaptiveOutlinedCard(
                                                modifier =
                                                    Modifier
                                                        .width(256.dp),
                                            ) {
                                                CommonStatusHeaderComponent(
                                                    modifier = Modifier.padding(8.dp),
                                                    data = item,
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            pagingError(state.users)
                            state.hashtags.onSuccess {
                                item(
                                    span = StaggeredGridItemSpan.FullLine,
                                ) {
                                    ListItem(
                                        colors =
                                            ListItemDefaults
                                                .colors(
                                                    containerColor = Color.Transparent,
                                                ),
                                        elevation = ListItemDefaults.elevation(),
                                        content = {
                                            Text(text = stringResource(R.string.discover_hashtags))
                                        },
                                    )
                                }
                                item(
                                    span = StaggeredGridItemSpan.FullLine,
                                ) {
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                        modifier =
                                            Modifier
                                                .let {
                                                    if (!isBigScreen &&
                                                        LocalTimelineAppearance.current.timelineDisplayMode == TimelineDisplayMode.Plain
                                                    ) {
                                                        it.padding(horizontal = screenHorizontalPadding)
                                                    } else {
                                                        it
                                                    }
                                                },
                                    ) {
                                        repeat(
                                            itemCount,
                                        ) {
                                            val hashtag = get(it)
                                            AdaptiveOutlinedCard(
                                                modifier =
                                                    Modifier
                                                        .clickable(enabled = state.canSearch && hashtag != null) {
                                                            hashtag?.searchContent?.let { query ->
                                                                state.commitSearch(query)
                                                            }
                                                        },
                                            ) {
                                                Column(
                                                    modifier =
                                                        Modifier
                                                            .padding(horizontal = 10.dp, vertical = 8.dp),
                                                ) {
                                                    if (hashtag != null) {
                                                        Text(
                                                            text = hashtag.hashtag,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                        )
                                                        val subtitle = formatHashtagSubtitle(hashtag)
                                                        if (subtitle != null) {
                                                            Text(
                                                                text = subtitle,
                                                                style = MaterialTheme.typography.labelSmall,
                                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis,
                                                            )
                                                        }
                                                    } else {
                                                        Text(
                                                            text = "Lorem Ipsum is simply dummy text",
                                                            modifier =
                                                                Modifier.placeholder(
                                                                    true,
                                                                ),
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            pagingError(state.hashtags)
                            if (!state.status.isEmpty) {
                                item(span = StaggeredGridItemSpan.FullLine) {
                                    ListItem(
                                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                        elevation = ListItemDefaults.elevation(),
                                        content = { Text(text = stringResource(R.string.discover_status)) },
                                    )
                                }
                                status(state.status)
                            }
                        }
                    }
                }
            },
        )
    }
}

@Composable
private fun discoverPresenter(): DiscoverScreenState {
    val scope = rememberCoroutineScope()
    val state = remember { DiscoverPresenter() }.invoke()
    val searchState = rememberDiscoverSearchState(state)
    val searchBarState = searchBarPresenter(accountType = state.selectedAccountType)
    return createDiscoverScreenState(
        discoverState = state,
        searchBarState = searchBarState,
        searchState = searchState,
        scope = scope,
    )
}

internal interface DiscoverScreenState :
    DiscoverState,
    SearchBarState {
    val searchState: SearchState
    val isInSearchMode: Boolean
    val selectedTabKind: SearchTabKind?
    val refreshing: Boolean

    fun selectTab(tabId: String)

    fun selectFilter(filterId: String)

    fun refresh()

    fun commitSearch(new: String)

    fun clearSearch()
}

internal fun createDiscoverScreenState(
    discoverState: DiscoverState,
    searchBarState: SearchBarState,
    searchState: SearchState,
    scope: CoroutineScope,
): DiscoverScreenState =
    object :
        DiscoverScreenState,
        DiscoverState by discoverState,
        SearchBarState by searchBarState {
        override val searchState: SearchState
            get() = searchState

        override val isInSearchMode: Boolean
            get() = searchState.searching

        override val selectedTabKind: SearchTabKind?
            get() = searchState.selectedTabKind

        override val refreshing: Boolean
            get() =
                if (!isInSearchMode) {
                    discoverState.users.isRefreshing ||
                        discoverState.status.isRefreshing ||
                        discoverState.hashtags.isRefreshing
                } else {
                    searchState.isRefreshing
                }

        override fun selectTab(tabId: String) {
            searchState.selectTab(tabId)
        }

        override fun selectFilter(filterId: String) {
            searchState.selectFilter(filterId)
        }

        override fun refresh() {
            if (!discoverState.isAccountReady) return
            if (isInSearchMode) {
                scope.launch { searchState.refreshSuspend() }
            } else {
                scope.launch { discoverState.refreshSuspend() }
            }
        }

        override fun commitSearch(new: String) {
            val normalized = normalizeSearchQuery(new)
            if (normalized.isEmpty()) {
                clearSearch()
                return
            }
            searchBarState.setQuery(normalized)
            searchBarState.recordKeyword(normalized)
            searchState.search(normalized)
        }

        override fun clearSearch() {
            searchBarState.setQuery("")
            searchState.search("")
        }
    }

package dev.dimension.flare.ui.screen.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import compose.icons.FontAwesomeIcons
import compose.icons.fontawesomeicons.Solid
import compose.icons.fontawesomeicons.solid.Robot
import dev.dimension.flare.R
import dev.dimension.flare.data.datasource.microblog.SearchTabKind
import dev.dimension.flare.model.AccountType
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
import dev.dimension.flare.ui.component.normalizeSearchQuery
import dev.dimension.flare.ui.component.platform.isBigScreen
import dev.dimension.flare.ui.component.searchBarPresenter
import dev.dimension.flare.ui.component.searchContent
import dev.dimension.flare.ui.component.searchTabBarContainerColor
import dev.dimension.flare.ui.component.shouldShowSearchAccountChipsInTopBar
import dev.dimension.flare.ui.component.shouldShowSearchTabBar
import dev.dimension.flare.ui.component.status.CompactGalleryRecommendationGridCells
import dev.dimension.flare.ui.component.status.LazyStatusVerticalStaggeredGrid
import dev.dimension.flare.ui.model.onSuccess
import dev.dimension.flare.ui.model.takeSuccess
import dev.dimension.flare.ui.presenter.home.SearchPresenter
import dev.dimension.flare.ui.presenter.home.SearchState
import dev.dimension.flare.ui.presenter.invoke
import dev.dimension.flare.ui.theme.screenHorizontalPadding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import moe.tlaster.precompose.molecule.producePresenter

@Composable
internal fun SearchScreen(
    initialQuery: String,
    accountType: AccountType,
    onAskAiClick: (String?) -> Unit,
) {
    val state by producePresenter("search_${accountType}_$initialQuery") {
        presenter(
            accountType,
            initialQuery,
        )
    }
    val lazyListState = rememberLazyStaggeredGridState()
    val isBigScreen = isBigScreen()
    val showAskAi = LocalTimelineAppearance.current.aiConfig.agent
    RegisterTabCallback(
        lazyListState = lazyListState,
        onRefresh = {
            state.refresh()
        },
    )
    FlareScaffold(
        topBar = {
            val accountsCount =
                state.searchState.accounts
                    .takeSuccess()
                    ?.size
                    ?: 0
            val showAccountChips =
                shouldShowSearchAccountChipsInTopBar(
                    isBigScreen = isBigScreen,
                    canSwitchAccount = accountsCount > 1,
                )
            val showSearchTabBar =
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
                    canSearch = !state.searchState.isSearchUnavailable,
                    accountType = state.searchState.selectedAccountType,
                    onSearch = {
                        state.commitSearch(it)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    trailingIcon =
                        state.searchState.selectedAccount?.let { account ->
                            if (!isBigScreen) {
                                {
                                    state.searchState.accounts.onSuccess { accounts ->
                                        var showMenu by remember { mutableStateOf(false) }
                                        IconButton(
                                            onClick = {
                                                if (accounts.size > 1) {
                                                    showMenu = true
                                                }
                                            },
                                        ) {
                                            AvatarComponent(
                                                data = account.avatar,
                                                contentDescription =
                                                    stringResource(
                                                        R.string.select_account_current,
                                                        account.handle.display,
                                                    ),
                                            )
                                        }
                                        FlareDropdownMenu(
                                            expanded = showMenu,
                                            onDismissRequest = { showMenu = false },
                                        ) {
                                            accounts.forEach { profile ->
                                                DropdownMenuItem(
                                                    text = {
                                                        Text(profile.handle.display)
                                                    },
                                                    leadingIcon = {
                                                        AvatarComponent(
                                                            data = profile.avatar,
                                                            size = 18.dp,
                                                        )
                                                    },
                                                    onClick = {
                                                        state.searchState.setAccount(profile)
                                                        showMenu = false
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                            } else {
                                null
                            }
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
                        accounts = state.searchState.accounts,
                        selectedAccountKey = state.searchState.selectedAccount?.key,
                        onSelectAccount = state.searchState::setAccount,
                        bottomPadding = if (showSearchTabBar) 0.dp else 4.dp,
                    )
                }
                SearchTabBar(state = state.searchState)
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
                if (state.selectedTabKind == SearchTabKind.Gallery) {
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
                        searchContent(
                            state = state.searchState,
                            showControls = false,
                            onSelectHashtag = state::commitSearch,
                            onUserClick = { state.searchState.recordSelectedUserByKey(it.key) },
                        )
                    }
                }
            },
        )
    }
}

@Composable
private fun presenter(
    accountType: AccountType,
    initialQuery: String,
): SearchScreenState {
    val scope = rememberCoroutineScope()
    val searchState =
        remember(initialQuery, accountType) {
            SearchPresenter(accountType = accountType, initialQuery)
        }.invoke()
    val searchBarState =
        searchBarPresenter(
            initialQuery = initialQuery,
            accountType = searchState.selectedAccountType,
        )
    return createSearchScreenState(
        searchBarState = searchBarState,
        searchState = searchState,
        scope = scope,
    )
}

internal interface SearchScreenState : SearchBarState {
    val searchState: SearchState
    val selectedTabKind: SearchTabKind?
    val refreshing: Boolean

    fun selectTab(tabId: String)

    fun selectFilter(filterId: String)

    fun refresh()

    fun commitSearch(new: String)
}

internal fun createSearchScreenState(
    searchBarState: SearchBarState,
    searchState: SearchState,
    scope: CoroutineScope,
): SearchScreenState =
    object :
        SearchScreenState,
        SearchBarState by searchBarState {
        override val searchState: SearchState
            get() = searchState

        override val selectedTabKind: SearchTabKind?
            get() = searchState.selectedTabKind

        override val refreshing: Boolean
            get() = searchState.isRefreshing

        override fun selectTab(tabId: String) {
            searchState.selectTab(tabId)
        }

        override fun selectFilter(filterId: String) {
            searchState.selectFilter(filterId)
        }

        override fun refresh() {
            scope.launch { searchState.refreshSuspend() }
        }

        override fun commitSearch(new: String) {
            val normalized = normalizeSearchQuery(new)
            if (normalized.isEmpty()) return
            searchBarState.setQuery(normalized)
            searchBarState.recordKeyword(normalized)
            searchState.search(normalized)
        }
    }

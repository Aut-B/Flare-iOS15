package dev.dimension.flare.ui.presenter.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.paging.Pager
import androidx.paging.cachedIn
import dev.dimension.flare.common.Locale
import dev.dimension.flare.common.PagingState
import dev.dimension.flare.common.collectAsPagingItems
import dev.dimension.flare.common.combineLatestFlowLists
import dev.dimension.flare.common.isEmpty
import dev.dimension.flare.common.isRefreshing
import dev.dimension.flare.common.refreshSuspend
import dev.dimension.flare.common.toPagingState
import dev.dimension.flare.data.datasource.microblog.MicroblogDataSource
import dev.dimension.flare.data.datasource.microblog.SearchTab
import dev.dimension.flare.data.datasource.microblog.SearchTabFilterOption
import dev.dimension.flare.data.datasource.microblog.SearchTabKind
import dev.dimension.flare.data.datasource.microblog.accountKeyOrNull
import dev.dimension.flare.data.datasource.microblog.accountProfileFlow
import dev.dimension.flare.data.datasource.microblog.capabilities
import dev.dimension.flare.data.datasource.microblog.paging.RemoteLoader
import dev.dimension.flare.data.datasource.microblog.paging.toPagingSource
import dev.dimension.flare.data.datasource.microblog.pagingConfig
import dev.dimension.flare.data.model.IconType
import dev.dimension.flare.data.repository.AccountRepository
import dev.dimension.flare.data.repository.SearchProfileHistoryRepository
import dev.dimension.flare.data.repository.accountServiceFlow
import dev.dimension.flare.data.repository.allAccountServicesFlow
import dev.dimension.flare.di.koinInject
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.model.PlatformSpec
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.UiHandle
import dev.dimension.flare.ui.model.UiHashtag
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiState
import dev.dimension.flare.ui.model.UiText
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.collectAsUiState
import dev.dimension.flare.ui.model.map
import dev.dimension.flare.ui.model.takeSuccess
import dev.dimension.flare.ui.model.toUiImage
import dev.dimension.flare.ui.presenter.PresenterBase
import dev.dimension.flare.ui.render.toUiPlainText
import dev.dimension.flare.web.shared.WebIgnore
import dev.dimension.flare.web.shared.WebPresenter
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlin.native.HiddenFromObjC

@HiddenFromObjC
@Composable
public fun rememberDiscoverSearchState(discover: DiscoverState): SearchState {
    var committedQuery by remember { mutableStateOf("") }
    var selectedTabId by remember { mutableStateOf<String?>(null) }
    val selectedFiltersByTab = remember { mutableStateMapOf<String, String>() }
    val state =
        key(discover.selectedAccountType, discover.isAccountReady) {
            remember {
                SearchPresenter(
                    accountType = discover.selectedAccountType,
                    initialQuery = if (discover.isAccountReady) committedQuery else "",
                    initialTabId = selectedTabId,
                    initialFilterId = selectedTabId?.let { selectedFiltersByTab[it] },
                )
            }.body()
        }
    return object : SearchState by state {
        override val query = committedQuery
        override val searching = committedQuery.isNotEmpty()

        override fun search(query: String) {
            committedQuery = query
            discover.setSearchActive(query.isNotEmpty())
            if (discover.isAccountReady) state.search(query)
        }

        override fun selectTab(tabId: String) {
            selectedTabId = tabId
            state.selectTab(tabId)
        }

        override fun selectFilter(filterId: String) {
            val activeTabId = state.selectedTabId ?: selectedTabId
            if (activeTabId != null) {
                selectedFiltersByTab[activeTabId] = filterId
            }
            state.selectFilter(filterId)
        }
    }
}

@Immutable
public data class SearchTabDescriptor(
    public val id: String,
    public val title: UiText,
    public val kind: SearchTabKind,
    public val filters: ImmutableList<SearchTabFilterOption> = persistentListOf(),
    public val selectedFilterId: String? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
@WebPresenter("search")
public class SearchPresenter(
    private val accountType: AccountType,
    private val initialQuery: String = "",
    private val initialTabId: String? = null,
    private val initialFilterId: String? = null,
) : PresenterBase<SearchState>() {
    private val accountRepository: AccountRepository by koinInject()
    private val searchProfileHistoryRepository: SearchProfileHistoryRepository by koinInject()
    private val selectedAccountKeyFlow = MutableStateFlow(accountType.toSearchSelectionKeyOrNull())

    private val guestSourcesFlow by lazy {
        accountRepository.platformRegistry.platforms
            .map { specs -> specs.mapNotNull { it.guestSearchSourceOrNull() } }
    }

    private val accountsFlow by lazy {
        combine(allAccountServicesFlow(accountRepository), guestSourcesFlow, selectedAccountKeyFlow) { sources, guestSources, selectedKey ->
            val matchingAccounts =
                sources.filter { dataSource ->
                    val canSearch =
                        dataSource.capabilities
                            .search
                            ?.canSearch == true
                    canSearch || (selectedKey != null && dataSource.accountKeyOrNull == selectedKey)
                }
            val matchingGuests =
                guestSources.filter { guest ->
                    val canSearch =
                        guest.dataSource
                            .capabilities
                            .search
                            ?.canSearch == true
                    canSearch || selectedKey == guest.key
                }
            matchingAccounts to matchingGuests
        }.distinctUntilChanged()
            .flatMapLatest { (sources, guestSources) ->
                val defaultAccountType =
                    sources
                        .firstNotNullOfOrNull { source ->
                            source.accountKeyOrNull?.takeIf {
                                source.capabilities
                                    .search
                                    ?.canSearch == true
                            }
                        }?.let { AccountType.Specific(it) }
                        ?: guestSources
                            .firstOrNull { guest ->
                                guest.dataSource
                                    .capabilities
                                    .search
                                    ?.canSearch == true
                            }?.accountType
                        ?: AccountType.Guest
                val guestProfiles = guestSources.map { it.profile }.toImmutableList()
                val profileFlows = sources.mapNotNull { it.accountProfileFlow() }
                if (profileFlows.isEmpty()) {
                    flowOf(SearchAccounts(defaultAccountType, guestProfiles))
                } else {
                    flowOf(profileFlows)
                        .combineLatestFlowLists()
                        .map { profiles ->
                            SearchAccounts(
                                defaultAccountType,
                                (profiles.mapNotNull { it.takeSuccess() } + guestProfiles).toImmutableList(),
                            )
                        }.onStart { emit(SearchAccounts(defaultAccountType, guestProfiles)) }
                }
            }
    }

    private data class SearchAccounts(
        val defaultAccountType: AccountType,
        val profiles: ImmutableList<UiProfile>,
    )

    private data class SearchPageKey(
        val tabId: String,
        val filterId: String?,
    )

    private sealed interface SearchPageState {
        data class Timeline(
            val state: PagingState<UiTimelineV2>,
        ) : SearchPageState

        data class Users(
            val state: PagingState<UiProfile>,
        ) : SearchPageState

        data class Hashtags(
            val state: PagingState<UiHashtag>,
        ) : SearchPageState
    }

    private val queryFlow by lazy {
        MutableStateFlow(initialQuery)
    }

    @Composable
    override fun body(): SearchState {
        val accountState by accountsFlow.collectAsUiState()
        val accounts = accountState.map { it.profiles }
        val query by queryFlow.collectAsState()
        val selectedAccountKey by selectedAccountKeyFlow.collectAsState()
        val effectiveAccountKey =
            selectedAccountKey
                ?: if (accountType == AccountType.Guest) {
                    (accountState.takeSuccess()?.defaultAccountType as? AccountType.GuestPlugin)?.let {
                        guestPluginSearchKey(it.platformId, it.host)
                    }
                } else {
                    null
                }
        val selectedAccount = accounts.takeSuccess()?.firstOrNull { it.key == effectiveAccountKey }
        val selectedAccountType = effectiveAccountKey?.toSearchAccountType() ?: accountType
        val (serviceState, retryService) = rememberSearchAccountService(selectedAccountType, accountRepository)
        val dataSource = serviceState.takeSuccess()
        val search = remember(dataSource) { dataSource?.capabilities?.search }
        val searching = query.isNotEmpty()
        var selectedTabId by remember { mutableStateOf(initialTabId) }
        val selectedFiltersByTab =
            remember {
                mutableStateMapOf<String, String>().apply {
                    if (initialTabId != null && initialFilterId != null) {
                        put(initialTabId, initialFilterId)
                    }
                }
            }
        var pendingInitialFilterId by remember {
            mutableStateOf(initialFilterId?.takeIf { initialTabId == null })
        }

        return key(dataSource, query) {
            val searchTabs =
                remember {
                    if (searching && search != null) {
                        search.searchTabs(query)
                    } else {
                        persistentListOf()
                    }
                }
            val activeTab =
                searchTabs.firstOrNull { it.id == selectedTabId }
                    ?: searchTabs.firstOrNull()
            LaunchedEffect(searchTabs, activeTab?.id) {
                if (activeTab != null) {
                    if (selectedTabId != activeTab.id) {
                        selectedTabId = activeTab.id
                    }
                    val pendingFilter = pendingInitialFilterId
                    if (pendingFilter != null) {
                        if (activeTab.filter?.options?.any { it.id == pendingFilter } == true && activeTab.id !in selectedFiltersByTab) {
                            selectedFiltersByTab[activeTab.id] = pendingFilter
                        }
                        pendingInitialFilterId = null
                    }
                }
            }

            fun resolveFilterId(tab: SearchTab): String? {
                val filter = tab.filter ?: return null
                val saved = selectedFiltersByTab[tab.id]
                val initialFallback = pendingInitialFilterId?.takeIf { tab.id == activeTab?.id }
                return saved?.takeIf { candidate -> filter.options.any { it.id == candidate } }
                    ?: initialFallback?.takeIf { candidate -> filter.options.any { it.id == candidate } }
                    ?: filter.defaultOptionId
            }

            val activeFilterId = activeTab?.let(::resolveFilterId)
            val activePageKey = activeTab?.let { SearchPageKey(it.id, activeFilterId) }
            val visitedPages =
                remember {
                    mutableStateListOf<SearchPageKey>().apply {
                        activePageKey?.let(::add)
                    }
                }
            val pagesToCompose =
                if (activePageKey != null && activePageKey !in visitedPages) {
                    visitedPages + activePageKey
                } else {
                    visitedPages
                }
            val pages: Map<SearchPageKey, SearchPageState> =
                pagesToCompose.associateWith { pageKey ->
                    val tab = searchTabs.firstOrNull { it.id == pageKey.tabId }
                    key(pageKey) {
                        rememberSearchPageState(tab, pageKey.filterId)
                    }
                }
            val activePage = activePageKey?.let { pages[it] }
            val serviceError = serviceState as? UiState.Error
            val effectiveTabKind = activeTab?.kind ?: SearchTabKind.Timeline.takeIf { searching && serviceError != null }
            val selectedTimeline: PagingState<UiTimelineV2> =
                when {
                    activePage is SearchPageState.Timeline -> {
                        activePage.state
                    }

                    searching &&
                        serviceError != null &&
                        (activeTab == null || activeTab.kind == SearchTabKind.Timeline || activeTab.kind == SearchTabKind.Gallery) -> {
                        PagingState.Error(serviceError.throwable, retryService)
                    }

                    else -> {
                        PagingState.Empty {}
                    }
                }
            val selectedUsers: PagingState<UiProfile> =
                when {
                    activePage is SearchPageState.Users -> {
                        activePage.state
                    }

                    searching && serviceError != null && activeTab?.kind == SearchTabKind.Users -> {
                        PagingState.Error(serviceError.throwable, retryService)
                    }

                    else -> {
                        PagingState.Empty {}
                    }
                }
            val selectedHashtags: PagingState<UiHashtag> =
                when {
                    activePage is SearchPageState.Hashtags -> {
                        activePage.state
                    }

                    searching && serviceError != null && activeTab?.kind == SearchTabKind.Hashtags -> {
                        PagingState.Error(serviceError.throwable, retryService)
                    }

                    else -> {
                        PagingState.Empty {}
                    }
                }
            val isActiveTabEmpty =
                when (activeTab?.kind) {
                    SearchTabKind.Timeline, SearchTabKind.Gallery -> selectedTimeline.isEmpty
                    SearchTabKind.Users -> selectedUsers.isEmpty
                    SearchTabKind.Hashtags -> selectedHashtags.isEmpty
                    null -> false
                }
            val isActiveTabRefreshing =
                when (activeTab?.kind) {
                    SearchTabKind.Timeline, SearchTabKind.Gallery -> selectedTimeline.isRefreshing
                    SearchTabKind.Users -> selectedUsers.isRefreshing
                    SearchTabKind.Hashtags -> selectedHashtags.isRefreshing
                    null -> false
                }
            val tabDescriptors =
                searchTabs
                    .map { tab ->
                        SearchTabDescriptor(
                            id = tab.id,
                            title = tab.title,
                            kind = tab.kind,
                            filters = tab.filter?.options ?: persistentListOf(),
                            selectedFilterId = resolveFilterId(tab),
                        )
                    }.toImmutableList()

            object : SearchState {
                override val query = query
                override val searching = searching
                override val tabs = tabDescriptors
                override val selectedTabId = activeTab?.id
                override val selectedTabKind = effectiveTabKind
                override val selectedTabFilters = activeTab?.filter?.options ?: persistentListOf()
                override val selectedFilterId = activeFilterId
                override val selectedTimeline = selectedTimeline
                override val selectedUsers = selectedUsers
                override val selectedHashtags = selectedHashtags
                override val isSearchUnavailable = searching && dataSource != null && search?.canSearch != true
                override val isSelectedTabEmpty = searching && search?.canSearch == true && isActiveTabEmpty
                override val isRefreshing = isActiveTabRefreshing
                override val accounts = accounts
                override val defaultAccountType = accountState.map { it.defaultAccountType }
                override val selectedAccount = selectedAccount
                override val selectedAccountType = selectedAccountType

                override fun search(query: String) {
                    queryFlow.value = query
                }

                override fun selectTab(tabId: String) {
                    val tab = searchTabs.firstOrNull { it.id == tabId } ?: return
                    if (tab.id != activeTab?.id) {
                        pendingInitialFilterId = null
                    }
                    val pageKey = SearchPageKey(tab.id, resolveFilterId(tab))
                    if (pageKey !in visitedPages) {
                        visitedPages += pageKey
                    }
                    selectedTabId = tab.id
                }

                override fun selectFilter(filterId: String) {
                    val tab = activeTab ?: return
                    val filter = tab.filter ?: return
                    if (filter.options.none { it.id == filterId }) return
                    val pageKey = SearchPageKey(tab.id, filterId)
                    if (pageKey !in visitedPages) {
                        visitedPages += pageKey
                    }
                    selectedFiltersByTab[tab.id] = filterId
                    pendingInitialFilterId = null
                }

                override suspend fun refreshSuspend() {
                    if (searching && serviceError != null) {
                        retryService()
                        return
                    }
                    when (activeTab?.kind) {
                        SearchTabKind.Timeline, SearchTabKind.Gallery -> selectedTimeline.refreshSuspend()
                        SearchTabKind.Users -> selectedUsers.refreshSuspend()
                        SearchTabKind.Hashtags -> selectedHashtags.refreshSuspend()
                        null -> Unit
                    }
                }

                override fun setAccount(profile: UiProfile) {
                    selectedAccountKeyFlow.value = profile.key
                }

                override fun setAccountKey(key: MicroBlogKey) {
                    if (accounts.takeSuccess()?.any { it.key == key } == true) {
                        selectedAccountKeyFlow.value = key
                    }
                }

                override fun recordSelectedUserByKey(userKey: MicroBlogKey) {
                    val success = selectedUsers as? PagingState.Success<UiProfile> ?: return
                    val profile =
                        (0 until success.itemCount).firstNotNullOfOrNull { index ->
                            success.peek(index)?.takeIf { it.key == userKey }
                        } ?: return
                    searchProfileHistoryRepository.recordSearchedProfile(selectedAccountType, profile)
                }
            }
        }
    }

    @Composable
    private fun rememberSearchPageState(
        tab: SearchTab?,
        filterId: String?,
    ): SearchPageState =
        when (tab?.kind) {
            SearchTabKind.Timeline, SearchTabKind.Gallery -> {
                val loader = tab.timelineLoader
                val state =
                    if (loader != null) {
                        rememberSearchTimeline { loader(filterId) }
                    } else {
                        PagingState.Empty {}
                    }
                SearchPageState.Timeline(state)
            }

            SearchTabKind.Users -> {
                val loader = tab.userLoader
                val state =
                    if (loader != null) {
                        rememberSearchPaging { loader(filterId) }
                    } else {
                        PagingState.Empty {}
                    }
                SearchPageState.Users(state)
            }

            SearchTabKind.Hashtags -> {
                val loader = tab.hashtagLoader
                val state =
                    if (loader != null) {
                        rememberSearchPaging { loader(filterId) }
                    } else {
                        PagingState.Empty {}
                    }
                SearchPageState.Hashtags(state)
            }

            null -> {
                SearchPageState.Timeline(PagingState.Empty {})
            }
        }
}

@Immutable
public interface SearchState {
    public val query: String
    public val searching: Boolean
    public val tabs: ImmutableList<SearchTabDescriptor>
    public val selectedTabId: String?
    public val selectedTabKind: SearchTabKind?
    public val selectedTabFilters: ImmutableList<SearchTabFilterOption>
    public val selectedFilterId: String?
    public val selectedTimeline: PagingState<UiTimelineV2>
    public val selectedUsers: PagingState<UiProfile>
    public val selectedHashtags: PagingState<UiHashtag>
    public val isSearchUnavailable: Boolean
    public val isSelectedTabEmpty: Boolean
    public val isRefreshing: Boolean
    public val accounts: UiState<ImmutableList<UiProfile>>
    public val defaultAccountType: UiState<AccountType>
    public val selectedAccount: UiProfile?
    public val selectedAccountType: AccountType

    public fun search(query: String)

    public fun selectTab(tabId: String)

    public fun selectFilter(filterId: String)

    public suspend fun refreshSuspend()

    @WebIgnore
    public fun setAccount(profile: UiProfile)

    public fun setAccountKey(key: MicroBlogKey)

    public fun recordSelectedUserByKey(userKey: MicroBlogKey)
}

@Composable
internal fun rememberSearchAccountService(
    accountType: AccountType?,
    repository: AccountRepository,
): Pair<UiState<MicroblogDataSource>, () -> Unit> {
    val attempt = remember(accountType) { mutableIntStateOf(0) }
    val retry: () -> Unit = remember(attempt) { { attempt.intValue += 1 } }
    val service =
        if (accountType == null) {
            UiState.Loading()
        } else {
            key(accountType, attempt.intValue) {
                remember { flow { emitAll(accountServiceFlow(accountType, repository)) } }.collectAsUiState().value
            }
        }
    return service to retry
}

@Composable
internal fun <T : Any> rememberSearchPaging(load: () -> RemoteLoader<T>): PagingState<T> {
    val scope = rememberCoroutineScope()
    val pages =
        remember {
            Pager(config = pagingConfig) { load().toPagingSource() }.flow.cachedIn(scope)
        }
    return pages.collectAsPagingItems().toPagingState()
}

@Composable
internal fun rememberSearchTimeline(load: () -> RemoteLoader<UiTimelineV2>): PagingState<UiTimelineV2> {
    val scope = rememberCoroutineScope()
    val pages = remember { TimelinePresenter(loader = flow { emit(load()) }).createPager(scope) }
    return pages.collectAsPagingItems().toPagingState()
}

internal data class GuestPluginSearchSource(
    val accountType: AccountType.GuestPlugin,
    val key: MicroBlogKey,
    val profile: UiProfile,
    val dataSource: MicroblogDataSource,
)

internal fun PlatformSpec.guestSearchSourceOrNull(): GuestPluginSearchSource? {
    val host = standaloneGuestHost ?: return null
    val dataSource =
        try {
            guestDataSource(host, Locale.language)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            return null
        }
    val key = guestPluginSearchKey(platformId, host)
    val avatar = (metadata.icon as? IconType.Url)?.url?.toUiImage()
    val profile =
        UiProfile(
            key = key,
            handle = UiHandle(raw = platformId, host = host, displayOverride = metadata.displayName),
            avatar = avatar,
            nameInternal = metadata.displayName.toUiPlainText(),
            platformId = platformId,
            platformIcon = metadata.icon,
            clickEvent = ClickEvent.Noop,
            banner = null,
            description = null,
            matrices = UiProfile.Matrices(fansCount = 0, followsCount = 0, statusesCount = 0, platformFansCount = null),
            mark = persistentListOf(),
            bottomContent = null,
        )
    return GuestPluginSearchSource(
        accountType = AccountType.GuestPlugin(platformId = platformId, host = host),
        key = key,
        profile = profile,
        dataSource = dataSource,
    )
}

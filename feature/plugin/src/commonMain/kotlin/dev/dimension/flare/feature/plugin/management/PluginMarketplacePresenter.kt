package dev.dimension.flare.feature.plugin.management

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.paging.ExperimentalPagingApi
import androidx.paging.Pager
import androidx.paging.cachedIn
import androidx.paging.filter
import dev.dimension.flare.common.PagingState
import dev.dimension.flare.common.PlatformDispatchers
import dev.dimension.flare.common.collectAsPagingItems
import dev.dimension.flare.common.isLoading
import dev.dimension.flare.common.isRefreshing
import dev.dimension.flare.common.toPagingState
import dev.dimension.flare.data.repository.AccountService
import dev.dimension.flare.data.repository.AccountTabSyncCoordinator
import dev.dimension.flare.di.koinGet
import dev.dimension.flare.feature.plugin.PluginSubsystemV1
import dev.dimension.flare.feature.plugin.github.GitHubPluginClient
import dev.dimension.flare.feature.plugin.marketplace.PluginMarketplace
import dev.dimension.flare.feature.plugin.marketplace.PluginMarketplaceEntryV1
import dev.dimension.flare.feature.plugin.marketplace.PluginMarketplacePagingSource
import dev.dimension.flare.feature.plugin.marketplace.PluginMarketplaceRemoteMediator
import dev.dimension.flare.feature.plugin.marketplace.marketplacePagingConfig
import dev.dimension.flare.model.PlatformRegistry
import dev.dimension.flare.ui.presenter.PresenterBase
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.koin.mp.KoinPlatformTools
import kotlin.native.HiddenFromObjC
import kotlin.time.Duration.Companion.seconds

public class PluginMarketplacePresenter internal constructor(
    private val subsystem: PluginSubsystemV1,
    private val appScope: CoroutineScope,
    private val operationDispatcher: CoroutineDispatcher = PlatformDispatchers.IO,
    private val github: GitHubPluginClient = subsystem.github,
    private val marketplace: PluginMarketplace = subsystem.marketplace,
    private val registry: () -> PlatformRegistry = { koinGet() },
    private val accounts: () -> AccountService = { koinGet() },
    private val addGuestPluginDefaultTabs: suspend (String) -> Unit = defaultAddGuestPluginDefaultTabs,
) : PresenterBase<PluginMarketplacePresenter.State>() {
    public constructor() : this(
        subsystem = koinGet<PluginSubsystemV1>(),
        appScope = koinGet<CoroutineScope>(),
    )

    @Immutable
    public interface State {
        public val items: PagingState<PluginMarketplaceEntryV1>
        public val isRefreshing: Boolean
        public val query: String
        public val busy: Boolean
        public val error: String?
        public val pendingInstall: PluginInstallReviewV1?
        public val needsRepositoryDownloadConfirmation: Boolean
        public val canInstall: Boolean

        public fun isInstalled(pluginId: String): Boolean

        public fun isManaged(pluginId: String): Boolean

        public fun setQuery(query: String)

        public fun refresh()

        public fun refreshIfStale()

        @Throws(Exception::class)
        public suspend fun refreshSuspend()

        @Throws(Exception::class)
        public suspend fun inspectMarketplace(entry: PluginMarketplaceEntryV1)

        @Throws(Exception::class)
        public suspend fun confirmInstall(addDefaultTabs: Boolean = true)

        @Throws(Exception::class)
        public suspend fun cancelInstall()

        @Throws(Exception::class)
        public suspend fun confirmRepositoryDownload()

        @Throws(Exception::class)
        public suspend fun cancelRepositoryDownload()

        @Throws(Exception::class)
        public suspend fun icon(entry: PluginMarketplaceEntryV1): String?
    }

    @OptIn(ExperimentalPagingApi::class)
    @Composable
    override fun body(): State {
        val management =
            remember(subsystem, appScope, operationDispatcher, github, marketplace, registry, accounts, addGuestPluginDefaultTabs) {
                PluginManagementPresenterV1(
                    subsystem = subsystem,
                    scope = appScope,
                    operationDispatcher = operationDispatcher,
                    github = github,
                    registry = registry,
                    accounts = accounts,
                    marketplace = marketplace,
                    addGuestPluginDefaultTabs = addGuestPluginDefaultTabs,
                )
            }
        DisposableEffect(management) {
            onDispose { management.close() }
        }
        val managementState by management.state.collectAsState()
        val scope = rememberCoroutineScope()
        var currentQuery by remember { mutableStateOf("") }
        val queryFlow = remember { snapshotFlow { currentQuery } }
        val pages =
            remember(marketplace, scope, operationDispatcher) {
                Pager(
                    config = marketplacePagingConfig,
                    remoteMediator = PluginMarketplaceRemoteMediator(marketplace, operationDispatcher),
                    pagingSourceFactory = { PluginMarketplacePagingSource(marketplace, scope, operationDispatcher) },
                ).flow.cachedIn(scope)
            }
        val filteredPages =
            remember(pages, queryFlow) {
                combine(pages, queryFlow) { data, q ->
                    val term = q.trim()
                    if (term.isEmpty()) data else data.filter { it.matchesQuery(term) }
                }
            }
        val items = filteredPages.collectAsPagingItems()
        val listState = items.toPagingState()
        val latestListState = rememberUpdatedState(listState)

        return object : State {
            override val items: PagingState<PluginMarketplaceEntryV1> = listState
            override val isRefreshing: Boolean = listState.isRefreshing
            override val query: String = currentQuery
            override val busy: Boolean = managementState.busy
            override val error: String? = managementState.error
            override val pendingInstall: PluginInstallReviewV1? = managementState.pendingInstall
            override val needsRepositoryDownloadConfirmation: Boolean = managementState.needsRepositoryDownloadConfirmation
            override val canInstall: Boolean =
                !managementState.busy &&
                    managementState.gitHubInstall == null &&
                    managementState.pendingInstall == null &&
                    !managementState.needsRepositoryDownloadConfirmation

            override fun isInstalled(pluginId: String): Boolean = managementState.isInstalled(pluginId)

            override fun isManaged(pluginId: String): Boolean = managementState.isManaged(pluginId)

            override fun setQuery(query: String) {
                currentQuery = query
            }

            override fun refresh() {
                scope.launch { items.refreshSuspend() }
            }

            override fun refreshIfStale() {
                scope.launch {
                    val current = latestListState.value
                    if (!current.isRefreshing && !current.isLoading &&
                        withContext(operationDispatcher) { marketplace.isStale(WINDOW_REACTIVATE_COOLDOWN) }
                    ) {
                        val afterCheck = latestListState.value
                        if (!afterCheck.isRefreshing && !afterCheck.isLoading) {
                            items.refreshSuspend()
                        }
                    }
                }
            }

            override suspend fun refreshSuspend() {
                items.refreshSuspend()
            }

            override suspend fun inspectMarketplace(entry: PluginMarketplaceEntryV1) {
                management.inspectMarketplace(entry)
            }

            override suspend fun confirmInstall(addDefaultTabs: Boolean) {
                management.confirmInstall(addDefaultTabs)
            }

            override suspend fun cancelInstall() {
                management.cancelInstall()
            }

            override suspend fun confirmRepositoryDownload() {
                management.confirmRepositoryDownload()
            }

            override suspend fun cancelRepositoryDownload() {
                management.cancelRepositoryDownload()
            }

            override suspend fun icon(entry: PluginMarketplaceEntryV1): String? =
                withContext(operationDispatcher) { marketplace.icon(entry) }
        }
    }

    public companion object {
        private val WINDOW_REACTIVATE_COOLDOWN = 30.seconds
        private val defaultAddGuestPluginDefaultTabs: suspend (String) -> Unit = { platformId ->
            KoinPlatformTools
                .defaultContext()
                .getOrNull()
                ?.getOrNull<AccountTabSyncCoordinator>()
                ?.addGuestPluginDefaultTabs(platformId)
        }

        @HiddenFromObjC
        public fun create(
            subsystem: PluginSubsystemV1,
            appScope: CoroutineScope,
            operationDispatcher: CoroutineDispatcher = PlatformDispatchers.IO,
            github: GitHubPluginClient = subsystem.github,
            marketplace: PluginMarketplace = subsystem.marketplace,
            registry: () -> PlatformRegistry = { koinGet() },
            accounts: () -> AccountService = { koinGet() },
            addGuestPluginDefaultTabs: suspend (String) -> Unit = defaultAddGuestPluginDefaultTabs,
        ): PluginMarketplacePresenter =
            PluginMarketplacePresenter(
                subsystem = subsystem,
                appScope = appScope,
                operationDispatcher = operationDispatcher,
                github = github,
                marketplace = marketplace,
                registry = registry,
                accounts = accounts,
                addGuestPluginDefaultTabs = addGuestPluginDefaultTabs,
            )
    }
}

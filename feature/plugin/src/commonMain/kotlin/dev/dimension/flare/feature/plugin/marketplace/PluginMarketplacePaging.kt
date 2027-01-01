package dev.dimension.flare.feature.plugin.marketplace

import androidx.paging.ExperimentalPagingApi
import androidx.paging.LoadType
import androidx.paging.PagingConfig
import androidx.paging.PagingSource
import androidx.paging.PagingState
import androidx.paging.RemoteMediator
import dev.dimension.flare.common.PlatformDispatchers
import dev.dimension.flare.data.repository.tryRun
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val marketplacePagingConfig: PagingConfig =
    PagingConfig(
        pageSize = 50,
        prefetchDistance = 1,
        enablePlaceholders = false,
        initialLoadSize = 50,
    )

internal class PluginMarketplacePagingSource(
    private val marketplace: PluginMarketplace,
    scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher = PlatformDispatchers.IO,
) : PagingSource<Int, PluginMarketplaceEntryV1>() {
    private val baselineRevision = marketplace.catalogRevision.value
    private val observerJob =
        scope.launch {
            marketplace.catalogRevision.first { it != baselineRevision }
            invalidate()
        }

    init {
        registerInvalidatedCallback {
            observerJob.cancel()
        }
    }

    override fun getRefreshKey(state: PagingState<Int, PluginMarketplaceEntryV1>): Int? = null

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, PluginMarketplaceEntryV1> =
        withContext(dispatcher) {
            try {
                LoadResult.Page(
                    data = marketplace.cachedCatalog()?.plugins.orEmpty(),
                    prevKey = null,
                    nextKey = null,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LoadResult.Error(e)
            }
        }
}

@OptIn(ExperimentalPagingApi::class)
internal class PluginMarketplaceRemoteMediator(
    private val marketplace: PluginMarketplace,
    private val dispatcher: CoroutineDispatcher = PlatformDispatchers.IO,
) : RemoteMediator<Int, PluginMarketplaceEntryV1>() {
    override suspend fun initialize(): InitializeAction = InitializeAction.LAUNCH_INITIAL_REFRESH

    override suspend fun load(
        loadType: LoadType,
        state: PagingState<Int, PluginMarketplaceEntryV1>,
    ): MediatorResult {
        if (loadType != LoadType.REFRESH) {
            return MediatorResult.Success(endOfPaginationReached = true)
        }
        return withContext(dispatcher) {
            tryRun { marketplace.refresh() }.fold(
                onSuccess = { MediatorResult.Success(endOfPaginationReached = true) },
                onFailure = { error ->
                    if (error is CancellationException || error !is Exception) {
                        throw error
                    }
                    if (marketplace.cachedCatalog()?.plugins?.isNotEmpty() == true) {
                        MediatorResult.Success(endOfPaginationReached = true)
                    } else {
                        MediatorResult.Error(error)
                    }
                },
            )
        }
    }
}

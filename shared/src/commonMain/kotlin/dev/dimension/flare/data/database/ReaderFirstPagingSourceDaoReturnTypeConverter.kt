@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package dev.dimension.flare.data.database

import androidx.paging.PagingSource
import androidx.paging.PagingState
import androidx.room3.DaoReturnTypeConverter
import androidx.room3.OperationType
import androidx.room3.RoomDatabase
import androidx.room3.RoomRawQuery
import androidx.room3.withReadTransaction
import androidx.sqlite.async.step
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.AtomicReference

/**
 * Drop-in replacement for Room's `PagingSourceDaoReturnTypeConverter` whose initial load reads
 * directly on a SQLite reader connection without waiting for `InvalidationTracker.syncTriggers()`
 * to acquire the single writer connection.
 */
internal class ReaderFirstPagingSourceDaoReturnTypeConverter {
    @DaoReturnTypeConverter([OperationType.READ])
    fun <T : Any> convert(
        database: RoomDatabase,
        tableNames: Array<String>,
        roomRawQuery: RoomRawQuery,
        executeAndConvert: suspend (RoomRawQuery) -> List<T>,
    ): PagingSource<Int, T> =
        ReaderFirstLimitOffsetPagingSource(
            database = database,
            tableNames = tableNames,
            sourceQuery = roomRawQuery,
            executeAndConvert = executeAndConvert,
        )
}

private class ReaderFirstLimitOffsetPagingSource<T : Any>(
    private val database: RoomDatabase,
    private val tableNames: Array<String>,
    private val sourceQuery: RoomRawQuery,
    private val executeAndConvert: suspend (RoomRawQuery) -> List<T>,
) : PagingSource<Int, T>() {
    private val baseSql: String = sourceQuery.sql.trim().trimEnd(';')
    private val itemCount = AtomicInt(INITIAL_ITEM_COUNT)
    private val observerStarted = AtomicBoolean(false)
    private val invalidationHandle = AtomicReference<ReaderFirstInvalidationHandle?>(null)
    private val unprotectedMutex = Mutex()
    private val unprotectedSnapshots = mutableListOf<PageSnapshot<T>>()

    init {
        registerInvalidatedCallback {
            invalidationHandle.exchange(null)?.job?.cancel()
        }
    }

    override val jumpingSupported: Boolean
        get() = true

    override fun getRefreshKey(state: PagingState<Int, T>): Int? {
        val anchorPosition = state.anchorPosition ?: return null
        return maxOf(0, anchorPosition - (state.config.initialLoadSize / 2))
    }

    private fun ensureObserverStarted(): ReaderFirstInvalidationHandle? {
        invalidationHandle.load()?.let { return it }
        if (!invalid && observerStarted.compareAndSet(expectedValue = false, newValue = true)) {
            val handle =
                database.observeReaderFirstInvalidations(
                    *tableNames,
                    hasChangedOnReconcile = ::hasUnprotectedWindowChanged,
                    invalidate = ::invalidate,
                )
            invalidationHandle.store(handle)
            if (invalid) {
                invalidationHandle.exchange(null)?.job?.cancel()
                return null
            }
            return handle
        }
        return invalidationHandle.load()
    }

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, T> {
        if (invalid) {
            return LoadResult.Invalid()
        }
        return try {
            val handle = ensureObserverStarted()
            if (invalid) {
                return LoadResult.Invalid()
            }
            val triggersReadyBeforeLoad = handle?.ready?.isCompleted == true
            val isInitialLoad = itemCount.load() == INITIAL_ITEM_COUNT
            val loaded =
                database.withReadTransaction {
                    val currentCount = itemCount.load()
                    val resolvedCount =
                        if (currentCount == INITIAL_ITEM_COUNT) {
                            queryItemCount()
                        } else {
                            currentCount
                        }
                    val key = params.key ?: 0
                    val limit = getLimit(params = params, key = key)
                    val offset = getOffset(params = params, key = key, itemCount = resolvedCount)
                    val data =
                        if (limit <= 0) {
                            emptyList()
                        } else {
                            executeAndConvert(limitOffsetQuery(limit = limit, offset = offset))
                        }
                    PageSnapshot(
                        count = resolvedCount,
                        offset = offset,
                        limit = limit,
                        data = data,
                    )
                }
            if (invalid) {
                return LoadResult.Invalid()
            }
            if (isInitialLoad) {
                itemCount.store(loaded.count)
            }
            val postLoadHandle = handle ?: invalidationHandle.load()
            if (!triggersReadyBeforeLoad && postLoadHandle != null) {
                unprotectedMutex.withLock {
                    unprotectedSnapshots += loaded
                }
                postLoadHandle.notifyUnprotectedLoadCompleted()
                if (invalid) {
                    return LoadResult.Invalid()
                }
            }
            val nextPosToLoad = loaded.offset + loaded.data.size
            val nextKey =
                if (loaded.data.isEmpty() || loaded.data.size < loaded.limit || nextPosToLoad >= loaded.count) {
                    null
                } else {
                    nextPosToLoad
                }
            val prevKey = if (loaded.offset <= 0 || loaded.data.isEmpty()) null else loaded.offset
            val itemsBefore = loaded.offset.coerceAtMost(loaded.count)
            val itemsAfter = (loaded.count - (itemsBefore + loaded.data.size)).coerceAtLeast(0)
            LoadResult.Page(
                data = loaded.data,
                prevKey = prevKey,
                nextKey = nextKey,
                itemsBefore = itemsBefore,
                itemsAfter = itemsAfter,
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            LoadResult.Error(error)
        }
    }

    private suspend fun hasUnprotectedWindowChanged(): Boolean {
        if (invalid) {
            return false
        }
        val snapshots =
            unprotectedMutex.withLock {
                if (unprotectedSnapshots.isEmpty()) {
                    return false
                }
                unprotectedSnapshots.toList().also { unprotectedSnapshots.clear() }
            }
        return database.withReadTransaction {
            val latestCount = queryItemCount()
            snapshots.any { snapshot ->
                if (latestCount != snapshot.count) {
                    true
                } else if (snapshot.limit <= 0) {
                    snapshot.data.isNotEmpty()
                } else {
                    executeAndConvert(limitOffsetQuery(limit = snapshot.limit, offset = snapshot.offset)) != snapshot.data
                }
            }
        }
    }

    private suspend fun androidx.room3.TransactionScope<*>.queryItemCount(): Int =
        usePrepared("SELECT COUNT(*) FROM ($baseSql)") { statement ->
            sourceQuery.getBindingFunction().invoke(statement)
            if (statement.step()) statement.getLong(0).toInt() else 0
        }

    private fun limitOffsetQuery(
        limit: Int,
        offset: Int,
    ): RoomRawQuery =
        RoomRawQuery(
            sql = "SELECT * FROM ($baseSql) LIMIT $limit OFFSET $offset",
            onBindStatement = sourceQuery.getBindingFunction(),
        )

    private data class PageSnapshot<T>(
        val count: Int,
        val offset: Int,
        val limit: Int,
        val data: List<T>,
    )

    private companion object {
        const val INITIAL_ITEM_COUNT = -1

        fun getLimit(
            params: LoadParams<Int>,
            key: Int,
        ): Int =
            when (params) {
                is LoadParams.Prepend -> if (key < params.loadSize) key else params.loadSize
                else -> params.loadSize
            }.coerceAtLeast(0)

        fun getOffset(
            params: LoadParams<Int>,
            key: Int,
            itemCount: Int,
        ): Int =
            when (params) {
                is LoadParams.Prepend -> {
                    if (key < params.loadSize) 0 else key - params.loadSize
                }

                is LoadParams.Append -> {
                    key.coerceAtLeast(0)
                }

                is LoadParams.Refresh -> {
                    if (key >= itemCount - params.loadSize) {
                        maxOf(0, itemCount - params.loadSize)
                    } else {
                        key.coerceAtLeast(0)
                    }
                }
            }
    }
}

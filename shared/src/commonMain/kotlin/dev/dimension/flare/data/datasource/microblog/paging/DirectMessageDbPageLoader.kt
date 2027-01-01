@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package dev.dimension.flare.data.datasource.microblog.paging

import dev.dimension.flare.data.database.ReaderFirstInvalidationHandle
import dev.dimension.flare.data.database.cache.CacheDatabase
import dev.dimension.flare.data.database.cache.model.DbDirectMessageTimeline
import dev.dimension.flare.data.database.cache.model.DbMessageItem
import dev.dimension.flare.data.database.observeReaderFirstInvalidations
import dev.dimension.flare.model.DbAccountType
import dev.dimension.flare.model.MicroBlogKey
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.atomics.AtomicReference

internal class DirectMessageTimelineDbPageLoader(
    database: CacheDatabase,
    private val accountType: DbAccountType,
) : ReaderFirstTableDbPageLoader<DbDirectMessageTimeline>(
        database = database,
        tableNames = arrayOf("DbDirectMessageTimeline"),
    ) {
    override suspend fun loadPage(
        offset: Int,
        limit: Int,
    ): List<DbDirectMessageTimeline> =
        database.messageDao().getRoomTimelinePage(
            accountType = accountType,
            offset = offset,
            limit = limit,
        )
}

internal class DirectMessageItemDbPageLoader(
    database: CacheDatabase,
    private val roomKey: MicroBlogKey,
) : ReaderFirstTableDbPageLoader<DbMessageItem>(
        database = database,
        tableNames = arrayOf("DbMessageItem"),
    ) {
    override suspend fun loadPage(
        offset: Int,
        limit: Int,
    ): List<DbMessageItem> =
        database.messageDao().getRoomMessagesPage(
            roomKey = roomKey,
            offset = offset,
            limit = limit,
        )
}

internal abstract class ReaderFirstTableDbPageLoader<Item : Any>(
    protected val database: CacheDatabase,
    private val tableNames: Array<String>,
) : OffsetFromStartPageLoader<Item> {
    private val unprotectedMutex = Mutex()
    private val unprotectedWindows = mutableListOf<PageWindow<Item>>()
    private val invalidationHandle = AtomicReference<ReaderFirstInvalidationHandle?>(null)

    protected abstract suspend fun loadPage(
        offset: Int,
        limit: Int,
    ): List<Item>

    override suspend fun load(
        offset: Int,
        limit: Int,
    ): List<Item> {
        val handle = invalidationHandle.load()
        val triggersReadyBeforeLoad = handle?.ready?.isCompleted == true
        val data = loadPage(offset = offset, limit = limit)
        if (!triggersReadyBeforeLoad && handle != null) {
            unprotectedMutex.withLock {
                unprotectedWindows += PageWindow(offset = offset, limit = limit, data = data)
            }
        }
        return data
    }

    override fun observeInvalidations(invalidate: () -> Unit): PageInvalidationSubscription {
        val handle =
            database.observeReaderFirstInvalidations(
                *tableNames,
                hasChangedOnReconcile = ::hasUnprotectedWindowChanged,
                invalidate = invalidate,
            )
        invalidationHandle.store(handle)
        return PageInvalidationSubscription(
            job = handle.job,
            ready = handle.ready,
            awaitReadyBeforeLoad = false,
            onUnprotectedLoadCompleted = handle::notifyUnprotectedLoadCompleted,
        )
    }

    private suspend fun hasUnprotectedWindowChanged(): Boolean {
        val windows =
            unprotectedMutex.withLock {
                if (unprotectedWindows.isEmpty()) {
                    return false
                }
                unprotectedWindows.toList().also { unprotectedWindows.clear() }
            }
        return windows.any { window ->
            loadPage(offset = window.offset, limit = window.limit) != window.data
        }
    }

    private data class PageWindow<Item>(
        val offset: Int,
        val limit: Int,
        val data: List<Item>,
    )
}

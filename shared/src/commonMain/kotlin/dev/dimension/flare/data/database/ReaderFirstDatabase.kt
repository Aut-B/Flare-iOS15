@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package dev.dimension.flare.data.database

import androidx.room3.RoomDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlin.concurrent.atomics.AtomicBoolean

/**
 * Emits an immediate one-shot reader result before subscribing to Room's table invalidation flow,
 * so the first frame never blocks on `InvalidationTracker.syncTriggers()` acquiring the writer lock.
 *
 * Once `syncTriggers()` finishes, `emitInitialState = true` triggers one reconciliation read on a
 * reader connection to catch any write committed before triggers were installed; unchanged values
 * are suppressed by `distinctUntilChanged()`.
 */
internal fun <T> RoomDatabase.observeReaderFirst(
    vararg tableNames: String,
    query: suspend () -> T,
): Flow<T> =
    flow {
        emit(query())
        emitAll(
            invalidationTracker
                .createFlow(*tableNames, emitInitialState = true)
                .conflate()
                .map { query() },
        )
    }.distinctUntilChanged()

/**
 * Prepends an immediate one-shot reader query ahead of an existing Room `Flow` query (useful for
 * `@Transaction` / `@Relation` DAO flows whose observed table set is computed by Room KSP).
 */
internal fun <T> readerFirstFlow(
    initialRead: suspend () -> T,
    observe: () -> Flow<T>,
): Flow<T> =
    flow {
        emit(initialRead())
        emitAll(observe())
    }.distinctUntilChanged()

internal class ReaderFirstInvalidationHandle(
    val job: Job,
    val ready: Deferred<Unit>,
    private val onUnprotectedLoadCompleted: () -> Unit,
) {
    fun notifyUnprotectedLoadCompleted() {
        onUnprotectedLoadCompleted()
    }
}

/**
 * Subscribes to Room table invalidations in the background without blocking the initial page load
 * on `syncTriggers()`. Any load that started before `ready` completed calls
 * [ReaderFirstInvalidationHandle.notifyUnprotectedLoadCompleted], and a race-free atomic handshake
 * runs [hasChangedOnReconcile] once both the unprotected load and `syncTriggers()` have completed.
 */
internal fun RoomDatabase.observeReaderFirstInvalidations(
    vararg tableNames: String,
    hasChangedOnReconcile: suspend () -> Boolean,
    hasChangedOnInvalidation: suspend () -> Boolean = { true },
    invalidate: () -> Unit,
): ReaderFirstInvalidationHandle {
    val ready = CompletableDeferred<Unit>()
    val subscriptionJob = SupervisorJob()
    // Stay on the database's own queryCoroutineContext rather than hopping to a separate IO pool:
    // Room's syncTriggers(), refreshInvalidationAsync(), withReadTransaction(), and DAO queries
    // already dispatch onto the database's configured context (PlatformDispatchers.IO in production,
    // Dispatchers.Unconfined / TestDispatcher in tests).
    val subscriptionScope = CoroutineScope(Dispatchers.Unconfined + subscriptionJob)
    val triggersReady = AtomicBoolean(false)
    val needsReconcile = AtomicBoolean(false)

    suspend fun checkChanged(predicate: suspend () -> Boolean): Boolean =
        try {
            predicate()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // Database or connection pool closed concurrently while the PagingSource is tearing down.
            false
        }

    suspend fun reconcile() {
        if (checkChanged(hasChangedOnReconcile)) {
            invalidate()
        }
    }

    subscriptionScope.launch(start = CoroutineStart.UNDISPATCHED) {
        try {
            invalidationTracker
                .createFlow(
                    *tableNames,
                    emitInitialState = true,
                ).collect {
                    if (!triggersReady.exchange(true)) {
                        ready.complete(Unit)
                        if (needsReconcile.exchange(false)) {
                            reconcile()
                        }
                        return@collect
                    }
                    if (checkChanged(hasChangedOnInvalidation)) {
                        invalidate()
                    }
                }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // Ignore teardown errors if the database closed while the observer was shutting down.
        } finally {
            triggersReady.store(true)
            ready.complete(Unit)
        }
    }

    return ReaderFirstInvalidationHandle(
        job = subscriptionJob,
        ready = ready,
        onUnprotectedLoadCompleted = {
            needsReconcile.store(true)
            if (triggersReady.load() && needsReconcile.compareAndSet(expectedValue = true, newValue = false)) {
                subscriptionScope.launch {
                    reconcile()
                }
            }
        },
    )
}

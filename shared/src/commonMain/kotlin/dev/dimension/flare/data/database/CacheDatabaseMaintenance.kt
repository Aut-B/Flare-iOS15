@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package dev.dimension.flare.data.database

import androidx.room3.useReaderConnection
import androidx.room3.useWriterConnection
import androidx.sqlite.async.step
import dev.dimension.flare.data.database.cache.CacheDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koin.core.annotation.Single
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.native.HiddenFromObjC
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

@HiddenFromObjC
public interface CacheDatabaseMaintenance {
    public fun scheduleIdleOptimize()

    public suspend fun optimizeIfNeeded()

    public suspend fun checkpointPassive(): Boolean

    public suspend fun shrinkMemory()
}

@Single(binds = [CacheDatabaseMaintenance::class])
internal class RoomCacheDatabaseMaintenance(
    private val cacheDatabase: CacheDatabase,
    private val coroutineScope: CoroutineScope,
    private val optimizeDelay: Duration = 12.seconds,
) : CacheDatabaseMaintenance {
    private val optimizeScheduled = AtomicBoolean(false)
    private val optimized = AtomicBoolean(false)

    override fun scheduleIdleOptimize() {
        if (!optimizeScheduled.compareAndSet(expectedValue = false, newValue = true)) {
            return
        }
        coroutineScope.launch {
            try {
                if (optimizeDelay > Duration.ZERO) {
                    delay(optimizeDelay)
                }
                if (!cacheDatabase.hasBeenOpened()) {
                    optimizeScheduled.store(false)
                    return@launch
                }
                optimizeIfNeeded()
            } catch (error: CancellationException) {
                optimizeScheduled.store(false)
                throw error
            }
        }
    }

    override suspend fun optimizeIfNeeded() {
        if (!cacheDatabase.hasBeenOpened()) {
            return
        }
        if (!optimized.compareAndSet(expectedValue = false, newValue = true)) {
            return
        }
        try {
            cacheDatabase.useWriterConnection { writer ->
                writer.usePrepared("PRAGMA analysis_limit = 400") { statement ->
                    statement.step()
                }
                // 0x10002 analyzes tables lacking sqlite_stat1 entries even when reads ran on reader connections.
                writer.usePrepared("PRAGMA optimize = 0x10002") { statement ->
                    statement.step()
                }
            }
        } catch (error: CancellationException) {
            optimized.store(false)
            throw error
        } catch (_: Exception) {
            // Best-effort query planner maintenance must never disrupt app operation.
        }
    }

    override suspend fun checkpointPassive(): Boolean {
        if (!cacheDatabase.hasBeenOpened()) {
            return false
        }
        return try {
            cacheDatabase.useWriterConnection { writer ->
                writer.usePrepared("PRAGMA wal_checkpoint(PASSIVE)") { statement ->
                    statement.step() && statement.getLong(0) == 0L
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            false
        }
    }

    override suspend fun shrinkMemory() {
        if (!cacheDatabase.hasBeenOpened()) {
            return
        }
        try {
            cacheDatabase.useWriterConnection { writer ->
                writer.usePrepared("PRAGMA shrink_memory") { statement ->
                    statement.step()
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // Best-effort memory release on closed or unavailable writer connection.
        }
        try {
            cacheDatabase.useReaderConnection { reader ->
                reader.usePrepared("PRAGMA shrink_memory") { statement ->
                    statement.step()
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // Best-effort memory release on closed or unavailable reader connection.
        }
    }
}

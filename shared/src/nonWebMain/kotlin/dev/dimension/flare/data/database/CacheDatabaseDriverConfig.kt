package dev.dimension.flare.data.database

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.execSQL

internal const val CACHE_DATABASE_BUSY_TIMEOUT_MS: Int = 5000

internal expect fun cacheDatabasePageCacheKiB(): Int

internal class TuningSQLiteDriver(
    private val delegate: SQLiteDriver,
    private val cacheSizeKiB: Int,
    private val busyTimeoutMs: Int = CACHE_DATABASE_BUSY_TIMEOUT_MS,
) : SQLiteDriver by delegate {
    init {
        require(cacheSizeKiB > 0) { "cacheSizeKiB must be positive, was $cacheSizeKiB" }
    }

    override fun open(fileName: String): SQLiteConnection {
        val connection = delegate.open(fileName)
        try {
            connection.execSQL("PRAGMA cache_size = -$cacheSizeKiB")
            connection.execSQL("PRAGMA temp_store = MEMORY")
            connection.execSQL("PRAGMA busy_timeout = $busyTimeoutMs")
            return connection
        } catch (error: Throwable) {
            try {
                connection.close()
            } catch (_: Throwable) {
            }
            throw error
        }
    }
}

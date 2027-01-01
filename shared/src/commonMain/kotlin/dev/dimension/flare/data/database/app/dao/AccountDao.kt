package dev.dimension.flare.data.database.app.dao

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import dev.dimension.flare.data.database.app.model.DbAccount
import dev.dimension.flare.model.MicroBlogKey
import kotlinx.coroutines.flow.Flow

@Dao
internal interface AccountDao {
    @Query("SELECT * FROM DbAccount WHERE platform_type IN (:platformIds) ORDER BY last_active DESC LIMIT 1")
    fun activeAccount(platformIds: List<String>): Flow<DbAccount?>

    @Query("SELECT * FROM DbAccount WHERE platform_type IN (:platformIds) ORDER BY last_active DESC LIMIT 1")
    suspend fun getActiveAccount(platformIds: List<String>): DbAccount?

    @Query("SELECT * FROM DbAccount ORDER BY sort_id")
    fun sortedAccounts(): Flow<List<DbAccount>>

    @Query("SELECT * FROM DbAccount ORDER BY sort_id")
    suspend fun getSortedAccounts(): List<DbAccount>

    @Query("SELECT * FROM DbAccount")
    fun allAccounts(): Flow<List<DbAccount>>

    @Query("SELECT * FROM DbAccount")
    suspend fun getAllAccounts(): List<DbAccount>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(account: DbAccount)

    @Query("UPDATE DbAccount SET last_active = :lastActive WHERE account_key = :accountKey")
    suspend fun setLastActive(
        accountKey: MicroBlogKey,
        lastActive: Long,
    )

    @Query("SELECT * FROM DbAccount WHERE account_key = :accountKey")
    fun get(accountKey: MicroBlogKey): Flow<DbAccount?>

    @Query("SELECT * FROM DbAccount WHERE account_key = :accountKey")
    suspend fun getAccount(accountKey: MicroBlogKey): DbAccount?

    @Query("SELECT session_id FROM DbAccount WHERE account_key = :accountKey")
    suspend fun getSessionId(accountKey: MicroBlogKey): String?

    @Query("DELETE FROM DbAccount WHERE account_key = :accountKey")
    suspend fun delete(accountKey: MicroBlogKey)

    @Query("UPDATE DbAccount SET credential_json = :credentialJson WHERE account_key = :accountKey")
    suspend fun setCredential(
        accountKey: MicroBlogKey,
        credentialJson: String,
    )

    @Query("UPDATE DbAccount SET sort_id = :sortId WHERE account_key = :accountKey")
    suspend fun setSortId(
        accountKey: MicroBlogKey,
        sortId: Long,
    )

    @Query("SELECT MAX(sort_id) FROM DbAccount")
    suspend fun getMaxSortId(): Long?
}

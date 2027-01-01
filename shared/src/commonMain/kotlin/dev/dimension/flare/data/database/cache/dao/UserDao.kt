package dev.dimension.flare.data.database.cache.dao

import androidx.paging.PagingSource
import androidx.room3.Dao
import androidx.room3.DaoReturnTypeConverters
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.RawQuery
import androidx.room3.RoomRawQuery
import androidx.room3.Transaction
import androidx.room3.Update
import androidx.room3.Upsert
import dev.dimension.flare.data.database.ReaderFirstPagingSourceDaoReturnTypeConverter
import dev.dimension.flare.data.database.cache.model.DbProfileTabs
import dev.dimension.flare.data.database.cache.model.DbUser
import dev.dimension.flare.data.database.cache.model.DbUserContent
import dev.dimension.flare.data.database.cache.model.DbUserHistory
import dev.dimension.flare.data.database.cache.model.DbUserHistoryWithUser
import dev.dimension.flare.data.database.cache.model.DbUserRelation
import dev.dimension.flare.model.DbAccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiProfile
import kotlinx.coroutines.flow.Flow

internal data class DbUserVersion(
    val userKey: MicroBlogKey,
    val name: String,
    val canonicalHandle: String,
    val host: String,
    val contentFingerprint: Long,
)

@Dao
@DaoReturnTypeConverters(ReaderFirstPagingSourceDaoReturnTypeConverter::class)
internal interface UserDao {
    @Upsert
    suspend fun upsertRaw(user: DbUser)

    @Upsert
    suspend fun upsertRawAll(users: List<DbUser>)

    @Transaction
    suspend fun insert(user: DbUser) {
        deleteByCanonicalHandleAndHostExcludingKey(
            canonicalHandle = user.canonicalHandle,
            host = user.host,
            excludingUserKey = user.userKey,
        )
        upsertRaw(user)
    }

    @Transaction
    suspend fun insertAll(users: List<DbUser>) {
        if (users.isEmpty()) return
        // Deduplicate both userKey and (canonicalHandle, host) keeping the last entry to preserve REPLACE semantics.
        val deduped =
            users
                .asReversed()
                .distinctBy { it.userKey }
                .distinctBy { it.canonicalHandle to it.host }
                .asReversed()
        deduped.forEach { user ->
            deleteByCanonicalHandleAndHostExcludingKey(
                canonicalHandle = user.canonicalHandle,
                host = user.host,
                excludingUserKey = user.userKey,
            )
        }
        upsertRawAll(deduped)
    }

    @Insert
    suspend fun insertNew(users: List<DbUser>)

    @Update
    suspend fun updateExisting(users: List<DbUser>)

    @Query(
        "SELECT userKey, name, canonicalHandle, host, contentFingerprint " +
            "FROM DbUser WHERE userKey IN (:userKeys)",
    )
    suspend fun getVersionsByKeys(userKeys: List<MicroBlogKey>): List<DbUserVersion>

    @Query(
        "SELECT userKey FROM DbUser " +
            "WHERE canonicalHandle = :canonicalHandle AND host = :host LIMIT 1",
    )
    suspend fun getKeyByCanonicalHandleAndHost(
        canonicalHandle: String,
        host: String,
    ): MicroBlogKey?

    @Query(
        "DELETE FROM DbUser " +
            "WHERE canonicalHandle = :canonicalHandle AND host = :host AND userKey != :excludingUserKey",
    )
    suspend fun deleteByCanonicalHandleAndHostExcludingKey(
        canonicalHandle: String,
        host: String,
        excludingUserKey: MicroBlogKey,
    )

    @Query("UPDATE DbUser SET content = :content, contentFingerprint = :contentFingerprint WHERE userKey = :userKey")
    suspend fun updateStoredContent(
        userKey: MicroBlogKey,
        content: DbUserContent,
        contentFingerprint: Long,
    )

    suspend fun update(
        userKey: MicroBlogKey,
        content: UiProfile,
    ) {
        val storedContent = DbUserContent.encode(content)
        updateStoredContent(
            userKey = userKey,
            content = storedContent,
            contentFingerprint = storedContent.fingerprint,
        )
    }

    @Query("SELECT * FROM DbUser WHERE userKey IN (:userKeys)")
    fun findByKeys(userKeys: List<MicroBlogKey>): Flow<List<DbUser>>

    @Query("SELECT * FROM DbUser WHERE userKey IN (:userKeys)")
    suspend fun getByKeys(userKeys: List<MicroBlogKey>): List<DbUser>

    @Query("SELECT * FROM DbUser WHERE userKey = :userKey")
    fun findByKey(userKey: MicroBlogKey): Flow<DbUser?>

    @Query("SELECT * FROM DbUser WHERE userKey = :userKey")
    suspend fun getByKey(userKey: MicroBlogKey): DbUser?

    @Query("SELECT * FROM DbUser WHERE canonicalHandle = :canonicalHandle AND host = :host")
    fun findByCanonicalHandleAndHost(
        canonicalHandle: String,
        host: String,
    ): Flow<DbUser?>

    @Query("SELECT * FROM DbUser WHERE canonicalHandle = :canonicalHandle AND host = :host")
    suspend fun getByCanonicalHandleAndHost(
        canonicalHandle: String,
        host: String,
    ): DbUser?

    @Query("SELECT COUNT(*) FROM DbUser")
    fun count(): Flow<Long>

    @Query("DELETE FROM DbUser")
    suspend fun clear()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertHistory(data: DbUserHistory)

    @Transaction
    @Query("SELECT * FROM DbUserHistory ORDER BY lastVisit DESC")
    fun getUserHistory(): PagingSource<Int, DbUserHistoryWithUser>

    @Transaction
    @Query("SELECT * FROM DbUserHistory ORDER BY lastVisit DESC LIMIT :limit")
    suspend fun getUserHistory(limit: Int): List<DbUserHistoryWithUser>

    @Transaction
    @Query(
        "SELECT * FROM DbUser " +
            "WHERE DbUser.name like :query OR DbUser.canonicalHandle like :query",
    )
    fun searchUser(query: String): PagingSource<Int, DbUser>

    @Query(
        "SELECT * FROM DbUser " +
            "WHERE DbUser.name LIKE :query ESCAPE '\\' OR DbUser.canonicalHandle LIKE :query ESCAPE '\\' " +
            "ORDER BY DbUser.name COLLATE NOCASE " +
            "LIMIT :limit",
    )
    suspend fun searchUser(
        query: String,
        limit: Int,
    ): List<DbUser>

    suspend fun searchUserLike(
        likePattern: String,
        limit: Int,
    ): List<DbUser> = searchUser(query = likePattern, limit = limit)

    @Query(
        "SELECT * FROM DbUser " +
            "WHERE DbUser.name LIKE :likePattern ESCAPE '\\' OR DbUser.canonicalHandle LIKE :likePattern ESCAPE '\\' " +
            "ORDER BY DbUser.name COLLATE NOCASE " +
            "LIMIT :limit OFFSET :offset",
    )
    suspend fun searchUserLikePage(
        likePattern: String,
        offset: Int,
        limit: Int,
    ): List<DbUser>

    @RawQuery(observedEntities = [DbUser::class])
    suspend fun searchUserRaw(query: RoomRawQuery): List<DbUser>

    suspend fun searchUserFts(
        ftsPhrase: String,
        likePattern: String,
        limit: Int,
    ): List<DbUser> =
        searchUserRaw(
            RoomRawQuery(
                sql =
                    "SELECT DbUser.* " +
                        "FROM DbUserSearchFts " +
                        "INNER JOIN DbUser ON DbUser.rowid = DbUserSearchFts.rowid " +
                        "WHERE DbUserSearchFts MATCH ? " +
                        "AND (DbUser.name LIKE ? ESCAPE '\\' OR DbUser.canonicalHandle LIKE ? ESCAPE '\\') " +
                        "ORDER BY DbUser.name COLLATE NOCASE " +
                        "LIMIT ?",
                onBindStatement = { statement ->
                    statement.bindText(1, ftsPhrase)
                    statement.bindText(2, likePattern)
                    statement.bindText(3, likePattern)
                    statement.bindLong(4, limit.toLong())
                },
            ),
        )

    suspend fun searchUserFtsPage(
        ftsPhrase: String,
        likePattern: String,
        offset: Int,
        limit: Int,
    ): List<DbUser> =
        searchUserRaw(
            RoomRawQuery(
                sql =
                    "SELECT DbUser.* " +
                        "FROM DbUserSearchFts " +
                        "INNER JOIN DbUser ON DbUser.rowid = DbUserSearchFts.rowid " +
                        "WHERE DbUserSearchFts MATCH ? " +
                        "AND (DbUser.name LIKE ? ESCAPE '\\' OR DbUser.canonicalHandle LIKE ? ESCAPE '\\') " +
                        "ORDER BY DbUser.name COLLATE NOCASE " +
                        "LIMIT ? OFFSET ?",
                onBindStatement = { statement ->
                    statement.bindText(1, ftsPhrase)
                    statement.bindText(2, likePattern)
                    statement.bindText(3, likePattern)
                    statement.bindLong(4, limit.toLong())
                    statement.bindLong(5, offset.toLong())
                },
            ),
        )

    @Query("DELETE FROM DbUserHistory WHERE accountType = :accountType")
    suspend fun deleteHistoryByAccountType(accountType: DbAccountType)

    @Query("DELETE FROM DbUserHistory WHERE accountType = :accountType AND userKey = :userKey")
    suspend fun deleteHistory(
        accountType: DbAccountType,
        userKey: MicroBlogKey,
    )

    @Query("SELECT * FROM DbUserRelation WHERE accountType = :accountType AND userKey = :userKey")
    fun getUserRelation(
        accountType: DbAccountType,
        userKey: MicroBlogKey,
    ): Flow<DbUserRelation?>

    @Query("SELECT * FROM DbUserRelation WHERE accountType = :accountType AND userKey = :userKey")
    suspend fun getUserRelationSync(
        accountType: DbAccountType,
        userKey: MicroBlogKey,
    ): DbUserRelation?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertUserRelation(relation: DbUserRelation)

    @Query("DELETE FROM DbUserRelation WHERE accountType = :accountType AND userKey = :userKey")
    suspend fun deleteUserRelation(
        accountType: DbAccountType,
        userKey: MicroBlogKey,
    )

    @Query("DELETE FROM DbUserRelation")
    suspend fun clearUserRelations()

    @Query("DELETE FROM DbUserRelation WHERE accountType = :accountType")
    suspend fun deleteRelationsByAccountType(accountType: DbAccountType)

    @Query("SELECT * FROM DbProfileTabs WHERE accountType = :accountType AND userKey = :userKey")
    fun getProfileTabs(
        accountType: DbAccountType,
        userKey: MicroBlogKey,
    ): Flow<DbProfileTabs?>

    @Query("SELECT * FROM DbProfileTabs WHERE accountType = :accountType AND userKey = :userKey")
    suspend fun getProfileTabsSync(
        accountType: DbAccountType,
        userKey: MicroBlogKey,
    ): DbProfileTabs?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertProfileTabs(profileTabs: DbProfileTabs)

    @Query("DELETE FROM DbProfileTabs WHERE accountType = :accountType AND userKey = :userKey")
    suspend fun deleteProfileTabs(
        accountType: DbAccountType,
        userKey: MicroBlogKey,
    )

    @Query("DELETE FROM DbProfileTabs WHERE accountType = :accountType")
    suspend fun deleteProfileTabsByAccountType(accountType: DbAccountType)

    @Query(
        "DELETE FROM DbUser WHERE host = :host " +
            "AND userKey NOT IN (SELECT userKey FROM DbUserHistory) " +
            "AND userKey NOT IN (SELECT userKey FROM DbUserRelation) " +
            "AND userKey NOT IN (SELECT userKey FROM DbProfileTabs) " +
            "AND userKey NOT IN (SELECT memberKey FROM DbListMember) " +
            "AND userKey NOT IN (SELECT userKey FROM DbMessageRoomReference) " +
            "AND NOT EXISTS (SELECT 1 FROM DbStatus WHERE statusKey LIKE '%@' || :host)",
    )
    suspend fun deleteOrphanedUsersByHost(host: String)

    @Query("DELETE FROM DbProfileTabs")
    suspend fun clearProfileTabs()
}

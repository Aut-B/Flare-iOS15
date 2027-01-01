package dev.dimension.flare.data.database.cache.dao

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import androidx.room3.Transaction
import androidx.room3.Update
import androidx.room3.Upsert
import dev.dimension.flare.data.database.cache.model.DbStatus
import dev.dimension.flare.data.database.cache.model.DbStatusContent
import dev.dimension.flare.data.database.cache.model.DbStatusSearch
import dev.dimension.flare.data.database.cache.model.DbStatusWithReference
import dev.dimension.flare.data.database.cache.model.authorUserKey
import dev.dimension.flare.data.database.cache.model.hasMultiUser
import dev.dimension.flare.model.DbAccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiTimelineV2
import kotlinx.coroutines.flow.Flow

internal data class DbStatusVersion(
    val id: String,
    val contentFingerprint: Long,
    val renderHash: Int,
)

@Dao
internal interface StatusDao {
    @Upsert
    suspend fun insert(status: DbStatus)

    @Upsert
    suspend fun insertAll(statuses: List<DbStatus>)

    @Insert
    suspend fun insertNew(statuses: List<DbStatus>)

    @Update
    suspend fun updateExisting(statuses: List<DbStatus>)

    @Query("SELECT * FROM DbStatus WHERE statusKey = :statusKey AND accountType = :accountType")
    fun get(
        statusKey: MicroBlogKey,
        accountType: DbAccountType,
    ): Flow<DbStatus?>

    @Query("SELECT * FROM DbStatus WHERE statusKey = :statusKey AND accountType = :accountType")
    suspend fun getSync(
        statusKey: MicroBlogKey,
        accountType: DbAccountType,
    ): DbStatus?

    @Transaction
    @Query("SELECT * FROM DbStatus WHERE statusKey = :statusKey AND accountType = :accountType")
    fun getWithReferences(
        statusKey: MicroBlogKey,
        accountType: DbAccountType,
    ): Flow<DbStatusWithReference?>

    @Transaction
    @Query("SELECT * FROM DbStatus WHERE statusKey = :statusKey AND accountType = :accountType")
    suspend fun getWithReferencesSync(
        statusKey: MicroBlogKey,
        accountType: DbAccountType,
    ): DbStatusWithReference?

    @Query("SELECT * FROM DbStatus WHERE accountType = :accountType AND statusKey IN (:statusKeys)")
    suspend fun getByKeys(
        statusKeys: List<MicroBlogKey>,
        accountType: DbAccountType,
    ): List<DbStatus>

    @Query("SELECT id, contentFingerprint, renderHash FROM DbStatus WHERE id IN (:ids)")
    suspend fun getVersions(ids: List<String>): List<DbStatusVersion>

    @Query("SELECT id, contentFingerprint, renderHash FROM DbStatus WHERE statusKey = :statusKey AND accountType = :accountType LIMIT 1")
    suspend fun getVersionByKey(
        statusKey: MicroBlogKey,
        accountType: DbAccountType,
    ): DbStatusVersion?

    @Query("SELECT id FROM DbStatus WHERE statusKey = :statusKey AND accountType = :accountType LIMIT 1")
    suspend fun getIdByKey(
        statusKey: MicroBlogKey,
        accountType: DbAccountType,
    ): String?

    @Upsert
    suspend fun upsertSearch(item: DbStatusSearch)

    @Upsert
    suspend fun upsertSearchAll(items: List<DbStatusSearch>)

    @Query("DELETE FROM DbStatusSearch WHERE statusId = :statusId")
    suspend fun deleteSearch(statusId: String)

    @Query("DELETE FROM DbStatusSearch WHERE statusId IN (:statusIds)")
    suspend fun deleteSearchByIds(statusIds: List<String>)

    @Query("DELETE FROM DbStatusSearch WHERE statusId IN (SELECT id FROM DbStatus WHERE accountType = :accountType)")
    suspend fun deleteSearchByAccountType(accountType: DbAccountType)

    @Query("DELETE FROM DbStatusSearch WHERE statusId IN (SELECT id FROM DbStatus WHERE statusKey = :statusKey AND accountType = :accountType)")
    suspend fun deleteSearchByKey(
        statusKey: MicroBlogKey,
        accountType: DbAccountType,
    )

    @Query("DELETE FROM DbStatusSearch")
    suspend fun clearSearch()

    @Query(
        "UPDATE DbStatus SET content = :content, contentFingerprint = :contentFingerprint, " +
            "renderHash = :renderHash, authorUserKey = :authorUserKey, hasMultiUser = :hasMultiUser " +
            "WHERE statusKey = :statusKey AND accountType = :accountType",
    )
    suspend fun updateStoredContent(
        statusKey: MicroBlogKey,
        accountType: DbAccountType,
        content: DbStatusContent,
        contentFingerprint: Long,
        renderHash: Int,
        authorUserKey: MicroBlogKey?,
        hasMultiUser: Boolean,
    )

    @Transaction
    suspend fun update(
        statusKey: MicroBlogKey,
        accountType: DbAccountType,
        content: UiTimelineV2,
        renderHash: Int,
        text: String?,
    ) {
        val storedContent = DbStatusContent.encode(content)
        updateStoredContent(
            statusKey = statusKey,
            accountType = accountType,
            content = storedContent,
            contentFingerprint = storedContent.fingerprint,
            renderHash = renderHash,
            authorUserKey = storedContent.value.authorUserKey(),
            hasMultiUser = storedContent.value.hasMultiUser(),
        )
        val statusId = getIdByKey(statusKey = statusKey, accountType = accountType) ?: return
        if (!text.isNullOrBlank()) {
            upsertSearch(DbStatusSearch(statusId = statusId, text = text))
        } else {
            deleteSearch(statusId)
        }
    }

    @Query("DELETE FROM DbStatus WHERE statusKey = :statusKey AND accountType = :accountType")
    suspend fun deleteStatusRow(
        statusKey: MicroBlogKey,
        accountType: DbAccountType,
    )

    @Transaction
    suspend fun delete(
        statusKey: MicroBlogKey,
        accountType: DbAccountType,
    ) {
        deleteSearchByKey(statusKey = statusKey, accountType = accountType)
        deleteStatusRow(statusKey = statusKey, accountType = accountType)
    }

    @Query("DELETE FROM DbStatus WHERE accountType = :accountType")
    suspend fun deleteStatusesByAccountType(accountType: DbAccountType)

    @Transaction
    suspend fun deleteByAccountType(accountType: DbAccountType) {
        deleteSearchByAccountType(accountType)
        deleteStatusesByAccountType(accountType)
    }

    @Query(
        "SELECT DISTINCT accountType FROM DbStatus " +
            "UNION SELECT DISTINCT accountType FROM DbUserRelation " +
            "UNION SELECT DISTINCT accountType FROM DbProfileTabs " +
            "UNION SELECT DISTINCT accountType FROM DbUserHistory " +
            "UNION SELECT DISTINCT accountType FROM DbEmojiHistory " +
            "UNION SELECT DISTINCT accountType FROM DbDirectMessageTimeline " +
            "UNION SELECT DISTINCT accountType FROM DbList " +
            "UNION SELECT DISTINCT accountType FROM DbListPaging " +
            "UNION SELECT DISTINCT accountType FROM DbMangaState " +
            "UNION SELECT DISTINCT accountType FROM DbMangaChapterProgress " +
            "UNION SELECT DISTINCT accountType FROM DbSearchProfileHistory",
    )
    suspend fun getDistinctAccountTypesAcrossCache(): List<DbAccountType>

    @Query("SELECT COUNT(*) FROM DbStatus")
    fun count(): Flow<Long>

    @Query("DELETE FROM DbStatus")
    suspend fun clearStatuses()

    @Transaction
    suspend fun clear() {
        clearSearch()
        clearStatuses()
    }
}

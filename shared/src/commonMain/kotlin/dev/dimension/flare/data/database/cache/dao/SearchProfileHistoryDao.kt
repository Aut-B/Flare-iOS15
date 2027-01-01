package dev.dimension.flare.data.database.cache.dao

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import dev.dimension.flare.data.database.cache.model.DbSearchProfileHistory
import dev.dimension.flare.model.DbAccountType
import dev.dimension.flare.model.MicroBlogKey
import kotlinx.coroutines.flow.Flow

@Dao
internal interface SearchProfileHistoryDao {
    @Query(
        "SELECT * FROM DbSearchProfileHistory " +
            "WHERE accountType = :accountType " +
            "ORDER BY searchedAt DESC, rowid DESC " +
            "LIMIT :limit",
    )
    fun observeByAccountType(
        accountType: DbAccountType,
        limit: Int,
    ): Flow<List<DbSearchProfileHistory>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: DbSearchProfileHistory)

    @Query(
        "DELETE FROM DbSearchProfileHistory " +
            "WHERE accountType = :accountType " +
            "AND _id NOT IN (" +
            "SELECT _id FROM DbSearchProfileHistory " +
            "WHERE accountType = :accountType " +
            "ORDER BY searchedAt DESC, rowid DESC " +
            "LIMIT :limit" +
            ")",
    )
    suspend fun trimToLimit(
        accountType: DbAccountType,
        limit: Int,
    )

    @Query("DELETE FROM DbSearchProfileHistory WHERE accountType = :accountType AND userKey = :userKey")
    suspend fun delete(
        accountType: DbAccountType,
        userKey: MicroBlogKey,
    )

    @Query("DELETE FROM DbSearchProfileHistory WHERE accountType = :accountType")
    suspend fun deleteByAccountType(accountType: DbAccountType)
}

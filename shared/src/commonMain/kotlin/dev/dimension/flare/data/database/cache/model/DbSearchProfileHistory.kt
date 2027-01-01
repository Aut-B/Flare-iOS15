package dev.dimension.flare.data.database.cache.model

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey
import dev.dimension.flare.model.DbAccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiProfile

@Entity(
    indices = [
        Index(value = ["accountType", "userKey"], unique = true),
        Index(value = ["accountType", "searchedAt"]),
    ],
)
internal data class DbSearchProfileHistory(
    val accountType: DbAccountType,
    val userKey: MicroBlogKey,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB)
    val profile: UiProfile,
    val searchedAt: Long,
    @PrimaryKey
    val _id: String = "$accountType-$userKey",
)

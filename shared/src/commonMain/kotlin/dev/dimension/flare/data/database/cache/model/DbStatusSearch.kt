package dev.dimension.flare.data.database.cache.model

import androidx.room3.Entity
import androidx.room3.PrimaryKey

@Entity(tableName = "DbStatusSearch")
internal data class DbStatusSearch(
    @PrimaryKey
    val statusId: String,
    val text: String,
)

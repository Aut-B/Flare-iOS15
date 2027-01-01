package dev.dimension.flare.data.database.cache.model

import androidx.room3.Entity
import androidx.room3.PrimaryKey

@Entity(tableName = "DbTimelineRevision")
internal data class DbTimelineRevision(
    @PrimaryKey
    val pagingKey: String,
    val revision: Long = 0L,
)

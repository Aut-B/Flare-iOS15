package dev.dimension.flare.data.database.cache.model

import androidx.room3.ColumnInfo
import androidx.room3.ColumnTypeConverter
import androidx.room3.Embedded
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey
import androidx.room3.Relation
import dev.dimension.flare.common.decodeProtobuf
import dev.dimension.flare.common.encodeProtobuf
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.model.ReferenceType
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.UiTimelineV2
import kotlinx.serialization.Serializable
import kotlin.time.Instant
import kotlin.uuid.Uuid

@Entity(
    indices = [
        Index(
            value = ["statusId", "pagingKey", "_id"],
        ),
        Index(
            value = ["pagingKey", "sortId"],
        ),
        Index(
            value = ["messageUserKey"],
        ),
    ],
)
internal data class DbPagingTimeline(
    val pagingKey: String,
    val statusId: String,
    val sortId: Long,
    val isGap: Boolean = false,
    val messageRenderHash: Int? = null,
    val semanticReferenceSignature: Long = 0L,
    val presentationReferenceSignature: Long = 0L,
    val contentRevision: Long = 0,
    val notificationKey: MicroBlogKey? = null,
    val messageUserKey: MicroBlogKey? = null,
    @PrimaryKey
    val _id: String = createId(pagingKey, statusId),
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB)
    val message: UiTimelineV2.Message? = null,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB)
    val replyPreview: DbReplyPreview? = null,
) {
    internal companion object {
        fun createId(
            pagingKey: String,
            statusId: String,
        ): String = "${pagingKey.length}:$pagingKey$statusId"
    }
}

@Serializable
internal data class DbReplyPreview(
    val target: ClickEvent? = null,
    val totalCount: Long? = null,
)

@Entity(
    tableName = "timeline_item_presentation_reference",
    primaryKeys = ["pagingKey", "timelineId", "presentationType", "referenceStatusId"],
    indices = [
        Index(
            value = ["referenceStatusId", "presentationType", "pagingKey", "timelineId"],
        ),
    ],
)
internal data class DbTimelineItemPresentationReference(
    val pagingKey: String,
    val timelineId: String,
    val referenceStatusId: String,
    val presentationType: DbTimelineItemPresentationType,
    val referenceOrder: Int = 0,
)

internal enum class DbTimelineItemPresentationType {
    InlineParent,
    Quote,
    Repost,
    ReplyPreviewItem,
}

@Entity
internal data class DbPagingKey(
    @PrimaryKey
    val pagingKey: String,
    val nextKey: String? = null,
    val prevKey: String? = null,
    val generation: String = Uuid.random().toString(),
    val revision: Long = 0,
    val sourceHeads: String = "{}",
    val accountKeys: String = "[]",
)

internal data class DbPagingTimelineWithStatus(
    @Embedded
    val timeline: DbPagingTimeline,
    @Relation(
        parentColumns = ["status_id"],
        entityColumns = ["entityKey"],
        entity = DbTranslation::class,
    )
    val statusTranslations: List<DbTranslation> = emptyList(),
    @Relation(
        parentColumns = ["status_id"],
        entityColumns = ["statusId"],
        entity = DbStatusReference::class,
    )
    val references: List<DbStatusReferenceWithStatus> = emptyList(),
    @Embedded(prefix = "status_")
    val statusData: DbStatus,
    @Relation(
        parentColumns = ["pagingKey", "_id"],
        entityColumns = ["pagingKey", "timelineId"],
        entity = DbTimelineItemPresentationReference::class,
    )
    val presentationReferences: List<DbTimelineItemPresentationReferenceWithStatus> = emptyList(),
) {
    constructor(
        timeline: DbPagingTimeline,
        status: DbStatusWithReference,
        presentationReferences: List<DbTimelineItemPresentationReferenceWithStatus> = emptyList(),
    ) : this(
        timeline = timeline,
        statusTranslations = status.status.translations,
        references = status.references,
        statusData = status.status.data,
        presentationReferences = presentationReferences,
    )

    val status: DbStatusWithReference
        get() =
            DbStatusWithReference(
                status =
                    DbStatusWithUser(
                        data = statusData,
                        translations = statusTranslations,
                    ),
                references = references,
            )
}

internal data class DbStatusWithUser(
    @Embedded
    val data: DbStatus,
    @Relation(
        parentColumns = ["id"],
        entityColumns = ["entityKey"],
        entity = DbTranslation::class,
    )
    val translations: List<DbTranslation> = emptyList(),
)

internal fun DbPagingTimelineWithStatus.preTranslationStatuses(): List<DbStatus> =
    buildList {
        add(statusData)
        references.mapNotNullTo(this) { it.status?.data }
        presentationReferences.forEach { reference ->
            reference.status?.let {
                add(it.status.data)
                it.references.mapNotNullTo(this) { it.status?.data }
            }
        }
    }

internal data class DbStatusReferenceWithStatus(
    @Embedded
    val reference: DbStatusReference,
    @Relation(
        parentColumns = ["referenceStatusId"],
        entityColumns = ["id"],
        entity = DbStatus::class,
    )
    val status: DbStatusWithUser?,
)

internal data class DbTimelineItemPresentationReferenceWithStatus(
    @Embedded
    val reference: DbTimelineItemPresentationReference,
    @Relation(
        parentColumns = ["referenceStatusId"],
        entityColumns = ["id"],
        entity = DbStatus::class,
    )
    val status: DbStatusWithReference?,
)

internal data class DbStatusWithReference(
    @Embedded
    val status: DbStatusWithUser,
    @Relation(
        parentColumns = ["id"],
        entityColumns = ["statusId"],
        entity = DbStatusReference::class,
    )
    val references: List<DbStatusReferenceWithStatus>,
)

internal class StatusConverter {
    @ColumnTypeConverter
    fun fromReferenceType(value: ReferenceType): String = value.name

    @ColumnTypeConverter
    fun toReferenceType(value: String): ReferenceType = ReferenceType.valueOf(value)

    @ColumnTypeConverter
    fun fromTimelineItemPresentationType(value: DbTimelineItemPresentationType): String = value.name

    @ColumnTypeConverter
    fun toTimelineItemPresentationType(value: String): DbTimelineItemPresentationType = DbTimelineItemPresentationType.valueOf(value)

    @ColumnTypeConverter
    fun fromTimelineMessage(value: UiTimelineV2.Message?): ByteArray? = value?.encodeProtobuf<UiTimelineV2.Message>()

    @ColumnTypeConverter
    fun toTimelineMessage(value: ByteArray?): UiTimelineV2.Message? = value?.decodeProtobuf<UiTimelineV2.Message>()

    @ColumnTypeConverter
    fun fromReplyPreview(value: DbReplyPreview?): ByteArray? = value?.encodeProtobuf()

    @ColumnTypeConverter
    fun toReplyPreview(value: ByteArray?): DbReplyPreview? = value?.decodeProtobuf<DbReplyPreview>()

    @ColumnTypeConverter
    fun fromTimestamp(value: Instant): Long = value.toEpochMilliseconds()

    @ColumnTypeConverter
    fun toTimestamp(value: Long): Instant = Instant.fromEpochMilliseconds(value)
}

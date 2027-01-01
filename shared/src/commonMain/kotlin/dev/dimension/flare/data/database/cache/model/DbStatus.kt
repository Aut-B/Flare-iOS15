package dev.dimension.flare.data.database.cache.model

import androidx.room3.ColumnInfo
import androidx.room3.ColumnTypeConverter
import androidx.room3.Entity
import androidx.room3.Ignore
import androidx.room3.Index
import androidx.room3.PrimaryKey
import dev.dimension.flare.common.decodeProtobuf
import dev.dimension.flare.common.encodeProtobuf
import dev.dimension.flare.data.database.cache.compressCacheBlob
import dev.dimension.flare.data.database.cache.decompressCacheBlob
import dev.dimension.flare.data.database.cache.fnv1a64
import dev.dimension.flare.model.DbAccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.bindMediaProxy

@Entity(
    indices = [
        Index(value = ["accountType", "statusKey"], unique = true),
        Index(value = ["id", "contentFingerprint", "renderHash"]),
        Index(value = ["accountType", "authorUserKey"]),
    ],
)
internal data class DbStatus(
    @PrimaryKey
    val id: String,
    val statusKey: MicroBlogKey,
    val accountType: DbAccountType,
    val contentFingerprint: Long,
    val renderHash: Int,
    val authorUserKey: MicroBlogKey?,
    val hasMultiUser: Boolean,
    @ColumnInfo(name = "content", typeAffinity = ColumnInfo.BLOB)
    val storedContent: DbStatusContent,
) {
    @Ignore
    constructor(
        statusKey: MicroBlogKey,
        accountType: DbAccountType,
        content: UiTimelineV2,
        renderHash: Int,
        id: String = createId(accountType = accountType, statusKey = statusKey),
    ) : this(
        id = id,
        statusKey = statusKey,
        accountType = accountType,
        preparedContent = DbStatusContent.encode(content),
        renderHash = renderHash,
    )

    @Ignore
    private constructor(
        id: String,
        statusKey: MicroBlogKey,
        accountType: DbAccountType,
        preparedContent: DbStatusContent,
        renderHash: Int,
    ) : this(
        id = id,
        statusKey = statusKey,
        accountType = accountType,
        contentFingerprint = preparedContent.fingerprint,
        renderHash = renderHash,
        authorUserKey = preparedContent.value.authorUserKey(),
        hasMultiUser = preparedContent.value.hasMultiUser(),
        storedContent = preparedContent,
    )

    @get:Ignore
    val content: UiTimelineV2
        get() = storedContent.value

    companion object {
        fun createId(
            accountType: DbAccountType,
            statusKey: MicroBlogKey,
        ): String = "${accountType}_$statusKey"
    }
}

internal fun UiTimelineV2.authorUserKey(): MicroBlogKey? =
    when (this) {
        is UiTimelineV2.Post -> user?.key
        is UiTimelineV2.User -> value.key
        is UiTimelineV2.Message -> user?.key
        else -> null
    }

internal fun UiTimelineV2.hasMultiUser(): Boolean =
    when (this) {
        is UiTimelineV2.UserList -> true
        is UiTimelineV2.User -> message?.user?.key != null && message.user.key != value.key
        else -> false
    }

internal class DbStatusContent private constructor(
    val value: UiTimelineV2,
    private val encoded: ByteArray?,
    val fingerprint: Long,
) {
    override fun equals(other: Any?): Boolean = other is DbStatusContent && value == other.value

    override fun hashCode(): Int = value.hashCode()

    companion object {
        fun encode(value: UiTimelineV2): DbStatusContent {
            val encoded = value.encodeProtobuf<UiTimelineV2>()
            return DbStatusContent(
                value = value.bindMediaProxy(),
                encoded = encoded,
                fingerprint = encoded.fnv1a64(),
            )
        }

        fun decode(encoded: ByteArray): DbStatusContent =
            DbStatusContent(
                value = encoded.decodeProtobuf<UiTimelineV2>().bindMediaProxy(),
                encoded = null,
                fingerprint = 0,
            )

        fun bytes(value: DbStatusContent): ByteArray = value.encoded ?: value.value.encodeProtobuf<UiTimelineV2>()
    }
}

internal class DbStatusContentConverter {
    @ColumnTypeConverter
    fun fromContent(value: DbStatusContent): ByteArray = compressCacheBlob(DbStatusContent.bytes(value))

    @ColumnTypeConverter
    fun toContent(value: ByteArray): DbStatusContent = DbStatusContent.decode(decompressCacheBlob(value))
}

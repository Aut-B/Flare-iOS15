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
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiRelation

@Entity(
    indices = [
        Index(value = ["canonicalHandle", "host"], unique = true),
    ],
)
internal data class DbUser(
    @PrimaryKey
    val userKey: MicroBlogKey,
    val name: String,
    val canonicalHandle: String,
    val host: String,
    val contentFingerprint: Long,
    @ColumnInfo(name = "content", typeAffinity = ColumnInfo.BLOB)
    val storedContent: DbUserContent,
) {
    @Ignore
    constructor(
        userKey: MicroBlogKey,
        name: String,
        canonicalHandle: String,
        host: String,
        content: UiProfile,
    ) : this(
        userKey = userKey,
        name = name,
        canonicalHandle = canonicalHandle,
        host = host,
        preparedContent = DbUserContent.encode(content),
    )

    @Ignore
    private constructor(
        userKey: MicroBlogKey,
        name: String,
        canonicalHandle: String,
        host: String,
        preparedContent: DbUserContent,
    ) : this(
        userKey = userKey,
        name = name,
        canonicalHandle = canonicalHandle,
        host = host,
        contentFingerprint = preparedContent.fingerprint,
        storedContent = preparedContent,
    )

    @get:Ignore
    val content: UiProfile
        get() = storedContent.value
}

internal class DbUserContent private constructor(
    val value: UiProfile,
    private val encoded: ByteArray?,
    val fingerprint: Long,
) {
    override fun equals(other: Any?): Boolean = other is DbUserContent && value == other.value

    override fun hashCode(): Int = value.hashCode()

    companion object {
        fun encode(value: UiProfile): DbUserContent {
            val encoded = value.encodeProtobuf<UiProfile>()
            return DbUserContent(
                value = value,
                encoded = encoded,
                fingerprint = encoded.fnv1a64(),
            )
        }

        fun decode(encoded: ByteArray): DbUserContent =
            DbUserContent(
                value = encoded.decodeProtobuf<UiProfile>(),
                encoded = null,
                fingerprint = 0L,
            )

        fun bytes(value: DbUserContent): ByteArray = value.encoded ?: value.value.encodeProtobuf<UiProfile>()
    }
}

internal class DbUserContentConverter {
    @ColumnTypeConverter
    fun fromContent(value: DbUserContent): ByteArray = compressCacheBlob(DbUserContent.bytes(value))

    @ColumnTypeConverter
    fun toContent(value: ByteArray): DbUserContent = DbUserContent.decode(decompressCacheBlob(value))
}

@Entity(
    primaryKeys = ["accountType", "userKey"],
)
internal data class DbUserRelation(
    val accountType: DbAccountType,
    val userKey: MicroBlogKey,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB)
    val relation: UiRelation,
)

@Entity(
    primaryKeys = ["accountType", "userKey"],
)
internal data class DbProfileTabs(
    val accountType: DbAccountType,
    val userKey: MicroBlogKey,
    val tabsJson: String,
)

package dev.dimension.flare.data.database.adapter

import androidx.room3.ColumnTypeConverter
import dev.dimension.flare.common.decodeProtobuf
import dev.dimension.flare.common.encodeProtobuf
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.DbAccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiDMItem
import dev.dimension.flare.ui.model.UiDMRoom
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiRelation
import dev.dimension.flare.ui.model.UiTimelineV2

internal class AccountTypeConverter {
    @ColumnTypeConverter
    fun fromString(value: String): DbAccountType =
        when {
            value == GUEST_PREFIX -> AccountType.Guest
            value.startsWith(GUEST_HOST_PREFIX) -> AccountType.GuestHost(value.substring(GUEST_HOST_PREFIX.length))
            value.startsWith(SPECIFIC_PREFIX) ->
                decodeLengthPrefixedPair(value, SPECIFIC_PREFIX.length) { id, host ->
                    AccountType.Specific(MicroBlogKey(id = id, host = host))
                }
            value.startsWith(GUEST_PLUGIN_PREFIX) ->
                decodeLengthPrefixedPair(value, GUEST_PLUGIN_PREFIX.length) { platformId, host ->
                    AccountType.GuestPlugin(platformId = platformId, host = host)
                }
            else -> throw IllegalArgumentException("Invalid DbAccountType encoding: $value")
        }

    @ColumnTypeConverter
    fun fromEnum(value: DbAccountType): String =
        when (value) {
            AccountType.Guest -> GUEST_PREFIX
            is AccountType.GuestHost -> "$GUEST_HOST_PREFIX${value.host}"
            is AccountType.Specific -> "$SPECIFIC_PREFIX${value.accountKey.id.length}:${value.accountKey.id}:${value.accountKey.host}"
            is AccountType.GuestPlugin -> "$GUEST_PLUGIN_PREFIX${value.platformId.length}:${value.platformId}:${value.host}"
        }

    @ColumnTypeConverter
    fun fromUiProfile(value: UiProfile): ByteArray = value.encodeProtobuf()

    @ColumnTypeConverter
    fun toUiProfile(value: ByteArray): UiProfile = value.decodeProtobuf()

    @ColumnTypeConverter
    fun fromUiTimelineV2(value: UiTimelineV2): ByteArray = value.encodeProtobuf()

    @ColumnTypeConverter
    fun toUiTimelineV2(value: ByteArray): UiTimelineV2 = value.decodeProtobuf()

    @ColumnTypeConverter
    fun fromUiDMRoom(value: UiDMRoom): ByteArray = value.encodeProtobuf()

    @ColumnTypeConverter
    fun toUiDMRoom(value: ByteArray): UiDMRoom = value.decodeProtobuf()

    @ColumnTypeConverter
    fun fromUiDMItem(value: UiDMItem): ByteArray = value.encodeProtobuf()

    @ColumnTypeConverter
    fun toUiDMItem(value: ByteArray): UiDMItem = value.decodeProtobuf()

    @ColumnTypeConverter
    fun fromUiRelation(value: UiRelation): ByteArray = value.encodeProtobuf()

    @ColumnTypeConverter
    fun toUiRelation(value: ByteArray): UiRelation = value.decodeProtobuf()
}

private inline fun decodeLengthPrefixedPair(
    value: String,
    startIndex: Int,
    create: (first: String, second: String) -> DbAccountType,
): DbAccountType {
    val sepIndex = value.indexOf(':', startIndex = startIndex)
    if (sepIndex <= startIndex) {
        throw IllegalArgumentException("Invalid DbAccountType encoding: $value")
    }
    val remainingAfterSep = value.length - sepIndex - 1
    var firstLength = 0
    for (i in startIndex until sepIndex) {
        val digit = value[i] - '0'
        if (digit !in 0..9 || digit > remainingAfterSep || firstLength > (remainingAfterSep - digit) / 10) {
            throw IllegalArgumentException("Invalid DbAccountType encoding: $value")
        }
        firstLength = firstLength * 10 + digit
    }
    val firstStart = sepIndex + 1
    val firstEnd = firstStart + firstLength
    if (firstEnd >= value.length || value[firstEnd] != ':') {
        throw IllegalArgumentException("Invalid DbAccountType encoding: $value")
    }
    return create(
        value.substring(firstStart, firstEnd),
        value.substring(firstEnd + 1),
    )
}

private const val GUEST_PREFIX = "g"
private const val GUEST_HOST_PREFIX = "gh:"
private const val SPECIFIC_PREFIX = "s:"
private const val GUEST_PLUGIN_PREFIX = "gp:"

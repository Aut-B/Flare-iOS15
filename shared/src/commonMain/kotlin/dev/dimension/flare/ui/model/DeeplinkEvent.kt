package dev.dimension.flare.ui.model

import dev.dimension.flare.data.datasource.microblog.PostEvent
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromHexString
import kotlinx.serialization.encodeToHexString
import kotlinx.serialization.protobuf.ProtoBuf

@Serializable
@OptIn(ExperimentalSerializationApi::class)
internal data class DeeplinkEvent(
    val accountKey: MicroBlogKey? = null,
    val translationEvent: TranslationEvent? = null,
    val postEvent: PostEvent? = null,
) {
    init {
        require((translationEvent == null) xor (postEvent == null)) {
            "Exactly one deeplink event payload must be provided"
        }
        require(postEvent == null || accountKey != null) {
            "accountKey must be provided for postEvent"
        }
    }

    companion object {
        const val SCHEME = "flare-event"

        fun parse(uri: String): DeeplinkEvent? =
            runCatching {
                ProtoBuf.decodeFromHexString<DeeplinkEvent>(uri.removePrefix("$SCHEME://"))
            }.getOrNull()

        fun isDeeplinkEvent(uri: String): Boolean = uri.startsWith("$SCHEME://")
    }

    fun toUri(): String = "$SCHEME://${ProtoBuf.encodeToHexString(this)}"

    @Serializable
    sealed interface TranslationEvent {
        @Serializable
        data class TranslateStatus(
            val accountType: AccountType,
            val statusKey: MicroBlogKey,
        ) : TranslationEvent

        @Serializable
        data class ShowOriginalStatus(
            val accountType: AccountType,
            val statusKey: MicroBlogKey,
        ) : TranslationEvent

        @Serializable
        data class RetryStatus(
            val accountType: AccountType,
            val statusKey: MicroBlogKey,
        ) : TranslationEvent

        @Serializable
        data class TranslateProfile(
            val userKey: MicroBlogKey,
        ) : TranslationEvent

        @Serializable
        data class ShowOriginalProfile(
            val userKey: MicroBlogKey,
        ) : TranslationEvent

        @Serializable
        data class RetryProfile(
            val userKey: MicroBlogKey,
        ) : TranslationEvent
    }
}

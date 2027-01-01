package dev.dimension.flare.data.network.xqt.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal class InboxConversation(
    @SerialName(value = "name")
    val name: kotlin.String? = null,
    @SerialName(value = "conversation_id")
    val conversationId: kotlin.String? = null,
    @SerialName(value = "type")
    val type: kotlin.String? = null,
    @SerialName(value = "participants")
    val participants: kotlin.collections.List<InboxConversationParticipantsInner>? = null,
    @SerialName(value = "last_read_event_id")
    val lastReadEventId: kotlin.String? = null,
    @SerialName(value = "trusted")
    val trusted: kotlin.Boolean? = null,
    @SerialName(value = "muted")
    val muted: kotlin.Boolean? = null,
    @SerialName(value = "status")
    val status: kotlin.String? = null,
    @SerialName(value = "min_entry_id")
    val minEntryId: kotlin.String? = null,
    @SerialName(value = "max_entry_id")
    val maxEntryId: kotlin.String? = null,
)

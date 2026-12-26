package dev.dimension.flare.data.network.xqt.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal class InboxTimelineEntry(
    @SerialName(value = "message")
    val message: InboxTimelineMessageEntryMessage? = null,
)

package dev.dimension.flare.data.network.xqt.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal class FleetlineResponse(
    val threads: List<Thread>? = null,
)

@Serializable
internal class Thread(
    @SerialName("live_content")
    val liveContent: LiveContent? = null,
)

@Serializable
internal class LiveContent(
    val audiospace: AudiospaceData? = null,
)

@Serializable
internal class AudiospaceData(
    @SerialName("broadcast_id")
    val broadcastID: String? = null,
    val title: String? = null,
    @SerialName("creator_twitter_user_id")
    val creatorTwitterUserID: Long? = null,
    @SerialName("admin_twitter_user_ids")
    val adminTwitterUserIDS: List<Long>? = null,
    @SerialName("ended_at")
    val endedAt: String? = null,
    val guests: List<Guest>? = null,
    val listeners: List<Double>? = null,
)

@Serializable
internal data class Guest(
    @SerialName("user_id")
    val userID: String? = null,
    @SerialName("session_uuid")
    val sessionUUID: String? = null,
    @SerialName("twitter_user_id")
    val twitterUserID: Double? = null,
)

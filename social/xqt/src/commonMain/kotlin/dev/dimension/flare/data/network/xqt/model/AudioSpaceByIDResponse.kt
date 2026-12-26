package dev.dimension.flare.data.network.xqt.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal class AudioSpaceByIDResponse(
    val data: Data? = null,
)

@Serializable
internal class Data(
    val audioSpace: AudioSpace? = null,
)

@Serializable
internal class AudioSpace(
    val metadata: Metadata? = null,
    val participants: Participants? = null,
)

@Serializable
internal class Metadata(
    @SerialName("rest_id")
    val restID: String? = null,
    val state: String? = null,
    val title: String? = null,
    @SerialName("media_key")
    val mediaKey: String? = null,
    @SerialName("ended_at")
    val endedAt: Long? = null,
    @SerialName("creator_results")
    val creatorResults: RResults? = null,
)

internal typealias RResults = UserResults

@Serializable
internal class Participants(
    val admins: List<Admin>? = null,
    val speakers: List<Admin>? = null,
    val listeners: List<Admin>? = null,
)

@Serializable
internal class Admin(
    @SerialName("twitter_screen_name")
    val twitterScreenName: String? = null,
    @SerialName("display_name")
    val displayName: String? = null,
    @SerialName("avatar_url")
    val avatarURL: String? = null,
    @SerialName("user_results")
    val userResults: AudioUserResults? = null,
)

@Serializable
internal class AudioUserResults(
    @SerialName("rest_id")
    val restID: String? = null,
)

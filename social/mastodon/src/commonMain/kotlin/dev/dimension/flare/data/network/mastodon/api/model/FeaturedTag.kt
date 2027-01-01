package dev.dimension.flare.data.network.mastodon.api.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive

@Serializable
internal data class FeaturedTag(
    val id: String = "",
    val name: String = "",
    val url: String? = null,
    @SerialName("statuses_count")
    val statusesCount: JsonPrimitive? = null,
    @SerialName("last_status_at")
    val lastStatusAt: String? = null,
)

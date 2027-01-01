package dev.dimension.flare.data.network.mastodon.api.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

@Serializable
internal data class Source(
    val privacy: String? = null,
    val sensitive: Boolean? = null,
    val language: String? = null,
    val note: String? = null,
    val fields: JsonArray? = null,
    @SerialName("follow_requests_count")
    val followRequestsCount: Long? = null,
)

internal fun Source.parsedFields(): List<Field>? =
    fields?.let { array ->
        val parsed =
            array.mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                val name = (obj["name"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                val value = (obj["value"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                if (name == null && value == null) {
                    null
                } else {
                    Field(
                        name = name,
                        value = value,
                    )
                }
            }
        if (array.isNotEmpty() && parsed.isEmpty()) null else parsed
    }

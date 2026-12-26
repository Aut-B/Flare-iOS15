package dev.dimension.flare.data.network.xqt.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal class SearchTypeaheadResponse(
    val users: List<SearchTypeaheadUser> = emptyList(),
    val topics: List<SearchTypeaheadTopic> = emptyList(),
)

@Serializable
internal class SearchTypeaheadUser(
    val id: Long? = null,
    @SerialName("id_str")
    val idStr: String? = null,
    val name: String? = null,
    @SerialName("screen_name")
    val screenName: String? = null,
    @SerialName("profile_image_url_https")
    val profileImageUrlHttps: String? = null,
    @SerialName("profile_image_url")
    val profileImageUrl: String? = null,
    val verified: Boolean = false,
    @SerialName("ext_is_blue_verified")
    val isBlueVerified: Boolean = false,
    @SerialName("is_protected")
    val isProtected: Boolean = false,
    val location: String? = null,
)

@Serializable
internal class SearchTypeaheadTopic(
    val topic: String? = null,
)

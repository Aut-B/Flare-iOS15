package dev.dimension.flare.data.network.xqt.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal data class UserLegacy(
    @SerialName(value = "blocked_by")
    val blockedBy: kotlin.Boolean = false,
    @SerialName(value = "blocking")
    val blocking: kotlin.Boolean? = false,
    @SerialName(value = "can_dm")
    val canDm: kotlin.Boolean = false,
    @SerialName(value = "created_at")
    val createdAt: kotlin.String? = null,
    @SerialName(value = "description")
    val description: kotlin.String? = null,
    @SerialName(value = "entities")
    val entities: Entities? = null,
    @SerialName(value = "favourites_count")
    val favouritesCount: kotlin.Int = 0,
    @SerialName(value = "followers_count")
    val followersCount: kotlin.Int = 0,
    @SerialName(value = "friends_count")
    val friendsCount: kotlin.Int = 0,
    @SerialName(value = "is_translator")
    val isTranslator: kotlin.Boolean = false,
    @SerialName(value = "listed_count")
    val listedCount: kotlin.Int = 0,
    @SerialName(value = "location")
    val location: kotlin.String? = null,
    @SerialName(value = "muting")
    val muting: kotlin.Boolean = false,
    @SerialName(value = "name")
    val name: kotlin.String? = null,
    @SerialName(value = "possibly_sensitive")
    val possiblySensitive: kotlin.Boolean = false,
    @SerialName(value = "profile_image_url_https")
    val profileImageUrlHttps: String? = null,
    @SerialName(value = "screen_name")
    val screenName: kotlin.String? = null,
    @SerialName(value = "statuses_count")
    val statusesCount: kotlin.Int = 0,
    @SerialName(value = "translator_type")
    val translatorType: kotlin.String? = null,
    @SerialName(value = "verified")
    val verified: kotlin.Boolean = false,
    @SerialName(value = "ext_is_blue_verified")
    val extIsBlueVerified: kotlin.Boolean? = null,
    @SerialName(value = "followed_by")
    val followedBy: kotlin.Boolean? = false,
    @SerialName(value = "following")
    val following: kotlin.Boolean? = false,
    @SerialName(value = "notifications")
    val notifications: kotlin.Boolean? = false,
    @SerialName(value = "profile_banner_url")
    val profileBannerUrl: String? = null,
    @SerialName(value = "protected")
    val `protected`: kotlin.Boolean? = false,
    @SerialName(value = "url")
    val url: kotlin.String? = null,
)

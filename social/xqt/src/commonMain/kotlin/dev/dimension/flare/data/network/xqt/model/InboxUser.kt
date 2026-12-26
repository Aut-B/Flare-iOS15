package dev.dimension.flare.data.network.xqt.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal class InboxUser(
    @SerialName(value = "id_str")
    val idStr: kotlin.String? = null,
    @SerialName(value = "name")
    val name: kotlin.String? = null,
    @SerialName(value = "screen_name")
    val screenName: kotlin.String? = null,
    @SerialName(value = "location")
    val location: kotlin.String? = null,
    @SerialName(value = "description")
    val description: kotlin.String? = null,
    @SerialName(value = "url")
    val url: kotlin.String? = null,
    @SerialName(value = "entities")
    val entities: Entities? = null,
    @SerialName(value = "protected")
    val `protected`: kotlin.Boolean? = null,
    @SerialName(value = "followers_count")
    val followersCount: kotlin.Int? = null,
    @SerialName(value = "friends_count")
    val friendsCount: kotlin.Int? = null,
    @SerialName(value = "listed_count")
    val listedCount: kotlin.Int? = null,
    @SerialName(value = "created_at")
    val createdAt: kotlin.String? = null,
    @SerialName(value = "favourites_count")
    val favouritesCount: kotlin.Int? = null,
    @SerialName(value = "verified")
    val verified: kotlin.Boolean? = null,
    @SerialName(value = "statuses_count")
    val statusesCount: kotlin.Int? = null,
    @SerialName(value = "is_translator")
    val isTranslator: kotlin.Boolean? = null,
    @SerialName(value = "is_blue_verified")
    val isBlueVerified: kotlin.Boolean? = null,
    @SerialName(value = "profile_image_url_https")
    val profileImageUrlHttps: kotlin.String? = null,
    @SerialName(value = "profile_banner_url")
    val profileBannerUrl: kotlin.String? = null,
    @SerialName(value = "translator_type")
    val translatorType: kotlin.String? = null,
)

package dev.dimension.flare.data.network.xqt.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
@SerialName("User")
internal data class User(
    @SerialName(value = "is_blue_verified")
    val isBlueVerified: kotlin.Boolean = false,
    @SerialName(value = "legacy")
    val legacy: UserLegacy = UserLegacy(),
    @SerialName(value = "rest_id")
    val restId: kotlin.String,
    @SerialName(value = "avatar")
    val avatar: Avatar? = null,
    @SerialName(value = "core")
    val core: Core? = null,
    @SerialName(value = "highlights_info")
    val highlightsInfo: UserHighlightsInfo? = null,
    @SerialName(value = "location")
    val location: UserLocation? = null,
    @SerialName(value = "privacy")
    val privacy: UserPrivacy? = null,
    @SerialName(value = "profile_bio")
    val profileBio: ProfileBio? = null,
    @SerialName(value = "relationship_perspectives")
    val relationshipPerspectives: UserRelationshipPerspectives? = null,
    @SerialName(value = "user_seed_tweet_count")
    val userSeedTweetCount: kotlin.Int? = null,
    @SerialName(value = "verification")
    val verification: UserVerification? = null,
) : UserUnion {
    @Serializable
    class Avatar(
        @SerialName(value = "image_url")
        val imageUrl: kotlin.String? = null,
    )

    @Serializable
    class Core(
        @SerialName(value = "created_at")
        val createdAt: kotlin.String? = null,
        @SerialName(value = "name")
        val name: kotlin.String? = null,
        @SerialName(value = "screen_name")
        val screenName: kotlin.String? = null,
    )
}

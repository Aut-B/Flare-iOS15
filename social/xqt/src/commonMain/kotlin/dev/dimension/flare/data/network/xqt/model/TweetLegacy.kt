package dev.dimension.flare.data.network.xqt.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal data class TweetLegacy(
    @SerialName(value = "bookmark_count")
    val bookmarkCount: kotlin.Int? = null,
    @SerialName(value = "bookmarked")
    val bookmarked: kotlin.Boolean? = null,
    @SerialName(value = "conversation_id_str")
    val conversationIdStr: kotlin.String? = null,
    @SerialName(value = "created_at")
    val createdAt: kotlin.String,
    @SerialName(value = "display_text_range")
    val displayTextRange: kotlin.collections.List<kotlin.Int>,
    @SerialName(value = "entities")
    val entities: Entities,
    @SerialName(value = "favorite_count")
    val favoriteCount: kotlin.Int,
    @SerialName(value = "favorited")
    val favorited: kotlin.Boolean,
    @SerialName(value = "full_text")
    val fullText: kotlin.String,
    @SerialName(value = "id_str")
    val idStr: kotlin.String,
    @SerialName(value = "is_quote_status")
    val isQuoteStatus: kotlin.Boolean,
    @SerialName(value = "lang")
    val lang: kotlin.String,
    @SerialName(value = "quote_count")
    val quoteCount: kotlin.Int,
    @SerialName(value = "reply_count")
    val replyCount: kotlin.Int,
    @SerialName(value = "retweet_count")
    val retweetCount: kotlin.Int,
    @SerialName(value = "retweeted")
    val retweeted: kotlin.Boolean,
    @SerialName(value = "user_id_str")
    val userIdStr: kotlin.String? = null,
    @SerialName(value = "possibly_sensitive")
    val possiblySensitive: kotlin.Boolean? = false,
    @SerialName(value = "retweeted_status_result")
    val retweetedStatusResult: ItemResult? = null,
    @SerialName(value = "retweeted_status_id_str")
    val retweetedStatusIdStr: kotlin.String? = null,
    val in_reply_to_screen_name: String? = null,
    val in_reply_to_status_id_str: String? = null,
    /**
     * only for dm message
     */
    @SerialName("user")
    val user: InboxUser? = null,
    @SerialName(value = "conversation_control")
    val conversationControl: kotlin.collections.Map<kotlin.String, kotlinx.serialization.json.JsonElement>? = null,
    @SerialName(value = "quoted_status_id_str")
    val quotedStatusIdStr: kotlin.String? = null,
)

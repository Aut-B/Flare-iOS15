package dev.dimension.flare.data.network.xqt.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

@Serializable
@SerialName("Tweet")
internal data class Tweet(
    @SerialName(value = "rest_id")
    val restId: kotlin.String,
    // X can change optional note fields independently of the rest of the post.
    @SerialName(value = "birdwatch_pivot")
    val birdwatchPivot: JsonElement? = null,
    @SerialName(value = "card")
    val card: TweetCard? = null,
    @SerialName(value = "core")
    val core: UserResultCore? = null,
    @SerialName(value = "article")
    val article: TwitterArticle? = null,
    @SerialName(value = "legacy")
    val legacy: TweetLegacy? = null,
    @SerialName(value = "note_tweet")
    val noteTweet: NoteTweet? = null,
    @SerialName(value = "quoted_status_result")
    val quotedStatusResult: ItemResult? = null,
    @SerialName(value = "source")
    val source: kotlin.String? = null,
    @SerialName(value = "grok_translated_post_with_availability")
    val grokTranslatedPostWithAvailability: GrokTranslatedPostWithAvailability? = null,
) : TweetUnion

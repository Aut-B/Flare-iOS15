package dev.dimension.flare.data.network.xqt.api

import de.jensklingenberg.ktorfit.Response
import de.jensklingenberg.ktorfit.http.*
import de.jensklingenberg.ktorfit.http.Body
import de.jensklingenberg.ktorfit.http.Field
import de.jensklingenberg.ktorfit.http.FormUrlEncoded
import de.jensklingenberg.ktorfit.http.Header
import de.jensklingenberg.ktorfit.http.POST
import de.jensklingenberg.ktorfit.http.Path
import de.jensklingenberg.ktorfit.http.Query
import dev.dimension.flare.data.network.xqt.model.AddToConversationRequest
import dev.dimension.flare.data.network.xqt.model.PostMediaMetadataCreateRequest
import dev.dimension.flare.data.network.xqt.model.UpdateAccountSettingsResponse

internal interface V11PostApi {
    @POST("2/timeline/feedback.json")
    suspend fun postTimelineFeedback(
        @Query("feedback_type") feedbackType: String,
        @Query("action_metadata") actionMetadata: String,
    ): Response<Unit>

    /**
     * POST 1.1/friendships/create.json
     *
     * post create friendships
     * Responses:
     *  - 200: Successful operation
     *
     * @param includeBlockedBy  (default to 1)
     * @param includeBlocking  (default to 1)
     * @param includeCanDm  (default to 1)
     * @param includeCanMediaTag  (default to 1)
     * @param includeExtHasNftAvatar  (default to 1)
     * @param includeExtIsBlueVerified  (default to 1)
     * @param includeExtProfileImageShape  (default to 1)
     * @param includeExtVerifiedType  (default to 1)
     * @param includeFollowedBy  (default to 1)
     * @param includeMuteEdge  (default to 1)
     * @param includeProfileInterstitialType  (default to 1)
     * @param includeWantRetweets  (default to 1)
     * @param skipStatus  (default to 1)
     * @param userId  (default to "44196397")
     * @return [Unit]
     */
    @FormUrlEncoded
    @POST("1.1/friendships/create.json")
    suspend fun postCreateFriendships(@Field("include_blocked_by") includeBlockedBy: kotlin.Int = 1, @Field("include_blocking") includeBlocking: kotlin.Int = 1, @Field("include_can_dm") includeCanDm: kotlin.Int = 1, @Field("include_can_media_tag") includeCanMediaTag: kotlin.Int = 1, @Field("include_ext_has_nft_avatar") includeExtHasNftAvatar: kotlin.Int = 1, @Field("include_ext_is_blue_verified") includeExtIsBlueVerified: kotlin.Int = 1, @Field("include_ext_profile_image_shape") includeExtProfileImageShape: kotlin.Int = 1, @Field("include_ext_verified_type") includeExtVerifiedType: kotlin.Int = 1, @Field("include_followed_by") includeFollowedBy: kotlin.Int = 1, @Field("include_mute_edge") includeMuteEdge: kotlin.Int = 1, @Field("include_profile_interstitial_type") includeProfileInterstitialType: kotlin.Int = 1, @Field("include_want_retweets") includeWantRetweets: kotlin.Int = 1, @Field("skip_status") skipStatus: kotlin.Int = 1, @Field("user_id") userId: kotlin.String = "44196397"): Response<Unit>

    /**
     * POST 1.1/friendships/destroy.json
     *
     * post destroy friendships
     * Responses:
     *  - 200: Successful operation
     *
     * @param includeBlockedBy  (default to 1)
     * @param includeBlocking  (default to 1)
     * @param includeCanDm  (default to 1)
     * @param includeCanMediaTag  (default to 1)
     * @param includeExtHasNftAvatar  (default to 1)
     * @param includeExtIsBlueVerified  (default to 1)
     * @param includeExtProfileImageShape  (default to 1)
     * @param includeExtVerifiedType  (default to 1)
     * @param includeFollowedBy  (default to 1)
     * @param includeMuteEdge  (default to 1)
     * @param includeProfileInterstitialType  (default to 1)
     * @param includeWantRetweets  (default to 1)
     * @param skipStatus  (default to 1)
     * @param userId  (default to "44196397")
     * @return [Unit]
     */
    @FormUrlEncoded
    @POST("1.1/friendships/destroy.json")
    suspend fun postDestroyFriendships(@Field("include_blocked_by") includeBlockedBy: kotlin.Int = 1, @Field("include_blocking") includeBlocking: kotlin.Int = 1, @Field("include_can_dm") includeCanDm: kotlin.Int = 1, @Field("include_can_media_tag") includeCanMediaTag: kotlin.Int = 1, @Field("include_ext_has_nft_avatar") includeExtHasNftAvatar: kotlin.Int = 1, @Field("include_ext_is_blue_verified") includeExtIsBlueVerified: kotlin.Int = 1, @Field("include_ext_profile_image_shape") includeExtProfileImageShape: kotlin.Int = 1, @Field("include_ext_verified_type") includeExtVerifiedType: kotlin.Int = 1, @Field("include_followed_by") includeFollowedBy: kotlin.Int = 1, @Field("include_mute_edge") includeMuteEdge: kotlin.Int = 1, @Field("include_profile_interstitial_type") includeProfileInterstitialType: kotlin.Int = 1, @Field("include_want_retweets") includeWantRetweets: kotlin.Int = 1, @Field("skip_status") skipStatus: kotlin.Int = 1, @Field("user_id") userId: kotlin.String = "44196397"): Response<Unit>

    @FormUrlEncoded
    @POST("1.1/mutes/users/create.json")
    suspend fun postMutesUsersCreate(
        @Field("user_id") userId: kotlin.String = "44196397",
    ): Response<Unit>

    @FormUrlEncoded
    @POST("1.1/account/settings.json")
    public suspend fun postUpdateAccountSettings(
        @Field("include_alt_text_compose") includeAltTextCompose: kotlin.Boolean = true,
        @Field("include_mention_filter") includeMentionFilter: kotlin.Boolean = true,
        @Field("include_nsfw_admin_flag") includeNsfwAdminFlag: kotlin.Boolean = true,
        @Field("include_nsfw_user_flag") includeNsfwUserFlag: kotlin.Boolean = true,
        @Field("include_ranked_timeline") includeRankedTimeline: kotlin.Boolean = true,
        @Field("allow_dms_from") allowDmsFrom: kotlin.String? = null,
        @Field("dm_quality_filter") dmQualityFilter: kotlin.String? = null,
        @Field("dm_receipt_setting") dmReceiptSetting: kotlin.String? = null,
        @Field("protected") isProtected: kotlin.Boolean? = null,
    ): Response<UpdateAccountSettingsResponse>

    @FormUrlEncoded
    @POST("1.1/account/update_profile.json")
    public suspend fun postUpdateProfile(
        @Field("name") name: kotlin.String? = null,
        @Field("description") description: kotlin.String? = null,
        @Field("location") location: kotlin.String? = null,
        @Field("url") url: kotlin.String? = null,
        @Field("skip_status") skipStatus: kotlin.Boolean = true,
    ): Response<Unit>

    @FormUrlEncoded
    @POST("1.1/account/update_profile_image.json")
    public suspend fun postUpdateProfileImage(
        @Field("image") image: kotlin.String,
    ): Response<Unit>

    @FormUrlEncoded
    @POST("1.1/account/update_profile_banner.json")
    public suspend fun postUpdateProfileBanner(
        @Field("banner") banner: kotlin.String,
    ): Response<Unit>

    @POST("1.1/account/remove_profile_banner.json")
    public suspend fun postRemoveProfileBanner(): Response<Unit>

    @FormUrlEncoded
    @POST("1.1/blocks/destroy.json")
    suspend fun postBlocksDestroy(
        @Field("user_id") userId: kotlin.String = "44196397",
    ): Response<Unit>

    @FormUrlEncoded
    @POST("1.1/dm/conversation/{conversation_id}/delete.json")
    public suspend fun postDMConversationDelete(
        @Path("conversation_id") conversationId: kotlin.String,
        @Field("cards_platform") cardsPlatform: kotlin.String = "Web-12",
        @Field("dm_secret_conversations_enabled") dmSecretConversationsEnabled: kotlin.Boolean = false,
        @Field("dm_users") dmUsers: kotlin.Boolean = false,
        @Field("include_cards") includeCards: kotlin.Int = 1,
        @Field("include_conversation_info") includeConversationInfo: kotlin.Boolean = true,
        @Field("include_ext_alt_text") includeExtAltText: kotlin.Boolean = true,
        @Field("include_ext_limited_action_results") includeExtLimitedActionResults: kotlin.Boolean = true,
        @Field("include_ext_media_color") includeExtMediaColor: kotlin.Boolean = true,
        @Field("include_ext_views") includeExtViews: kotlin.Boolean = true,
        @Field("include_groups") includeGroups: kotlin.Boolean = true,
        @Field("include_inbox_timelines") includeInboxTimelines: kotlin.Boolean = true,
        @Field("include_quote_count") includeQuoteCount: kotlin.Boolean = true,
        @Field("include_reply_count") includeReplyCount: kotlin.Int = 1,
        @Field("krs_registration_enabled") krsRegistrationEnabled: kotlin.Boolean = true,
        @Field("supports_edit") supportsEdit: kotlin.Boolean = true,
        @Field("supports_reactions") supportsReactions: kotlin.Boolean = true,
        @Field("tweet_mode") tweetMode: kotlin.String = "extended",
    ): Response<Unit>

    @FormUrlEncoded
    @POST("1.1/dm/conversation/{conversation_id}/mark_read.json")
    public suspend fun postDMConversationMarkRead(
        @Path("conversation_id") conversationId: kotlin.String,
        @Field("conversationId") conversationId2: kotlin.String,
        @Field("last_read_event_id") lastReadEventId: kotlin.String,
    ): Response<Unit>

    @POST("1.1/media/metadata/create.json")
    suspend fun postMediaMetadataCreate(
        @Header("Content-Type") contentType: kotlin.String = "application/json",
        @Body body: PostMediaMetadataCreateRequest,
    ): Response<Unit>

    @FormUrlEncoded
    @POST("1.1/mutes/users/destroy.json")
    suspend fun postMutesUsersDestroy(
        @Field("user_id") userId: kotlin.String = "44196397",
    ): Response<Unit>

    @FormUrlEncoded
    @POST("1.1/blocks/create.json")
    suspend fun postBlocksCreate(
        @Field("user_id") userId: kotlin.String = "44196397",
    ): Response<Unit>

    @POST("1.1/dm/welcome_messages/add_to_conversation.json")
    suspend fun postDMWelcomeMessagesAddToConversation(
        @Header("Content-Type") contentType: String = "application/json",
        @Query("cards_platform") cardsPlatform: kotlin.String = "Web-12",
        @Query("request_id") requestId: kotlin.String,
        @Body body: AddToConversationRequest,
    ): Response<Unit>
}

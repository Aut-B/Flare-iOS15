package dev.dimension.flare.data.network.xqt.api

import de.jensklingenberg.ktorfit.Response
import de.jensklingenberg.ktorfit.http.Body
import de.jensklingenberg.ktorfit.http.Header
import de.jensklingenberg.ktorfit.http.POST
import de.jensklingenberg.ktorfit.http.Path
import de.jensklingenberg.ktorfit.http.Query
import dev.dimension.flare.data.network.xqt.XQTMutationQueryIds
import dev.dimension.flare.data.network.xqt.model.CreateBookmark200Response
import dev.dimension.flare.data.network.xqt.model.CreateBookmarkRequest
import dev.dimension.flare.data.network.xqt.model.DeleteBookmark200Response
import dev.dimension.flare.data.network.xqt.model.DeleteBookmarkRequest
import dev.dimension.flare.data.network.xqt.model.PostCreateRetweet200Response
import dev.dimension.flare.data.network.xqt.model.PostCreateRetweetRequest
import dev.dimension.flare.data.network.xqt.model.PostCreateTweet200Response
import dev.dimension.flare.data.network.xqt.model.PostCreateTweetRequest
import dev.dimension.flare.data.network.xqt.model.PostDeleteRetweet200Response
import dev.dimension.flare.data.network.xqt.model.PostDeleteRetweetRequest
import dev.dimension.flare.data.network.xqt.model.PostDeleteTweet200Response
import dev.dimension.flare.data.network.xqt.model.PostDeleteTweetRequest
import dev.dimension.flare.data.network.xqt.model.PostFavoriteTweet200Response
import dev.dimension.flare.data.network.xqt.model.PostFavoriteTweetRequest
import dev.dimension.flare.data.network.xqt.model.PostUnfavoriteTweet200Response
import dev.dimension.flare.data.network.xqt.model.PostUnfavoriteTweetRequest
import kotlinx.serialization.json.JsonObject

internal interface PostApi {
    /**
     * POST graphql/{pathQueryId}/CreateBookmark
     *
     * create Bookmark
     * Responses:
     *  - 200: Successful operation
     *
     * @param pathQueryId  (default to "aoDbu3RHznuiSkQ9aNM67Q")
     * @param postCreateBookmarkRequest body
     * @return [CreateBookmarkResponse]
     */
    @POST("graphql/{pathQueryId}/CreateBookmark")
    suspend fun postCreateBookmark(@Header("Content-Type") contentType: kotlin.String = "application/json", @Path("pathQueryId") pathQueryId: kotlin.String = "aoDbu3RHznuiSkQ9aNM67Q", @Body postCreateBookmarkRequest: CreateBookmarkRequest): Response<CreateBookmark200Response>

    /**
     * POST graphql/{pathQueryId}/CreateRetweet
     *
     * create Retweet
     * Responses:
     *  - 200: Successful operation
     *
     * @param pathQueryId  (default to "mbRO74GrOvSfRcJnlMapnQ")
     * @param postCreateRetweetRequest body
     * @return [CreateRetweetResponse]
     */
    @POST("graphql/{pathQueryId}/CreateRetweet")
    suspend fun postCreateRetweet(@Header("Content-Type") contentType: kotlin.String = "application/json", @Path("pathQueryId") pathQueryId: kotlin.String = XQTMutationQueryIds.CREATE_RETWEET, @Body postCreateRetweetRequest: PostCreateRetweetRequest): Response<PostCreateRetweet200Response>

    /**
     * POST graphql/{pathQueryId}/CreateTweet
     *
     * create Tweet
     * Responses:
     *  - 200: Successful operation
     *
     * @param pathQueryId  (default to "5CdvsV_zjv4L64XFifAglw")
     * @param postCreateTweetRequest body
     * @return [CreateTweetResponse]
     */
    @POST("graphql/{pathQueryId}/CreateTweet")
    suspend fun postCreateTweet(@Header("Content-Type") contentType: kotlin.String = "application/json", @Path("pathQueryId") pathQueryId: kotlin.String = XQTMutationQueryIds.CREATE_TWEET, @Body postCreateTweetRequest: PostCreateTweetRequest): Response<PostCreateTweet200Response>

    /**
     * POST graphql/{pathQueryId}/DeleteBookmark
     *
     * delete Bookmark
     * Responses:
     *  - 200: Successful operation
     *
     * @param pathQueryId  (default to "Wlmlj2-xzyS1GN3a6cj-mQ")
     * @param postDeleteBookmarkRequest body
     * @return [DeleteBookmarkResponse]
     */
    @POST("graphql/{pathQueryId}/DeleteBookmark")
    suspend fun postDeleteBookmark(@Header("Content-Type") contentType: kotlin.String = "application/json", @Path("pathQueryId") pathQueryId: kotlin.String = "Wlmlj2-xzyS1GN3a6cj-mQ", @Body postDeleteBookmarkRequest: DeleteBookmarkRequest): Response<DeleteBookmark200Response>

    /**
     * POST graphql/{pathQueryId}/DeleteRetweet
     *
     * delete Retweet
     * Responses:
     *  - 200: Successful operation
     *
     * @param pathQueryId  (default to "ZyZigVsNiFO6v1dEks1eWg")
     * @param postDeleteRetweetRequest body
     * @return [DeleteRetweetResponse]
     */
    @POST("graphql/{pathQueryId}/DeleteRetweet")
    suspend fun postDeleteRetweet(@Header("Content-Type") contentType: kotlin.String = "application/json", @Path("pathQueryId") pathQueryId: kotlin.String = XQTMutationQueryIds.DELETE_RETWEET, @Body postDeleteRetweetRequest: PostDeleteRetweetRequest): Response<PostDeleteRetweet200Response>

    /**
     * POST graphql/{pathQueryId}/DeleteTweet
     *
     * delete Retweet
     * Responses:
     *  - 200: Successful operation
     *
     * @param pathQueryId  (default to "VaenaVgh5q5ih7kvyVjgtg")
     * @param postDeleteTweetRequest body
     * @return [DeleteTweetResponse]
     */
    @POST("graphql/{pathQueryId}/DeleteTweet")
    suspend fun postDeleteTweet(@Header("Content-Type") contentType: kotlin.String = "application/json", @Path("pathQueryId") pathQueryId: kotlin.String = "VaenaVgh5q5ih7kvyVjgtg", @Body postDeleteTweetRequest: PostDeleteTweetRequest): Response<PostDeleteTweet200Response>

    /**
     * POST graphql/{pathQueryId}/FavoriteTweet
     *
     * favorite Tweet
     * Responses:
     *  - 200: Successful operation
     *
     * @param pathQueryId  (default to "lI07N6Otwv1PhnEgXILM7A")
     * @param postFavoriteTweetRequest body
     * @return [FavoriteTweetResponse]
     */
    @POST("graphql/{pathQueryId}/FavoriteTweet")
    suspend fun postFavoriteTweet(@Header("Content-Type") contentType: kotlin.String = "application/json", @Path("pathQueryId") pathQueryId: kotlin.String = "lI07N6Otwv1PhnEgXILM7A", @Body postFavoriteTweetRequest: PostFavoriteTweetRequest): Response<PostFavoriteTweet200Response>

    /**
     * POST graphql/{pathQueryId}/UnfavoriteTweet
     *
     * unfavorite Tweet
     * Responses:
     *  - 200: Successful operation
     *
     * @param pathQueryId  (default to "ZYKSe-w7KEslx3JhSIk5LA")
     * @param postUnfavoriteTweetRequest body
     * @return [UnfavoriteTweetResponse]
     */
    @POST("graphql/{pathQueryId}/UnfavoriteTweet")
    suspend fun postUnfavoriteTweet(@Header("Content-Type") contentType: kotlin.String = "application/json", @Path("pathQueryId") pathQueryId: kotlin.String = "ZYKSe-w7KEslx3JhSIk5LA", @Body postUnfavoriteTweetRequest: PostUnfavoriteTweetRequest): Response<PostUnfavoriteTweet200Response>

    @POST("graphql/{pathQueryId}/DMMessageDeleteMutation")
    public suspend fun postDMMessageDeleteMutation(
        @Path("pathQueryId") pathQueryId: kotlin.String = "BJ6DtxA2llfjnRoRjaiIiw",
        @Query("queryId") queryId: kotlin.String = "BJ6DtxA2llfjnRoRjaiIiw",
        @Query("messageId") messageId: kotlin.String,
        @Query("requestId") requestId: kotlin.String,
    ): Response<JsonObject>
}

internal suspend fun PostApi.publishTweet(request: PostCreateTweetRequest) {
    val response = postCreateTweet(postCreateTweetRequest = request)
    check(response.isSuccessful) { "X could not publish the post (HTTP ${response.code})." }
    val body = response.body()
    val result = body?.data?.createTweet?.tweetResults?.result
    // Retrying a response that already contains a created ID could duplicate the post.
    check(!(result?.restId ?: result?.tweet?.restId).isNullOrBlank()) {
        body?.errors?.firstOrNull()?.message ?: "X did not confirm that the post was published."
    }
}

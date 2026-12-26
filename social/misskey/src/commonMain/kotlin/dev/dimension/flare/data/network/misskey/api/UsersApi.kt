package dev.dimension.flare.data.network.misskey.api

import de.jensklingenberg.ktorfit.http.Body
import de.jensklingenberg.ktorfit.http.POST
import dev.dimension.flare.data.network.misskey.api.model.Clip
import dev.dimension.flare.data.network.misskey.api.model.Following
import dev.dimension.flare.data.network.misskey.api.model.GalleryPost
import dev.dimension.flare.data.network.misskey.api.model.Note
import dev.dimension.flare.data.network.misskey.api.model.NoteReaction
import dev.dimension.flare.data.network.misskey.api.model.Page
import dev.dimension.flare.data.network.misskey.api.model.PinnedUsersRequest
import dev.dimension.flare.data.network.misskey.api.model.User
import dev.dimension.flare.data.network.misskey.api.model.UserDetailed
import dev.dimension.flare.data.network.misskey.api.model.UsersClipsRequest
import dev.dimension.flare.data.network.misskey.api.model.UsersFollowersRequest
import dev.dimension.flare.data.network.misskey.api.model.UsersNotesRequest
import dev.dimension.flare.data.network.misskey.api.model.UsersReactionsRequest
import dev.dimension.flare.data.network.misskey.api.model.UsersReportAbuseRequest
import dev.dimension.flare.data.network.misskey.api.model.UsersSearchRequest
import dev.dimension.flare.data.network.misskey.api.model.UsersShowRequest

internal interface UsersApi {
    /**
     * pinned-users
     * No description provided.  **Credential required**: *No*
     * Responses:
     *  - 200: OK (with results)
     *  - 400: Client error
     *  - 401: Authentication error
     *  - 403: Forbidden error
     *  - 418: I'm Ai
     *  - 500: Internal server error
     *
     * @param body * @return [kotlin.collections.List<UserDetailed>]
     */
    @POST("pinned-users")
    suspend fun pinnedUsers(
        @Body body: PinnedUsersRequest,
    ): kotlin.collections.List<UserDetailed>

    /**
     * users/clips
     * Show all clips this user owns.  **Credential required**: *No*
     * Responses:
     *  - 200: OK (with results)
     *  - 400: Client error
     *  - 401: Authentication error
     *  - 403: Forbidden error
     *  - 418: I'm Ai
     *  - 500: Internal server error
     *
     * @param usersClipsRequest * @return [kotlin.collections.List<Clip>]
     */
    @POST("users/clips")
    suspend fun usersClips(
        @Body usersClipsRequest: UsersClipsRequest,
    ): kotlin.collections.List<Clip>

    /**
     * users/followers
     * Show everyone that follows this user.  **Credential required**: *No*
     * Responses:
     *  - 200: OK (with results)
     *  - 400: Client error
     *  - 401: Authentication error
     *  - 403: Forbidden error
     *  - 418: I'm Ai
     *  - 500: Internal server error
     *
     * @param usersFollowersRequest * @return [kotlin.collections.List<Following>]
     */
    @POST("users/followers")
    suspend fun usersFollowers(
        @Body usersFollowersRequest: UsersFollowersRequest,
    ): kotlin.collections.List<Following>

    /**
     * users/following
     * Show everyone that this user is following.  **Credential required**: *No*
     * Responses:
     *  - 200: OK (with results)
     *  - 400: Client error
     *  - 401: Authentication error
     *  - 403: Forbidden error
     *  - 418: I'm Ai
     *  - 500: Internal server error
     *
     * @param usersFollowersRequest * @return [kotlin.collections.List<Following>]
     */
    @POST("users/following")
    suspend fun usersFollowing(
        @Body usersFollowersRequest: UsersFollowersRequest,
    ): kotlin.collections.List<Following>

    /**
     * users/gallery/posts
     * Show all gallery posts by the given user.  **Credential required**: *No*
     * Responses:
     *  - 200: OK (with results)
     *  - 400: Client error
     *  - 401: Authentication error
     *  - 403: Forbidden error
     *  - 418: I'm Ai
     *  - 500: Internal server error
     *
     * @param usersClipsRequest * @return [kotlin.collections.List<GalleryPost>]
     */
    @POST("users/gallery/posts")
    suspend fun usersGalleryPosts(
        @Body usersClipsRequest: UsersClipsRequest,
    ): kotlin.collections.List<GalleryPost>

    /**
     * users/notes
     * Show all notes that this user created.  **Credential required**: *No*
     * Responses:
     *  - 200: OK (with results)
     *  - 400: Client error
     *  - 401: Authentication error
     *  - 403: Forbidden error
     *  - 418: I'm Ai
     *  - 500: Internal server error
     *
     * @param usersNotesRequest * @return [kotlin.collections.List<Note>]
     */
    @POST("users/notes")
    suspend fun usersNotes(
        @Body usersNotesRequest: UsersNotesRequest,
    ): kotlin.collections.List<Note>

    /**
     * users/pages
     * Show all pages this user created.  **Credential required**: *No*
     * Responses:
     *  - 200: OK (with results)
     *  - 400: Client error
     *  - 401: Authentication error
     *  - 403: Forbidden error
     *  - 418: I'm Ai
     *  - 500: Internal server error
     *
     * @param usersClipsRequest * @return [kotlin.collections.List<Page>]
     */
    @POST("users/pages")
    suspend fun usersPages(
        @Body usersClipsRequest: UsersClipsRequest,
    ): kotlin.collections.List<Page>

    /**
     * users/reactions
     * Show all reactions this user made.  **Credential required**: *No*
     * Responses:
     *  - 200: OK (with results)
     *  - 400: Client error
     *  - 401: Authentication error
     *  - 403: Forbidden error
     *  - 418: I'm Ai
     *  - 500: Internal server error
     *
     * @param usersReactionsRequest * @return [kotlin.collections.List<NoteReaction>]
     */
    @POST("users/reactions")
    suspend fun usersReactions(
        @Body usersReactionsRequest: UsersReactionsRequest,
    ): kotlin.collections.List<NoteReaction>

    /**
     * users/report-abuse
     * File a report.  **Credential required**: *Yes*
     * Responses:
     *  - 204: OK (without any results)
     *  - 400: Client error
     *  - 401: Authentication error
     *  - 403: Forbidden error
     *  - 418: I'm Ai
     *  - 500: Internal server error
     *
     * @param usersReportAbuseRequest * @return [Unit]
     */
    @POST("users/report-abuse")
    suspend fun usersReportAbuse(
        @Body usersReportAbuseRequest: UsersReportAbuseRequest,
    ): Unit

    /**
     * users/search
     * Search for users.  **Credential required**: *No*
     * Responses:
     *  - 200: OK (with results)
     *  - 400: Client error
     *  - 401: Authentication error
     *  - 403: Forbidden error
     *  - 418: I'm Ai
     *  - 500: Internal server error
     *
     * @param usersSearchRequest * @return [kotlin.collections.List<User>]
     */
    @POST("users/search")
    suspend fun usersSearch(
        @Body usersSearchRequest: UsersSearchRequest,
    ): kotlin.collections.List<User>

    /**
     * users/show
     * Show the properties of a user.  **Credential required**: *No*
     * Responses:
     *  - 200: OK (with results)
     *  - 400: Client error
     *  - 401: Authentication error
     *  - 403: Forbidden error
     *  - 418: I'm Ai
     *  - 500: Internal server error
     *
     * @param usersShowRequest * @return [UsersShow200Response]
     */
    @POST("users/show")
    suspend fun usersShow(
        @Body usersShowRequest: UsersShowRequest,
    ): User
}

package dev.dimension.flare.data.network.misskey.api

import de.jensklingenberg.ktorfit.http.Body
import de.jensklingenberg.ktorfit.http.POST
import dev.dimension.flare.data.network.misskey.api.model.AdminAccountsDeleteRequest
import dev.dimension.flare.data.network.misskey.api.model.AdminAdListRequest
import dev.dimension.flare.data.network.misskey.api.model.ClipsNotesRequest
import dev.dimension.flare.data.network.misskey.api.model.INotificationsRequest
import dev.dimension.flare.data.network.misskey.api.model.MisskeyMeProfile
import dev.dimension.flare.data.network.misskey.api.model.MuteCreateRequest
import dev.dimension.flare.data.network.misskey.api.model.Note
import dev.dimension.flare.data.network.misskey.api.model.NoteFavorite
import dev.dimension.flare.data.network.misskey.api.model.Notification
import dev.dimension.flare.data.network.misskey.api.model.UserDetailedNotMe
import kotlinx.serialization.json.JsonObject

internal interface AccountApi {
    /**
     * blocking/create
     * No description provided.  **Credential required**: *Yes* / **Permission**: *write:blocks*
     * Responses:
     *  - 200: OK (with results)
     *  - 400: Client error
     *  - 401: Authentication error
     *  - 403: Forbidden error
     *  - 418: I'm Ai
     *  - 429: To many requests
     *  - 500: Internal server error
     *
     * @param adminAccountsDeleteRequest * @return [UserDetailedNotMe]
     */
    @POST("blocking/create")
    suspend fun blockingCreate(
        @Body adminAccountsDeleteRequest: AdminAccountsDeleteRequest,
    ): UserDetailedNotMe

    /**
     * blocking/delete
     * No description provided.  **Credential required**: *Yes* / **Permission**: *write:blocks*
     * Responses:
     *  - 200: OK (with results)
     *  - 400: Client error
     *  - 401: Authentication error
     *  - 403: Forbidden error
     *  - 418: I'm Ai
     *  - 429: To many requests
     *  - 500: Internal server error
     *
     * @param adminAccountsDeleteRequest * @return [UserDetailedNotMe]
     */
    @POST("blocking/delete")
    suspend fun blockingDelete(
        @Body adminAccountsDeleteRequest: AdminAccountsDeleteRequest,
    ): UserDetailedNotMe

    /**
     * clips/notes
     * No description provided.  **Credential required**: *No* / **Permission**: *read:account*
     * Responses:
     *  - 200: OK (with results)
     *  - 400: Client error
     *  - 401: Authentication error
     *  - 403: Forbidden error
     *  - 418: I'm Ai
     *  - 500: Internal server error
     *
     * @param clipsNotesRequest * @return [kotlin.collections.List<Note>]
     */
    @POST("clips/notes")
    suspend fun clipsNotes(
        @Body clipsNotesRequest: ClipsNotesRequest,
    ): kotlin.collections.List<Note>

    @POST("i")
    suspend fun iMe(
        @Body body: JsonObject,
    ): MisskeyMeProfile

    /**
     * i/favorites
     * No description provided.  **Credential required**: *Yes* / **Permission**: *read:favorites*
     * Responses:
     *  - 200: OK (with results)
     *  - 400: Client error
     *  - 401: Authentication error
     *  - 403: Forbidden error
     *  - 418: I'm Ai
     *  - 500: Internal server error
     *
     * @param adminAdListRequest * @return [kotlin.collections.List<NoteFavorite>]
     */
    @POST("i/favorites")
    suspend fun iFavorites(
        @Body adminAdListRequest: AdminAdListRequest,
    ): kotlin.collections.List<NoteFavorite>

    /**
     * i/notifications
     * No description provided.  **Credential required**: *Yes* / **Permission**: *read:notifications*
     * Responses:
     *  - 200: OK (with results)
     *  - 400: Client error
     *  - 401: Authentication error
     *  - 403: Forbidden error
     *  - 418: I'm Ai
     *  - 429: To many requests
     *  - 500: Internal server error
     *
     * @param inotificationsRequest * @return [kotlin.collections.List<Notification>]
     */
    @POST("i/notifications")
    suspend fun iNotifications(
        @Body inotificationsRequest: INotificationsRequest,
    ): kotlin.collections.List<Notification>

    @POST("i/update")
    suspend fun iUpdateRaw(
        @Body body: JsonObject,
    ): MisskeyMeProfile

    /**
     * mute/create
     * No description provided.  **Credential required**: *Yes* / **Permission**: *write:mutes*
     * Responses:
     *  - 204: OK (without any results)
     *  - 400: Client error
     *  - 401: Authentication error
     *  - 403: Forbidden error
     *  - 418: I'm Ai
     *  - 429: To many requests
     *  - 500: Internal server error
     *
     * @param muteCreateRequest * @return [Unit]
     */
    @POST("mute/create")
    suspend fun muteCreate(
        @Body muteCreateRequest: MuteCreateRequest,
    ): Unit

    /**
     * mute/delete
     * No description provided.  **Credential required**: *Yes* / **Permission**: *write:mutes*
     * Responses:
     *  - 204: OK (without any results)
     *  - 400: Client error
     *  - 401: Authentication error
     *  - 403: Forbidden error
     *  - 418: I'm Ai
     *  - 500: Internal server error
     *
     * @param adminAccountsDeleteRequest * @return [Unit]
     */
    @POST("mute/delete")
    suspend fun muteDelete(
        @Body adminAccountsDeleteRequest: AdminAccountsDeleteRequest,
    ): Unit
}

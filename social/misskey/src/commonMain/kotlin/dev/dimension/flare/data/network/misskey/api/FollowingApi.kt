package dev.dimension.flare.data.network.misskey.api

import de.jensklingenberg.ktorfit.http.Body
import de.jensklingenberg.ktorfit.http.POST
import dev.dimension.flare.data.network.misskey.api.model.AdminAccountsDeleteRequest
import dev.dimension.flare.data.network.misskey.api.model.UserLite

internal interface FollowingApi {
    /**
     * following/create
     * No description provided.  **Credential required**: *Yes* / **Permission**: *write:following*
     * Responses:
     *  - 200: OK (with results)
     *  - 400: Client error
     *  - 401: Authentication error
     *  - 403: Forbidden error
     *  - 418: I'm Ai
     *  - 429: To many requests
     *  - 500: Internal server error
     *
     * @param adminAccountsDeleteRequest * @return [UserLite]
     */
    @POST("following/create")
    suspend fun followingCreate(
        @Body adminAccountsDeleteRequest: AdminAccountsDeleteRequest,
    ): UserLite

    /**
     * following/delete
     * No description provided.  **Credential required**: *Yes* / **Permission**: *write:following*
     * Responses:
     *  - 200: OK (with results)
     *  - 400: Client error
     *  - 401: Authentication error
     *  - 403: Forbidden error
     *  - 418: I'm Ai
     *  - 429: To many requests
     *  - 500: Internal server error
     *
     * @param adminAccountsDeleteRequest * @return [UserLite]
     */
    @POST("following/delete")
    suspend fun followingDelete(
        @Body adminAccountsDeleteRequest: AdminAccountsDeleteRequest,
    ): UserLite

    /**
     * following/requests/accept
     * No description provided.  **Credential required**: *Yes* / **Permission**: *write:following*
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
    @POST("following/requests/accept")
    suspend fun followingRequestsAccept(
        @Body adminAccountsDeleteRequest: AdminAccountsDeleteRequest,
    ): Unit

    /**
     * following/requests/reject
     * No description provided.  **Credential required**: *Yes* / **Permission**: *write:following*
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
    @POST("following/requests/reject")
    suspend fun followingRequestsReject(
        @Body adminAccountsDeleteRequest: AdminAccountsDeleteRequest,
    ): Unit
}

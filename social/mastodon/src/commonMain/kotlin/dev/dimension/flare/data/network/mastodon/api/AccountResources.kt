package dev.dimension.flare.data.network.mastodon.api

import de.jensklingenberg.ktorfit.http.Body
import de.jensklingenberg.ktorfit.http.DELETE
import de.jensklingenberg.ktorfit.http.GET
import de.jensklingenberg.ktorfit.http.Multipart
import de.jensklingenberg.ktorfit.http.PATCH
import de.jensklingenberg.ktorfit.http.Path
import de.jensklingenberg.ktorfit.http.Query
import dev.dimension.flare.data.network.mastodon.api.model.Account
import dev.dimension.flare.data.network.mastodon.api.model.MastodonList
import dev.dimension.flare.data.network.mastodon.api.model.MastodonPaging
import io.ktor.client.request.forms.MultiPartFormDataContent

internal interface AccountResources {
    @GET("api/v1/accounts/verify_credentials")
    suspend fun verifyCredentials(): Account

    @Multipart
    @PATCH("api/v1/accounts/update_credentials")
    suspend fun updateCredentials(
        @Body body: MultiPartFormDataContent,
    ): Account

    @DELETE("api/v1/profile/avatar")
    suspend fun deleteAvatar(): Account

    @DELETE("api/v1/profile/header")
    suspend fun deleteHeader(): Account

    @GET("api/v1/accounts/{id}/followers")
    suspend fun followers(
        @Path(value = "id") id: String,
        @Query("max_id") max_id: String? = null,
        @Query("since_id") since_id: String? = null,
        @Query("limit") limit: Int? = null,
    ): MastodonPaging<Account>

    @GET("api/v1/accounts/{id}/following")
    suspend fun following(
        @Path(value = "id") id: String,
        @Query("max_id") max_id: String? = null,
        @Query("since_id") since_id: String? = null,
        @Query("limit") limit: Int? = null,
    ): MastodonPaging<Account>

    @GET("api/v1/accounts/{id}/lists")
    suspend fun accountLists(
        @Path(value = "id") id: String,
    ): MastodonPaging<MastodonList>
}

package dev.dimension.flare.data.network.misskey.api

import de.jensklingenberg.ktorfit.http.GET
import dev.dimension.flare.data.network.misskey.api.model.HashtagsTrend200ResponseInner

internal interface HashtagsApi {
    /**
     * hashtags/trend
     * No description provided.  **Credential required**: *No*
     * Responses:
     *  - 200: OK (with results)
     *  - 400: Client error
     *  - 401: Authentication error
     *  - 403: Forbidden error
     *  - 418: I'm Ai
     *  - 500: Internal server error
     *
     * @param body * @return [kotlin.collections.List<HashtagsTrend200ResponseInner>]
     */
    @GET("hashtags/trend")
    suspend fun hashtagsTrend(): kotlin.collections.List<HashtagsTrend200ResponseInner>
}

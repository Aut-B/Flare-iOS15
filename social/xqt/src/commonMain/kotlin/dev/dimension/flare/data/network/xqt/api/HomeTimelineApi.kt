package dev.dimension.flare.data.network.xqt.api

import de.jensklingenberg.ktorfit.Response
import de.jensklingenberg.ktorfit.http.Body
import de.jensklingenberg.ktorfit.http.Header
import de.jensklingenberg.ktorfit.http.POST
import de.jensklingenberg.ktorfit.http.Path
import dev.dimension.flare.data.network.xqt.XQTTimelineQueryIds
import dev.dimension.flare.data.network.xqt.model.GetHomeLatestTimeline200Response
import dev.dimension.flare.data.network.xqt.model.HomeTimelineGraphqlRequest

internal interface HomeTimelineApi {
    @POST("graphql/{pathQueryId}/HomeTimeline")
    suspend fun postHomeTimeline(
        @Header("Content-Type")
        contentType: String = "application/json",
        @Path("pathQueryId")
        pathQueryId: String = XQTTimelineQueryIds.HOME_TIMELINE,
        @Body
        request: HomeTimelineGraphqlRequest,
    ): Response<GetHomeLatestTimeline200Response>

    @POST("graphql/{pathQueryId}/HomeLatestTimeline")
    suspend fun postHomeLatestTimeline(
        @Header("Content-Type")
        contentType: String = "application/json",
        @Path("pathQueryId")
        pathQueryId: String = XQTTimelineQueryIds.HOME_LATEST_TIMELINE,
        @Body
        request: HomeTimelineGraphqlRequest,
    ): Response<GetHomeLatestTimeline200Response>
}

package dev.dimension.flare.data.network.vvo.api

import de.jensklingenberg.ktorfit.http.Field
import de.jensklingenberg.ktorfit.http.FormUrlEncoded
import de.jensklingenberg.ktorfit.http.GET
import de.jensklingenberg.ktorfit.http.Header
import de.jensklingenberg.ktorfit.http.POST
import de.jensklingenberg.ktorfit.http.Path
import de.jensklingenberg.ktorfit.http.Query
import dev.dimension.flare.data.network.vvo.model.Comment
import dev.dimension.flare.data.network.vvo.model.Status
import dev.dimension.flare.data.network.vvo.model.StatusExtend
import dev.dimension.flare.data.network.vvo.model.VVOResponse
import dev.dimension.flare.model.vvoHost
import kotlinx.serialization.json.JsonElement

// m.weibo.cn 网页端 ajax 请求的标准头。此前转发只带 Cookie/Referer/X-Xsrf-Token，
// UA/X-Requested-With/MWeibo-Pwa 一个都不带（见 VVORepostRequestTest 旧断言），
// 与官方网页端形态不符——服务端可能据此把请求判成异常，表现是 200 +
// {"ok":0,"msg":"操作频繁"}。这里按公开的标准 ajax 形态补齐；这些是公开固定值、
// 非伪造字段。注意：本机无真机抓包、web_search 不可用，拿不到官方转发的真实报文，
// 是否真能消除「操作频繁」必须用户连转多次真机验证，不在此宣称已修好。
// _s 签名与 from 依赖真机抓包/逆向，未硬编。
internal const val VVO_MOBILE_UA =
    "Mozilla/5.0 (iPhone; CPU iPhone OS 15_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/15.0 Mobile/15E148 Safari/604.1"

internal interface StatusApi {
    @GET("statuses/extend")
    suspend fun getStatusExtend(
        @Query("id") id: String,
        @Header("X-Xsrf-Token") xsrfToken: String,
    ): VVOResponse<StatusExtend>

    @GET("detail/{id}")
    suspend fun getStatusDetail(
        @Path("id") id: String,
    ): String

    @POST("api/statuses/update")
    @FormUrlEncoded
    suspend fun updateStatus(
        @Field("content") content: String,
        @Field("st") st: String,
        @Header("X-Xsrf-Token") xsrfToken: String = st,
        @Field("visible") visible: String? = null,
        @Field("picId") picId: String? = null,
    ): VVOResponse<Status>

    @POST("api/statuses/repost")
    @FormUrlEncoded
    suspend fun repostStatus(
        @Field("id") id: String,
        @Field("content") content: String,
        @Field("st") st: String,
        @Header("X-Xsrf-Token") xsrfToken: String = st,
        @Field("visible") visible: String? = null,
        @Field("picId") picId: String? = null,
        @Field("mid") mid: String = id,
        // 对齐官方网页端 ajax 形态：这三个头此前完全不发，见 VVORepostRequestTest。
        // 均为 Ktorfit @Header 默认值，调用方（VVODataSource）无需改动。
        @Header("User-Agent") userAgent: String = VVO_MOBILE_UA,
        @Header("X-Requested-With") requestedWith: String = "XMLHttpRequest",
        @Header("MWeibo-Pwa") mweiboPwa: String = "1",
        @Header("Origin") origin: String = "https://$vvoHost",
        // 微博网页端把 XSRF-TOKEN=st 也放进 cookie（与 x-xsrf-token header 并存）。
        // Ktor 对同名 Cookie header 用 "; " 合并，不会覆盖全局 plugin 加的会话 cookie。
        @Header("Cookie") extraCookie: String? = null,
    ): VVOResponse<Status>

    @POST("api/comments/create")
    @FormUrlEncoded
    suspend fun commentStatus(
        @Field("id") id: String,
        @Field("content") content: String,
        @Field("st") st: String,
        @Header("X-Xsrf-Token") xsrfToken: String = st,
        @Field("picId") picId: String? = null,
        @Field("mid") mid: String = id,
    ): VVOResponse<Comment>

    @POST("api/comments/reply")
    @FormUrlEncoded
    suspend fun replyComment(
        @Field("id") id: String,
        @Field("cid") cid: String,
        @Field("content") content: String,
        @Field("st") st: String,
        @Header("X-Xsrf-Token") xsrfToken: String = st,
        @Field("picId") picId: String? = null,
        @Field("mid") mid: String = id,
        @Field("reply") reply: String = cid,
    ): VVOResponse<Comment>

    @POST("profile/delMyblog")
    @FormUrlEncoded
    suspend fun deleteStatus(
        @Field("mid") mid: String,
        @Field("st") st: String,
        @Header("X-Xsrf-Token") xsrfToken: String = st,
    ): VVOResponse<String>

    /** 置顶 / 取消置顶自己的微博。top=1 置顶，top=0 取消。 */
    @POST("profile/setTop")
    @FormUrlEncoded
    suspend fun setTopStatus(
        @Field("id") id: String,
        @Field("top") top: String,
        @Field("st") st: String,
        @Header("X-Xsrf-Token") xsrfToken: String = st,
    ): VVOResponse<String>

    @POST("comments/destroy")
    @FormUrlEncoded
    suspend fun deleteComment(
        @Field("cid") cid: String,
        @Field("st") st: String,
        @Header("X-Xsrf-Token") xsrfToken: String = st,
    ): VVOResponse<String>

    @POST("api/attitudes/create")
    @FormUrlEncoded
    suspend fun likeStatus(
        @Field("id") id: String,
        @Field("st") st: String,
        @Field("attitude") attitude: String = "heart",
        @Header("X-Xsrf-Token") xsrfToken: String = st,
    ): VVOResponse<String>

    @POST("api/attitudes/destroy")
    @FormUrlEncoded
    suspend fun unlikeStatus(
        @Field("id") id: String,
        @Field("st") st: String,
        @Field("attitude") attitude: String = "heart",
        @Header("X-Xsrf-Token") xsrfToken: String = st,
    ): VVOResponse<String>

    @POST("api/likes/update")
    @FormUrlEncoded
    suspend fun likesUpdate(
        @Field("id") id: String,
        @Field("st") st: String,
        @Field("type") type: String = "comment",
        @Header("X-Xsrf-Token") xsrfToken: String = st,
    ): VVOResponse<JsonElement>

    @POST("api/likes/destroy")
    @FormUrlEncoded
    suspend fun likesDestroy(
        @Field("id") id: String,
        @Field("st") st: String,
        @Field("type") type: String = "comment",
        @Header("X-Xsrf-Token") xsrfToken: String = st,
    ): VVOResponse<JsonElement>

    @POST("api/statuses/createfav")
    @FormUrlEncoded
    suspend fun favoriteStatus(
        @Field("id") id: String,
        @Field("st") st: String,
        @Header("X-Xsrf-Token") xsrfToken: String = st,
    ): VVOResponse<String>

    @POST("api/statuses/destroyfav")
    @FormUrlEncoded
    suspend fun unfavoriteStatus(
        @Field("id") id: String,
        @Field("st") st: String,
        @Header("X-Xsrf-Token") xsrfToken: String = st,
    ): VVOResponse<String>
}

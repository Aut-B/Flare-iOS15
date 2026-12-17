package dev.dimension.flare.data.network.vvo.api

import de.jensklingenberg.ktorfit.http.Field
import de.jensklingenberg.ktorfit.http.FormUrlEncoded
import de.jensklingenberg.ktorfit.http.GET
import de.jensklingenberg.ktorfit.http.Header
import de.jensklingenberg.ktorfit.http.POST
import de.jensklingenberg.ktorfit.http.Path
import de.jensklingenberg.ktorfit.http.Query
import de.jensklingenberg.ktorfit.http.Url
import dev.dimension.flare.data.network.vvo.VVO_WEB_BROWSER_UA
import dev.dimension.flare.data.network.vvo.model.Comment
import dev.dimension.flare.data.network.vvo.model.Status
import dev.dimension.flare.data.network.vvo.model.StatusExtend
import dev.dimension.flare.data.network.vvo.model.VVOResponse
import dev.dimension.flare.model.vvoHost
import kotlinx.serialization.json.JsonElement

/// m.weibo.cn 网页端 ajax 的标准头。真机诊断实锤：写操作只带 Cookie/Referer/
/// X-Xsrf-Token，缺 UA/X-Requested-With/MWeibo-Pwa/Origin；而官方版连续转发
/// 正常，说明请求形态不一致是「操作频繁」的重要嫌疑。这些是公开固定值/标准头，
/// 取自 m.weibo.cn 网页端惯例，不是编造的 _s/from 签名。是否真能消除「操作频繁」
/// 仍需用户连转多次真机验证，不在此宣称已修好。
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
        // m.weibo.cn 网页端 ajax 标准头，真机诊断实锤此前缺失；公开固定值，非签名伪造。
        @Header("User-Agent") userAgent: String = VVO_MOBILE_UA,
        @Header("X-Requested-With") requestedWith: String = "XMLHttpRequest",
        @Header("MWeibo-Pwa") mweiboPwa: String = "1",
        @Header("Origin") origin: String = "https://$vvoHost",
    ): VVOResponse<Status>

    /// 微博网页版转发（真修）：weibo.com/ajax/statuses/normal_repost。
    /// 实锤参考 leonfox28/tidemeld 的 WeiboAPI.repostStatus：网页版 body 只有
    /// id/comment/is_comment/comment_ori/is_repost/visible，不发 st/_s/from；
    /// 鉴权靠 cookie（SUB/SSOLogin）+ X-Xsrf-Token（取 cookie 里的 XSRF-TOKEN，不是 st）。
    /// 之前走 m.weibo.cn/api/statuses/repost + st 被判「操作频繁」，是移动端错路。
    @POST
    @FormUrlEncoded
    suspend fun repostStatusWeb(
        @Url url: String,
        @Field("id") id: String,
        @Field("comment") comment: String,
        @Field("is_comment") isComment: Int = 0,
        @Field("comment_ori") commentOri: Int = 0,
        @Field("is_repost") isRepost: Int = 0,
        @Field("visible") visible: String? = null,
        @Header("X-Xsrf-Token") xsrfToken: String,
        // XSRF 必须与 Cookie 同源：X-Xsrf-Token 是从哪一份 cookie 里取的 XSRF-TOKEN，
        // Cookie 头就发哪一份。之前这里不带 Cookie，靠 plugin 从凭据流里取——warm-up
        // 刚 Set-Cookie 轮换完 token 时凭据流还没推新值，header 是新 token、cookie 是旧的，
        // weibo.com 直接拒（「首条成功、后面全失败」的最大嫌疑）。
        @Header("Cookie") cookie: String,
        // weibo.com 网页版必须用桌面 UA：208 这里默认用的是 m 站移动 UA，
        // 和 normal_repost 的网页会话不匹配（反爬页/风控的直接诱因之一）。
        @Header("User-Agent") userAgent: String = VVO_WEB_BROWSER_UA,
        @Header("X-Requested-With") requestedWith: String = "XMLHttpRequest",
        @Header("MWeibo-Pwa") mweiboPwa: String = "1",
        @Header("Origin") origin: String = "https://weibo.com",
        @Header("Referer") referer: String = "https://weibo.com/",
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

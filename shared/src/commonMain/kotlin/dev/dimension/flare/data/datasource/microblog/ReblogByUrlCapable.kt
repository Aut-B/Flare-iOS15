package dev.dimension.flare.data.datasource.microblog

/**
 * 「用本账号所在实例、按帖子链接转发/取消转发」的能力（跨账号转发用）。
 * 不支持按链接转发的平台不实现此接口；调用方用 `as? ReblogByUrlCapable` 判断。
 */
public interface ReblogByUrlCapable {
    public suspend fun reblogByUrl(
        url: String,
        reblogged: Boolean,
    )
}

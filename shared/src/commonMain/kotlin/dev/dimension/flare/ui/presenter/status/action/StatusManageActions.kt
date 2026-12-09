package dev.dimension.flare.ui.presenter.status.action

import dev.dimension.flare.data.datasource.microblog.datasource.PostDataSource
import dev.dimension.flare.data.repository.AccountRepository
import dev.dimension.flare.data.repository.accountServiceFlow
import dev.dimension.flare.di.koinInject
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.common.CacheState
import dev.dimension.flare.data.datasource.microblog.datasource.UserDataSource
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiTimelineV2
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext

/**
 * 自己发的帖子右上角「更多」菜单背后的操作：置顶 / 改可见范围。
 * 删除走 DeleteStatusPresenter。
 *
 * 这里刻意用 object 而不是 PresenterBase：菜单是点一下触发一次的动作。
 *
 * 所有方法都通过 [onResult] 回报结果：`null` 表示成功，否则是失败原因。
 *
 * 注意：回调统一切回主线程（`withContext(Dispatchers.Main)`）。`scope` 是
 * `CoroutineScope(PlatformDispatchers.IO)`，若不切主线程，Swift 侧带 `@MainActor`
 * 隔离的闭包会在 iOS27 + LiveContainer 下从后台线程被调用，`assumeIsolated`
 * 校验失败 → SIGTRAP（15PM 编辑带图帖崩在 StatusEditSheet 即是此）。
 */
/** 「转发可选账号」弹层一行：账号 + 其资料（昵称/头像），供 Swift 区分同站多号。 */
public data class ReblogAccountRow(
    public val accountKey: MicroBlogKey,
    public val platformId: String,
    public val platformName: String,
    public val displayName: String,
    public val handle: String,
    public val avatarUrl: String?,
)

public object StatusManageActions {
    private val scope: CoroutineScope by koinInject()
    private val accountRepository: AccountRepository by koinInject()

    public fun pin(
        accountType: AccountType,
        statusKey: MicroBlogKey,
        pinned: Boolean,
        onResult: (String?) -> Unit,
    ) {
        perform(accountType, onResult) { it.postHandler.pinStatus(statusKey, pinned) }
    }

    public fun updateVisibility(
        accountType: AccountType,
        statusKey: MicroBlogKey,
        visibility: UiTimelineV2.Post.Visibility,
        onResult: (String?) -> Unit,
    ) {
        perform(accountType, onResult) { it.postHandler.updateStatusVisibility(statusKey, visibility) }
    }

    /**
     * 列出可用于「按链接转发/取消转发」的已登录账号（当前只有毛象实现了该能力）。
     * 供「转发可选账号」弹层列表用。
     */
    public fun reblogableAccounts(
        onResult: (List<ReblogAccountRow>) -> Unit,
    ) {
        scope.launch {
            val accounts =
                try {
                    accountRepository.allAccounts.first().filter { it.platformId.equals("Mastodon", ignoreCase = true) || it.platformId.equals("Misskey", ignoreCase = true) }
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (throwable: Throwable) {
                    emptyList()
                }

            val rows =
                try {
                    coroutineScope {
                        accounts.map { acc -> async { buildAccountRow(acc) } }.awaitAll()
                    }
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (throwable: Throwable) {
                    accounts.map { fallbackAccountRow(it) }
                }

            // 同站同名兜底：昵称+handle 仍重复则追加 id 尾4，保证任意两行可区分。
            val deduped =
                rows.map { row ->
                    val duplicated = rows.count { it.displayName == row.displayName && it.handle == row.handle } > 1
                    if (duplicated) row.copy(displayName = row.displayName + " #" + row.accountKey.id.takeLast(4)) else row
                }
            withContext(Dispatchers.Main) { onResult(deduped) }
        }
    }

    private fun fallbackAccountRow(acc: dev.dimension.flare.ui.model.UiAccount): ReblogAccountRow =
        ReblogAccountRow(
            accountKey = acc.accountKey,
            platformId = acc.platformId,
            platformName = acc.platformDisplayName,
            displayName = acc.accountKey.id,
            handle = acc.accountKey.id,
            avatarUrl = null,
        )

    private suspend fun buildAccountRow(acc: dev.dimension.flare.ui.model.UiAccount): ReblogAccountRow {
        val profile: UiProfile? =
            try {
                withTimeoutOrNull(3000) {
                    coroutineScope {
                        val ds = accountServiceFlow(AccountType.Specific(acc.accountKey), repository = accountRepository).first()
                        val handler = (ds as? UserDataSource)?.userHandler
                        if (handler == null) {
                            return@coroutineScope null
                        }
                        val cacheable = handler.userById(acc.accountKey.id)
                        // refreshState 收集才会真正触发拉取；data 流在成功时给 UiProfile。
                        val trigger =
                            launch {
                                try {
                                    cacheable.refreshState.collect {}
                                } catch (_: Throwable) {
                                }
                            }
                        cacheable.refresh()
                        val result =
                            withTimeoutOrNull(2500) {
                                cacheable.data.mapNotNull { (it as? CacheState.Success<*>)?.data as? UiProfile }.first()
                            }
                        trigger.cancel()
                        result
                    }
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (throwable: Throwable) {
                null
            }
        if (profile == null) {
            return fallbackAccountRow(acc)
        }
        val display = profile.name.raw.takeIf { it.isNotBlank() } ?: acc.accountKey.id
        return ReblogAccountRow(
            accountKey = acc.accountKey,
            platformId = acc.platformId,
            platformName = acc.platformDisplayName,
            displayName = display,
            handle = profile.handle.display,
            avatarUrl = profile.avatar?.url,
        )
    }

    /**
     * 用指定账号按**帖子链接**转发/取消转发：内部由该账号的实例 `search(resolve=true)` 取本地 id，再用该账号 token reblog/unreblog。
     * 只有实现 [dev.dimension.flare.data.datasource.microblog.ReblogByUrlCapable] 的平台（毛象）可用，其余给明确失败原因。
     */
    public fun reblogAs(
        accountType: AccountType,
        url: String,
        reblogged: Boolean,
        onResult: (String?) -> Unit,
    ) {
        perform(accountType, onResult) { source ->
            val capable =
                source as? dev.dimension.flare.data.datasource.microblog.ReblogByUrlCapable
                    ?: throw UnsupportedOperationException("该账号不支持按链接转发")
            capable.reblogByUrl(url, reblogged)
        }
    }

    /**
     * 读回帖子可编辑的纯文本正文，用来预填编辑框。
     *
     * 回调第一个参数是正文，第二个是失败原因；两者必有且只有一个非空。
     */
    public fun editableContent(
        accountType: AccountType,
        statusKey: MicroBlogKey,
        onResult: (String?, String?) -> Unit,
    ) {
        scope.launch {
            var content: String? = null
            var error: String? = null
            try {
                content = sourceOf(accountType).postHandler.editableContent(statusKey)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (throwable: Throwable) {
                error = throwable.message?.takeIf { it.isNotBlank() } ?: "读取原文失败"
            }
            withContext(Dispatchers.Main) { onResult(content, error) }
        }
    }

    /** 用新正文覆盖已发布的帖子。`null` 表示成功，否则是失败原因。 */
    public fun edit(
        accountType: AccountType,
        statusKey: MicroBlogKey,
        content: String,
        onResult: (String?) -> Unit,
    ) {
        perform(accountType, onResult) { it.postHandler.editStatus(statusKey, content) }
    }

    private suspend fun sourceOf(accountType: AccountType): PostDataSource =
        accountServiceFlow(
            accountType = accountType,
            repository = accountRepository,
        ).map {
            require(it is PostDataSource) { "当前账号不支持这个操作" }
            it
        }.first()

    private fun perform(
        accountType: AccountType,
        onResult: (String?) -> Unit,
        block: suspend (PostDataSource) -> Unit,
    ) {
        scope.launch {
            val error: String? =
                try {
                    block(sourceOf(accountType))
                    null
                } catch (cancellation: CancellationException) {
                    throw cancellation
                } catch (throwable: Throwable) {
                    throwable.message?.takeIf { it.isNotBlank() } ?: "操作失败，请稍后重试"
                }
            // 统一切回主线程回调（原因见文件头注释）。
            withContext(Dispatchers.Main) { onResult(error) }
        }
    }
}

package dev.dimension.flare.ui.presenter.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.dimension.flare.common.deeplink.PlatformDeepLinkMatcher
import dev.dimension.flare.data.database.cache.model.TranslationDisplayMode
import dev.dimension.flare.data.datasource.microblog.PostEvent
import dev.dimension.flare.data.datasource.microblog.SemanticPostAction
import dev.dimension.flare.data.datasource.microblog.capabilities
import dev.dimension.flare.data.datastore.model.LinkOpenDefaultMethod
import dev.dimension.flare.data.datastore.model.methodFor
import dev.dimension.flare.data.model.IconType
import dev.dimension.flare.data.repository.AccountRepository
import dev.dimension.flare.data.repository.SettingsRepository
import dev.dimension.flare.data.repository.accountServiceFlow
import dev.dimension.flare.data.translation.PreTranslationService
import dev.dimension.flare.di.koinInject
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.model.PlatformRegistry
import dev.dimension.flare.ui.model.DeeplinkEvent
import dev.dimension.flare.ui.model.UiAccount
import dev.dimension.flare.ui.presenter.PresenterBase
import dev.dimension.flare.ui.route.DeeplinkRoute
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/** 转发多账号选择器：点转发时若同平台有多个账号，弹层让用户选「用哪个账号转发」。 */
@Immutable
public data class RepostAccountOption(
    public val accountKey: MicroBlogKey,
    public val platformDisplayName: String,
    public val platformIcon: IconType,
)

@Immutable
public data class RepostAccountPicker(
    public val postEvent: PostEvent,
    public val options: ImmutableList<RepostAccountOption>,
)

/**
 * 全局「转发选账号」宿主：任意界面（时间线/详情页/其他 tab）点转发都走同一弹层。
 * app 在根部 provide 实现并渲染；未提供时回退到 presenter 本地 state（iOS/Desktop 兼容）。
 */
public interface RepostPickerHost {
    public fun show(
        picker: RepostAccountPicker,
        onChoose: (MicroBlogKey) -> Unit,
    )
}

public val LocalRepostPickerHost: androidx.compose.runtime.ProvidableCompositionLocal<RepostPickerHost?> =
    androidx.compose.runtime.staticCompositionLocalOf { null }

public class DeepLinkPresenter(
    private val onRoute: (DeeplinkRoute) -> Unit,
    private val onLink: (String) -> Unit,
) : PresenterBase<DeepLinkPresenter.State>() {
    private val accountRepository: AccountRepository by koinInject()
    private val preTranslationService: PreTranslationService by koinInject()
    private val platformRegistry: PlatformRegistry by koinInject()
    private val settingsRepository: SettingsRepository by koinInject()

    @androidx.compose.runtime.Immutable
    public interface State {
        public fun handle(url: String)

        /** 转发多账号：待选择时非空；UI 侧据此渲染选择弹层。带默认实现以兼容旧消费者。 */
        public val repostAccountPicker: RepostAccountPicker?
            get() = null

        public fun chooseRepostAccount(accountKey: MicroBlogKey) {}

        public fun cancelRepostAccountPicker() {}
    }

    private val deepLinkFlow by lazy {
        accountRepository.allAccounts.map {
            it
                .mapNotNull { account ->
                    platformRegistry
                        .get(account.platformId)
                        ?.let { spec -> account to spec.deepLinks(account.accountKey) }
                }.toMap()
                .toImmutableMap()
        }
    }

    @Composable
    override fun body(): State {
        var pendingUrl by remember { mutableStateOf<String?>(null) }
        var repostPicker by remember { mutableStateOf<RepostAccountPicker?>(null) }
        var pendingRepostEvent by remember { mutableStateOf<PostEvent?>(null) }
        var chosenAccountKey by remember { mutableStateOf<MicroBlogKey?>(null) }
        // CompositionLocal 必须在 composable 上下文读，不能放进 LaunchedEffect。
        val repostPickerHost = LocalRepostPickerHost.current

        pendingUrl?.let { url ->
            LaunchedEffect(url) {
                if (DeeplinkEvent.isDeeplinkEvent(url)) {
                    val event = DeeplinkEvent.parse(url)
                    if (event != null) {
                        when {
                            event.postEvent != null -> {
                                val postEvent = event.postEvent
                                val allAccounts = accountRepository.allAccounts.firstOrNull().orEmpty()
                                // current：先按 accountKey 精确匹配，匹配不到再按 host 兜底，
                                // 避免「账号列表加载时机/键不一致」导致判定落空、静默不弹。
                                val current =
                                    allAccounts.firstOrNull { it.accountKey == event.accountKey }
                                        ?: allAccounts.firstOrNull { it.accountKey.host == event.accountKey.host }
                                // 同平台的全部账号（含自己）：数量 > 1 即弹选择器。不再用 platformAvailable
                                // 过滤——那会把「有账号但暂时不可用」也排掉，导致该弹却不弹。
                                val samePlatformAccounts =
                                    if (current != null) {
                                        allAccounts.filter { it.platformId == current.platformId }
                                    } else {
                                        emptyList()
                                    }
                                val samePlatformOthers = samePlatformAccounts.filter { it.accountKey != event.accountKey }
                                if (postEvent.isRepostAction() && samePlatformOthers.isNotEmpty()) {
                                    // 多账号：不直接执行，先弹选择器（选项含当前账号，可看清「用哪个转发」）
                                    val options =
                                        samePlatformAccounts
                                            .map {
                                                RepostAccountOption(
                                                    accountKey = it.accountKey,
                                                    platformDisplayName = it.platformDisplayName,
                                                    platformIcon = it.platformIcon,
                                                )
                                            }.toImmutableList()
                                    pendingRepostEvent = postEvent
                                    val picker = RepostAccountPicker(postEvent = postEvent, options = options)
                                    // 优先走全局 host（任何界面都能弹）；未 provide 时回退本地 state。
                                    if (repostPickerHost != null) {
                                        repostPickerHost.show(picker) { key -> chosenAccountKey = key }
                                    } else {
                                        repostPicker = picker
                                    }
                                } else {
                                    accountServiceFlow(
                                        accountType = AccountType.Specific(event.accountKey),
                                        repository = accountRepository,
                                    ).firstOrNull()?.let { service ->
                                        service.capabilities.post
                                            ?.postEventHandler
                                            ?.handleEvent(postEvent)
                                    }
                                }
                            }

                            event.translationEvent is DeeplinkEvent.TranslationEvent.RetryTranslation -> {
                                with(event.translationEvent) {
                                    preTranslationService.setStatusDisplayMode(
                                        accountType = AccountType.Specific(event.accountKey),
                                        statusKey = statusKey,
                                        mode = TranslationDisplayMode.Translated,
                                    )
                                    preTranslationService.retryStatus(
                                        accountType = AccountType.Specific(event.accountKey),
                                        statusKey = statusKey,
                                    )
                                }
                            }

                            event.translationEvent is DeeplinkEvent.TranslationEvent.Translate -> {
                                with(event.translationEvent) {
                                    preTranslationService.setStatusDisplayMode(
                                        accountType = AccountType.Specific(event.accountKey),
                                        statusKey = statusKey,
                                        mode = TranslationDisplayMode.Translated,
                                    )
                                    preTranslationService.retryStatus(
                                        accountType = AccountType.Specific(event.accountKey),
                                        statusKey = statusKey,
                                    )
                                }
                            }

                            event.translationEvent is DeeplinkEvent.TranslationEvent.ShowOriginal -> {
                                preTranslationService.setStatusDisplayMode(
                                    accountType = AccountType.Specific(event.accountKey),
                                    statusKey = event.translationEvent.statusKey,
                                    mode = TranslationDisplayMode.Original,
                                )
                            }
                        }
                    }
                    pendingUrl = null
                } else if (DeeplinkRoute.isDeeplink(url)) {
                    DeeplinkRoute.parse(url)?.let {
                        when (it) {
                            is DeeplinkRoute.OpenLinkDirectly -> {
                                withContext(Dispatchers.Main) {
                                    onLink(it.url)
                                }
                            }

                            else -> {
                                withContext(Dispatchers.Main) {
                                    onRoute(it)
                                }
                            }
                        }
                    }
                    pendingUrl = null
                } else {
                    val deepLinks = deepLinkFlow.firstOrNull().orEmpty()
                    val matches = PlatformDeepLinkMatcher.matches(url, deepLinks)
                    if (matches.isEmpty()) {
                        withContext(Dispatchers.Main) {
                            onLink.invoke(url)
                        }
                    } else {
                        val defaultHost = matches.defaultHost()
                        val defaultMethod =
                            defaultHost?.let { host ->
                                settingsRepository
                                    .appSettings
                                    .firstOrNull()
                                    ?.linkOpenDefaults
                                    ?.methodFor(host)
                            }
                        val defaultRoute =
                            when (defaultMethod) {
                                LinkOpenDefaultMethod.Browser -> {
                                    withContext(Dispatchers.Main) {
                                        onLink.invoke(url)
                                    }
                                    null
                                }

                                is LinkOpenDefaultMethod.Account -> {
                                    matches.entries
                                        .firstOrNull { it.key.accountKey == defaultMethod.accountKey }
                                        ?.value
                                        ?.route
                                }

                                null -> {
                                    null
                                }
                            }
                        if (defaultRoute != null) {
                            withContext(Dispatchers.Main) {
                                onRoute.invoke(defaultRoute)
                            }
                        } else if (defaultMethod !is LinkOpenDefaultMethod.Browser) {
                            val route =
                                DeeplinkRoute.DeepLinkAccountPicker(
                                    originalUrl = url,
                                    data =
                                        matches
                                            .map {
                                                it.key.accountKey to it.value.route
                                            }.toMap()
                                            .toImmutableMap(),
                                )
                            withContext(Dispatchers.Main) {
                                onRoute.invoke(route)
                            }
                        }
                    }
                    pendingUrl = null
                }
            }
        }

        // 选定账号后：用所选账号重建事件并执行
        LaunchedEffect(chosenAccountKey) {
            val key = chosenAccountKey ?: return@LaunchedEffect
            val base = pendingRepostEvent
            chosenAccountKey = null
            pendingRepostEvent = null
            repostPicker = null
            if (base != null) {
                val rebuilt = base.withAccountKey(key)
                if (rebuilt != null) {
                    accountServiceFlow(
                        accountType = AccountType.Specific(key),
                        repository = accountRepository,
                    ).firstOrNull()?.let { service ->
                        service.capabilities.post
                            ?.postEventHandler
                            ?.handleEvent(rebuilt)
                    }
                }
            }
        }

        return object : State {
            override fun handle(url: String) {
                pendingUrl = url
            }

            override val repostAccountPicker: RepostAccountPicker?
                get() = repostPicker

            override fun chooseRepostAccount(accountKey: MicroBlogKey) {
                chosenAccountKey = accountKey
            }

            override fun cancelRepostAccountPicker() {
                repostPicker = null
                pendingRepostEvent = null
            }
        }
    }
}

private fun Map<UiAccount, PlatformDeepLinkMatcher.Match>.defaultHost(): String? {
    val hosts = values.map { it.host }.distinct()
    if (hosts.size != 1) return null
    return hosts.single()
}

/** 是否为「发起转发」类事件（不含取消转发/点赞等）。 */
private fun PostEvent.isRepostAction(): Boolean =
    when (this) {
        is PostEvent.Mastodon.Reblog -> !reblogged
        is PostEvent.XQT.Retweet -> !retweeted
        is PostEvent.Bluesky.Reblog -> repostUri == null
        is PostEvent.Misskey.Renote -> true
        is PostEvent.Nostr.Repost -> repostEventId == null
        is PostEvent.Semantic -> action == SemanticPostAction.Repost
        else -> false
    }

/** 用另一个账号重建转发事件（各平台事件都带 accountKey，可 copy 替换）。 */
private fun PostEvent.withAccountKey(newKey: MicroBlogKey): PostEvent? =
    when (this) {
        is PostEvent.Mastodon.Reblog -> copy(accountKey = newKey)
        is PostEvent.XQT.Retweet -> copy(accountKey = newKey)
        is PostEvent.Bluesky.Reblog -> copy(accountKey = newKey)
        is PostEvent.Misskey.Renote -> copy(accountKey = newKey)
        is PostEvent.Nostr.Repost -> copy(accountKey = newKey)
        is PostEvent.Semantic -> copy(accountKey = newKey)
        else -> null
    }
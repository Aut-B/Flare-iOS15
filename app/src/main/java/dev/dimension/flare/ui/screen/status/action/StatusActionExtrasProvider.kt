// language: Kotlin, file: StatusActionExtrasProvider.kt, target: Android (Jetpack Compose)
// 在帖子操作行注入「相机（长截图/保存）」与「编辑（仅 Mastodon/Misskey）」两个按钮。
// 相机：点一下 → 用 StatusSharePresenter 取完整 presentation（含引用帖 quotes）→ Coil 预加载全部配图
//       → 离屏渲染整帖长图 → 保存到相册。只在点击瞬间组 presenter，不常驻。
// 编辑：editableContent 探测成功（基类 PostLoader.editStatus 默认 throw，仅这两个平台覆写）+ 本人帖 才显示。
package dev.dimension.flare.ui.screen.status.action

import androidx.compose.foundation.layout.size
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCompositionContext
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.savedstate.compose.LocalSavedStateRegistryOwner
import compose.icons.FontAwesomeIcons
import compose.icons.fontawesomeicons.Solid
import compose.icons.fontawesomeicons.solid.Camera
import compose.icons.fontawesomeicons.solid.Pencil
import dev.dimension.flare.common.AndroidDownloadManager
import dev.dimension.flare.ui.component.FAIcon
import dev.dimension.flare.ui.component.LocalNetworkImageAllowHardware
import dev.dimension.flare.ui.component.status.LocalScreenshotMediaMode
import dev.dimension.flare.ui.component.status.LocalStatusActionExtras
import dev.dimension.flare.ui.component.status.LocalStatusActionIconSpec
import dev.dimension.flare.ui.component.status.StatusActionExtras
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.takeSuccess
import dev.dimension.flare.ui.presenter.invoke
import dev.dimension.flare.ui.presenter.status.StatusSharePresenter
import dev.dimension.flare.ui.presenter.status.action.StatusManageActions
import dev.dimension.flare.ui.theme.FlareTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import moe.tlaster.precompose.molecule.producePresenter
import org.koin.compose.koinInject

@Composable
internal fun ProvideStatusActionExtras(content: @Composable () -> Unit) {
    val extras = remember { AndroidStatusActionExtras() }
    CompositionLocalProvider(LocalStatusActionExtras provides extras, content = content)
}

/** 服务端支持「改正文」的平台（与 iOS supportsEditing 一致）。 */
private val EditingPlatforms = setOf("mastodon", "misskey")

/**
 * 截图专用 app 级 scope：不挂 composable/LaunchedEffect，列表项重组或弹层关闭都不取消。
 * 必须用 AndroidUiDispatcher.Main —— 它自带 MonotonicFrameClock；用普通 Dispatchers.Main
 * 时截图里的 withFrameNanos 会抛「A MonotonicFrameClock is not available in this CoroutineContext」。
 */
private val screenshotScope = CoroutineScope(SupervisorJob() + AndroidUiDispatcher.Main)

/**
 * 截图前预加载配图到 Coil 内存缓存（并发 ≤6），对齐 iOS ScreenshotImageLoader。
 * 覆盖：本帖主配图、链接预览卡缩略图、引用帖（quotes，递归）配图。
 * 只针对当前这一条帖，不缓存整页（守 6S 内存）。
 */
private suspend fun preloadStatusImages(
    context: android.content.Context,
    item: UiTimelineV2,
) {
    val urls = mutableListOf<String>()

    fun collectPost(post: UiTimelineV2.Post) {
        post.images.forEach { if (it.url.isNotBlank()) urls += it.url }
        post.card?.media?.let { if (it.url.isNotBlank()) urls += it.url }
    }

    fun walk(node: UiTimelineV2) {
        when (node) {
            is UiTimelineV2.TimelinePostItem -> {
                collectPost(node.post)
                node.presentation.repost?.let { collectPost(it) }
                node.presentation.quotes.forEach { collectPost(it) }
            }

            is UiTimelineV2.Post -> collectPost(node)
            else -> Unit
        }
    }
    walk(item)

    val distinct = urls.distinct()
    if (distinct.isEmpty()) return
    val loader = coil3.SingletonImageLoader.get(context)
    distinct.chunked(6).forEach { batch ->
        coroutineScope {
            batch
                .map { url ->
                    async {
                        runCatching {
                            loader.execute(
                                coil3.request.ImageRequest
                                    .Builder(context)
                                    .data(url)
                                    .build(),
                            )
                        }
                    }
                }.awaitAll()
        }
    }
}

private class AndroidStatusActionExtras : StatusActionExtras {
    @Composable
    override fun ScreenshotAction(status: UiTimelineV2.Post) {
        val spec = LocalStatusActionIconSpec.current
        val iconSize = spec?.size ?: 14.dp
        val tint = spec?.tint ?: MaterialTheme.colorScheme.onSurfaceVariant
        val context = LocalContext.current
        val view = LocalView.current
        val compositionContext = rememberCompositionContext()
        val lifecycleOwner = LocalLifecycleOwner.current
        val savedStateRegistryOwner = LocalSavedStateRegistryOwner.current
        val viewModelStoreOwner = LocalViewModelStoreOwner.current
        val downloadManager = koinInject<AndroidDownloadManager>()
        var busy by remember { mutableStateOf(false) }
        var captureRequested by remember { mutableStateOf(false) }

        IconButton(
            enabled = !busy,
            onClick = {
                if (!busy) {
                    busy = true
                    captureRequested = true
                }
            },
            modifier = Modifier.size(iconSize),
        ) {
            FAIcon(
                imageVector = FontAwesomeIcons.Solid.Camera,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(iconSize),
            )
        }

        // 仅在点击后组 presenter 取完整 presentation（含 quotes）；不常驻，守 6S。
        if (captureRequested) {
            val shareState by producePresenter("apk_screenshot_presentation_${status.statusKey}") {
                remember(status.statusKey) {
                    StatusSharePresenter(accountType = status.accountType, statusKey = status.statusKey)
                }.invoke()
            }
            val fullPresentation = shareState.status.takeSuccess()
            // 只触发一次：LaunchedEffect 的 key 是 fullPresentation，presentation 从 null→有值会重跑，
            // 导致「一次截图保存两张」。用 guard 保证一次点击只截一次。
            var captureStarted by remember { mutableStateOf(false) }
            LaunchedEffect(fullPresentation) {
                if (captureStarted) return@LaunchedEffect
                captureStarted = true
                // 真正的渲染/保存交给 app 级 scope：LaunchedEffect 本身会随列表项重组被取消，
                // 但启动后的任务跑在 screenshotScope 上，不会被取消（修 JobCancellationException）。
                val renderTarget: UiTimelineV2 = fullPresentation ?: status
                screenshotScope.launch {
                try {
                    preloadStatusImages(context, renderTarget)
                    // 用户要「按原图保存」：输出宽 = 所有配图原始像素宽的最大值（不做 1080 上限）。
                    // 但为内存安全给个 3000px 上限；超高/超像素时下方会用 1080 兜底重渲染。
                    val maxOriginalWidth = maxImageWidthPx(renderTarget)
                    val widthPx = maxOriginalWidth.coerceIn(1080, 3000)
                    // 关键：density 必须按「截图卡片的内容宽」算，不能用 ShareCaptureWidth（那是含 padding 的）。
                    // Content 样式内容宽 = ShareCardWidth(360dp)；360dp × (width/360) = width，内容正好铺满画布，
                    // 否则会出现「内容只占左边一部分、右边一大块空白」（用户实测 bug）。
                    val designWidthDp = ShareCardWidth.value
                    lastShareCaptureError = null

                    suspend fun render(width: Int): android.graphics.Bitmap? {
                        val densityForWidth = if (designWidthDp > 0f) width.toFloat() / designWidthDp else 3f
                        return captureOffscreenShareBitmap(
                            context = context,
                            view = view,
                            parentCompositionContext = compositionContext,
                            lifecycleOwner = lifecycleOwner,
                            savedStateRegistryOwner = savedStateRegistryOwner,
                            viewModelStoreOwner = viewModelStoreOwner,
                            widthPx = width,
                        ) {
                            CompositionLocalProvider(
                                LocalNetworkImageAllowHardware provides false,
                                LocalScreenshotMediaMode provides true,
                                androidx.compose.ui.platform.LocalDensity provides
                                    androidx.compose.ui.unit.Density(densityForWidth, fontScale = 1f),
                            ) {
                                FlareTheme {
                                    StatusShareCard(
                                        statusKey = status.statusKey,
                                        status = renderTarget,
                                        replies = emptyList(),
                                        previewStyle = SharePreviewStyle.Content,
                                        blockInteractions = true,
                                    )
                                }
                            }
                        }
                    }

                    var bitmap = render(widthPx)
                    if (bitmap == null && widthPx > 1080) {
                        // 原图宽渲染超像素上限/内存不足 → 回退 1080 兜底（不整张失败）。
                        lastShareCaptureError = null
                        bitmap = render(1080)
                    }
                    if (bitmap != null) {
                        saveBitmapToDownloads(
                            context = context,
                            downloadManager = downloadManager,
                            bitmap = bitmap,
                            statusKey = status.statusKey.toString(),
                        )
                    } else {
                        val err = lastShareCaptureError
                        val reason =
                            when {
                                err is OutOfMemoryError -> "内存不足（图过大）"
                                err == null -> "未拿到位图（未知原因）"
                                else -> err.toString().take(120)
                            }
                        // 落一份失败日志，便于用户导出/我们对症（Android/data/dev.dimension.flare/files/FlareShot/）
                        runCatching {
                            val dir = java.io.File(context.getExternalFilesDir(null), "FlareShot")
                            dir.mkdirs()
                            java.io.File(dir, "last_error.txt").writeText(
                                buildString {
                                    appendLine("time=${System.currentTimeMillis()}")
                                    appendLine("statusKey=${status.statusKey}")
                                    appendLine("error=${err?.toString()}")
                                    appendLine(err?.stackTraceToString()?.take(3000))
                                },
                            )
                        }
                        android.widget.Toast
                            .makeText(context, "截图失败：" + reason, android.widget.Toast.LENGTH_LONG)
                            .show()
                    }
                } finally {
                    busy = false
                    captureRequested = false
                }
                }
            }
        }
    }

    @Composable
    override fun EditAction(status: UiTimelineV2.Post) {
        val spec = LocalStatusActionIconSpec.current
        val iconSize = spec?.size ?: 14.dp
        val tint = spec?.tint ?: MaterialTheme.colorScheme.onSurfaceVariant
        // 与 iOS 一致：仅「本人帖」且平台支持编辑（Mastodon/Misskey）才显示。
        val specific = status.accountType as? dev.dimension.flare.model.AccountType.Specific ?: return
        val userKey = status.user?.key ?: return
        if (specific.accountKey.id != userKey.id || specific.accountKey.host != userKey.host) return
        if (status.platformId.lowercase() !in EditingPlatforms) return
        var editable by remember(status.statusKey) { mutableStateOf<String?>(null) }
        LaunchedEffect(status.statusKey) {
            StatusManageActions.editableContent(status.accountType, status.statusKey) { content, _ ->
                editable = content
            }
        }
        val initial = editable ?: return
        var showDialog by remember { mutableStateOf(false) }
        IconButton(
            onClick = { showDialog = true },
            modifier = Modifier.size(iconSize),
        ) {
            FAIcon(
                imageVector = FontAwesomeIcons.Solid.Pencil,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(iconSize),
            )
        }
        if (showDialog) {
            StatusEditDialog(
                initialContent = initial,
                onDismiss = { showDialog = false },
                onSave = { newContent ->
                    StatusManageActions.edit(status.accountType, status.statusKey, newContent) { _ -> }
                    showDialog = false
                },
            )
        }
    }
}

/** 取这条帖（含引用帖）所有配图的最大原始像素宽；没有图返回 0。 */
private fun maxImageWidthPx(item: UiTimelineV2): Int {
    fun widthOf(m: dev.dimension.flare.ui.model.UiMedia): Float =
        when (m) {
            is dev.dimension.flare.ui.model.UiMedia.Image -> m.width
            is dev.dimension.flare.ui.model.UiMedia.Video -> m.width
            else -> 0f
        }

    fun collect(post: UiTimelineV2.Post): Int = post.images.maxOfOrNull(::widthOf)?.toInt() ?: 0

    return when (item) {
        is UiTimelineV2.TimelinePostItem -> {
            val own = collect(item.post)
            val repost = item.presentation.repost?.let(::collect) ?: 0
            val quotes = item.presentation.quotes.maxOfOrNull(::collect) ?: 0
            maxOf(own, repost, quotes)
        }

        is UiTimelineV2.Post -> collect(item)
        else -> 0
    }
}

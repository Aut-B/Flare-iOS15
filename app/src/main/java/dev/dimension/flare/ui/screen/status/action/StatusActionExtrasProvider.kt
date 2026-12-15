// language: Kotlin, file: StatusActionExtrasProvider.kt, target: Android (Jetpack Compose)
// 在帖子操作行注入「相机（长截图/保存）」与「编辑（仅 Mastodon/Misskey）」两个按钮。
// 相机：点一下直接离屏渲染整帖长图并保存到相册，不进分享面板。
// 编辑：editableContent 探测成功（基类 PostLoader.editStatus 默认 throw，仅这两个平台覆写）才显示。
package dev.dimension.flare.ui.screen.status.action

import androidx.compose.foundation.layout.size
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCompositionContext
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import dev.dimension.flare.ui.component.status.LocalStatusActionExtras
import dev.dimension.flare.ui.component.status.StatusActionExtras
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.presenter.status.action.StatusManageActions
import dev.dimension.flare.ui.theme.FlareTheme
import dev.dimension.flare.ui.component.status.LocalStatusActionIconSpec
import androidx.compose.material3.MaterialTheme
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

@Composable
internal fun ProvideStatusActionExtras(content: @Composable () -> Unit) {
    val extras = remember { AndroidStatusActionExtras() }
    CompositionLocalProvider(LocalStatusActionExtras provides extras, content = content)
}

/** 服务端支持「改正文」的平台（与 iOS supportsEditing 一致）。 */
private val EditingPlatforms = setOf("mastodon", "misskey")

/** 截图前预加载这条帖的全部配图到 Coil 内存缓存（并发 ≤6），对齐 iOS ScreenshotImageLoader。
 *  覆盖：主配图、引用帖（递归 quotes）配图、链接预览卡缩略图（card.media）。只针对这一条帖，不缓存整页。 */
private suspend fun preloadStatusImages(
    context: android.content.Context,
    status: UiTimelineV2.Post,
) {
    val urls = mutableListOf<String>()

    fun collect(post: UiTimelineV2.Post) {
        post.images.forEach { if (it.url.isNotBlank()) urls += it.url }
        post.card?.media?.let { if (it.url.isNotBlank()) urls += it.url }
        post.quotes.forEach { collect(it) }
    }
    collect(status)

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
        val density = LocalDensity.current
        val scope = rememberCoroutineScope()
        val downloadManager = koinInject<AndroidDownloadManager>()
        var busy by remember { mutableStateOf(false) }
        IconButton(
            enabled = !busy,
            onClick = {
                if (!busy) {
                    busy = true
                    scope.launch {
                    try {
                        // 先按 iOS 思路把这条帖所有配图预加载到 Coil 内存缓存（并发≤6），
                        // 再离屏渲染——避免「界面上图还没加载完」导致整帖长图缺图/失败。
                        preloadStatusImages(context, status)
                        val widthPx = with(density) { ShareCaptureWidth.roundToPx() }
                        // 超限不硬失败：逐级等比降宽重渲染（对齐 iOS「超限只降采样」），最多 3 次。
                        var bitmap: android.graphics.Bitmap? = null
                        var tryWidth = widthPx
                        repeat(3) {
                            if (bitmap != null) return@repeat
                            bitmap =
                                captureOffscreenShareBitmap(
                                    context = context,
                                    view = view,
                                    parentCompositionContext = compositionContext,
                                    lifecycleOwner = lifecycleOwner,
                                    savedStateRegistryOwner = savedStateRegistryOwner,
                                    viewModelStoreOwner = viewModelStoreOwner,
                                    widthPx = tryWidth,
                                ) {
                                    FlareTheme {
                                        StatusShareCard(
                                            statusKey = status.statusKey,
                                            status = status,
                                            replies = emptyList(),
                                            previewStyle = SharePreviewStyle.Card,
                                            blockInteractions = true,
                                        )
                                    }
                                }
                            tryWidth = (tryWidth * 0.65f).toInt().coerceAtLeast(240)
                        }
                        if (bitmap != null) {
                            saveBitmapToDownloads(
                                context = context,
                                downloadManager = downloadManager,
                                bitmap = bitmap,
                                statusKey = status.statusKey.toString(),
                            )
                        } else {
                            android.widget.Toast
                                .makeText(context, "截图失败：内容过大或图片未加载完成", android.widget.Toast.LENGTH_SHORT)
                                .show()
                        }
                    } finally {
                        busy = false
                    }
                    }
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
    }

    @Composable
    override fun EditAction(status: UiTimelineV2.Post) {
        val spec = LocalStatusActionIconSpec.current
        val iconSize = spec?.size ?: 14.dp
        val tint = spec?.tint ?: MaterialTheme.colorScheme.onSurfaceVariant
        // 与 iOS 一致：仅「本人帖」且平台支持编辑（Mastodon/Misskey）才显示。
        // 之前只探测 editableContent，别人的帖也会成功 → 误显示编辑（用户实测 bug）。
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
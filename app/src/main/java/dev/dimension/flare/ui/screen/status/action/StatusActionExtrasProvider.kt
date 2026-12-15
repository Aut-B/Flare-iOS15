// language: Kotlin, file: StatusActionExtrasProvider.kt, target: Android (Jetpack Compose)
// 在帖子操作行注入「相机（长截图/保存）」与「编辑（仅 Mastodon/Misskey）」两个按钮。
// 相机：点一下直接离屏渲染整帖长图并保存到相册，不进分享面板。
// 编辑：editableContent 探测成功（基类 PostLoader.editStatus 默认 throw，仅这两个平台覆写）才显示。
package dev.dimension.flare.ui.screen.status.action

import androidx.compose.foundation.layout.padding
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
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

@Composable
internal fun ProvideStatusActionExtras(content: @Composable () -> Unit) {
    val extras = remember { AndroidStatusActionExtras() }
    CompositionLocalProvider(LocalStatusActionExtras provides extras, content = content)
}

private class AndroidStatusActionExtras : StatusActionExtras {
    @Composable
    override fun ScreenshotAction(status: UiTimelineV2.Post) {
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
                        val widthPx = with(density) { ShareCaptureWidth.roundToPx() }
                        val bitmap =
                            captureOffscreenShareBitmap(
                                context = context,
                                view = view,
                                parentCompositionContext = compositionContext,
                                lifecycleOwner = lifecycleOwner,
                                savedStateRegistryOwner = savedStateRegistryOwner,
                                viewModelStoreOwner = viewModelStoreOwner,
                                widthPx = widthPx,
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
                        if (bitmap != null) {
                            saveBitmapToDownloads(
                                context = context,
                                downloadManager = downloadManager,
                                bitmap = bitmap,
                                statusKey = status.statusKey.toString(),
                            )
                        }
                    } finally {
                        busy = false
                    }
                    }
                }
            },
            modifier = Modifier.padding(horizontal = 2.dp),
        ) {
            FAIcon(
                imageVector = FontAwesomeIcons.Solid.Camera,
                contentDescription = null,
            )
        }
    }

    @Composable
    override fun EditAction(status: UiTimelineV2.Post) {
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
            modifier = Modifier.padding(horizontal = 2.dp),
        ) {
            FAIcon(
                imageVector = FontAwesomeIcons.Solid.Pencil,
                contentDescription = null,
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
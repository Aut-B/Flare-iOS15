// language: Kotlin, file: LocalStatusActionExtras.kt, target: Compose Multiplatform (commonMain)
// 帖子操作行的额外按钮槽：相机（长截图/保存）、编辑（仅 Mastodon/Misskey）。
// 仅在 Android 侧由 app 注入；iOS 用 Swift 自己的操作行（StatusUIKitView 参数槽），
// 默认 null，不会给 iOS/Desktop/Web 多渲染任何按钮。
package dev.dimension.flare.ui.component.status

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import dev.dimension.flare.ui.model.UiTimelineV2

/** 图标规格：由 compose-ui 计算好尺寸/颜色传给 app 实现，保证与平台图标同灰同尺寸。 */
@androidx.compose.runtime.Immutable
public data class StatusActionIconSpec(
    val size: Dp,
    val tint: Color,
)

public val LocalStatusActionIconSpec: ProvidableCompositionLocal<StatusActionIconSpec?> =
    staticCompositionLocalOf { null }

public interface StatusActionExtras {
    /** 相机按钮：点一下直接出整帖长图（截图/保存）。 */
    @Composable
    public fun ScreenshotAction(status: UiTimelineV2.Post)

    /** 编辑按钮：仅支持编辑的平台内部自行判空不渲染（Mastodon/Misskey）。 */
    @Composable
    public fun EditAction(status: UiTimelineV2.Post)
}

public val LocalStatusActionExtras: ProvidableCompositionLocal<StatusActionExtras?> =
    staticCompositionLocalOf { null }
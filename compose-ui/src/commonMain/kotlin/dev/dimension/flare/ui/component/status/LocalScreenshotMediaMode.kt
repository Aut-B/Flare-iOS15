// language: Kotlin, file: LocalScreenshotMediaMode.kt, target: Compose Multiplatform (commonMain)
// 截图专用媒体渲染模式：true 时多图按「纵向堆叠、满宽、按原比例、不裁切」渲染（对齐 iOS ScreenshotMediaStack），
// 而不是时间线的网格/轮播（那会裁切、统一宽高）。只在截图卡里 provide true。
package dev.dimension.flare.ui.component.status

import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf

public val LocalScreenshotMediaMode: ProvidableCompositionLocal<Boolean> =
    staticCompositionLocalOf { false }
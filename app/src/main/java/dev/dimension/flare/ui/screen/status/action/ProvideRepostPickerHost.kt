// language: Kotlin, file: ProvideRepostPickerHost.kt, target: Android (Jetpack Compose)
// 全局「转发选账号」弹层宿主：包在 app 根部，任何界面点转发都弹同一个选择器。
// 之前只在主时间线渲染，详情页/其他 tab 点转发看不到弹层——这是用户「看不到多账号」的根因之一。
package dev.dimension.flare.ui.screen.status.action

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.presenter.home.LocalRepostPickerHost
import dev.dimension.flare.ui.presenter.home.RepostAccountPicker
import dev.dimension.flare.ui.presenter.home.RepostPickerHost

@Composable
internal fun ProvideRepostPickerHost(content: @Composable () -> Unit) {
    val pickerState = remember { mutableStateOf<RepostAccountPicker?>(null) }
    val chooserState = remember { mutableStateOf<((MicroBlogKey) -> Unit)?>(null) }
    val host =
        remember {
            object : RepostPickerHost {
                override fun show(
                    picker: RepostAccountPicker,
                    onChoose: (MicroBlogKey) -> Unit,
                ) {
                    pickerState.value = picker
                    chooserState.value = onChoose
                }
            }
        }
    CompositionLocalProvider(LocalRepostPickerHost provides host) {
        content()
        val picker = pickerState.value
        if (picker != null) {
            RepostAccountPickerDialog(
                picker = picker,
                onChoose = { key ->
                    val callback = chooserState.value
                    pickerState.value = null
                    chooserState.value = null
                    callback?.invoke(key)
                },
                onCancel = {
                    pickerState.value = null
                    chooserState.value = null
                },
            )
        }
    }
}
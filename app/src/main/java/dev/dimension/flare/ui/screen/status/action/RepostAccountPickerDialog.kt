// language: Kotlin, file: RepostAccountPickerDialog.kt, target: Android (Jetpack Compose)
// 转发多账号：点转发时若同平台有多个账号，弹层让用户选「用哪个账号转发」。
package dev.dimension.flare.ui.screen.status.action

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.dimension.flare.R
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.presenter.home.RepostAccountPicker

@Composable
internal fun RepostAccountPickerDialog(
    picker: RepostAccountPicker,
    onChoose: (MicroBlogKey) -> Unit,
    onCancel: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onCancel,
        confirmButton = {
            TextButton(onClick = onCancel) {
                Text(stringResource(android.R.string.cancel))
            }
        },
        title = {
            Text(stringResource(R.string.repost_choose_account))
        },
        text = {
            Column {
                picker.options.forEach { option ->
                    Text(
                        text = option.platformDisplayName,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .clickable { onChoose(option.accountKey) }
                                .padding(vertical = 12.dp),
                    )
                }
            }
        },
    )
}
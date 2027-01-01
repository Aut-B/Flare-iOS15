package dev.dimension.flare.ui.screen.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.dimension.flare.Res
import dev.dimension.flare.agent_error_retry
import dev.dimension.flare.edit
import dev.dimension.flare.settings_ai_config_value_empty_placeholder
import dev.dimension.flare.ui.component.ExpanderItem
import io.github.composefluent.FluentTheme
import io.github.composefluent.component.Button
import io.github.composefluent.component.Text
import kotlinx.collections.immutable.toImmutableList
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun AiConfigTextSetting(
    title: String,
    value: String,
    onConfirm: (String) -> Unit,
    placeholder: String = "",
    suggestions: List<String> = emptyList(),
    hint: String = "",
    errorMessage: String? = null,
    onRetry: (() -> Unit)? = null,
    secret: Boolean = false,
    singleLine: Boolean = true,
) {
    var editing by remember { mutableStateOf<TextEditDialogState?>(null) }
    ExpanderItem(
        heading = { Text(title) },
        caption = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    if (secret &&
                        value.isNotEmpty()
                    ) {
                        "••••••••"
                    } else {
                        value.ifBlank { stringResource(Res.string.settings_ai_config_value_empty_placeholder) }
                    },
                    maxLines = 2,
                )
                if (!errorMessage.isNullOrBlank()) {
                    Text(
                        text = errorMessage,
                        color = FluentTheme.colors.system.critical,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        trailing = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (onRetry != null) {
                    Button(onClick = onRetry) {
                        Text(stringResource(Res.string.agent_error_retry))
                    }
                }
                Button(
                    modifier = Modifier.semantics { contentDescription = title },
                    onClick = {
                        editing =
                            TextEditDialogState(
                                title = title,
                                placeholder = placeholder,
                                value = value,
                                suggestions = suggestions.toImmutableList(),
                                hint = hint,
                                secret = secret,
                                singleLine = singleLine,
                                onConfirm = onConfirm,
                            )
                    },
                ) { Text(stringResource(Res.string.edit)) }
            }
        },
    )
    editing?.let { dialog -> SettingsTextEditDialog(dialog, onDismiss = { editing = null }) }
}

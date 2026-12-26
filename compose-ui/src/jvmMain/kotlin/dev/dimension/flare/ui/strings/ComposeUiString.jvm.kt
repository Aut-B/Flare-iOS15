package dev.dimension.flare.ui.strings

import androidx.compose.runtime.Composable
import org.jetbrains.compose.resources.stringResource

@Composable
internal actual fun composeString(key: ComposeUiString): String = stringResource(key.toComposeResource())

@Composable
internal actual fun composeString(
    key: ComposeUiString,
    vararg formatArgs: Any,
): String = stringResource(key.toComposeResource(), *formatArgs)

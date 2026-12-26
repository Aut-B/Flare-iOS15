package dev.dimension.flare.ui.strings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource

@Composable
internal actual fun composeString(key: ComposeUiString): String = stringResource(key.toAndroidResId())

@Composable
internal actual fun composeString(
    key: ComposeUiString,
    vararg formatArgs: Any,
): String = stringResource(key.toAndroidResId(), *formatArgs)

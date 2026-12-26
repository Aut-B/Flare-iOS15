package dev.dimension.flare.ui.strings

import androidx.compose.runtime.Composable

@Composable
internal expect fun composeString(key: ComposeUiString): String

@Composable
internal expect fun composeString(
    key: ComposeUiString,
    vararg formatArgs: Any,
): String

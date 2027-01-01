package dev.dimension.flare.ui.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import compose.icons.FontAwesomeIcons
import compose.icons.fontawesomeicons.Solid
import compose.icons.fontawesomeicons.solid.Xmark
import dev.dimension.flare.R
import dev.dimension.flare.ui.component.platform.LocalWindowSizeClass
import dev.dimension.flare.ui.component.platform.WindowSizeClass

internal object AdaptiveFullScreenDialogTags {
    const val CONTAINER = "adaptive_full_screen_dialog_container"
    const val HEADER = "adaptive_full_screen_dialog_header"
    const val BODY = "adaptive_full_screen_dialog_body"
    const val BOTTOM_BAR = "adaptive_full_screen_dialog_bottom_bar"
    const val SUBTITLE = "adaptive_full_screen_dialog_subtitle"
}

internal fun ColorScheme.isDarkComposeSurface(): Boolean = background.luminance() < 0.5f

@Composable
internal fun adaptiveComposeContainerColor(isDialog: Boolean): Color {
    val isDark = MaterialTheme.colorScheme.isDarkComposeSurface()
    return when {
        !isDark -> MaterialTheme.colorScheme.surfaceContainerLowest
        isDialog -> MaterialTheme.colorScheme.surfaceContainerHigh
        else -> MaterialTheme.colorScheme.background
    }
}

@Composable
internal fun adaptiveComposeBottomBarColor(isDialog: Boolean): Color {
    val isDark = MaterialTheme.colorScheme.isDarkComposeSurface()
    return when {
        !isDark -> MaterialTheme.colorScheme.surfaceContainerLow
        isDialog -> MaterialTheme.colorScheme.surfaceContainer
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
}

@Composable
internal fun AdaptiveFullScreenDialogScaffold(
    onDismiss: () -> Unit,
    primaryAction: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    title: (@Composable () -> Unit)? = null,
    isDialog: Boolean = LocalWindowSizeClass.current != WindowSizeClass.Compact,
    dismissContentDescription: String = stringResource(id = R.string.navigate_back),
    subtitle: (@Composable () -> Unit)? = null,
    secondaryAction: @Composable RowScope.() -> Unit = {},
    bottomBarLeading: @Composable RowScope.() -> Unit = {},
    bottomBarTrailing: @Composable RowScope.() -> Unit = {},
    containerColor: Color = adaptiveComposeContainerColor(isDialog),
    bottomBarColor: Color = adaptiveComposeBottomBarColor(isDialog),
    content: @Composable ColumnScope.() -> Unit,
) {
    val isDark = MaterialTheme.colorScheme.isDarkComposeSurface()
    val bodyScrollState = rememberScrollState()
    val topDividerAlpha by animateFloatAsState(
        targetValue = if (bodyScrollState.value > 0) 0.35f else 0f,
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "TopDividerAlpha",
    )
    val bottomDividerAlpha by animateFloatAsState(
        targetValue =
            when {
                bodyScrollState.canScrollForward -> 0.32f
                bottomBarColor == containerColor -> 0.24f
                else -> 0f
            },
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "BottomDividerAlpha",
    )
    val surfaceModifier =
        if (isDialog) {
            modifier
                .widthIn(min = 280.dp, max = 560.dp)
                .heightIn(min = 380.dp, max = 640.dp)
                .fillMaxWidth()
        } else {
            modifier.fillMaxSize()
        }

    Surface(
        modifier = surfaceModifier.testTag(AdaptiveFullScreenDialogTags.CONTAINER),
        shape = if (isDialog) RoundedCornerShape(28.dp) else RectangleShape,
        color = containerColor,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = if (isDialog) 8.dp else 0.dp,
        border =
            if (isDialog) {
                BorderStroke(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.38f else 0.25f),
                )
            } else {
                null
            },
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            AdaptiveFullScreenDialogHeader(
                isDialog = isDialog,
                title = title,
                subtitle = subtitle,
                onDismiss = onDismiss,
                dismissContentDescription = dismissContentDescription,
                secondaryAction = secondaryAction,
                primaryAction = primaryAction,
            )

            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = topDividerAlpha),
            )

            Column(
                modifier =
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .testTag(AdaptiveFullScreenDialogTags.BODY)
                        .verticalScroll(bodyScrollState)
                        .padding(
                            horizontal = if (isDialog) 24.dp else 20.dp,
                            vertical = 14.dp,
                        ),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                content = content,
            )

            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = bottomDividerAlpha),
            )

            Surface(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .testTag(AdaptiveFullScreenDialogTags.BOTTOM_BAR),
                color = bottomBarColor,
                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            ) {
                val isDismissingState =
                    rememberUpdatedState(LocalFullScreenDialogOverlayHost.current?.isDismissing == true)
                val bottomInsets = WindowInsets.ime.union(WindowInsets.navigationBars)
                val frozenBottomInsetPx = remember { intArrayOf(0) }
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .let { base ->
                                if (isDialog) {
                                    base
                                } else {
                                    base
                                        .windowInsetsPadding(
                                            WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal),
                                        ).layout { measurable, constraints ->
                                            val bottomPaddingPx =
                                                if (isDismissingState.value) {
                                                    frozenBottomInsetPx[0]
                                                } else {
                                                    bottomInsets.getBottom(this).also {
                                                        frozenBottomInsetPx[0] = it
                                                    }
                                                }
                                            val placeable =
                                                measurable.measure(
                                                    constraints.offset(vertical = -bottomPaddingPx),
                                                )
                                            layout(placeable.width, placeable.height + bottomPaddingPx) {
                                                placeable.placeRelative(0, 0)
                                            }
                                        }
                                }
                            }.heightIn(min = if (isDialog) 64.dp else 56.dp)
                            .padding(
                                start = if (isDialog) 14.dp else 8.dp,
                                end = if (isDialog) 16.dp else 14.dp,
                                top = 6.dp,
                                bottom = 6.dp,
                            ),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier =
                            Modifier
                                .weight(1f)
                                .horizontalScroll(rememberScrollState()),
                        verticalAlignment = Alignment.CenterVertically,
                        content = bottomBarLeading,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        bottomBarTrailing()
                        if (isDialog) {
                            primaryAction()
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AdaptiveFullScreenDialogHeader(
    isDialog: Boolean,
    title: (@Composable () -> Unit)?,
    subtitle: (@Composable () -> Unit)?,
    onDismiss: () -> Unit,
    dismissContentDescription: String,
    secondaryAction: @Composable RowScope.() -> Unit,
    primaryAction: @Composable () -> Unit,
) {
    val headerModifier =
        if (isDialog) {
            Modifier
                .fillMaxWidth()
                .padding(start = 24.dp, end = 12.dp, top = 14.dp, bottom = 10.dp)
        } else {
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .heightIn(min = 56.dp)
                .padding(start = 6.dp, end = 14.dp, top = 6.dp, bottom = 8.dp)
        }

    Column(
        modifier = headerModifier.testTag(AdaptiveFullScreenDialogTags.HEADER),
        verticalArrangement = Arrangement.spacedBy(if (isDialog) 6.dp else 4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (!isDialog) {
                IconButton(onClick = onDismiss) {
                    FAIcon(
                        imageVector = FontAwesomeIcons.Solid.Xmark,
                        contentDescription = dismissContentDescription,
                        height = 18.dp,
                    )
                }
            }

            if (title != null) {
                Box(
                    modifier =
                        Modifier
                            .weight(1f)
                            .padding(horizontal = if (isDialog) 0.dp else 4.dp),
                ) {
                    CompositionLocalProvider(
                        LocalTextStyle provides
                            if (isDialog) {
                                MaterialTheme.typography.headlineSmallEmphasized
                            } else {
                                MaterialTheme.typography.titleLargeEmphasized
                            },
                        LocalContentColor provides MaterialTheme.colorScheme.onSurface,
                    ) {
                        title()
                    }
                }
            } else {
                Spacer(modifier = Modifier.weight(1f))
            }

            secondaryAction()

            if (isDialog) {
                IconButton(onClick = onDismiss) {
                    FAIcon(
                        imageVector = FontAwesomeIcons.Solid.Xmark,
                        contentDescription = dismissContentDescription,
                        height = 18.dp,
                    )
                }
            } else {
                primaryAction()
            }
        }

        if (subtitle != null) {
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(
                            start = if (isDialog) 0.dp else 14.dp,
                            end = if (isDialog) 12.dp else 6.dp,
                        ).testTag(AdaptiveFullScreenDialogTags.SUBTITLE),
            ) {
                subtitle()
            }
        }
    }
}

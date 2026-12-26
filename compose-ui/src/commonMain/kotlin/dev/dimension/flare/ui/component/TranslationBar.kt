package dev.dimension.flare.ui.component

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import dev.dimension.flare.common.SystemUtils
import dev.dimension.flare.ui.component.platform.PlatformCircularProgressIndicator
import dev.dimension.flare.ui.component.platform.PlatformIcon
import dev.dimension.flare.ui.component.platform.PlatformText
import dev.dimension.flare.ui.component.status.StatusComponentDefaults
import dev.dimension.flare.ui.model.ClickContext
import dev.dimension.flare.ui.model.TranslationBarState
import dev.dimension.flare.ui.model.onClicked
import dev.dimension.flare.ui.strings.ComposeUiString
import dev.dimension.flare.ui.strings.composeString
import dev.dimension.flare.ui.theme.PlatformTheme

private val TranslationBarShape = RoundedCornerShape(6.dp)
private val TranslationBarIconSize = 13.dp
private val TranslationBarAndroidLoaderSize = 16.dp
private val TranslationBarDesktopLoaderSize = 14.dp
private const val TranslationBarTransitionFadeInMs = 160
private const val TranslationBarTransitionFadeOutMs = 120

/**
 * Compact, leading-aligned translation affordance bar rendered for a [TranslationBarState].
 */
@Composable
public fun TranslationBar(
    state: TranslationBarState,
    modifier: Modifier = Modifier,
) {
    val uriHandler = LocalUriHandler.current
    TranslationBar(
        state = state,
        onClick = { state.clickEvent.onClicked(ClickContext(launcher = uriHandler::openUri)) },
        modifier = modifier,
    )
}

/**
 * Compact, leading-aligned translation affordance bar with an explicit [onClick] callback.
 */
@Composable
public fun TranslationBar(
    state: TranslationBarState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val status = state.status
    val isClickable = status != TranslationBarState.Status.Translating
    val interactionSource = remember(isClickable) { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val secondaryColor = StatusComponentDefaults.secondaryColor
    val primaryColor = PlatformTheme.colorScheme.primary
    val restrainedPrimary = lerp(secondaryColor, primaryColor, 0.86f)
    val actionColor = if (isHovered) primaryColor else restrainedPrimary
    val errorColor = PlatformTheme.colorScheme.error.copy(alpha = if (isHovered) 1f else 0.9f)
    val hoverHighlightColor by animateColorAsState(
        targetValue =
            if (isClickable && isHovered) {
                StatusComponentDefaults.contentColor.copy(alpha = 0.06f)
            } else {
                Color.Transparent
            },
        animationSpec = tween(durationMillis = TranslationBarTransitionFadeInMs),
        label = "TranslationBarHover",
    )

    val interactiveModifier =
        if (isClickable) {
            modifier
                .drawBehind {
                    if (hoverHighlightColor.alpha > 0f) {
                        val horizontalInset = 6.dp.toPx()
                        val cornerRadius = 6.dp.toPx()
                        drawRoundRect(
                            color = hoverHighlightColor,
                            topLeft = Offset(-horizontalInset, 0f),
                            size = Size(size.width + horizontalInset * 2, size.height),
                            cornerRadius = CornerRadius(cornerRadius, cornerRadius),
                        )
                    }
                }.clip(TranslationBarShape)
                .hoverable(interactionSource = interactionSource)
                .pointerHoverIcon(PointerIcon.Hand)
                .clickable(
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    role = Role.Button,
                    onClick = onClick,
                )
        } else {
            modifier
                .semantics(mergeDescendants = true) { disabled() }
                .pointerInput(Unit) {
                    detectTapGestures {}
                }
        }

    AnimatedContent(
        targetState = state,
        contentKey = { it.status },
        transitionSpec = {
            fadeIn(animationSpec = tween(TranslationBarTransitionFadeInMs)) togetherWith
                fadeOut(animationSpec = tween(TranslationBarTransitionFadeOutMs))
        },
        modifier = interactiveModifier.padding(vertical = 2.dp),
        label = "TranslationBarStatus",
    ) { currentState ->
        val currentStatus = currentState.status
        val label =
            translationBarLabel(
                state = currentState,
                secondaryColor = secondaryColor,
                actionColor = actionColor,
                errorColor = errorColor,
            )
        Row(
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (currentStatus) {
                TranslationBarState.Status.Translating -> {
                    PlatformCircularProgressIndicator(
                        modifier =
                            Modifier.size(
                                if (SystemUtils.isAndroid) {
                                    TranslationBarAndroidLoaderSize
                                } else {
                                    TranslationBarDesktopLoaderSize
                                },
                            ),
                        color = secondaryColor,
                    )
                }

                TranslationBarState.Status.Idle -> {
                    PlatformIcon(
                        imageVector = TranslationBarIcons.Translate,
                        contentDescription = null,
                        modifier = Modifier.size(TranslationBarIconSize),
                        tint = actionColor,
                    )
                }

                TranslationBarState.Status.Translated -> {
                    PlatformIcon(
                        imageVector = TranslationBarIcons.Translate,
                        contentDescription = null,
                        modifier = Modifier.size(TranslationBarIconSize),
                        tint = secondaryColor,
                    )
                }

                TranslationBarState.Status.Failed -> {
                    PlatformIcon(
                        imageVector = TranslationBarIcons.Warning,
                        contentDescription = null,
                        modifier = Modifier.size(TranslationBarIconSize),
                        tint = errorColor,
                    )
                }
            }
            PlatformText(
                text = label,
                style = PlatformTheme.typography.caption,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun translationBarLabel(
    state: TranslationBarState,
    secondaryColor: Color,
    actionColor: Color,
    errorColor: Color,
): AnnotatedString =
    when (state.status) {
        TranslationBarState.Status.Idle -> {
            buildAnnotatedString {
                withStyle(SpanStyle(color = actionColor)) {
                    append(composeString(ComposeUiString.translation_bar_show))
                }
            }
        }

        TranslationBarState.Status.Translating -> {
            buildAnnotatedString {
                withStyle(SpanStyle(color = secondaryColor)) {
                    append(composeString(ComposeUiString.translation_bar_translating))
                }
            }
        }

        TranslationBarState.Status.Translated -> {
            val prefix = translatedLabel(state.sourceLanguageDisplayName)
            val showOriginal = composeString(ComposeUiString.translation_bar_show_original)
            buildAnnotatedString {
                withStyle(SpanStyle(color = secondaryColor)) {
                    append(prefix)
                }
                withStyle(SpanStyle(color = secondaryColor.copy(alpha = secondaryColor.alpha * 0.55f))) {
                    append(" · ")
                }
                withStyle(SpanStyle(color = actionColor)) {
                    append(showOriginal)
                }
            }
        }

        TranslationBarState.Status.Failed -> {
            buildAnnotatedString {
                withStyle(SpanStyle(color = errorColor)) {
                    append(composeString(ComposeUiString.translation_bar_failed_retry))
                }
            }
        }
    }

@Composable
private fun translatedLabel(sourceLanguageDisplayName: String?): String =
    if (!sourceLanguageDisplayName.isNullOrBlank()) {
        composeString(ComposeUiString.translation_bar_translated_from, sourceLanguageDisplayName.trim())
    } else {
        composeString(ComposeUiString.translation_bar_translated_fallback)
    }

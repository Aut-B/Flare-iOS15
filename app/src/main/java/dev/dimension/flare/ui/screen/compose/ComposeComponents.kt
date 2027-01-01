package dev.dimension.flare.ui.screen.compose

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.content.ReceiveContentListener
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupProperties
import compose.icons.FontAwesomeIcons
import compose.icons.fontawesomeicons.Regular
import compose.icons.fontawesomeicons.Solid
import compose.icons.fontawesomeicons.regular.Clock
import compose.icons.fontawesomeicons.solid.CaretDown
import compose.icons.fontawesomeicons.solid.Check
import compose.icons.fontawesomeicons.solid.Eye
import compose.icons.fontawesomeicons.solid.EyeSlash
import compose.icons.fontawesomeicons.solid.Plus
import compose.icons.fontawesomeicons.solid.TriangleExclamation
import compose.icons.fontawesomeicons.solid.Xmark
import dev.dimension.flare.R
import dev.dimension.flare.data.model.PostActionStyle
import dev.dimension.flare.ui.component.FAIcon
import dev.dimension.flare.ui.component.FlareDropdownMenu
import dev.dimension.flare.ui.component.LocalTimelineAppearance
import dev.dimension.flare.ui.component.NetworkImage
import dev.dimension.flare.ui.component.adaptiveComposeContainerColor
import dev.dimension.flare.ui.component.isDarkComposeSurface
import dev.dimension.flare.ui.component.status.CommonStatusComponent
import dev.dimension.flare.ui.component.status.LocalStatusBackgroundColor
import dev.dimension.flare.ui.component.status.StatusComponentDefaults
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.toUiImage
import kotlinx.collections.immutable.ImmutableList

private val ComposeSectionEnter = fadeIn() + expandVertically(expandFrom = Alignment.Top)
private val ComposeSectionExit = fadeOut() + shrinkVertically(shrinkTowards = Alignment.Top)

internal fun composeCharacterProgress(
    remaining: Int,
    maxLength: Int?,
): Float? {
    if (maxLength == null || maxLength <= 0) return null
    return ((maxLength - remaining).toFloat() / maxLength.toFloat()).coerceIn(0f, 1f)
}

@Composable
internal fun ComposeCharacterCounter(
    remaining: Int,
    maxLength: Int?,
    modifier: Modifier = Modifier,
) {
    val isWarning = remaining <= 20
    val progress = composeCharacterProgress(remaining = remaining, maxLength = maxLength)
    val trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    val arcColor =
        if (isWarning) {
            MaterialTheme.colorScheme.error
        } else {
            MaterialTheme.colorScheme.primary
        }
    val textColor =
        if (isWarning) {
            MaterialTheme.colorScheme.error
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        }

    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (progress != null) {
            Canvas(modifier = Modifier.size(18.dp)) {
                val strokeWidthPx = 2.dp.toPx()
                val inset = strokeWidthPx / 2f
                val arcTopLeft = Offset(inset, inset)
                val arcSize = Size(size.width - strokeWidthPx, size.height - strokeWidthPx)
                val stroke = Stroke(width = strokeWidthPx, cap = StrokeCap.Round)
                drawArc(
                    color = trackColor,
                    startAngle = 0f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = arcTopLeft,
                    size = arcSize,
                    style = stroke,
                )
                if (progress > 0f) {
                    drawArc(
                        color = arcColor,
                        startAngle = -90f,
                        sweepAngle = 360f * progress,
                        useCenter = false,
                        topLeft = arcTopLeft,
                        size = arcSize,
                        style = stroke,
                    )
                }
            }
        }
        Text(
            text = remaining.toString(),
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            color = textColor,
        )
    }
}

@Composable
internal fun ComposeCwCard(
    visible: Boolean,
    textFieldState: TextFieldState,
    keyboardOptions: KeyboardOptions,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
    onDismiss: (() -> Unit)? = null,
    onFocusChanged: ((Boolean) -> Unit)? = null,
    onReturnToContent: (() -> Unit)? = null,
) {
    AnimatedVisibility(
        visible = visible,
        enter = ComposeSectionEnter,
        exit = ComposeSectionExit,
        modifier = modifier,
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.42f),
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .padding(
                            start = 14.dp,
                            end = if (onDismiss != null) 4.dp else 14.dp,
                            top = 4.dp,
                            bottom = 4.dp,
                        ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FAIcon(
                    imageVector = FontAwesomeIcons.Solid.TriangleExclamation,
                    contentDescription = null,
                    height = 15.dp,
                    tint = MaterialTheme.colorScheme.error,
                )
                BasicTextField(
                    state = textFieldState,
                    keyboardOptions = keyboardOptions.copy(imeAction = ImeAction.Next),
                    onKeyboardAction = { performDefaultAction ->
                        onReturnToContent?.invoke() ?: performDefaultAction()
                    },
                    lineLimits = TextFieldLineLimits.SingleLine,
                    textStyle =
                        MaterialTheme.typography.bodyMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface,
                        ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.error),
                    modifier =
                        Modifier
                            .weight(1f)
                            .focusRequester(focusRequester)
                            .onFocusChanged { onFocusChanged?.invoke(it.isFocused) },
                    decorator = { innerTextField ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (textFieldState.text.isEmpty()) {
                                Text(
                                    text = stringResource(id = R.string.compose_content_warning_hint),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            innerTextField()
                        }
                    },
                )
                if (onDismiss != null) {
                    IconButton(onClick = onDismiss) {
                        FAIcon(
                            imageVector = FontAwesomeIcons.Solid.Xmark,
                            contentDescription = stringResource(id = R.string.compose_disable_content_warning),
                            height = 13.dp,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ComposeMediaStrip(
    medias: ImmutableList<MediaData>,
    enableAltText: Boolean,
    altTextMaxLength: Int,
    canSensitive: Boolean,
    isMediaSensitive: Boolean,
    keyboardOptions: KeyboardOptions,
    attachmentReceiver: ReceiveContentListener,
    onRemoveMedia: (android.net.Uri) -> Unit,
    onSensitiveChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val editAltTextLabel = stringResource(R.string.compose_edit_alt_text)
    AnimatedVisibility(
        visible = medias.isNotEmpty(),
        enter = ComposeSectionEnter,
        exit = ComposeSectionExit,
        modifier = modifier,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .contentReceiver(attachmentReceiver),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                medias.forEach { media ->
                    key(media.uri) {
                        val hasAltText = media.textState.text.isNotBlank()
                        val mediaDescription =
                            media.textState.text
                                .toString()
                                .takeIf { it.isNotBlank() }
                                ?: stringResource(
                                    id =
                                        if (media.isVideo) {
                                            R.string.compose_video_no_alt
                                        } else {
                                            R.string.compose_image_no_alt
                                        },
                                )
                        var showEditDialog by rememberSaveable(media.uri.toString()) { mutableStateOf(false) }

                        Box(
                            modifier =
                                Modifier
                                    .size(width = 128.dp, height = 112.dp)
                                    .clip(RoundedCornerShape(20.dp)),
                        ) {
                            NetworkImage(
                                model = media.url.toUiImage(),
                                contentDescription = mediaDescription,
                                modifier = Modifier.matchParentSize(),
                            )
                            if (enableAltText) {
                                Surface(
                                    onClick = { showEditDialog = true },
                                    modifier =
                                        Modifier
                                            .align(Alignment.BottomStart)
                                            .padding(8.dp)
                                            .semantics { contentDescription = editAltTextLabel },
                                    shape = CircleShape,
                                    color =
                                        if (hasAltText) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            Color.Black.copy(alpha = 0.78f)
                                        },
                                    contentColor =
                                        if (hasAltText) {
                                            MaterialTheme.colorScheme.onPrimary
                                        } else {
                                            Color.White
                                        },
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        if (hasAltText) {
                                            FAIcon(
                                                imageVector = FontAwesomeIcons.Solid.Check,
                                                contentDescription = null,
                                                height = 10.dp,
                                            )
                                        }
                                        Text(
                                            text = if (hasAltText) "ALT" else stringResource(id = R.string.compose_alt_add),
                                            style = MaterialTheme.typography.labelSmallEmphasized,
                                        )
                                    }
                                }
                            }
                            IconButton(
                                onClick = { onRemoveMedia(media.uri) },
                                modifier = Modifier.align(Alignment.TopEnd),
                            ) {
                                Box(
                                    modifier =
                                        Modifier
                                            .size(28.dp)
                                            .clip(CircleShape)
                                            .background(Color.Black.copy(alpha = 0.68f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    FAIcon(
                                        imageVector = FontAwesomeIcons.Solid.Xmark,
                                        contentDescription = stringResource(id = R.string.compose_remove_media),
                                        height = 12.dp,
                                        tint = Color.White,
                                    )
                                }
                            }
                        }

                        if (showEditDialog) {
                            AlertDialog(
                                onDismissRequest = { showEditDialog = false },
                                confirmButton = {
                                    TextButton(onClick = { showEditDialog = false }) {
                                        Text(stringResource(android.R.string.ok))
                                    }
                                },
                                icon = {
                                    NetworkImage(
                                        model = media.url.toUiImage(),
                                        contentDescription = mediaDescription,
                                        modifier =
                                            Modifier
                                                .size(128.dp)
                                                .clip(RoundedCornerShape(16.dp)),
                                    )
                                },
                                title = {
                                    Text(text = stringResource(id = R.string.media_alt_text))
                                },
                                text = {
                                    OutlinedTextField(
                                        state = media.textState,
                                        keyboardOptions = keyboardOptions,
                                        trailingIcon = {
                                            val remainingLength = altTextMaxLength - media.textState.text.length
                                            Text(
                                                text = remainingLength.toString(),
                                                color =
                                                    if (remainingLength > 10) {
                                                        MaterialTheme.colorScheme.onSurfaceVariant
                                                    } else {
                                                        MaterialTheme.colorScheme.error
                                                    },
                                            )
                                        },
                                    )
                                },
                            )
                        }
                    }
                }
            }

            if (canSensitive) {
                ToggleButton(
                    checked = isMediaSensitive,
                    onCheckedChange = onSensitiveChanged,
                    shapes =
                        ToggleButtonShapes(
                            shape = CircleShape,
                            pressedShape = RoundedCornerShape(12.dp),
                            checkedShape = RoundedCornerShape(10.dp),
                        ),
                    colors =
                        ToggleButtonDefaults.colors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            checkedContainerColor = MaterialTheme.colorScheme.errorContainer,
                            checkedContentColor = MaterialTheme.colorScheme.onErrorContainer,
                        ),
                    border =
                        if (isMediaSensitive) {
                            null
                        } else {
                            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    FAIcon(
                        imageVector =
                            if (isMediaSensitive) {
                                FontAwesomeIcons.Solid.EyeSlash
                            } else {
                                FontAwesomeIcons.Solid.Eye
                            },
                        contentDescription = null,
                        height = 14.dp,
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(id = R.string.compose_media_sensitive),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
}

@Composable
internal fun ComposePollCard(
    visible: Boolean,
    allowsMultiple: Boolean,
    pollSingleChoice: Boolean,
    isSupported: Boolean,
    canAddPollOption: Boolean,
    options: ImmutableList<TextFieldState>,
    expiredAt: PollExpiration,
    showExpirationMenu: Boolean,
    keyboardOptions: KeyboardOptions,
    onSelectSingleChoice: (Boolean) -> Unit,
    onAddOption: () -> Unit,
    onRemoveOption: (Int) -> Unit,
    onShowExpirationMenu: (Boolean) -> Unit,
    onSelectExpiration: (PollExpiration) -> Unit,
    modifier: Modifier = Modifier,
    isDialog: Boolean = false,
    autoFocusFirstOption: Boolean = false,
    onDidAutoFocusFirstOption: (() -> Unit)? = null,
    onReturnToContent: (() -> Unit)? = null,
) {
    val isDark = MaterialTheme.colorScheme.isDarkComposeSurface()
    val canvasColor = adaptiveComposeContainerColor(isDialog)
    val cardColor =
        when {
            !isDark -> MaterialTheme.colorScheme.surfaceContainerLow
            isDialog -> MaterialTheme.colorScheme.surfaceContainerLow
            else -> MaterialTheme.colorScheme.surfaceContainerHigh
        }
    val fieldColor = canvasColor
    val expirationDurationLabel = stringResource(id = expiredAt.textId)
    val expirationAccessibilityLabel =
        stringResource(
            id = R.string.compose_poll_expiration_at,
            expirationDurationLabel,
        )
    val requesterCache = remember { mutableMapOf<TextFieldState, FocusRequester>() }
    val optionFocusRequesters =
        remember(options) {
            options.map { state -> requesterCache[state] ?: FocusRequester() }
        }
    SideEffect {
        requesterCache.clear()
        options.forEachIndexed { index, state ->
            requesterCache[state] = optionFocusRequesters[index]
        }
    }
    var pendingFocusOptionIndex by remember { mutableStateOf<Int?>(null) }
    var focusedOption by remember { mutableStateOf<TextFieldState?>(null) }
    var removeButtonFocusedOption by remember { mutableStateOf<TextFieldState?>(null) }
    LaunchedEffect(visible) {
        if (!visible) {
            pendingFocusOptionIndex = null
            focusedOption = null
            removeButtonFocusedOption = null
        }
    }

    AnimatedVisibility(
        visible = visible,
        enter = ComposeSectionEnter,
        exit = ComposeSectionExit,
        modifier = modifier,
    ) {
        LaunchedEffect(autoFocusFirstOption) {
            if (autoFocusFirstOption) {
                optionFocusRequesters.firstOrNull()?.requestFocus()
                onDidAutoFocusFirstOption?.invoke()
            }
        }
        LaunchedEffect(pendingFocusOptionIndex, options.size) {
            val targetIndex = pendingFocusOptionIndex ?: return@LaunchedEffect
            if (targetIndex in optionFocusRequesters.indices) {
                optionFocusRequesters[targetIndex].requestFocus()
                pendingFocusOptionIndex = null
            }
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = cardColor,
            border =
                if (cardColor == canvasColor) {
                    BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                } else {
                    null
                },
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (allowsMultiple) {
                    val toggleColors =
                        ToggleButtonDefaults.colors(
                            containerColor = fieldColor,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            checkedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                            checkedContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
                    ) {
                        ToggleButton(
                            checked = pollSingleChoice,
                            onCheckedChange = { if (it) onSelectSingleChoice(true) },
                            shapes = ButtonGroupDefaults.connectedLeadingButtonShapes(),
                            colors = toggleColors,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            modifier = Modifier.heightIn(min = 36.dp),
                        ) {
                            Text(
                                text = stringResource(id = R.string.compose_poll_single_choice),
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        ToggleButton(
                            checked = !pollSingleChoice,
                            onCheckedChange = { if (it) onSelectSingleChoice(false) },
                            shapes = ButtonGroupDefaults.connectedTrailingButtonShapes(),
                            colors = toggleColors,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            modifier = Modifier.heightIn(min = 36.dp),
                        ) {
                            Text(
                                text = stringResource(id = R.string.compose_poll_multiple_choice),
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                if (!isSupported) {
                    Text(
                        text = stringResource(R.string.compose_poll_unsupported_accounts),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap)) {
                    options.forEachIndexed { index, textFieldState ->
                        key(textFieldState) {
                            val shape =
                                when {
                                    options.size <= 1 -> {
                                        RoundedCornerShape(14.dp)
                                    }

                                    index == 0 -> {
                                        RoundedCornerShape(
                                            topStart = 14.dp,
                                            topEnd = 14.dp,
                                            bottomStart = 4.dp,
                                            bottomEnd = 4.dp,
                                        )
                                    }

                                    index == options.lastIndex -> {
                                        RoundedCornerShape(
                                            topStart = 4.dp,
                                            topEnd = 4.dp,
                                            bottomStart = 14.dp,
                                            bottomEnd = 14.dp,
                                        )
                                    }

                                    else -> {
                                        RoundedCornerShape(4.dp)
                                    }
                                }
                            val canRemove = index > 1
                            val isLastOption = index == options.lastIndex
                            val canAdvanceInPoll = !isLastOption || canAddPollOption
                            val optionFocusRequester = optionFocusRequesters[index]
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = shape,
                                color = fieldColor,
                            ) {
                                Row(
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .heightIn(min = 46.dp)
                                            .padding(
                                                start = 14.dp,
                                                end = if (canRemove) 4.dp else 14.dp,
                                                top = 4.dp,
                                                bottom = 4.dp,
                                            ),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    BasicTextField(
                                        state = textFieldState,
                                        keyboardOptions =
                                            keyboardOptions.copy(
                                                imeAction =
                                                    if (canAdvanceInPoll || onReturnToContent != null) {
                                                        ImeAction.Next
                                                    } else {
                                                        ImeAction.Done
                                                    },
                                            ),
                                        onKeyboardAction = { performDefaultAction ->
                                            val currentIndex = options.indexOf(textFieldState)
                                            if (currentIndex < 0) {
                                                return@BasicTextField
                                            }
                                            if (currentIndex + 1 < options.size) {
                                                optionFocusRequesters.getOrNull(currentIndex + 1)?.requestFocus()
                                            } else if (canAddPollOption) {
                                                pendingFocusOptionIndex = options.size
                                                onAddOption()
                                            } else {
                                                onReturnToContent?.invoke() ?: performDefaultAction()
                                            }
                                        },
                                        lineLimits = TextFieldLineLimits.SingleLine,
                                        textStyle =
                                            MaterialTheme.typography.bodyMedium.copy(
                                                color = MaterialTheme.colorScheme.onSurface,
                                            ),
                                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                        modifier =
                                            Modifier
                                                .weight(1f)
                                                .focusRequester(optionFocusRequester)
                                                .onFocusChanged { focusState ->
                                                    if (focusState.isFocused) {
                                                        focusedOption = textFieldState
                                                    } else if (focusedOption === textFieldState) {
                                                        focusedOption = null
                                                    }
                                                },
                                        decorator = { innerTextField ->
                                            Box(contentAlignment = Alignment.CenterStart) {
                                                if (textFieldState.text.isEmpty()) {
                                                    Text(
                                                        text =
                                                            stringResource(
                                                                id = R.string.compose_poll_option_hint,
                                                                index + 1,
                                                            ),
                                                        style = MaterialTheme.typography.bodyMedium,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                                innerTextField()
                                            }
                                        },
                                    )
                                    if (canRemove) {
                                        IconButton(
                                            modifier =
                                                Modifier.onFocusChanged { focusState ->
                                                    if (focusState.isFocused) {
                                                        removeButtonFocusedOption = textFieldState
                                                    } else if (removeButtonFocusedOption === textFieldState) {
                                                        removeButtonFocusedOption = null
                                                    }
                                                },
                                            onClick = {
                                                val currentIndex = options.indexOf(textFieldState)
                                                if (currentIndex >= 0) {
                                                    val wasRowFocused =
                                                        focusedOption === textFieldState ||
                                                            removeButtonFocusedOption === textFieldState
                                                    if (wasRowFocused && currentIndex > 0) {
                                                        optionFocusRequesters.getOrNull(currentIndex - 1)?.requestFocus()
                                                    }
                                                    if (focusedOption === textFieldState) {
                                                        focusedOption = null
                                                    }
                                                    if (removeButtonFocusedOption === textFieldState) {
                                                        removeButtonFocusedOption = null
                                                    }
                                                    onRemoveOption(currentIndex)
                                                }
                                            },
                                        ) {
                                            FAIcon(
                                                imageVector = FontAwesomeIcons.Solid.Xmark,
                                                contentDescription =
                                                    stringResource(
                                                        id = R.string.compose_remove_poll_option,
                                                        index + 1,
                                                    ),
                                                height = 13.dp,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    if (canAddPollOption) {
                        TextButton(
                            onClick = {
                                pendingFocusOptionIndex = options.size
                                onAddOption()
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            modifier = Modifier.heightIn(min = 36.dp),
                        ) {
                            FAIcon(
                                imageVector = FontAwesomeIcons.Solid.Plus,
                                contentDescription = null,
                                height = 12.dp,
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(id = R.string.compose_add_poll_option),
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    } else {
                        Spacer(modifier = Modifier.width(1.dp))
                    }

                    Box {
                        Surface(
                            onClick = { onShowExpirationMenu(true) },
                            shape = CircleShape,
                            color = fieldColor,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier =
                                Modifier
                                    .minimumInteractiveComponentSize()
                                    .semantics { contentDescription = expirationAccessibilityLabel },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                FAIcon(
                                    imageVector = FontAwesomeIcons.Regular.Clock,
                                    contentDescription = null,
                                    height = 13.dp,
                                )
                                Text(
                                    text = expirationDurationLabel,
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                )
                                FAIcon(
                                    imageVector = FontAwesomeIcons.Solid.CaretDown,
                                    contentDescription = null,
                                    height = 10.dp,
                                )
                            }
                        }
                        FlareDropdownMenu(
                            expanded = showExpirationMenu,
                            onDismissRequest = { onShowExpirationMenu(false) },
                            properties = PopupProperties(focusable = false),
                        ) {
                            PollExpiration.entries.forEach { expiration ->
                                val isSelected = expiration == expiredAt
                                DropdownMenuItem(
                                    onClick = {
                                        onSelectExpiration(expiration)
                                        onShowExpirationMenu(false)
                                    },
                                    text = {
                                        Text(text = stringResource(id = expiration.textId))
                                    },
                                    trailingIcon =
                                        if (isSelected) {
                                            {
                                                FAIcon(
                                                    imageVector = FontAwesomeIcons.Solid.Check,
                                                    contentDescription = null,
                                                    height = 14.dp,
                                                )
                                            }
                                        } else {
                                            null
                                        },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ComposeReplyCard(
    post: UiTimelineV2.Post,
    modifier: Modifier = Modifier,
) {
    val containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = containerColor,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
    ) {
        CompositionLocalProvider(
            LocalStatusBackgroundColor provides containerColor,
            LocalTimelineAppearance provides
                LocalTimelineAppearance.current.copy(
                    showMedia = false,
                    expandMediaSize = false,
                    showLinkPreview = false,
                    postActionStyle = PostActionStyle.Hidden,
                ),
        ) {
            CommonStatusComponent(
                item = post,
                modifier =
                    Modifier
                        .padding(StatusComponentDefaults.quotePadding)
                        .fillMaxWidth(),
                isQuote = true,
                isClickable = false,
            )
        }
    }
}

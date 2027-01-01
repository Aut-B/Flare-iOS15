package dev.dimension.flare.ui.screen.compose

import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.content.contentReceiver
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import compose.icons.FontAwesomeIcons
import compose.icons.fontawesomeicons.Solid
import compose.icons.fontawesomeicons.solid.CaretDown
import compose.icons.fontawesomeicons.solid.Check
import compose.icons.fontawesomeicons.solid.FaceSmile
import compose.icons.fontawesomeicons.solid.SquarePollHorizontal
import compose.icons.fontawesomeicons.solid.TriangleExclamation
import dev.dimension.flare.R
import dev.dimension.flare.common.FileItem
import dev.dimension.flare.common.InAppNotification
import dev.dimension.flare.common.Message
import dev.dimension.flare.data.datasource.microblog.ComposeConfig
import dev.dimension.flare.data.datasource.microblog.ComposeData
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.ui.component.AboveAnchorPopupPositionProvider
import dev.dimension.flare.ui.component.AdaptiveFullScreenDialogScaffold
import dev.dimension.flare.ui.component.ComposeReplyRestrictionMenu
import dev.dimension.flare.ui.component.EmojiPicker
import dev.dimension.flare.ui.component.EmojiPickerDismissAction
import dev.dimension.flare.ui.component.EmojiPickerExpandedStyle
import dev.dimension.flare.ui.component.EmojiPickerState
import dev.dimension.flare.ui.component.FAIcon
import dev.dimension.flare.ui.component.FlareDropdownMenu
import dev.dimension.flare.ui.component.LocalFullScreenDialogOverlayHost
import dev.dimension.flare.ui.component.adaptiveComposeContainerColor
import dev.dimension.flare.ui.component.platform.LocalWindowSizeClass
import dev.dimension.flare.ui.component.platform.WindowSizeClass
import dev.dimension.flare.ui.component.rememberEmojiPickerState
import dev.dimension.flare.ui.component.status.StatusVisibilityComponent
import dev.dimension.flare.ui.model.UiEmoji
import dev.dimension.flare.ui.model.UiState
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.contentPostOrNull
import dev.dimension.flare.ui.model.map
import dev.dimension.flare.ui.model.mapNotNull
import dev.dimension.flare.ui.model.onError
import dev.dimension.flare.ui.model.onSuccess
import dev.dimension.flare.ui.model.takeSuccess
import dev.dimension.flare.ui.presenter.compose.ComposePresenter
import dev.dimension.flare.ui.presenter.compose.ComposeStatus
import dev.dimension.flare.ui.presenter.invoke
import dev.dimension.flare.ui.theme.FlareTheme
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import moe.tlaster.precompose.molecule.producePresenter
import org.koin.compose.koinInject
import java.util.Locale
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

@Composable
fun ShortcutComposeRoute(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    initialText: String = "",
    initialCursorPosition: Int = initialText.length,
    initialMedias: ImmutableList<Uri> = persistentListOf(),
) {
    FlareTheme {
        val isExpandedLayout = LocalWindowSizeClass.current != WindowSizeClass.Compact
        CompositionLocalProvider(
            LocalContentColor provides MaterialTheme.colorScheme.onSurface,
        ) {
            val containerModifier =
                modifier
                    .fillMaxSize()
                    .then(
                        if (isExpandedLayout) {
                            Modifier
                                .background(Color.Black.copy(alpha = 0.32f))
                                .safeDrawingPadding()
                                .padding(24.dp)
                        } else {
                            Modifier
                        },
                    )
            Box(
                modifier = containerModifier,
                contentAlignment = Alignment.Center,
            ) {
                ComposeScreen(
                    onBack = onBack,
                    accountType = null,
                    initialText = initialText,
                    initialCursorPosition = initialCursorPosition,
                    initialMedias = initialMedias,
                    modifier = if (isExpandedLayout) Modifier else Modifier.fillMaxSize(),
                )
            }
        }
    }
}

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalFoundationApi::class,
)
@Composable
internal fun ComposeScreen(
    onBack: () -> Unit,
    accountType: AccountType?,
    modifier: Modifier = Modifier,
    status: ComposeStatus? = null,
    draftGroupId: String? = null,
    onOpenDraftBox: (() -> Unit)? = null,
    initialText: String = "",
    initialCursorPosition: Int = initialText.length,
    initialMedias: ImmutableList<Uri> = persistentListOf(),
) {
    val appContext = LocalContext.current.applicationContext
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val windowInfo = LocalWindowInfo.current
    val isExpandedLayout = LocalWindowSizeClass.current != WindowSizeClass.Compact
    val state by producePresenter(key = "compose") {
        composePresenter(
            context = appContext,
            accountType = accountType,
            status = status,
            draftGroupId = draftGroupId,
            initialText = initialText,
            initialCursorPosition = initialCursorPosition,
            initialMedias = initialMedias,
        )
    }
    var showCloseConfirmDialog by rememberSaveable { mutableStateOf(false) }
    val emojiPickerState = rememberEmojiPickerState()
    val notification = koinInject<InAppNotification>()
    val mediaPickerController =
        rememberComposeMediaPickerController(
            onAddMedia = { uris ->
                state.mediaState.onSuccess {
                    it.addMedia(uris)
                }
            },
            onError = { error ->
                notification.onError(Message.Compose, error)
            },
        )
    val overlayHost = LocalFullScreenDialogOverlayHost.current
    val focusRequester = remember { FocusRequester() }
    val contentWarningFocusRequester = remember { FocusRequester() }
    var isContentWarningFocused by remember { mutableStateOf(false) }
    var shouldFocusFirstPollOption by remember { mutableStateOf(false) }
    var isClosing by remember { mutableStateOf(false) }
    var wasEmojiMenuVisible by remember { mutableStateOf(false) }
    var emojiInsertedInSession by remember { mutableStateOf(false) }
    var restoreContentWarningFocusOnEmojiClose by remember { mutableStateOf(false) }
    val isOverlayDismissing = overlayHost?.isDismissing == true
    val cwEnabled = state.contentWarningState.takeSuccess()?.enabled == true
    LaunchedEffect(state.showEmojiMenu) {
        if (state.showEmojiMenu) {
            wasEmojiMenuVisible = true
            emojiInsertedInSession = false
            restoreContentWarningFocusOnEmojiClose = isContentWarningFocused && cwEnabled
            return@LaunchedEffect
        }
        emojiPickerState.reset()
        if (!wasEmojiMenuVisible) {
            return@LaunchedEffect
        }
        wasEmojiMenuVisible = false
        val restoreContentWarningFocus =
            restoreContentWarningFocusOnEmojiClose && !emojiInsertedInSession && cwEnabled
        restoreContentWarningFocusOnEmojiClose = false
        emojiInsertedInSession = false
        if (isClosing || showCloseConfirmDialog || overlayHost?.isDismissing == true) {
            return@LaunchedEffect
        }
        // Wait until the ModalBottomSheet / Popup window detaches and the host window regains
        // window focus; otherwise Android's InputMethodManager silently drops showSoftInput().
        if (!windowInfo.isWindowFocused) {
            withTimeoutOrNull(500L) {
                snapshotFlow { windowInfo.isWindowFocused }.first { it }
            }
        }
        withFrameNanos { }
        if (isClosing || showCloseConfirmDialog || overlayHost?.isDismissing == true) {
            return@LaunchedEffect
        }
        if (restoreContentWarningFocus) {
            contentWarningFocusRequester.requestFocus()
        } else {
            focusRequester.requestFocus()
        }
        keyboardController?.show()
    }
    LaunchedEffect(isOverlayDismissing) {
        if (isOverlayDismissing) {
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
        }
    }
    DisposableEffect(keyboardController) {
        onDispose {
            keyboardController?.hide()
        }
    }
    val hostedByOverlay = remember(overlayHost) { overlayHost?.overlayContent != null }
    LaunchedEffect(cwEnabled) {
        if (hostedByOverlay && overlayHost != null && !overlayHost.isInputFocusReady && !overlayHost.isDismissing) {
            withTimeoutOrNull(1_500L) {
                snapshotFlow {
                    overlayHost.isInputFocusReady ||
                        overlayHost.isDismissing ||
                        overlayHost.overlayContent == null
                }.first { it }
            }
        }
        if (isClosing ||
            showCloseConfirmDialog ||
            (hostedByOverlay && (overlayHost?.isDismissing == true || overlayHost?.isInputFocusReady != true))
        ) {
            return@LaunchedEffect
        }
        if (cwEnabled) {
            contentWarningFocusRequester.requestFocus()
        } else {
            focusRequester.requestFocus()
        }
    }

    val closeCompose: () -> Unit = {
        isClosing = true
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        onBack()
    }
    val requestCloseConfirm: () -> Unit = {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        showCloseConfirmDialog = true
    }
    val handleDismiss: () -> Unit = {
        if (state.hasTextContent) {
            requestCloseConfirm()
        } else {
            closeCompose()
        }
    }
    BackHandler(state.hasTextContent && !isOverlayDismissing && !isClosing) {
        requestCloseConfirm()
    }

    val selectedProfiles =
        state.state.selectedUsers
            .takeSuccess()
            ?.mapNotNull { it.takeSuccess() }
            .orEmpty()
    val allAccounts =
        state.state.accountUsers
            .takeSuccess()
            ?.mapNotNull { it.takeSuccess() }
            .orEmpty()
    val hasAccounts = allAccounts.isNotEmpty()
    val canSwitchAccounts = allAccounts.size > 1 || (hasAccounts && selectedProfiles.isEmpty())
    val containerColor = adaptiveComposeContainerColor(isDialog = isExpandedLayout)
    val contextTitleRes =
        when (state.state.composeStatus) {
            is ComposeStatus.VVOComment -> R.string.compose_vvo_comment_title
            is ComposeStatus.Quote -> R.string.compose_quote_title
            is ComposeStatus.Reply -> R.string.compose_reply_title
            null -> null
        }
    val accountSelectorBar: (@Composable () -> Unit)? =
        if (hasAccounts) {
            {
                ComposeAccountSelectorBar(
                    accounts = allAccounts,
                    selectedProfiles = selectedProfiles,
                    expanded = state.showAccountSelectMenu,
                    canSwitchAccounts = canSwitchAccounts,
                    badgeBackgroundColor = containerColor,
                    onExpandedChange = state::setShowAccountSelectMenu,
                    onToggleAccount = state.state::selectAccount,
                )
            }
        } else {
            null
        }

    AdaptiveFullScreenDialogScaffold(
        modifier = modifier,
        isDialog = isExpandedLayout,
        containerColor = containerColor,
        title =
            if (contextTitleRes != null) {
                {
                    Text(
                        text = stringResource(id = contextTitleRes),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.semantics { heading() },
                    )
                }
            } else {
                accountSelectorBar
            },
        subtitle = if (contextTitleRes != null) accountSelectorBar else null,
        onDismiss = handleDismiss,
        secondaryAction = {
            if (onOpenDraftBox != null && state.state.showDraft) {
                TextButton(
                    onClick = onOpenDraftBox,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text(
                        text = stringResource(id = R.string.draft_box_title),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        primaryAction = {
            Button(
                onClick = {
                    state.send {
                        closeCompose()
                    }
                },
                enabled = state.canSend,
                shape = CircleShape,
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                modifier = Modifier.heightIn(min = 40.dp),
            ) {
                Text(text = stringResource(id = R.string.compose_post))
            }
        },
        bottomBarLeading = {
            state.mediaState.onSuccess { mediaState ->
                if (mediaState.enabled) {
                    ComposeMediaPickerButton(
                        enabled = state.canMedia,
                        remainingCount = mediaState.remainingCount,
                        controller = mediaPickerController,
                    )
                }
            }

            state.pollState.takeIf { it.isSupported || it.enabled }?.let { pollState ->
                IconButton(
                    onClick = {
                        if (pollState.enabled) {
                            shouldFocusFirstPollOption = false
                            if (!isContentWarningFocused) {
                                focusRequester.requestFocus()
                            }
                        } else {
                            shouldFocusFirstPollOption = true
                        }
                        pollState.togglePoll()
                    },
                    enabled = state.canPoll,
                ) {
                    FAIcon(
                        imageVector = FontAwesomeIcons.Solid.SquarePollHorizontal,
                        contentDescription =
                            stringResource(
                                id =
                                    if (pollState.enabled) {
                                        R.string.compose_disable_poll
                                    } else {
                                        R.string.compose_enable_poll
                                    },
                            ),
                        height = 18.dp,
                    )
                }
            }

            state.state.visibilityState.onSuccess { visibilityState ->
                val visibilityName = stringResource(id = visibilityState.visibility.localName)
                val changeVisibilityLabel = stringResource(R.string.compose_change_visibility, visibilityName)
                Box {
                    IconButton(
                        onClick = { visibilityState.showVisibilityMenu() },
                        modifier =
                            Modifier.semantics {
                                contentDescription = changeVisibilityLabel
                                stateDescription = visibilityName
                            },
                    ) {
                        Box(modifier = Modifier.clearAndSetSemantics {}) {
                            StatusVisibilityComponent(
                                visibility = visibilityState.visibility,
                                iconHeight = 18.dp,
                            )
                        }
                    }
                    FlareDropdownMenu(
                        expanded = visibilityState.showVisibilityMenu,
                        onDismissRequest = { visibilityState.hideVisibilityMenu() },
                        properties = PopupProperties(focusable = false),
                    ) {
                        visibilityState.allVisibilities.forEach { visibility ->
                            val isSelected = visibility == visibilityState.visibility
                            DropdownMenuItem(
                                onClick = {
                                    visibilityState.setVisibility(visibility)
                                    visibilityState.hideVisibilityMenu()
                                },
                                modifier = Modifier.semantics { selected = isSelected },
                                text = {
                                    Column(
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                        horizontalAlignment = Alignment.Start,
                                    ) {
                                        Text(
                                            text = stringResource(id = visibility.localName),
                                            style = MaterialTheme.typography.bodyLarge,
                                        )
                                        Text(
                                            text = stringResource(id = visibility.localDescription),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                },
                                leadingIcon = {
                                    StatusVisibilityComponent(visibility = visibility)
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
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
            }

            state.state.replyRestriction?.let { restriction ->
                ComposeReplyRestrictionMenu(
                    restriction = restriction,
                    onSelect = state.state::setReplyRestriction,
                )
            }

            state.contentWarningState.onSuccess { cwState ->
                IconButton(
                    onClick = { cwState.toggle() },
                ) {
                    FAIcon(
                        imageVector = FontAwesomeIcons.Solid.TriangleExclamation,
                        contentDescription =
                            stringResource(
                                id =
                                    if (cwState.enabled) {
                                        R.string.compose_disable_content_warning
                                    } else {
                                        R.string.compose_enable_content_warning
                                    },
                            ),
                        height = 18.dp,
                    )
                }
            }

            state.state.emojiState.onSuccess { emojis ->
                AnimatedVisibility(emojis.size > 0) {
                    Box {
                        IconButton(
                            onClick = {
                                val nextVisible = !state.showEmojiMenu
                                if (nextVisible && !isExpandedLayout) {
                                    keyboardController?.hide()
                                }
                                state.setShowEmojiMenu(nextVisible)
                            },
                        ) {
                            FAIcon(
                                imageVector = FontAwesomeIcons.Solid.FaceSmile,
                                contentDescription =
                                    stringResource(
                                        id =
                                            if (state.showEmojiMenu) {
                                                R.string.compose_hide_emoji_picker
                                            } else {
                                                R.string.compose_show_emoji_picker
                                            },
                                    ),
                                height = 18.dp,
                            )
                        }
                        if (state.showEmojiMenu && isExpandedLayout) {
                            val density = LocalDensity.current
                            val positionProvider =
                                remember(density) {
                                    AboveAnchorPopupPositionProvider(
                                        verticalGapPx = with(density) { 8.dp.roundToPx() },
                                        windowMarginPx = with(density) { 12.dp.roundToPx() },
                                    )
                                }
                            Popup(
                                popupPositionProvider = positionProvider,
                                onDismissRequest = { state.setShowEmojiMenu(false) },
                                properties =
                                    PopupProperties(
                                        focusable = true,
                                        dismissOnBackPress = true,
                                        dismissOnClickOutside = true,
                                    ),
                            ) {
                                EmojiPicker(
                                    data = emojis.data,
                                    onEmojiSelected = { emoji ->
                                        emojiInsertedInSession = true
                                        state.selectEmoji(emoji)
                                    },
                                    accountType = emojis.accountType,
                                    pickerState = emojiPickerState,
                                    dismissAction =
                                        EmojiPickerDismissAction.Done {
                                            state.setShowEmojiMenu(false)
                                        },
                                    isExpandedLayout = true,
                                    expandedStyle = EmojiPickerExpandedStyle.Popover,
                                )
                            }
                        }
                    }
                }
            }

            state.languageState.onSuccess { languageState ->
                val languageLabel =
                    languageState.selectedLanguageName
                        .takeIf { it.isNotBlank() }
                        ?: stringResource(id = R.string.compose_language_fallback)
                Surface(
                    onClick = { languageState.setShowLanguagePicker(true) },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f),
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 4.dp).minimumInteractiveComponentSize(),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = languageLabel,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                        )
                        FAIcon(
                            imageVector = FontAwesomeIcons.Solid.CaretDown,
                            contentDescription = null,
                            height = 10.dp,
                        )
                    }
                }
            }
        },
        bottomBarTrailing = {
            state.remainingLength.onSuccess { remaining ->
                ComposeCharacterCounter(
                    remaining = remaining,
                    maxLength = state.maxTextLength,
                )
            }
        },
    ) {
        state.contentWarningState.onSuccess { cwState ->
            ComposeCwCard(
                visible = cwState.enabled,
                textFieldState = cwState.textFieldState,
                keyboardOptions = composeKeyboardOptions,
                focusRequester = contentWarningFocusRequester,
                onDismiss = { cwState.toggle() },
                onFocusChanged = { isContentWarningFocused = it },
                onReturnToContent = { focusRequester.requestFocus() },
            )
        }

        TextField(
            state = state.textFieldState,
            keyboardOptions = composeKeyboardOptions,
            lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 4),
            contentPadding = PaddingValues(0.dp),
            textStyle = MaterialTheme.typography.bodyLarge.copy(lineHeight = 26.sp),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .focusRequester(focusRequester = focusRequester)
                    .contentReceiver(state.imageReceiver),
            colors =
                TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    disabledIndicatorColor = Color.Transparent,
                    errorIndicatorColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
            placeholder = {
                Text(
                    text = stringResource(id = R.string.compose_hint),
                    style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 26.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                )
            },
        )

        state.mediaState.onSuccess { mediaState ->
            ComposeMediaStrip(
                medias = mediaState.medias,
                enableAltText = mediaState.enableAltText,
                altTextMaxLength = mediaState.altTextMaxLength,
                canSensitive = mediaState.canSensitive,
                isMediaSensitive = mediaState.isMediaSensitive,
                keyboardOptions = composeKeyboardOptions,
                attachmentReceiver = state.attachmentReceiver,
                onRemoveMedia = mediaState::removeMedia,
                onSensitiveChanged = mediaState::setMediaSensitive,
            )
        }

        state.pollState.let { pollState ->
            ComposePollCard(
                visible = pollState.enabled,
                allowsMultiple = pollState.allowsMultiple,
                pollSingleChoice = pollState.pollSingleChoice,
                isSupported = pollState.isSupported,
                canAddPollOption = pollState.canAddPollOption,
                options = pollState.options,
                expiredAt = pollState.expiredAt,
                showExpirationMenu = pollState.showExpirationMenu,
                keyboardOptions = composeKeyboardOptions,
                onSelectSingleChoice = pollState::setPollSingleChoice,
                onAddOption = pollState::addPollOption,
                onRemoveOption = pollState::removePollOption,
                onShowExpirationMenu = pollState::setShowExpirationMenu,
                onSelectExpiration = pollState::setExpiredAt,
                isDialog = isExpandedLayout,
                autoFocusFirstOption = shouldFocusFirstPollOption,
                onDidAutoFocusFirstOption = { shouldFocusFirstPollOption = false },
                onReturnToContent = { focusRequester.requestFocus() },
            )
        }

        state.state.replyState?.let { replyState ->
            replyState.onSuccess { replyPost ->
                val content = replyPost.contentPostOrNull()
                if (content != null) {
                    ComposeReplyCard(post = content)
                }
            }
        }
    }

    if (showCloseConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showCloseConfirmDialog = false },
            title = {
                Text(text = stringResource(id = R.string.compose_close_confirm_title))
            },
            text = {
                Text(text = stringResource(id = R.string.compose_close_confirm_message))
            },
            confirmButton = {
                Button(
                    onClick = {
                        state.saveDraft { dispatched ->
                            if (dispatched) {
                                showCloseConfirmDialog = false
                                closeCompose()
                            }
                        }
                    },
                ) {
                    Text(text = stringResource(id = R.string.compose_save_draft))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showCloseConfirmDialog = false
                        closeCompose()
                    },
                ) {
                    Text(text = stringResource(id = R.string.compose_close_discard))
                }
            },
        )
    }

    state.languageState.onSuccess { languageState ->
        if (languageState.showLanguagePicker) {
            AlertDialog(
                onDismissRequest = { languageState.setShowLanguagePicker(false) },
                text = {
                    LazyColumn {
                        items(languageState.allLanguage) { (locale, tag) ->
                            ListItem(
                                modifier = Modifier.clickable { languageState.selectLanguage(tag) },
                                trailingContent = {
                                    if (languageState.allowMultiple) {
                                        Checkbox(
                                            checked = languageState.selectedLanguage.contains(tag),
                                            onCheckedChange = { languageState.selectLanguage(tag) },
                                            enabled =
                                                languageState.canSelect ||
                                                    languageState.selectedLanguage.contains(tag),
                                        )
                                    } else {
                                        RadioButton(
                                            selected = languageState.selectedLanguage.contains(tag),
                                            onClick = { languageState.selectLanguage(tag) },
                                        )
                                    }
                                },
                                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                elevation = ListItemDefaults.elevation(),
                                content = { Text(locale.displayName) },
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { languageState.setShowLanguagePicker(false) }) {
                        Text(stringResource(android.R.string.ok))
                    }
                },
            )
        }
    }

    if (state.showEmojiMenu && !isExpandedLayout) {
        state.state.emojiState.onSuccess { emojis ->
            ComposeEmojiPickerSheet(
                emojis = emojis,
                pickerState = emojiPickerState,
                onEmojiSelected = { emoji ->
                    emojiInsertedInSession = true
                    state.selectEmoji(emoji)
                },
                onDismiss = { state.setShowEmojiMenu(false) },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ComposeEmojiPickerSheet(
    emojis: dev.dimension.flare.ui.model.EmojiData,
    pickerState: EmojiPickerState,
    onEmojiSelected: (UiEmoji) -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val sheetState =
        rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.PartiallyExpanded, SheetValue.Expanded),
        )
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        contentWindowInsets = { BottomSheetDefaults.modalWindowInsets.only(WindowInsetsSides.Top) },
    ) {
        EmojiPicker(
            data = emojis.data,
            onEmojiSelected = onEmojiSelected,
            accountType = emojis.accountType,
            pickerState = pickerState,
            dismissAction =
                EmojiPickerDismissAction.Done {
                    scope.launch {
                        try {
                            sheetState.hide()
                        } finally {
                            onDismiss()
                        }
                    }
                },
            isExpandedLayout = false,
            onRequestExpand = {
                scope.launch { sheetState.expand() }
            },
        )
    }
}

private val composeKeyboardOptions =
    KeyboardOptions(
        capitalization = KeyboardCapitalization.Sentences,
        keyboardType = KeyboardType.Text,
    )

@Composable
private fun composePresenter(
    context: Context,
    accountType: AccountType?,
    status: ComposeStatus? = null,
    draftGroupId: String? = null,
    initialText: String = "",
    initialCursorPosition: Int = initialText.length,
    initialMedias: ImmutableList<Uri> = persistentListOf(),
) = run {
    val state =
        remember(status, accountType, draftGroupId) {
            ComposePresenter(
                accountType = accountType,
                status = status,
                draftGroupId = draftGroupId,
                // 已经通过 initialText 预填了文案（转发评论），不要再叠加平台的引用文案。
                suppressInitialText = initialText.isNotEmpty(),
            )
        }.invoke()
    val textFieldState by remember {
        mutableStateOf(
            TextFieldState(
                initialText = initialText,
                initialSelection = TextRange(initialCursorPosition.coerceIn(0, initialText.length)),
            ),
        )
    }

    LaunchedEffect(textFieldState.text) {
        state.setText(textFieldState.text.toString())
    }

    val remainingLength: UiState<Int> =
        state.remainingLength
            ?.let { UiState.Success(it) }
            ?: UiState.Loading()
    val textConfig = state.composeConfig.takeSuccess()?.text
    val maxTextLength by
        produceState<Int?>(initialValue = null, key1 = textConfig) {
            if (textConfig == null) {
                value = null
            } else {
                textConfig.maxLength.collect { value = it }
            }
        }

    val pollState = pollPresenter(state.pollConfig)

    val mediaConfig by rememberUpdatedState(state.composeConfig.takeSuccess()?.media)
    val scope = rememberCoroutineScope()
    val notification = koinInject<InAppNotification>()
    val pollEnabled by rememberUpdatedState(pollState.enabled)
    val media =
        remember(context) {
            ComposeMediaState(
                context,
                { mediaConfig },
                initialMedias,
                scope,
                imagesAllowed = { !pollEnabled },
                onError = { notification.onError(Message.Compose, it) },
            )
        }
    DisposableEffect(media) { onDispose { media.close() } }
    val imageReceiver = remember(media) { ComposeImageReceiver(context, media) }
    val attachmentReceiver =
        remember(media) {
            ComposeImageReceiver(context, media) { text ->
                textFieldState.edit {
                    replace(selection.min, selection.max, text)
                }
            }
        }
    val mediaState =
        state.composeConfig
            .mapNotNull {
                it.media
            }.map {
                media
            }

    val mimeTypes = media.medias.map { item -> FileItem(context, item.uri).mimeType.orEmpty() }
    LaunchedEffect(mimeTypes) { state.setMediaMimeTypes(mimeTypes) }

    val contentWarningState =
        state.composeConfig
            .mapNotNull {
                it.contentWarning
            }.map {
                contentWarningPresenter()
            }

    val spoilerText =
        contentWarningState
            .takeSuccess()
            ?.takeIf { it.enabled }
            ?.textFieldState
            ?.text
            ?.toString()
    LaunchedEffect(spoilerText) { state.setSpoilerText(spoilerText) }

    val languageState =
        state.composeConfig
            .mapNotNull {
                it.language
            }.map {
                languageState(it)
            }
    state.initialTextState?.onSuccess {
        LaunchedEffect(it) {
            if (it.text.isNotEmpty()) {
                textFieldState.edit {
                    append(it.text)
                    selection = TextRange(it.cursorPosition)
                }
            }
        }
    }
    state.loadedDraftState?.onSuccess { draft ->
        val composeConfig = state.composeConfig.takeSuccess()
        val canApplyDraft =
            (composeConfig?.visibility == null || state.visibilityState.takeSuccess() != null) &&
                (composeConfig?.media == null || mediaState is UiState.Success) &&
                (composeConfig?.contentWarning == null || contentWarningState is UiState.Success) &&
                (composeConfig?.language == null || languageState is UiState.Success)
        LaunchedEffect(draft.groupId, draft.updatedAt, canApplyDraft) {
            if (!canApplyDraft) {
                return@LaunchedEffect
            }
            textFieldState.edit {
                delete(0, length)
                append(draft.data.content)
                selection = TextRange(length)
            }
            media.replaceMedias(draft.medias)
            media.setMediaSensitive(draft.data.sensitive)
            pollState.setPoll(draft.data.poll)
            contentWarningState.takeSuccess()?.setText(draft.data.spoilerText)
            languageState.takeSuccess()?.setSelectedLanguages(draft.data.language)
            state.consumeLoadedDraft()
        }
    }

    val canPoll = pollState.enabled || media.medias.isEmpty()
    val canMedia = media.canAddMedia && !pollEnabled
    val hasPollMediaConflict = pollState.enabled && state.pollConfig?.allowsMedia == false && media.medias.isNotEmpty()
    var showEmojiMenu by remember { mutableStateOf(false) }
    var showAccountSelectMenu by remember { mutableStateOf(false) }
    val buildComposeData by rememberUpdatedState {
        ComposeData(
            content = textFieldState.text.toString(),
            medias =
                media.medias.map {
                    ComposeData.Media(
                        file = FileItem(context, it.uri),
                        altText =
                            it.textState.text
                                .toString()
                                .takeIf { it.isNotEmpty() },
                    )
                },
            poll =
                pollState.takeIf { it.enabled }?.let {
                    ComposeData.Poll(
                        multiple = !it.pollSingleChoice,
                        expiredAfter = it.expiredAt.duration.inWholeMilliseconds,
                        options =
                            it.options.map { option ->
                                option.text.toString()
                            },
                    )
                },
            sensitive = media.isMediaSensitive,
            spoilerText = spoilerText,
            visibility = state.visibility,
            replyRestriction = state.replyRestriction,
            referenceStatus =
                state.composeStatus?.let {
                    ComposeData.ReferenceStatus(
                        composeStatus = it,
                    )
                },
            language = languageState.takeSuccess()?.selectedLanguage.orEmpty(),
        )
    }
    val currentState by rememberUpdatedState(state)
    object {
        val remainingLength = remainingLength
        val maxTextLength = maxTextLength
        val textFieldState = textFieldState
        val canSend = state.canSend && pollState.canSend && !hasPollMediaConflict
        val canPoll = canPoll
        val canMedia = canMedia
        val pollState = pollState
        val mediaState = mediaState
        val imageReceiver = imageReceiver
        val attachmentReceiver = attachmentReceiver
        val contentWarningState = contentWarningState
        val state = state
        val showAccountSelectMenu = showAccountSelectMenu
        val languageState = languageState
        val hasTextContent =
            textFieldState.text.toString().isNotBlank() || media.medias.isNotEmpty() || media.hasPendingImports || pollEnabled

        fun selectEmoji(emoji: UiEmoji) {
            textFieldState.edit {
                replace(selection.min, selection.max, emoji.insertText)
            }
        }

        val showEmojiMenu = showEmojiMenu

        fun setShowEmojiMenu(value: Boolean) {
            showEmojiMenu = value
        }

        fun setShowAccountSelectMenu(value: Boolean) {
            showAccountSelectMenu = value
        }

        fun send(onDispatched: () -> Unit = {}) {
            media.dispatchWhenReady({ callback -> currentState.send(buildComposeData(), callback) }) { dispatched ->
                if (dispatched) onDispatched()
            }
        }

        fun saveDraft(onDispatched: (Boolean) -> Unit) {
            media.dispatchWhenReady({ callback -> currentState.saveDraft(buildComposeData(), callback) }, onDispatched)
        }
    }
}

@Composable
private fun contentWarningPresenter() =
    run {
        val textFieldState by remember {
            mutableStateOf(TextFieldState(""))
        }
        var enabled by remember {
            mutableStateOf(false)
        }
        object {
            val textFieldState = textFieldState
            val enabled = enabled

            fun toggle() {
                enabled = !enabled
            }

            fun setText(value: String?) {
                enabled = !value.isNullOrEmpty()
                textFieldState.edit {
                    delete(0, length)
                    value?.let(::append)
                }
            }

            fun clear() {
                enabled = false
                textFieldState.edit {
                    delete(0, length)
                }
            }
        }
    }

@Composable
private fun pollPresenter(config: ComposeConfig.Poll?) =
    run {
        var enabled by remember {
            mutableStateOf(false)
        }
        var options by remember {
            mutableStateOf(listOf(TextFieldState(), TextFieldState()))
        }
        var pollSingleChoice by remember {
            mutableStateOf(true)
        }
        var expiredAt by remember {
            mutableStateOf(PollExpiration.Minutes5)
        }
        var showExpirationMenu by remember {
            mutableStateOf(false)
        }
        object {
            val enabled = enabled
            val options = options.toImmutableList()
            val isSupported = config != null
            val allowsMultiple = config?.allowsMultiple == true
            val maxOptions = config?.maxOptions ?: 0
            val maxOptionLength = config?.maxOptionLength
            val pollSingleChoice = config?.allowsMultiple == false || pollSingleChoice
            val canAddPollOption = options.size < maxOptions
            val canSend = !enabled || config?.canPublishOptions(options.map { it.text.toString() }) == true
            val expiredAt = expiredAt
            val showExpirationMenu = showExpirationMenu

            fun togglePoll() {
                enabled = !enabled
                if (!enabled) {
                    options = listOf(TextFieldState(), TextFieldState())
                    pollSingleChoice = true
                    expiredAt = PollExpiration.Minutes5
                }
            }

            fun addPollOption() {
                options = options + TextFieldState()
            }

            fun removePollOption(index: Int) {
                options = options.filterIndexed { i, _ -> i != index }
            }

            fun setPollSingleChoice(singleChoice: Boolean) {
                pollSingleChoice = singleChoice
            }

            fun setExpiredAt(value: PollExpiration) {
                expiredAt = value
            }

            fun setShowExpirationMenu(value: Boolean) {
                showExpirationMenu = value
            }

            fun setPoll(value: ComposeData.Poll?) {
                if (value == null) {
                    clear()
                    return
                }
                enabled = true
                options =
                    value.options
                        .ifEmpty { listOf("", "") }
                        .map(::TextFieldState)
                        .let { current ->
                            if (current.size == 1) {
                                current + TextFieldState()
                            } else {
                                current
                            }
                        }
                pollSingleChoice = !value.multiple
                expiredAt = PollExpiration.fromDuration(value.expiredAfter)
            }

            fun clear() {
                enabled = false
                options = listOf(TextFieldState(), TextFieldState())
                pollSingleChoice = true
                expiredAt = PollExpiration.Minutes5
                showExpirationMenu = false
            }
        }
    }

@Composable
private fun languageState(config: ComposeConfig.Language) =
    run {
        val allLanguage =
            remember {
                config.sortedIsoCodes
                    .map {
                        @Suppress("DEPRECATION")
                        Locale(it) to it
                    }.toImmutableList()
            }
        var selectedLanguage by remember {
            mutableStateOf(
                listOfNotNull(
                    allLanguage
                        .firstOrNull {
                            it.first.isO3Language == Locale.getDefault().isO3Language
                        }?.second,
                ).toImmutableList(),
            )
        }
        var showLanguagePicker by remember {
            mutableStateOf(false)
        }

        object {
            val allLanguage = allLanguage
            val selectedLanguage = selectedLanguage
            val allowMultiple = config.maxCount > 1
            val canSelect = selectedLanguage.size < config.maxCount

            val selectedLanguageName =
                selectedLanguage.joinToString(" ") { tag ->
                    @Suppress("DEPRECATION")
                    Locale(tag).displayName
                }
            val showLanguagePicker = showLanguagePicker

            fun setShowLanguagePicker(value: Boolean) {
                showLanguagePicker = value
            }

            fun selectLanguage(tag: String) {
                if (config.maxCount == 1) {
                    selectedLanguage = persistentListOf(tag)
                } else if (selectedLanguage.contains(tag) && selectedLanguage.size > 1) {
                    selectedLanguage = (selectedLanguage - tag).toImmutableList()
                } else if (!selectedLanguage.contains(tag) && selectedLanguage.size < config.maxCount) {
                    selectedLanguage = (selectedLanguage + tag).toImmutableList()
                }
            }

            fun setSelectedLanguages(tags: List<String>) {
                selectedLanguage =
                    tags
                        .filter { tag ->
                            allLanguage.any { it.second == tag }
                        }.take(config.maxCount)
                        .toImmutableList()
            }
        }
    }

internal enum class PollExpiration(
    val textId: Int,
    val duration: Duration,
) {
    Minutes5(R.string.compose_poll_expiration_5_minutes, 5.minutes),
    Minutes30(R.string.compose_poll_expiration_30_minutes, 30.minutes),
    Hours1(R.string.compose_poll_expiration_1_hour, 1.hours),
    Hours6(R.string.compose_poll_expiration_6_hours, 6.hours),
    Hours12(R.string.compose_poll_expiration_12_hours, 12.hours),
    Days1(R.string.compose_poll_expiration_1_day, 1.days),
    Days3(R.string.compose_poll_expiration_3_days, 3.days),
    Days7(R.string.compose_poll_expiration_7_days, 7.days),
    ;

    companion object {
        fun fromDuration(durationMillis: Long): PollExpiration =
            entries.minByOrNull { item ->
                kotlin.math.abs(item.duration.inWholeMilliseconds - durationMillis)
            } ?: Minutes5
    }
}

internal val UiTimelineV2.Post.Visibility.localName: Int
    get() =
        when (this) {
            UiTimelineV2.Post.Visibility.Public -> R.string.misskey_visibility_public
            UiTimelineV2.Post.Visibility.Home -> R.string.misskey_visibility_home
            UiTimelineV2.Post.Visibility.Followers -> R.string.misskey_visibility_followers
            UiTimelineV2.Post.Visibility.Specified -> R.string.misskey_visibility_specified
            UiTimelineV2.Post.Visibility.Friends -> R.string.visibility_friends
            UiTimelineV2.Post.Visibility.SelfOnly -> R.string.visibility_self
            UiTimelineV2.Post.Visibility.Channel -> R.string.misskey_visibility_public
        }

internal val UiTimelineV2.Post.Visibility.localDescription: Int
    get() =
        when (this) {
            UiTimelineV2.Post.Visibility.Public -> R.string.misskey_visibility_public_description
            UiTimelineV2.Post.Visibility.Home -> R.string.misskey_visibility_home_description
            UiTimelineV2.Post.Visibility.Followers -> R.string.misskey_visibility_followers_description
            UiTimelineV2.Post.Visibility.Specified -> R.string.misskey_visibility_specified_description
            UiTimelineV2.Post.Visibility.Friends -> R.string.visibility_friends_description
            UiTimelineV2.Post.Visibility.SelfOnly -> R.string.visibility_self_description
            UiTimelineV2.Post.Visibility.Channel -> R.string.misskey_visibility_public_description
        }

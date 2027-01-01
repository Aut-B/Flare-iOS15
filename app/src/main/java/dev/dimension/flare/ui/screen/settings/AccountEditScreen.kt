package dev.dimension.flare.ui.screen.settings

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import compose.icons.FontAwesomeIcons
import compose.icons.fontawesomeicons.Solid
import compose.icons.fontawesomeicons.solid.Camera
import compose.icons.fontawesomeicons.solid.Check
import compose.icons.fontawesomeicons.solid.ChevronDown
import compose.icons.fontawesomeicons.solid.ChevronRight
import compose.icons.fontawesomeicons.solid.Image
import compose.icons.fontawesomeicons.solid.Link
import compose.icons.fontawesomeicons.solid.Plus
import compose.icons.fontawesomeicons.solid.RotateLeft
import compose.icons.fontawesomeicons.solid.Trash
import compose.icons.fontawesomeicons.solid.User
import dev.dimension.flare.R
import dev.dimension.flare.common.FileItem
import dev.dimension.flare.data.datasource.microblog.account.AccountEditField
import dev.dimension.flare.data.datasource.microblog.account.AccountEditValidationError
import dev.dimension.flare.data.datasource.microblog.account.AccountSettingDestination
import dev.dimension.flare.data.datasource.microblog.account.AccountSettingEntry
import dev.dimension.flare.data.datasource.microblog.account.ProfileImageChange
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.component.BackButton
import dev.dimension.flare.ui.component.FAIcon
import dev.dimension.flare.ui.component.FlareDropdownMenu
import dev.dimension.flare.ui.component.FlareLargeFlexibleTopAppBar
import dev.dimension.flare.ui.component.FlareScaffold
import dev.dimension.flare.ui.component.NetworkImage
import dev.dimension.flare.ui.component.ThemeIconData
import dev.dimension.flare.ui.component.ThemedIcon
import dev.dimension.flare.ui.component.resolveText
import dev.dimension.flare.ui.component.shimmerPlaceholder
import dev.dimension.flare.ui.component.toImageVector
import dev.dimension.flare.ui.model.UiIcon
import dev.dimension.flare.ui.model.UiState
import dev.dimension.flare.ui.model.UiStrings
import dev.dimension.flare.ui.model.UiText
import dev.dimension.flare.ui.model.toUiImage
import dev.dimension.flare.ui.presenter.invoke
import dev.dimension.flare.ui.presenter.settings.AccountEditFormState
import dev.dimension.flare.ui.presenter.settings.AccountEditPresenter
import dev.dimension.flare.ui.presenter.settings.AccountEditState
import dev.dimension.flare.ui.presenter.settings.EditableFieldState
import dev.dimension.flare.ui.presenter.settings.EditableImageState
import dev.dimension.flare.ui.presenter.settings.EditableKeyValueRow
import dev.dimension.flare.ui.presenter.settings.EditableSectionState
import dev.dimension.flare.ui.presenter.settings.EditableTextState
import dev.dimension.flare.ui.theme.screenHorizontalPadding
import dev.dimension.flare.ui.theme.segmentedShapes2
import dev.dimension.flare.ui.theme.single
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.tlaster.precompose.molecule.producePresenter

private val AccountEditBannerHeight = 156.dp
private val AccountEditAvatarSize = 92.dp

private enum class ImagePickerTarget {
    Banner,
    Avatar,
}

private data class CoreTextEntry(
    val label: String,
    val state: EditableTextState,
    val singleLine: Boolean,
    val onValueChange: (String) -> Unit,
)

private sealed interface SectionFieldChunk {
    data class StandardRun(
        val fields: List<EditableFieldState>,
    ) : SectionFieldChunk

    data class KeyValueGroup(
        val field: EditableFieldState.KeyValueList,
    ) : SectionFieldChunk
}

private fun partitionSectionFields(fields: List<EditableFieldState>): List<SectionFieldChunk> {
    val chunks = mutableListOf<SectionFieldChunk>()
    val currentRun = mutableListOf<EditableFieldState>()
    for (field in fields) {
        if (field is EditableFieldState.KeyValueList) {
            if (currentRun.isNotEmpty()) {
                chunks += SectionFieldChunk.StandardRun(currentRun.toList())
                currentRun.clear()
            }
            chunks += SectionFieldChunk.KeyValueGroup(field)
        } else {
            currentRun += field
        }
    }
    if (currentRun.isNotEmpty()) {
        chunks += SectionFieldChunk.StandardRun(currentRun.toList())
    }
    return chunks
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AccountEditScreen(
    accountKey: MicroBlogKey,
    onBack: () -> Unit,
    onOpenNostrRelays: (MicroBlogKey) -> Unit,
    onOpenPluginSettings: (String) -> Unit,
) {
    val state by producePresenter(key = "account_edit_$accountKey") {
        remember(accountKey) { AccountEditPresenter(accountKey) }.invoke()
    }
    AccountEditScreenContent(
        accountKey = accountKey,
        state = state,
        onBack = onBack,
        onOpenNostrRelays = onOpenNostrRelays,
        onOpenPluginSettings = onOpenPluginSettings,
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun AccountEditScreenContent(
    accountKey: MicroBlogKey,
    state: AccountEditState,
    onBack: () -> Unit,
    onOpenNostrRelays: (MicroBlogKey) -> Unit,
    onOpenPluginSettings: (String) -> Unit,
) {
    val context = LocalContext.current
    val applicationContext = remember(context) { context.applicationContext }
    val uriHandler = LocalUriHandler.current
    val topAppBarScrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    var showDiscardDialog by remember(accountKey) { mutableStateOf(false) }
    var activeImageSheetTarget by remember(accountKey) { mutableStateOf<ImagePickerTarget?>(null) }
    var activeUrlDialogTarget by remember(accountKey) { mutableStateOf<ImagePickerTarget?>(null) }
    var bannerLocalUri by remember(accountKey) { mutableStateOf<Pair<FileItem, Uri>?>(null) }
    var avatarLocalUri by remember(accountKey) { mutableStateOf<Pair<FileItem, Uri>?>(null) }

    val shouldConfirmDiscard = state.hasUnsavedChanges
    val requestBack: () -> Unit = {
        if (shouldConfirmDiscard) {
            showDiscardDialog = true
        } else {
            onBack()
        }
    }

    BackHandler(enabled = shouldConfirmDiscard) {
        showDiscardDialog = true
    }

    val bannerPicker =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.PickVisualMedia(),
        ) { uri ->
            if (uri != null) {
                runCatching { FileItem(applicationContext, uri) }.getOrNull()?.let { file ->
                    bannerLocalUri = file to uri
                    state.setBannerFile(file)
                }
            }
        }
    val avatarPicker =
        rememberLauncherForActivityResult(
            contract = ActivityResultContracts.PickVisualMedia(),
        ) { uri ->
            if (uri != null) {
                runCatching { FileItem(applicationContext, uri) }.getOrNull()?.let { file ->
                    avatarLocalUri = file to uri
                    state.setAvatarFile(file)
                }
            }
        }

    val titleText =
        UiText
            .Localized(
                if (state.availability.canEditProfile) {
                    UiStrings.AccountEditTitle
                } else {
                    UiStrings.AccountSettingsTitle
                },
            ).resolveText()

    FlareScaffold(
        modifier = Modifier.nestedScroll(topAppBarScrollBehavior.nestedScrollConnection),
        topBar = {
            FlareLargeFlexibleTopAppBar(
                title = {
                    Text(
                        text = titleText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = { BackButton(onBack = requestBack) },
                scrollBehavior = topAppBarScrollBehavior,
                actions = {
                    if (state.availability.canEditProfile) {
                        AccountEditSaveButton(
                            enabled = state.canSave,
                            onClick = {
                                if (state.save()) {
                                    onBack()
                                }
                            },
                            modifier = Modifier.padding(end = 12.dp),
                        )
                    }
                },
            )
        },
    ) { contentPadding ->
        val motionScheme = MaterialTheme.motionScheme
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(contentPadding)
                    .imePadding()
                    .padding(top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            if (state.availability.canEditProfile) {
                AnimatedContent(
                    targetState = state.profileDraftState,
                    contentKey = { draftState -> draftState?.let { it::class } },
                    transitionSpec = {
                        fadeIn(motionScheme.defaultEffectsSpec()) togetherWith
                            fadeOut(motionScheme.fastEffectsSpec())
                    },
                    label = "accountEditDraftState",
                ) { draftState ->
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(20.dp),
                    ) {
                        when (draftState) {
                            is UiState.Loading -> {
                                AccountEditLoadingPlaceholder(
                                    modifier = Modifier.padding(horizontal = screenHorizontalPadding),
                                )
                            }

                            is UiState.Error -> {
                                ProfileDraftErrorCard(
                                    error = draftState.throwable,
                                    onRetry = state::retryLoad,
                                    modifier = Modifier.padding(horizontal = screenHorizontalPadding),
                                )
                            }

                            is UiState.Success -> {
                                AccountEditFormContent(
                                    form = draftState.data,
                                    state = state,
                                    bannerLocalUri = bannerLocalUri,
                                    avatarLocalUri = avatarLocalUri,
                                    onOpenBannerActions = { activeImageSheetTarget = ImagePickerTarget.Banner },
                                    onOpenAvatarActions = { activeImageSheetTarget = ImagePickerTarget.Avatar },
                                )
                            }

                            null -> {}
                        }
                    }
                }
            }

            if (state.settingEntries.isNotEmpty()) {
                AccountSettingEntriesSection(
                    entries = state.settingEntries,
                    showHeader = state.availability.canEditProfile,
                    onEntryClick = { entry ->
                        when (entry) {
                            is AccountSettingEntry.Navigation -> {
                                when (val destination = entry.destination) {
                                    is AccountSettingDestination.NostrRelays -> {
                                        onOpenNostrRelays(destination.accountKey)
                                    }

                                    is AccountSettingDestination.PluginSettingsPage -> {
                                        onOpenPluginSettings(destination.pluginId)
                                    }

                                    is AccountSettingDestination.ExternalUrl -> {
                                        runCatching { uriHandler.openUri(destination.url) }
                                    }
                                }
                            }
                        }
                    },
                    modifier = Modifier.padding(horizontal = screenHorizontalPadding),
                )
            }
        }
    }

    if (showDiscardDialog) {
        AlertDialog(
            onDismissRequest = { showDiscardDialog = false },
            title = { Text(text = UiText.Localized(UiStrings.AccountEditDiscardTitle).resolveText()) },
            text = { Text(text = UiText.Localized(UiStrings.AccountEditDiscardMessage).resolveText()) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDiscardDialog = false
                        onBack()
                    },
                ) {
                    Text(
                        text = UiText.Localized(UiStrings.AccountEditDiscardConfirm).resolveText(),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showDiscardDialog = false }) {
                    Text(text = UiText.Localized(UiStrings.Cancel).resolveText())
                }
            },
        )
    }

    val currentForm = (state.profileDraftState as? UiState.Success)?.data
    activeImageSheetTarget?.let { target ->
        val slot =
            when (target) {
                ImagePickerTarget.Banner -> currentForm?.banner
                ImagePickerTarget.Avatar -> currentForm?.avatar
            }
        if (slot != null) {
            val sheetTitle =
                UiText
                    .Localized(
                        if (target == ImagePickerTarget.Banner) {
                            UiStrings.AccountEditBanner
                        } else {
                            UiStrings.AccountEditAvatar
                        },
                    ).resolveText()
            ImageActionBottomSheet(
                title = sheetTitle,
                imageState = slot,
                onDismiss = { activeImageSheetTarget = null },
                onChooseImage = {
                    activeImageSheetTarget = null
                    val request = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                    when (target) {
                        ImagePickerTarget.Banner -> bannerPicker.launch(request)
                        ImagePickerTarget.Avatar -> avatarPicker.launch(request)
                    }
                },
                onEnterUrl = {
                    activeImageSheetTarget = null
                    activeUrlDialogTarget = target
                },
                onRemove = {
                    activeImageSheetTarget = null
                    when (target) {
                        ImagePickerTarget.Banner -> state.removeBanner()
                        ImagePickerTarget.Avatar -> state.removeAvatar()
                    }
                },
                onReset = {
                    activeImageSheetTarget = null
                    when (target) {
                        ImagePickerTarget.Banner -> {
                            bannerLocalUri = null
                            state.resetBanner()
                        }

                        ImagePickerTarget.Avatar -> {
                            avatarLocalUri = null
                            state.resetAvatar()
                        }
                    }
                },
            )
        } else {
            activeImageSheetTarget = null
        }
    }

    activeUrlDialogTarget?.let { target ->
        val slot =
            when (target) {
                ImagePickerTarget.Banner -> currentForm?.banner
                ImagePickerTarget.Avatar -> currentForm?.avatar
            }
        if (slot != null) {
            val initialUrl =
                when (val change = slot.change) {
                    is ProfileImageChange.SetUrl -> change.url
                    else -> slot.currentUrl.orEmpty()
                }
            ImageUrlInputDialog(
                title =
                    UiText
                        .Localized(
                            if (target == ImagePickerTarget.Banner) {
                                UiStrings.AccountEditBanner
                            } else {
                                UiStrings.AccountEditAvatar
                            },
                        ).resolveText(),
                initialUrl = initialUrl,
                onDismiss = { activeUrlDialogTarget = null },
                onConfirm = { url ->
                    when (target) {
                        ImagePickerTarget.Banner -> state.setBannerUrl(url)
                        ImagePickerTarget.Avatar -> state.setAvatarUrl(url)
                    }
                    activeUrlDialogTarget = null
                },
            )
        } else {
            activeUrlDialogTarget = null
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AccountEditSaveButton(
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val motionScheme = MaterialTheme.motionScheme
    val containerColor by animateColorAsState(
        targetValue =
            if (enabled) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
            },
        animationSpec = motionScheme.defaultEffectsSpec(),
        label = "accountEditSaveContainerColor",
    )
    val contentColor by animateColorAsState(
        targetValue =
            if (enabled) {
                MaterialTheme.colorScheme.onPrimary
            } else {
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
            },
        animationSpec = motionScheme.defaultEffectsSpec(),
        label = "accountEditSaveContentColor",
    )
    val scale by animateFloatAsState(
        targetValue = if (enabled) 1f else 0.96f,
        animationSpec = motionScheme.fastSpatialSpec(),
        label = "accountEditSaveScale",
    )

    Button(
        onClick = onClick,
        enabled = enabled,
        shapes = ButtonDefaults.shapes(),
        colors =
            ButtonDefaults.buttonColors(
                containerColor = containerColor,
                contentColor = contentColor,
                disabledContainerColor = containerColor,
                disabledContentColor = contentColor,
            ),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 0.dp),
        modifier =
            modifier
                .height(38.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                },
    ) {
        Text(
            text = UiText.Localized(UiStrings.AccountEditSave).resolveText(),
            style = MaterialTheme.typography.labelLargeEmphasized,
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AccountEditLoadingPlaceholder(modifier: Modifier = Modifier) {
    val boneColor = MaterialTheme.colorScheme.surfaceContainerHigh
    val cutoutRingColor = MaterialTheme.colorScheme.background
    val boneShape = RoundedCornerShape(6.dp)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        // Hero banner + overlapping circular avatar skeleton
        Box(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(AccountEditBannerHeight)
                            .shimmerPlaceholder(
                                visible = true,
                                color = boneColor,
                                shape = MaterialTheme.shapes.extraLarge,
                            ),
                )
                Spacer(modifier = Modifier.height(AccountEditAvatarSize / 2 + 4.dp))
            }
            Box(
                modifier =
                    Modifier
                        .padding(start = 16.dp, top = AccountEditBannerHeight - AccountEditAvatarSize / 2)
                        .size(AccountEditAvatarSize)
                        .clip(CircleShape)
                        .background(cutoutRingColor)
                        .padding(4.dp),
            ) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .shimmerPlaceholder(
                                visible = true,
                                color = boneColor,
                                shape = CircleShape,
                            ),
                )
            }
        }

        // Core text fields (Display name & Bio) skeleton
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
        ) {
            Surface(
                shape = ListItemDefaults.segmentedShapes2(0, 2).shape,
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier =
                            Modifier
                                .width(92.dp)
                                .height(12.dp)
                                .shimmerPlaceholder(visible = true, color = boneColor, shape = boneShape),
                    )
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth(0.55f)
                                .height(18.dp)
                                .shimmerPlaceholder(visible = true, color = boneColor, shape = boneShape),
                    )
                }
            }
            Surface(
                shape = ListItemDefaults.segmentedShapes2(1, 2).shape,
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier =
                            Modifier
                                .width(56.dp)
                                .height(12.dp)
                                .shimmerPlaceholder(visible = true, color = boneColor, shape = boneShape),
                    )
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(14.dp)
                                .shimmerPlaceholder(visible = true, color = boneColor, shape = boneShape),
                    )
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth(0.88f)
                                .height(14.dp)
                                .shimmerPlaceholder(visible = true, color = boneColor, shape = boneShape),
                    )
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth(0.62f)
                                .height(14.dp)
                                .shimmerPlaceholder(visible = true, color = boneColor, shape = boneShape),
                    )
                }
            }
        }

        // Section skeleton (title + 3 segmented rows)
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier =
                    Modifier
                        .padding(start = 12.dp)
                        .width(124.dp)
                        .height(14.dp)
                        .shimmerPlaceholder(visible = true, color = boneColor, shape = boneShape),
            )
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
            ) {
                val titleFractions = listOf(0.42f, 0.52f, 0.38f)
                val trailingWidths = listOf(52.dp, 88.dp, 52.dp)
                titleFractions.forEachIndexed { index, widthFraction ->
                    Surface(
                        shape = ListItemDefaults.segmentedShapes2(index, titleFractions.size).shape,
                        color = MaterialTheme.colorScheme.surfaceContainerLowest,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Box(
                                    modifier =
                                        Modifier
                                            .fillMaxWidth(widthFraction)
                                            .height(15.dp)
                                            .shimmerPlaceholder(visible = true, color = boneColor, shape = boneShape),
                                )
                                Box(
                                    modifier =
                                        Modifier
                                            .fillMaxWidth(widthFraction + 0.22f)
                                            .height(11.dp)
                                            .shimmerPlaceholder(visible = true, color = boneColor, shape = boneShape),
                                )
                            }
                            Spacer(modifier = Modifier.width(16.dp))
                            Box(
                                modifier =
                                    Modifier
                                        .width(trailingWidths[index])
                                        .height(28.dp)
                                        .shimmerPlaceholder(visible = true, color = boneColor, shape = CircleShape),
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ProfileDraftErrorCard(
    error: Throwable,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        shape = ListItemDefaults.single().shape,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = error.message?.takeIf { it.isNotBlank() } ?: stringResource(id = R.string.account_item_error_message),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(
                onClick = onRetry,
                shapes = ButtonDefaults.shapes(),
            ) {
                Text(
                    text = stringResource(id = R.string.status_loadmore_error_retry),
                    style = MaterialTheme.typography.labelLargeEmphasized,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AccountEditFormContent(
    form: AccountEditFormState,
    state: AccountEditState,
    bannerLocalUri: Pair<FileItem, Uri>?,
    avatarLocalUri: Pair<FileItem, Uri>?,
    onOpenBannerActions: () -> Unit,
    onOpenAvatarActions: () -> Unit,
) {
    val enabled = true
    if (form.banner != null || form.avatar != null) {
        ProfileImagesEditor(
            banner = form.banner,
            avatar = form.avatar,
            bannerLocalUri = bannerLocalUri,
            avatarLocalUri = avatarLocalUri,
            enabled = enabled,
            onOpenBannerActions = onOpenBannerActions,
            onOpenAvatarActions = onOpenAvatarActions,
            modifier = Modifier.padding(horizontal = screenHorizontalPadding),
        )
    }

    val coreEntries =
        buildList {
            form.displayName?.let { slot ->
                add(
                    CoreTextEntry(
                        label = UiText.Localized(UiStrings.AccountEditDisplayName).resolveText(),
                        state = slot,
                        singleLine = true,
                        onValueChange = state::updateDisplayName,
                    ),
                )
            }
            form.bio?.let { slot ->
                add(
                    CoreTextEntry(
                        label = UiText.Localized(UiStrings.AccountEditBio).resolveText(),
                        state = slot,
                        singleLine = false,
                        onValueChange = state::updateBio,
                    ),
                )
            }
        }
    if (coreEntries.isNotEmpty()) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = screenHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
        ) {
            coreEntries.forEachIndexed { index, entry ->
                SegmentedInputCard(
                    shape = ListItemDefaults.segmentedShapes2(index, coreEntries.size).shape,
                    label = entry.label,
                    value = entry.state.value,
                    onValueChange = entry.onValueChange,
                    placeholder = entry.state.placeholder?.resolveText(),
                    description = null,
                    errorText = entry.state.error?.toDisplayText(),
                    currentLength = entry.state.currentLength,
                    maxLength = entry.state.maxLength,
                    singleLine = entry.singleLine,
                    enabled = enabled,
                )
            }
        }
    }

    form.sections.forEach { section ->
        EditableSectionBlock(
            section = section,
            state = state,
            enabled = enabled,
            modifier = Modifier.padding(horizontal = screenHorizontalPadding),
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ProfileImagesEditor(
    banner: EditableImageState?,
    avatar: EditableImageState?,
    bannerLocalUri: Pair<FileItem, Uri>?,
    avatarLocalUri: Pair<FileItem, Uri>?,
    enabled: Boolean,
    onOpenBannerActions: () -> Unit,
    onOpenAvatarActions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bannerLabel = UiText.Localized(UiStrings.AccountEditBanner).resolveText()
    val avatarLabel = UiText.Localized(UiStrings.AccountEditAvatar).resolveText()
    val cutoutRingColor = MaterialTheme.colorScheme.background

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (banner != null) {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(AccountEditBannerHeight)
                                .clip(MaterialTheme.shapes.extraLarge)
                                .clickable(enabled = enabled, onClick = onOpenBannerActions),
                    ) {
                        EditableImagePreview(
                            imageState = banner,
                            localUri = bannerLocalUri,
                            contentDescription = bannerLabel,
                            isAvatar = false,
                            modifier = Modifier.fillMaxSize(),
                        )
                        Surface(
                            color = Color.Black.copy(alpha = 0.56f),
                            contentColor = Color.White,
                            shape = CircleShape,
                            modifier =
                                Modifier
                                    .align(Alignment.BottomEnd)
                                    .padding(12.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                FAIcon(
                                    imageVector = FontAwesomeIcons.Solid.Camera,
                                    contentDescription = null,
                                    modifier = Modifier.size(12.dp),
                                    tint = Color.White,
                                )
                                Text(
                                    text = bannerLabel,
                                    style = MaterialTheme.typography.labelMediumEmphasized,
                                    color = Color.White,
                                )
                            }
                        }
                    }
                    if (avatar != null) {
                        Spacer(modifier = Modifier.height(AccountEditAvatarSize / 2 + 4.dp))
                    }
                } else if (avatar != null) {
                    Spacer(modifier = Modifier.height(AccountEditAvatarSize + 4.dp))
                }
            }

            if (avatar != null) {
                val avatarTopPadding =
                    if (banner != null) {
                        AccountEditBannerHeight - AccountEditAvatarSize / 2
                    } else {
                        0.dp
                    }
                Box(
                    modifier =
                        Modifier
                            .padding(start = 16.dp, top = avatarTopPadding)
                            .size(AccountEditAvatarSize),
                ) {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .clip(CircleShape)
                                .background(cutoutRingColor)
                                .padding(4.dp),
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .clip(CircleShape)
                                    .clickable(enabled = enabled, onClick = onOpenAvatarActions),
                        ) {
                            EditableImagePreview(
                                imageState = avatar,
                                localUri = avatarLocalUri,
                                contentDescription = avatarLabel,
                                isAvatar = true,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                    Box(
                        modifier =
                            Modifier
                                .align(Alignment.BottomEnd)
                                .clip(CircleShape)
                                .background(cutoutRingColor)
                                .padding(2.5.dp),
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary)
                                    .clickable(enabled = enabled, onClick = onOpenAvatarActions)
                                    .padding(7.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            FAIcon(
                                imageVector = FontAwesomeIcons.Solid.Camera,
                                contentDescription = avatarLabel,
                                modifier = Modifier.size(12.dp),
                                tint = MaterialTheme.colorScheme.onPrimary,
                            )
                        }
                    }
                }
            }
        }

        banner?.error?.let { error ->
            Text(
                text = "$bannerLabel: ${error.toDisplayText()}",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 12.dp),
            )
        }
        avatar?.error?.let { error ->
            Text(
                text = "$avatarLabel: ${error.toDisplayText()}",
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 12.dp),
            )
        }
    }
}

@Composable
private fun EditableImagePreview(
    imageState: EditableImageState,
    localUri: Pair<FileItem, Uri>?,
    contentDescription: String,
    isAvatar: Boolean,
    modifier: Modifier = Modifier,
) {
    when (val change = imageState.change) {
        is ProfileImageChange.Upload -> {
            val matchingUri = localUri?.takeIf { it.first === change.file }?.second
            if (matchingUri != null) {
                AsyncImage(
                    model = matchingUri,
                    contentDescription = contentDescription,
                    contentScale = ContentScale.Crop,
                    modifier = modifier,
                )
            } else {
                val bytes by produceState<ByteArray?>(initialValue = null, key1 = change.file) {
                    value =
                        try {
                            withContext(Dispatchers.IO) { change.file.readBytes() }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Throwable) {
                            null
                        }
                }
                if (bytes != null) {
                    AsyncImage(
                        model = bytes,
                        contentDescription = contentDescription,
                        contentScale = ContentScale.Crop,
                        modifier = modifier,
                    )
                } else {
                    ImagePlaceholder(isAvatar = isAvatar, modifier = modifier)
                }
            }
        }

        is ProfileImageChange.SetUrl -> {
            val trimmed = change.url.trim()
            if (trimmed.isNotEmpty() && imageState.error == null) {
                NetworkImage(
                    model = trimmed.toUiImage(proxy = imageState.proxy),
                    contentDescription = contentDescription,
                    contentScale = ContentScale.Crop,
                    modifier = modifier,
                )
            } else {
                ImagePlaceholder(isAvatar = isAvatar, modifier = modifier)
            }
        }

        ProfileImageChange.Remove -> {
            ImagePlaceholder(isAvatar = isAvatar, modifier = modifier)
        }

        ProfileImageChange.Unchanged -> {
            val media =
                imageState.currentImage
                    ?: imageState.currentUrl?.takeIf { it.isNotBlank() }?.toUiImage(proxy = imageState.proxy)
            if (media != null) {
                NetworkImage(
                    model = media,
                    contentDescription = contentDescription,
                    contentScale = ContentScale.Crop,
                    modifier = modifier,
                )
            } else {
                ImagePlaceholder(isAvatar = isAvatar, modifier = modifier)
            }
        }
    }
}

@Composable
private fun ImagePlaceholder(
    isAvatar: Boolean,
    modifier: Modifier = Modifier,
) {
    val backgroundModifier =
        if (isAvatar) {
            Modifier.background(MaterialTheme.colorScheme.secondaryContainer)
        } else {
            Modifier.background(
                Brush.linearGradient(
                    colors =
                        listOf(
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                            MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.62f),
                        ),
                ),
            )
        }
    Box(
        modifier = modifier.then(backgroundModifier),
        contentAlignment = Alignment.Center,
    ) {
        FAIcon(
            imageVector = if (isAvatar) FontAwesomeIcons.Solid.User else FontAwesomeIcons.Solid.Image,
            contentDescription = null,
            modifier = Modifier.size(if (isAvatar) 34.dp else 28.dp),
            tint =
                if (isAvatar) {
                    MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.7f)
                } else {
                    MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.55f)
                },
        )
    }
}

private data class SheetActionItem(
    val label: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val color: ThemeIconData.Color,
    val isDestructive: Boolean = false,
    val onClick: () -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ImageActionBottomSheet(
    title: String,
    imageState: EditableImageState,
    onDismiss: () -> Unit,
    onChooseImage: () -> Unit,
    onEnterUrl: () -> Unit,
    onRemove: () -> Unit,
    onReset: () -> Unit,
) {
    val hasImage =
        imageState.change !is ProfileImageChange.Remove &&
            (
                imageState.change !is ProfileImageChange.Unchanged ||
                    imageState.currentImage != null ||
                    !imageState.currentUrl.isNullOrBlank()
            )
    val actions =
        buildList {
            if (imageState.supportsUpload) {
                add(
                    SheetActionItem(
                        label = UiText.Localized(UiStrings.AccountEditChooseImage).resolveText(),
                        icon = FontAwesomeIcons.Solid.Image,
                        color = ThemeIconData.Color.SapphireBlue,
                        onClick = onChooseImage,
                    ),
                )
            }
            if (imageState.supportsUrlInput) {
                add(
                    SheetActionItem(
                        label = UiText.Localized(UiStrings.AccountEditEnterImageUrl).resolveText(),
                        icon = FontAwesomeIcons.Solid.Link,
                        color = ThemeIconData.Color.DeepTeal,
                        onClick = onEnterUrl,
                    ),
                )
            }
            if (imageState.change != ProfileImageChange.Unchanged) {
                add(
                    SheetActionItem(
                        label = UiText.Localized(UiStrings.AccountEditReset).resolveText(),
                        icon = FontAwesomeIcons.Solid.RotateLeft,
                        color = ThemeIconData.Color.RoyalPurple,
                        onClick = onReset,
                    ),
                )
            }
            if (imageState.canRemove && hasImage) {
                add(
                    SheetActionItem(
                        label = UiText.Localized(UiStrings.AccountEditRemoveImage).resolveText(),
                        icon = FontAwesomeIcons.Solid.Trash,
                        color = ThemeIconData.Color.ImperialMagenta,
                        isDestructive = true,
                        onClick = onRemove,
                    ),
                )
            }
        }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = screenHorizontalPadding)
                    .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLargeEmphasized,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            Column(
                verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
            ) {
                actions.forEachIndexed { index, action ->
                    SegmentedListItem(
                        onClick = action.onClick,
                        shapes = ListItemDefaults.segmentedShapes2(index, actions.size),
                        leadingContent = {
                            ThemedIcon(
                                imageVector = action.icon,
                                contentDescription = null,
                                color = action.color,
                            )
                        },
                        content = {
                            Text(
                                text = action.label,
                                color =
                                    if (action.isDestructive) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.onSurface
                                    },
                            )
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ImageUrlInputDialog(
    title: String,
    initialUrl: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var value by remember(initialUrl) { mutableStateOf(initialUrl) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                label = { Text(text = UiText.Localized(UiStrings.AccountEditEnterImageUrl).resolveText()) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(value) }) {
                Text(text = stringResource(id = android.R.string.ok))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = UiText.Localized(UiStrings.Cancel).resolveText())
            }
        },
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SegmentedInputCard(
    shape: Shape,
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String?,
    description: String?,
    errorText: String?,
    currentLength: Int,
    maxLength: Int?,
    singleLine: Boolean,
    enabled: Boolean,
    keyboardType: KeyboardType = KeyboardType.Text,
    minLines: Int = if (singleLine) 1 else 3,
    maxLines: Int = if (singleLine) 1 else 8,
) {
    var isFocused by remember { mutableStateOf(false) }
    val isOverLimit = maxLength != null && currentLength > maxLength
    val hasError = errorText != null || isOverLimit
    val borderStroke =
        when {
            errorText != null -> BorderStroke(1.5.dp, MaterialTheme.colorScheme.error)
            isFocused -> BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
            else -> null
        }

    Surface(
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = borderStroke,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLargeEmphasized,
                    color =
                        when {
                            hasError -> MaterialTheme.colorScheme.error
                            isFocused -> MaterialTheme.colorScheme.primary
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                )
                if (maxLength != null) {
                    Text(
                        text = "$currentLength / $maxLength",
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color =
                            if (hasError) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
                            },
                    )
                }
            }
            if (description != null) {
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            ExpressiveBareTextField(
                value = value,
                onValueChange = onValueChange,
                placeholder = placeholder,
                enabled = enabled,
                singleLine = singleLine,
                minLines = minLines,
                maxLines = maxLines,
                keyboardType = keyboardType,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
                onFocusChanged = { isFocused = it },
            )
            if (errorText != null) {
                Text(
                    text = errorText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun ExpressiveBareTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String?,
    enabled: Boolean,
    singleLine: Boolean,
    minLines: Int,
    maxLines: Int,
    keyboardType: KeyboardType,
    textStyle: TextStyle,
    modifier: Modifier = Modifier,
    onFocusChanged: (Boolean) -> Unit = {},
) {
    val textFieldState = rememberTextFieldState(initialText = value)
    val latestOnValueChange by rememberUpdatedState(onValueChange)
    val pendingEchoes = remember { ArrayDeque<String>() }
    var lastDispatched by remember { mutableStateOf(value) }

    LaunchedEffect(textFieldState) {
        snapshotFlow { textFieldState.text.toString() }.collect { current ->
            if (current != lastDispatched) {
                lastDispatched = current
                pendingEchoes.addLast(current)
                latestOnValueChange(current)
            }
        }
    }

    LaunchedEffect(value) {
        val echoIndex = pendingEchoes.indexOf(value)
        if (echoIndex >= 0) {
            repeat(echoIndex + 1) { pendingEchoes.removeFirst() }
        } else if (value != textFieldState.text.toString()) {
            pendingEchoes.clear()
            lastDispatched = value
            textFieldState.setTextAndPlaceCursorAtEnd(value)
        }
    }

    val resolvedTextStyle =
        if (enabled) {
            textStyle
        } else {
            textStyle.copy(color = textStyle.color.copy(alpha = 0.6f))
        }
    val lineLimits =
        if (singleLine) {
            TextFieldLineLimits.SingleLine
        } else {
            TextFieldLineLimits.MultiLine(minHeightInLines = minLines, maxHeightInLines = maxLines)
        }

    BasicTextField(
        state = textFieldState,
        enabled = enabled,
        lineLimits = lineLimits,
        textStyle = resolvedTextStyle,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
        modifier =
            modifier
                .fillMaxWidth()
                .onFocusChanged { onFocusChanged(it.isFocused) },
        decorator = { innerTextField ->
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.TopStart,
            ) {
                if (textFieldState.text.isEmpty() && !placeholder.isNullOrBlank()) {
                    Text(
                        text = placeholder,
                        style = textStyle,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                        maxLines = if (singleLine) 1 else minLines,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                innerTextField()
            }
        },
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun EditableSectionBlock(
    section: EditableSectionState,
    state: AccountEditState,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val chunks = remember(section.fields) { partitionSectionFields(section.fields) }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        section.title?.let { title ->
            Text(
                text = title.resolveText(),
                style = MaterialTheme.typography.titleSmallEmphasized,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 12.dp),
            )
        }
        chunks.forEach { chunk ->
            when (chunk) {
                is SectionFieldChunk.StandardRun -> {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
                    ) {
                        chunk.fields.forEachIndexed { index, field ->
                            val shapes = ListItemDefaults.segmentedShapes2(index, chunk.fields.size)
                            when (field) {
                                is EditableFieldState.Text -> {
                                    val keyboardType =
                                        when (field.inputKind) {
                                            AccountEditField.Text.InputKind.Plain -> KeyboardType.Text
                                            AccountEditField.Text.InputKind.Url -> KeyboardType.Uri
                                            AccountEditField.Text.InputKind.Date -> KeyboardType.Ascii
                                        }
                                    SegmentedInputCard(
                                        shape = shapes.shape,
                                        label = field.label.resolveText(),
                                        value = field.value,
                                        onValueChange = { state.updateTextField(field.id, it) },
                                        placeholder = field.placeholder?.resolveText(),
                                        description = field.description?.resolveText(),
                                        errorText = field.error?.toDisplayText(),
                                        currentLength = field.currentLength,
                                        maxLength = field.maxLength,
                                        singleLine = field.singleLine,
                                        enabled = enabled,
                                        keyboardType = keyboardType,
                                        minLines = if (field.singleLine) 1 else 2,
                                        maxLines = if (field.singleLine) 1 else 6,
                                    )
                                }

                                is EditableFieldState.Toggle -> {
                                    EditableToggleItem(
                                        field = field,
                                        shapes = shapes,
                                        enabled = enabled,
                                        onToggle = { state.updateToggleField(field.id, it) },
                                    )
                                }

                                is EditableFieldState.SingleSelect -> {
                                    EditableSingleSelectField(
                                        field = field,
                                        shapes = shapes,
                                        enabled = enabled,
                                        onSelect = { selectedId ->
                                            state.updateSingleSelectField(field.id, selectedId)
                                        },
                                    )
                                }

                                is EditableFieldState.KeyValueList -> {}
                            }
                        }
                    }
                }

                is SectionFieldChunk.KeyValueGroup -> {
                    EditableKeyValueListField(
                        field = chunk.field,
                        enabled = enabled,
                        onUpdateKey = { rowId, key ->
                            state.updateKeyValueKey(chunk.field.id, rowId, key)
                        },
                        onUpdateValue = { rowId, value ->
                            state.updateKeyValueValue(chunk.field.id, rowId, value)
                        },
                        onAddItem = { state.addKeyValueItem(chunk.field.id) },
                        onRemoveItem = { rowId -> state.removeKeyValueItem(chunk.field.id, rowId) },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun EditableToggleItem(
    field: EditableFieldState.Toggle,
    shapes: ListItemShapes,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SegmentedListItem(
            onClick = {
                if (enabled) {
                    onToggle(!field.value)
                }
            },
            enabled = enabled,
            shapes = shapes,
            content = { Text(text = field.label.resolveText()) },
            supportingContent = field.description?.let { desc -> { Text(text = desc.resolveText()) } },
            trailingContent = {
                Switch(
                    checked = field.value,
                    onCheckedChange = onToggle,
                    enabled = enabled,
                    thumbContent =
                        if (field.value) {
                            {
                                FAIcon(
                                    imageVector = FontAwesomeIcons.Solid.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(SwitchDefaults.IconSize - 4.dp),
                                )
                            }
                        } else {
                            null
                        },
                )
            },
        )
        field.error?.let { error ->
            Text(
                text = error.toDisplayText(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 12.dp),
            )
        }
    }
}

private class AnimatedKeyValueEntry(
    val id: Long,
    var lastRow: EditableKeyValueRow,
    var lastShape: Shape,
    val visibleState: MutableTransitionState<Boolean>,
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun EditableKeyValueListField(
    field: EditableFieldState.KeyValueList,
    enabled: Boolean,
    onUpdateKey: (rowId: Long, key: String) -> Unit,
    onUpdateValue: (rowId: Long, value: String) -> Unit,
    onAddItem: () -> Unit,
    onRemoveItem: (rowId: Long) -> Unit,
) {
    val motionScheme = MaterialTheme.motionScheme
    val keyPlaceholder =
        field.keyPlaceholder?.resolveText()
            ?: UiText.Localized(UiStrings.AccountEditFieldKeyPlaceholder).resolveText()
    val valuePlaceholder =
        field.valuePlaceholder?.resolveText()
            ?: UiText.Localized(UiStrings.AccountEditFieldValuePlaceholder).resolveText()
    val canAddMore = field.items.size < field.maxItems
    val totalSegments = field.items.size + if (canAddMore) 1 else 0
    val defaultRowShape = ListItemDefaults.single().shape
    val incomingById = remember(field.items) { field.items.associateBy { it.id } }
    val itemIds = remember(field.items) { field.items.map { it.id } }

    val renderedRows =
        remember(field.id) {
            mutableStateListOf<AnimatedKeyValueEntry>().apply {
                field.items.forEach { row ->
                    add(
                        AnimatedKeyValueEntry(
                            id = row.id,
                            lastRow = row,
                            lastShape = defaultRowShape,
                            visibleState = MutableTransitionState(true),
                        ),
                    )
                }
            }
        }

    val activeShapesById =
        itemIds
            .mapIndexed { index, id ->
                id to ListItemDefaults.segmentedShapes2(index, totalSegments.coerceAtLeast(1)).shape
            }.toMap()

    SideEffect {
        renderedRows.forEach { rendered ->
            incomingById[rendered.id]?.let { live ->
                rendered.lastRow = live
            }
            activeShapesById[rendered.id]?.let { shape ->
                rendered.lastShape = shape
            }
        }
    }

    LaunchedEffect(itemIds) {
        val currentIds = itemIds.toSet()
        renderedRows.forEach { rendered ->
            if (rendered.id in currentIds) {
                if (!rendered.visibleState.targetState) {
                    rendered.visibleState.targetState = true
                }
            } else if (rendered.visibleState.targetState) {
                rendered.visibleState.targetState = false
            }
        }
        field.items.forEachIndexed { targetIndex, incoming ->
            if (renderedRows.none { it.id == incoming.id }) {
                val entry =
                    AnimatedKeyValueEntry(
                        id = incoming.id,
                        lastRow = incoming,
                        lastShape = defaultRowShape,
                        visibleState = MutableTransitionState(false).apply { targetState = true },
                    )
                val prevId = field.items.getOrNull(targetIndex - 1)?.id
                val insertIndex =
                    if (prevId != null) {
                        val prevRenderedIndex = renderedRows.indexOfFirst { it.id == prevId }
                        if (prevRenderedIndex >= 0) prevRenderedIndex + 1 else renderedRows.size
                    } else {
                        0
                    }
                renderedRows.add(insertIndex.coerceIn(0, renderedRows.size), entry)
            }
        }
    }

    LaunchedEffect(renderedRows) {
        snapshotFlow {
            renderedRows
                .filter { !it.visibleState.targetState && !it.visibleState.currentState && it.visibleState.isIdle }
                .map { it.id }
        }.collect { finishedIds ->
            if (finishedIds.isNotEmpty()) {
                val finishedSet = finishedIds.toSet()
                renderedRows.removeAll { it.id in finishedSet }
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = field.label.resolveText(),
                    style = MaterialTheme.typography.labelLargeEmphasized,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                field.description?.let { desc ->
                    Text(
                        text = desc.resolveText(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = 12.dp),
            ) {
                AnimatedContent(
                    targetState = field.items.size,
                    transitionSpec = {
                        val direction = if (targetState > initialState) 1 else -1
                        (
                            slideInVertically(motionScheme.fastSpatialSpec()) { it / 2 * direction } +
                                fadeIn(motionScheme.fastEffectsSpec())
                        ) togetherWith (
                            slideOutVertically(motionScheme.fastSpatialSpec()) { -it / 2 * direction } +
                                fadeOut(motionScheme.fastEffectsSpec())
                        )
                    },
                    label = "keyValueCount",
                ) { count ->
                    Text(
                        text = "$count",
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                    )
                }
                Text(
                    text = " / ${field.maxItems}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f),
                )
            }
        }

        if (renderedRows.isNotEmpty() || canAddMore) {
            Column(modifier = Modifier.fillMaxWidth()) {
                renderedRows.forEach { rendered ->
                    key(rendered.id) {
                        val liveEntry = incomingById[rendered.id]
                        val entry = liveEntry ?: rendered.lastRow
                        val rowShape = activeShapesById[rendered.id] ?: rendered.lastShape
                        val rowEnabled = enabled && liveEntry != null && rendered.visibleState.targetState

                        AnimatedVisibility(
                            visibleState = rendered.visibleState,
                            enter =
                                expandVertically(
                                    animationSpec = motionScheme.defaultSpatialSpec(),
                                    expandFrom = Alignment.Top,
                                ) + fadeIn(motionScheme.defaultEffectsSpec()),
                            exit =
                                shrinkVertically(
                                    animationSpec = motionScheme.defaultSpatialSpec(),
                                    shrinkTowards = Alignment.Top,
                                ) + fadeOut(motionScheme.fastEffectsSpec()),
                        ) {
                            var isKeyFocused by remember { mutableStateOf(false) }
                            var isValueFocused by remember { mutableStateOf(false) }
                            val isRowFocused = rowEnabled && (isKeyFocused || isValueFocused)
                            Box(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .padding(bottom = ListItemDefaults.SegmentedGap),
                            ) {
                                Surface(
                                    shape = rowShape,
                                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                                    border =
                                        if (isRowFocused) {
                                            BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
                                        } else {
                                            null
                                        },
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Column(
                                        modifier =
                                            Modifier
                                                .fillMaxWidth()
                                                .padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 14.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            ExpressiveBareTextField(
                                                value = entry.key,
                                                onValueChange = { newKey ->
                                                    if (rowEnabled) {
                                                        onUpdateKey(entry.id, newKey)
                                                    }
                                                },
                                                placeholder = keyPlaceholder,
                                                enabled = rowEnabled,
                                                singleLine = true,
                                                minLines = 1,
                                                maxLines = 1,
                                                keyboardType = KeyboardType.Text,
                                                textStyle =
                                                    MaterialTheme.typography.titleSmallEmphasized.copy(
                                                        color = MaterialTheme.colorScheme.onSurface,
                                                    ),
                                                modifier = Modifier.weight(1f),
                                                onFocusChanged = { isKeyFocused = it },
                                            )
                                            FilledTonalIconButton(
                                                onClick = {
                                                    if (rowEnabled) {
                                                        onRemoveItem(entry.id)
                                                    }
                                                },
                                                shapes = IconButtonDefaults.shapes(),
                                                enabled = rowEnabled,
                                                colors =
                                                    IconButtonDefaults.filledTonalIconButtonColors(
                                                        containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f),
                                                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                                    ),
                                                modifier = Modifier.size(34.dp),
                                            ) {
                                                FAIcon(
                                                    imageVector = FontAwesomeIcons.Solid.Trash,
                                                    contentDescription = stringResource(id = R.string.delete),
                                                    modifier = Modifier.size(13.dp),
                                                )
                                            }
                                        }
                                        HorizontalDivider(
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                                        )
                                        ExpressiveBareTextField(
                                            value = entry.value,
                                            onValueChange = { newValue ->
                                                if (rowEnabled) {
                                                    onUpdateValue(entry.id, newValue)
                                                }
                                            },
                                            placeholder = valuePlaceholder,
                                            enabled = rowEnabled,
                                            singleLine = true,
                                            minLines = 1,
                                            maxLines = 1,
                                            keyboardType = KeyboardType.Text,
                                            textStyle =
                                                MaterialTheme.typography.bodyLarge.copy(
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                ),
                                            onFocusChanged = { isValueFocused = it },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                AnimatedVisibility(
                    visible = canAddMore,
                    enter =
                        expandVertically(
                            animationSpec = motionScheme.defaultSpatialSpec(),
                            expandFrom = Alignment.Top,
                        ) + fadeIn(motionScheme.defaultEffectsSpec()),
                    exit =
                        shrinkVertically(
                            animationSpec = motionScheme.defaultSpatialSpec(),
                            shrinkTowards = Alignment.Top,
                        ) + fadeOut(motionScheme.fastEffectsSpec()),
                ) {
                    val addRowIndex = field.items.size
                    val addRowCount = (addRowIndex + 1).coerceAtLeast(1)
                    SegmentedListItem(
                        onClick = onAddItem,
                        enabled = enabled,
                        shapes = ListItemDefaults.segmentedShapes2(addRowIndex, addRowCount),
                        leadingContent = {
                            Box(
                                modifier =
                                    Modifier
                                        .size(32.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primaryContainer),
                                contentAlignment = Alignment.Center,
                            ) {
                                FAIcon(
                                    imageVector = FontAwesomeIcons.Solid.Plus,
                                    contentDescription = null,
                                    modifier = Modifier.size(13.dp),
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                )
                            }
                        },
                        content = {
                            Text(
                                text = UiText.Localized(UiStrings.AccountEditAddField).resolveText(),
                                style = MaterialTheme.typography.labelLargeEmphasized,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        },
                    )
                }
            }
        }

        field.error?.let { error ->
            Text(
                text = error.toDisplayText(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 12.dp),
            )
        }
    }
}

private data class SelectChoiceItem(
    val id: String?,
    val label: String,
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun EditableSingleSelectField(
    field: EditableFieldState.SingleSelect,
    shapes: ListItemShapes,
    enabled: Boolean,
    onSelect: (String?) -> Unit,
) {
    val motionScheme = MaterialTheme.motionScheme
    val noneLabel = UiText.Localized(UiStrings.AccountEditNone).resolveText()
    val choices =
        buildList {
            if (field.allowNone) {
                add(SelectChoiceItem(id = null, label = noneLabel))
            }
            field.options.forEach { option ->
                add(SelectChoiceItem(id = option.id, label = option.label.resolveText()))
            }
        }
    var expanded by remember { mutableStateOf(false) }
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = motionScheme.fastSpatialSpec(),
        label = "singleSelectChevronRotation",
    )
    val selectedOptionLabel =
        field.selectedId
            ?.let { id ->
                field.options
                    .firstOrNull { it.id == id }
                    ?.label
                    ?.resolveText()
            }
            ?: noneLabel
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        SegmentedListItem(
            checked = expanded,
            onCheckedChange = {
                if (enabled) {
                    expanded = it
                }
            },
            enabled = enabled,
            shapes = shapes,
            content = { Text(text = field.label.resolveText()) },
            supportingContent = field.description?.let { desc -> { Text(text = desc.resolveText()) } },
            trailingContent = {
                Box {
                    FilledTonalButton(
                        onClick = {
                            if (enabled) {
                                expanded = true
                            }
                        },
                        shapes = ButtonDefaults.shapes(),
                        enabled = enabled,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = selectedOptionLabel,
                                style = MaterialTheme.typography.labelLargeEmphasized,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            FAIcon(
                                imageVector = FontAwesomeIcons.Solid.ChevronDown,
                                contentDescription = null,
                                modifier =
                                    Modifier
                                        .size(11.dp)
                                        .graphicsLayer { rotationZ = chevronRotation },
                            )
                        }
                    }
                    FlareDropdownMenu(
                        expanded = expanded,
                        onDismissRequest = { expanded = false },
                    ) {
                        choices.forEach { choice ->
                            val isSelected = field.selectedId == choice.id
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = choice.label,
                                        style =
                                            if (isSelected) {
                                                MaterialTheme.typography.labelLargeEmphasized
                                            } else {
                                                MaterialTheme.typography.bodyLarge
                                            },
                                        color =
                                            if (isSelected) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            },
                                    )
                                },
                                trailingIcon =
                                    if (isSelected) {
                                        {
                                            FAIcon(
                                                imageVector = FontAwesomeIcons.Solid.Check,
                                                contentDescription = null,
                                                modifier = Modifier.size(12.dp),
                                                tint = MaterialTheme.colorScheme.primary,
                                            )
                                        }
                                    } else {
                                        null
                                    },
                                onClick = {
                                    expanded = false
                                    onSelect(choice.id)
                                },
                            )
                        }
                    }
                }
            },
        )
        field.error?.let { error ->
            Text(
                text = error.toDisplayText(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 12.dp),
            )
        }
    }
}

private fun UiIcon.toSettingBadgeColor(): ThemeIconData.Color =
    when (this) {
        UiIcon.List -> ThemeIconData.Color.DeepTeal
        UiIcon.Settings -> ThemeIconData.Color.RoyalPurple
        UiIcon.World -> ThemeIconData.Color.SapphireBlue
        else -> ThemeIconData.Color.ImperialMagenta
    }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AccountSettingEntriesSection(
    entries: List<AccountSettingEntry>,
    showHeader: Boolean,
    onEntryClick: (AccountSettingEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
    ) {
        if (showHeader) {
            Text(
                text = UiText.Localized(UiStrings.AccountEditSectionAccountSettings).resolveText(),
                style = MaterialTheme.typography.titleSmallEmphasized,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 12.dp, bottom = 6.dp),
            )
        }
        entries.forEachIndexed { index, entry ->
            SegmentedListItem(
                onClick = { onEntryClick(entry) },
                shapes = ListItemDefaults.segmentedShapes2(index, entries.size),
                leadingContent = {
                    ThemedIcon(
                        imageVector = entry.icon.toImageVector(),
                        contentDescription = null,
                        color = entry.icon.toSettingBadgeColor(),
                    )
                },
                content = { Text(text = entry.title.resolveText()) },
                supportingContent = entry.subtitle?.let { subtitle -> { Text(text = subtitle.resolveText()) } },
                trailingContent = {
                    FAIcon(
                        imageVector = FontAwesomeIcons.Solid.ChevronRight,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
            )
        }
    }
}

@Composable
private fun AccountEditValidationError.toDisplayText(): String =
    when (this) {
        AccountEditValidationError.Required -> {
            UiText.Localized(UiStrings.AccountEditErrorBlank).resolveText()
        }

        is AccountEditValidationError.TooLong -> {
            "${UiText.Localized(UiStrings.AccountEditErrorTooLong).resolveText()} ($maxLength)"
        }

        AccountEditValidationError.InvalidUrl -> {
            UiText.Localized(UiStrings.AccountEditErrorInvalidUrl).resolveText()
        }

        AccountEditValidationError.InvalidDate -> {
            UiText.Localized(UiStrings.AccountEditErrorInvalidDate).resolveText()
        }
    }

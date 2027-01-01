package dev.dimension.flare.ui.screen.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import compose.icons.FontAwesomeIcons
import compose.icons.fontawesomeicons.Solid
import compose.icons.fontawesomeicons.solid.ArrowLeft
import compose.icons.fontawesomeicons.solid.Camera
import compose.icons.fontawesomeicons.solid.ChevronRight
import compose.icons.fontawesomeicons.solid.Image
import compose.icons.fontawesomeicons.solid.Link
import compose.icons.fontawesomeicons.solid.Plus
import compose.icons.fontawesomeicons.solid.RotateLeft
import compose.icons.fontawesomeicons.solid.Trash
import compose.icons.fontawesomeicons.solid.User
import compose.icons.fontawesomeicons.solid.Xmark
import dev.dimension.flare.LocalWindowPadding
import dev.dimension.flare.Res
import dev.dimension.flare.account_edit_unsupported_image_type
import dev.dimension.flare.account_item_error_message
import dev.dimension.flare.cancel
import dev.dimension.flare.common.FileItem
import dev.dimension.flare.common.MimeTypes
import dev.dimension.flare.data.datasource.microblog.account.AccountEditField
import dev.dimension.flare.data.datasource.microblog.account.AccountEditValidationError
import dev.dimension.flare.data.datasource.microblog.account.AccountSettingDestination
import dev.dimension.flare.data.datasource.microblog.account.AccountSettingEntry
import dev.dimension.flare.data.datasource.microblog.account.ProfileImageChange
import dev.dimension.flare.delete
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.navigate_back
import dev.dimension.flare.ok
import dev.dimension.flare.status_loadmore_error_retry
import dev.dimension.flare.ui.component.CardExpanderItem
import dev.dimension.flare.ui.component.FAIcon
import dev.dimension.flare.ui.component.FlareScrollBar
import dev.dimension.flare.ui.component.Header
import dev.dimension.flare.ui.component.NetworkImage
import dev.dimension.flare.ui.component.resolveText
import dev.dimension.flare.ui.component.shimmerPlaceholder
import dev.dimension.flare.ui.component.toImageVector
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
import dev.dimension.flare.ui.route.Route
import dev.dimension.flare.ui.theme.LocalComposeWindow
import dev.dimension.flare.ui.theme.screenHorizontalPadding
import io.github.composefluent.ExperimentalFluentApi
import io.github.composefluent.FluentTheme
import io.github.composefluent.background.Layer
import io.github.composefluent.component.AccentButton
import io.github.composefluent.component.Button
import io.github.composefluent.component.ComboBox
import io.github.composefluent.component.ContentDialog
import io.github.composefluent.component.ContentDialogButton
import io.github.composefluent.component.ExpanderItemSeparator
import io.github.composefluent.component.InfoBar
import io.github.composefluent.component.InfoBarSeverity
import io.github.composefluent.component.MenuFlyoutContainer
import io.github.composefluent.component.MenuFlyoutItem
import io.github.composefluent.component.MenuFlyoutScope
import io.github.composefluent.component.SubtleButton
import io.github.composefluent.component.Switcher
import io.github.composefluent.component.Text
import io.github.composefluent.component.TextField
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.tlaster.precompose.molecule.producePresenter
import org.jetbrains.compose.resources.stringResource
import java.awt.FileDialog
import java.io.FilenameFilter

private val AccountEditBannerHeight = 160.dp
private val AccountEditAvatarSize = 88.dp
private val AccountEditMaxContentWidth = 680.dp
private val AccountEditDesktopCardShape = RoundedCornerShape(8.dp)

private enum class DesktopImagePickerTarget {
    Banner,
    Avatar,
}

internal fun filterDesktopAccountSettingEntries(entries: List<AccountSettingEntry>): ImmutableList<AccountSettingEntry> =
    entries
        .filterNot { entry ->
            entry is AccountSettingEntry.Navigation &&
                entry.destination is AccountSettingDestination.PluginSettingsPage
        }.toImmutableList()

internal fun dispatchDesktopAccountSettingDestination(
    destination: AccountSettingDestination,
    onNavigate: (Route) -> Unit,
    onOpenExternalUrl: (String) -> Unit,
) {
    when (destination) {
        is AccountSettingDestination.NostrRelays -> {
            onNavigate(Route.NostrRelays(destination.accountKey))
        }

        is AccountSettingDestination.ExternalUrl -> {
            onOpenExternalUrl(destination.url)
        }

        // Compose Desktop has no native WebView container for PluginSettingsFacadeV1.
        is AccountSettingDestination.PluginSettingsPage -> {}
    }
}

@Composable
internal fun AccountEditScreen(
    accountKey: MicroBlogKey,
    onBack: () -> Unit,
    onNavigate: (Route) -> Unit,
    onOpenExternalUrl: (String) -> Unit,
) {
    val state by producePresenter(key = "account_edit_$accountKey") {
        remember(accountKey) { AccountEditPresenter(accountKey) }.invoke()
    }
    AccountEditScreenContent(
        accountKey = accountKey,
        state = state,
        onBack = onBack,
        onNavigate = onNavigate,
        onOpenExternalUrl = onOpenExternalUrl,
    )
}

@Composable
internal fun AccountEditScreenContent(
    accountKey: MicroBlogKey,
    state: AccountEditState,
    onBack: () -> Unit,
    onNavigate: (Route) -> Unit,
    onOpenExternalUrl: (String) -> Unit,
) {
    val window = LocalComposeWindow.current

    var showDiscardDialog by remember(accountKey) { mutableStateOf(false) }
    var activeUrlDialogTarget by remember(accountKey) { mutableStateOf<DesktopImagePickerTarget?>(null) }
    var imagePickErrorMime by remember(accountKey) { mutableStateOf<String?>(null) }

    val shouldConfirmDiscard = state.hasUnsavedChanges
    val requestBack: () -> Unit = {
        if (shouldConfirmDiscard) {
            showDiscardDialog = true
        } else {
            onBack()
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
    val visibleSettingEntries =
        remember(state.settingEntries) {
            filterDesktopAccountSettingEntries(state.settingEntries)
        }
    val scrollState = rememberScrollState()

    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .padding(LocalWindowPadding.current)
                .onPreviewKeyEvent { event ->
                    if (
                        event.type == KeyEventType.KeyDown &&
                        event.key == Key.Escape &&
                        activeUrlDialogTarget == null &&
                        !showDiscardDialog
                    ) {
                        requestBack()
                        true
                    } else {
                        false
                    }
                },
    ) {
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                modifier =
                    Modifier
                        .widthIn(max = AccountEditMaxContentWidth)
                        .fillMaxWidth()
                        .padding(horizontal = screenHorizontalPadding, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SubtleButton(onClick = requestBack, iconOnly = true) {
                    FAIcon(
                        imageVector = FontAwesomeIcons.Solid.ArrowLeft,
                        contentDescription = stringResource(Res.string.navigate_back),
                    )
                }
                Text(
                    text = titleText,
                    style = FluentTheme.typography.title,
                )
                Spacer(modifier = Modifier.weight(1f))
                if (state.availability.canEditProfile) {
                    DesktopAccountEditSaveButton(
                        enabled = state.canSave,
                        onClick = {
                            if (state.save()) {
                                onBack()
                            }
                        },
                    )
                }
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            FlareScrollBar(
                state = scrollState,
                modifier = Modifier.fillMaxSize(),
            ) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(scrollState)
                            .padding(top = 4.dp, bottom = 28.dp),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    Column(
                        modifier =
                            Modifier
                                .widthIn(max = AccountEditMaxContentWidth)
                                .fillMaxWidth()
                                .padding(horizontal = screenHorizontalPadding),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        imagePickErrorMime?.let { rejectedMime ->
                            InfoBar(
                                title = { Text(titleText) },
                                message = { Text(stringResource(Res.string.account_edit_unsupported_image_type, rejectedMime)) },
                                severity = InfoBarSeverity.Critical,
                                action = {
                                    SubtleButton(
                                        onClick = { imagePickErrorMime = null },
                                        iconOnly = true,
                                    ) {
                                        FAIcon(
                                            imageVector = FontAwesomeIcons.Solid.Xmark,
                                            contentDescription = stringResource(Res.string.cancel),
                                            modifier = Modifier.size(14.dp),
                                        )
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }

                        if (state.availability.canEditProfile) {
                            AnimatedContent(
                                targetState = state.profileDraftState,
                                contentKey = { draftState -> draftState?.let { it::class } },
                                transitionSpec = {
                                    fadeIn(tween(220)) togetherWith fadeOut(tween(150))
                                },
                                label = "desktopAccountEditDraftState",
                            ) { draftState ->
                                Column(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalArrangement = Arrangement.spacedBy(16.dp),
                                ) {
                                    when (draftState) {
                                        is UiState.Loading -> {
                                            DesktopAccountEditLoadingPlaceholder()
                                        }

                                        is UiState.Error -> {
                                            DesktopProfileDraftErrorCard(
                                                error = draftState.throwable,
                                                onRetry = state::retryLoad,
                                            )
                                        }

                                        is UiState.Success -> {
                                            DesktopAccountEditFormContent(
                                                form = draftState.data,
                                                state = state,
                                                onPickBanner = {
                                                    when (
                                                        val result =
                                                            pickImage(window, draftState.data.banner?.supportedMimeTypes)
                                                    ) {
                                                        DesktopPickImageResult.Cancelled -> {}

                                                        is DesktopPickImageResult.Selected -> {
                                                            imagePickErrorMime = null
                                                            state.setBannerFile(result.file)
                                                        }

                                                        is DesktopPickImageResult.Rejected -> {
                                                            imagePickErrorMime = result.mimeType ?: result.fileName
                                                        }
                                                    }
                                                },
                                                onPickAvatar = {
                                                    when (
                                                        val result =
                                                            pickImage(window, draftState.data.avatar?.supportedMimeTypes)
                                                    ) {
                                                        DesktopPickImageResult.Cancelled -> {}

                                                        is DesktopPickImageResult.Selected -> {
                                                            imagePickErrorMime = null
                                                            state.setAvatarFile(result.file)
                                                        }

                                                        is DesktopPickImageResult.Rejected -> {
                                                            imagePickErrorMime = result.mimeType ?: result.fileName
                                                        }
                                                    }
                                                },
                                                onEnterBannerUrl = {
                                                    activeUrlDialogTarget = DesktopImagePickerTarget.Banner
                                                },
                                                onEnterAvatarUrl = {
                                                    activeUrlDialogTarget = DesktopImagePickerTarget.Avatar
                                                },
                                            )
                                        }

                                        null -> {}
                                    }
                                }
                            }
                        }

                        if (visibleSettingEntries.isNotEmpty()) {
                            DesktopAccountSettingEntriesSection(
                                entries = visibleSettingEntries,
                                showHeader = state.availability.canEditProfile,
                                onEntryClick = { entry ->
                                    when (entry) {
                                        is AccountSettingEntry.Navigation -> {
                                            dispatchDesktopAccountSettingDestination(
                                                destination = entry.destination,
                                                onNavigate = onNavigate,
                                                onOpenExternalUrl = onOpenExternalUrl,
                                            )
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showDiscardDialog) {
        ContentDialog(
            visible = true,
            title = UiText.Localized(UiStrings.AccountEditDiscardTitle).resolveText(),
            content = {
                Text(
                    text = UiText.Localized(UiStrings.AccountEditDiscardMessage).resolveText(),
                    modifier = Modifier.padding(16.dp),
                )
            },
            primaryButtonText = UiText.Localized(UiStrings.AccountEditDiscardConfirm).resolveText(),
            closeButtonText = UiText.Localized(UiStrings.Cancel).resolveText(),
            onButtonClick = { button ->
                showDiscardDialog = false
                if (button == ContentDialogButton.Primary) {
                    onBack()
                }
            },
        )
    }

    val currentForm = (state.profileDraftState as? UiState.Success)?.data
    activeUrlDialogTarget?.let { target ->
        val slot =
            when (target) {
                DesktopImagePickerTarget.Banner -> currentForm?.banner
                DesktopImagePickerTarget.Avatar -> currentForm?.avatar
            }
        if (slot != null) {
            val initialUrl =
                when (val change = slot.change) {
                    is ProfileImageChange.SetUrl -> change.url
                    else -> slot.currentUrl.orEmpty()
                }
            DesktopImageUrlInputDialog(
                title =
                    UiText
                        .Localized(
                            if (target == DesktopImagePickerTarget.Banner) {
                                UiStrings.AccountEditBanner
                            } else {
                                UiStrings.AccountEditAvatar
                            },
                        ).resolveText(),
                initialUrl = initialUrl,
                onDismiss = { activeUrlDialogTarget = null },
                onConfirm = { url ->
                    when (target) {
                        DesktopImagePickerTarget.Banner -> state.setBannerUrl(url)
                        DesktopImagePickerTarget.Avatar -> state.setAvatarUrl(url)
                    }
                    activeUrlDialogTarget = null
                },
            )
        } else {
            activeUrlDialogTarget = null
        }
    }
}

@Composable
private fun DesktopAccountEditSaveButton(
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scale by animateFloatAsState(
        targetValue = if (enabled) 1f else 0.96f,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "desktopAccountEditSaveScale",
    )
    val alpha by animateFloatAsState(
        targetValue = if (enabled) 1f else 0.82f,
        animationSpec = tween(200),
        label = "desktopAccountEditSaveAlpha",
    )
    AccentButton(
        onClick = onClick,
        disabled = !enabled,
        modifier =
            modifier.graphicsLayer {
                scaleX = scale
                scaleY = scale
                this.alpha = alpha
            },
    ) {
        Text(UiText.Localized(UiStrings.AccountEditSave).resolveText())
    }
}

@Composable
private fun DesktopAccountEditLoadingPlaceholder(modifier: Modifier = Modifier) {
    val cutoutRingColor = FluentTheme.colors.background.mica.base
    val boneShape = RoundedCornerShape(4.dp)

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Hero banner + overlapping avatar skeleton
        Box(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(AccountEditBannerHeight)
                            .shimmerPlaceholder(visible = true, shape = AccountEditDesktopCardShape),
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
                        .padding(3.dp),
            ) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .shimmerPlaceholder(visible = true, shape = CircleShape),
                )
            }
        }

        // Core card (Display name & Bio) skeleton
        Layer(
            shape = AccountEditDesktopCardShape,
            color = FluentTheme.colors.background.card.default,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(
                        modifier =
                            Modifier
                                .width(88.dp)
                                .height(12.dp)
                                .shimmerPlaceholder(visible = true, shape = boneShape),
                    )
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(32.dp)
                                .shimmerPlaceholder(visible = true, shape = boneShape),
                    )
                }
                ExpanderItemSeparator()
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(
                        modifier =
                            Modifier
                                .width(48.dp)
                                .height(12.dp)
                                .shimmerPlaceholder(visible = true, shape = boneShape),
                    )
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(84.dp)
                                .shimmerPlaceholder(visible = true, shape = boneShape),
                    )
                }
            }
        }

        // Options section skeleton
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier =
                    Modifier
                        .width(120.dp)
                        .height(16.dp)
                        .shimmerPlaceholder(visible = true, shape = boneShape),
            )
            val rowTitleWidths = listOf(0.36f, 0.44f, 0.32f)
            val trailingWidths = listOf(44.dp, 96.dp, 44.dp)
            rowTitleWidths.forEachIndexed { index, widthFraction ->
                Layer(
                    shape = AccountEditDesktopCardShape,
                    color = FluentTheme.colors.background.card.default,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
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
                                        .height(14.dp)
                                        .shimmerPlaceholder(visible = true, shape = boneShape),
                            )
                            Box(
                                modifier =
                                    Modifier
                                        .fillMaxWidth(widthFraction + 0.18f)
                                        .height(11.dp)
                                        .shimmerPlaceholder(visible = true, shape = boneShape),
                            )
                        }
                        Spacer(modifier = Modifier.width(16.dp))
                        Box(
                            modifier =
                                Modifier
                                    .width(trailingWidths[index])
                                    .height(26.dp)
                                    .shimmerPlaceholder(visible = true, shape = RoundedCornerShape(13.dp)),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DesktopProfileDraftErrorCard(
    error: Throwable,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    CardExpanderItem(
        heading = {
            Text(
                text =
                    error.message?.takeIf { it.isNotBlank() }
                        ?: stringResource(Res.string.account_item_error_message),
            )
        },
        trailing = {
            Button(onClick = onRetry) {
                Text(stringResource(Res.string.status_loadmore_error_retry))
            }
        },
        icon = null,
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
private fun DesktopAccountEditFormContent(
    form: AccountEditFormState,
    state: AccountEditState,
    onPickBanner: () -> Unit,
    onPickAvatar: () -> Unit,
    onEnterBannerUrl: () -> Unit,
    onEnterAvatarUrl: () -> Unit,
) {
    val enabled = true
    if (form.banner != null || form.avatar != null) {
        DesktopProfileImagesEditor(
            banner = form.banner,
            avatar = form.avatar,
            enabled = enabled,
            onPickBanner = onPickBanner,
            onEnterBannerUrl = onEnterBannerUrl,
            onRemoveBanner = state::removeBanner,
            onResetBanner = state::resetBanner,
            onPickAvatar = onPickAvatar,
            onEnterAvatarUrl = onEnterAvatarUrl,
            onRemoveAvatar = state::removeAvatar,
            onResetAvatar = state::resetAvatar,
        )
    }

    if (form.displayName != null || form.bio != null) {
        Layer(
            shape = AccountEditDesktopCardShape,
            color = FluentTheme.colors.background.card.default,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                form.displayName?.let { displayName ->
                    DesktopEditableCoreTextField(
                        label = UiText.Localized(UiStrings.AccountEditDisplayName).resolveText(),
                        state = displayName,
                        singleLine = true,
                        enabled = enabled,
                        onValueChange = state::updateDisplayName,
                    )
                }
                if (form.displayName != null && form.bio != null) {
                    ExpanderItemSeparator()
                }
                form.bio?.let { bio ->
                    DesktopEditableCoreTextField(
                        label = UiText.Localized(UiStrings.AccountEditBio).resolveText(),
                        state = bio,
                        singleLine = false,
                        enabled = enabled,
                        onValueChange = state::updateBio,
                    )
                }
            }
        }
    }

    form.sections.forEach { section ->
        DesktopEditableSectionBlock(
            section = section,
            state = state,
            enabled = enabled,
        )
    }
}

@OptIn(ExperimentalFluentApi::class)
@Composable
private fun DesktopProfileImagesEditor(
    banner: EditableImageState?,
    avatar: EditableImageState?,
    enabled: Boolean,
    onPickBanner: () -> Unit,
    onEnterBannerUrl: () -> Unit,
    onRemoveBanner: () -> Unit,
    onResetBanner: () -> Unit,
    onPickAvatar: () -> Unit,
    onEnterAvatarUrl: () -> Unit,
    onRemoveAvatar: () -> Unit,
    onResetAvatar: () -> Unit,
) {
    val bannerLabel = UiText.Localized(UiStrings.AccountEditBanner).resolveText()
    val avatarLabel = UiText.Localized(UiStrings.AccountEditAvatar).resolveText()
    val cutoutRingColor = FluentTheme.colors.background.mica.base

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (banner != null) {
                    Layer(
                        shape = AccountEditDesktopCardShape,
                        color = FluentTheme.colors.background.card.default,
                        clipContent = true,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        MenuFlyoutContainer(
                            flyout = {
                                DesktopImageActionMenuItems(
                                    imageState = banner,
                                    onDismiss = { isFlyoutVisible = false },
                                    onChooseImage = onPickBanner,
                                    onEnterUrl = onEnterBannerUrl,
                                    onRemove = onRemoveBanner,
                                    onReset = onResetBanner,
                                )
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Box(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .height(AccountEditBannerHeight)
                                        .clickable(enabled = enabled) { isFlyoutVisible = true },
                            ) {
                                DesktopEditableImagePreview(
                                    imageState = banner,
                                    contentDescription = bannerLabel,
                                    isAvatar = false,
                                    modifier = Modifier.fillMaxSize(),
                                )
                                Row(
                                    modifier =
                                        Modifier
                                            .align(Alignment.BottomEnd)
                                            .padding(12.dp)
                                            .clip(CircleShape)
                                            .background(Color.Black.copy(alpha = 0.62f))
                                            .padding(horizontal = 12.dp, vertical = 6.dp),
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
                                        style = FluentTheme.typography.caption,
                                        color = Color.White,
                                    )
                                }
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
                        Modifier.padding(
                            start = 16.dp,
                            top = avatarTopPadding,
                        ),
                ) {
                    MenuFlyoutContainer(
                        flyout = {
                            DesktopImageActionMenuItems(
                                imageState = avatar,
                                onDismiss = { isFlyoutVisible = false },
                                onChooseImage = onPickAvatar,
                                onEnterUrl = onEnterAvatarUrl,
                                onRemove = onRemoveAvatar,
                                onReset = onResetAvatar,
                            )
                        },
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .size(AccountEditAvatarSize)
                                    .clickable(enabled = enabled) { isFlyoutVisible = true },
                        ) {
                            Box(
                                modifier =
                                    Modifier
                                        .fillMaxSize()
                                        .clip(CircleShape)
                                        .background(cutoutRingColor)
                                        .border(3.dp, cutoutRingColor, CircleShape),
                            ) {
                                DesktopEditableImagePreview(
                                    imageState = avatar,
                                    contentDescription = avatarLabel,
                                    isAvatar = true,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                            Box(
                                modifier =
                                    Modifier
                                        .align(Alignment.BottomEnd)
                                        .clip(CircleShape)
                                        .background(Color.Black.copy(alpha = 0.74f))
                                        .border(2.dp, cutoutRingColor, CircleShape),
                            ) {
                                FAIcon(
                                    imageVector = FontAwesomeIcons.Solid.Camera,
                                    contentDescription = avatarLabel,
                                    modifier = Modifier.padding(6.dp).size(12.dp),
                                    tint = Color.White,
                                )
                            }
                        }
                    }
                }
            }
        }

        banner?.error?.let { error ->
            Text(
                text = "$bannerLabel: ${error.toDisplayText()}",
                color = FluentTheme.colors.system.critical,
                style = FluentTheme.typography.caption,
            )
        }
        avatar?.error?.let { error ->
            Text(
                text = "$avatarLabel: ${error.toDisplayText()}",
                color = FluentTheme.colors.system.critical,
                style = FluentTheme.typography.caption,
            )
        }
    }
}

@Composable
private fun DesktopEditableImagePreview(
    imageState: EditableImageState,
    contentDescription: String,
    isAvatar: Boolean,
    modifier: Modifier = Modifier,
) {
    when (val change = imageState.change) {
        is ProfileImageChange.Upload -> {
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
                DesktopImagePlaceholder(isAvatar = isAvatar, modifier = modifier)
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
                DesktopImagePlaceholder(isAvatar = isAvatar, modifier = modifier)
            }
        }

        ProfileImageChange.Remove -> {
            DesktopImagePlaceholder(isAvatar = isAvatar, modifier = modifier)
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
                DesktopImagePlaceholder(isAvatar = isAvatar, modifier = modifier)
            }
        }
    }
}

@Composable
private fun DesktopImagePlaceholder(
    isAvatar: Boolean,
    modifier: Modifier = Modifier,
) {
    val bgModifier =
        if (isAvatar) {
            Modifier
                .background(FluentTheme.colors.background.solid.base)
                .background(
                    FluentTheme.colors.fillAccent.default
                        .copy(alpha = 0.12f),
                )
        } else {
            Modifier.background(
                Brush.linearGradient(
                    colors =
                        listOf(
                            FluentTheme.colors.fillAccent.default
                                .copy(alpha = 0.15f),
                            FluentTheme.colors.text.text.secondary
                                .copy(alpha = 0.12f),
                        ),
                ),
            )
        }
    Box(
        modifier = modifier.then(bgModifier),
        contentAlignment = Alignment.Center,
    ) {
        FAIcon(
            imageVector = if (isAvatar) FontAwesomeIcons.Solid.User else FontAwesomeIcons.Solid.Image,
            contentDescription = null,
            modifier = Modifier.size(if (isAvatar) 32.dp else 28.dp),
            tint =
                FluentTheme.colors.text.text.secondary
                    .copy(alpha = 0.72f),
        )
    }
}

@Composable
private fun MenuFlyoutScope.DesktopImageActionMenuItems(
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
    if (imageState.supportsUpload) {
        MenuFlyoutItem(
            text = { Text(UiText.Localized(UiStrings.AccountEditChooseImage).resolveText()) },
            icon = {
                FAIcon(
                    imageVector = FontAwesomeIcons.Solid.Image,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                )
            },
            onClick = {
                onDismiss()
                onChooseImage()
            },
        )
    }
    if (imageState.supportsUrlInput) {
        MenuFlyoutItem(
            text = { Text(UiText.Localized(UiStrings.AccountEditEnterImageUrl).resolveText()) },
            icon = {
                FAIcon(
                    imageVector = FontAwesomeIcons.Solid.Link,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                )
            },
            onClick = {
                onDismiss()
                onEnterUrl()
            },
        )
    }
    if (imageState.canRemove && hasImage) {
        MenuFlyoutItem(
            text = {
                Text(
                    text = UiText.Localized(UiStrings.AccountEditRemoveImage).resolveText(),
                    color = FluentTheme.colors.system.critical,
                )
            },
            icon = {
                FAIcon(
                    imageVector = FontAwesomeIcons.Solid.Trash,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                    tint = FluentTheme.colors.system.critical,
                )
            },
            onClick = {
                onDismiss()
                onRemove()
            },
        )
    }
    if (imageState.change != ProfileImageChange.Unchanged) {
        MenuFlyoutItem(
            text = { Text(UiText.Localized(UiStrings.AccountEditReset).resolveText()) },
            icon = {
                FAIcon(
                    imageVector = FontAwesomeIcons.Solid.RotateLeft,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                )
            },
            onClick = {
                onDismiss()
                onReset()
            },
        )
    }
}

@Composable
private fun DesktopImageUrlInputDialog(
    title: String,
    initialUrl: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    val urlState = rememberTextFieldState(initialText = initialUrl)
    val label = UiText.Localized(UiStrings.AccountEditEnterImageUrl).resolveText()
    ContentDialog(
        visible = true,
        title = title,
        content = {
            TextField(
                state = urlState,
                header = { Text(label) },
                placeholder = { Text("https://") },
                lineLimits = TextFieldLineLimits.SingleLine,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(16.dp)
                        .semantics { contentDescription = label },
            )
        },
        primaryButtonText = stringResource(Res.string.ok),
        closeButtonText = stringResource(Res.string.cancel),
        onButtonClick = { button ->
            when (button) {
                ContentDialogButton.Primary -> onConfirm(urlState.text.toString())
                else -> onDismiss()
            }
        },
    )
}

@Composable
private fun DesktopEditableCoreTextField(
    label: String,
    state: EditableTextState,
    singleLine: Boolean,
    enabled: Boolean,
    onValueChange: (String) -> Unit,
) {
    val errorText = state.error?.toDisplayText()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FluentControlledTextField(
            value = state.value,
            onValueChange = onValueChange,
            header = { Text(label) },
            placeholder = state.placeholder?.let { { Text(it.resolveText()) } },
            enabled = enabled,
            singleLine = singleLine,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
        )
        DesktopFieldSupportingRow(
            message = errorText,
            isError = errorText != null,
            currentLength = state.currentLength,
            maxLength = state.maxLength,
        )
    }
}

@Composable
private fun DesktopEditableSectionBlock(
    section: EditableSectionState,
    state: AccountEditState,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        section.title?.let { title ->
            Header(title.resolveText())
        }
        section.fields.forEach { field ->
            when (field) {
                is EditableFieldState.Text -> {
                    DesktopEditableSectionTextField(
                        field = field,
                        enabled = enabled,
                        onValueChange = { state.updateTextField(field.id, it) },
                    )
                }

                is EditableFieldState.Toggle -> {
                    val labelText = field.label.resolveText()
                    CardExpanderItem(
                        heading = { Text(labelText) },
                        caption = {
                            field.description?.let { desc -> Text(desc.resolveText()) }
                        },
                        icon = null,
                        onClick = {
                            if (enabled) {
                                state.updateToggleField(field.id, !field.value)
                            }
                        },
                        enabled = enabled,
                        trailing = {
                            Switcher(
                                checked = field.value,
                                onCheckStateChange = { checked ->
                                    state.updateToggleField(field.id, checked)
                                },
                                text = null,
                                enabled = enabled,
                            )
                        },
                    )
                }

                is EditableFieldState.KeyValueList -> {
                    DesktopEditableKeyValueListField(
                        field = field,
                        enabled = enabled,
                        onUpdateKey = { rowId, key ->
                            state.updateKeyValueKey(field.id, rowId, key)
                        },
                        onUpdateValue = { rowId, value ->
                            state.updateKeyValueValue(field.id, rowId, value)
                        },
                        onAddItem = { state.addKeyValueItem(field.id) },
                        onRemoveItem = { rowId -> state.removeKeyValueItem(field.id, rowId) },
                    )
                }

                is EditableFieldState.SingleSelect -> {
                    DesktopEditableSingleSelectField(
                        field = field,
                        enabled = enabled,
                        onSelect = { selectedId ->
                            state.updateSingleSelectField(field.id, selectedId)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun DesktopEditableSectionTextField(
    field: EditableFieldState.Text,
    enabled: Boolean,
    onValueChange: (String) -> Unit,
) {
    val labelText = field.label.resolveText()
    val errorText = field.error?.toDisplayText()
    val descriptionText = field.description?.resolveText()
    val keyboardType =
        when (field.inputKind) {
            AccountEditField.Text.InputKind.Plain -> KeyboardType.Text
            AccountEditField.Text.InputKind.Url -> KeyboardType.Uri
            AccountEditField.Text.InputKind.Date -> KeyboardType.Ascii
        }
    Layer(
        shape = AccountEditDesktopCardShape,
        color = FluentTheme.colors.background.card.default,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            FluentControlledTextField(
                value = field.value,
                onValueChange = onValueChange,
                header = { Text(labelText) },
                placeholder = field.placeholder?.let { { Text(it.resolveText()) } },
                enabled = enabled,
                singleLine = field.singleLine,
                keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = labelText },
            )
            DesktopFieldSupportingRow(
                message = errorText ?: descriptionText,
                isError = errorText != null,
                currentLength = field.currentLength,
                maxLength = field.maxLength,
            )
        }
    }
}

private class DesktopAnimatedKeyValueEntry(
    val id: Long,
    var lastRow: EditableKeyValueRow,
    val visibleState: MutableTransitionState<Boolean>,
)

@Composable
private fun DesktopEditableKeyValueListField(
    field: EditableFieldState.KeyValueList,
    enabled: Boolean,
    onUpdateKey: (rowId: Long, key: String) -> Unit,
    onUpdateValue: (rowId: Long, value: String) -> Unit,
    onAddItem: () -> Unit,
    onRemoveItem: (rowId: Long) -> Unit,
) {
    val keyPlaceholder =
        field.keyPlaceholder?.resolveText()
            ?: UiText.Localized(UiStrings.AccountEditFieldKeyPlaceholder).resolveText()
    val valuePlaceholder =
        field.valuePlaceholder?.resolveText()
            ?: UiText.Localized(UiStrings.AccountEditFieldValuePlaceholder).resolveText()
    val canAddMore = field.items.size < field.maxItems
    val incomingById = remember(field.items) { field.items.associateBy { it.id } }
    val itemIds = remember(field.items) { field.items.map { it.id } }

    val renderedRows =
        remember(field.id) {
            mutableStateListOf<DesktopAnimatedKeyValueEntry>().apply {
                field.items.forEach { row ->
                    add(
                        DesktopAnimatedKeyValueEntry(
                            id = row.id,
                            lastRow = row,
                            visibleState = MutableTransitionState(true),
                        ),
                    )
                }
            }
        }

    SideEffect {
        renderedRows.forEach { rendered ->
            incomingById[rendered.id]?.let { live ->
                rendered.lastRow = live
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
                    DesktopAnimatedKeyValueEntry(
                        id = incoming.id,
                        lastRow = incoming,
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

    Layer(
        shape = AccountEditDesktopCardShape,
        color = FluentTheme.colors.background.card.default,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = field.label.resolveText(),
                    style = FluentTheme.typography.bodyStrong,
                )
                field.description?.let { desc ->
                    Text(
                        text = desc.resolveText(),
                        style = FluentTheme.typography.caption,
                        color = FluentTheme.colors.text.text.secondary,
                    )
                }
            }
            renderedRows.forEach { rendered ->
                key(rendered.id) {
                    val liveEntry = incomingById[rendered.id]
                    val entry = liveEntry ?: rendered.lastRow
                    val rowEnabled = enabled && liveEntry != null && rendered.visibleState.targetState

                    AnimatedVisibility(
                        visibleState = rendered.visibleState,
                        enter =
                            expandVertically(
                                animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                expandFrom = Alignment.Top,
                            ) + fadeIn(tween(200)),
                        exit =
                            shrinkVertically(
                                animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                shrinkTowards = Alignment.Top,
                            ) + fadeOut(tween(150)),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            FluentControlledTextField(
                                value = entry.key,
                                onValueChange = { newKey ->
                                    if (rowEnabled) {
                                        onUpdateKey(entry.id, newKey)
                                    }
                                },
                                placeholder = { Text(keyPlaceholder) },
                                enabled = rowEnabled,
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            FluentControlledTextField(
                                value = entry.value,
                                onValueChange = { newValue ->
                                    if (rowEnabled) {
                                        onUpdateValue(entry.id, newValue)
                                    }
                                },
                                placeholder = { Text(valuePlaceholder) },
                                enabled = rowEnabled,
                                singleLine = true,
                                modifier = Modifier.weight(2.1f),
                            )
                            SubtleButton(
                                onClick = {
                                    if (rowEnabled) {
                                        onRemoveItem(entry.id)
                                    }
                                },
                                disabled = !rowEnabled,
                                iconOnly = true,
                            ) {
                                FAIcon(
                                    imageVector = FontAwesomeIcons.Solid.Trash,
                                    contentDescription = stringResource(Res.string.delete),
                                    modifier = Modifier.size(14.dp),
                                    tint = FluentTheme.colors.system.critical,
                                )
                            }
                        }
                    }
                }
            }
            field.error?.let { error ->
                Text(
                    text = error.toDisplayText(),
                    style = FluentTheme.typography.caption,
                    color = FluentTheme.colors.system.critical,
                    modifier = Modifier.padding(bottom = if (canAddMore) 10.dp else 0.dp),
                )
            }
            AnimatedVisibility(
                visible = canAddMore,
                enter =
                    expandVertically(
                        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                        expandFrom = Alignment.Top,
                    ) + fadeIn(tween(200)),
                exit =
                    shrinkVertically(
                        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                        shrinkTowards = Alignment.Top,
                    ) + fadeOut(tween(150)),
            ) {
                Button(
                    onClick = onAddItem,
                    disabled = !enabled,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        FAIcon(
                            imageVector = FontAwesomeIcons.Solid.Plus,
                            contentDescription = null,
                            modifier = Modifier.size(12.dp),
                        )
                        Text(UiText.Localized(UiStrings.AccountEditAddField).resolveText())
                    }
                }
            }
        }
    }
}

@Composable
private fun DesktopEditableSingleSelectField(
    field: EditableFieldState.SingleSelect,
    enabled: Boolean,
    onSelect: (String?) -> Unit,
) {
    val noneLabel = UiText.Localized(UiStrings.AccountEditNone).resolveText()
    val optionLabels =
        field.options.map { it.label.resolveText() }.let { labels ->
            if (field.allowNone) listOf(noneLabel) + labels else labels
        }
    val selectedIndex: Int? =
        if (field.allowNone) {
            field.selectedId
                ?.let { id ->
                    field.options
                        .indexOfFirst { it.id == id }
                        .takeIf { it >= 0 }
                        ?.plus(1)
                }
                ?: 0
        } else {
            field.selectedId
                ?.let { id -> field.options.indexOfFirst { it.id == id }.takeIf { it >= 0 } }
        }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        CardExpanderItem(
            heading = { Text(field.label.resolveText()) },
            caption = {
                field.description?.let { desc -> Text(desc.resolveText()) }
            },
            icon = null,
            trailing = {
                ComboBox(
                    items = optionLabels,
                    selected = selectedIndex,
                    disabled = !enabled,
                    onSelectionChange = { index, _ ->
                        val nextId =
                            if (field.allowNone) {
                                if (index == 0) null else field.options.getOrNull(index - 1)?.id
                            } else {
                                field.options.getOrNull(index)?.id
                            }
                        onSelect(nextId)
                    },
                )
            },
        )
        field.error?.let { error ->
            Text(
                text = error.toDisplayText(),
                style = FluentTheme.typography.caption,
                color = FluentTheme.colors.system.critical,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

@Composable
private fun DesktopAccountSettingEntriesSection(
    entries: List<AccountSettingEntry>,
    showHeader: Boolean,
    onEntryClick: (AccountSettingEntry) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (showHeader) {
            Header(UiText.Localized(UiStrings.AccountEditSectionAccountSettings).resolveText())
        }
        entries.forEach { entry ->
            CardExpanderItem(
                onClick = { onEntryClick(entry) },
                icon = {
                    Box(
                        modifier =
                            Modifier
                                .size(32.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    FluentTheme.colors.fillAccent.default
                                        .copy(alpha = 0.14f),
                                ),
                        contentAlignment = Alignment.Center,
                    ) {
                        FAIcon(
                            imageVector = entry.icon.toImageVector(),
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                            tint = FluentTheme.colors.fillAccent.default,
                        )
                    }
                },
                heading = { Text(entry.title.resolveText()) },
                caption = {
                    entry.subtitle?.let { subtitle -> Text(subtitle.resolveText()) }
                },
                trailing = {
                    FAIcon(
                        imageVector = FontAwesomeIcons.Solid.ChevronRight,
                        contentDescription = null,
                        modifier = Modifier.size(12.dp),
                        tint = FluentTheme.colors.text.text.secondary,
                    )
                },
            )
        }
    }
}

@Composable
private fun DesktopFieldSupportingRow(
    message: String?,
    isError: Boolean,
    currentLength: Int,
    maxLength: Int?,
) {
    if (message == null && maxLength == null) return
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = message.orEmpty(),
            style = FluentTheme.typography.caption,
            color =
                if (isError) {
                    FluentTheme.colors.system.critical
                } else {
                    FluentTheme.colors.text.text.secondary
                },
            modifier = Modifier.weight(1f),
        )
        if (maxLength != null) {
            Text(
                text = "$currentLength / $maxLength",
                style = FluentTheme.typography.caption,
                color =
                    if (isError) {
                        FluentTheme.colors.system.critical
                    } else {
                        FluentTheme.colors.text.text.secondary
                    },
            )
        }
    }
}

internal class TextFieldEchoTracker(
    initialValue: String,
) {
    private val pendingDispatches = ArrayDeque<String>()
    private var lastObservedText: String = initialValue
    private var lastExternalValue: String = initialValue

    fun onUserTextChanged(currentText: String): Boolean {
        if (currentText == lastObservedText) {
            return false
        }
        lastObservedText = currentText
        pendingDispatches.addLast(currentText)
        return true
    }

    fun onExternalValue(value: String): Boolean {
        if (value == lastExternalValue) {
            return false
        }
        lastExternalValue = value
        val matchIndex = pendingDispatches.indexOf(value)
        if (matchIndex >= 0) {
            repeat(matchIndex + 1) {
                pendingDispatches.removeFirst()
            }
            return false
        }
        pendingDispatches.clear()
        if (value == lastObservedText) {
            return false
        }
        lastObservedText = value
        return true
    }
}

@Composable
internal fun FluentControlledTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    header: (@Composable () -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
    singleLine: Boolean = true,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
) {
    val textFieldState = rememberTextFieldState(initialText = value)
    val latestOnValueChange by rememberUpdatedState(onValueChange)
    val echoTracker = remember { TextFieldEchoTracker(value) }
    LaunchedEffect(value) {
        if (echoTracker.onExternalValue(value) && textFieldState.text.toString() != value) {
            textFieldState.edit { replace(0, length, value) }
        }
    }
    LaunchedEffect(textFieldState) {
        snapshotFlow { textFieldState.text.toString() }
            .collect { current ->
                if (echoTracker.onUserTextChanged(current)) {
                    latestOnValueChange(current)
                }
            }
    }
    TextField(
        state = textFieldState,
        modifier = modifier,
        enabled = enabled,
        header = header,
        placeholder = placeholder,
        keyboardOptions = keyboardOptions,
        lineLimits =
            if (singleLine) {
                TextFieldLineLimits.SingleLine
            } else {
                TextFieldLineLimits.MultiLine(minHeightInLines = 3, maxHeightInLines = 8)
            },
    )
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

internal fun isMimeTypeAllowed(
    mimeType: String,
    allowedMimeTypes: Collection<String>?,
): Boolean {
    val normalized = mimeType.substringBefore(';').trim().lowercase()
    if (normalized.isEmpty()) return false
    if (allowedMimeTypes == null) return normalized.startsWith("image/")
    return allowedMimeTypes.any { pattern ->
        val normalizedPattern = pattern.substringBefore(';').trim().lowercase()
        when {
            normalizedPattern.isEmpty() -> false
            normalizedPattern == normalized -> true
            normalizedPattern.endsWith("/*") -> normalized.startsWith(normalizedPattern.removeSuffix("*"))
            else -> false
        }
    }
}

private sealed interface DesktopPickImageResult {
    data object Cancelled : DesktopPickImageResult

    data class Selected(
        val file: FileItem,
    ) : DesktopPickImageResult

    data class Rejected(
        val mimeType: String?,
        val fileName: String,
    ) : DesktopPickImageResult
}

private fun pickImage(
    window: ComposeWindow?,
    supportedMimeTypes: List<String>?,
): DesktopPickImageResult {
    val file =
        FileDialog(window)
            .apply {
                filenameFilter =
                    FilenameFilter { _, name ->
                        val mimeType = MimeTypes.fromFileName(name) ?: return@FilenameFilter false
                        isMimeTypeAllowed(mimeType, supportedMimeTypes)
                    }
                isVisible = true
            }.files
            .firstOrNull() ?: return DesktopPickImageResult.Cancelled
    val mimeType = MimeTypes.fromFileName(file.name)
    if (mimeType == null || !isMimeTypeAllowed(mimeType, supportedMimeTypes)) {
        return DesktopPickImageResult.Rejected(mimeType = mimeType, fileName = file.name)
    }
    return DesktopPickImageResult.Selected(FileItem(file, mimeType = mimeType.lowercase()))
}

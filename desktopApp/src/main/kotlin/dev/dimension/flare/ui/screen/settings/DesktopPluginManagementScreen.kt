package dev.dimension.flare.ui.screen.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import compose.icons.FontAwesomeIcons
import compose.icons.fontawesomeicons.Solid
import compose.icons.fontawesomeicons.solid.ArrowLeft
import compose.icons.fontawesomeicons.solid.EllipsisVertical
import compose.icons.fontawesomeicons.solid.MagnifyingGlass
import compose.icons.fontawesomeicons.solid.Plus
import compose.icons.fontawesomeicons.solid.PuzzlePiece
import compose.icons.fontawesomeicons.solid.RotateRight
import compose.icons.fontawesomeicons.solid.Store
import compose.icons.fontawesomeicons.solid.Trash
import dev.dimension.flare.LocalWindowPadding
import dev.dimension.flare.Res
import dev.dimension.flare.cancel
import dev.dimension.flare.common.DesktopSaveDialog
import dev.dimension.flare.common.PagingState
import dev.dimension.flare.common.isLoading
import dev.dimension.flare.common.isSuccess
import dev.dimension.flare.data.model.PluginPermission
import dev.dimension.flare.data.repository.PluginAuthoringPhase
import dev.dimension.flare.feature.plugin.PluginSubsystemV1
import dev.dimension.flare.feature.plugin.abi.PluginAbiV1
import dev.dimension.flare.feature.plugin.installer.PluginInstallWarningTypeV1
import dev.dimension.flare.feature.plugin.installer.PluginInstallWarningV1
import dev.dimension.flare.feature.plugin.management.PluginInstallReviewV1
import dev.dimension.flare.feature.plugin.management.PluginManagementItemV1
import dev.dimension.flare.feature.plugin.management.PluginManagementPresenterV1
import dev.dimension.flare.feature.plugin.management.PluginManagementStateV1
import dev.dimension.flare.feature.plugin.management.PluginMarketplacePresenter
import dev.dimension.flare.feature.plugin.marketplace.PluginMarketplaceEntryV1
import dev.dimension.flare.more
import dev.dimension.flare.navigate_back
import dev.dimension.flare.plugin_add
import dev.dimension.flare.plugin_ai_create
import dev.dimension.flare.plugin_ai_delete_message
import dev.dimension.flare.plugin_ai_source_revision
import dev.dimension.flare.plugin_ai_stop
import dev.dimension.flare.plugin_ai_untitled
import dev.dimension.flare.plugin_beta_description
import dev.dimension.flare.plugin_capabilities
import dev.dimension.flare.plugin_check_updates
import dev.dimension.flare.plugin_cleanup
import dev.dimension.flare.plugin_confirm_install
import dev.dimension.flare.plugin_continue_download
import dev.dimension.flare.plugin_development
import dev.dimension.flare.plugin_empty
import dev.dimension.flare.plugin_github_path_hint
import dev.dimension.flare.plugin_github_repository
import dev.dimension.flare.plugin_install
import dev.dimension.flare.plugin_install_auto_add_tabs
import dev.dimension.flare.plugin_install_github
import dev.dimension.flare.plugin_issue_files_missing
import dev.dimension.flare.plugin_issue_index_corrupt
import dev.dimension.flare.plugin_issue_platform_conflict
import dev.dimension.flare.plugin_issue_platform_invalid
import dev.dimension.flare.plugin_issues
import dev.dimension.flare.plugin_large_repository_message
import dev.dimension.flare.plugin_large_repository_title
import dev.dimension.flare.plugin_local_import
import dev.dimension.flare.plugin_marketplace
import dev.dimension.flare.plugin_marketplace_community_notice
import dev.dimension.flare.plugin_marketplace_empty
import dev.dimension.flare.plugin_marketplace_failed
import dev.dimension.flare.plugin_marketplace_install
import dev.dimension.flare.plugin_marketplace_local
import dev.dimension.flare.plugin_marketplace_manage
import dev.dimension.flare.plugin_marketplace_refresh
import dev.dimension.flare.plugin_marketplace_repository
import dev.dimension.flare.plugin_marketplace_search
import dev.dimension.flare.plugin_operation_failed
import dev.dimension.flare.plugin_permission_account_origin
import dev.dimension.flare.plugin_permission_account_origin_label
import dev.dimension.flare.plugin_permission_auth_origin
import dev.dimension.flare.plugin_permission_cookie
import dev.dimension.flare.plugin_permission_http_origin
import dev.dimension.flare.plugin_permission_media_network
import dev.dimension.flare.plugin_permission_timeline_post_access
import dev.dimension.flare.plugin_permissions
import dev.dimension.flare.plugin_rebuild_index
import dev.dimension.flare.plugin_report_issue
import dev.dimension.flare.plugin_retry
import dev.dimension.flare.plugin_runtime_fatal
import dev.dimension.flare.plugin_runtime_paused
import dev.dimension.flare.plugin_timeline_processor_toggle
import dev.dimension.flare.plugin_uninstall
import dev.dimension.flare.plugin_uninstall_confirm_message
import dev.dimension.flare.plugin_uninstall_confirm_title
import dev.dimension.flare.plugin_unverified_github_warning
import dev.dimension.flare.plugin_unverified_warning
import dev.dimension.flare.plugin_update
import dev.dimension.flare.plugin_updated_at
import dev.dimension.flare.plugin_warning_added_permission
import dev.dimension.flare.plugin_warning_changed_package
import dev.dimension.flare.plugin_warning_compatibility
import dev.dimension.flare.plugin_warning_downgrade
import dev.dimension.flare.plugin_warning_source_changed
import dev.dimension.flare.plugin_warning_tag_moved
import dev.dimension.flare.search_empty
import dev.dimension.flare.settings_plugins_subtitle
import dev.dimension.flare.settings_plugins_title
import dev.dimension.flare.ui.common.items
import dev.dimension.flare.ui.component.CardExpanderItem
import dev.dimension.flare.ui.component.FAIcon
import dev.dimension.flare.ui.component.FlareScrollBar
import dev.dimension.flare.ui.component.LocalTimelineAppearance
import dev.dimension.flare.ui.component.resolveText
import dev.dimension.flare.ui.component.status.ListEmptyView
import dev.dimension.flare.ui.presenter.invoke
import dev.dimension.flare.ui.theme.LocalComposeWindow
import dev.dimension.flare.ui.theme.screenHorizontalPadding
import io.github.composefluent.FluentTheme
import io.github.composefluent.ProvideTextStyle
import io.github.composefluent.background.BackgroundSizing
import io.github.composefluent.background.Layer
import io.github.composefluent.component.AccentButton
import io.github.composefluent.component.Button
import io.github.composefluent.component.CheckBox
import io.github.composefluent.component.ContentDialog
import io.github.composefluent.component.ContentDialogButton
import io.github.composefluent.component.FluentDialog
import io.github.composefluent.component.FlyoutPlacement
import io.github.composefluent.component.InfoBar
import io.github.composefluent.component.InfoBarSeverity
import io.github.composefluent.component.MenuFlyout
import io.github.composefluent.component.MenuFlyoutContainer
import io.github.composefluent.component.MenuFlyoutItem
import io.github.composefluent.component.ProgressBar
import io.github.composefluent.component.ProgressRing
import io.github.composefluent.component.SubtleButton
import io.github.composefluent.component.Switcher
import io.github.composefluent.component.Text
import io.github.composefluent.component.TextField
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import moe.tlaster.precompose.molecule.producePresenter
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import java.awt.FileDialog
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

@Composable
internal fun DesktopPluginManagementScreen(
    onBack: () -> Unit,
    onCreateWithAI: () -> Unit = {},
    onOpenMarketplace: () -> Unit = {},
) {
    val subsystem = koinInject<PluginSubsystemV1>()
    val scope = rememberCoroutineScope()
    val presenter =
        remember(subsystem) {
            PluginManagementPresenterV1(
                subsystem,
                dev.dimension.flare.di
                    .koinGet<kotlinx.coroutines.CoroutineScope>(),
            )
        }
    DisposableEffect(presenter) {
        onDispose { presenter.close() }
    }
    val state by presenter.state.collectAsState()
    LaunchedEffect(presenter) {
        scope.launchPresenterAction { presenter.checkUpdates(forceRefresh = false) }
    }
    DesktopPluginManagementContent(
        state = state,
        presenter = presenter,
        subsystem = subsystem,
        onBack = onBack,
        onCreateWithAI = onCreateWithAI,
        onOpenMarketplace = onOpenMarketplace,
    )
}

@Composable
internal fun DesktopPluginMarketplaceScreen(
    onBack: () -> Unit,
    presenterFactory: () -> PluginMarketplacePresenter = { PluginMarketplacePresenter() },
) {
    val state by producePresenter("plugin_marketplace") { remember { presenterFactory() }.invoke() }
    DesktopPluginMarketplaceContent(
        state = state,
        onBack = onBack,
    )
}

@Composable
internal fun DesktopPluginMarketplaceContent(
    state: PluginMarketplacePresenter.State,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val marketplaceSearch = rememberTextFieldState()
    val currentState by rememberUpdatedState(state)
    LaunchedEffect(marketplaceSearch) {
        snapshotFlow { marketplaceSearch.text.toString() }.collect { currentState.setQuery(it) }
    }

    ContentDialog(
        title = stringResource(Res.string.plugin_large_repository_title),
        visible = state.needsRepositoryDownloadConfirmation,
        content = { Text(stringResource(Res.string.plugin_large_repository_message)) },
        primaryButtonText = stringResource(Res.string.plugin_continue_download),
        closeButtonText = stringResource(Res.string.cancel),
        onButtonClick = { button ->
            scope.launchPresenterAction {
                if (button == ContentDialogButton.Primary) state.confirmRepositoryDownload() else state.cancelRepositoryDownload()
            }
        },
    )
    state.pendingInstall?.let { review ->
        PluginInstallReviewDialog(
            review = review,
            busy = state.busy,
            onConfirm = { addDefaultTabs -> scope.launchPresenterAction { state.confirmInstall(addDefaultTabs) } },
            onCancel = { scope.launchPresenterAction { state.cancelInstall() } },
        )
    }

    Box(Modifier.fillMaxSize()) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(LocalWindowPadding.current),
        ) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = screenHorizontalPadding, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SubtleButton(onClick = onBack, iconOnly = true) {
                    FAIcon(
                        imageVector = FontAwesomeIcons.Solid.ArrowLeft,
                        contentDescription = stringResource(Res.string.navigate_back),
                    )
                }
                Text(
                    text = stringResource(Res.string.plugin_marketplace),
                    style = FluentTheme.typography.title,
                )
                Box(Modifier.weight(1f))
                SubtleButton(
                    onClick = state::refresh,
                    disabled = state.isRefreshing || state.items.isLoading,
                    iconOnly = true,
                ) {
                    FAIcon(
                        FontAwesomeIcons.Solid.RotateRight,
                        contentDescription = stringResource(Res.string.plugin_marketplace_refresh),
                    )
                }
            }
            Box(Modifier.fillMaxWidth().padding(horizontal = screenHorizontalPadding, vertical = 8.dp)) {
                TextField(
                    state = marketplaceSearch,
                    lineLimits = TextFieldLineLimits.SingleLine,
                    placeholder = { Text(stringResource(Res.string.plugin_marketplace_search)) },
                    trailing = {
                        FAIcon(
                            FontAwesomeIcons.Solid.MagnifyingGlass,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    modifier = Modifier.align(Alignment.CenterEnd).widthIn(min = 200.dp),
                )
            }
            PluginMarketplaceList(
                state = state,
                onInstall = { entry -> scope.launchPresenterAction { state.inspectMarketplace(entry) } },
                onManage = onBack,
                modifier = Modifier.weight(1f),
            )
        }
        if (state.busy) {
            ProgressRing(modifier = Modifier.align(Alignment.Center))
        }
    }
}

@Composable
internal fun DesktopPluginManagementContent(
    state: PluginManagementStateV1,
    presenter: PluginManagementPresenterV1,
    subsystem: PluginSubsystemV1,
    onBack: () -> Unit,
    onCreateWithAI: () -> Unit,
    onOpenMarketplace: () -> Unit,
) {
    val window = LocalComposeWindow.current
    val scope = rememberCoroutineScope()
    val installLabel = stringResource(Res.string.plugin_install)
    var showsMaintenanceMenu by remember { mutableStateOf(false) }
    var showsDevelopment by remember { mutableStateOf(false) }
    var pendingUninstallId by remember { mutableStateOf<String?>(null) }
    val pendingUninstall = state.plugins.firstOrNull { it.pluginId == pendingUninstallId }
    val pendingAuthored = state.authoredPlugins.firstOrNull { it.id == pendingUninstallId }

    if (state.gitHubInstall != null) {
        GitHubInstallDialog(
            state = state,
            onInstall = { url -> scope.launchPresenterAction { presenter.inspectGitHub(url) } },
            onConfirm = { addDefaultTabs -> scope.launchPresenterAction { presenter.confirmInstall(addDefaultTabs) } },
            onConfirmDownload = { scope.launchPresenterAction { presenter.confirmRepositoryDownload() } },
            onCancelDownload = { scope.launchPresenterAction { presenter.cancelRepositoryDownload() } },
            onUrlChanged = presenter::clearGitHubInstallError,
            onDismiss = { scope.launchPresenterAction { presenter.cancelInstall() } },
        )
    }

    ContentDialog(
        title = stringResource(Res.string.plugin_large_repository_title),
        visible = state.needsRepositoryDownloadConfirmation && state.gitHubInstall == null,
        content = { Text(stringResource(Res.string.plugin_large_repository_message)) },
        primaryButtonText = stringResource(Res.string.plugin_continue_download),
        closeButtonText = stringResource(Res.string.cancel),
        onButtonClick = { button ->
            scope.launchPresenterAction {
                if (button == ContentDialogButton.Primary) presenter.confirmRepositoryDownload() else presenter.cancelRepositoryDownload()
            }
        },
    )
    state.pendingInstall?.takeIf { state.gitHubInstall == null }?.let { review ->
        PluginInstallReviewDialog(
            review = review,
            busy = state.busy,
            onConfirm = { addDefaultTabs -> scope.launchPresenterAction { presenter.confirmInstall(addDefaultTabs) } },
            onCancel = { scope.launchPresenterAction { presenter.cancelInstall() } },
        )
    }
    ContentDialog(
        title = stringResource(Res.string.plugin_uninstall_confirm_title),
        visible = pendingUninstall != null || pendingAuthored != null,
        content = {
            Text(
                stringResource(
                    if (pendingAuthored != null) Res.string.plugin_ai_delete_message else Res.string.plugin_uninstall_confirm_message,
                    pendingAuthored?.let { "${it.name}\n${it.id}" } ?: pendingUninstall?.nameText?.resolveText().orEmpty(),
                ),
            )
        },
        primaryButtonText = stringResource(Res.string.plugin_uninstall),
        closeButtonText = stringResource(Res.string.cancel),
        onButtonClick = { button ->
            if (button == ContentDialogButton.Primary) {
                pendingUninstallId?.let { pluginId ->
                    scope.launchPresenterAction { presenter.uninstall(pluginId) }
                }
            }
            pendingUninstallId = null
        },
    )

    Box(Modifier.fillMaxSize()) {
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(LocalWindowPadding.current),
        ) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = screenHorizontalPadding, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SubtleButton(onClick = onBack, iconOnly = true) {
                    FAIcon(
                        imageVector = FontAwesomeIcons.Solid.ArrowLeft,
                        contentDescription = stringResource(Res.string.navigate_back),
                    )
                }
                Text(
                    text = stringResource(Res.string.settings_plugins_title),
                    style = FluentTheme.typography.title,
                )
                Box(Modifier.weight(1f))
                PluginAddMenu(
                    busy = state.busy,
                    agentEnabled = LocalTimelineAppearance.current.aiConfig.agent,
                    onGitHubInstall = presenter::openGitHubInstall,
                    onCreateWithAI = onCreateWithAI,
                    onFileInstall = {
                        FileDialog(window, installLabel, FileDialog.LOAD).apply {
                            file = "*.fpp"
                            isVisible = true
                            if (directory != null && file != null) {
                                val path = File(directory, file).absolutePath
                                scope.launchPresenterAction { presenter.inspect(path) }
                            }
                        }
                    },
                )
                SubtleButton(onClick = onOpenMarketplace, disabled = state.busy, iconOnly = true) {
                    FAIcon(FontAwesomeIcons.Solid.Store, contentDescription = stringResource(Res.string.plugin_marketplace))
                }
                Box {
                    SubtleButton(
                        onClick = { showsMaintenanceMenu = true },
                        disabled = state.busy,
                        iconOnly = true,
                    ) {
                        FAIcon(
                            imageVector = FontAwesomeIcons.Solid.EllipsisVertical,
                            contentDescription = stringResource(Res.string.more),
                        )
                    }
                    MenuFlyout(
                        visible = showsMaintenanceMenu,
                        onDismissRequest = { showsMaintenanceMenu = false },
                        placement = FlyoutPlacement.BottomAlignedEnd,
                    ) {
                        MenuFlyoutItem(
                            text = { Text(stringResource(Res.string.plugin_development)) },
                            onClick = {
                                showsMaintenanceMenu = false
                                subsystem.development
                                showsDevelopment = true
                            },
                        )
                        MenuFlyoutItem(
                            text = { Text(stringResource(Res.string.plugin_check_updates)) },
                            enabled = state.plugins.any { it.sourceUrl != null },
                            onClick = {
                                showsMaintenanceMenu = false
                                scope.launchPresenterAction { presenter.checkUpdates() }
                            },
                        )
                        if (state.canRebuildIndex) {
                            MenuFlyoutItem(
                                text = { Text(stringResource(Res.string.plugin_rebuild_index)) },
                                onClick = {
                                    showsMaintenanceMenu = false
                                    scope.launchPresenterAction { presenter.rebuildIndex() }
                                },
                            )
                        }
                        MenuFlyoutItem(
                            text = { Text(stringResource(Res.string.plugin_cleanup)) },
                            enabled = !state.canRebuildIndex,
                            onClick = {
                                showsMaintenanceMenu = false
                                scope.launchPresenterAction { presenter.cleanup() }
                            },
                        )
                    }
                }
            }
            PluginManagementList(
                state = state,
                onCancelPluginUpdate = { id -> scope.launchPresenterAction { presenter.cancelPluginUpdate(id) } },
                development =
                    if (showsDevelopment || state.development.directory != null) {
                        {
                            PluginDevelopmentPanel(
                                state = state.development,
                                onOpen = {
                                    DesktopSaveDialog.chooseDirectory(window, state.development.recentDirectory)?.let { directory ->
                                        scope.launchPresenterAction { subsystem.development.open(directory.absolutePath) }
                                    }
                                },
                                onReload = { confirmed -> scope.launchPresenterAction { subsystem.development.reload(confirmed) } },
                                onCancel = { subsystem.development.cancelReview() },
                                onStop = { scope.launchPresenterAction { subsystem.development.stop() } },
                            )
                        }
                    } else {
                        null
                    },
                onUninstall = { pendingUninstallId = it },
                onUpdate = { pluginId -> scope.launchPresenterAction { presenter.inspectGitHubUpdate(pluginId) } },
                onRetryRuntime = { pluginId ->
                    scope.launchPresenterAction { presenter.retryRuntime(pluginId) }
                },
                onToggleTimelineProcessor = presenter::setTimelineProcessorEnabled,
                modifier = Modifier.weight(1f),
            )
        }
        if (state.busy) {
            ProgressRing(modifier = Modifier.align(Alignment.Center))
        }
    }
}

@Composable
internal fun PluginMarketplaceList(
    state: PluginMarketplacePresenter.State,
    onInstall: (PluginMarketplaceEntryV1) -> Unit,
    onManage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uriHandler = LocalUriHandler.current
    val localeTag = Locale.getDefault().toLanguageTag()
    val listState = rememberLazyListState()
    Box(modifier) {
        FlareScrollBar(state = listState) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = screenHorizontalPadding, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                if (state.query.isBlank() && state.items.isSuccess()) {
                    item(key = "marketplace-community-notice") {
                        InfoBar(
                            title = {},
                            message = { Text(stringResource(Res.string.plugin_marketplace_community_notice)) },
                            modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp),
                        )
                    }
                }
                state.error?.let { error ->
                    item(key = "marketplace-install-error") {
                        ErrorInfoBar("${stringResource(Res.string.plugin_operation_failed)}: ${error.take(512)}")
                    }
                }
                items(
                    state = state.items,
                    key = { it.id },
                    loadingCount = 1,
                    loadingContent = {
                        Box(Modifier.fillParentMaxSize(), contentAlignment = Alignment.Center) {
                            ProgressRing()
                        }
                    },
                    errorContent = {
                        InfoBar(
                            title = { Text(stringResource(Res.string.plugin_marketplace_failed)) },
                            message = {},
                            severity = InfoBarSeverity.Warning,
                            action = {
                                Button(
                                    onClick = { (state.items as? PagingState.Error)?.onRetry?.invoke() },
                                ) { Text(stringResource(Res.string.plugin_retry)) }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    },
                    emptyContent = {
                        ListEmptyView(
                            text =
                                stringResource(
                                    if (state.query.isBlank()) Res.string.plugin_marketplace_empty else Res.string.search_empty,
                                ),
                            icon =
                                if (state.query.isBlank()) FontAwesomeIcons.Solid.PuzzlePiece else FontAwesomeIcons.Solid.MagnifyingGlass,
                            modifier = Modifier.fillParentMaxSize(),
                        )
                    },
                ) { entry ->
                    val iconPath by produceState<String?>(null, entry.icon) { value = state.icon(entry) }
                    val managed = state.isManaged(entry.id)
                    val localizedName = entry.localizedName(localeTag)
                    val localizedDescription = entry.localizedDescription(localeTag)
                    PluginListCard(
                        name = localizedName,
                        iconPath = iconPath,
                        actions = {
                            if (managed) {
                                Button(onClick = onManage, modifier = Modifier.weight(1f, fill = false)) {
                                    Text(stringResource(Res.string.plugin_marketplace_manage))
                                }
                            } else {
                                AccentButton(
                                    onClick = { onInstall(entry) },
                                    disabled = !state.canInstall,
                                    modifier = Modifier.weight(1f, fill = false),
                                ) { Text(stringResource(Res.string.plugin_marketplace_install)) }
                            }
                            MenuFlyoutContainer(
                                adaptivePlacement = true,
                                flyout = {
                                    MenuFlyoutItem(
                                        text = { Text(stringResource(Res.string.plugin_marketplace_repository)) },
                                        onClick = {
                                            isFlyoutVisible = false
                                            uriHandler.openUri(entry.repositoryWebUrl)
                                        },
                                    )
                                },
                            ) {
                                SubtleButton(onClick = { isFlyoutVisible = !isFlyoutVisible }, iconOnly = true) {
                                    FAIcon(
                                        FontAwesomeIcons.Solid.EllipsisVertical,
                                        contentDescription = "${stringResource(Res.string.more)}: $localizedName",
                                    )
                                }
                            }
                        },
                    ) {
                        PluginRepositoryLink(entry.repositoryFullName, entry.repositoryWebUrl)
                        if (localizedDescription.isNotBlank()) {
                            Text(localizedDescription, style = FluentTheme.typography.body, color = FluentTheme.colors.text.text.secondary)
                        }
                        PluginReleaseInfo(entry.version, entry.updatedAt)
                        if (managed && !state.isInstalled(entry.id)) {
                            Text(
                                stringResource(Res.string.plugin_marketplace_local),
                                style = FluentTheme.typography.caption,
                                color = FluentTheme.colors.text.text.secondary,
                            )
                        }
                    }
                }
            }
        }
        if (state.isRefreshing) {
            ProgressBar(modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter))
        }
    }
}

@Composable
internal fun PluginAddMenu(
    busy: Boolean,
    agentEnabled: Boolean,
    onGitHubInstall: () -> Unit,
    onCreateWithAI: () -> Unit,
    onFileInstall: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        SubtleButton(disabled = busy, iconOnly = true, onClick = { expanded = true }) {
            FAIcon(FontAwesomeIcons.Solid.Plus, contentDescription = stringResource(Res.string.plugin_add))
        }
        MenuFlyout(visible = expanded, onDismissRequest = { expanded = false }, placement = FlyoutPlacement.BottomAlignedEnd) {
            MenuFlyoutItem(
                text = { Text(stringResource(Res.string.plugin_install_github)) },
                onClick = {
                    expanded = false
                    onGitHubInstall()
                },
            )
            if (agentEnabled) {
                MenuFlyoutItem(
                    text = { Text(stringResource(Res.string.plugin_ai_create)) },
                    onClick = {
                        expanded = false
                        onCreateWithAI()
                    },
                )
            }
            MenuFlyoutItem(
                text = { Text(stringResource(Res.string.plugin_install)) },
                onClick = {
                    expanded = false
                    onFileInstall()
                },
            )
        }
    }
}

@Composable
internal fun PluginInstallReviewDialog(
    review: PluginInstallReviewV1,
    busy: Boolean,
    onConfirm: (Boolean) -> Unit,
    onCancel: () -> Unit,
) {
    var addDefaultTabs by remember(review.pluginId) { mutableStateOf(true) }
    ContentDialog(
        title = "${review.name} ${review.version}",
        visible = true,
        content = {
            Column(
                modifier =
                    Modifier
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PluginInstallReviewContent(
                    review = review,
                    addDefaultTabs = addDefaultTabs,
                    onAddDefaultTabsChange = { addDefaultTabs = it },
                )
            }
        },
        primaryButtonText = stringResource(Res.string.plugin_confirm_install),
        closeButtonText = stringResource(Res.string.cancel),
        onButtonClick = { button ->
            if (busy) return@ContentDialog
            if (button == ContentDialogButton.Primary) onConfirm(addDefaultTabs) else onCancel()
        },
    )
}

@Composable
private fun PluginInstallReviewContent(
    review: PluginInstallReviewV1,
    addDefaultTabs: Boolean,
    onAddDefaultTabsChange: (Boolean) -> Unit,
) {
    Text(
        stringResource(
            if (review.sourceUrl ==
                null
            ) {
                Res.string.plugin_unverified_warning
            } else {
                Res.string.plugin_unverified_github_warning
            },
        ),
    )
    review.sourceUrl?.let { Text(it) }
    if (review.capabilities.isNotEmpty()) {
        Text(stringResource(Res.string.plugin_capabilities), style = FluentTheme.typography.bodyStrong)
        review.capabilities.forEach { Text("• $it") }
    }
    if (review.permissions.isNotEmpty()) {
        Text(stringResource(Res.string.plugin_permissions), style = FluentTheme.typography.bodyStrong)
        review.permissions.forEach { permission ->
            Text("• ${permission.localizedDescription()}")
        }
    }
    review.warnings
        .filterNot { it.type == PluginInstallWarningTypeV1.UnverifiedLocal }
        .forEach { Text("• ${it.localizedMessage()}") }
    if (review.canAutoAddDefaultTabs) {
        CheckBox(
            checked = addDefaultTabs,
            onCheckStateChange = onAddDefaultTabsChange,
            label = stringResource(Res.string.plugin_install_auto_add_tabs),
        )
        Text(
            review.defaultGuestTabTitles.joinToString(),
            style = FluentTheme.typography.caption,
            color = FluentTheme.colors.text.text.secondary,
        )
    }
}

@Composable
internal fun PluginPermission.localizedDescription(): String {
    if (type == dev.dimension.flare.data.model.PluginPermissionType.MediaNetwork) {
        return stringResource(Res.string.plugin_permission_media_network)
    }
    if (type == dev.dimension.flare.data.model.PluginPermissionType.TimelinePostAccess) {
        return stringResource(Res.string.plugin_permission_timeline_post_access)
    }
    if (type == dev.dimension.flare.data.model.PluginPermissionType.HttpOrigin) {
        return stringResource(Res.string.plugin_permission_http_origin, origin)
    }
    val accountRelativePath =
        origin
            .takeIf { it == PluginAbiV1.ACCOUNT_ORIGIN || it.startsWith("${PluginAbiV1.ACCOUNT_ORIGIN}/") }
            ?.removePrefix(PluginAbiV1.ACCOUNT_ORIGIN)
    val displayOrigin =
        if (accountRelativePath != null) {
            stringResource(Res.string.plugin_permission_account_origin_label) + accountRelativePath
        } else {
            origin
        }
    return cookieName?.let {
        stringResource(Res.string.plugin_permission_cookie, displayOrigin, it)
    } ?: if (accountRelativePath != null) {
        stringResource(Res.string.plugin_permission_account_origin)
    } else {
        stringResource(Res.string.plugin_permission_auth_origin, displayOrigin)
    }
}

@Composable
internal fun GitHubInstallDialog(
    state: PluginManagementStateV1,
    onInstall: (String) -> Unit,
    onConfirm: (Boolean) -> Unit,
    onConfirmDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onUrlChanged: () -> Unit,
    onDismiss: () -> Unit,
) {
    val url = rememberTextFieldState()
    LaunchedEffect(url) {
        snapshotFlow { url.text.toString() }.drop(1).collect { onUrlChanged() }
    }
    val install = state.gitHubInstall ?: return
    val review = state.pendingInstall
    var addDefaultTabs by remember(review?.pluginId) { mutableStateOf(true) }
    val largeRepository = state.needsRepositoryDownloadConfirmation
    val dismiss = if (largeRepository) onCancelDownload else onDismiss
    FluentDialog(visible = true) {
        Column(
            modifier =
                Modifier.fillMaxWidth().padding(24.dp).onKeyEvent {
                    if (it.key == Key.Escape && it.type == KeyEventType.KeyUp && !install.busy) {
                        dismiss()
                        true
                    } else {
                        false
                    }
                },
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                if (largeRepository) {
                    stringResource(Res.string.plugin_large_repository_title)
                } else {
                    review?.let { "${it.name} ${it.version}" } ?: stringResource(Res.string.plugin_install_github)
                },
                style = FluentTheme.typography.subtitle,
            )
            Column(
                modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (largeRepository) {
                    Text(stringResource(Res.string.plugin_large_repository_message))
                } else if (review == null) {
                    TextField(
                        url,
                        modifier = Modifier.fillMaxWidth(),
                        header = { Text(stringResource(Res.string.plugin_github_repository)) },
                        placeholder = { Text("https://github.com/owner/repository") },
                        lineLimits = TextFieldLineLimits.SingleLine,
                        enabled = !install.busy,
                    )
                    Text(stringResource(Res.string.plugin_github_path_hint))
                } else {
                    PluginInstallReviewContent(
                        review = review,
                        addDefaultTabs = addDefaultTabs,
                        onAddDefaultTabsChange = { addDefaultTabs = it },
                    )
                }
                install.error?.let { Text(it.take(512), color = FluentTheme.colors.system.critical) }
            }
            if (install.busy) ProgressRing(modifier = Modifier.align(Alignment.CenterHorizontally))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AccentButton(
                    onClick = {
                        if (largeRepository) {
                            onConfirmDownload()
                        } else if (review == null) {
                            onInstall(url.text.toString())
                        } else {
                            onConfirm(addDefaultTabs)
                        }
                    },
                    disabled = install.busy || (!largeRepository && review == null && url.text.isBlank()),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(if (largeRepository) Res.string.plugin_continue_download else Res.string.plugin_confirm_install))
                }
                Button(onClick = dismiss, disabled = install.busy, modifier = Modifier.weight(1f)) {
                    Text(stringResource(Res.string.cancel))
                }
            }
        }
    }
}

@Composable
internal fun PluginManagementList(
    state: PluginManagementStateV1,
    onCancelPluginUpdate: (String) -> Unit,
    onUninstall: (String) -> Unit,
    onUpdate: (String) -> Unit,
    onRetryRuntime: (String) -> Unit,
    development: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
    onToggleTimelineProcessor: (String, Boolean) -> Unit = { _, _ -> },
) {
    val listState = rememberLazyListState()
    val items = state.items
    FlareScrollBar(state = listState, modifier = modifier) {
        LazyColumn(
            state = listState,
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(horizontal = screenHorizontalPadding),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 12.dp),
        ) {
            item(key = "beta-notice") {
                val linkText = stringResource(Res.string.plugin_report_issue)
                val description = stringResource(Res.string.plugin_beta_description, linkText)
                InfoBar(
                    title = {},
                    message = {
                        Text(
                            buildAnnotatedString {
                                append(description)
                                val start = description.indexOf(linkText)
                                if (start >= 0) {
                                    addLink(
                                        LinkAnnotation.Url(
                                            "https://github.com/flaresocialapp/Flare/issues",
                                            TextLinkStyles(
                                                SpanStyle(
                                                    color = FluentTheme.colors.text.accent.primary,
                                                    textDecoration = TextDecoration.Underline,
                                                ),
                                            ),
                                        ),
                                        start,
                                        start + linkText.length,
                                    )
                                }
                            },
                        )
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (development != null) {
                item(key = "development") { development() }
            }
            if (state.error != null) {
                item(key = "operation-error") {
                    ErrorInfoBar("${stringResource(Res.string.plugin_operation_failed)}: ${state.error.orEmpty().take(512)}")
                }
            }
            state.issues.forEach { issue ->
                item(key = "issue:${issue.code}:${issue.pluginId}") {
                    ErrorInfoBar(
                        if (issue.code ==
                            "update.failed"
                        ) {
                            "${issue.pluginId}: ${issue.message.take(512)}"
                        } else {
                            pluginIssueMessage(issue.code)
                        },
                    )
                }
            }
            state.runtimeIssues.forEach { issue ->
                item(key = "runtime:${issue.pluginId}") {
                    InfoBar(
                        title = { Text(runtimeIssueMessage(issue.code)) },
                        message = { Text(issue.pluginId) },
                        severity = InfoBarSeverity.Critical,
                        action = {
                            SubtleButton(
                                disabled = state.busy,
                                onClick = { onRetryRuntime(issue.pluginId) },
                            ) {
                                Text(stringResource(Res.string.plugin_retry))
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            if (items.isEmpty()) {
                item(key = "empty") {
                    CardExpanderItem(
                        heading = { Text(stringResource(Res.string.plugin_empty)) },
                        caption = { Text(stringResource(Res.string.settings_plugins_subtitle)) },
                        icon = null,
                    )
                }
            } else {
                items(
                    items,
                    key = PluginManagementItemV1::pluginId,
                ) { plugin ->
                    PluginItem(
                        plugin = plugin,
                        busy =
                            state.busy ||
                                (plugin.authoring == null && state.development.active && state.development.pluginId == plugin.pluginId),
                        onCancelUpdate = onCancelPluginUpdate,
                        onUninstall = onUninstall,
                        onUpdate = onUpdate,
                        onToggleTimelineProcessor = onToggleTimelineProcessor,
                    )
                }
            }
        }
    }
}

@Composable
internal fun PluginItem(
    plugin: PluginManagementItemV1,
    busy: Boolean,
    onCancelUpdate: (String) -> Unit,
    onUninstall: (String) -> Unit,
    onUpdate: (String) -> Unit,
    onToggleTimelineProcessor: (String, Boolean) -> Unit = { _, _ -> },
) {
    val name = plugin.nameText.resolveText().ifBlank { stringResource(Res.string.plugin_ai_untitled) }
    val repositoryUrl = plugin.repositoryWebUrl
    PluginListCard(
        name = name,
        iconPath = plugin.iconPath,
        localImport = plugin.sourceUrl == null && plugin.authoring == null,
        actions = {
            if (plugin.availableUpdate != null) {
                AccentButton(disabled = busy, onClick = { onUpdate(plugin.pluginId) }, modifier = Modifier.weight(1f, fill = false)) {
                    Text(stringResource(Res.string.plugin_update))
                }
            }
            if (plugin.authoring?.canCancelUpdate == true) {
                Button(disabled = busy, onClick = { onCancelUpdate(plugin.pluginId) }, modifier = Modifier.weight(1f, fill = false)) {
                    Text(stringResource(Res.string.plugin_ai_stop))
                }
            }
            PluginItemMenu(
                pluginId = plugin.pluginId,
                name = name,
                busy = busy,
                repositoryUrl = repositoryUrl,
                onUninstall = { onUninstall(plugin.pluginId) },
            )
        },
    ) {
        val repositoryName = plugin.repositoryFullName
        if (repositoryName != null && repositoryUrl != null) {
            PluginRepositoryLink(repositoryName, repositoryUrl)
        }
        PluginReleaseInfo(plugin.version, plugin.updatedAt)
        plugin.authoring?.let { authoring ->
            ProvideTextStyle(FluentTheme.typography.caption.copy(color = FluentTheme.colors.text.text.secondary)) {
                Text(stringResource(Res.string.plugin_ai_source_revision, authoring.revision))
                if (authoring.phase != PluginAuthoringPhase.Idle && authoring.phase != PluginAuthoringPhase.Applied) {
                    Text(pluginAuthoringLabel(authoring.phase))
                }
                authoring.error?.let { Text(it) }
            }
        }
        if (plugin.hasTimelineProcessor) {
            val toggleLabel = stringResource(Res.string.plugin_timeline_processor_toggle)
            Row(
                modifier =
                    Modifier
                        .padding(top = 4.dp)
                        .toggleable(
                            value = plugin.timelineProcessorEnabled,
                            enabled = !busy,
                            role = Role.Switch,
                            onValueChange = { enabled -> onToggleTimelineProcessor(plugin.pluginId, enabled) },
                        ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(modifier = Modifier.clearAndSetSemantics {}) {
                    Switcher(
                        checked = plugin.timelineProcessorEnabled,
                        onCheckStateChange = { enabled ->
                            if (!busy) onToggleTimelineProcessor(plugin.pluginId, enabled)
                        },
                        text = null,
                        enabled = !busy,
                    )
                }
                Text(
                    text = toggleLabel,
                    style = FluentTheme.typography.caption,
                    color = FluentTheme.colors.text.text.secondary,
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PluginListCard(
    name: String,
    iconPath: String?,
    localImport: Boolean = false,
    actions: @Composable RowScope.() -> Unit,
    content: @Composable () -> Unit,
) {
    Layer(
        modifier = Modifier.fillMaxWidth(),
        color = FluentTheme.colors.background.card.default,
        shape = FluentTheme.shapes.control,
        backgroundSizing = BackgroundSizing.InnerBorderEdge,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                if (iconPath.isNullOrEmpty()) {
                    FAIcon(FontAwesomeIcons.Solid.PuzzlePiece, contentDescription = name)
                } else {
                    AsyncImage(
                        model = File(iconPath),
                        contentDescription = name,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(name, style = FluentTheme.typography.bodyStrong)
                    if (localImport) {
                        Text(
                            stringResource(Res.string.plugin_local_import),
                            style = FluentTheme.typography.caption,
                            color = FluentTheme.colors.text.text.secondary,
                        )
                    }
                }
                content()
            }
            BoxWithConstraints(Modifier.align(Alignment.CenterVertically)) {
                // Leave room for plugin details when a translated action needs to wrap.
                Row(
                    modifier = Modifier.widthIn(max = maxWidth * 2 / 3),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    content = actions,
                )
            }
        }
    }
}

@Composable
private fun PluginRepositoryLink(
    name: String,
    url: String,
) {
    val linkStyles = TextLinkStyles(SpanStyle(color = FluentTheme.colors.text.accent.primary, textDecoration = TextDecoration.Underline))
    Text(
        buildAnnotatedString {
            withLink(LinkAnnotation.Url(url, linkStyles)) { append(name) }
        },
        style = FluentTheme.typography.caption,
    )
}

@Composable
private fun PluginReleaseInfo(
    version: String?,
    updatedAt: String?,
) {
    val locale = Locale.getDefault()
    val date =
        remember(updatedAt, locale) {
            updatedAt?.let { isoDate ->
                val formatter = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
                runCatching { LocalDate.parse(isoDate).format(formatter) }.getOrNull()
            }
        }
    val updated = date?.let { stringResource(Res.string.plugin_updated_at, it) }
    val info =
        buildAnnotatedString {
            if (!version.isNullOrBlank()) {
                withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append("v$version") }
            }
            if (updated != null) {
                if (length > 0) append(" · ")
                append(updated)
            }
        }
    if (info.isNotEmpty()) {
        Text(info, style = FluentTheme.typography.caption, color = FluentTheme.colors.text.text.secondary)
    }
}

@Composable
internal fun PluginItemMenu(
    pluginId: String,
    name: String,
    busy: Boolean,
    repositoryUrl: String?,
    onUninstall: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    var expanded by remember { mutableStateOf(false) }
    Box {
        SubtleButton(disabled = busy, iconOnly = true, onClick = { expanded = true }) {
            FAIcon(FontAwesomeIcons.Solid.EllipsisVertical, contentDescription = "${stringResource(Res.string.more)}: $name")
        }
        MenuFlyout(visible = expanded, onDismissRequest = { expanded = false }, placement = FlyoutPlacement.BottomAlignedEnd) {
            if (repositoryUrl != null) {
                MenuFlyoutItem(
                    text = { Text(stringResource(Res.string.plugin_marketplace_repository)) },
                    onClick = {
                        expanded = false
                        uriHandler.openUri(repositoryUrl)
                    },
                )
            } else {
                MenuFlyoutItem(text = { Text(pluginId) }, onClick = {}, enabled = false)
            }
            MenuFlyoutItem(
                text = { Text(stringResource(Res.string.plugin_uninstall)) },
                icon = { FAIcon(FontAwesomeIcons.Solid.Trash, contentDescription = null) },
                enabled = !busy,
                onClick = {
                    expanded = false
                    onUninstall()
                },
            )
        }
    }
}

@Composable
private fun ErrorInfoBar(message: String) {
    InfoBar(
        title = { Text(stringResource(Res.string.plugin_issues)) },
        message = { Text(message) },
        severity = InfoBarSeverity.Critical,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun pluginIssueMessage(code: String): String =
    stringResource(
        when (code) {
            "index.corrupt" -> Res.string.plugin_issue_index_corrupt
            "package.missing-or-changed", "icon.missing-or-changed" -> Res.string.plugin_issue_files_missing
            "platform.conflict" -> Res.string.plugin_issue_platform_conflict
            "platform.invalid" -> Res.string.plugin_issue_platform_invalid
            else -> Res.string.plugin_operation_failed
        },
    )

@Composable
private fun runtimeIssueMessage(code: String): String =
    stringResource(
        if (code == "runtime.paused") {
            Res.string.plugin_runtime_paused
        } else {
            Res.string.plugin_runtime_fatal
        },
    )

@Composable
private fun PluginInstallWarningV1.localizedMessage(): String {
    val prefix =
        stringResource(
            when (type) {
                PluginInstallWarningTypeV1.UnverifiedLocal -> Res.string.plugin_unverified_warning
                PluginInstallWarningTypeV1.AddedPermission -> Res.string.plugin_warning_added_permission
                PluginInstallWarningTypeV1.Downgrade -> Res.string.plugin_warning_downgrade
                PluginInstallWarningTypeV1.SameVersionDifferentHash -> Res.string.plugin_warning_changed_package
                PluginInstallWarningTypeV1.Compatibility -> Res.string.plugin_warning_compatibility
                PluginInstallWarningTypeV1.SourceChanged -> Res.string.plugin_warning_source_changed
                PluginInstallWarningTypeV1.TagMoved -> Res.string.plugin_warning_tag_moved
            },
        )
    val localizedDetail =
        permission?.localizedDescription() ?: detail?.replace(
            PluginAbiV1.ACCOUNT_ORIGIN,
            stringResource(Res.string.plugin_permission_account_origin_label),
        )
    return localizedDetail?.let { "$prefix: $it" } ?: prefix
}

private fun CoroutineScope.launchPresenterAction(action: suspend () -> Unit) {
    launch {
        try {
            action()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // The presenter publishes a localized-safe error state.
        }
    }
}

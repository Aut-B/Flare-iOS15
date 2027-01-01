package dev.dimension.flare.ui.screen.settings

import android.content.res.Configuration
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExpandedFullScreenSearchBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SearchBarDefaults
import androidx.compose.material3.SearchBarValue
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberSearchBarState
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
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import compose.icons.FontAwesomeIcons
import compose.icons.fontawesomeicons.Solid
import compose.icons.fontawesomeicons.solid.CircleInfo
import compose.icons.fontawesomeicons.solid.EllipsisVertical
import compose.icons.fontawesomeicons.solid.MagnifyingGlass
import compose.icons.fontawesomeicons.solid.Plus
import compose.icons.fontawesomeicons.solid.PuzzlePiece
import compose.icons.fontawesomeicons.solid.Store
import compose.icons.fontawesomeicons.solid.Trash
import compose.icons.fontawesomeicons.solid.Xmark
import dev.dimension.flare.R
import dev.dimension.flare.common.Locale
import dev.dimension.flare.common.PagingState
import dev.dimension.flare.common.isSuccess
import dev.dimension.flare.data.model.PluginPermission
import dev.dimension.flare.data.repository.PluginAuthoringPhase
import dev.dimension.flare.di.koinGet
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
import dev.dimension.flare.ui.common.itemsIndexed
import dev.dimension.flare.ui.component.BackArrow
import dev.dimension.flare.ui.component.BackButton
import dev.dimension.flare.ui.component.FAIcon
import dev.dimension.flare.ui.component.FlareDropdownMenu
import dev.dimension.flare.ui.component.FlareLargeFlexibleTopAppBar
import dev.dimension.flare.ui.component.FlareScaffold
import dev.dimension.flare.ui.component.LocalTimelineAppearance
import dev.dimension.flare.ui.component.RefreshContainer
import dev.dimension.flare.ui.component.resolveText
import dev.dimension.flare.ui.component.status.ListEmptyView
import dev.dimension.flare.ui.presenter.invoke
import dev.dimension.flare.ui.theme.screenHorizontalPadding
import dev.dimension.flare.ui.theme.segmentedShapes2
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import moe.tlaster.precompose.molecule.producePresenter
import okio.buffer
import okio.source

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AndroidPluginManagementScreen(
    onBack: () -> Unit,
    onSettings: (String) -> Unit,
    onCreateWithAI: () -> Unit = {},
    onExtensions: (String) -> Unit = {},
    onOpenMarketplace: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val subsystem = koinGet<PluginSubsystemV1>()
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
    var checkingUpdates by remember { mutableStateOf(false) }

    fun checkUpdates(forceRefresh: Boolean = true) {
        if (state.busy || checkingUpdates) return
        checkingUpdates = true
        scope.launchPresenterAction {
            try {
                presenter.checkUpdates(forceRefresh)
            } finally {
                checkingUpdates = false
            }
        }
    }
    LaunchedEffect(presenter) {
        checkUpdates(forceRefresh = false)
    }
    var pendingUninstallId by remember { mutableStateOf<String?>(null) }
    val pendingUninstall = state.plugins.firstOrNull { it.pluginId == pendingUninstallId }
    val pendingAuthored = state.authoredPlugins.firstOrNull { it.id == pendingUninstallId }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri ?: return@rememberLauncherForActivityResult
            scope.launchPresenterAction {
                val source =
                    context.contentResolver
                        .openInputStream(uri)
                        ?.source()
                        ?.buffer()
                if (source == null) {
                    presenter.reportOperationFailure()
                } else {
                    source.use { presenter.inspect(it) }
                }
            }
        }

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

    if (state.needsRepositoryDownloadConfirmation && state.gitHubInstall == null) {
        AlertDialog(
            onDismissRequest = { scope.launchPresenterAction { presenter.cancelRepositoryDownload() } },
            title = { Text(stringResource(R.string.plugin_large_repository_title)) },
            text = { Text(stringResource(R.string.plugin_large_repository_message)) },
            confirmButton = {
                TextButton(onClick = { scope.launchPresenterAction { presenter.confirmRepositoryDownload() } }) {
                    Text(stringResource(R.string.plugin_continue_download))
                }
            },
            dismissButton = {
                TextButton(onClick = { scope.launchPresenterAction { presenter.cancelRepositoryDownload() } }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }
    state.pendingInstall?.takeIf { state.gitHubInstall == null }?.let { review ->
        PluginInstallReviewDialog(
            review = review,
            busy = state.busy,
            onConfirm = { addDefaultTabs -> scope.launchPresenterAction { presenter.confirmInstall(addDefaultTabs) } },
            onCancel = { scope.launchPresenterAction { presenter.cancelInstall() } },
        )
    }
    if (pendingUninstall != null || pendingAuthored != null) {
        AlertDialog(
            onDismissRequest = { pendingUninstallId = null },
            title = { Text(stringResource(R.string.plugin_uninstall_confirm_title)) },
            text = {
                Text(
                    stringResource(
                        if (pendingAuthored != null) R.string.plugin_ai_delete_message else R.string.plugin_uninstall_confirm_message,
                        pendingAuthored?.let { "${it.name}\n${it.id}" } ?: pendingUninstall?.nameText?.resolveText().orEmpty(),
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !state.busy,
                    onClick = {
                        val pluginId = requireNotNull(pendingUninstallId)
                        pendingUninstallId = null
                        scope.launchPresenterAction { presenter.uninstall(pluginId) }
                    },
                ) {
                    Text(stringResource(R.string.plugin_uninstall), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingUninstallId = null }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }

    InstalledPluginsScreen(
        state = state,
        checkingUpdates = checkingUpdates,
        onBack = onBack,
        onOpenMarketplace = onOpenMarketplace,
        onGitHubInstall = presenter::openGitHubInstall,
        onCreateWithAI = onCreateWithAI,
        onFileInstall = { picker.launch(arrayOf("application/zip", "application/octet-stream")) },
        onCheckUpdates = { checkUpdates() },
        onRebuildIndex = { scope.launchPresenterAction { presenter.rebuildIndex() } },
        onCleanup = { scope.launchPresenterAction { presenter.cleanup() } },
        onSettings = onSettings,
        onExtensions = onExtensions,
        onCancelPluginUpdate = { id -> scope.launchPresenterAction { presenter.cancelPluginUpdate(id) } },
        onUninstall = { pendingUninstallId = it },
        onUpdate = { id -> scope.launchPresenterAction { presenter.inspectGitHubUpdate(id) } },
        onRetryRuntime = { id -> scope.launchPresenterAction { presenter.retryRuntime(id) } },
        onToggleTimelineProcessor = presenter::setTimelineProcessorEnabled,
    )
}

@Composable
internal fun AndroidPluginMarketplaceScreen(onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val state by producePresenter("plugin_marketplace") { remember { PluginMarketplacePresenter() }.invoke() }

    if (state.needsRepositoryDownloadConfirmation) {
        AlertDialog(
            onDismissRequest = { scope.launchPresenterAction { state.cancelRepositoryDownload() } },
            title = { Text(stringResource(R.string.plugin_large_repository_title)) },
            text = { Text(stringResource(R.string.plugin_large_repository_message)) },
            confirmButton = {
                TextButton(onClick = { scope.launchPresenterAction { state.confirmRepositoryDownload() } }) {
                    Text(stringResource(R.string.plugin_continue_download))
                }
            },
            dismissButton = {
                TextButton(onClick = { scope.launchPresenterAction { state.cancelRepositoryDownload() } }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }
    state.pendingInstall?.let { review ->
        PluginInstallReviewDialog(
            review = review,
            busy = state.busy,
            onConfirm = { addDefaultTabs -> scope.launchPresenterAction { state.confirmInstall(addDefaultTabs) } },
            onCancel = { scope.launchPresenterAction { state.cancelInstall() } },
        )
    }

    Box(Modifier.fillMaxSize()) {
        PluginMarketplaceScreen(
            state = state,
            onBack = onBack,
            onManage = onBack,
        )
        if (state.busy) {
            CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun InstalledPluginsScreen(
    state: PluginManagementStateV1,
    checkingUpdates: Boolean,
    onBack: () -> Unit,
    onOpenMarketplace: () -> Unit,
    onGitHubInstall: () -> Unit,
    onCreateWithAI: () -> Unit,
    onFileInstall: () -> Unit,
    onCheckUpdates: () -> Unit,
    onRebuildIndex: () -> Unit,
    onCleanup: () -> Unit,
    onSettings: (String) -> Unit,
    onExtensions: (String) -> Unit,
    onCancelPluginUpdate: (String) -> Unit,
    onUninstall: (String) -> Unit,
    onUpdate: (String) -> Unit,
    onRetryRuntime: (String) -> Unit,
    onToggleTimelineProcessor: (String, Boolean) -> Unit = { _, _ -> },
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    FlareScaffold(
        topBar = {
            FlareLargeFlexibleTopAppBar(
                title = { Text(stringResource(R.string.settings_plugins_title)) },
                navigationIcon = { BackButton(onBack = onBack) },
                actions = {
                    PluginAddMenu(
                        busy = state.busy,
                        agentEnabled = LocalTimelineAppearance.current.aiConfig.agent,
                        onGitHubInstall = onGitHubInstall,
                        onCreateWithAI = onCreateWithAI,
                        onFileInstall = onFileInstall,
                    )
                    IconButton(onClick = onOpenMarketplace, enabled = !state.busy) {
                        FAIcon(FontAwesomeIcons.Solid.Store, contentDescription = stringResource(R.string.plugin_marketplace))
                    }
                    PluginManagementMenu(
                        state = state,
                        onCheckUpdates = onCheckUpdates,
                        onRebuildIndex = onRebuildIndex,
                        onCleanup = onCleanup,
                    )
                },
                scrollBehavior = scrollBehavior,
            )
        },
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
    ) { padding ->
        RefreshContainer(
            isRefreshing = state.busy || checkingUpdates,
            onRefresh = onCheckUpdates,
            indicatorPadding = padding,
            modifier = Modifier.fillMaxSize(),
            content = {
                PluginManagementList(
                    state = state,
                    onSettings = onSettings,
                    onExtensions = onExtensions,
                    onCancelPluginUpdate = onCancelPluginUpdate,
                    onUninstall = onUninstall,
                    onUpdate = onUpdate,
                    onRetryRuntime = onRetryRuntime,
                    onToggleTimelineProcessor = onToggleTimelineProcessor,
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .padding(padding)
                            .padding(horizontal = screenHorizontalPadding),
                )
            },
        )
    }
}

@Composable
internal fun PluginMarketplaceScreen(
    state: PluginMarketplacePresenter.State,
    onBack: () -> Unit,
    onManage: () -> Unit,
) {
    val query = rememberTextFieldState()
    val searchBarState = rememberSearchBarState()
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current
    val currentState by rememberUpdatedState(state)
    LaunchedEffect(query) {
        snapshotFlow { query.text.toString() }.collect { currentState.setQuery(it) }
    }
    val results = @Composable {
        PluginMarketplaceList(
            state = state,
            onInstall = { entry ->
                keyboard?.hide()
                scope.launch {
                    searchBarState.animateToCollapsed()
                    scope.launchPresenterAction { currentState.inspectMarketplace(entry) }
                }
            },
            onManage = onManage,
            modifier = Modifier.fillMaxSize().imePadding().padding(horizontal = screenHorizontalPadding),
        )
    }
    FlareScaffold(
        topBar = {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                val inputField = @Composable {
                    SearchBarDefaults.InputField(
                        textFieldState = query,
                        searchBarState = searchBarState,
                        onSearch = {
                            scope.launch { searchBarState.animateToCollapsed() }
                            keyboard?.hide()
                        },
                        placeholder = { Text(stringResource(R.string.plugin_marketplace_search)) },
                        leadingIcon = {
                            IconButton(onClick = {
                                if (searchBarState.currentValue == SearchBarValue.Expanded) {
                                    scope.launch { searchBarState.animateToCollapsed() }
                                } else {
                                    onBack()
                                }
                            }) {
                                FAIcon(FontAwesomeIcons.BackArrow, contentDescription = stringResource(R.string.navigate_back))
                            }
                        },
                        trailingIcon = {
                            if (query.text.isNotEmpty()) {
                                IconButton(onClick = { query.clearText() }) {
                                    FAIcon(FontAwesomeIcons.Solid.Xmark, contentDescription = stringResource(R.string.clear_search))
                                }
                            }
                        },
                    )
                }
                androidx.compose.material3.SearchBar(
                    state = searchBarState,
                    inputField = inputField,
                    modifier = Modifier.windowInsetsPadding(SearchBarDefaults.windowInsets).padding(vertical = 8.dp),
                )
                ExpandedFullScreenSearchBar(state = searchBarState, inputField = inputField) { results() }
            }
        },
    ) { padding ->
        if (searchBarState.currentValue != SearchBarValue.Expanded) {
            Box(Modifier.fillMaxSize().padding(padding)) { results() }
        }
    }
}

internal fun configurationLocaleTag(configuration: Configuration): String =
    if (configuration.locales.isEmpty) Locale.language else configuration.locales[0].toLanguageTag()

@Composable
internal fun PluginMarketplaceList(
    state: PluginMarketplacePresenter.State,
    onInstall: (PluginMarketplaceEntryV1) -> Unit,
    onManage: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uriHandler = LocalUriHandler.current
    val localeTag = configurationLocaleTag(LocalConfiguration.current)
    RefreshContainer(
        isRefreshing = state.isRefreshing,
        onRefresh = state::refresh,
        modifier = modifier,
        content = {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
                contentPadding =
                    androidx.compose.foundation.layout
                        .PaddingValues(vertical = 16.dp),
            ) {
                if (state.query.isBlank() && state.items.isSuccess()) {
                    item(key = "marketplace-community-notice") {
                        Card(
                            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                        ) {
                            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                FAIcon(FontAwesomeIcons.Solid.CircleInfo, contentDescription = null, modifier = Modifier.size(20.dp))
                                Text(
                                    text = stringResource(R.string.plugin_marketplace_community_notice),
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                            }
                        }
                    }
                }
                state.error?.let { error ->
                    item(key = "marketplace-install-error") {
                        Text(
                            "${stringResource(R.string.plugin_operation_failed)}: ${error.take(512)}",
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
                itemsIndexed(
                    state = state.items,
                    key = { it.id },
                    loadingCount = 1,
                    loadingContent = { _, _ ->
                        Box(Modifier.fillParentMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    },
                    errorContent = {
                        Column {
                            Text(stringResource(R.string.plugin_marketplace_failed), color = MaterialTheme.colorScheme.error)
                            TextButton(onClick = { (state.items as? PagingState.Error)?.onRetry?.invoke() }) {
                                Text(stringResource(R.string.plugin_retry))
                            }
                        }
                    },
                    emptyContent = {
                        ListEmptyView(
                            text =
                                stringResource(
                                    if (state.query.isBlank()) R.string.plugin_marketplace_empty else R.string.empty_search_results,
                                ),
                            icon =
                                if (state.query.isBlank()) {
                                    FontAwesomeIcons.Solid.PuzzlePiece
                                } else {
                                    FontAwesomeIcons.Solid.MagnifyingGlass
                                },
                            modifier = Modifier.fillParentMaxSize(),
                        )
                    },
                ) { index, itemCount, entry ->
                    val iconPath by produceState<String?>(null, entry.icon) { value = state.icon(entry) }
                    val managed = state.isManaged(entry.id)
                    val repositoryUrl = entry.repositoryWebUrl.takeIf(String::isNotEmpty)
                    val localizedName = entry.localizedName(localeTag)
                    val localizedDescription = entry.localizedDescription(localeTag)
                    PluginListRow(
                        name = localizedName,
                        iconPath = iconPath,
                        source = entry.repositoryFullName,
                        sourceUrl = repositoryUrl,
                        version = entry.version,
                        updatedAt = entry.updatedAt,
                        description = localizedDescription,
                        shapes = ListItemDefaults.segmentedShapes2(index, itemCount),
                        actions = {
                            if (managed) {
                                FilledTonalButton(
                                    onClick = onManage,
                                    modifier = Modifier.weight(1f, fill = false),
                                    contentPadding = ButtonDefaults.ExtraSmallContentPadding,
                                ) {
                                    Text(stringResource(R.string.plugin_marketplace_manage))
                                }
                            } else {
                                Button(
                                    onClick = { onInstall(entry) },
                                    modifier = Modifier.weight(1f, fill = false),
                                    enabled = state.canInstall,
                                    contentPadding = ButtonDefaults.ExtraSmallContentPadding,
                                ) {
                                    Text(stringResource(R.string.plugin_marketplace_install))
                                }
                            }
                            if (repositoryUrl != null) {
                                var showsMenu by remember { mutableStateOf(false) }
                                Box {
                                    IconButton(onClick = { showsMenu = true }) {
                                        FAIcon(
                                            FontAwesomeIcons.Solid.EllipsisVertical,
                                            contentDescription = "${stringResource(R.string.more)}: $localizedName",
                                        )
                                    }
                                    FlareDropdownMenu(expanded = showsMenu, onDismissRequest = { showsMenu = false }) {
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.plugin_marketplace_repository)) },
                                            onClick = {
                                                showsMenu = false
                                                uriHandler.openUri(repositoryUrl)
                                            },
                                        )
                                    }
                                }
                            }
                        },
                        details = {
                            if (managed && !state.isInstalled(entry.id)) {
                                Text(stringResource(R.string.plugin_marketplace_local), style = MaterialTheme.typography.bodySmall)
                            }
                        },
                    )
                }
            }
        },
    )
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
        IconButton(enabled = !busy, onClick = { expanded = true }) {
            FAIcon(FontAwesomeIcons.Solid.Plus, contentDescription = stringResource(R.string.plugin_add))
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.plugin_install_github)) },
                onClick = {
                    expanded = false
                    onGitHubInstall()
                },
            )
            if (agentEnabled) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.plugin_ai_create)) },
                    onClick = {
                        expanded = false
                        onCreateWithAI()
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.plugin_install)) },
                onClick = {
                    expanded = false
                    onFileInstall()
                },
            )
        }
    }
}

@Composable
internal fun PluginManagementMenu(
    state: PluginManagementStateV1,
    onCheckUpdates: () -> Unit,
    onRebuildIndex: () -> Unit,
    onCleanup: () -> Unit,
) {
    var showsMaintenanceMenu by remember { mutableStateOf(false) }
    Box {
        IconButton(
            enabled = !state.busy,
            onClick = { showsMaintenanceMenu = true },
        ) {
            FAIcon(
                imageVector = FontAwesomeIcons.Solid.EllipsisVertical,
                contentDescription = stringResource(R.string.more),
            )
        }
        DropdownMenu(
            expanded = showsMaintenanceMenu,
            onDismissRequest = { showsMaintenanceMenu = false },
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.plugin_check_updates)) },
                enabled = state.plugins.any { it.sourceUrl != null },
                onClick = {
                    showsMaintenanceMenu = false
                    onCheckUpdates()
                },
            )
            if (state.canRebuildIndex) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.plugin_rebuild_index)) },
                    onClick = {
                        showsMaintenanceMenu = false
                        onRebuildIndex()
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.plugin_cleanup)) },
                enabled = !state.canRebuildIndex,
                onClick = {
                    showsMaintenanceMenu = false
                    onCleanup()
                },
            )
        }
    }
}

@Composable
private fun PluginInstallReviewDialog(
    review: PluginInstallReviewV1,
    busy: Boolean,
    onConfirm: (Boolean) -> Unit,
    onCancel: () -> Unit,
) {
    var addDefaultTabs by remember(review.pluginId) { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = { if (!busy) onCancel() },
        title = { Text("${review.name} ${review.version}") },
        text = {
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
        confirmButton = {
            Button(onClick = { onConfirm(addDefaultTabs) }, enabled = !busy) {
                Text(stringResource(R.string.plugin_confirm_install))
            }
        },
        dismissButton = {
            TextButton(onClick = onCancel, enabled = !busy) {
                Text(stringResource(android.R.string.cancel))
            }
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
                R.string.plugin_unverified_warning
            } else {
                R.string.plugin_unverified_github_warning
            },
        ),
        color = MaterialTheme.colorScheme.error,
    )
    review.sourceUrl?.let { Text(it) }
    if (review.capabilities.isNotEmpty()) {
        Text(stringResource(R.string.plugin_capabilities), style = MaterialTheme.typography.titleSmall)
        review.capabilities.forEach { Text("• $it") }
    }
    if (review.permissions.isNotEmpty()) {
        Text(stringResource(R.string.plugin_permissions), style = MaterialTheme.typography.titleSmall)
        review.permissions.forEach { permission ->
            Text("• ${permission.localizedDescription()}")
        }
    }
    review.warnings
        .filterNot { it.type == PluginInstallWarningTypeV1.UnverifiedLocal }
        .forEach { Text("• ${it.localizedMessage()}") }
    if (review.canAutoAddDefaultTabs) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .toggleable(
                        value = addDefaultTabs,
                        role = Role.Checkbox,
                        onValueChange = onAddDefaultTabsChange,
                    ).padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Checkbox(checked = addDefaultTabs, onCheckedChange = null)
            Column {
                Text(stringResource(R.string.plugin_install_auto_add_tabs))
                Text(
                    review.defaultGuestTabTitles.joinToString(),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
internal fun PluginPermission.localizedDescription(): String {
    if (type == dev.dimension.flare.data.model.PluginPermissionType.MediaNetwork) {
        return stringResource(R.string.plugin_permission_media_network)
    }
    if (type == dev.dimension.flare.data.model.PluginPermissionType.TimelinePostAccess) {
        return stringResource(R.string.plugin_permission_timeline_post_access)
    }
    if (type == dev.dimension.flare.data.model.PluginPermissionType.AccountHttpOrigin) {
        val displayOrigin =
            if (origin ==
                PluginAbiV1.ACCOUNT_ORIGIN
            ) {
                stringResource(R.string.plugin_permission_account_origin_label)
            } else {
                origin
            }
        return stringResource(R.string.plugin_permission_account_http_origin, platformId.orEmpty(), displayOrigin)
    }
    if (type == dev.dimension.flare.data.model.PluginPermissionType.HttpOrigin) {
        return stringResource(R.string.plugin_permission_http_origin, origin)
    }
    val accountRelativePath =
        origin
            .takeIf { it == PluginAbiV1.ACCOUNT_ORIGIN || it.startsWith("${PluginAbiV1.ACCOUNT_ORIGIN}/") }
            ?.removePrefix(PluginAbiV1.ACCOUNT_ORIGIN)
    val displayOrigin =
        if (accountRelativePath != null) {
            stringResource(R.string.plugin_permission_account_origin_label) + accountRelativePath
        } else {
            origin
        }
    return cookieName?.let {
        stringResource(R.string.plugin_permission_cookie, displayOrigin, it)
    } ?: if (accountRelativePath != null) {
        stringResource(R.string.plugin_permission_account_origin)
    } else {
        stringResource(R.string.plugin_permission_auth_origin, displayOrigin)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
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
    var url by remember { mutableStateOf("") }
    val install = state.gitHubInstall ?: return
    val review = state.pendingInstall
    var addDefaultTabs by remember(review?.pluginId) { mutableStateOf(true) }
    val largeRepository = state.needsRepositoryDownloadConfirmation
    val dismiss = if (largeRepository) onCancelDownload else onDismiss
    AlertDialog(
        onDismissRequest = { if (!install.busy) dismiss() },
        title = {
            Text(
                if (largeRepository) {
                    stringResource(R.string.plugin_large_repository_title)
                } else {
                    review?.let { "${it.name} ${it.version}" } ?: stringResource(R.string.plugin_install_github)
                },
            )
        },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (largeRepository) {
                    Text(stringResource(R.string.plugin_large_repository_message))
                } else if (review == null) {
                    OutlinedTextField(
                        value = url,
                        onValueChange = {
                            url = it
                            onUrlChanged()
                        },
                        label = { Text(stringResource(R.string.plugin_github_repository)) },
                        placeholder = { Text("https://github.com/owner/repository") },
                        supportingText = { Text(stringResource(R.string.plugin_github_path_hint)) },
                        singleLine = true,
                        enabled = !install.busy,
                    )
                } else {
                    PluginInstallReviewContent(
                        review = review,
                        addDefaultTabs = addDefaultTabs,
                        onAddDefaultTabsChange = { addDefaultTabs = it },
                    )
                }
                install.error?.let { Text(it.take(512), color = MaterialTheme.colorScheme.error) }
                if (install.busy) {
                    LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !install.busy && (largeRepository || review != null || url.isNotBlank()),
                onClick = {
                    if (largeRepository) {
                        onConfirmDownload()
                    } else if (review == null) {
                        onInstall(url)
                    } else {
                        onConfirm(addDefaultTabs)
                    }
                },
            ) {
                Text(stringResource(if (largeRepository) R.string.plugin_continue_download else R.string.plugin_confirm_install))
            }
        },
        dismissButton = {
            TextButton(enabled = !install.busy, onClick = dismiss) { Text(stringResource(android.R.string.cancel)) }
        },
    )
}

@Composable
internal fun PluginManagementList(
    state: PluginManagementStateV1,
    onSettings: (String) -> Unit,
    onCancelPluginUpdate: (String) -> Unit,
    onUninstall: (String) -> Unit,
    onUpdate: (String) -> Unit,
    onRetryRuntime: (String) -> Unit,
    modifier: Modifier = Modifier,
    onExtensions: (String) -> Unit = {},
    onToggleTimelineProcessor: (String, Boolean) -> Unit = { _, _ -> },
) {
    LazyColumn(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
    ) {
        item(key = "beta-notice") {
            Card(
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
            ) {
                Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FAIcon(FontAwesomeIcons.Solid.CircleInfo, contentDescription = null, modifier = Modifier.size(20.dp))
                    val linkText = stringResource(R.string.plugin_report_issue)
                    val description = stringResource(R.string.plugin_beta_description, linkText)
                    Text(
                        text =
                            buildAnnotatedString {
                                append(description)
                                val start = description.indexOf(linkText)
                                if (start >= 0) {
                                    addLink(
                                        LinkAnnotation.Url(
                                            "https://github.com/flaresocialapp/Flare/issues",
                                            TextLinkStyles(
                                                SpanStyle(
                                                    color = MaterialTheme.colorScheme.primary,
                                                    textDecoration = TextDecoration.Underline,
                                                ),
                                            ),
                                        ),
                                        start,
                                        start + linkText.length,
                                    )
                                }
                            },
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
        if (state.error != null) {
            item(key = "operation-error") {
                MessageItem(
                    title = "${stringResource(R.string.plugin_operation_failed)}: ${state.error.orEmpty().take(512)}",
                    isError = true,
                )
            }
        }
        state.issues.forEach { issue ->
            item(key = "issue:${issue.code}:${issue.pluginId}") {
                MessageItem(
                    title =
                        if (issue.code ==
                            "update.failed"
                        ) {
                            "${issue.pluginId}: ${issue.message.take(512)}"
                        } else {
                            pluginIssueMessage(issue.code)
                        },
                    isError = true,
                )
            }
        }
        state.runtimeIssues.forEach { issue ->
            item(key = "runtime:${issue.pluginId}") {
                SegmentedListItem(
                    onClick = {},
                    shapes = ListItemDefaults.segmentedShapes2(0, 1),
                    content = { Text(runtimeIssueMessage(issue.code)) },
                    supportingContent = { Text(issue.pluginId) },
                    trailingContent = {
                        TextButton(
                            enabled = !state.busy,
                            onClick = { onRetryRuntime(issue.pluginId) },
                        ) {
                            Text(stringResource(R.string.plugin_retry))
                        }
                    },
                )
            }
        }
        if (state.items.isEmpty()) {
            item(key = "empty") {
                SegmentedListItem(
                    onClick = {},
                    shapes = ListItemDefaults.segmentedShapes2(0, 1),
                    content = { Text(stringResource(R.string.plugin_empty)) },
                    supportingContent = { Text(stringResource(R.string.settings_plugins_subtitle)) },
                )
            }
        } else {
            itemsIndexed(
                items = state.items,
                key = { _, plugin -> plugin.pluginId },
            ) { index, plugin ->
                PluginItem(
                    plugin = plugin,
                    busy = state.busy,
                    shapesIndex = index,
                    shapesCount = state.items.size,
                    onSettings = onSettings,
                    onExtensions = onExtensions,
                    onCancelUpdate = onCancelPluginUpdate,
                    onUninstall = onUninstall,
                    onUpdate = onUpdate,
                    onToggleTimelineProcessor = onToggleTimelineProcessor,
                )
            }
        }
    }
}

@Composable
internal fun PluginItem(
    plugin: PluginManagementItemV1,
    busy: Boolean,
    shapesIndex: Int,
    shapesCount: Int,
    onSettings: (String) -> Unit,
    onCancelUpdate: (String) -> Unit,
    onUninstall: (String) -> Unit,
    onUpdate: (String) -> Unit,
    onExtensions: (String) -> Unit = {},
    onToggleTimelineProcessor: (String, Boolean) -> Unit = { _, _ -> },
) {
    val name = plugin.nameText.resolveText().ifBlank { stringResource(R.string.plugin_ai_untitled) }
    val authoring = plugin.authoring
    val authoredSource = authoring?.let { stringResource(R.string.plugin_ai_source_revision, it.revision) }
    val sourceUrl = plugin.repositoryWebUrl
    val uriHandler = LocalUriHandler.current
    PluginListRow(
        name = name,
        iconPath = plugin.iconPath,
        source = plugin.repositoryFullName ?: plugin.sourceUrl ?: authoredSource ?: stringResource(R.string.plugin_local_import),
        sourceUrl = sourceUrl,
        version = plugin.version,
        updatedAt = plugin.updatedAt,
        shapes = ListItemDefaults.segmentedShapes2(shapesIndex, shapesCount),
        actions = {
            if (plugin.availableUpdate != null) {
                Button(
                    enabled = !busy,
                    onClick = { onUpdate(plugin.pluginId) },
                    modifier = Modifier.weight(1f, fill = false),
                    contentPadding = ButtonDefaults.ExtraSmallContentPadding,
                ) {
                    Text(stringResource(R.string.plugin_update))
                }
            }
            if (authoring?.canCancelUpdate == true) {
                OutlinedButton(
                    enabled = !busy,
                    onClick = { onCancelUpdate(plugin.pluginId) },
                    modifier = Modifier.weight(1f, fill = false),
                    contentPadding = ButtonDefaults.ExtraSmallContentPadding,
                ) {
                    Text(stringResource(R.string.plugin_ai_stop))
                }
            }
            PluginItemMenu(
                pluginId = plugin.pluginId,
                name = name,
                busy = busy,
                onUninstall = { onUninstall(plugin.pluginId) },
                onSettings = if (plugin.hasSettings) ({ onSettings(plugin.pluginId) }) else null,
                onExtensions = if (plugin.hasPlatformExtension) ({ onExtensions(plugin.pluginId) }) else null,
                onOpenRepository = sourceUrl?.let { { uriHandler.openUri(it) } },
            )
        },
        details = {
            if (authoring != null) {
                if (plugin.sourceUrl != null && authoredSource != null) Text(authoredSource, style = MaterialTheme.typography.bodySmall)
                if (authoring.phase != PluginAuthoringPhase.Idle && authoring.phase != PluginAuthoringPhase.Applied) {
                    Text(pluginAuthoringLabel(authoring.phase))
                }
                authoring.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
            if (plugin.hasTimelineProcessor) {
                Row(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp)
                            .toggleable(
                                value = plugin.timelineProcessorEnabled,
                                enabled = !busy,
                                role = Role.Switch,
                                onValueChange = { enabled -> onToggleTimelineProcessor(plugin.pluginId, enabled) },
                            ).heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = stringResource(R.string.plugin_timeline_processor_toggle),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                    )
                    Switch(
                        checked = plugin.timelineProcessorEnabled,
                        enabled = !busy,
                        onCheckedChange = null,
                    )
                }
            }
        },
    )
}

@Composable
internal fun PluginItemMenu(
    pluginId: String,
    name: String,
    busy: Boolean,
    onUninstall: () -> Unit,
    onSettings: (() -> Unit)?,
    onExtensions: (() -> Unit)? = null,
    onOpenRepository: (() -> Unit)? = null,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        IconButton(enabled = !busy, onClick = { expanded = true }) {
            FAIcon(FontAwesomeIcons.Solid.EllipsisVertical, contentDescription = "${stringResource(R.string.more)}: $name")
        }
        FlareDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            if (onOpenRepository != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.plugin_marketplace_repository)) },
                    onClick = {
                        expanded = false
                        onOpenRepository()
                    },
                )
            } else {
                DropdownMenuItem(text = { Text(pluginId) }, onClick = {}, enabled = false)
            }
            if (onExtensions != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.plugin_extension_title)) },
                    enabled = !busy,
                    onClick = {
                        expanded = false
                        onExtensions()
                    },
                )
            }
            if (onSettings != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.settings_title)) },
                    enabled = !busy,
                    onClick = {
                        expanded = false
                        onSettings()
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.plugin_uninstall)) },
                leadingIcon = { FAIcon(FontAwesomeIcons.Solid.Trash, contentDescription = null) },
                colors =
                    MenuDefaults.itemColors(
                        textColor = MaterialTheme.colorScheme.error,
                        leadingIconColor = MaterialTheme.colorScheme.error,
                    ),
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
private fun MessageItem(
    title: String,
    isError: Boolean,
) {
    SegmentedListItem(
        onClick = {},
        shapes = ListItemDefaults.segmentedShapes2(0, 1),
        content = {
            Text(
                title,
                color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            )
        },
    )
}

@Composable
private fun pluginIssueMessage(code: String): String =
    stringResource(
        when (code) {
            "index.corrupt" -> R.string.plugin_issue_index_corrupt
            "package.missing-or-changed", "icon.missing-or-changed" -> R.string.plugin_issue_files_missing
            "platform.conflict" -> R.string.plugin_issue_platform_conflict
            "platform.invalid" -> R.string.plugin_issue_platform_invalid
            else -> R.string.plugin_operation_failed
        },
    )

@Composable
private fun runtimeIssueMessage(code: String): String =
    stringResource(
        if (code == "runtime.paused") {
            R.string.plugin_runtime_paused
        } else {
            R.string.plugin_runtime_fatal
        },
    )

@Composable
private fun PluginInstallWarningV1.localizedMessage(): String {
    val prefix =
        stringResource(
            when (type) {
                PluginInstallWarningTypeV1.UnverifiedLocal -> R.string.plugin_unverified_warning
                PluginInstallWarningTypeV1.AddedPermission -> R.string.plugin_warning_added_permission
                PluginInstallWarningTypeV1.Downgrade -> R.string.plugin_warning_downgrade
                PluginInstallWarningTypeV1.SameVersionDifferentHash -> R.string.plugin_warning_changed_package
                PluginInstallWarningTypeV1.Compatibility -> R.string.plugin_warning_compatibility
                PluginInstallWarningTypeV1.SourceChanged -> R.string.plugin_warning_source_changed
                PluginInstallWarningTypeV1.TagMoved -> R.string.plugin_warning_tag_moved
            },
        )
    val localizedDetail =
        permission?.localizedDescription() ?: detail?.replace(
            PluginAbiV1.ACCOUNT_ORIGIN,
            stringResource(R.string.plugin_permission_account_origin_label),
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

package dev.dimension.flare.ui.screen.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.ToggleButtonShapes
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import compose.icons.FontAwesomeIcons
import compose.icons.fontawesomeicons.Regular
import compose.icons.fontawesomeicons.Solid
import compose.icons.fontawesomeicons.regular.CommentDots
import compose.icons.fontawesomeicons.solid.At
import compose.icons.fontawesomeicons.solid.Bell
import compose.icons.fontawesomeicons.solid.CaretDown
import compose.icons.fontawesomeicons.solid.Check
import compose.icons.fontawesomeicons.solid.Heart
import dev.dimension.flare.R
import dev.dimension.flare.common.PagingState
import dev.dimension.flare.common.isRefreshing
import dev.dimension.flare.data.datasource.microblog.NotificationFilter
import dev.dimension.flare.data.model.BottomBarBehavior
import dev.dimension.flare.data.model.TimelineDisplayMode
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.component.AvatarComponent
import dev.dimension.flare.ui.component.FAIcon
import dev.dimension.flare.ui.component.FlareDropdownMenu
import dev.dimension.flare.ui.component.FlareScaffold
import dev.dimension.flare.ui.component.FlareTopAppBar
import dev.dimension.flare.ui.component.LocalGlobalAppearance
import dev.dimension.flare.ui.component.LocalTimelineAppearance
import dev.dimension.flare.ui.component.RefreshContainer
import dev.dimension.flare.ui.component.platform.isCompatScreen
import dev.dimension.flare.ui.component.status.LazyStatusVerticalStaggeredGrid
import dev.dimension.flare.ui.component.status.LocalUseSemanticNotificationIcons
import dev.dimension.flare.ui.component.status.status
import dev.dimension.flare.ui.model.UiState
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.onSuccess
import dev.dimension.flare.ui.presenter.home.AllNotificationPresenter
import dev.dimension.flare.ui.presenter.home.NotificationAccountItem
import dev.dimension.flare.ui.presenter.invoke
import dev.dimension.flare.ui.theme.isLightTheme
import dev.dimension.flare.ui.theme.screenHorizontalPadding
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.launch
import moe.tlaster.precompose.molecule.producePresenter

private const val MAX_INLINE_COMPACT_NOTIFICATION_ACCOUNTS = 3
private const val MAX_INLINE_WIDE_NOTIFICATION_ACCOUNTS = 6

internal fun shouldUseNotificationAccountDropdown(
    accountCount: Int,
    isCompactScreen: Boolean,
): Boolean {
    val maxInline =
        if (isCompactScreen) {
            MAX_INLINE_COMPACT_NOTIFICATION_ACCOUNTS
        } else {
            MAX_INLINE_WIDE_NOTIFICATION_ACCOUNTS
        }
    return accountCount > maxInline
}

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3ExpressiveApi::class,
)
@Composable
internal fun NotificationScreen() {
    val state by producePresenter(key = "notification") {
        presenter()
    }
    val lazyListState = rememberLazyStaggeredGridState()
    RegisterTabCallback(
        lazyListState = lazyListState,
        onRefresh = {
            state.refresh()
        },
    )
    NotificationScreenContent(
        notifications = state.notifications,
        selectedAccountKey = state.selectedAccountKey,
        canSwitchAccount = state.canSwitchAccount,
        supportedNotificationFilters = state.supportedNotificationFilters,
        selectedFilter = state.selectedFilter,
        timeline = state.timeline,
        lazyListState = lazyListState,
        onSelectAccount = { state.setAccount(it.profile) },
        onSelectFilter = { state.setFilter(it) },
        onRefresh = state::refresh,
    )
}

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3ExpressiveApi::class,
)
@Composable
internal fun NotificationScreenContent(
    notifications: ImmutableList<NotificationAccountItem>,
    selectedAccountKey: MicroBlogKey?,
    canSwitchAccount: Boolean,
    supportedNotificationFilters: UiState<ImmutableList<NotificationFilter>>,
    selectedFilter: NotificationFilter?,
    timeline: PagingState<UiTimelineV2>,
    onSelectAccount: (NotificationAccountItem) -> Unit,
    onSelectFilter: (NotificationFilter) -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    lazyListState: LazyStaggeredGridState = rememberLazyStaggeredGridState(),
) {
    var lastScrollSwitchKey by remember { mutableStateOf<Pair<MicroBlogKey?, NotificationFilter?>?>(null) }
    val currentSwitchKey = selectedAccountKey to selectedFilter
    LaunchedEffect(currentSwitchKey) {
        val previous = lastScrollSwitchKey
        lastScrollSwitchKey = currentSwitchKey
        if (previous != null && previous != currentSwitchKey) {
            lazyListState.scrollToItem(0)
        }
    }

    val isCompatScreen = isCompatScreen()
    val usePlainLightSurface =
        LocalTimelineAppearance.current.timelineDisplayMode == TimelineDisplayMode.Plain &&
            isLightTheme() &&
            isCompatScreen
    val topAppBarScrollBehavior =
        if (LocalGlobalAppearance.current.bottomBarBehavior == BottomBarBehavior.AlwaysShow) {
            TopAppBarDefaults.pinnedScrollBehavior()
        } else {
            TopAppBarDefaults.enterAlwaysScrollBehavior()
        }
    val topBarColors =
        if (usePlainLightSurface) {
            TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.surface,
                scrolledContainerColor = MaterialTheme.colorScheme.surface,
                actionIconContentColor = MaterialTheme.colorScheme.primary,
            )
        } else {
            TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.background,
                scrolledContainerColor = MaterialTheme.colorScheme.background,
                actionIconContentColor = MaterialTheme.colorScheme.primary,
            )
        }

    val selectedAccountItem =
        remember(notifications, selectedAccountKey) {
            notifications.firstOrNull { it.profile.key == selectedAccountKey }
        }
    val selectedAccountUnreadCount = selectedAccountItem?.badge?.coerceAtLeast(0) ?: 0
    val useAccountDropdown =
        shouldUseNotificationAccountDropdown(
            accountCount = notifications.size,
            isCompactScreen = isCompatScreen,
        )

    FlareScaffold(
        topBar = {
            FlareTopAppBar(
                colors = topBarColors,
                scrollBehavior = topAppBarScrollBehavior,
                title = {
                    if (canSwitchAccount && notifications.isNotEmpty()) {
                        if (useAccountDropdown) {
                            NotificationAccountDropdown(
                                accounts = notifications,
                                selectedAccountKey = selectedAccountKey,
                                onSelectAccount = onSelectAccount,
                            )
                        } else {
                            NotificationInlineAccountPills(
                                accounts = notifications,
                                selectedAccountKey = selectedAccountKey,
                                usePlainLightSurface = usePlainLightSurface,
                                onSelectAccount = onSelectAccount,
                            )
                        }
                    } else {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = stringResource(id = R.string.home_tab_notifications_title),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (selectedAccountUnreadCount > 0) {
                                Badge(
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                                ) {
                                    Text(
                                        text = selectedAccountUnreadCount.toString(),
                                        maxLines = 1,
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                }
                            }
                        }
                    }
                },
            )
        },
        modifier = modifier.nestedScroll(topAppBarScrollBehavior.nestedScrollConnection),
    ) { contentPadding ->
        CompositionLocalProvider(
            LocalUseSemanticNotificationIcons provides true,
        ) {
            RefreshContainer(
                indicatorPadding = contentPadding,
                onRefresh = onRefresh,
                isRefreshing = timeline.isRefreshing,
                content = {
                    LazyStatusVerticalStaggeredGrid(
                        state = lazyListState,
                        contentPadding = contentPadding,
                    ) {
                        if (notifications.isNotEmpty()) {
                            supportedNotificationFilters.onSuccess { filters ->
                                if (filters.size > 1) {
                                    item(
                                        key = "notification_filter_bar",
                                        span = StaggeredGridItemSpan.FullLine,
                                    ) {
                                        NotificationExpressiveFilterBar(
                                            filters = filters,
                                            selectedFilter = selectedFilter ?: filters.first(),
                                            isCompatScreen = isCompatScreen,
                                            usePlainLightSurface = usePlainLightSurface,
                                            onFilterChanged = onSelectFilter,
                                        )
                                    }
                                }
                            }
                        }
                        status(
                            pagingState = timeline,
                            emptyContent = {
                                NotificationExpressiveEmptyState(
                                    hasAccounts = notifications.isNotEmpty(),
                                    filter = selectedFilter,
                                    onRefresh = onRefresh,
                                )
                            },
                        )
                    }
                },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun NotificationInlineAccountPills(
    accounts: ImmutableList<NotificationAccountItem>,
    selectedAccountKey: MicroBlogKey?,
    usePlainLightSurface: Boolean,
    onSelectAccount: (NotificationAccountItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val pureColorMode = LocalGlobalAppearance.current.pureColorMode
    val pillColors =
        ToggleButtonDefaults.colors(
            containerColor =
                when {
                    pureColorMode -> MaterialTheme.colorScheme.surface
                    usePlainLightSurface -> MaterialTheme.colorScheme.surfaceContainer
                    else -> MaterialTheme.colorScheme.surfaceContainerLow
                },
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            checkedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
            checkedContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        )
    val uncheckedBorder =
        if (pureColorMode) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        } else {
            null
        }
    val shapes =
        ToggleButtonShapes(
            shape = RoundedCornerShape(12.dp),
            pressedShape = RoundedCornerShape(8.dp),
            checkedShape = CircleShape,
        )

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(end = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        accounts.forEach { item ->
            val checked = item.profile.key == selectedAccountKey
            ToggleButton(
                checked = checked,
                onCheckedChange = { isChecked ->
                    if (isChecked) {
                        onSelectAccount(item)
                    }
                },
                shapes = shapes,
                colors = pillColors,
                border = if (checked) null else uncheckedBorder,
                contentPadding = PaddingValues(start = 6.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                modifier = Modifier.heightIn(min = 38.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AvatarComponent(
                        data = item.profile.avatar,
                        size = 22.dp,
                    )
                    Text(
                        text = item.profile.handle.display,
                        style = MaterialTheme.typography.labelLargeEmphasized,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (item.badge > 0) {
                        Badge(
                            containerColor =
                                if (checked) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.error
                                },
                            contentColor =
                                if (checked) {
                                    MaterialTheme.colorScheme.onPrimary
                                } else {
                                    MaterialTheme.colorScheme.onError
                                },
                        ) {
                            Text(
                                text = item.badge.toString(),
                                maxLines = 1,
                                style = MaterialTheme.typography.labelSmall,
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
private fun NotificationAccountDropdown(
    accounts: ImmutableList<NotificationAccountItem>,
    selectedAccountKey: MicroBlogKey?,
    onSelectAccount: (NotificationAccountItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedAccount =
        remember(accounts, selectedAccountKey) {
            accounts.firstOrNull { it.profile.key == selectedAccountKey } ?: accounts.first()
        }
    val totalUnread =
        remember(accounts) {
            accounts.sumOf { it.badge.coerceAtLeast(0) }
        }
    val motionScheme = MaterialTheme.motionScheme
    val description =
        stringResource(
            R.string.notification_switch_account_description,
            selectedAccount.profile.handle.display,
        )

    Box(modifier = modifier) {
        Surface(
            onClick = { expanded = true },
            shape = CircleShape,
            color = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier =
                Modifier
                    .heightIn(min = 40.dp)
                    .semantics {
                        role = Role.Button
                        contentDescription = description
                    },
        ) {
            AnimatedContent(
                targetState = selectedAccount to totalUnread,
                transitionSpec = {
                    fadeIn(motionScheme.fastEffectsSpec()) togetherWith
                        fadeOut(motionScheme.fastEffectsSpec())
                },
                label = "notification_account_dropdown",
            ) { (accountItem, unreadCount) ->
                Row(
                    modifier = Modifier.padding(start = 6.dp, end = 12.dp, top = 5.dp, bottom = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    AvatarComponent(
                        data = accountItem.profile.avatar,
                        size = 24.dp,
                    )
                    Column(
                        verticalArrangement = Arrangement.spacedBy(0.dp),
                    ) {
                        Text(
                            text = accountItem.profile.handle.display,
                            style = MaterialTheme.typography.labelLargeEmphasized,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 200.dp),
                        )
                        if (unreadCount > 0) {
                            Text(
                                text = stringResource(R.string.notification_unread_count, unreadCount),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.78f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    FAIcon(
                        imageVector = FontAwesomeIcons.Solid.CaretDown,
                        contentDescription = null,
                        modifier = Modifier.size(12.dp),
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
        }

        FlareDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.widthIn(min = 220.dp, max = 320.dp),
        ) {
            accounts.forEach { item ->
                val isSelected = item.profile.key == selectedAccountKey
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(
                                text = item.profile.handle.display,
                                style =
                                    if (isSelected) {
                                        MaterialTheme.typography.labelLargeEmphasized
                                    } else {
                                        MaterialTheme.typography.bodyMedium
                                    },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (item.badge > 0) {
                                Text(
                                    text = stringResource(R.string.notification_unread_count, item.badge),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                        }
                    },
                    leadingIcon = {
                        AvatarComponent(
                            data = item.profile.avatar,
                            size = 24.dp,
                        )
                    },
                    trailingIcon =
                        if (isSelected) {
                            {
                                FAIcon(
                                    imageVector = FontAwesomeIcons.Solid.Check,
                                    contentDescription = stringResource(R.string.selected),
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        } else {
                            null
                        },
                    onClick = {
                        expanded = false
                        onSelectAccount(item)
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun NotificationExpressiveFilterBar(
    filters: ImmutableList<NotificationFilter>,
    selectedFilter: NotificationFilter,
    isCompatScreen: Boolean,
    usePlainLightSurface: Boolean,
    onFilterChanged: (NotificationFilter) -> Unit,
    modifier: Modifier = Modifier,
) {
    val pureColorMode = LocalGlobalAppearance.current.pureColorMode
    val equalWidth = isCompatScreen && filters.size <= 2
    val toggleColors =
        ToggleButtonDefaults.colors(
            containerColor =
                when {
                    pureColorMode -> MaterialTheme.colorScheme.surface
                    usePlainLightSurface -> MaterialTheme.colorScheme.surfaceContainer
                    else -> MaterialTheme.colorScheme.surfaceContainerLow
                },
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            checkedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
            checkedContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        )
    val uncheckedBorder =
        if (pureColorMode) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        } else {
            null
        }
    val rowModifier =
        if (equalWidth) {
            modifier
                .fillMaxWidth()
                .padding(horizontal = screenHorizontalPadding)
                .padding(top = 4.dp, bottom = 10.dp)
        } else {
            modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = screenHorizontalPadding)
                .padding(top = 4.dp, bottom = 10.dp)
        }

    Row(
        modifier = rowModifier,
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        filters.forEachIndexed { index, filter ->
            val checked = filter == selectedFilter
            val shapes =
                when {
                    filters.size <= 1 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    index == 0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                    index == filters.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                    else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                }
            ToggleButton(
                checked = checked,
                onCheckedChange = { isChecked ->
                    if (isChecked) {
                        onFilterChanged(filter)
                    }
                },
                shapes = shapes,
                colors = toggleColors,
                border = if (checked) null else uncheckedBorder,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                modifier =
                    Modifier
                        .heightIn(min = 40.dp)
                        .let { base ->
                            if (equalWidth) base.weight(1f) else base
                        },
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    FAIcon(
                        imageVector = filter.icon,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = stringResource(id = filter.title),
                        style = MaterialTheme.typography.labelLargeEmphasized,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun NotificationExpressiveEmptyState(
    hasAccounts: Boolean,
    filter: NotificationFilter?,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val icon: ImageVector
    val titleRes: Int
    val subtitleRes: Int
    if (!hasAccounts) {
        icon = FontAwesomeIcons.Solid.Bell
        titleRes = R.string.notification_empty_no_accounts_title
        subtitleRes = R.string.notification_empty_no_accounts_subtitle
    } else {
        when (filter ?: NotificationFilter.All) {
            NotificationFilter.All -> {
                icon = FontAwesomeIcons.Solid.Bell
                titleRes = R.string.notification_empty_all_title
                subtitleRes = R.string.notification_empty_all_subtitle
            }

            NotificationFilter.Mention -> {
                icon = FontAwesomeIcons.Solid.At
                titleRes = R.string.notification_empty_mention_title
                subtitleRes = R.string.notification_empty_mention_subtitle
            }

            NotificationFilter.Comment -> {
                icon = FontAwesomeIcons.Regular.CommentDots
                titleRes = R.string.notification_empty_comment_title
                subtitleRes = R.string.notification_empty_comment_subtitle
            }

            NotificationFilter.Like -> {
                icon = FontAwesomeIcons.Solid.Heart
                titleRes = R.string.notification_empty_like_title
                subtitleRes = R.string.notification_empty_like_subtitle
            }
        }
    }

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = 32.dp, vertical = 64.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(
            modifier =
                Modifier
                    .size(72.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            FAIcon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(30.dp),
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = stringResource(id = titleRes),
            style = MaterialTheme.typography.titleMediumEmphasized,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = stringResource(id = subtitleRes),
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (hasAccounts) {
            Spacer(modifier = Modifier.height(20.dp))
            FilledTonalButton(onClick = onRefresh) {
                Text(
                    text = stringResource(id = R.string.notification_empty_refresh),
                    style = MaterialTheme.typography.labelLargeEmphasized,
                )
            }
        }
    }
}

private val NotificationFilter.title: Int
    get() =
        when (this) {
            NotificationFilter.All -> R.string.notification_tab_all_title
            NotificationFilter.Mention -> R.string.notification_tab_mentions_title
            NotificationFilter.Comment -> R.string.notification_tab_comments_title
            NotificationFilter.Like -> R.string.notification_tab_likes_title
        }

private val NotificationFilter.icon: ImageVector
    get() =
        when (this) {
            NotificationFilter.All -> FontAwesomeIcons.Solid.Bell
            NotificationFilter.Mention -> FontAwesomeIcons.Solid.At
            NotificationFilter.Comment -> FontAwesomeIcons.Regular.CommentDots
            NotificationFilter.Like -> FontAwesomeIcons.Solid.Heart
        }

@Composable
private fun presenter() =
    run {
        val scope = rememberCoroutineScope()
        val state =
            remember {
                AllNotificationPresenter()
            }.invoke()
        object : AllNotificationPresenter.State by state {
            fun refresh() {
                scope.launch {
                    state.refreshSuspend()
                }
            }
        }
    }

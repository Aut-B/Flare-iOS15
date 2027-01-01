package dev.dimension.flare.ui.screen.manga

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridScope
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import compose.icons.FontAwesomeIcons
import compose.icons.fontawesomeicons.Brands
import compose.icons.fontawesomeicons.Solid
import compose.icons.fontawesomeicons.brands.Chrome
import compose.icons.fontawesomeicons.solid.ArrowsRotate
import compose.icons.fontawesomeicons.solid.BookOpen
import compose.icons.fontawesomeicons.solid.EllipsisVertical
import compose.icons.fontawesomeicons.solid.Images
import compose.icons.fontawesomeicons.solid.ShareNodes
import dev.dimension.flare.R
import dev.dimension.flare.common.PagingState
import dev.dimension.flare.common.onEmpty
import dev.dimension.flare.common.onError
import dev.dimension.flare.common.onLoading
import dev.dimension.flare.common.onSuccess
import dev.dimension.flare.data.model.TimelineDisplayMode
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.common.items
import dev.dimension.flare.ui.component.BackButton
import dev.dimension.flare.ui.component.ErrorContent
import dev.dimension.flare.ui.component.FAIcon
import dev.dimension.flare.ui.component.FlareDropdownMenu
import dev.dimension.flare.ui.component.FlareScaffold
import dev.dimension.flare.ui.component.FlareTopAppBar
import dev.dimension.flare.ui.component.LocalTimelineAppearance
import dev.dimension.flare.ui.component.RefreshContainer
import dev.dimension.flare.ui.component.platform.isBigScreen
import dev.dimension.flare.ui.component.status.GalleryTimelineItem
import dev.dimension.flare.ui.component.status.LazyStatusVerticalStaggeredGrid
import dev.dimension.flare.ui.component.status.ListEmptyView
import dev.dimension.flare.ui.component.status.appendStateUI
import dev.dimension.flare.ui.component.status.status
import dev.dimension.flare.ui.component.toImageVector
import dev.dimension.flare.ui.model.ClickContext
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.TranslationBarState
import dev.dimension.flare.ui.model.UiIcon
import dev.dimension.flare.ui.model.UiMangaChapter
import dev.dimension.flare.ui.model.UiMangaDetail
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.onError
import dev.dimension.flare.ui.model.onLoading
import dev.dimension.flare.ui.model.onSuccess
import dev.dimension.flare.ui.model.takeSuccess
import dev.dimension.flare.ui.presenter.invoke
import dev.dimension.flare.ui.presenter.manga.MangaDetailPresenter
import dev.dimension.flare.ui.presenter.manga.PrimaryReadTarget
import dev.dimension.flare.ui.route.DeeplinkRoute
import dev.dimension.flare.ui.route.Route
import dev.dimension.flare.ui.route.toUri
import dev.dimension.flare.ui.theme.screenHorizontalPadding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import moe.tlaster.nestedscrollview.NestedScrollViewState
import moe.tlaster.nestedscrollview.VerticalNestedScrollView
import moe.tlaster.nestedscrollview.rememberNestedScrollViewState
import moe.tlaster.precompose.molecule.producePresenter

private val MangaGridSpacing = 8.dp
private val MangaMetaPaneWidth = 360.dp
private val FloatingToolbarClearance = 96.dp
private val StandardBottomClearance = 24.dp

internal enum class AndroidMangaTab {
    Chapters,
    Comments,
    Recommendations,
}

internal fun computeAndroidMangaHeroTopBarAlpha(
    offsetPx: Float,
    fadeStartPx: Float,
    fadeEndPx: Float,
): Float {
    if (!offsetPx.isFinite() || !fadeStartPx.isFinite() || !fadeEndPx.isFinite() || fadeEndPx <= fadeStartPx) {
        return 0f
    }
    val scrolledPx = -offsetPx
    if (scrolledPx <= fadeStartPx) return 0f
    return ((scrolledPx - fadeStartPx) / (fadeEndPx - fadeStartPx)).coerceIn(0f, 1f)
}

internal fun buildAndroidMangaTabs(
    supportsComments: Boolean,
    supportsRecommendations: Boolean,
): List<AndroidMangaTab> =
    buildList {
        add(AndroidMangaTab.Chapters)
        if (supportsComments) add(AndroidMangaTab.Comments)
        if (supportsRecommendations) add(AndroidMangaTab.Recommendations)
    }

internal fun resolveActiveAndroidMangaTabIndex(
    currentPage: Int,
    tabCount: Int,
): Int {
    if (tabCount <= 1) return 0
    return currentPage.coerceIn(0, tabCount - 1)
}

internal fun resolveAndroidMangaTabAfterCapabilityChange(
    selectedTab: AndroidMangaTab,
    availableTabs: List<AndroidMangaTab>,
): Int = availableTabs.indexOf(selectedTab).takeIf { it >= 0 } ?: 0

internal fun resolveAndroidPagerActivePage(
    selectedTab: AndroidMangaTab,
    availableTabs: List<AndroidMangaTab>,
    previousTabs: List<AndroidMangaTab>,
    pagerCurrentPage: Int,
): Int {
    val targetIndex =
        resolveAndroidMangaTabAfterCapabilityChange(
            selectedTab = selectedTab,
            availableTabs = availableTabs,
        )
    return if (availableTabs != previousTabs) {
        targetIndex
    } else {
        resolveActiveAndroidMangaTabIndex(
            currentPage = pagerCurrentPage,
            tabCount = availableTabs.size,
        )
    }
}

internal fun UiMangaDetail.hasRenderableSynopsis(): Boolean {
    val text = content ?: return false
    return !text.isEmpty &&
        (text.innerText.isNotBlank() || text.imageUrls.isNotEmpty() || text.imageMedias.isNotEmpty())
}

internal fun shouldShowAndroidMangaSynopsisAndTagsCard(
    detail: UiMangaDetail,
    translationBar: TranslationBarState?,
): Boolean = detail.hasRenderableSynopsis() || detail.tagGroups.any { it.tags.isNotEmpty() } || translationBar != null

internal fun shouldShowAndroidMangaFloatingToolbar(
    isWideScreen: Boolean,
    hasLoadedDetail: Boolean,
    hasPrimaryReadTarget: Boolean,
    isHeroReadCtaVisible: Boolean,
): Boolean = !isWideScreen && hasLoadedDetail && hasPrimaryReadTarget && !isHeroReadCtaVisible

internal fun computeAndroidMangaTabBottomClearance(
    baseBottomPadding: Dp,
    isWideScreen: Boolean,
    hasPrimaryReadTarget: Boolean,
): Dp =
    baseBottomPadding +
        if (!isWideScreen && hasPrimaryReadTarget) {
            FloatingToolbarClearance
        } else {
            StandardBottomClearance
        }

internal fun shouldHideGlobalBottomBarForRoute(route: Route?): Boolean = route is Route.Manga.Detail

internal fun computePodcastBottomClearanceForRoute(
    route: Route?,
    isBigScreen: Boolean,
): Dp =
    if (shouldHideGlobalBottomBarForRoute(route) && !isBigScreen) {
        FloatingToolbarClearance
    } else {
        0.dp
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MangaDetailScreen(
    mangaKey: MicroBlogKey,
    accountType: AccountType,
    navigate: (Route) -> Unit,
    onBack: () -> Unit,
) {
    val state by producePresenter("manga_detail_$accountType-$mangaKey") {
        remember(accountType, mangaKey) {
            MangaDetailPresenter(accountType = accountType, mangaKey = mangaKey)
        }.invoke()
    }
    MangaDetailContent(
        state = state,
        navigate = navigate,
        onBack = onBack,
        onRetry = state::refresh,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MangaCommentsScreen(
    mangaKey: MicroBlogKey,
    accountType: AccountType,
    onBack: () -> Unit,
) {
    val state by producePresenter("manga_comments_$accountType-$mangaKey") {
        remember(accountType, mangaKey) {
            MangaDetailPresenter(accountType = accountType, mangaKey = mangaKey)
        }.invoke()
    }
    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior()
    MangaCardTimeline {
        FlareScaffold(
            topBar = {
                FlareTopAppBar(
                    title = { Text(stringResource(R.string.manga_detail_tab_comments)) },
                    navigationIcon = { BackButton(onBack = onBack) },
                    scrollBehavior = scrollBehavior,
                )
            },
            modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        ) { contentPadding ->
            LazyStatusVerticalStaggeredGrid(
                columns = StaggeredGridCells.Fixed(1),
                modifier = Modifier.fillMaxSize(),
                contentPadding = contentPadding,
                forceCardMode = true,
                cardGridPadding = screenHorizontalPadding,
            ) {
                status(state.comments)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MangaDetailContent(
    state: MangaDetailPresenter.State,
    navigate: (Route) -> Unit,
    onBack: () -> Unit,
    onRetry: () -> Unit = state::refresh,
) {
    val isWideScreen = isBigScreen()
    val nestedScrollState = rememberNestedScrollViewState()
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val uriHandler = LocalUriHandler.current
    var lockedPromptChapter by remember { mutableStateOf<UiMangaChapter?>(null) }
    val availableTabs =
        remember(state.supportsComments, state.supportsRecommendations) {
            buildAndroidMangaTabs(
                supportsComments = state.supportsComments,
                supportsRecommendations = state.supportsRecommendations,
            )
        }
    var selectedTab by rememberSaveable { mutableStateOf(AndroidMangaTab.Chapters) }
    LaunchedEffect(availableTabs) {
        if (selectedTab !in availableTabs) {
            selectedTab = AndroidMangaTab.Chapters
        }
    }

    val loadedDetail = state.detail.takeSuccess()
    val hasLoadedDetail = loadedDetail != null
    val shareUrl = loadedDetail?.url?.trim()?.takeIf { it.isNotEmpty() }
    val readProgress =
        remember(state.chapters) {
            resolveMangaReadProgressSummary(state.chapters)
        }

    var topBarBottomPx by remember { mutableFloatStateOf(0f) }
    val heroCtaKey = loadedDetail?.mangaKey
    val hasReadTarget = state.primaryReadTarget != null
    var heroCtaBottomPx by remember(heroCtaKey, hasReadTarget) {
        mutableStateOf<Float?>(null)
    }
    val isHeroReadCtaVisible by remember(heroCtaKey, hasReadTarget) {
        derivedStateOf {
            val ctaBottom = heroCtaBottomPx
            ctaBottom == null || ctaBottom > topBarBottomPx
        }
    }
    val showsFloatingToolbar =
        shouldShowAndroidMangaFloatingToolbar(
            isWideScreen = isWideScreen,
            hasLoadedDetail = hasLoadedDetail,
            hasPrimaryReadTarget = state.primaryReadTarget != null,
            isHeroReadCtaVisible = isHeroReadCtaVisible,
        )

    MangaCardTimeline {
        MangaDetailCoverTheme(cover = loadedDetail?.cover) {
            Box(modifier = Modifier.fillMaxSize()) {
                FlareScaffold(
                    topBar = {
                        val density = LocalDensity.current
                        val scrimFadeStartPx = with(density) { 120.dp.toPx() }
                        val scrimFadeEndPx = with(density) { 240.dp.toPx() }
                        val titleFadeStartPx = with(density) { 220.dp.toPx() }
                        val titleFadeEndPx = with(density) { 320.dp.toPx() }
                        val scrimAlpha by remember(isWideScreen, hasLoadedDetail, scrimFadeStartPx, scrimFadeEndPx) {
                            derivedStateOf {
                                if (isWideScreen || !hasLoadedDetail) {
                                    1f
                                } else {
                                    computeAndroidMangaHeroTopBarAlpha(
                                        offsetPx = nestedScrollState.offset,
                                        fadeStartPx = scrimFadeStartPx,
                                        fadeEndPx = scrimFadeEndPx,
                                    )
                                }
                            }
                        }
                        val titleAlpha by remember(isWideScreen, hasLoadedDetail, titleFadeStartPx, titleFadeEndPx) {
                            derivedStateOf {
                                if (isWideScreen || !hasLoadedDetail) {
                                    1f
                                } else {
                                    computeAndroidMangaHeroTopBarAlpha(
                                        offsetPx = nestedScrollState.offset,
                                        fadeStartPx = titleFadeStartPx,
                                        fadeEndPx = titleFadeEndPx,
                                    )
                                }
                            }
                        }
                        var moreMenuExpanded by remember { mutableStateOf(false) }

                        Box(
                            modifier =
                                Modifier.onGloballyPositioned { coordinates ->
                                    topBarBottomPx = coordinates.boundsInWindow().bottom
                                },
                        ) {
                            Column(
                                modifier =
                                    Modifier.graphicsLayer {
                                        alpha = scrimAlpha
                                    },
                            ) {
                                Spacer(
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .windowInsetsTopHeight(WindowInsets.statusBars)
                                            .background(MaterialTheme.colorScheme.background),
                                )
                                Spacer(
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .height(64.dp)
                                            .background(MaterialTheme.colorScheme.background),
                                )
                            }
                            FlareTopAppBar(
                                title = {
                                    Text(
                                        text = loadedDetail?.title.orEmpty(),
                                        style = MaterialTheme.typography.titleLargeEmphasized,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier =
                                            Modifier.graphicsLayer {
                                                alpha = titleAlpha
                                            },
                                    )
                                },
                                navigationIcon = {
                                    BackButton(onBack = onBack)
                                },
                                actions = {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        modifier = Modifier.padding(end = 8.dp),
                                    ) {
                                        val actionContainerColor =
                                            MaterialTheme.colorScheme.surfaceContainerHighest.copy(
                                                alpha = if (isWideScreen) 1f else 0.78f + (0.22f * scrimAlpha),
                                            )
                                        FilledTonalIconButton(
                                            enabled = loadedDetail != null && shareUrl != null,
                                            onClick = {
                                                if (loadedDetail != null && shareUrl != null) {
                                                    navigate(
                                                        Route.Status.ShareSheet(
                                                            statusKey = loadedDetail.mangaKey,
                                                            accountType = loadedDetail.accountType,
                                                            shareUrl = shareUrl,
                                                        ),
                                                    )
                                                }
                                            },
                                            shapes = IconButtonDefaults.shapes(),
                                            colors =
                                                IconButtonDefaults.filledTonalIconButtonColors(
                                                    containerColor = actionContainerColor,
                                                ),
                                        ) {
                                            FAIcon(
                                                imageVector = FontAwesomeIcons.Solid.ShareNodes,
                                                contentDescription =
                                                    stringResource(R.string.gallery_detail_share_content_description),
                                            )
                                        }

                                        Box {
                                            FilledTonalIconButton(
                                                onClick = { moreMenuExpanded = true },
                                                shapes = IconButtonDefaults.shapes(),
                                                colors =
                                                    IconButtonDefaults.filledTonalIconButtonColors(
                                                        containerColor = actionContainerColor,
                                                    ),
                                                modifier = Modifier.testTag("manga_more_menu"),
                                            ) {
                                                FAIcon(
                                                    imageVector = FontAwesomeIcons.Solid.EllipsisVertical,
                                                    contentDescription = stringResource(R.string.more),
                                                )
                                            }
                                            FlareDropdownMenu(
                                                expanded = moreMenuExpanded,
                                                onDismissRequest = { moreMenuExpanded = false },
                                            ) {
                                                if (shareUrl != null) {
                                                    DropdownMenuItem(
                                                        text = {
                                                            Text(stringResource(R.string.manga_open_in_browser))
                                                        },
                                                        leadingIcon = {
                                                            FAIcon(
                                                                imageVector = FontAwesomeIcons.Brands.Chrome,
                                                                contentDescription = null,
                                                                modifier = Modifier.size(16.dp),
                                                            )
                                                        },
                                                        onClick = {
                                                            moreMenuExpanded = false
                                                            uriHandler.openUri(
                                                                DeeplinkRoute.OpenLinkDirectly(shareUrl).toUri(),
                                                            )
                                                        },
                                                    )
                                                }
                                                DropdownMenuItem(
                                                    text = {
                                                        Text(stringResource(R.string.manga_detail_refresh))
                                                    },
                                                    leadingIcon = {
                                                        FAIcon(
                                                            imageVector = FontAwesomeIcons.Solid.ArrowsRotate,
                                                            contentDescription = null,
                                                            modifier = Modifier.size(16.dp),
                                                        )
                                                    },
                                                    onClick = {
                                                        moreMenuExpanded = false
                                                        state.refresh()
                                                    },
                                                )
                                            }
                                        }
                                    }
                                },
                                colors =
                                    TopAppBarDefaults.topAppBarColors(
                                        containerColor = Color.Transparent,
                                        scrolledContainerColor = Color.Transparent,
                                        actionIconContentColor = MaterialTheme.colorScheme.onSurface,
                                    ),
                                scrollBehavior = scrollBehavior,
                            )
                        }
                    },
                    contentWindowInsets =
                        if (isWideScreen) {
                            ScaffoldDefaults.contentWindowInsets
                        } else {
                            ScaffoldDefaults.contentWindowInsets.exclude(WindowInsets.statusBars)
                        },
                    containerColor = MaterialTheme.colorScheme.background,
                    modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
                ) { contentPadding ->
                    state.detail
                        .onSuccess { detail ->
                            RefreshContainer(
                                isRefreshing = state.isRefreshing,
                                onRefresh = state::refresh,
                                indicatorPadding = contentPadding,
                                modifier = Modifier.fillMaxSize(),
                                content = {
                                    if (isWideScreen) {
                                        WideAndroidMangaDetailContent(
                                            detail = detail,
                                            state = state,
                                            readProgress = readProgress,
                                            availableTabs = availableTabs,
                                            selectedTab = selectedTab,
                                            onSelectTab = { selectedTab = it },
                                            contentPadding = contentPadding,
                                            navigate = navigate,
                                            onLockedChapterClick = { lockedPromptChapter = it },
                                        )
                                    } else {
                                        CompactAndroidMangaDetailContent(
                                            detail = detail,
                                            state = state,
                                            readProgress = readProgress,
                                            availableTabs = availableTabs,
                                            selectedTab = selectedTab,
                                            onSelectTab = { selectedTab = it },
                                            nestedScrollState = nestedScrollState,
                                            contentPadding = contentPadding,
                                            navigate = navigate,
                                            onLockedChapterClick = { lockedPromptChapter = it },
                                            onPrimaryReadCtaBoundsBottom = { bottom ->
                                                heroCtaBottomPx = bottom
                                            },
                                        )
                                    }
                                },
                            )
                            lockedPromptChapter?.let { lockedChapter ->
                                val openUrl = lockedChapter.openUrl(detail.url)
                                AlertDialog(
                                    onDismissRequest = { lockedPromptChapter = null },
                                    title = { Text(stringResource(R.string.manga_locked_chapter_title)) },
                                    text = {
                                        Text(stringResource(R.string.manga_locked_chapter_message, lockedChapter.title))
                                    },
                                    confirmButton = {
                                        if (openUrl != null) {
                                            TextButton(
                                                onClick = {
                                                    lockedPromptChapter = null
                                                    uriHandler.openUri(DeeplinkRoute.OpenLinkDirectly(openUrl).toUri())
                                                },
                                                modifier = Modifier.testTag("manga_locked_chapter_confirm"),
                                            ) {
                                                Text(stringResource(R.string.manga_open_in_browser))
                                            }
                                        }
                                    },
                                    dismissButton = {
                                        TextButton(onClick = { lockedPromptChapter = null }) {
                                            Text(stringResource(android.R.string.cancel))
                                        }
                                    },
                                )
                            }
                        }.onLoading {
                            MangaExpressiveLoadingView(
                                contentPadding = contentPadding,
                                isWideScreen = isWideScreen,
                            )
                        }.onError { error ->
                            ErrorContent(
                                error = error,
                                onRetry = onRetry,
                                modifier =
                                    Modifier
                                        .fillMaxSize()
                                        .padding(contentPadding),
                            )
                        }
                }

                AnimatedVisibility(
                    visible = showsFloatingToolbar,
                    enter =
                        slideInVertically(
                            animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
                        ) { it } + fadeIn(animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec()),
                    exit =
                        slideOutVertically(
                            animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
                        ) { it } + fadeOut(animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec()),
                    modifier =
                        Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(bottom = 16.dp),
                ) {
                    val detail = loadedDetail
                    val target = state.primaryReadTarget
                    if (detail != null && target != null) {
                        MangaExpressiveFloatingToolbar(
                            detail = detail,
                            target = target,
                            shareUrl = shareUrl,
                            navigate = navigate,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MangaExpressiveFloatingToolbar(
    detail: UiMangaDetail,
    target: PrimaryReadTarget,
    shareUrl: String?,
    navigate: (Route) -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    val showBookmark = detail.bookmarkAction != ClickEvent.Noop || detail.isBookmarked

    HorizontalFloatingToolbar(
        expanded = true,
        colors = FloatingToolbarDefaults.vibrantFloatingToolbarColors(),
        modifier = Modifier.testTag("manga_floating_toolbar"),
    ) {
        Button(
            onClick = {
                navigate(
                    Route.Manga.Reader(
                        mangaKey = detail.mangaKey,
                        chapterId = target.chapterId,
                        initialPage = target.initialPage,
                        accountType = detail.accountType,
                    ),
                )
            },
            shapes = ButtonDefaults.shapes(),
            colors =
                ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    contentColor = MaterialTheme.colorScheme.primary,
                ),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
            modifier = Modifier.testTag("manga_floating_read_cta"),
        ) {
            FAIcon(
                imageVector = FontAwesomeIcons.Solid.BookOpen,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text =
                    stringResource(
                        if (target.isContinue) {
                            R.string.manga_detail_continue
                        } else {
                            R.string.manga_detail_read
                        },
                    ),
                style = MaterialTheme.typography.labelLargeEmphasized,
                maxLines = 1,
            )
        }

        if (showBookmark) {
            IconButton(
                onClick = {
                    detail.onBookmark.invoke(ClickContext(uriHandler::openUri))
                },
                enabled = detail.bookmarkAction != ClickEvent.Noop,
                shapes = IconButtonDefaults.shapes(),
                modifier = Modifier.testTag("manga_floating_bookmark"),
            ) {
                FAIcon(
                    imageVector =
                        if (detail.isBookmarked) {
                            UiIcon.Unlike.toImageVector()
                        } else {
                            UiIcon.Like.toImageVector()
                        },
                    contentDescription =
                        stringResource(
                            if (detail.isBookmarked) {
                                R.string.channel_item_unfavourite
                            } else {
                                R.string.channel_item_favourite
                            },
                        ),
                )
            }
        }

        if (shareUrl != null) {
            IconButton(
                onClick = {
                    navigate(
                        Route.Status.ShareSheet(
                            statusKey = detail.mangaKey,
                            accountType = detail.accountType,
                            shareUrl = shareUrl,
                        ),
                    )
                },
                shapes = IconButtonDefaults.shapes(),
                modifier = Modifier.testTag("manga_floating_share"),
            ) {
                FAIcon(
                    imageVector = FontAwesomeIcons.Solid.ShareNodes,
                    contentDescription = stringResource(R.string.gallery_detail_share_content_description),
                )
            }

            IconButton(
                onClick = {
                    uriHandler.openUri(DeeplinkRoute.OpenLinkDirectly(shareUrl).toUri())
                },
                shapes = IconButtonDefaults.shapes(),
                modifier = Modifier.testTag("manga_floating_open_browser"),
            ) {
                FAIcon(
                    imageVector = FontAwesomeIcons.Brands.Chrome,
                    contentDescription = stringResource(R.string.manga_open_in_browser),
                )
            }
        }
    }
}

@Composable
private fun MangaCardTimeline(content: @Composable () -> Unit) {
    val appearance = LocalTimelineAppearance.current
    CompositionLocalProvider(
        LocalTimelineAppearance provides appearance.copy(timelineDisplayMode = TimelineDisplayMode.Card),
    ) {
        content()
    }
}

@Composable
private fun WideAndroidMangaDetailContent(
    detail: UiMangaDetail,
    state: MangaDetailPresenter.State,
    readProgress: MangaReadProgressSummary,
    availableTabs: List<AndroidMangaTab>,
    selectedTab: AndroidMangaTab,
    onSelectTab: (AndroidMangaTab) -> Unit,
    contentPadding: PaddingValues,
    navigate: (Route) -> Unit,
    onLockedChapterClick: (UiMangaChapter) -> Unit,
) {
    val bottomPadding = contentPadding.calculateBottomPadding()
    val tabBottomClearance =
        computeAndroidMangaTabBottomClearance(
            baseBottomPadding = bottomPadding,
            isWideScreen = true,
            hasPrimaryReadTarget = state.primaryReadTarget != null,
        )
    Row(
        modifier =
            Modifier
                .fillMaxSize()
                .padding(top = contentPadding.calculateTopPadding()),
    ) {
        Surface(
            modifier =
                Modifier
                    .width(MangaMetaPaneWidth)
                    .fillMaxHeight(),
            color = MaterialTheme.colorScheme.background,
        ) {
            LazyColumn(
                contentPadding = PaddingValues(bottom = bottomPadding + 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                item(key = "hero") {
                    MangaExpressiveHeroHeader(
                        detail = detail,
                        primaryReadTarget = state.primaryReadTarget,
                        readProgress = readProgress,
                        topContentPadding = 16.dp,
                        isWideInspector = true,
                        navigate = navigate,
                    )
                }
                if (
                    shouldShowAndroidMangaSynopsisAndTagsCard(
                        detail = detail,
                        translationBar = state.translation?.translationBar,
                    )
                ) {
                    item(key = "synopsis_tags") {
                        Box(modifier = Modifier.padding(horizontal = screenHorizontalPadding)) {
                            MangaExpressiveSynopsisAndTagsCard(
                                detail = detail,
                                translation = state.translation,
                            )
                        }
                    }
                }
            }
        }

        VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

        MangaAndroidTabsPager(
            detail = detail,
            state = state,
            availableTabs = availableTabs,
            selectedTab = selectedTab,
            onSelectTab = onSelectTab,
            bottomContentPadding = tabBottomClearance,
            isWideScreen = true,
            navigate = navigate,
            onLockedChapterClick = onLockedChapterClick,
            modifier =
                Modifier
                    .weight(1f)
                    .fillMaxHeight(),
        )
    }
}

@Composable
private fun CompactAndroidMangaDetailContent(
    detail: UiMangaDetail,
    state: MangaDetailPresenter.State,
    readProgress: MangaReadProgressSummary,
    availableTabs: List<AndroidMangaTab>,
    selectedTab: AndroidMangaTab,
    onSelectTab: (AndroidMangaTab) -> Unit,
    nestedScrollState: NestedScrollViewState,
    contentPadding: PaddingValues,
    navigate: (Route) -> Unit,
    onLockedChapterClick: (UiMangaChapter) -> Unit,
    onPrimaryReadCtaBoundsBottom: (Float) -> Unit,
) {
    val hasSynopsisOrTags =
        shouldShowAndroidMangaSynopsisAndTagsCard(
            detail = detail,
            translationBar = state.translation?.translationBar,
        )
    val tabBottomClearance =
        computeAndroidMangaTabBottomClearance(
            baseBottomPadding = contentPadding.calculateBottomPadding(),
            isWideScreen = false,
            hasPrimaryReadTarget = state.primaryReadTarget != null,
        )
    VerticalNestedScrollView(
        state = nestedScrollState,
        contentTopPadding = contentPadding.calculateTopPadding(),
        header = {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.background),
            ) {
                MangaExpressiveHeroHeader(
                    detail = detail,
                    primaryReadTarget = state.primaryReadTarget,
                    readProgress = readProgress,
                    topContentPadding = contentPadding.calculateTopPadding() + 8.dp,
                    isWideInspector = false,
                    navigate = navigate,
                    onPrimaryReadCtaBoundsBottom = onPrimaryReadCtaBoundsBottom,
                )
                if (hasSynopsisOrTags) {
                    Box(
                        modifier =
                            Modifier.padding(
                                start = screenHorizontalPadding,
                                end = screenHorizontalPadding,
                                bottom = 8.dp,
                            ),
                    ) {
                        MangaExpressiveSynopsisAndTagsCard(
                            detail = detail,
                            translation = state.translation,
                        )
                    }
                }
            }
        },
        content = {
            MangaAndroidTabsPager(
                detail = detail,
                state = state,
                availableTabs = availableTabs,
                selectedTab = selectedTab,
                onSelectTab = onSelectTab,
                bottomContentPadding = tabBottomClearance,
                isWideScreen = false,
                navigate = navigate,
                onLockedChapterClick = onLockedChapterClick,
                modifier = Modifier.fillMaxSize(),
            )
        },
    )
}

@Composable
private fun MangaAndroidTabsPager(
    detail: UiMangaDetail,
    state: MangaDetailPresenter.State,
    availableTabs: List<AndroidMangaTab>,
    selectedTab: AndroidMangaTab,
    onSelectTab: (AndroidMangaTab) -> Unit,
    bottomContentPadding: Dp,
    isWideScreen: Boolean,
    navigate: (Route) -> Unit,
    onLockedChapterClick: (UiMangaChapter) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (availableTabs.size == 1) {
        MangaExpressiveChaptersTab(
            detail = detail,
            state = state,
            bottomContentPadding = bottomContentPadding,
            isWideScreen = isWideScreen,
            navigate = navigate,
            onLockedChapterClick = onLockedChapterClick,
            modifier = modifier,
        )
        return
    }

    var previousTabs by remember { mutableStateOf(availableTabs) }
    val currentSelectedTab by rememberUpdatedState(selectedTab)
    val currentAvailableTabs by rememberUpdatedState(availableTabs)
    val currentOnSelectTab by rememberUpdatedState(onSelectTab)

    val targetIndex =
        resolveAndroidMangaTabAfterCapabilityChange(
            selectedTab = selectedTab,
            availableTabs = availableTabs,
        )
    val pagerState = rememberPagerState(initialPage = targetIndex, pageCount = { availableTabs.size })
    val activePage =
        resolveAndroidPagerActivePage(
            selectedTab = selectedTab,
            availableTabs = availableTabs,
            previousTabs = previousTabs,
            pagerCurrentPage = pagerState.currentPage,
        )
    LaunchedEffect(pagerState, availableTabs) {
        if (availableTabs != previousTabs) {
            val resolvedIndex =
                resolveAndroidMangaTabAfterCapabilityChange(
                    selectedTab = currentSelectedTab,
                    availableTabs = availableTabs,
                )
            val resolvedTab = availableTabs.getOrElse(resolvedIndex) { AndroidMangaTab.Chapters }
            if (currentSelectedTab != resolvedTab) {
                currentOnSelectTab(resolvedTab)
            }
            try {
                if (
                    pagerState.currentPage != resolvedIndex ||
                    pagerState.settledPage != resolvedIndex ||
                    pagerState.currentPageOffsetFraction != 0f
                ) {
                    pagerState.scrollToPage(resolvedIndex)
                }
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
            }
            previousTabs = availableTabs
        }
    }
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage to pagerState.isScrollInProgress }
            .collect { (settledPage, isScrolling) ->
                val tabs = currentAvailableTabs
                if (!isScrolling && tabs == previousTabs) {
                    val settledTab = tabs.getOrElse(settledPage) { AndroidMangaTab.Chapters }
                    if (currentSelectedTab != settledTab) {
                        currentOnSelectTab(settledTab)
                    }
                }
            }
    }
    val scope = rememberCoroutineScope()

    Column(modifier = modifier) {
        MangaExpressiveConnectedTabRow(
            availableTabs = availableTabs,
            activePage = activePage,
            onSelectTab = { index, tab ->
                onSelectTab(tab)
                scope.launch { pagerState.animateScrollToPage(index) }
            },
        )

        HorizontalPager(
            state = pagerState,
            key = { page -> availableTabs[page] },
            modifier = Modifier.weight(1f),
        ) { page ->
            when (availableTabs.getOrElse(page) { AndroidMangaTab.Chapters }) {
                AndroidMangaTab.Chapters -> {
                    MangaExpressiveChaptersTab(
                        detail = detail,
                        state = state,
                        bottomContentPadding = bottomContentPadding,
                        isWideScreen = isWideScreen,
                        navigate = navigate,
                        onLockedChapterClick = onLockedChapterClick,
                        modifier = Modifier.fillMaxSize(),
                    )
                }

                AndroidMangaTab.Comments -> {
                    LazyStatusVerticalStaggeredGrid(
                        columns = StaggeredGridCells.Fixed(1),
                        contentPadding =
                            PaddingValues(
                                top = 8.dp,
                                bottom = bottomContentPadding,
                            ),
                        modifier = Modifier.fillMaxSize(),
                        forceCardMode = true,
                        cardGridPadding = screenHorizontalPadding,
                    ) {
                        status(state.comments)
                    }
                }

                AndroidMangaTab.Recommendations -> {
                    LazyVerticalStaggeredGrid(
                        columns = StaggeredGridCells.Adaptive(140.dp),
                        contentPadding =
                            PaddingValues(
                                start = screenHorizontalPadding,
                                top = 8.dp,
                                end = screenHorizontalPadding,
                                bottom = bottomContentPadding,
                            ),
                        horizontalArrangement = Arrangement.spacedBy(MangaGridSpacing),
                        verticalItemSpacing = MangaGridSpacing,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        state.recommendations.onEmpty {
                            item(span = StaggeredGridItemSpan.FullLine) {
                                ListEmptyView(
                                    modifier =
                                        Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 32.dp),
                                    text = stringResource(R.string.manga_detail_empty_recommendations),
                                    icon = FontAwesomeIcons.Solid.Images,
                                )
                            }
                        }
                        mangaAndroidRecommendationItems(state.recommendations)
                    }
                }
            }
        }
    }
}

private fun LazyStaggeredGridScope.mangaAndroidRecommendationItems(recommendations: PagingState<UiTimelineV2>) {
    with(recommendations) {
        onSuccess {
            items(
                count = itemCount,
                key = itemKey { it.itemKey ?: it.hashCode() },
                contentType = itemContentType { it.itemType },
            ) { index ->
                GalleryTimelineItem(
                    item = get(index),
                    placeholderVariant = index,
                )
            }
            appendStateUI(this)
        }
        onLoading {
            items(6) { index ->
                GalleryTimelineItem(
                    item = null,
                    placeholderVariant = index,
                )
            }
        }
        onError { error ->
            item(span = StaggeredGridItemSpan.FullLine) {
                ErrorContent(
                    error = error,
                    onRetry = onRetry,
                )
            }
        }
    }
}

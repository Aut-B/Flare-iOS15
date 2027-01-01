package dev.dimension.flare.ui.screen.manga

import androidx.compose.foundation.ContextMenuArea
import androidx.compose.foundation.ContextMenuItem
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridScope
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import compose.icons.FontAwesomeIcons
import compose.icons.fontawesomeicons.Brands
import compose.icons.fontawesomeicons.Solid
import compose.icons.fontawesomeicons.brands.Chrome
import compose.icons.fontawesomeicons.solid.ArrowDownWideShort
import compose.icons.fontawesomeicons.solid.ArrowUpWideShort
import compose.icons.fontawesomeicons.solid.ArrowsRotate
import compose.icons.fontawesomeicons.solid.BookOpen
import compose.icons.fontawesomeicons.solid.Check
import compose.icons.fontawesomeicons.solid.ChevronDown
import compose.icons.fontawesomeicons.solid.ChevronUp
import compose.icons.fontawesomeicons.solid.EllipsisVertical
import compose.icons.fontawesomeicons.solid.Lock
import compose.icons.fontawesomeicons.solid.ShareNodes
import dev.dimension.flare.LocalWindowPadding
import dev.dimension.flare.Res
import dev.dimension.flare.cancel
import dev.dimension.flare.collapsed
import dev.dimension.flare.common.PagingState
import dev.dimension.flare.common.isRefreshing
import dev.dimension.flare.common.onEmpty
import dev.dimension.flare.common.onError
import dev.dimension.flare.common.onLoading
import dev.dimension.flare.common.onSuccess
import dev.dimension.flare.data.model.TimelineDisplayMode
import dev.dimension.flare.expanded
import dev.dimension.flare.manga_detail_chapters_title
import dev.dimension.flare.manga_detail_continue_chapter
import dev.dimension.flare.manga_detail_empty_chapters
import dev.dimension.flare.manga_detail_empty_recommendations
import dev.dimension.flare.manga_detail_mark_read
import dev.dimension.flare.manga_detail_mark_unread
import dev.dimension.flare.manga_detail_page_progress
import dev.dimension.flare.manga_detail_read
import dev.dimension.flare.manga_detail_sort_ascending
import dev.dimension.flare.manga_detail_sort_descending
import dev.dimension.flare.manga_detail_start_chapter
import dev.dimension.flare.manga_detail_tab_comments
import dev.dimension.flare.manga_detail_tab_recommendations
import dev.dimension.flare.manga_locked_chapter_message
import dev.dimension.flare.manga_locked_chapter_title
import dev.dimension.flare.manga_open_in_browser
import dev.dimension.flare.manga_status_cancelled
import dev.dimension.flare.manga_status_completed
import dev.dimension.flare.manga_status_hiatus
import dev.dimension.flare.manga_status_ongoing
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.more
import dev.dimension.flare.refresh
import dev.dimension.flare.rss_detail_open_in_browser
import dev.dimension.flare.status_share
import dev.dimension.flare.ui.component.AvatarComponent
import dev.dimension.flare.ui.component.DateTimeText
import dev.dimension.flare.ui.component.ErrorContent
import dev.dimension.flare.ui.component.FAIcon
import dev.dimension.flare.ui.component.FlareScrollBar
import dev.dimension.flare.ui.component.LocalTimelineAppearance
import dev.dimension.flare.ui.component.NetworkImage
import dev.dimension.flare.ui.component.RichText
import dev.dimension.flare.ui.component.TranslationBar
import dev.dimension.flare.ui.component.listCard
import dev.dimension.flare.ui.component.manga.MangaActionsMenu
import dev.dimension.flare.ui.component.manga.MangaTagGroupsSection
import dev.dimension.flare.ui.component.placeholder
import dev.dimension.flare.ui.component.resolveText
import dev.dimension.flare.ui.component.status.GalleryTimelineItem
import dev.dimension.flare.ui.component.status.LazyStatusVerticalStaggeredGrid
import dev.dimension.flare.ui.component.status.StatusActionButton
import dev.dimension.flare.ui.component.status.appendStateUI
import dev.dimension.flare.ui.component.status.status
import dev.dimension.flare.ui.component.toImageVector
import dev.dimension.flare.ui.model.ClickContext
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.UiIcon
import dev.dimension.flare.ui.model.UiMangaChapter
import dev.dimension.flare.ui.model.UiMangaDetail
import dev.dimension.flare.ui.model.UiMangaStatus
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.onError
import dev.dimension.flare.ui.model.onLoading
import dev.dimension.flare.ui.model.onSuccess
import dev.dimension.flare.ui.presenter.invoke
import dev.dimension.flare.ui.presenter.manga.MangaDetailPresenter
import dev.dimension.flare.ui.presenter.manga.MangaTranslatePresenter
import dev.dimension.flare.ui.presenter.manga.PrimaryReadTarget
import dev.dimension.flare.ui.presenter.manga.UiMangaChapterItem
import dev.dimension.flare.ui.render.UiRichText
import dev.dimension.flare.ui.render.uiRichTextOf
import dev.dimension.flare.ui.route.DeeplinkRoute
import dev.dimension.flare.ui.route.Route
import dev.dimension.flare.ui.route.toUri
import dev.dimension.flare.ui.theme.screenHorizontalPadding
import io.github.composefluent.FluentTheme
import io.github.composefluent.component.AccentButton
import io.github.composefluent.component.Button
import io.github.composefluent.component.FluentDialog
import io.github.composefluent.component.LiteFilter
import io.github.composefluent.component.MenuFlyoutContainer
import io.github.composefluent.component.MenuFlyoutItem
import io.github.composefluent.component.PillButton
import io.github.composefluent.component.ProgressBar
import io.github.composefluent.component.SubtleButton
import io.github.composefluent.component.Text
import io.github.composefluent.surface.Card
import moe.tlaster.precompose.molecule.producePresenter
import org.jetbrains.compose.resources.stringResource

private val MangaGridSpacing = 8.dp
private val MangaMetaPaneWidth = 380.dp

private enum class DesktopMangaTab {
    Chapters,
    Comments,
    Recommendations,
}

internal fun UiMangaDetail.hasRenderableSynopsis(): Boolean {
    val text = content ?: return false
    return !text.isEmpty &&
        (text.innerText.isNotBlank() || text.imageUrls.isNotEmpty() || text.imageMedias.isNotEmpty())
}

@Composable
internal fun MangaDetailScreen(
    mangaKey: MicroBlogKey,
    accountType: AccountType,
    navigate: (Route) -> Unit,
) {
    val state by producePresenter("desktop_manga_detail_$accountType-$mangaKey") {
        remember(accountType, mangaKey) {
            MangaDetailPresenter(accountType = accountType, mangaKey = mangaKey)
        }.invoke()
    }
    MangaDetailContent(
        state = state,
        navigate = navigate,
        onRetry = state::refresh,
    )
}

@Composable
internal fun MangaCommentsScreen(
    mangaKey: MicroBlogKey,
    accountType: AccountType,
) {
    val state by producePresenter("desktop_manga_comments_$accountType-$mangaKey") {
        remember(accountType, mangaKey) {
            MangaDetailPresenter(accountType = accountType, mangaKey = mangaKey)
        }.invoke()
    }
    val listState = rememberLazyStaggeredGridState()
    MangaCardTimeline {
        Box(Modifier.fillMaxSize()) {
            FlareScrollBar(listState) {
                LazyStatusVerticalStaggeredGrid(
                    columns = StaggeredGridCells.Fixed(1),
                    contentPadding = LocalWindowPadding.current,
                    state = listState,
                    forceCardMode = true,
                    cardGridPadding = screenHorizontalPadding,
                    modifier = Modifier.fillMaxSize(),
                ) {
                    status(state.comments)
                }
            }
            if (state.comments.isRefreshing) {
                ProgressBar(
                    modifier =
                        Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
internal fun MangaDetailContent(
    state: MangaDetailPresenter.State,
    navigate: (Route) -> Unit,
    onRetry: () -> Unit = state::refresh,
) {
    val uriHandler = LocalUriHandler.current
    var lockedPromptChapter by remember { mutableStateOf<UiMangaChapter?>(null) }
    val availableTabs =
        remember(state.supportsComments, state.supportsRecommendations) {
            buildList {
                add(DesktopMangaTab.Chapters)
                if (state.supportsComments) add(DesktopMangaTab.Comments)
                if (state.supportsRecommendations) add(DesktopMangaTab.Recommendations)
            }
        }
    var selectedTab by remember { mutableStateOf(DesktopMangaTab.Chapters) }
    val activeTab = selectedTab.takeIf { it in availableTabs } ?: DesktopMangaTab.Chapters
    LaunchedEffect(availableTabs) {
        if (selectedTab !in availableTabs) {
            selectedTab = DesktopMangaTab.Chapters
        }
    }

    MangaCardTimeline {
        state.detail
            .onSuccess { detail ->
                BoxWithConstraints(Modifier.fillMaxSize()) {
                    if (maxWidth < 720.dp) {
                        CompactMangaDetailContent(
                            detail = detail,
                            state = state,
                            availableTabs = availableTabs,
                            activeTab = activeTab,
                            onSelectTab = { selectedTab = it },
                            viewportWidth = maxWidth,
                            navigate = navigate,
                            onLockedChapterClick = { lockedPromptChapter = it },
                        )
                    } else {
                        WideMangaDetailContent(
                            detail = detail,
                            state = state,
                            availableTabs = availableTabs,
                            activeTab = activeTab,
                            onSelectTab = { selectedTab = it },
                            navigate = navigate,
                            onLockedChapterClick = { lockedPromptChapter = it },
                        )
                    }
                }
                lockedPromptChapter?.let { lockedChapter ->
                    val openUrl = lockedChapter.openUrl(detail.url)
                    FluentDialog(visible = true) {
                        CompositionLocalProvider(LocalUriHandler provides uriHandler) {
                            Column(
                                modifier =
                                    Modifier
                                        .widthIn(min = 320.dp, max = 440.dp)
                                        .padding(24.dp),
                                verticalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                Text(
                                    text = stringResource(Res.string.manga_locked_chapter_title),
                                    style = FluentTheme.typography.subtitle,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    text = stringResource(Res.string.manga_locked_chapter_message, lockedChapter.title),
                                    style = FluentTheme.typography.body,
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                                ) {
                                    Button(
                                        onClick = { lockedPromptChapter = null },
                                    ) {
                                        Text(stringResource(Res.string.cancel))
                                    }
                                    if (openUrl != null) {
                                        AccentButton(
                                            onClick = {
                                                lockedPromptChapter = null
                                                uriHandler.openUri(DeeplinkRoute.OpenLinkDirectly(openUrl).toUri())
                                            },
                                            modifier = Modifier.testTag("manga_locked_chapter_confirm"),
                                        ) {
                                            Text(stringResource(Res.string.manga_open_in_browser))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }.onLoading {
                MangaDetailLoading()
            }.onError { error ->
                ErrorContent(
                    error = error,
                    onRetry = onRetry,
                    modifier = Modifier.fillMaxSize(),
                )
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
private fun MangaDetailTabFilter(
    availableTabs: List<DesktopMangaTab>,
    activeTab: DesktopMangaTab,
    onSelectTab: (DesktopMangaTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    LiteFilter(modifier = modifier) {
        availableTabs.forEach { tab ->
            PillButton(
                selected = activeTab == tab,
                onSelectedChanged = { if (it) onSelectTab(tab) },
            ) {
                Text(
                    when (tab) {
                        DesktopMangaTab.Chapters -> stringResource(Res.string.manga_detail_chapters_title)
                        DesktopMangaTab.Comments -> stringResource(Res.string.manga_detail_tab_comments)
                        DesktopMangaTab.Recommendations -> stringResource(Res.string.manga_detail_tab_recommendations)
                    },
                )
            }
        }
    }
}

@Composable
private fun WideMangaDetailContent(
    detail: UiMangaDetail,
    state: MangaDetailPresenter.State,
    availableTabs: List<DesktopMangaTab>,
    activeTab: DesktopMangaTab,
    onSelectTab: (DesktopMangaTab) -> Unit,
    navigate: (Route) -> Unit,
    onLockedChapterClick: (UiMangaChapter) -> Unit,
) {
    val metaListState = rememberLazyListState()

    Row(Modifier.fillMaxSize()) {
        Box(
            modifier =
                Modifier
                    .width(MangaMetaPaneWidth)
                    .fillMaxHeight()
                    .background(FluentTheme.colors.background.layer.default),
        ) {
            FlareScrollBar(metaListState) {
                LazyColumn(
                    state = metaListState,
                    contentPadding =
                        PaddingValues(
                            start = 16.dp,
                            top = LocalWindowPadding.current.calculateTopPadding() + 12.dp,
                            end = 16.dp,
                            bottom = LocalWindowPadding.current.calculateBottomPadding() + 24.dp,
                        ),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    item(key = "hero") {
                        MangaHeroCard(
                            detail = detail,
                            primaryReadTarget = state.primaryReadTarget,
                            isRefreshing = state.isRefreshing,
                            onRefresh = state::refresh,
                            navigate = navigate,
                        )
                    }
                    if (
                        detail.hasRenderableSynopsis() ||
                        detail.tagGroups.any { it.tags.isNotEmpty() } ||
                        state.translation?.translationBar != null
                    ) {
                        item(key = "synopsis_tags") {
                            MangaSynopsisAndTagsCard(
                                detail = detail,
                                translation = state.translation,
                            )
                        }
                    }
                }
            }
        }

        Column(
            modifier =
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(
                        top = LocalWindowPadding.current.calculateTopPadding(),
                        bottom = LocalWindowPadding.current.calculateBottomPadding(),
                    ),
        ) {
            if (availableTabs.size > 1) {
                MangaDetailTabFilter(
                    availableTabs = availableTabs,
                    activeTab = activeTab,
                    onSelectTab = onSelectTab,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }

            when (activeTab) {
                DesktopMangaTab.Chapters -> {
                    MangaChaptersSection(
                        detail = detail,
                        state = state,
                        navigate = navigate,
                        onLockedChapterClick = onLockedChapterClick,
                        modifier = Modifier.weight(1f),
                    )
                }

                DesktopMangaTab.Comments -> {
                    val commentsState = rememberLazyStaggeredGridState()
                    FlareScrollBar(commentsState, modifier = Modifier.weight(1f)) {
                        LazyStatusVerticalStaggeredGrid(
                            columns = StaggeredGridCells.Fixed(1),
                            contentPadding = PaddingValues(vertical = 8.dp),
                            state = commentsState,
                            forceCardMode = true,
                            cardGridPadding = screenHorizontalPadding,
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            status(state.comments)
                        }
                    }
                }

                DesktopMangaTab.Recommendations -> {
                    val recGridState = rememberLazyStaggeredGridState()
                    FlareScrollBar(recGridState, modifier = Modifier.weight(1f)) {
                        LazyVerticalStaggeredGrid(
                            columns = StaggeredGridCells.Adaptive(148.dp),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(MangaGridSpacing),
                            verticalItemSpacing = MangaGridSpacing,
                            state = recGridState,
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            mangaRecommendationItems(state.recommendations)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactMangaDetailContent(
    detail: UiMangaDetail,
    state: MangaDetailPresenter.State,
    availableTabs: List<DesktopMangaTab>,
    activeTab: DesktopMangaTab,
    onSelectTab: (DesktopMangaTab) -> Unit,
    viewportWidth: Dp,
    navigate: (Route) -> Unit,
    onLockedChapterClick: (UiMangaChapter) -> Unit,
) {
    val itemSpacing =
        when (activeTab) {
            DesktopMangaTab.Chapters -> 2.dp
            DesktopMangaTab.Comments -> 0.dp
            DesktopMangaTab.Recommendations -> MangaGridSpacing
        }
    // LazyStatusVerticalStaggeredGrid enforces 2.dp vertical spacing whenever columnCount == 1.
    val effectiveGridSpacing =
        if (
            activeTab == DesktopMangaTab.Recommendations &&
            viewportWidth - screenHorizontalPadding * 2 >= 148.dp * 2 + MangaGridSpacing
        ) {
            MangaGridSpacing
        } else {
            2.dp
        }
    val sectionBottomPadding = (12.dp - effectiveGridSpacing).coerceAtLeast(0.dp)
    val tabsBottomPadding = (10.dp - effectiveGridSpacing).coerceAtLeast(0.dp)
    val chaptersHeaderBottomPadding = (8.dp - effectiveGridSpacing).coerceAtLeast(0.dp)
    val gridState = rememberLazyStaggeredGridState()

    FlareScrollBar(gridState) {
        LazyStatusVerticalStaggeredGrid(
            columns =
                if (activeTab == DesktopMangaTab.Recommendations) {
                    StaggeredGridCells.Adaptive(148.dp)
                } else {
                    StaggeredGridCells.Fixed(1)
                },
            state = gridState,
            contentPadding =
                PaddingValues(
                    top = LocalWindowPadding.current.calculateTopPadding() + 12.dp,
                    bottom = LocalWindowPadding.current.calculateBottomPadding() + 24.dp,
                ),
            forceCardMode = true,
            cardGridPadding = screenHorizontalPadding,
            horizontalArrangement = Arrangement.spacedBy(MangaGridSpacing),
            verticalItemSpacing = itemSpacing,
            modifier = Modifier.fillMaxSize(),
        ) {
            item(span = StaggeredGridItemSpan.FullLine, key = "hero") {
                Box(modifier = Modifier.padding(bottom = sectionBottomPadding)) {
                    MangaHeroCard(
                        detail = detail,
                        primaryReadTarget = state.primaryReadTarget,
                        isRefreshing = state.isRefreshing,
                        onRefresh = state::refresh,
                        navigate = navigate,
                    )
                }
            }
            if (
                detail.hasRenderableSynopsis() ||
                detail.tagGroups.any { it.tags.isNotEmpty() } ||
                state.translation?.translationBar != null
            ) {
                item(span = StaggeredGridItemSpan.FullLine, key = "synopsis_tags") {
                    Box(modifier = Modifier.padding(bottom = sectionBottomPadding)) {
                        MangaSynopsisAndTagsCard(
                            detail = detail,
                            translation = state.translation,
                        )
                    }
                }
            }
            if (availableTabs.size > 1) {
                item(span = StaggeredGridItemSpan.FullLine, key = "tabs") {
                    MangaDetailTabFilter(
                        availableTabs = availableTabs,
                        activeTab = activeTab,
                        onSelectTab = onSelectTab,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(bottom = tabsBottomPadding),
                    )
                }
            }
            when (activeTab) {
                DesktopMangaTab.Chapters -> {
                    item(span = StaggeredGridItemSpan.FullLine, key = "chapters_header") {
                        Box(modifier = Modifier.padding(bottom = chaptersHeaderBottomPadding)) {
                            MangaChaptersHeader(
                                detail = detail,
                                selectedGroupId = state.selectedGroupId,
                                chapterSortDescending = state.chapterSortDescending,
                                chapterCount = state.chapters.size,
                                onSelectGroup = state::selectGroup,
                                onToggleSort = state::toggleChapterSort,
                            )
                        }
                    }
                    if (state.chapters.isEmpty()) {
                        item(span = StaggeredGridItemSpan.FullLine, key = "chapters_empty") {
                            Text(
                                text = stringResource(Res.string.manga_detail_empty_chapters),
                                style = FluentTheme.typography.body,
                                color = FluentTheme.colors.text.text.secondary,
                                modifier = Modifier.padding(vertical = 16.dp),
                            )
                        }
                    } else {
                        items(
                            count = state.chapters.size,
                            key = { index -> "chapter_${state.chapters[index].chapter.id}" },
                            span = { StaggeredGridItemSpan.FullLine },
                        ) { index ->
                            val item = state.chapters[index]
                            MangaChapterRow(
                                item = item,
                                mangaUrl = detail.url,
                                onClick = {
                                    onChapterItemClick(
                                        item = item,
                                        detail = detail,
                                        navigate = navigate,
                                        onLockedChapterClick = onLockedChapterClick,
                                    )
                                },
                                onSetRead = { isRead ->
                                    state.setChapterRead(item.chapter.id, isRead)
                                },
                                modifier =
                                    Modifier.listCard(
                                        index = index,
                                        totalCount = state.chapters.size,
                                    ),
                            )
                        }
                    }
                }

                DesktopMangaTab.Comments -> {
                    status(state.comments)
                }

                DesktopMangaTab.Recommendations -> {
                    mangaRecommendationItems(state.recommendations)
                }
            }
        }
    }
}

@Composable
private fun MangaChaptersSection(
    detail: UiMangaDetail,
    state: MangaDetailPresenter.State,
    navigate: (Route) -> Unit,
    onLockedChapterClick: (UiMangaChapter) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        if (maxWidth >= 520.dp) {
            val gridState = rememberLazyGridState()
            FlareScrollBar(gridState, modifier = Modifier.fillMaxSize()) {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 240.dp),
                    state = gridState,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    item(
                        key = "chapters_header",
                        span = { GridItemSpan(maxLineSpan) },
                    ) {
                        MangaChaptersHeader(
                            detail = detail,
                            selectedGroupId = state.selectedGroupId,
                            chapterSortDescending = state.chapterSortDescending,
                            chapterCount = state.chapters.size,
                            onSelectGroup = state::selectGroup,
                            onToggleSort = state::toggleChapterSort,
                        )
                    }
                    if (state.chapters.isEmpty()) {
                        item(
                            key = "chapters_empty",
                            span = { GridItemSpan(maxLineSpan) },
                        ) {
                            Text(
                                text = stringResource(Res.string.manga_detail_empty_chapters),
                                style = FluentTheme.typography.body,
                                color = FluentTheme.colors.text.text.secondary,
                                modifier = Modifier.padding(vertical = 24.dp),
                            )
                        }
                    } else {
                        items(
                            items = state.chapters,
                            key = { "chapter_${it.chapter.id}" },
                        ) { item ->
                            MangaChapterRow(
                                item = item,
                                mangaUrl = detail.url,
                                onClick = {
                                    onChapterItemClick(
                                        item = item,
                                        detail = detail,
                                        navigate = navigate,
                                        onLockedChapterClick = onLockedChapterClick,
                                    )
                                },
                                onSetRead = { isRead ->
                                    state.setChapterRead(item.chapter.id, isRead)
                                },
                                modifier = Modifier.clip(RoundedCornerShape(8.dp)),
                            )
                        }
                    }
                }
            }
        } else {
            val chapterListState = rememberLazyListState()
            FlareScrollBar(chapterListState, modifier = Modifier.fillMaxSize()) {
                LazyColumn(
                    state = chapterListState,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    item(key = "chapters_header") {
                        Box(modifier = Modifier.padding(bottom = 6.dp)) {
                            MangaChaptersHeader(
                                detail = detail,
                                selectedGroupId = state.selectedGroupId,
                                chapterSortDescending = state.chapterSortDescending,
                                chapterCount = state.chapters.size,
                                onSelectGroup = state::selectGroup,
                                onToggleSort = state::toggleChapterSort,
                            )
                        }
                    }
                    if (state.chapters.isEmpty()) {
                        item(key = "chapters_empty") {
                            Text(
                                text = stringResource(Res.string.manga_detail_empty_chapters),
                                style = FluentTheme.typography.body,
                                color = FluentTheme.colors.text.text.secondary,
                                modifier = Modifier.padding(vertical = 24.dp),
                            )
                        }
                    } else {
                        items(
                            count = state.chapters.size,
                            key = { index -> "chapter_${state.chapters[index].chapter.id}" },
                        ) { index ->
                            val item = state.chapters[index]
                            MangaChapterRow(
                                item = item,
                                mangaUrl = detail.url,
                                onClick = {
                                    onChapterItemClick(
                                        item = item,
                                        detail = detail,
                                        navigate = navigate,
                                        onLockedChapterClick = onLockedChapterClick,
                                    )
                                },
                                onSetRead = { isRead ->
                                    state.setChapterRead(item.chapter.id, isRead)
                                },
                                modifier =
                                    Modifier.listCard(
                                        index = index,
                                        totalCount = state.chapters.size,
                                    ),
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun onChapterItemClick(
    item: UiMangaChapterItem,
    detail: UiMangaDetail,
    navigate: (Route) -> Unit,
    onLockedChapterClick: (UiMangaChapter) -> Unit,
) {
    if (item.chapter.locked) {
        onLockedChapterClick(item.chapter)
    } else {
        navigate(
            Route.Manga.Reader(
                mangaKey = detail.mangaKey,
                chapterId = item.chapter.id,
                initialPage = null,
                accountType = detail.accountType,
            ),
        )
    }
}

@Composable
private fun MangaHeroCard(
    detail: UiMangaDetail,
    primaryReadTarget: PrimaryReadTarget?,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    navigate: (Route) -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    val authorProfile = detail.author
    val authorNames =
        remember(detail.authors, detail.artists) {
            (detail.authors + detail.artists).distinct().joinToString(" · ")
        }
    val cardBackground = FluentTheme.colors.background.card.default
    Card(modifier = Modifier.fillMaxWidth()) {
        Box(modifier = Modifier.fillMaxWidth()) {
            detail.cover?.let { cover ->
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(148.dp)
                            .clipToBounds(),
                ) {
                    NetworkImage(
                        model = cover,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .alpha(0.28f)
                                .blur(24.dp),
                    )
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.verticalGradient(
                                        colors =
                                            listOf(
                                                cardBackground.copy(alpha = 0.25f),
                                                cardBackground,
                                            ),
                                    ),
                                ),
                    )
                }
            }
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    detail.cover?.let { cover ->
                        NetworkImage(
                            model = cover,
                            contentDescription = detail.title,
                            contentScale = ContentScale.Crop,
                            modifier =
                                Modifier
                                    .width(120.dp)
                                    .aspectRatio(2f / 3f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        navigate(
                                            Route.RawImage(
                                                rawImage = cover.url,
                                                customHeaders = cover.customHeaders,
                                                proxy = cover.proxy,
                                            ),
                                        )
                                    },
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        SelectionContainer {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = detail.title,
                                    style = FluentTheme.typography.subtitle,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                detail.altTitles.firstOrNull { it.isNotBlank() }?.let { alt ->
                                    Text(
                                        text = alt,
                                        style = FluentTheme.typography.caption,
                                        color = FluentTheme.colors.text.text.secondary,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        if (authorProfile != null) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier =
                                    Modifier.clickable {
                                        navigate(Route.Profile(detail.accountType, authorProfile.key))
                                    },
                            ) {
                                AvatarComponent(data = authorProfile.avatar, size = 24.dp)
                                RichText(
                                    text = authorProfile.name,
                                    textStyle = FluentTheme.typography.caption,
                                    color = FluentTheme.colors.text.text.secondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        } else if (authorNames.isNotBlank()) {
                            Text(
                                text = authorNames,
                                style = FluentTheme.typography.caption,
                                color = FluentTheme.colors.text.text.secondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            detail.status?.let { status ->
                                MangaStatusBadge(status = status)
                            }
                            detail.updatedAt?.let { updated ->
                                DateTimeText(
                                    data = updated,
                                    style = FluentTheme.typography.caption,
                                    color = FluentTheme.colors.text.text.secondary,
                                )
                            }
                        }
                    }
                }

                if (isRefreshing) {
                    ProgressBar(modifier = Modifier.fillMaxWidth())
                }

                primaryReadTarget?.let { target ->
                    AccentButton(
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
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .testTag("manga_primary_read_cta"),
                    ) {
                        FAIcon(
                            imageVector = FontAwesomeIcons.Solid.BookOpen,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text =
                                when {
                                    target.isContinue -> stringResource(Res.string.manga_detail_continue_chapter, target.chapterTitle)
                                    target.isSingleChapterWork -> stringResource(Res.string.manga_detail_read)
                                    else -> stringResource(Res.string.manga_detail_start_chapter, target.chapterTitle)
                                },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SubtleButton(
                        onClick = onRefresh,
                        disabled = isRefreshing,
                        iconOnly = true,
                        modifier =
                            Modifier
                                .semantics {
                                    if (isRefreshing) {
                                        disabled()
                                    }
                                }.testTag("manga_detail_refresh"),
                    ) {
                        FAIcon(
                            imageVector = FontAwesomeIcons.Solid.ArrowsRotate,
                            contentDescription = stringResource(Res.string.refresh),
                        )
                    }

                    Spacer(Modifier.weight(1f))

                    if (detail.actions.isNotEmpty()) {
                        MangaActionsMenu(actions = detail.actions)
                    } else if (detail.bookmarkAction != ClickEvent.Noop || detail.isBookmarked) {
                        StatusActionButton(
                            icon =
                                if (detail.isBookmarked) {
                                    UiIcon.Unlike.toImageVector()
                                } else {
                                    UiIcon.Like.toImageVector()
                                },
                            number = null,
                            enabled = detail.bookmarkAction != ClickEvent.Noop,
                            color =
                                if (detail.isBookmarked) {
                                    FluentTheme.colors.system.critical
                                } else {
                                    FluentTheme.colors.text.text.secondary
                                },
                            onClicked = {
                                detail.onBookmark.invoke(ClickContext(uriHandler::openUri))
                            },
                            modifier = Modifier.testTag("manga_cta_bookmark_fallback"),
                        )
                    }

                    detail.url?.takeIf { it.isNotBlank() }?.let { shareUrl ->
                        SubtleButton(
                            onClick = {
                                uriHandler.openUri(DeeplinkRoute.OpenLinkDirectly(shareUrl).toUri())
                            },
                            iconOnly = true,
                        ) {
                            FAIcon(
                                imageVector = FontAwesomeIcons.Brands.Chrome,
                                contentDescription = stringResource(Res.string.rss_detail_open_in_browser),
                            )
                        }
                        SubtleButton(
                            onClick = {
                                navigate(
                                    Route.StatusShareSheet(
                                        accountType = detail.accountType,
                                        statusKey = detail.mangaKey,
                                        shareUrl = shareUrl,
                                    ),
                                )
                            },
                            iconOnly = true,
                        ) {
                            FAIcon(
                                imageVector = FontAwesomeIcons.Solid.ShareNodes,
                                contentDescription = stringResource(Res.string.status_share),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MangaStatusBadge(status: UiMangaStatus) {
    val label =
        stringResource(
            when (status) {
                UiMangaStatus.Ongoing -> Res.string.manga_status_ongoing
                UiMangaStatus.Completed -> Res.string.manga_status_completed
                UiMangaStatus.Hiatus -> Res.string.manga_status_hiatus
                UiMangaStatus.Cancelled -> Res.string.manga_status_cancelled
            },
        )
    val badgeColor = FluentTheme.colors.fillAccent.default
    Box(
        modifier =
            Modifier
                .clip(RoundedCornerShape(12.dp))
                .background(badgeColor.copy(alpha = 0.15f))
                .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(
            text = label,
            style = FluentTheme.typography.caption,
            color = FluentTheme.colors.text.accent.primary,
        )
    }
}

@Composable
private fun MangaSynopsisAndTagsCard(
    detail: UiMangaDetail,
    translation: MangaTranslatePresenter.State?,
) {
    Card(
        modifier =
            Modifier
                .fillMaxWidth()
                .testTag("manga_synopsis_tags_card"),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val translationBar = translation?.translationBar
            val synopsisContent = detail.content?.takeIf { detail.hasRenderableSynopsis() }
            if (translationBar != null || synopsisContent != null) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    translationBar?.let { bar ->
                        TranslationBar(
                            state = bar,
                            onClick = translation::onTranslationBarClick,
                        )
                    }
                    synopsisContent?.let { content ->
                        MangaDesktopCollapsibleSynopsis(content = content)
                    }
                }
            }
            MangaTagGroupsSection(
                tagGroups = detail.tagGroups,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun MangaDesktopCollapsibleSynopsis(content: UiRichText) {
    var expanded by remember(content.raw) { mutableStateOf(false) }
    val multiBlockOverflow = content.renderRuns.size > 4 || content.innerText.count { it == '\n' } >= 4
    var hasOverflow by remember(content.raw) { mutableStateOf(multiBlockOverflow) }
    val displayedText =
        remember(content, expanded) {
            if (!expanded && content.renderRuns.size > 4) {
                uiRichTextOf(renderRuns = content.renderRuns.take(4), raw = content.raw)
            } else {
                content
            }
        }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        RichText(
            text = displayedText,
            textStyle = FluentTheme.typography.body,
            maxLines = if (expanded) Int.MAX_VALUE else 4,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { result ->
                if (!expanded && (result.hasVisualOverflow || multiBlockOverflow)) {
                    hasOverflow = true
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        if (hasOverflow || expanded) {
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .clickable { expanded = !expanded }
                        .padding(vertical = 4.dp)
                        .testTag("manga_synopsis_toggle"),
                contentAlignment = Alignment.Center,
            ) {
                FAIcon(
                    imageVector = if (expanded) FontAwesomeIcons.Solid.ChevronUp else FontAwesomeIcons.Solid.ChevronDown,
                    contentDescription = stringResource(if (expanded) Res.string.expanded else Res.string.collapsed),
                    tint = FluentTheme.colors.text.text.secondary,
                    modifier = Modifier.size(12.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MangaChaptersHeader(
    detail: UiMangaDetail,
    selectedGroupId: String?,
    chapterSortDescending: Boolean,
    chapterCount: Int,
    onSelectGroup: (String) -> Unit,
    onToggleSort: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "${stringResource(Res.string.manga_detail_chapters_title)} ($chapterCount)",
                style = FluentTheme.typography.bodyStrong,
            )
            SubtleButton(
                onClick = onToggleSort,
                modifier = Modifier.testTag("manga_chapter_sort_toggle"),
            ) {
                FAIcon(
                    imageVector =
                        if (chapterSortDescending) {
                            FontAwesomeIcons.Solid.ArrowDownWideShort
                        } else {
                            FontAwesomeIcons.Solid.ArrowUpWideShort
                        },
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text =
                        stringResource(
                            if (chapterSortDescending) {
                                Res.string.manga_detail_sort_descending
                            } else {
                                Res.string.manga_detail_sort_ascending
                            },
                        ),
                )
            }
        }

        if (detail.chapterGroups.size > 1 || detail.chapterGroups.any { it.title != null }) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                detail.chapterGroups.forEach { group ->
                    val label = group.title?.resolveText()?.takeIf { it.isNotBlank() } ?: group.id
                    PillButton(
                        selected = group.id == selectedGroupId,
                        onSelectedChanged = { selected ->
                            if (selected) {
                                onSelectGroup(group.id)
                            }
                        },
                        modifier = Modifier.testTag("manga_chapter_group_${group.id}"),
                    ) {
                        Text(label)
                    }
                }
            }
        }
    }
}

@Composable
private fun MangaChapterRow(
    item: UiMangaChapterItem,
    mangaUrl: String?,
    onClick: () -> Unit,
    onSetRead: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val uriHandler = LocalUriHandler.current
    val chapter = item.chapter
    val openUrl = chapter.openUrl(mangaUrl)
    val markReadLabel =
        stringResource(
            if (item.isRead) {
                Res.string.manga_detail_mark_unread
            } else {
                Res.string.manga_detail_mark_read
            },
        )
    val openInBrowserLabel = stringResource(Res.string.manga_open_in_browser)
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val accentFill = FluentTheme.colors.fillAccent.default
    val backgroundColor =
        when {
            isHovered -> FluentTheme.colors.subtleFill.secondary
            item.isCurrent -> accentFill.copy(alpha = 0.12f)
            else -> FluentTheme.colors.control.default
        }
    val titleColor =
        when {
            item.isCurrent -> FluentTheme.colors.text.accent.primary
            item.isRead || chapter.locked -> FluentTheme.colors.text.text.secondary
            else -> FluentTheme.colors.text.text.primary
        }

    ContextMenuArea(
        items = {
            buildList {
                add(
                    ContextMenuItem(
                        label = markReadLabel,
                        onClick = { onSetRead(!item.isRead) },
                    ),
                )
                if (openUrl != null) {
                    add(
                        ContextMenuItem(
                            label = openInBrowserLabel,
                            onClick = {
                                uriHandler.openUri(DeeplinkRoute.OpenLinkDirectly(openUrl).toUri())
                            },
                        ),
                    )
                }
            }
        },
    ) {
        Row(
            modifier =
                modifier
                    .fillMaxWidth()
                    .hoverable(interactionSource)
                    .background(backgroundColor)
                    .testTag("manga_chapter_row_${chapter.id}")
                    .padding(end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier =
                    Modifier
                        .weight(1f)
                        .clickable(onClick = onClick)
                        .padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (chapter.locked) {
                    FAIcon(
                        imageVector = FontAwesomeIcons.Solid.Lock,
                        contentDescription = stringResource(Res.string.manga_locked_chapter_title),
                        modifier = Modifier.size(14.dp),
                        tint = FluentTheme.colors.text.text.secondary,
                    )
                } else if (item.isRead) {
                    FAIcon(
                        imageVector = FontAwesomeIcons.Solid.Check,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = FluentTheme.colors.text.text.secondary,
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = chapter.title,
                        style = if (item.isCurrent) FluentTheme.typography.bodyStrong else FluentTheme.typography.body,
                        color = titleColor,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        chapter.subtitle?.takeIf { it.isNotBlank() }?.let { sub ->
                            Text(
                                text = sub,
                                style = FluentTheme.typography.caption,
                                color = FluentTheme.colors.text.text.secondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (!item.isRead && item.lastPageIndex > 0 && item.pageCount > 0) {
                            Text(
                                text = stringResource(Res.string.manga_detail_page_progress, item.lastPageIndex + 1, item.pageCount),
                                style = FluentTheme.typography.caption,
                                color = FluentTheme.colors.text.accent.primary,
                            )
                        }
                        chapter.uploadedAt?.let { uploaded ->
                            DateTimeText(
                                data = uploaded,
                                style = FluentTheme.typography.caption,
                                color = FluentTheme.colors.text.text.secondary,
                            )
                        }
                    }
                }
            }

            MenuFlyoutContainer(
                flyout = {
                    MenuFlyoutItem(
                        text = { Text(markReadLabel) },
                        onClick = {
                            isFlyoutVisible = false
                            onSetRead(!item.isRead)
                        },
                    )
                    if (openUrl != null) {
                        MenuFlyoutItem(
                            text = { Text(openInBrowserLabel) },
                            onClick = {
                                isFlyoutVisible = false
                                uriHandler.openUri(DeeplinkRoute.OpenLinkDirectly(openUrl).toUri())
                            },
                        )
                    }
                },
            ) {
                SubtleButton(
                    onClick = { isFlyoutVisible = true },
                    iconOnly = true,
                    modifier =
                        Modifier
                            .graphicsLayer { alpha = if (isHovered || isFlyoutVisible) 1f else 0.45f }
                            .testTag("manga_chapter_menu_${chapter.id}"),
                ) {
                    FAIcon(
                        imageVector = FontAwesomeIcons.Solid.EllipsisVertical,
                        contentDescription = stringResource(Res.string.more),
                    )
                }
            }
        }
    }
}

private fun LazyStaggeredGridScope.mangaRecommendationItems(recommendations: PagingState<UiTimelineV2>) {
    with(recommendations) {
        onSuccess {
            items(
                count = itemCount,
                key = itemKey { it.itemKey ?: it.hashCode() },
                contentType = itemContentType { it.itemType },
            ) { index ->
                GalleryTimelineItem(item = get(index), placeholderVariant = index)
            }
            appendStateUI(this)
        }
        onLoading {
            items(6) { index ->
                GalleryTimelineItem(item = null, placeholderVariant = index)
            }
        }
        onEmpty {
            item(span = StaggeredGridItemSpan.FullLine) {
                Text(
                    text = stringResource(Res.string.manga_detail_empty_recommendations),
                    style = FluentTheme.typography.body,
                    color = FluentTheme.colors.text.text.secondary,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
            }
        }
        onError {
            item(span = StaggeredGridItemSpan.FullLine) {
                ErrorContent(error = it, onRetry = onRetry)
            }
        }
    }
}

@Composable
private fun MangaDetailLoading() {
    Column(
        modifier =
            Modifier
                .fillMaxSize()
                .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(220.dp)
                    .placeholder(true),
        )
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(120.dp)
                    .placeholder(true),
        )
    }
}

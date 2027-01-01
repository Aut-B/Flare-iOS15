package dev.dimension.flare.ui.screen.manga

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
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
import compose.icons.fontawesomeicons.solid.ArrowDownWideShort
import compose.icons.fontawesomeicons.solid.ArrowUpWideShort
import compose.icons.fontawesomeicons.solid.BookOpen
import compose.icons.fontawesomeicons.solid.Check
import compose.icons.fontawesomeicons.solid.ChevronDown
import compose.icons.fontawesomeicons.solid.EllipsisVertical
import compose.icons.fontawesomeicons.solid.Lock
import dev.dimension.flare.R
import dev.dimension.flare.ui.component.DateTimeText
import dev.dimension.flare.ui.component.FAIcon
import dev.dimension.flare.ui.component.FlareDropdownMenu
import dev.dimension.flare.ui.component.LocalGlobalAppearance
import dev.dimension.flare.ui.component.placeholder
import dev.dimension.flare.ui.component.resolveText
import dev.dimension.flare.ui.model.UiMangaChapter
import dev.dimension.flare.ui.model.UiMangaChapterGroup
import dev.dimension.flare.ui.model.UiMangaDetail
import dev.dimension.flare.ui.presenter.manga.MangaDetailPresenter
import dev.dimension.flare.ui.presenter.manga.UiMangaChapterItem
import dev.dimension.flare.ui.route.DeeplinkRoute
import dev.dimension.flare.ui.route.Route
import dev.dimension.flare.ui.route.toUri
import dev.dimension.flare.ui.theme.screenHorizontalPadding
import dev.dimension.flare.ui.theme.segmentedShapes2

private val WideChapterGridMinPaneWidth = 560.dp
private val WideChapterGridMinColumnWidth = 250.dp
private val ChapterGridCardShape = RoundedCornerShape(20.dp)

@Immutable
internal data class MangaChapterGroupOption(
    val id: String,
    val label: String,
    val isSelected: Boolean,
)

internal fun resolveChapterGroupOptions(
    groups: List<UiMangaChapterGroup>,
    selectedGroupId: String?,
    resolveTitle: (UiMangaChapterGroup) -> String?,
): List<MangaChapterGroupOption> {
    if (groups.isEmpty()) return emptyList()
    val effectiveSelectedId = groups.firstOrNull { it.id == selectedGroupId }?.id ?: groups.first().id
    return groups.map { group ->
        val label = resolveTitle(group)?.trim()?.takeIf { it.isNotEmpty() } ?: group.id
        MangaChapterGroupOption(
            id = group.id,
            label = label,
            isSelected = group.id == effectiveSelectedId,
        )
    }
}

internal fun formatChapterProgressFraction(
    lastPageIndex: Int,
    pageCount: Int,
): Float? {
    if (lastPageIndex <= 0 || pageCount <= 0) return null
    return ((lastPageIndex + 1).toFloat() / pageCount.toFloat()).coerceIn(0f, 1f)
}

internal fun formatChapterDisplayPage(
    lastPageIndex: Int,
    pageCount: Int,
): Int? {
    if (lastPageIndex <= 0 || pageCount <= 0) return null
    return (lastPageIndex + 1).coerceIn(1, pageCount)
}

internal fun resolveChapterProgressTrackColor(
    isCurrent: Boolean,
    colorScheme: ColorScheme,
): Color =
    if (isCurrent) {
        colorScheme.onSecondaryContainer.copy(alpha = 0.18f)
    } else {
        colorScheme.onSurface.copy(alpha = 0.14f)
    }

internal fun usesAndroidWideChapterGrid(paneWidth: Dp): Boolean = paneWidth >= WideChapterGridMinPaneWidth

internal fun shouldUseEqualWidthMangaTabs(tabCount: Int): Boolean = tabCount == 2

@Composable
internal fun MangaExpressiveConnectedTabRow(
    availableTabs: List<AndroidMangaTab>,
    activePage: Int,
    onSelectTab: (Int, AndroidMangaTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val pureColorMode = LocalGlobalAppearance.current.pureColorMode
    val equalWidth = shouldUseEqualWidthMangaTabs(availableTabs.size)
    val toggleColors =
        ToggleButtonDefaults.colors(
            containerColor =
                if (pureColorMode) {
                    MaterialTheme.colorScheme.surface
                } else {
                    MaterialTheme.colorScheme.surfaceContainerLow
                },
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
            checkedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
            checkedContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        )
    val uncheckedBorder = mangaPureHairlineBorder(pureColorMode)
    val rowModifier =
        if (equalWidth) {
            modifier
                .fillMaxWidth()
                .padding(horizontal = screenHorizontalPadding, vertical = 8.dp)
        } else {
            modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = screenHorizontalPadding, vertical = 8.dp)
        }

    Row(
        modifier = rowModifier,
        horizontalArrangement =
            if (equalWidth) {
                Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
            } else {
                Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween, Alignment.CenterHorizontally)
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        availableTabs.forEachIndexed { index, tab ->
            val checked = activePage == index
            val shapes =
                when {
                    availableTabs.size <= 1 -> {
                        ButtonGroupDefaults.connectedLeadingButtonShapes()
                    }

                    index == 0 -> {
                        ButtonGroupDefaults.connectedLeadingButtonShapes()
                    }

                    index == availableTabs.lastIndex -> {
                        ButtonGroupDefaults.connectedTrailingButtonShapes()
                    }

                    else -> {
                        ButtonGroupDefaults.connectedMiddleButtonShapes()
                    }
                }
            ToggleButton(
                checked = checked,
                onCheckedChange = { isChecked ->
                    if (isChecked) {
                        onSelectTab(index, tab)
                    }
                },
                shapes = shapes,
                colors = toggleColors,
                border = if (checked) null else uncheckedBorder,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                modifier =
                    Modifier
                        .heightIn(min = 40.dp)
                        .let { base ->
                            if (equalWidth) {
                                base.weight(1f)
                            } else {
                                base
                            }
                        }.testTag("manga_tab_${tab.name.lowercase()}"),
            ) {
                Text(
                    text =
                        stringResource(
                            when (tab) {
                                AndroidMangaTab.Chapters -> R.string.manga_detail_chapters_title
                                AndroidMangaTab.Comments -> R.string.manga_detail_tab_comments
                                AndroidMangaTab.Recommendations -> R.string.manga_detail_tab_recommendations
                            },
                        ),
                    style = MaterialTheme.typography.labelLargeEmphasized,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun MangaExpressiveChaptersTab(
    detail: UiMangaDetail,
    state: MangaDetailPresenter.State,
    bottomContentPadding: Dp,
    isWideScreen: Boolean,
    navigate: (Route) -> Unit,
    onLockedChapterClick: (UiMangaChapter) -> Unit,
    modifier: Modifier = Modifier,
) {
    val openChapter: (UiMangaChapter) -> Unit = { chapter ->
        if (chapter.locked) {
            onLockedChapterClick(chapter)
        } else {
            navigate(
                Route.Manga.Reader(
                    mangaKey = detail.mangaKey,
                    chapterId = chapter.id,
                    initialPage = null,
                    accountType = detail.accountType,
                ),
            )
        }
    }

    if (isWideScreen) {
        BoxWithConstraints(modifier = modifier) {
            if (usesAndroidWideChapterGrid(maxWidth)) {
                MangaExpressiveChaptersGrid(
                    detail = detail,
                    state = state,
                    bottomContentPadding = bottomContentPadding,
                    onChapterClick = openChapter,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                MangaExpressiveChaptersList(
                    detail = detail,
                    state = state,
                    bottomContentPadding = bottomContentPadding,
                    onChapterClick = openChapter,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    } else {
        MangaExpressiveChaptersList(
            detail = detail,
            state = state,
            bottomContentPadding = bottomContentPadding,
            onChapterClick = openChapter,
            modifier = modifier,
        )
    }
}

@Composable
private fun MangaExpressiveChaptersList(
    detail: UiMangaDetail,
    state: MangaDetailPresenter.State,
    bottomContentPadding: Dp,
    onChapterClick: (UiMangaChapter) -> Unit,
    modifier: Modifier = Modifier,
) {
    val totalChapters = state.chapters.size
    LazyColumn(
        contentPadding =
            PaddingValues(
                start = screenHorizontalPadding,
                top = 8.dp,
                end = screenHorizontalPadding,
                bottom = bottomContentPadding,
            ),
        verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
        modifier = modifier,
    ) {
        item(key = "chapters_header") {
            Box(modifier = Modifier.padding(bottom = 8.dp)) {
                MangaExpressiveChaptersHeader(
                    detail = detail,
                    selectedGroupId = state.selectedGroupId,
                    chapterSortDescending = state.chapterSortDescending,
                    chapterCount = totalChapters,
                    onSelectGroup = state::selectGroup,
                    onToggleSort = state::toggleChapterSort,
                )
            }
        }
        if (state.chapters.isEmpty()) {
            item(key = "chapters_empty") {
                Text(
                    text = stringResource(R.string.manga_detail_empty_chapters),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
            }
        } else {
            itemsIndexed(
                items = state.chapters,
                key = { _, item -> "chapter_${item.chapter.id}" },
            ) { index, item ->
                MangaExpressiveChapterRow(
                    item = item,
                    index = index,
                    totalCount = totalChapters,
                    detailUrl = detail.url,
                    onClick = { onChapterClick(item.chapter) },
                    onSetRead = { isRead -> state.setChapterRead(item.chapter.id, isRead) },
                )
            }
        }
    }
}

@Composable
private fun MangaExpressiveChaptersGrid(
    detail: UiMangaDetail,
    state: MangaDetailPresenter.State,
    bottomContentPadding: Dp,
    onChapterClick: (UiMangaChapter) -> Unit,
    modifier: Modifier = Modifier,
) {
    val totalChapters = state.chapters.size
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = WideChapterGridMinColumnWidth),
        contentPadding =
            PaddingValues(
                start = screenHorizontalPadding,
                top = 8.dp,
                end = screenHorizontalPadding,
                bottom = bottomContentPadding,
            ),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier,
    ) {
        item(key = "chapters_header", span = { GridItemSpan(maxLineSpan) }) {
            Box(modifier = Modifier.padding(bottom = 4.dp)) {
                MangaExpressiveChaptersHeader(
                    detail = detail,
                    selectedGroupId = state.selectedGroupId,
                    chapterSortDescending = state.chapterSortDescending,
                    chapterCount = totalChapters,
                    onSelectGroup = state::selectGroup,
                    onToggleSort = state::toggleChapterSort,
                )
            }
        }
        if (state.chapters.isEmpty()) {
            item(key = "chapters_empty", span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    text = stringResource(R.string.manga_detail_empty_chapters),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
            }
        } else {
            items(
                items = state.chapters,
                key = { item -> "chapter_${item.chapter.id}" },
            ) { item ->
                MangaExpressiveChapterGridCard(
                    item = item,
                    detailUrl = detail.url,
                    onClick = { onChapterClick(item.chapter) },
                    onSetRead = { isRead -> state.setChapterRead(item.chapter.id, isRead) },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MangaExpressiveChaptersHeader(
    detail: UiMangaDetail,
    selectedGroupId: String?,
    chapterSortDescending: Boolean,
    chapterCount: Int,
    onSelectGroup: (String) -> Unit,
    onToggleSort: () -> Unit,
) {
    val pureColorMode = LocalGlobalAppearance.current.pureColorMode
    val resolvedTitles =
        detail.chapterGroups.associate { group ->
            group.id to group.title?.resolveText()
        }
    val groupOptions =
        remember(detail.chapterGroups, selectedGroupId, resolvedTitles) {
            resolveChapterGroupOptions(
                groups = detail.chapterGroups,
                selectedGroupId = selectedGroupId,
                resolveTitle = { resolvedTitles[it.id] },
            )
        }
    val selectedOption = groupOptions.firstOrNull { it.isSelected } ?: groupOptions.firstOrNull()
    val singleGroupTitle =
        if (detail.chapterGroups.size == 1) {
            resolvedTitles[detail.chapterGroups[0].id]?.trim()?.takeIf { it.isNotEmpty() }
        } else {
            null
        }
    var groupMenuExpanded by remember { mutableStateOf(false) }

    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = stringResource(R.string.manga_detail_chapters_title),
                style = MaterialTheme.typography.titleMediumEmphasized,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = chapterCount.toString(),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (groupOptions.size > 1 && selectedOption != null) {
                Box {
                    FilledTonalButton(
                        onClick = { groupMenuExpanded = true },
                        shapes = ButtonDefaults.shapes(),
                        colors =
                            ButtonDefaults.filledTonalButtonColors(
                                containerColor =
                                    if (pureColorMode) {
                                        MaterialTheme.colorScheme.surface
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerHigh
                                    },
                                contentColor = MaterialTheme.colorScheme.onSurface,
                            ),
                        border = mangaPureHairlineBorder(pureColorMode),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier =
                            Modifier
                                .heightIn(min = 34.dp)
                                .testTag("manga_chapter_group_menu"),
                    ) {
                        Text(
                            text = selectedOption.label,
                            style = MaterialTheme.typography.labelMediumEmphasized,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.width(6.dp))
                        FAIcon(
                            imageVector = FontAwesomeIcons.Solid.ChevronDown,
                            contentDescription = null,
                            modifier = Modifier.size(11.dp),
                        )
                    }
                    FlareDropdownMenu(
                        expanded = groupMenuExpanded,
                        onDismissRequest = { groupMenuExpanded = false },
                    ) {
                        groupOptions.forEach { option ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = option.label,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                },
                                leadingIcon =
                                    if (option.isSelected) {
                                        {
                                            FAIcon(
                                                imageVector = FontAwesomeIcons.Solid.Check,
                                                contentDescription = null,
                                                modifier = Modifier.size(14.dp),
                                            )
                                        }
                                    } else {
                                        null
                                    },
                                onClick = {
                                    groupMenuExpanded = false
                                    onSelectGroup(option.id)
                                },
                                modifier = Modifier.testTag("manga_chapter_group_${option.id}"),
                            )
                        }
                    }
                }
            } else if (singleGroupTitle != null) {
                Surface(
                    shape = CircleShape,
                    color =
                        if (pureColorMode) {
                            MaterialTheme.colorScheme.surface
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerLow
                        },
                    border = mangaPureHairlineBorder(pureColorMode),
                ) {
                    Text(
                        text = singleGroupTitle,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }

            FilledTonalButton(
                onClick = onToggleSort,
                shapes = ButtonDefaults.shapes(),
                colors =
                    ButtonDefaults.filledTonalButtonColors(
                        containerColor =
                            if (pureColorMode) {
                                MaterialTheme.colorScheme.surface
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                        contentColor = MaterialTheme.colorScheme.primary,
                    ),
                border = mangaPureHairlineBorder(pureColorMode),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier =
                    Modifier
                        .heightIn(min = 34.dp)
                        .testTag("manga_chapter_sort_toggle"),
            ) {
                FAIcon(
                    imageVector =
                        if (chapterSortDescending) {
                            FontAwesomeIcons.Solid.ArrowDownWideShort
                        } else {
                            FontAwesomeIcons.Solid.ArrowUpWideShort
                        },
                    contentDescription = null,
                    modifier = Modifier.size(13.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text =
                        stringResource(
                            if (chapterSortDescending) {
                                R.string.manga_detail_sort_descending
                            } else {
                                R.string.manga_detail_sort_ascending
                            },
                        ),
                    style = MaterialTheme.typography.labelMediumEmphasized,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun MangaExpressiveChapterRow(
    item: UiMangaChapterItem,
    index: Int,
    totalCount: Int,
    detailUrl: String?,
    onClick: () -> Unit,
    onSetRead: (Boolean) -> Unit,
) {
    val chapter = item.chapter
    val pureColorMode = LocalGlobalAppearance.current.pureColorMode
    val progressFraction = item.activeProgressFraction()
    val hasSupporting = item.hasSupportingContent(progressFraction)
    val rowContainerColor =
        if (pureColorMode) {
            MaterialTheme.colorScheme.surface
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        }

    SegmentedListItem(
        selected = item.isCurrent,
        onClick = onClick,
        shapes = ListItemDefaults.segmentedShapes2(index, totalCount),
        colors =
            ListItemDefaults.segmentedColors(
                containerColor = rowContainerColor,
                contentColor = MaterialTheme.colorScheme.onSurface,
                supportingContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                selectedContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                selectedSupportingContentColor = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.78f),
            ),
        leadingContent = {
            MangaChapterLeadingBadge(
                item = item,
                pureColorMode = pureColorMode,
            )
        },
        supportingContent =
            if (hasSupporting) {
                {
                    MangaChapterSupportingContent(
                        item = item,
                        progressFraction = progressFraction,
                    )
                }
            } else {
                null
            },
        trailingContent = {
            MangaChapterOverflowMenu(
                item = item,
                detailUrl = detailUrl,
                onSetRead = onSetRead,
            )
        },
        content = {
            MangaChapterTitleText(item = item)
        },
        modifier =
            Modifier
                .fillMaxWidth()
                .testTag("manga_chapter_row_${chapter.id}"),
    )
}

@Composable
private fun MangaExpressiveChapterGridCard(
    item: UiMangaChapterItem,
    detailUrl: String?,
    onClick: () -> Unit,
    onSetRead: (Boolean) -> Unit,
) {
    val chapter = item.chapter
    val pureColorMode = LocalGlobalAppearance.current.pureColorMode
    val progressFraction = item.activeProgressFraction()
    val hasSupporting = item.hasSupportingContent(progressFraction)
    val containerColor =
        when {
            item.isCurrent -> MaterialTheme.colorScheme.secondaryContainer
            pureColorMode -> MaterialTheme.colorScheme.surface
            else -> MaterialTheme.colorScheme.surfaceContainerHigh
        }
    val border =
        when {
            item.isCurrent -> BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f))
            else -> mangaPureHairlineBorder(pureColorMode)
        }

    Surface(
        shape = ChapterGridCardShape,
        color = containerColor,
        border = border,
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(ChapterGridCardShape)
                .clickable(onClick = onClick)
                .testTag("manga_chapter_row_${chapter.id}"),
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            MangaChapterLeadingBadge(
                item = item,
                pureColorMode = pureColorMode,
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                MangaChapterTitleText(item = item)
                if (hasSupporting) {
                    MangaChapterSupportingContent(
                        item = item,
                        progressFraction = progressFraction,
                    )
                }
            }
            MangaChapterOverflowMenu(
                item = item,
                detailUrl = detailUrl,
                onSetRead = onSetRead,
            )
        }
    }
}

private fun UiMangaChapterItem.activeProgressFraction(): Float? =
    if (!isRead) {
        formatChapterProgressFraction(lastPageIndex, pageCount)
    } else {
        null
    }

private fun UiMangaChapterItem.hasSupportingContent(progressFraction: Float?): Boolean =
    !chapter.subtitle.isNullOrBlank() || chapter.uploadedAt != null || progressFraction != null

@Composable
private fun MangaChapterTitleText(item: UiMangaChapterItem) {
    val titleColor =
        when {
            item.isCurrent -> MaterialTheme.colorScheme.onSecondaryContainer
            item.isRead || item.chapter.locked -> MaterialTheme.colorScheme.onSurfaceVariant
            else -> MaterialTheme.colorScheme.onSurface
        }
    Text(
        text = item.chapter.title,
        style =
            if (item.isCurrent) {
                MaterialTheme.typography.bodyLargeEmphasized
            } else {
                MaterialTheme.typography.bodyLarge
            },
        color = titleColor,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun MangaChapterLeadingBadge(
    item: UiMangaChapterItem,
    pureColorMode: Boolean,
) {
    val chapter = item.chapter
    val badgeColor =
        when {
            item.isCurrent -> MaterialTheme.colorScheme.primary
            pureColorMode -> MaterialTheme.colorScheme.background
            chapter.locked || item.isRead -> MaterialTheme.colorScheme.surfaceContainerHighest
            else -> MaterialTheme.colorScheme.surfaceContainerLow
        }
    val iconTint =
        if (item.isCurrent) {
            MaterialTheme.colorScheme.onPrimary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        }
    Box(
        modifier =
            Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(badgeColor),
        contentAlignment = Alignment.Center,
    ) {
        when {
            item.isCurrent -> {
                FAIcon(
                    imageVector = FontAwesomeIcons.Solid.BookOpen,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(14.dp),
                )
            }

            chapter.locked -> {
                FAIcon(
                    imageVector = FontAwesomeIcons.Solid.Lock,
                    contentDescription = stringResource(R.string.manga_locked_chapter_title),
                    tint = iconTint,
                    modifier = Modifier.size(13.dp),
                )
            }

            item.isRead -> {
                FAIcon(
                    imageVector = FontAwesomeIcons.Solid.Check,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(13.dp),
                )
            }

            else -> {
                Box(
                    modifier =
                        Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)),
                )
            }
        }
    }
}

@Composable
private fun MangaChapterSupportingContent(
    item: UiMangaChapterItem,
    progressFraction: Float?,
) {
    val chapter = item.chapter
    val subtitle = chapter.subtitle?.trim()?.takeIf { it.isNotEmpty() }
    val uploadedAt = chapter.uploadedAt
    val metaColor =
        if (item.isCurrent) {
            MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.78f)
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (subtitle != null || uploadedAt != null) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (subtitle != null) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = metaColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier =
                            if (uploadedAt != null) {
                                Modifier.weight(1f, fill = false)
                            } else {
                                Modifier
                            },
                    )
                }
                if (subtitle != null && uploadedAt != null) {
                    Text(
                        text = "·",
                        style = MaterialTheme.typography.bodySmall,
                        color = metaColor,
                    )
                }
                if (uploadedAt != null) {
                    DateTimeText(
                        data = uploadedAt,
                        style = MaterialTheme.typography.bodySmall,
                        color = metaColor,
                    )
                }
            }
        }

        if (progressFraction != null) {
            val displayPage = formatChapterDisplayPage(item.lastPageIndex, item.pageCount)
            val trackColor =
                resolveChapterProgressTrackColor(
                    isCurrent = item.isCurrent,
                    colorScheme = MaterialTheme.colorScheme,
                )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (item.isCurrent) {
                    LinearWavyProgressIndicator(
                        progress = { progressFraction },
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = trackColor,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    LinearProgressIndicator(
                        progress = { progressFraction },
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = trackColor,
                        modifier =
                            Modifier
                                .weight(1f)
                                .height(4.dp)
                                .clip(CircleShape),
                    )
                }
                if (displayPage != null) {
                    Text(
                        text = stringResource(R.string.manga_detail_page_progress, displayPage, item.pageCount),
                        style = MaterialTheme.typography.labelSmallEmphasized,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun MangaChapterOverflowMenu(
    item: UiMangaChapterItem,
    detailUrl: String?,
    onSetRead: (Boolean) -> Unit,
) {
    val chapter = item.chapter
    val uriHandler = LocalUriHandler.current
    val openUrl = remember(chapter, detailUrl) { chapter.openUrl(detailUrl) }
    var menuExpanded by remember { mutableStateOf(false) }

    Box {
        IconButton(
            onClick = { menuExpanded = true },
            shapes = IconButtonDefaults.shapes(),
            modifier = Modifier.testTag("manga_chapter_menu_${chapter.id}"),
        ) {
            FAIcon(
                imageVector = FontAwesomeIcons.Solid.EllipsisVertical,
                contentDescription = stringResource(R.string.more),
            )
        }
        FlareDropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
        ) {
            DropdownMenuItem(
                text = {
                    Text(
                        stringResource(
                            if (item.isRead) {
                                R.string.manga_detail_mark_unread
                            } else {
                                R.string.manga_detail_mark_read
                            },
                        ),
                    )
                },
                leadingIcon = {
                    FAIcon(
                        imageVector = FontAwesomeIcons.Solid.Check,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                    )
                },
                onClick = {
                    menuExpanded = false
                    onSetRead(!item.isRead)
                },
            )
            if (openUrl != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.manga_open_in_browser)) },
                    leadingIcon = {
                        FAIcon(
                            imageVector = FontAwesomeIcons.Brands.Chrome,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                    },
                    onClick = {
                        menuExpanded = false
                        uriHandler.openUri(DeeplinkRoute.OpenLinkDirectly(openUrl).toUri())
                    },
                )
            }
        }
    }
}

@Composable
internal fun MangaExpressiveLoadingView(
    contentPadding: PaddingValues,
    isWideScreen: Boolean,
    modifier: Modifier = Modifier,
) {
    if (isWideScreen) {
        Row(
            modifier =
                modifier
                    .fillMaxSize()
                    .padding(top = contentPadding.calculateTopPadding())
                    .testTag("manga_loading_view"),
        ) {
            Column(
                modifier =
                    Modifier
                        .width(360.dp)
                        .fillMaxHeight()
                        .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                ContainedLoadingIndicator()
                Box(
                    modifier =
                        Modifier
                            .width(140.dp)
                            .aspectRatio(2f / 3f)
                            .clip(RoundedCornerShape(24.dp))
                            .placeholder(true),
                )
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(56.dp)
                            .clip(CircleShape)
                            .placeholder(true),
                )
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .height(120.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .placeholder(true),
                )
            }
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            Column(
                modifier =
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                repeat(4) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier =
                                Modifier
                                    .weight(1f)
                                    .height(72.dp)
                                    .clip(ChapterGridCardShape)
                                    .placeholder(true),
                        )
                        Box(
                            modifier =
                                Modifier
                                    .weight(1f)
                                    .height(72.dp)
                                    .clip(ChapterGridCardShape)
                                    .placeholder(true),
                        )
                    }
                }
            }
        }
    } else {
        Column(
            modifier =
                modifier
                    .fillMaxSize()
                    .padding(contentPadding)
                    .padding(horizontal = screenHorizontalPadding, vertical = 16.dp)
                    .testTag("manga_loading_view"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            ContainedLoadingIndicator()
            Box(
                modifier =
                    Modifier
                        .width(148.dp)
                        .aspectRatio(2f / 3f)
                        .clip(RoundedCornerShape(24.dp))
                        .placeholder(true),
            )
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth(0.65f)
                        .height(26.dp)
                        .clip(CircleShape)
                        .placeholder(true),
            )
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .clip(CircleShape)
                        .placeholder(true),
            )
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(110.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .placeholder(true),
            )
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
            ) {
                repeat(3) { index ->
                    val shape = ListItemDefaults.segmentedShapes2(index, 3).shape
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .height(64.dp)
                                .clip(shape)
                                .placeholder(true),
                    )
                }
            }
        }
    }
}

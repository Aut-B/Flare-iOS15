package dev.dimension.flare.ui.screen.manga

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import compose.icons.FontAwesomeIcons
import compose.icons.fontawesomeicons.Solid
import compose.icons.fontawesomeicons.solid.BookOpen
import compose.icons.fontawesomeicons.solid.ChevronDown
import compose.icons.fontawesomeicons.solid.ChevronRight
import compose.icons.fontawesomeicons.solid.ChevronUp
import dev.dimension.flare.R
import dev.dimension.flare.data.datasource.microblog.ActionMenu
import dev.dimension.flare.ui.component.AvatarComponent
import dev.dimension.flare.ui.component.AvatarScaleRole
import dev.dimension.flare.ui.component.DateTimeText
import dev.dimension.flare.ui.component.FAIcon
import dev.dimension.flare.ui.component.LocalGlobalAppearance
import dev.dimension.flare.ui.component.NetworkImage
import dev.dimension.flare.ui.component.RichText
import dev.dimension.flare.ui.component.TranslationBar
import dev.dimension.flare.ui.component.manga.MangaActionsMenu
import dev.dimension.flare.ui.component.resolveText
import dev.dimension.flare.ui.component.scaledAvatarSize
import dev.dimension.flare.ui.component.toImageVector
import dev.dimension.flare.ui.model.ClickContext
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.UiIcon
import dev.dimension.flare.ui.model.UiMangaDetail
import dev.dimension.flare.ui.model.UiMangaStatus
import dev.dimension.flare.ui.model.UiMangaTag
import dev.dimension.flare.ui.model.UiMangaTagGroup
import dev.dimension.flare.ui.presenter.manga.MangaTranslatePresenter
import dev.dimension.flare.ui.presenter.manga.PrimaryReadTarget
import dev.dimension.flare.ui.presenter.manga.UiMangaChapterItem
import dev.dimension.flare.ui.render.UiRichText
import dev.dimension.flare.ui.render.uiRichTextOf
import dev.dimension.flare.ui.route.Route
import dev.dimension.flare.ui.theme.screenHorizontalPadding
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

private val HeroCoverCornerShape = RoundedCornerShape(24.dp)
private val SynopsisCardCornerShape = RoundedCornerShape(24.dp)

@Immutable
internal data class MangaReadProgressSummary(
    val readCount: Int,
    val totalCount: Int,
) {
    val shouldDisplay: Boolean
        get() = totalCount > 1 && readCount > 0
}

internal fun resolveMangaReadProgressSummary(chapters: List<UiMangaChapterItem>): MangaReadProgressSummary {
    var readCount = 0
    for (item in chapters) {
        if (item.isRead) {
            readCount++
        }
    }
    return MangaReadProgressSummary(readCount = readCount, totalCount = chapters.size)
}

internal fun visibleNonDividerMangaActions(actions: ImmutableList<ActionMenu>): ImmutableList<ActionMenu> =
    actions.filterNot { it is ActionMenu.Divider }.toImmutableList()

@Composable
internal fun mangaPureHairlineBorder(pureColorMode: Boolean): BorderStroke? =
    if (pureColorMode) {
        BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
    } else {
        null
    }

internal fun shouldShowMangaBookmarkFallback(detail: UiMangaDetail): Boolean =
    visibleNonDividerMangaActions(detail.actions).isEmpty() &&
        (detail.bookmarkAction != ClickEvent.Noop || detail.isBookmarked)

internal fun resolveHeroCreatorNames(
    authors: List<String>,
    artists: List<String>,
): String =
    (authors + artists)
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
        .joinToString(" · ")

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MangaExpressiveHeroHeader(
    detail: UiMangaDetail,
    primaryReadTarget: PrimaryReadTarget?,
    readProgress: MangaReadProgressSummary,
    topContentPadding: Dp,
    isWideInspector: Boolean,
    navigate: (Route) -> Unit,
    modifier: Modifier = Modifier,
    onPrimaryReadCtaBoundsBottom: ((Float) -> Unit)? = null,
) {
    val uriHandler = LocalUriHandler.current
    val pureColorMode = LocalGlobalAppearance.current.pureColorMode
    val authorProfile = detail.author
    val creatorNames =
        remember(detail.authors, detail.artists) {
            resolveHeroCreatorNames(detail.authors, detail.artists)
        }
    val firstAltTitle =
        remember(detail.altTitles) {
            detail.altTitles.firstOrNull { it.isNotBlank() }?.trim()
        }
    val visibleActions =
        remember(detail.actions) {
            visibleNonDividerMangaActions(detail.actions)
        }
    val showsBookmarkFallback =
        remember(detail) {
            shouldShowMangaBookmarkFallback(detail)
        }
    val backgroundColor = MaterialTheme.colorScheme.background
    val fallbackContainerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.34f)
    val coverWidth = if (isWideInspector) 140.dp else 148.dp

    Box(modifier = modifier.fillMaxWidth()) {
        Box(
            modifier =
                Modifier
                    .matchParentSize()
                    .clipToBounds(),
        ) {
            val cover = detail.cover
            if (cover != null) {
                NetworkImage(
                    model = cover,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = 1.12f
                                scaleY = 1.12f
                            }.blur(32.dp),
                )
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    0.0f to backgroundColor.copy(alpha = 0.36f),
                                    0.52f to backgroundColor.copy(alpha = 0.84f),
                                    1.0f to backgroundColor,
                                ),
                            ),
                )
            } else {
                Box(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .background(
                                Brush.verticalGradient(
                                    colors = listOf(fallbackContainerColor, backgroundColor),
                                ),
                            ),
                )
            }
        }

        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(
                        start = screenHorizontalPadding,
                        top = topContentPadding,
                        end = screenHorizontalPadding,
                        bottom = 16.dp,
                    ),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            detail.cover?.let { cover ->
                Surface(
                    shadowElevation = 10.dp,
                    shape = HeroCoverCornerShape,
                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                    modifier =
                        Modifier
                            .width(coverWidth)
                            .aspectRatio(2f / 3f),
                ) {
                    NetworkImage(
                        model = cover,
                        contentDescription = detail.title,
                        contentScale = ContentScale.Crop,
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .clickable {
                                    navigate(
                                        Route.Media.RawMedia(
                                            medias = persistentListOf(cover),
                                            index = 0,
                                            preview = cover.previewUrl,
                                        ),
                                    )
                                },
                    )
                }
            }

            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = detail.title,
                    style =
                        if (isWideInspector) {
                            MaterialTheme.typography.headlineSmallEmphasized
                        } else {
                            MaterialTheme.typography.headlineMediumEmphasized
                        },
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                )
                firstAltTitle?.let { alt ->
                    Text(
                        text = alt,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    if (authorProfile != null) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier =
                                Modifier
                                    .clip(CircleShape)
                                    .clickable {
                                        navigate(Route.Profile.User(detail.accountType, authorProfile.key))
                                    },
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(start = 4.dp, end = 10.dp, top = 3.dp, bottom = 3.dp),
                            ) {
                                AvatarComponent(
                                    data = authorProfile.avatar,
                                    size = scaledAvatarSize(AvatarScaleRole.InlineMedium),
                                )
                                RichText(
                                    text = authorProfile.name,
                                    textStyle = MaterialTheme.typography.labelLargeEmphasized,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                FAIcon(
                                    imageVector = FontAwesomeIcons.Solid.ChevronRight,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.72f),
                                    modifier = Modifier.size(10.dp),
                                )
                            }
                        }
                    } else if (creatorNames.isNotBlank()) {
                        Text(
                            text = creatorNames,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    detail.status?.let { status ->
                        MangaExpressiveStatusBadge(status = status)
                    }

                    val hasUpdatedAt = detail.updatedAt != null
                    if (hasUpdatedAt || readProgress.shouldDisplay) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            detail.updatedAt?.let { updated ->
                                DateTimeText(
                                    data = updated,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (hasUpdatedAt && readProgress.shouldDisplay) {
                                Text(
                                    text = "·",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (readProgress.shouldDisplay) {
                                Text(
                                    text =
                                        stringResource(
                                            R.string.manga_detail_read_progress,
                                            readProgress.readCount,
                                            readProgress.totalCount,
                                        ),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }

            if (primaryReadTarget != null || showsBookmarkFallback) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    primaryReadTarget?.let { target ->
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
                            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                            modifier =
                                Modifier
                                    .weight(1f)
                                    .heightIn(min = ButtonDefaults.MediumContainerHeight)
                                    .then(
                                        if (onPrimaryReadCtaBoundsBottom != null) {
                                            Modifier.onGloballyPositioned { coordinates ->
                                                onPrimaryReadCtaBoundsBottom(coordinates.boundsInWindow().bottom)
                                            }
                                        } else {
                                            Modifier
                                        },
                                    ).testTag("manga_primary_read_cta"),
                        ) {
                            FAIcon(
                                imageVector = FontAwesomeIcons.Solid.BookOpen,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text =
                                    when {
                                        target.isContinue -> {
                                            stringResource(R.string.manga_detail_continue_chapter, target.chapterTitle)
                                        }

                                        target.isSingleChapterWork -> {
                                            stringResource(R.string.manga_detail_read)
                                        }

                                        else -> {
                                            stringResource(R.string.manga_detail_start_chapter, target.chapterTitle)
                                        }
                                    },
                                style = MaterialTheme.typography.labelLargeEmphasized,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    } ?: Spacer(Modifier.weight(1f))

                    if (showsBookmarkFallback) {
                        val isBookmarkEnabled = detail.bookmarkAction != ClickEvent.Noop
                        FilledTonalIconButton(
                            onClick = {
                                detail.onBookmark.invoke(ClickContext(uriHandler::openUri))
                            },
                            enabled = isBookmarkEnabled,
                            shapes = IconButtonDefaults.shapes(),
                            colors =
                                IconButtonDefaults.filledTonalIconButtonColors(
                                    containerColor =
                                        if (detail.isBookmarked) {
                                            MaterialTheme.colorScheme.secondaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.surfaceContainerHighest
                                        },
                                    contentColor =
                                        if (detail.isBookmarked) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurfaceVariant
                                        },
                                ),
                            modifier =
                                Modifier
                                    .size(ButtonDefaults.MediumContainerHeight)
                                    .testTag("manga_cta_bookmark_fallback"),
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
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }
            }

            if (visibleActions.isNotEmpty()) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    border = mangaPureHairlineBorder(pureColorMode),
                ) {
                    MangaActionsMenu(
                        actions = visibleActions,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun MangaExpressiveStatusBadge(status: UiMangaStatus) {
    val label =
        stringResource(
            when (status) {
                UiMangaStatus.Ongoing -> R.string.manga_status_ongoing
                UiMangaStatus.Completed -> R.string.manga_status_completed
                UiMangaStatus.Hiatus -> R.string.manga_status_hiatus
                UiMangaStatus.Cancelled -> R.string.manga_status_cancelled
            },
        )
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmallEmphasized,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
internal fun MangaExpressiveSynopsisAndTagsCard(
    detail: UiMangaDetail,
    translation: MangaTranslatePresenter.State?,
    modifier: Modifier = Modifier,
) {
    val pureColorMode = LocalGlobalAppearance.current.pureColorMode
    Surface(
        shape = SynopsisCardCornerShape,
        color =
            if (pureColorMode) {
                MaterialTheme.colorScheme.surface
            } else {
                MaterialTheme.colorScheme.surfaceContainerLow
            },
        border = mangaPureHairlineBorder(pureColorMode),
        modifier =
            modifier
                .fillMaxWidth()
                .testTag("manga_synopsis_tags_card"),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val translationBar = translation?.translationBar
            val synopsisContent = detail.content?.takeIf { detail.hasRenderableSynopsis() }
            if (translationBar != null || synopsisContent != null) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    translationBar?.let { bar ->
                        TranslationBar(
                            state = bar,
                            onClick = translation::onTranslationBarClick,
                        )
                    }
                    synopsisContent?.let { content ->
                        MangaExpressiveCollapsibleSynopsis(content = content)
                    }
                }
            }
            MangaExpressiveExpandedTagGroups(
                tagGroups = detail.tagGroups,
                pureColorMode = pureColorMode,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun MangaExpressiveCollapsibleSynopsis(content: UiRichText) {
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
        modifier =
            Modifier
                .fillMaxWidth()
                .animateContentSize(animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec()),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        RichText(
            text = displayedText,
            textStyle = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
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
            val toggleDescription = stringResource(if (expanded) R.string.expanded else R.string.collapsed)
            Box(
                modifier = Modifier.fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier =
                        Modifier
                            .defaultMinSize(minWidth = 64.dp, minHeight = 48.dp)
                            .clip(CircleShape)
                            .clickable(
                                role = Role.Button,
                                onClickLabel = toggleDescription,
                            ) { expanded = !expanded }
                            .testTag("manga_synopsis_toggle"),
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            FAIcon(
                                imageVector =
                                    if (expanded) {
                                        FontAwesomeIcons.Solid.ChevronUp
                                    } else {
                                        FontAwesomeIcons.Solid.ChevronDown
                                    },
                                contentDescription = toggleDescription,
                                modifier = Modifier.size(14.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MangaExpressiveExpandedTagGroups(
    tagGroups: ImmutableList<UiMangaTagGroup>,
    pureColorMode: Boolean,
    modifier: Modifier = Modifier,
) {
    val nonEmptyGroups = remember(tagGroups) { tagGroups.filter { it.tags.isNotEmpty() } }
    if (nonEmptyGroups.isEmpty()) return

    val uriHandler = LocalUriHandler.current
    val chipContainerColor =
        if (pureColorMode) {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        }
    val chipBorder = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        nonEmptyGroups.forEach { group ->
            val groupTitle = group.title?.resolveText()?.takeIf { it.isNotBlank() }
            if (groupTitle == null) {
                MangaExpressiveTagChipsFlowRow(
                    group = group,
                    chipContainerColor = chipContainerColor,
                    chipBorder = chipBorder,
                    onTagClick = { tag -> tag.onClicked.invoke(ClickContext(uriHandler::openUri)) },
                )
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Text(
                        text = groupTitle,
                        style = MaterialTheme.typography.labelMediumEmphasized,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier =
                            Modifier
                                .widthIn(min = 48.dp)
                                .padding(top = 6.dp),
                    )
                    MangaExpressiveTagChipsFlowRow(
                        group = group,
                        chipContainerColor = chipContainerColor,
                        chipBorder = chipBorder,
                        onTagClick = { tag -> tag.onClicked.invoke(ClickContext(uriHandler::openUri)) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MangaExpressiveTagChipsFlowRow(
    group: UiMangaTagGroup,
    chipContainerColor: Color,
    chipBorder: BorderStroke,
    onTagClick: (UiMangaTag) -> Unit,
    modifier: Modifier = Modifier,
) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        group.tags.forEach { tag ->
            val clickable = tag.clickEvent != ClickEvent.Noop
            Surface(
                shape = CircleShape,
                color = chipContainerColor,
                contentColor = MaterialTheme.colorScheme.onSurface,
                border = chipBorder,
                modifier =
                    Modifier
                        .clip(CircleShape)
                        .let { base ->
                            if (clickable) {
                                base.clickable { onTagClick(tag) }
                            } else {
                                base
                            }
                        }.testTag("manga_tag_${group.id}_${tag.name}"),
            ) {
                Text(
                    text = tag.name,
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
        }
    }
}

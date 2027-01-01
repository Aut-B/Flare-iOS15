package dev.dimension.flare.ui.component.status

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.dimension.flare.data.model.AvatarShape
import dev.dimension.flare.data.model.GalleryContentDisplay
import dev.dimension.flare.data.model.TimelineDisplayMode
import dev.dimension.flare.data.model.VideoAutoplay
import dev.dimension.flare.data.model.appearance.TimelineAppearance
import dev.dimension.flare.ui.component.AvatarComponent
import dev.dimension.flare.ui.component.AvatarScaleRole
import dev.dimension.flare.ui.component.BilingualDivider
import dev.dimension.flare.ui.component.BilingualTextDefaults
import dev.dimension.flare.ui.component.LocalPostLineSpacing
import dev.dimension.flare.ui.component.LocalTimelineAppearance
import dev.dimension.flare.ui.component.NetworkImage
import dev.dimension.flare.ui.component.RichText
import dev.dimension.flare.ui.component.asBilingualOriginal
import dev.dimension.flare.ui.component.placeholder
import dev.dimension.flare.ui.component.platform.PlatformText
import dev.dimension.flare.ui.component.scaledAvatarSize
import dev.dimension.flare.ui.model.ClickContext
import dev.dimension.flare.ui.model.TranslationDisplayState
import dev.dimension.flare.ui.model.UiMedia
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.render.UiRichText
import dev.dimension.flare.ui.strings.ComposeUiString
import dev.dimension.flare.ui.strings.composeString
import dev.dimension.flare.ui.theme.PlatformTheme

private val GalleryTileShape = RoundedCornerShape(12.dp)
private const val GALLERY_TEXT_MAX_LINES = 5
private const val GALLERY_MEDIA_TEXT_MAX_LINES = 2
private const val GALLERY_FEED_TITLE_MAX_LINES = 2
private const val GALLERY_FEED_DESC_MAX_LINES = 3
internal const val GALLERY_LOADING_PLACEHOLDER_COUNT = 12
private val GALLERY_PLACEHOLDER_ASPECT_RATIOS = floatArrayOf(0.78f, 1.15f, 0.95f, 1.30f, 0.85f, 1.05f, 0.72f, 1.20f)
private val GALLERY_PLACEHOLDER_NAME_FRACTIONS = floatArrayOf(0.55f, 0.45f, 0.65f, 0.50f, 0.60f, 0.48f, 0.62f, 0.52f)
private val GALLERY_PLACEHOLDER_CAPTION_LINES = intArrayOf(2, 1, 2, 2, 1, 2, 1, 2)

private fun normalizedPlaceholderIndex(
    variant: Int,
    size: Int,
): Int = ((variant % size) + size) % size

internal fun galleryPlaceholderAspectRatio(variant: Int): Float =
    GALLERY_PLACEHOLDER_ASPECT_RATIOS[normalizedPlaceholderIndex(variant, GALLERY_PLACEHOLDER_ASPECT_RATIOS.size)]

internal fun galleryPlaceholderNameFraction(variant: Int): Float =
    GALLERY_PLACEHOLDER_NAME_FRACTIONS[normalizedPlaceholderIndex(variant, GALLERY_PLACEHOLDER_NAME_FRACTIONS.size)]

internal fun galleryPlaceholderCaptionLineCount(
    variant: Int,
    showMedia: Boolean,
): Int = if (showMedia) GALLERY_PLACEHOLDER_CAPTION_LINES[normalizedPlaceholderIndex(variant, GALLERY_PLACEHOLDER_CAPTION_LINES.size)] else 3

internal fun resolveGalleryPostTextContent(
    post: UiTimelineV2.Post,
    appearance: TimelineAppearance,
): List<UiRichText> {
    val isTranslated = post.translationDisplayState == TranslationDisplayState.Translated
    val showOriginal = appearance.aiConfig.showOriginalWithTranslation
    val bodyTexts =
        post.content
            .visiblePostText(translated = isTranslated, showOriginal = showOriginal)
            .filter { !it.isEmpty }
    val cwTexts =
        post.contentWarning
            ?.visiblePostText(translated = isTranslated, showOriginal = showOriginal)
            ?.filter { !it.isEmpty }
            .orEmpty()
    return if (cwTexts.isNotEmpty() && (!appearance.expandContentWarning || bodyTexts.isEmpty())) {
        cwTexts
    } else {
        bodyTexts
    }
}

@Composable
public fun GalleryTimelineItem(
    item: UiTimelineV2?,
    modifier: Modifier = Modifier,
    placeholderVariant: Int = 0,
) {
    when (item) {
        is UiTimelineV2.Post -> {
            GalleryPostTile(post = item, modifier = modifier)
        }

        is UiTimelineV2.TimelinePostItem -> {
            GalleryPostTile(post = item.displayPost, modifier = modifier)
        }

        is UiTimelineV2.Feed -> {
            GalleryFeedTile(feed = item, modifier = modifier)
        }

        null -> {
            GalleryPlaceholderTile(variant = placeholderVariant, modifier = modifier)
        }

        else -> {
            // Unsupported types in gallery mode — fall back to the regular renderer inside the tile.
            Box(
                modifier =
                    modifier
                        .fillMaxWidth()
                        .clip(GalleryTileShape)
                        .background(PlatformTheme.colorScheme.card),
            ) {
                CompositionLocalProvider(LocalEffectiveTimelineDisplayMode provides TimelineDisplayMode.Gallery) {
                    StatusItem(item = item)
                }
            }
        }
    }
}

@Composable
private fun GalleryPostTile(
    post: UiTimelineV2.Post,
    modifier: Modifier = Modifier,
) = CompositionLocalProvider(
    LocalStatusBackgroundColor provides
        PlatformTheme.colorScheme.card.compositeOver(LocalStatusBackgroundColor.current ?: PlatformTheme.colorScheme.background),
) {
    val uriHandler = LocalUriHandler.current
    val appearance = LocalTimelineAppearance.current
    var isMenuExpanded by remember(post.itemKey) { mutableStateOf(false) }
    val hasMedia = post.images.isNotEmpty() && appearance.showMedia
    val showText = !hasMedia || appearance.galleryContentDisplay.resolve(post.preferredShowGalleryContent)
    TimelineMediaMenuBox(
        expanded = isMenuExpanded,
        onExpandedChange = { isMenuExpanded = it },
        onClick = {
            post.onClicked.invoke(
                ClickContext(launcher = { uriHandler.openUri(it) }),
            )
        },
        modifier =
            modifier
                .fillMaxWidth()
                .clip(GalleryTileShape)
                .background(PlatformTheme.colorScheme.card),
        menu = {
            StatusActionsDropdownMenu(
                items = post.actions,
                expanded = isMenuExpanded,
                onDismissRequest = { isMenuExpanded = false },
            )
        },
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (hasMedia) {
                val firstMedia = post.images.first()
                CompositionLocalProvider(
                    LocalTimelineAppearance provides
                        appearance.copy(videoAutoplay = VideoAutoplay.NEVER),
                ) {
                    TimelineMediaMenuBox(
                        expanded = isMenuExpanded,
                        onExpandedChange = { isMenuExpanded = it },
                        onClick = {
                            post.openMedia(
                                index = 0,
                                launcher = uriHandler::openUri,
                            )
                        },
                        modifier = Modifier.fillMaxWidth(),
                        menu = {},
                    ) {
                        MediaItem(
                            media = firstMedia,
                            keepAspectRatio = true,
                        )
                    }
                }
            }
            if (showText) {
                val nonEmptyContent = resolveGalleryPostTextContent(post, appearance)
                if (nonEmptyContent.isNotEmpty()) {
                    val isBilingual = nonEmptyContent.size > 1
                    Column(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .padding(
                                    start = StatusComponentDefaults.horizontalPadding,
                                    end = StatusComponentDefaults.horizontalPadding,
                                    top = 8.dp,
                                    bottom = if (hasMedia) 4.dp else 8.dp,
                                ),
                        verticalArrangement = Arrangement.spacedBy(if (isBilingual) BilingualTextDefaults.Spacing else 4.dp),
                    ) {
                        nonEmptyContent.forEachIndexed { index, content ->
                            val isOriginalInBilingual = isBilingual && index == 0
                            RichText(
                                text = content,
                                textStyle =
                                    if (isOriginalInBilingual) {
                                        PlatformTheme.typography.postBody.asBilingualOriginal()
                                    } else {
                                        PlatformTheme.typography.postBody
                                    },
                                color =
                                    if (isOriginalInBilingual) {
                                        StatusComponentDefaults.secondaryColor
                                    } else {
                                        StatusComponentDefaults.contentColor
                                    },
                                modifier = Modifier.fillMaxWidth(),
                                maxLines = if (hasMedia) GALLERY_MEDIA_TEXT_MAX_LINES else GALLERY_TEXT_MAX_LINES,
                                postLineSpacing = LocalPostLineSpacing.current,
                            )
                            if (isOriginalInBilingual) {
                                BilingualDivider()
                            }
                        }
                    }
                }
            }
            post.user?.let { user ->
                GalleryAuthorRow(
                    avatar = user.avatar,
                    name = user.name,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(
                                start = StatusComponentDefaults.horizontalPadding,
                                end = StatusComponentDefaults.horizontalPadding,
                                top = 4.dp,
                                bottom = 8.dp,
                            ),
                )
            }
        }
    }
}

@Composable
private fun GalleryFeedTile(
    feed: UiTimelineV2.Feed,
    modifier: Modifier = Modifier,
) = CompositionLocalProvider(
    LocalStatusBackgroundColor provides
        PlatformTheme.colorScheme.card.compositeOver(LocalStatusBackgroundColor.current ?: PlatformTheme.colorScheme.background),
) {
    val uriHandler = LocalUriHandler.current
    val appearance = LocalTimelineAppearance.current
    val openArticleLabel = composeString(ComposeUiString.feed_open_article)
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(GalleryTileShape)
                .background(PlatformTheme.colorScheme.card)
                .clickable(onClickLabel = openArticleLabel) {
                    feed.onClicked.invoke(
                        ClickContext(launcher = { uriHandler.openUri(it) }),
                    )
                },
    ) {
        val media = feed.media
        val hasMedia = media != null && appearance.showMedia
        val showText = !hasMedia || appearance.galleryContentDisplay.resolve(feed.preferredShowGalleryContent)
        val showOriginal = appearance.aiConfig.showOriginalWithTranslation
        val titleParts = feed.visibleTitleParts(showOriginal).filter { it.isNotBlank() }
        val descriptionParts = feed.visibleDescriptionParts(showOriginal).filter { it.isNotBlank() }
        if (hasMedia) {
            MediaItem(
                media = media,
                modifier = Modifier.fillMaxWidth(),
                keepAspectRatio = true,
            )
        }
        if (hasMedia && showText) {
            if (titleParts.isNotEmpty() || descriptionParts.isNotEmpty()) {
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(
                                start = StatusComponentDefaults.horizontalPadding,
                                end = StatusComponentDefaults.horizontalPadding,
                                top = 8.dp,
                                bottom = 4.dp,
                            ),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (titleParts.isNotEmpty()) {
                        GalleryFeedTitle(
                            titleParts = titleParts,
                            maxLines = GALLERY_FEED_TITLE_MAX_LINES,
                        )
                    } else {
                        GalleryFeedDescription(
                            descriptionParts = descriptionParts,
                            maxLines = GALLERY_MEDIA_TEXT_MAX_LINES,
                        )
                    }
                }
            }
        } else if (!hasMedia && (titleParts.isNotEmpty() || descriptionParts.isNotEmpty())) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = StatusComponentDefaults.horizontalPadding,
                            vertical = 8.dp,
                        ),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                GalleryFeedTitle(
                    titleParts = titleParts,
                    maxLines = GALLERY_FEED_TITLE_MAX_LINES,
                )
                GalleryFeedDescription(
                    descriptionParts = descriptionParts,
                    maxLines = GALLERY_FEED_DESC_MAX_LINES,
                )
            }
        }
        GallerySourceRow(
            icon = feed.source.media,
            name = feed.source.name,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(
                        start = StatusComponentDefaults.horizontalPadding,
                        end = StatusComponentDefaults.horizontalPadding,
                        top = 4.dp,
                        bottom = 8.dp,
                    ),
        )
    }
}

@Composable
private fun GalleryFeedTitle(
    titleParts: List<String>,
    maxLines: Int,
) {
    if (titleParts.size > 1) {
        Column(verticalArrangement = Arrangement.spacedBy(BilingualTextDefaults.Spacing)) {
            PlatformText(
                text = titleParts[0],
                style = PlatformTheme.typography.title.asBilingualOriginal(),
                color = StatusComponentDefaults.secondaryColor,
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis,
            )
            BilingualDivider()
            PlatformText(
                text = titleParts[1],
                style = PlatformTheme.typography.title,
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis,
            )
        }
    } else {
        titleParts.firstOrNull()?.let { title ->
            PlatformText(
                text = title,
                style = PlatformTheme.typography.title,
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun GalleryFeedDescription(
    descriptionParts: List<String>,
    maxLines: Int,
) {
    if (descriptionParts.size > 1) {
        val originalDescColor =
            StatusComponentDefaults.secondaryColor.let { base ->
                base.copy(alpha = base.alpha * 0.72f)
            }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            PlatformText(
                text = descriptionParts[0],
                style = PlatformTheme.typography.caption.asBilingualOriginal(),
                color = originalDescColor,
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis,
            )
            BilingualDivider()
            PlatformText(
                text = descriptionParts[1],
                style = PlatformTheme.typography.caption,
                color = PlatformTheme.colorScheme.caption,
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis,
            )
        }
    } else {
        descriptionParts.firstOrNull()?.let { description ->
            PlatformText(
                text = description,
                style = PlatformTheme.typography.caption,
                color = PlatformTheme.colorScheme.caption,
                maxLines = maxLines,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun galleryAuthorTextStyle(): TextStyle {
    val postBody = PlatformTheme.typography.postBody
    val fontSize = (postBody.fontSize.value - 2).coerceAtLeast(1f).sp
    val lineHeight =
        if (postBody.lineHeight.isSp) {
            (postBody.lineHeight.value - 2).coerceAtLeast(fontSize.value).sp
        } else {
            postBody.lineHeight
        }
    return postBody.copy(
        fontSize = fontSize,
        lineHeight = lineHeight,
    )
}

@Composable
private fun GalleryAuthorRow(
    avatar: UiMedia.Image?,
    name: UiRichText,
    modifier: Modifier = Modifier,
) {
    val avatarSize = scaledAvatarSize(AvatarScaleRole.Inline)
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AvatarComponent(
            data = avatar,
            size = avatarSize,
        )
        Spacer(modifier = Modifier.width(6.dp))
        RichText(
            text = name,
            textStyle = galleryAuthorTextStyle(),
            color = StatusComponentDefaults.secondaryColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun GallerySourceRow(
    icon: UiMedia.Image?,
    name: String,
    modifier: Modifier = Modifier,
) {
    val iconSize = scaledAvatarSize(AvatarScaleRole.Inline)
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            NetworkImage(
                model = icon,
                contentDescription = null,
                modifier =
                    Modifier
                        .size(iconSize)
                        .clip(RoundedCornerShape(4.dp)),
            )
            Spacer(modifier = Modifier.width(6.dp))
        }
        PlatformText(
            text = name,
            style = galleryAuthorTextStyle(),
            color = StatusComponentDefaults.secondaryColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun GalleryPlaceholderTile(
    variant: Int,
    modifier: Modifier = Modifier,
) {
    val appearance = LocalTimelineAppearance.current
    val density = LocalDensity.current
    val showMedia = appearance.showMedia
    val showCaption = !showMedia || appearance.galleryContentDisplay == GalleryContentDisplay.Show
    val avatarSize = scaledAvatarSize(AvatarScaleRole.Inline)
    val avatarClipShape =
        when (appearance.avatarShape) {
            AvatarShape.CIRCLE -> CircleShape
            AvatarShape.SQUARE -> RoundedCornerShape(4.dp)
        }
    val postBodySize = PlatformTheme.typography.postBody.fontSize
    val bodyBarHeight =
        if (postBodySize.isSp) {
            with(density) { (postBodySize * 0.85f).toDp() }
        } else {
            14.dp
        }
    val authorFontSize = galleryAuthorTextStyle().fontSize
    val authorBarHeight =
        if (authorFontSize.isSp) {
            with(density) { (authorFontSize * 0.78f).toDp() }
        } else {
            11.dp
        }
    val captionLines = galleryPlaceholderCaptionLineCount(variant = variant, showMedia = showMedia)
    val nameFraction = galleryPlaceholderNameFraction(variant)
    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(GalleryTileShape)
                .background(PlatformTheme.colorScheme.card),
    ) {
        if (showMedia) {
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .aspectRatio(galleryPlaceholderAspectRatio(variant))
                        .placeholder(visible = true, shape = RectangleShape),
            )
        }
        if (showCaption) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(
                            start = StatusComponentDefaults.horizontalPadding,
                            end = StatusComponentDefaults.horizontalPadding,
                            top = 8.dp,
                            bottom = if (showMedia) 4.dp else 8.dp,
                        ),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                repeat(captionLines) { lineIndex ->
                    val widthFraction =
                        when {
                            lineIndex == 0 -> 1f
                            lineIndex == captionLines - 1 -> 0.68f
                            else -> 0.92f
                        }
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth(widthFraction)
                                .height(bodyBarHeight)
                                .placeholder(true),
                    )
                }
            }
        }
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(
                        start = StatusComponentDefaults.horizontalPadding,
                        end = StatusComponentDefaults.horizontalPadding,
                        top = 4.dp,
                        bottom = 8.dp,
                    ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier =
                    Modifier
                        .size(avatarSize)
                        .clip(avatarClipShape)
                        .placeholder(visible = true, shape = avatarClipShape),
            )
            Spacer(modifier = Modifier.width(6.dp))
            Box(modifier = Modifier.weight(1f)) {
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth(nameFraction)
                            .height(authorBarHeight)
                            .placeholder(true),
                )
            }
        }
    }
}

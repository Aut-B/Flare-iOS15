package dev.dimension.flare.ui.component.status

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.ZeroCornerSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.layout
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateMeasurement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import compose.icons.FontAwesomeIcons
import compose.icons.fontawesomeicons.Solid
import compose.icons.fontawesomeicons.solid.CirclePlay
import compose.icons.fontawesomeicons.solid.Copy
import compose.icons.fontawesomeicons.solid.Download
import compose.icons.fontawesomeicons.solid.EyeSlash
import compose.icons.fontawesomeicons.solid.ShareNodes
import dev.dimension.flare.common.SystemUtils
import dev.dimension.flare.data.model.PostMediaLayout
import dev.dimension.flare.data.model.TimelineDisplayMode
import dev.dimension.flare.data.model.VideoAutoplay
import dev.dimension.flare.ui.component.AdaptiveGrid
import dev.dimension.flare.ui.component.AdaptiveGridOverflow
import dev.dimension.flare.ui.component.AudioPlayer
import dev.dimension.flare.ui.component.FAIcon
import dev.dimension.flare.ui.component.FlareDividerDefaults
import dev.dimension.flare.ui.component.LocalTimelineAppearance
import dev.dimension.flare.ui.component.LocalTimelineCarouselItem
import dev.dimension.flare.ui.component.LocalTimelinePlayback
import dev.dimension.flare.ui.component.MediaVideoBadge
import dev.dimension.flare.ui.component.NetworkImage
import dev.dimension.flare.ui.component.TimelineCarouselItem
import dev.dimension.flare.ui.component.UgoiraPlayer
import dev.dimension.flare.ui.component.ViewBox
import dev.dimension.flare.ui.component.accessibleDescription
import dev.dimension.flare.ui.component.mediaBadgePadding
import dev.dimension.flare.ui.component.platform.LocalWifiState
import dev.dimension.flare.ui.component.platform.PlatformCircularProgressIndicator
import dev.dimension.flare.ui.component.platform.PlatformDropdownMenu
import dev.dimension.flare.ui.component.platform.PlatformDropdownMenuItem
import dev.dimension.flare.ui.component.platform.PlatformDropdownMenuScope
import dev.dimension.flare.ui.component.platform.PlatformFlyoutContainer
import dev.dimension.flare.ui.component.platform.PlatformIconButton
import dev.dimension.flare.ui.component.platform.PlatformText
import dev.dimension.flare.ui.component.platform.PlatformVideoPlayer
import dev.dimension.flare.ui.humanizer.humanize
import dev.dimension.flare.ui.model.TimelineCarouselLayout
import dev.dimension.flare.ui.model.TimelineCarouselLayoutSpec
import dev.dimension.flare.ui.model.TimelineSingleMediaLayout
import dev.dimension.flare.ui.model.UiMedia
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.route.DeeplinkRoute
import dev.dimension.flare.ui.route.toUri
import dev.dimension.flare.ui.strings.ComposeUiString
import dev.dimension.flare.ui.strings.composeString
import dev.dimension.flare.ui.theme.PlatformTheme
import kotlinx.collections.immutable.ImmutableList
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds

@Composable
internal fun StatusMediaComponent(
    post: UiTimelineV2.Post,
    data: ImmutableList<UiMedia>,
    onMediaClick: (Int) -> Unit,
    sensitive: Boolean,
    shape: Shape,
    allowCarousel: Boolean = false,
    carouselLeadingPadding: Dp = 0.dp,
    carouselTrailingPadding: Dp = 0.dp,
    modifier: Modifier = Modifier,
) {
    val appearanceSettings = LocalTimelineAppearance.current
    val singleExpandedMedia =
        data.singleOrNull()?.takeIf {
            post.images.size == 1 && appearanceSettings.expandMediaSize && appearanceSettings.limitSingleMediaHeight && it !is UiMedia.Audio
        }
    val singleMediaRatio =
        singleExpandedMedia?.let {
            TimelineSingleMediaLayout.aspectRatio(it.carouselAspectRatio, cropTallMedia = it !is UiMedia.Video)
        } ?: 1f
    val singleMediaMaxHeight =
        if (singleExpandedMedia != null) {
            val viewportHeight =
                with(LocalDensity.current) {
                    LocalWindowInfo.current.containerSize.height
                        .toDp()
                        .value
                }
            TimelineSingleMediaLayout.maximumHeight(viewportHeight).dp
        } else {
            null
        }
    var hideSensitive by remember(appearanceSettings.showSensitiveContent) {
        mutableStateOf(sensitive && !appearanceSettings.showSensitiveContent)
    }
    val showSensitiveButton = sensitive && !appearanceSettings.showSensitiveContent
    val usesCarousel =
        allowCarousel &&
            appearanceSettings.mediaLayout.resolve(post.preferredMediaLayout) == PostMediaLayout.Carousel &&
            data.size > 1
    val visibleGridCount = if (appearanceSettings.limitMediaGridToNine) minOf(data.size, 9) else data.size
    val carouselState = if (usesCarousel) rememberLazyListState() else null
    val carouselId = remember(post.statusKey) { Any() }
    val playback = LocalTimelinePlayback.current
    var selectedIndex by remember(post.statusKey) { mutableStateOf(0) }
    val mediaUrls = remember(data) { data.map { it.url } }
    val openMedia: (Int) -> Unit = { index ->
        playback?.selectMedia(carouselId, index, userInitiated = true)
        onMediaClick(index)
    }
    DisposableEffect(playback, carouselId, mediaUrls, carouselState) {
        playback?.mediaSelections?.register(carouselId, mediaUrls) { index ->
            selectedIndex = index
            playback.selectMedia(carouselId, index, userInitiated = false)
            carouselState?.requestScrollToItem(index)
        }
        onDispose { playback?.mediaSelections?.remove(carouselId) }
    }
    val mediaContentModifier =
        Modifier.let {
            if (hideSensitive && SystemUtils.isBlurSupported) {
                it.blur(32.dp)
            } else {
                it
            }
        }
    val showSensitiveMediaLabel = composeString(ComposeUiString.show_sensitive_media)
    val hideSensitiveMediaLabel = composeString(ComposeUiString.hide_sensitive_media)
    Box(
        modifier =
            if (usesCarousel) {
                modifier.expandHorizontally(
                    leading = carouselLeadingPadding,
                    trailing = carouselTrailingPadding,
                )
            } else {
                modifier.clip(shape)
            },
    ) {
        if (carouselState != null) {
            LaunchedEffect(carouselState, playback, carouselId) {
                var interacted = false
                snapshotFlow { carouselState.isScrollInProgress }.distinctUntilChanged().collect { scrolling ->
                    if (scrolling) interacted = true
                    if (!scrolling && interacted) {
                        val layout = carouselState.layoutInfo
                        val center = (layout.viewportStartOffset + layout.viewportEndOffset) / 2f
                        val closest = layout.visibleItemsInfo.minByOrNull { abs(it.offset + it.size / 2f - center) }
                        val current = layout.visibleItemsInfo.firstOrNull { it.index == selectedIndex }
                        if (closest != null && (
                                current == null ||
                                    abs(current.offset + current.size / 2f - center) > abs(closest.offset + closest.size / 2f - center) + 2f
                            )
                        ) {
                            selectedIndex = closest.index
                        }
                    }
                    playback?.setScrolling(source = carouselId, scrolling = scrolling, vertical = false)
                }
            }
            DisposableEffect(playback, carouselId) {
                onDispose { playback?.setScrolling(source = carouselId, scrolling = false, vertical = false) }
            }
            val firstAspectRatio = data[0].carouselAspectRatio
            val secondAspectRatio = data[1].carouselAspectRatio
            val layoutSpec =
                remember(data.size, firstAspectRatio, secondAspectRatio) {
                    TimelineCarouselLayout.spec(data.size, firstAspectRatio, secondAspectRatio)
                }
            StatusMediaCarousel(
                state = carouselState,
                layoutSpec = layoutSpec,
                itemCount = data.size,
                itemAspectRatio = { data[it].timelineAspectRatio },
                leadingPadding = carouselLeadingPadding,
                trailingPadding = carouselTrailingPadding,
                modifier = mediaContentModifier,
            ) { index, itemModifier ->
                CompositionLocalProvider(
                    LocalTimelineCarouselItem provides TimelineCarouselItem(carouselId, index, index == selectedIndex),
                ) {
                    StatusMediaItem(
                        post = post,
                        media = data[index],
                        mediaCount = data.size,
                        onMediaClick = { openMedia(index) },
                        hideSensitive = hideSensitive,
                        keepAspectRatio = false,
                        shape = shape,
                        fillContainer = true,
                        modifier = itemModifier.clip(shape),
                    )
                }
            }
        } else {
            AdaptiveGrid(
                itemCount = visibleGridCount,
                itemContent = { index ->
                    CompositionLocalProvider(
                        LocalTimelineCarouselItem provides TimelineCarouselItem(carouselId, index, selected = true, isCarousel = false),
                    ) {
                        StatusMediaItem(
                            post = post,
                            media = data[index],
                            mediaCount = data.size,
                            onMediaClick = { openMedia(index) },
                            hideSensitive = hideSensitive,
                            shape = shape.forGridMedia(index, visibleGridCount),
                            overflowCount = if (index == visibleGridCount - 1) data.size - visibleGridCount else 0,
                            keepAspectRatio = data.size == 1 && appearanceSettings.expandMediaSize && singleExpandedMedia == null,
                            fillContainer = singleExpandedMedia != null,
                            contentScale = if (singleExpandedMedia is UiMedia.Video) ContentScale.Fit else ContentScale.Crop,
                        )
                    }
                },
                maxItems = visibleGridCount,
                modifier = mediaContentModifier,
                expandedSize = appearanceSettings.expandMediaSize,
                singleMediaAspectRatio = singleMediaRatio,
                singleMediaMaxHeight = singleMediaMaxHeight,
            )
        }
        if (showSensitiveButton) {
            Box(
                modifier =
                    Modifier
                        .matchParentSize()
                        .let {
                            if (hideSensitive && !SystemUtils.isBlurSupported) {
                                it.background(PlatformTheme.colorScheme.outline)
                            } else {
                                it
                            }
                        }.let {
                            if (hideSensitive) {
                                it
                                    .clickable {
                                        hideSensitive = false
                                    }.semantics {
                                        contentDescription = showSensitiveMediaLabel
                                    }
                            } else {
                                it
                            }
                        },
            ) {
                AnimatedContent(
                    hideSensitive,
                    modifier =
                        Modifier
                            .matchParentSize(),
                    label = "StatusMediaComponent",
                ) {
                    Box(Modifier.fillMaxSize()) {
                        if (it) {
                            Box(
                                modifier =
                                    Modifier
                                        .align(Alignment.Center)
                                        .mediaBadgePadding(horizontal = 16.dp, vertical = 16.dp)
                                        .clip(PlatformTheme.shapes.medium)
                                        .background(PlatformTheme.colorScheme.card)
                                        .mediaBadgePadding(horizontal = 16.dp, vertical = 16.dp),
                            ) {
                                PlatformText(
                                    text = composeString(ComposeUiString.status_sensitive_media),
                                )
                            }
                        } else {
                            ViewBox(
                                stretch = false,
                                modifier =
                                    Modifier
                                        .align(Alignment.TopStart)
                                        .mediaBadgePadding(horizontal = 16.dp, vertical = 16.dp),
                            ) {
                                PlatformIconButton(
                                    onClick = { hideSensitive = true },
                                    modifier =
                                        Modifier
                                            .alpha(0.5f)
                                            .clip(PlatformTheme.shapes.medium)
                                            .background(PlatformTheme.colorScheme.card),
                                ) {
                                    FAIcon(
                                        imageVector = FontAwesomeIcons.Solid.EyeSlash,
                                        contentDescription = hideSensitiveMediaLabel,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun StatusMediaCarousel(
    state: LazyListState,
    layoutSpec: TimelineCarouselLayoutSpec,
    itemCount: Int,
    itemAspectRatio: (Int) -> Float,
    leadingPadding: Dp,
    trailingPadding: Dp,
    modifier: Modifier = Modifier,
    itemContent: @Composable (index: Int, modifier: Modifier) -> Unit,
) {
    val itemSizing = remember { CarouselItemSizing() }
    val horizontalInsets = (leadingPadding + trailingPadding).value

    LazyRow(
        state = state,
        modifier =
            modifier.fillMaxWidth().layout { measurable, constraints ->
                val viewportWidth = constraints.maxWidth.toDp().value
                val preferredHeight = layoutSpec.height(viewportWidth, horizontalInsets, CarouselItemSpacing.value)
                itemSizing.update(
                    isLookingAhead = isLookingAhead,
                    contentWidth = (viewportWidth - horizontalInsets).coerceAtLeast(0f),
                    preferredHeight = preferredHeight,
                )
                val height = constraints.constrainHeight(preferredHeight.dp.roundToPx())
                val row = measurable.measure(constraints.copy(minHeight = height, maxHeight = height))
                layout(row.width, row.height) { row.placeRelative(0, 0) }
            },
        contentPadding = PaddingValues(start = leadingPadding, end = trailingPadding),
        horizontalArrangement = Arrangement.spacedBy(CarouselItemSpacing),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items(count = itemCount) { index ->
            itemContent(
                index,
                Modifier.fillParentMaxHeight().then(CarouselItemWidthElement(itemSizing, layoutSpec, itemAspectRatio(index))),
            )
        }
    }
}

private class CarouselItemSizing {
    class Dimensions {
        var contentWidth = 0f
        var preferredHeight = 0f
    }

    val attachedItems = mutableSetOf<CarouselItemWidthNode>()
    private val current = Dimensions()
    private val lookahead = Dimensions()

    fun dimensions(isLookingAhead: Boolean): Dimensions = if (isLookingAhead) lookahead else current

    fun update(
        isLookingAhead: Boolean,
        contentWidth: Float,
        preferredHeight: Float,
    ) {
        val dimensions = dimensions(isLookingAhead)
        if (dimensions.contentWidth == contentWidth && dimensions.preferredHeight == preferredHeight) return
        dimensions.contentWidth = contentWidth
        dimensions.preferredHeight = preferredHeight
        // LazyRow can reuse item measurements when the row's clamped height stays the same.
        attachedItems.forEach { it.invalidateMeasurement() }
    }
}

private data class CarouselItemWidthElement(
    val sizing: CarouselItemSizing,
    val layoutSpec: TimelineCarouselLayoutSpec,
    val aspectRatio: Float,
) : ModifierNodeElement<CarouselItemWidthNode>() {
    override fun create(): CarouselItemWidthNode = CarouselItemWidthNode(this)

    override fun update(node: CarouselItemWidthNode) = node.update(this)

    override fun InspectorInfo.inspectableProperties() {
        name = "carouselItemWidth"
    }
}

private class CarouselItemWidthNode(
    private var item: CarouselItemWidthElement,
) : Modifier.Node(), LayoutModifierNode {
    fun update(item: CarouselItemWidthElement) {
        if (isAttached && this.item.sizing !== item.sizing) {
            this.item.sizing.attachedItems.remove(this)
            item.sizing.attachedItems.add(this)
        }
        this.item = item
    }

    override fun onAttach() {
        item.sizing.attachedItems.add(this)
    }

    override fun onDetach() {
        item.sizing.attachedItems.remove(this)
    }

    override fun MeasureScope.measure(
        measurable: Measurable,
        constraints: Constraints,
    ): MeasureResult {
        val (sizing, layoutSpec, aspectRatio) = item
        val dimensions = sizing.dimensions(isLookingAhead)
        val width =
            constraints.constrainWidth(layoutSpec.itemWidth(dimensions.contentWidth, dimensions.preferredHeight, aspectRatio).dp.roundToPx())
        val child = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
        return layout(child.width, child.height) { child.placeRelative(0, 0) }
    }
}

internal fun Modifier.expandHorizontally(
    leading: Dp,
    trailing: Dp,
): Modifier =
    layout { measurable, constraints ->
        if (!constraints.hasBoundedWidth) {
            val placeable = measurable.measure(constraints)
            layout(placeable.width, placeable.height) {
                placeable.placeRelative(0, 0)
            }
        } else {
            val leadingPx = leading.roundToPx()
            val trailingPx = trailing.roundToPx()
            val expandedWidth = constraints.maxWidth + leadingPx + trailingPx
            val placeable =
                measurable.measure(
                    constraints.copy(
                        minWidth = expandedWidth,
                        maxWidth = expandedWidth,
                    ),
                )
            layout(constraints.maxWidth, placeable.height) {
                placeable.placeRelative(-leadingPx, 0)
            }
        }
    }

private val CarouselItemSpacing = 4.dp

private val UiMedia.carouselAspectRatio: Float
    get() {
        val ratio =
            when (this) {
                is UiMedia.Image -> width / height
                is UiMedia.Video -> width / height
                is UiMedia.Gif -> width / height
                is UiMedia.Ugoira -> width / height
                is UiMedia.Audio -> 0f
            }
        return ratio.takeIf { it.isFinite() && it > 0f } ?: 0f
    }

private val UiMedia.timelineAspectRatio: Float
    get() = carouselAspectRatio.takeIf { it > 0f } ?: 1f

private fun Shape.forGridMedia(
    index: Int,
    count: Int,
): Shape {
    if (count == 1) return this
    val corners = this as? CornerBasedShape ?: return RectangleShape
    val topEndIndex = if (count <= 4) 1 else 2
    val bottomStartIndex =
        when (count) {
            2, 3 -> 0
            4 -> 2
            else -> (count - 1) / 3 * 3
        }
    return corners.copy(
        topStart = if (index == 0) corners.topStart else ZeroCornerSize,
        topEnd = if (index == topEndIndex) corners.topEnd else ZeroCornerSize,
        bottomStart = if (index == bottomStartIndex) corners.bottomStart else ZeroCornerSize,
        bottomEnd = if (index == count - 1) corners.bottomEnd else ZeroCornerSize,
    )
}

@Composable
private fun StatusMediaItem(
    post: UiTimelineV2.Post,
    media: UiMedia,
    mediaCount: Int,
    onMediaClick: () -> Unit,
    hideSensitive: Boolean,
    keepAspectRatio: Boolean,
    shape: Shape,
    modifier: Modifier = Modifier,
    overflowCount: Int = 0,
    fillContainer: Boolean = false,
    contentScale: ContentScale = ContentScale.Crop,
) {
    val uriHandler = LocalUriHandler.current
    val viewAltTextLabel = composeString(ComposeUiString.media_view_alt_text)
    val appearanceSettings = LocalTimelineAppearance.current
    val mediaActionConfig = LocalTimelineMediaActionConfig.current
    val borderColor =
        if (LocalEffectiveTimelineDisplayMode.current == TimelineDisplayMode.Gallery) {
            Color(0xFFB3B3B3)
        } else {
            FlareDividerDefaults.color
        }
    var isMenuExpanded by remember(media.url) {
        mutableStateOf(false)
    }
    Box(modifier = modifier.border(Dp.Hairline, borderColor, shape)) {
        CompositionLocalProvider(
            LocalTimelineAppearance provides
                appearanceSettings.copy(
                    videoAutoplay =
                        if (hideSensitive) {
                            VideoAutoplay.NEVER
                        } else {
                            appearanceSettings.videoAutoplay
                        },
                ),
        ) {
            val mediaModifier =
                Modifier
                    .let { if (fillContainer) it.fillMaxSize() else it }
                    .clipToBounds()
                    .pointerHoverIcon(PointerIcon.Hand)
            if (mediaActionConfig != null && !hideSensitive) {
                TimelineMediaMenuBox(
                    expanded = isMenuExpanded,
                    onExpandedChange = {
                        isMenuExpanded = it
                    },
                    onClick = {
                        onMediaClick()
                    },
                    modifier = mediaModifier,
                    menu = {
                        TimelineMediaDropdownMenu(
                            expanded = isMenuExpanded,
                            media = media,
                            showDownloadAll = mediaCount > 1,
                            mediaActionConfig = mediaActionConfig,
                            onDismissRequest = {
                                isMenuExpanded = false
                            },
                            onAction = { action ->
                                isMenuExpanded = false
                                mediaActionConfig.handler.handle(
                                    post = post,
                                    media = media,
                                    action = action,
                                )
                            },
                        )
                    },
                ) {
                    MediaItem(
                        media = media,
                        modifier = if (fillContainer) Modifier.fillMaxSize() else Modifier,
                        keepAspectRatio = keepAspectRatio,
                        contentScale = contentScale,
                    )
                }
            } else {
                MediaItem(
                    media = media,
                    modifier =
                        mediaModifier.clickable {
                            onMediaClick()
                        },
                    keepAspectRatio = keepAspectRatio,
                    contentScale = contentScale,
                )
            }
        }
        if (!media.description.isNullOrEmpty()) {
            PlatformFlyoutContainer(
                modifier = Modifier.align(Alignment.BottomEnd),
                content = { requestShowFlyout ->
                    PlatformText(
                        text = "ALT",
                        modifier =
                            Modifier
                                .pointerHoverIcon(PointerIcon.Hand)
                                .mediaBadgePadding(horizontal = 16.dp, vertical = 16.dp)
                                .background(
                                    color = Color.Black.copy(alpha = 0.75f),
                                    shape = PlatformTheme.shapes.medium,
                                ).mediaBadgePadding(
                                    horizontal = 8.dp,
                                    vertical = 2.dp,
                                ).clickable {
                                    if (!requestShowFlyout.invoke()) {
                                        media.description?.let {
                                            uriHandler.openUri(DeeplinkRoute.Status.AltText(it).toUri())
                                        }
                                    }
                                }.semantics {
                                    contentDescription = viewAltTextLabel
                                },
                        color = Color.White,
                    )
                },
                flyout = {
                    PlatformText(
                        text = media.description ?: "",
                        modifier =
                            Modifier
                                .padding(8.dp)
                                .widthIn(max = 240.dp),
                    )
                },
            )
        }
        if (overflowCount > 0) {
            AdaptiveGridOverflow(overflowCount, Modifier.matchParentSize())
        }
    }
}

@Composable
private fun TimelineMediaDropdownMenu(
    expanded: Boolean,
    media: UiMedia,
    showDownloadAll: Boolean,
    mediaActionConfig: TimelineMediaActionConfig,
    onDismissRequest: () -> Unit,
    onAction: (TimelineMediaMenuAction) -> Unit,
) {
    PlatformDropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
    ) {
        if (media !is UiMedia.Ugoira || mediaActionConfig.canSaveUgoira) {
            TimelineMediaMenuItem(
                label = composeString(ComposeUiString.media_menu_download),
                icon = {
                    FAIcon(
                        imageVector = FontAwesomeIcons.Solid.Download,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                onClick = {
                    onAction(TimelineMediaMenuAction.Download)
                },
            )
            if (showDownloadAll) {
                TimelineMediaMenuItem(
                    label = composeString(ComposeUiString.media_menu_download_all),
                    icon = {
                        FAIcon(
                            imageVector = FontAwesomeIcons.Solid.Download,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    onClick = {
                        onAction(TimelineMediaMenuAction.DownloadAll)
                    },
                )
            }
        }
        if (media is UiMedia.Image && mediaActionConfig.showShareImage) {
            TimelineMediaMenuItem(
                label = composeString(ComposeUiString.media_menu_share_image),
                icon = {
                    FAIcon(
                        imageVector = FontAwesomeIcons.Solid.ShareNodes,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                },
                onClick = {
                    onAction(TimelineMediaMenuAction.ShareImage)
                },
            )
        }
        TimelineMediaMenuItem(
            label = composeString(ComposeUiString.media_menu_copy_link),
            icon = {
                FAIcon(
                    imageVector = FontAwesomeIcons.Solid.Copy,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            },
            onClick = {
                onAction(TimelineMediaMenuAction.CopyLink)
            },
        )
    }
}

@Composable
private fun PlatformDropdownMenuScope.TimelineMediaMenuItem(
    label: String,
    icon: @Composable () -> Unit,
    onClick: () -> Unit,
) {
    PlatformDropdownMenuItem(
        text = {
            PlatformText(text = label)
        },
        leadingIcon = icon,
        onClick = onClick,
    )
}

@Composable
public fun MediaItem(
    media: UiMedia,
    modifier: Modifier = Modifier,
    keepAspectRatio: Boolean = true,
    showCountdown: Boolean = true,
    contentScale: ContentScale = ContentScale.Crop,
) {
    val appearanceSettings = LocalTimelineAppearance.current
    val accessibleDescription = media.accessibleDescription()
    when (media) {
        is UiMedia.Ugoira -> {
            val wifi = LocalWifiState.current
            UgoiraPlayer(
                media,
                modifier.fillMaxWidth().let { if (keepAspectRatio) it.aspectRatio(media.aspectRatio) else it },
                autoplay =
                    appearanceSettings.videoAutoplay == VideoAutoplay.ALWAYS ||
                        (appearanceSettings.videoAutoplay == VideoAutoplay.WIFI && wifi),
                contentScale = contentScale,
            )
        }

        is UiMedia.Image -> {
            NetworkImage(
                model = media.preview,
                contentDescription = accessibleDescription,
                contentScale = contentScale,
                modifier =
                    modifier
                        .fillMaxWidth()
                        .let {
                            if (keepAspectRatio) {
                                it.aspectRatio(
                                    media.aspectRatio,
                                    matchHeightConstraintsFirst = media.aspectRatio > 1f,
                                )
                            } else {
                                it
                            }
                        },
            )
        }

        is UiMedia.Video -> {
            val wifiState = LocalWifiState.current
            val shouldPlay =
                remember(appearanceSettings.videoAutoplay, wifiState) {
                    appearanceSettings.videoAutoplay == VideoAutoplay.ALWAYS ||
                        (appearanceSettings.videoAutoplay == VideoAutoplay.WIFI && wifiState)
                }
            if (shouldPlay) {
                PlatformVideoPlayer(
                    contentScale = contentScale,
                    media = media,
                    muted = true,
                    contentDescription = accessibleDescription,
                    modifier =
                        modifier
                            .fillMaxWidth()
                            .let {
                                if (keepAspectRatio) {
                                    it.aspectRatio(
                                        media.aspectRatio,
                                        matchHeightConstraintsFirst = media.aspectRatio > 1f,
                                    )
                                } else {
                                    it
                                }
                            },
                    loadingPlaceholder = {
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxWidth(),
                            contentAlignment = Alignment.Center,
                        ) {
                            NetworkImage(
                                contentScale = contentScale,
                                model = media.preview,
                                contentDescription = accessibleDescription,
                                modifier =
                                    Modifier
                                        .fillMaxWidth(),
                            )
                        }
                        MediaVideoBadge(modifier = Modifier.align(Alignment.BottomStart)) {
                            PlatformCircularProgressIndicator(
                                modifier =
                                    Modifier
                                        .size(16.dp),
                                color = Color.White,
                            )
                        }
                    },
                    errorContent = {
                        Box(
                            modifier =
                                Modifier
                                    .fillMaxWidth(),
                            contentAlignment = Alignment.Center,
                        ) {
                            NetworkImage(
                                contentScale = contentScale,
                                model = media.preview,
                                contentDescription = accessibleDescription,
                                modifier =
                                    Modifier
                                        .fillMaxWidth(),
                            )
                        }
                        MediaVideoBadge(modifier = Modifier.align(Alignment.BottomStart)) {
                            FAIcon(
                                FontAwesomeIcons.Solid.CirclePlay,
                                contentDescription = composeString(ComposeUiString.media_play_video),
                                modifier =
                                    Modifier
                                        .size(16.dp),
                                tint = Color.White,
                            )
                        }
                    },
                    remainingTimeContent =
                        if (showCountdown) {
                            {
                                MediaVideoBadge(modifier = Modifier.align(Alignment.BottomStart)) {
                                    PlatformText(
                                        text =
                                            remember(it) {
                                                it.milliseconds.humanize()
                                            },
                                        color = Color.White,
                                        style = PlatformTheme.typography.caption,
                                        maxLines = 1,
                                    )
                                }
                            }
                        } else {
                            null
                        },
                )
            } else {
                Box(
                    modifier = modifier,
                ) {
                    NetworkImage(
                        contentScale = contentScale,
                        model = media.preview,
                        contentDescription = accessibleDescription,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .let {
                                    if (keepAspectRatio) {
                                        it.aspectRatio(
                                            media.aspectRatio,
                                            matchHeightConstraintsFirst = media.aspectRatio > 1f,
                                        )
                                    } else {
                                        it
                                    }
                                },
                    )
                    MediaVideoBadge(modifier = Modifier.align(Alignment.BottomStart)) {
                        FAIcon(
                            FontAwesomeIcons.Solid.CirclePlay,
                            contentDescription = composeString(ComposeUiString.media_play_video),
                            modifier =
                                Modifier
                                    .size(16.dp),
                            tint = Color.White,
                        )
                    }
                }
            }
        }

        is UiMedia.Audio -> {
            AudioPlayer(
                media = media,
                contentDescription = accessibleDescription,
                modifier = modifier,
            )
        }

        is UiMedia.Gif -> {
            NetworkImage(
                model = media,
                contentDescription = accessibleDescription,
                contentScale = contentScale,
                modifier =
                    modifier
                        .fillMaxWidth()
                        .let {
                            if (keepAspectRatio) {
                                it.aspectRatio(
                                    media.aspectRatio,
                                    matchHeightConstraintsFirst = media.aspectRatio > 1f,
                                )
                            } else {
                                it
                            }
                        },
            )
        }
    }
}

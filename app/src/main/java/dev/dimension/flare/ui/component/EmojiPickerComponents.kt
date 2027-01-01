package dev.dimension.flare.ui.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupPositionProvider
import compose.icons.FontAwesomeIcons
import compose.icons.fontawesomeicons.Solid
import compose.icons.fontawesomeicons.solid.ClockRotateLeft
import compose.icons.fontawesomeicons.solid.MagnifyingGlass
import compose.icons.fontawesomeicons.solid.Xmark
import dev.dimension.flare.R
import dev.dimension.flare.data.network.ProxySnapshot
import dev.dimension.flare.ui.model.UiEmoji

internal class AboveAnchorPopupPositionProvider(
    private val verticalGapPx: Int,
    private val windowMarginPx: Int,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val marginX = windowMarginPx.coerceAtMost(((windowSize.width - popupContentSize.width) / 2).coerceAtLeast(0))
        val maxX = (windowSize.width - marginX - popupContentSize.width).coerceAtLeast(0)
        val preferredX =
            if (layoutDirection == LayoutDirection.Rtl) {
                anchorBounds.right - popupContentSize.width
            } else {
                anchorBounds.left
            }
        val x = preferredX.coerceIn(marginX, maxX)

        val marginY = windowMarginPx.coerceAtMost(((windowSize.height - popupContentSize.height) / 2).coerceAtLeast(0))
        val maxY = (windowSize.height - marginY - popupContentSize.height).coerceAtLeast(0)
        val aboveY = anchorBounds.top - popupContentSize.height - verticalGapPx
        val belowY = anchorBounds.bottom + verticalGapPx
        val spaceAbove = anchorBounds.top - verticalGapPx - marginY
        val spaceBelow = windowSize.height - marginY - (anchorBounds.bottom + verticalGapPx)
        val preferredY =
            when {
                aboveY >= marginY -> aboveY
                spaceBelow >= popupContentSize.height || spaceBelow > spaceAbove -> belowY
                else -> aboveY
            }
        val y = preferredY.coerceIn(marginY, maxY)
        return IntOffset(x, y)
    }
}

@Composable
internal fun EmojiExpandedCardSurface(
    cornerRadius: Dp,
    shadowElevation: Dp,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val isDark = MaterialTheme.colorScheme.isDarkComposeSurface()
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(cornerRadius),
        color = adaptiveComposeContainerColor(isDialog = true),
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isDark) 0.38f else 0.25f)),
        shadowElevation = shadowElevation,
        content = content,
    )
}

@Composable
internal fun EmojiSearchPill(
    state: TextFieldState,
    containerColor: Color,
    onFocus: () -> Unit,
    modifier: Modifier = Modifier,
    minHeight: Dp = 44.dp,
) {
    Surface(
        modifier = modifier.minimumInteractiveComponentSize().heightIn(min = minHeight),
        shape = CircleShape,
        color = containerColor,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FAIcon(
                imageVector = FontAwesomeIcons.Solid.MagnifyingGlass,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            BasicTextField(
                state = state,
                lineLimits = TextFieldLineLimits.SingleLine,
                textStyle =
                    MaterialTheme.typography.bodyMedium.copy(
                        color = MaterialTheme.colorScheme.onSurface,
                    ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier =
                    Modifier
                        .weight(1f)
                        .padding(vertical = 10.dp)
                        .onFocusChanged { focusState ->
                            if (focusState.isFocused) {
                                onFocus()
                            }
                        },
                decorator = { innerTextField ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (state.text.isEmpty()) {
                            Text(
                                text = stringResource(R.string.emoji_picker_search),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        innerTextField()
                    }
                },
            )
            AnimatedVisibility(
                visible = state.text.isNotEmpty(),
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                IconButton(
                    onClick = { state.clearText() },
                    modifier = Modifier.size(32.dp),
                ) {
                    FAIcon(
                        imageVector = FontAwesomeIcons.Solid.Xmark,
                        contentDescription = stringResource(R.string.clear_search),
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

internal data class EmojiCategoryNavItem(
    val key: String,
    val filter: EmojiPickerFilter,
    val label: String,
    val count: Int,
    val representative: UiEmoji?,
)

internal fun buildEmojiCategoryNavItems(
    snapshot: EmojiPickerSnapshot,
    allLabel: String,
    recentLabel: String,
): List<EmojiCategoryNavItem> =
    buildList {
        add(
            EmojiCategoryNavItem(
                key = "nav_all",
                filter = EmojiPickerFilter.All,
                label = allLabel,
                count = snapshot.totalEmojiCount,
                representative = null,
            ),
        )
        if (snapshot.recent.isNotEmpty()) {
            add(
                EmojiCategoryNavItem(
                    key = "nav_recent",
                    filter = EmojiPickerFilter.Recent,
                    label = recentLabel,
                    count = snapshot.recent.size,
                    representative = null,
                ),
            )
        }
        for (category in snapshot.categories) {
            add(
                EmojiCategoryNavItem(
                    key = "cat_${category.id}",
                    filter = EmojiPickerFilter.Category(category.id),
                    label = category.displayName,
                    count = category.emojis.size,
                    representative = category.representative,
                ),
            )
        }
    }

@Composable
private fun rememberCategoryNavItems(snapshot: EmojiPickerSnapshot): List<EmojiCategoryNavItem> {
    val allLabel = stringResource(R.string.emoji_picker_category_all)
    val recentLabel = stringResource(R.string.emoji_picker_recent)
    return remember(snapshot, allLabel, recentLabel) {
        buildEmojiCategoryNavItems(
            snapshot = snapshot,
            allLabel = allLabel,
            recentLabel = recentLabel,
        )
    }
}

@Composable
internal fun EmojiCategoryChipRow(
    snapshot: EmojiPickerSnapshot,
    selectedFilter: EmojiPickerFilter,
    proxySnapshot: ProxySnapshot?,
    isProxyReady: Boolean,
    onSelectFilter: (EmojiPickerFilter) -> Unit,
    modifier: Modifier = Modifier,
    unselectedContainerColor: Color = MaterialTheme.colorScheme.surfaceContainerHighest,
    horizontalPadding: Dp = 14.dp,
) {
    val items = rememberCategoryNavItems(snapshot)
    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = horizontalPadding),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items(
            items = items,
            key = { it.key },
        ) { item ->
            val selected = selectedFilter == item.filter
            val cornerRadius by animateDpAsState(
                targetValue = if (selected) 12.dp else 20.dp,
                animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
                label = "emoji_chip_corner",
            )
            val containerColor by animateColorAsState(
                targetValue =
                    if (selected) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        unselectedContainerColor
                    },
                label = "emoji_chip_bg",
            )
            val contentColor by animateColorAsState(
                targetValue =
                    if (selected) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                label = "emoji_chip_fg",
            )
            val shape = RoundedCornerShape(cornerRadius)
            Surface(
                modifier =
                    Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("emoji_chip_${item.key}")
                        .clip(shape)
                        .selectable(
                            selected = selected,
                            role = Role.Tab,
                            onClick = { onSelectFilter(item.filter) },
                        ),
                shape = shape,
                color = containerColor,
                contentColor = contentColor,
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    when {
                        item.filter == EmojiPickerFilter.Recent -> {
                            FAIcon(
                                imageVector = FontAwesomeIcons.Solid.ClockRotateLeft,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = contentColor,
                            )
                        }

                        item.representative != null -> {
                            EmojiPickerTileImage(
                                media = item.representative.media,
                                contentDescription = null,
                                size = 18.dp,
                                proxySnapshot = proxySnapshot,
                                isProxyReady = isProxyReady,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    Text(
                        text = item.label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
internal fun EmojiDismissButton(
    dismissAction: EmojiPickerDismissAction,
    modifier: Modifier = Modifier,
) {
    when (dismissAction) {
        EmojiPickerDismissAction.None -> {}

        is EmojiPickerDismissAction.Done -> {
            TextButton(
                onClick = dismissAction.onClick,
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                modifier = modifier,
            ) {
                Text(
                    text = stringResource(R.string.share_replies_done),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        is EmojiPickerDismissAction.Close -> {
            IconButton(
                onClick = dismissAction.onClick,
                modifier = modifier,
            ) {
                FAIcon(
                    imageVector = FontAwesomeIcons.Solid.Xmark,
                    contentDescription = stringResource(R.string.session_challenge_close),
                    height = 16.dp,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EmojiGridTile(
    emoji: UiEmoji,
    proxySnapshot: ProxySnapshot?,
    isProxyReady: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enableTooltip: Boolean = true,
) {
    val tileShape = RoundedCornerShape(14.dp)
    val tileContent: @Composable () -> Unit = {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(tileShape)
                    .semantics(mergeDescendants = true) {
                        contentDescription = emoji.shortcode
                    }.clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            EmojiPickerTileImage(
                media = emoji.media,
                contentDescription = null,
                size = 32.dp,
                proxySnapshot = proxySnapshot,
                isProxyReady = isProxyReady,
                modifier = Modifier.size(32.dp),
            )
        }
    }
    if (!enableTooltip) {
        Box(modifier = modifier) {
            tileContent()
        }
        return
    }
    TooltipBox(
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
        tooltip = {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                contentColor = MaterialTheme.colorScheme.onSurface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                shadowElevation = 4.dp,
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    EmojiPickerTileImage(
                        media = emoji.media,
                        contentDescription = null,
                        size = 64.dp,
                        proxySnapshot = proxySnapshot,
                        isProxyReady = isProxyReady,
                        modifier = Modifier.size(64.dp),
                    )
                    Text(
                        text = emoji.shortcode,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        state = rememberTooltipState(),
        enableUserInput = true,
        modifier = modifier,
        content = tileContent,
    )
}

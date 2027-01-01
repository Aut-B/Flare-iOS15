package dev.dimension.flare.ui.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import compose.icons.FontAwesomeIcons
import compose.icons.fontawesomeicons.Solid
import compose.icons.fontawesomeicons.solid.FaceSmile
import dev.dimension.flare.R
import dev.dimension.flare.data.network.ProxySnapshot
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.ui.component.platform.LocalWindowSizeClass
import dev.dimension.flare.ui.component.platform.WindowSizeClass
import dev.dimension.flare.ui.component.status.ListEmptyView
import dev.dimension.flare.ui.model.UiEmoji
import dev.dimension.flare.ui.model.UiState
import dev.dimension.flare.ui.model.takeSuccess
import dev.dimension.flare.ui.presenter.compose.EmojiHistoryPresenter
import dev.dimension.flare.ui.presenter.invoke
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

internal object EmojiPickerTags {
    const val EXPANDED_CONTAINER = "emoji_picker_expanded_container"
}

internal enum class EmojiPickerExpandedStyle(
    val maxWidth: Dp,
    val minHeight: Dp,
    val maxHeight: Dp,
    val cornerRadius: Dp,
    val shadowElevation: Dp,
) {
    Dialog(
        maxWidth = 400.dp,
        minHeight = 280.dp,
        maxHeight = 420.dp,
        cornerRadius = 24.dp,
        shadowElevation = 6.dp,
    ),
    Popover(
        maxWidth = 360.dp,
        minHeight = 180.dp,
        maxHeight = 380.dp,
        cornerRadius = 22.dp,
        shadowElevation = 8.dp,
    ),
}

@Immutable
internal sealed interface EmojiPickerDismissAction {
    data object None : EmojiPickerDismissAction

    data class Done(
        val onClick: () -> Unit,
    ) : EmojiPickerDismissAction

    data class Close(
        val onClick: () -> Unit,
    ) : EmojiPickerDismissAction
}

@Stable
internal class EmojiPickerState(
    val searchTextState: TextFieldState,
    private val filterState: MutableState<EmojiPickerFilter>,
) {
    var selectedFilter: EmojiPickerFilter
        get() = filterState.value
        set(value) {
            filterState.value = value
        }

    fun reset() {
        if (searchTextState.text.isNotEmpty()) {
            searchTextState.clearText()
        }
        selectedFilter = EmojiPickerFilter.All
    }
}

@Composable
internal fun rememberEmojiPickerState(): EmojiPickerState {
    val searchTextState = rememberTextFieldState()
    val filterState =
        rememberSaveable(stateSaver = EmojiPickerFilterSaver) {
            mutableStateOf<EmojiPickerFilter>(EmojiPickerFilter.All)
        }
    return remember(searchTextState, filterState) {
        EmojiPickerState(searchTextState = searchTextState, filterState = filterState)
    }
}

@Composable
internal fun EmojiPicker(
    data: ImmutableMap<String, ImmutableList<UiEmoji>>,
    onEmojiSelected: (UiEmoji) -> Unit,
    accountType: AccountType,
    modifier: Modifier = Modifier,
    pickerState: EmojiPickerState = rememberEmojiPickerState(),
    dismissAction: EmojiPickerDismissAction = EmojiPickerDismissAction.None,
    isExpandedLayout: Boolean = LocalWindowSizeClass.current != WindowSizeClass.Compact,
    expandedStyle: EmojiPickerExpandedStyle = EmojiPickerExpandedStyle.Dialog,
    onRequestExpand: () -> Unit = {},
) {
    val state =
        presenter(
            accountType = accountType,
            data = data,
        )
    EmojiPickerContent(
        data = data,
        historyState = state.history,
        onEmojiPick = { emoji ->
            state.addHistory(emoji)
            onEmojiSelected(emoji)
        },
        modifier = modifier,
        pickerState = pickerState,
        dismissAction = dismissAction,
        isExpandedLayout = isExpandedLayout,
        expandedStyle = expandedStyle,
        onRequestExpand = onRequestExpand,
    )
}

@Composable
internal fun EmojiPickerContent(
    data: ImmutableMap<String, ImmutableList<UiEmoji>>,
    historyState: UiState<ImmutableList<UiEmoji>>,
    onEmojiPick: (UiEmoji) -> Unit,
    modifier: Modifier = Modifier,
    pickerState: EmojiPickerState = rememberEmojiPickerState(),
    dismissAction: EmojiPickerDismissAction = EmojiPickerDismissAction.None,
    isExpandedLayout: Boolean = LocalWindowSizeClass.current != WindowSizeClass.Compact,
    expandedStyle: EmojiPickerExpandedStyle = EmojiPickerExpandedStyle.Dialog,
    onRequestExpand: () -> Unit = {},
) {
    val searchTextState = pickerState.searchTextState
    val query = searchTextState.text.toString()
    val otherLabel = stringResource(R.string.emoji_picker_category_other)
    val isHistoryLoading = historyState is UiState.Loading
    val history = historyState.takeSuccess() ?: persistentListOf()

    val snapshot =
        remember(data, history, otherLabel) {
            buildEmojiPickerSnapshot(
                data = data,
                history = history,
                otherCategoryLabel = otherLabel,
            )
        }

    val effectiveFilter =
        if (isHistoryLoading && pickerState.selectedFilter == EmojiPickerFilter.Recent) {
            EmojiPickerFilter.Recent
        } else {
            resolveEmojiPickerFilter(snapshot, pickerState.selectedFilter)
        }
    LaunchedEffect(pickerState, isHistoryLoading, pickerState.selectedFilter, effectiveFilter) {
        if (!isHistoryLoading && pickerState.selectedFilter != effectiveFilter) {
            pickerState.selectedFilter = effectiveFilter
        }
    }
    val isSearching = query.isNotBlank()
    val searchResults =
        remember(snapshot, query) {
            searchEmojiPicker(snapshot, query)
        }

    val sampleMedia =
        remember(data) {
            data.values
                .firstOrNull { it.isNotEmpty() }
                ?.firstOrNull()
                ?.media
        }
    val proxyRoute = rememberMediaProxySnapshot(sampleMedia)
    val isProxyReady = sampleMedia == null || !sampleMedia.isRemote || proxyRoute != null
    val proxySnapshot = proxyRoute?.getOrNull()

    if (isExpandedLayout) {
        ExpandedEmojiPicker(
            snapshot = snapshot,
            selectedFilter = effectiveFilter,
            isHistoryLoading = isHistoryLoading,
            searchTextState = searchTextState,
            query = query,
            isSearching = isSearching,
            searchResults = searchResults,
            proxySnapshot = proxySnapshot,
            isProxyReady = isProxyReady,
            dismissAction = dismissAction,
            expandedStyle = expandedStyle,
            onSelectFilter = { pickerState.selectedFilter = it },
            onEmojiPick = onEmojiPick,
            modifier = modifier,
        )
    } else {
        CompactEmojiPicker(
            snapshot = snapshot,
            selectedFilter = effectiveFilter,
            isHistoryLoading = isHistoryLoading,
            searchTextState = searchTextState,
            query = query,
            isSearching = isSearching,
            searchResults = searchResults,
            proxySnapshot = proxySnapshot,
            isProxyReady = isProxyReady,
            dismissAction = dismissAction,
            onRequestExpand = onRequestExpand,
            onSelectFilter = { pickerState.selectedFilter = it },
            onEmojiPick = onEmojiPick,
            modifier = modifier,
        )
    }
}

@Composable
private fun CompactEmojiPicker(
    snapshot: EmojiPickerSnapshot,
    selectedFilter: EmojiPickerFilter,
    isHistoryLoading: Boolean,
    searchTextState: TextFieldState,
    query: String,
    isSearching: Boolean,
    searchResults: ImmutableList<UiEmoji>,
    proxySnapshot: ProxySnapshot?,
    isProxyReady: Boolean,
    dismissAction: EmojiPickerDismissAction,
    onRequestExpand: () -> Unit,
    onSelectFilter: (EmojiPickerFilter) -> Unit,
    onEmojiPick: (UiEmoji) -> Unit,
    modifier: Modifier = Modifier,
) {
    val gridState = rememberLazyGridState()
    LaunchedEffect(selectedFilter, query) {
        gridState.scrollToItem(0)
    }
    val bottomNavInset =
        WindowInsets.navigationBars
            .exclude(WindowInsets.ime)
            .asPaddingValues()
            .calculateBottomPadding()

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            EmojiSearchPill(
                state = searchTextState,
                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                onFocus = onRequestExpand,
                modifier = Modifier.weight(1f),
            )
            if (dismissAction is EmojiPickerDismissAction.Done) {
                TextButton(onClick = dismissAction.onClick) {
                    Text(
                        text = stringResource(R.string.share_replies_done),
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }

        AnimatedVisibility(visible = !isSearching && !isHistoryLoading && snapshot.isMultiSection) {
            EmojiCategoryChipRow(
                snapshot = snapshot,
                selectedFilter = selectedFilter,
                proxySnapshot = proxySnapshot,
                isProxyReady = isProxyReady,
                onSelectFilter = onSelectFilter,
            )
        }

        Surface(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(horizontal = 10.dp),
            shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLowest,
        ) {
            if (isSearching || !isHistoryLoading) {
                EmojiGridContent(
                    snapshot = snapshot,
                    selectedFilter = selectedFilter,
                    isSearching = isSearching,
                    searchResults = searchResults,
                    proxySnapshot = proxySnapshot,
                    isProxyReady = isProxyReady,
                    gridState = gridState,
                    contentPadding =
                        PaddingValues(
                            start = 10.dp,
                            top = 10.dp,
                            end = 10.dp,
                            bottom = 16.dp + bottomNavInset,
                        ),
                    onEmojiPick = onEmojiPick,
                    modifier = Modifier.fillMaxSize().imePadding(),
                )
            } else {
                Box(modifier = Modifier.fillMaxSize().imePadding())
            }
        }
    }
}

@Composable
private fun ExpandedEmojiPicker(
    snapshot: EmojiPickerSnapshot,
    selectedFilter: EmojiPickerFilter,
    isHistoryLoading: Boolean,
    searchTextState: TextFieldState,
    query: String,
    isSearching: Boolean,
    searchResults: ImmutableList<UiEmoji>,
    proxySnapshot: ProxySnapshot?,
    isProxyReady: Boolean,
    dismissAction: EmojiPickerDismissAction,
    expandedStyle: EmojiPickerExpandedStyle,
    onSelectFilter: (EmojiPickerFilter) -> Unit,
    onEmojiPick: (UiEmoji) -> Unit,
    modifier: Modifier = Modifier,
) {
    val gridState = rememberLazyGridState()
    LaunchedEffect(selectedFilter, query) {
        gridState.scrollToItem(0)
    }
    val hasScrolled by remember {
        derivedStateOf {
            gridState.firstVisibleItemIndex > 0 || gridState.firstVisibleItemScrollOffset > 0
        }
    }
    val dividerAlpha by animateFloatAsState(
        targetValue = if (hasScrolled) 0.32f else 0f,
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "EmojiExpandedDividerAlpha",
    )

    val hasDismissButton = dismissAction != EmojiPickerDismissAction.None

    EmojiExpandedCardSurface(
        cornerRadius = expandedStyle.cornerRadius,
        shadowElevation = expandedStyle.shadowElevation,
        modifier =
            modifier
                .widthIn(max = expandedStyle.maxWidth)
                .fillMaxWidth()
                .heightIn(min = expandedStyle.minHeight, max = expandedStyle.maxHeight)
                .testTag(EmojiPickerTags.EXPANDED_CONTAINER),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(
                            start = 12.dp,
                            end = if (hasDismissButton) 6.dp else 12.dp,
                            top = 10.dp,
                            bottom = 6.dp,
                        ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                EmojiSearchPill(
                    state = searchTextState,
                    containerColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f),
                    onFocus = {},
                    minHeight = 40.dp,
                    modifier = Modifier.weight(1f),
                )
                EmojiDismissButton(dismissAction = dismissAction)
            }

            AnimatedVisibility(visible = !isSearching && !isHistoryLoading && snapshot.isMultiSection) {
                EmojiCategoryChipRow(
                    snapshot = snapshot,
                    selectedFilter = selectedFilter,
                    proxySnapshot = proxySnapshot,
                    isProxyReady = isProxyReady,
                    onSelectFilter = onSelectFilter,
                    unselectedContainerColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f),
                    horizontalPadding = 12.dp,
                    modifier = Modifier.padding(bottom = 6.dp),
                )
            }

            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = dividerAlpha),
            )

            if (isSearching || !isHistoryLoading) {
                EmojiGridContent(
                    snapshot = snapshot,
                    selectedFilter = selectedFilter,
                    isSearching = isSearching,
                    searchResults = searchResults,
                    proxySnapshot = proxySnapshot,
                    isProxyReady = isProxyReady,
                    gridState = gridState,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    onEmojiPick = onEmojiPick,
                    enableTooltip = expandedStyle != EmojiPickerExpandedStyle.Popover,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            } else {
                Box(modifier = Modifier.weight(1f).fillMaxWidth())
            }
        }
    }
}

@Composable
private fun EmojiGridContent(
    snapshot: EmojiPickerSnapshot,
    selectedFilter: EmojiPickerFilter,
    isSearching: Boolean,
    searchResults: ImmutableList<UiEmoji>,
    proxySnapshot: ProxySnapshot?,
    isProxyReady: Boolean,
    gridState: androidx.compose.foundation.lazy.grid.LazyGridState,
    contentPadding: PaddingValues,
    onEmojiPick: (UiEmoji) -> Unit,
    modifier: Modifier = Modifier,
    enableTooltip: Boolean = true,
) {
    val recentTitle = stringResource(R.string.emoji_picker_recent)
    val emptyCatalogText = stringResource(R.string.empty_emojis)
    val emptySearchText = stringResource(R.string.empty_emoji_search)

    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 48.dp),
        state = gridState,
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
        modifier = modifier,
    ) {
        if (isSearching) {
            if (searchResults.isEmpty()) {
                emptyGridItem(text = emptySearchText)
            } else {
                emojiSectionTiles(
                    sectionId = "search",
                    emojis = searchResults,
                    proxySnapshot = proxySnapshot,
                    isProxyReady = isProxyReady,
                    onEmojiPick = onEmojiPick,
                    enableTooltip = enableTooltip,
                )
            }
        } else if (snapshot.totalEmojiCount == 0 && snapshot.recent.isEmpty()) {
            emptyGridItem(text = emptyCatalogText)
        } else {
            when (selectedFilter) {
                EmojiPickerFilter.Recent -> {
                    emojiSectionTiles(
                        sectionId = "recent_only",
                        emojis = snapshot.recent,
                        proxySnapshot = proxySnapshot,
                        isProxyReady = isProxyReady,
                        onEmojiPick = onEmojiPick,
                        enableTooltip = enableTooltip,
                    )
                }

                is EmojiPickerFilter.Category -> {
                    val category = snapshot.categories.firstOrNull { it.id == selectedFilter.id }
                    if (category != null) {
                        emojiSectionTiles(
                            sectionId = "cat_${category.id}",
                            emojis = category.emojis,
                            proxySnapshot = proxySnapshot,
                            isProxyReady = isProxyReady,
                            onEmojiPick = onEmojiPick,
                            enableTooltip = enableTooltip,
                        )
                    } else {
                        emptyGridItem(text = emptyCatalogText)
                    }
                }

                EmojiPickerFilter.All -> {
                    if (snapshot.recent.isNotEmpty()) {
                        sectionHeaderItem(
                            sectionId = "recent",
                            title = recentTitle,
                            count = snapshot.recent.size,
                        )
                        emojiSectionTiles(
                            sectionId = "recent",
                            emojis = snapshot.recent,
                            proxySnapshot = proxySnapshot,
                            isProxyReady = isProxyReady,
                            onEmojiPick = onEmojiPick,
                            enableTooltip = enableTooltip,
                        )
                    }
                    val showCategoryHeaders = snapshot.categories.size > 1 || snapshot.recent.isNotEmpty()
                    for (category in snapshot.categories) {
                        if (showCategoryHeaders) {
                            sectionHeaderItem(
                                sectionId = "cat_${category.id}",
                                title = category.displayName,
                                count = category.emojis.size,
                            )
                        }
                        emojiSectionTiles(
                            sectionId = "cat_${category.id}",
                            emojis = category.emojis,
                            proxySnapshot = proxySnapshot,
                            isProxyReady = isProxyReady,
                            onEmojiPick = onEmojiPick,
                            enableTooltip = enableTooltip,
                        )
                    }
                }
            }
        }
    }
}

private fun LazyGridScope.emptyGridItem(text: String) {
    item(
        key = "empty",
        span = { GridItemSpan(maxLineSpan) },
        contentType = "empty",
    ) {
        ListEmptyView(
            modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
            text = text,
            icon = FontAwesomeIcons.Solid.FaceSmile,
        )
    }
}

private fun LazyGridScope.sectionHeaderItem(
    sectionId: String,
    title: String,
    count: Int,
) {
    item(
        key = "header_$sectionId",
        span = { GridItemSpan(maxLineSpan) },
        contentType = "header",
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
            )
        }
    }
}

private fun LazyGridScope.emojiSectionTiles(
    sectionId: String,
    emojis: ImmutableList<UiEmoji>,
    proxySnapshot: ProxySnapshot?,
    isProxyReady: Boolean,
    onEmojiPick: (UiEmoji) -> Unit,
    enableTooltip: Boolean,
) {
    itemsIndexed(
        items = emojis,
        key = { index, emoji -> "${sectionId}_${emoji.shortcode}_$index" },
        contentType = { _, _ -> "emoji" },
    ) { _, emoji ->
        EmojiGridTile(
            emoji = emoji,
            proxySnapshot = proxySnapshot,
            isProxyReady = isProxyReady,
            onClick = { onEmojiPick(emoji) },
            enableTooltip = enableTooltip,
        )
    }
}

private val EmojiPickerFilterSaver: Saver<EmojiPickerFilter, String> =
    Saver(
        save = { filter ->
            when (filter) {
                EmojiPickerFilter.All -> "all"
                EmojiPickerFilter.Recent -> "recent"
                is EmojiPickerFilter.Category -> "cat:${filter.id}"
            }
        },
        restore = { raw ->
            when {
                raw == "all" -> EmojiPickerFilter.All
                raw == "recent" -> EmojiPickerFilter.Recent
                raw.startsWith("cat:") -> EmojiPickerFilter.Category(raw.removePrefix("cat:"))
                else -> EmojiPickerFilter.All
            }
        },
    )

@Composable
private fun presenter(
    accountType: AccountType,
    data: ImmutableMap<String, ImmutableList<UiEmoji>>,
) = run {
    remember(accountType, data) {
        EmojiHistoryPresenter(
            accountType = accountType,
            emojis = data.values.flatten().toImmutableList(),
        )
    }.invoke()
}

package dev.dimension.flare.ui.screen.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import compose.icons.FontAwesomeIcons
import compose.icons.fontawesomeicons.Solid
import compose.icons.fontawesomeicons.solid.Robot
import dev.dimension.flare.LocalWindowPadding
import dev.dimension.flare.RegisterTabCallback
import dev.dimension.flare.Res
import dev.dimension.flare.ask_ai
import dev.dimension.flare.common.isEmpty
import dev.dimension.flare.common.onLoading
import dev.dimension.flare.common.onSuccess
import dev.dimension.flare.data.model.TimelineDisplayMode
import dev.dimension.flare.hashtags
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.statues
import dev.dimension.flare.ui.component.AvatarComponent
import dev.dimension.flare.ui.component.AvatarComponentDefaults
import dev.dimension.flare.ui.component.FAIcon
import dev.dimension.flare.ui.component.FlareScrollBar
import dev.dimension.flare.ui.component.Header
import dev.dimension.flare.ui.component.LocalTimelineAppearance
import dev.dimension.flare.ui.component.placeholder
import dev.dimension.flare.ui.component.platform.isBigScreen
import dev.dimension.flare.ui.component.status.CommonStatusHeaderComponent
import dev.dimension.flare.ui.component.status.LazyStatusVerticalStaggeredGrid
import dev.dimension.flare.ui.component.status.UserPlaceholder
import dev.dimension.flare.ui.component.status.pagingError
import dev.dimension.flare.ui.component.status.status
import dev.dimension.flare.ui.model.onSuccess
import dev.dimension.flare.ui.presenter.home.DiscoverPresenter
import dev.dimension.flare.ui.presenter.home.DiscoverState
import dev.dimension.flare.ui.presenter.home.SearchSuggestionsPresenter
import dev.dimension.flare.ui.presenter.invoke
import dev.dimension.flare.ui.theme.screenHorizontalPadding
import dev.dimension.flare.users
import io.github.composefluent.ExperimentalFluentApi
import io.github.composefluent.FluentTheme
import io.github.composefluent.component.AccentButton
import io.github.composefluent.component.LiteFilter
import io.github.composefluent.component.PillButton
import io.github.composefluent.component.Text
import io.github.composefluent.surface.Card
import kotlinx.coroutines.launch
import moe.tlaster.precompose.molecule.producePresenter
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalLayoutApi::class, ExperimentalFluentApi::class)
@Composable
internal fun DiscoverScreen(
    toSearch: (AccountType, String) -> Unit,
    toAskAi: (String?) -> Unit,
) {
    val state by producePresenter(
        key = "discover",
    ) {
        presenter()
    }
    val lazyListState = rememberLazyStaggeredGridState()
    RegisterTabCallback(lazyListState = lazyListState, onRefresh = state::refresh)

    FlareScrollBar(lazyListState) {
        LazyStatusVerticalStaggeredGrid(
            modifier = Modifier.fillMaxSize(),
            state = lazyListState,
            contentPadding = LocalWindowPadding.current,
        ) {
            item(
                span = StaggeredGridItemSpan.FullLine,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SearchAutoSuggestionField(
                        textState = state.textState,
                        suggestions = state.suggestions,
                        accountType = state.selectedAccountType,
                        canSearch = state.isAccountReady && state.canSearch,
                        expanded = state.isHistoryExpanded,
                        onExpandedChange = state::setHistoryExpanded,
                        onSubmit = { query ->
                            if (state.isAccountReady && state.canSearch) {
                                toSearch(state.selectedAccountType, query)
                            }
                        },
                    )
                    if (LocalTimelineAppearance.current.aiConfig.agent) {
                        AskAiButton(
                            onClick = {
                                toAskAi(
                                    normalizeSearchQuery(state.textState.text).takeIf { it.isNotEmpty() },
                                )
                            },
                        )
                    }
                }
            }
            state.accounts.onSuccess { accounts ->
                if (state.canSwitchAccount) {
                    item(
                        span = StaggeredGridItemSpan.FullLine,
                    ) {
                        LiteFilter(
                            modifier =
                                Modifier
                                    .let {
                                        if (!isBigScreen() &&
                                            LocalTimelineAppearance.current.timelineDisplayMode == TimelineDisplayMode.Plain
                                        ) {
                                            it.padding(horizontal = screenHorizontalPadding)
                                        } else {
                                            it
                                        }
                                    }.padding(top = 8.dp),
                        ) {
                            accounts.forEach { profile ->
                                PillButton(
                                    selected = state.selectedAccountKey == profile.key,
                                    onSelectedChanged = {
                                        if (it) {
                                            state.setAccount(profile)
                                        }
                                    },
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        AvatarComponent(
                                            data = profile.avatar,
                                            size = AvatarComponentDefaults.compatSize,
                                        )
                                        Text(
                                            profile.handle.display,
                                            maxLines = 1,
                                            modifier = Modifier.padding(start = 8.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            state.users
                .onSuccess {
                    item(
                        span = StaggeredGridItemSpan.FullLine,
                    ) {
                        Header(
                            stringResource(Res.string.users),
                            modifier =
                                Modifier
                                    .let {
                                        if (!isBigScreen() &&
                                            LocalTimelineAppearance.current.timelineDisplayMode == TimelineDisplayMode.Plain
                                        ) {
                                            it.padding(horizontal = screenHorizontalPadding)
                                        } else {
                                            it
                                        }
                                    },
                        )
                    }
                    item(
                        span = StaggeredGridItemSpan.FullLine,
                    ) {
                        LazyHorizontalGrid(
                            modifier =
                                Modifier
                                    .let {
                                        if (!isBigScreen() &&
                                            LocalTimelineAppearance.current.timelineDisplayMode == TimelineDisplayMode.Plain
                                        ) {
                                            it.padding(horizontal = screenHorizontalPadding)
                                        } else {
                                            it
                                        }
                                    }.height(128.dp),
                            rows = GridCells.Fixed(2),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(
                                itemCount,
                            ) {
                                val user = get(it)
                                Card(
                                    modifier =
                                        Modifier
                                            .width(256.dp),
                                ) {
                                    if (user != null) {
                                        CommonStatusHeaderComponent(
                                            data = user,
                                            modifier = Modifier.padding(8.dp),
                                        )
                                    } else {
                                        UserPlaceholder(
                                            modifier = Modifier.padding(8.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }.onLoading {
                    item(
                        span = StaggeredGridItemSpan.FullLine,
                    ) {
                        Header(
                            stringResource(Res.string.users),
                            modifier =
                                Modifier
                                    .let {
                                        if (!isBigScreen() &&
                                            LocalTimelineAppearance.current.timelineDisplayMode == TimelineDisplayMode.Plain
                                        ) {
                                            it.padding(horizontal = screenHorizontalPadding)
                                        } else {
                                            it
                                        }
                                    },
                        )
                    }

                    item(
                        span = StaggeredGridItemSpan.FullLine,
                    ) {
                        LazyHorizontalGrid(
                            modifier =
                                Modifier
                                    .let {
                                        if (!isBigScreen() &&
                                            LocalTimelineAppearance.current.timelineDisplayMode == TimelineDisplayMode.Plain
                                        ) {
                                            it.padding(horizontal = screenHorizontalPadding)
                                        } else {
                                            it
                                        }
                                    }.height(128.dp),
                            rows = GridCells.Fixed(2),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            items(10) {
                                Card(
                                    modifier =
                                        Modifier
                                            .width(256.dp),
                                ) {
                                    UserPlaceholder(
                                        modifier = Modifier.padding(8.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            pagingError(state.users)
            state.hashtags.onSuccess {
                item(
                    span = StaggeredGridItemSpan.FullLine,
                ) {
                    Header(
                        stringResource(Res.string.hashtags),
                        modifier =
                            Modifier
                                .let {
                                    if (!isBigScreen() &&
                                        LocalTimelineAppearance.current.timelineDisplayMode == TimelineDisplayMode.Plain
                                    ) {
                                        it.padding(horizontal = screenHorizontalPadding)
                                    } else {
                                        it
                                    }
                                },
                    )
                }
                item(
                    span = StaggeredGridItemSpan.FullLine,
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier =
                            Modifier
                                .let {
                                    if (!isBigScreen() &&
                                        LocalTimelineAppearance.current.timelineDisplayMode == TimelineDisplayMode.Plain
                                    ) {
                                        it.padding(horizontal = screenHorizontalPadding)
                                    } else {
                                        it
                                    }
                                },
                    ) {
                        repeat(
                            itemCount,
                        ) {
                            val hashtag = get(it)
                            Card(
                                disabled = !state.canSearch || hashtag == null,
                                onClick = {
                                    val query = hashtag?.searchContent?.ifBlank { hashtag.hashtag }
                                    if (!query.isNullOrBlank() && state.isAccountReady && state.canSearch) {
                                        toSearch(state.selectedAccountType, query)
                                    }
                                },
                            ) {
                                Box(
                                    modifier =
                                        Modifier
                                            .padding(8.dp),
                                ) {
                                    if (hashtag != null) {
                                        val subtitle = formatHashtagSubtitle(hashtag)
                                        Column {
                                            Text(
                                                text = hashtag.hashtag,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            if (subtitle != null) {
                                                Text(
                                                    text = subtitle,
                                                    style = FluentTheme.typography.caption,
                                                    color = FluentTheme.colors.text.text.secondary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                    } else {
                                        Text(
                                            text = "Lorem Ipsum is simply dummy text",
                                            modifier =
                                                Modifier.placeholder(
                                                    true,
                                                ),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            pagingError(state.hashtags)
            if (!state.status.isEmpty) {
                item(span = StaggeredGridItemSpan.FullLine) {
                    Header(stringResource(Res.string.statues))
                }
                status(state.status)
            }
        }
    }
}

@Composable
internal fun AskAiButton(onClick: () -> Unit) {
    AccentButton(onClick = onClick) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FAIcon(
                imageVector = FontAwesomeIcons.Solid.Robot,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Text(text = stringResource(Res.string.ask_ai))
        }
    }
}

@Composable
private fun presenter() =
    run {
        val state = remember { DiscoverPresenter() }.invoke()
        val scope = rememberCoroutineScope()

        val textState = rememberTextFieldState()
        val suggestions =
            remember {
                SearchSuggestionsPresenter()
            }.invoke()
        var isHistoryExpanded by remember { mutableStateOf(false) }
        object : DiscoverState by state {
            val textState = textState
            val suggestions = suggestions
            val isHistoryExpanded = isHistoryExpanded

            fun setHistoryExpanded(expanded: Boolean) {
                isHistoryExpanded = expanded
            }

            fun refresh() {
                scope.launch { state.refreshSuspend() }
            }
        }
    }

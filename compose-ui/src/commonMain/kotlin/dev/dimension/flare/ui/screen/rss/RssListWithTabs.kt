package dev.dimension.flare.ui.screen.rss

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import compose.icons.FontAwesomeIcons
import compose.icons.fontawesomeicons.Solid
import compose.icons.fontawesomeicons.solid.EllipsisVertical
import compose.icons.fontawesomeicons.solid.File
import compose.icons.fontawesomeicons.solid.Pen
import compose.icons.fontawesomeicons.solid.Thumbtack
import compose.icons.fontawesomeicons.solid.ThumbtackSlash
import compose.icons.fontawesomeicons.solid.Trash
import dev.dimension.flare.data.database.app.model.SubscriptionType
import dev.dimension.flare.data.model.ProxyRef
import dev.dimension.flare.ui.component.FAIcon
import dev.dimension.flare.ui.component.NetworkImage
import dev.dimension.flare.ui.component.platform.PlatformDropdownMenu
import dev.dimension.flare.ui.component.platform.PlatformDropdownMenuItem
import dev.dimension.flare.ui.component.platform.PlatformIconButton
import dev.dimension.flare.ui.component.platform.PlatformSegmentedListItem
import dev.dimension.flare.ui.component.platform.PlatformText
import dev.dimension.flare.ui.model.UiRssSource
import dev.dimension.flare.ui.model.onSuccess
import dev.dimension.flare.ui.model.toUiImage
import dev.dimension.flare.ui.strings.ComposeUiString
import dev.dimension.flare.ui.strings.composeString
import dev.dimension.flare.ui.theme.PlatformTheme

public fun LazyListScope.rssListWithTabs(
    state: RssListWithTabsPresenter.State,
    onClicked: (item: UiRssSource) -> Unit,
    onEdit: (id: Int) -> Unit,
) {
    if (state.sources.isEmpty()) {
        item {
            Column(
                modifier =
                    Modifier
                        .fillParentMaxSize(),
                verticalArrangement =
                    Arrangement.spacedBy(
                        8.dp,
                        Alignment.CenterVertically,
                    ),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                FAIcon(
                    FontAwesomeIcons.Solid.File,
                    contentDescription = composeString(ComposeUiString.empty_rss_sources),
                    modifier = Modifier.size(48.dp),
                )
                PlatformText(
                    text = composeString(ComposeUiString.empty_rss_sources),
                    style = PlatformTheme.typography.headline,
                )
            }
        }
    } else {
        itemsIndexed(
            state.sources,
        ) { index, it ->
            PlatformSegmentedListItem(
                onClick = {
                    onClicked.invoke(it)
                },
                index = index,
                totalCount = state.sources.size,
                headlineContent = {
                    it.title?.let {
                        PlatformText(text = it)
                    }
                },
                supportingContent = {
                    val displayUrl =
                        when (it.type) {
                            SubscriptionType.RSS -> it.url
                            SubscriptionType.MASTODON_TRENDS -> "${it.url} - ${composeString(ComposeUiString.mastodon_trending_statuses)}"
                            SubscriptionType.MASTODON_PUBLIC -> "${it.url} - ${composeString(ComposeUiString.mastodon_federated_timeline)}"
                            SubscriptionType.MASTODON_LOCAL -> "${it.url} - ${composeString(ComposeUiString.mastodon_local_timeline)}"
                        }
                    PlatformText(displayUrl)
                },
                leadingContent = {
                    NetworkImage(
                        model = it.favIcon.toUiImage(proxy = ProxyRef.Global),
                        contentDescription = it.title,
                        modifier = Modifier.size(24.dp),
                    )
                },
                trailingContent = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        state.pins.onSuccess { currentTabs ->
                            val isPinned =
                                remember(
                                    it,
                                    currentTabs,
                                ) {
                                    currentTabs.contains(it)
                                }
                            PlatformIconButton(
                                onClick = {
                                    if (isPinned) {
                                        state.unpinTab(it)
                                    } else {
                                        state.pinTab(it)
                                    }
                                },
                            ) {
                                AnimatedContent(isPinned) {
                                    if (it) {
                                        FAIcon(
                                            imageVector = FontAwesomeIcons.Solid.ThumbtackSlash,
                                            contentDescription = composeString(ComposeUiString.tab_settings_add),
                                        )
                                    } else {
                                        FAIcon(
                                            imageVector = FontAwesomeIcons.Solid.Thumbtack,
                                            contentDescription = composeString(ComposeUiString.tab_settings_remove),
                                        )
                                    }
                                }
                            }
                        }

                        var showDropdown by remember {
                            mutableStateOf(false)
                        }
                        PlatformIconButton(onClick = { showDropdown = true }) {
                            Box {
                                FAIcon(
                                    imageVector = FontAwesomeIcons.Solid.EllipsisVertical,
                                    contentDescription = composeString(ComposeUiString.more),
                                )
                                PlatformDropdownMenu(
                                    expanded = showDropdown,
                                    onDismissRequest = { showDropdown = false },
                                ) {
                                    PlatformDropdownMenuItem(
                                        text = {
                                            PlatformText(
                                                text = composeString(ComposeUiString.edit_rss_source),
                                            )
                                        },
                                        onClick = {
                                            onEdit.invoke(it.id)
                                            showDropdown = false
                                        },
                                        leadingIcon = {
                                            FAIcon(
                                                imageVector = FontAwesomeIcons.Solid.Pen,
                                                contentDescription = composeString(ComposeUiString.edit_rss_source),
                                            )
                                        },
                                    )
                                    PlatformDropdownMenuItem(
                                        text = {
                                            PlatformText(
                                                text = composeString(ComposeUiString.delete_rss_source),
                                                color = PlatformTheme.colorScheme.error,
                                            )
                                        },
                                        onClick = {
                                            state.delete(it.id)
                                            showDropdown = false
                                        },
                                        leadingIcon = {
                                            FAIcon(
                                                imageVector = FontAwesomeIcons.Solid.Trash,
                                                contentDescription = composeString(ComposeUiString.delete_rss_source),
                                                tint = PlatformTheme.colorScheme.error,
                                            )
                                        },
                                    )
                                }
                            }
                        }
                    }
                },
            )
        }
    }
}

package dev.dimension.flare.ui.component.status

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import dev.dimension.flare.ui.component.BilingualDivider
import dev.dimension.flare.ui.component.BilingualTextDefaults
import dev.dimension.flare.ui.component.DateTimeText
import dev.dimension.flare.ui.component.LocalTimelineAppearance
import dev.dimension.flare.ui.component.NetworkImage
import dev.dimension.flare.ui.component.TranslationBar
import dev.dimension.flare.ui.component.accessibleDescription
import dev.dimension.flare.ui.component.asBilingualOriginal
import dev.dimension.flare.ui.component.platform.PlatformText
import dev.dimension.flare.ui.model.ClickContext
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.strings.ComposeUiString
import dev.dimension.flare.ui.strings.composeString
import dev.dimension.flare.ui.theme.PlatformTheme

@Composable
internal fun FeedComponent(
    data: UiTimelineV2.Feed,
    modifier: Modifier = Modifier,
) {
    val uriHandler = LocalUriHandler.current
    val openArticleLabel = composeString(ComposeUiString.feed_open_article)
    val appearance = LocalTimelineAppearance.current
    val showOriginal = appearance.aiConfig.showOriginalWithTranslation
    val visibleTitleParts = data.visibleTitleParts(showOriginal)
    val visibleDescriptionParts = data.visibleDescriptionParts(showOriginal)
    Column(
        modifier =
            Modifier
                .clickable(onClickLabel = openArticleLabel) {
                    data.onClicked.invoke(
                        ClickContext(uriHandler::openUri),
                    )
                }.padding(
                    horizontal = StatusComponentDefaults.horizontalPadding,
                    vertical = 8.dp,
                ).then(modifier),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        ) {
            data.source.media?.let {
                NetworkImage(
                    it,
                    contentDescription = data.source.name,
                    modifier = Modifier.size(16.dp),
                )
            }
            PlatformText(
                text = data.source.name,
                style = PlatformTheme.typography.caption,
                modifier = Modifier.weight(1f),
                maxLines = 1,
            )
            data.actualCreatedAt?.let {
                DateTimeText(
                    it,
                    style = PlatformTheme.typography.caption,
                    color = PlatformTheme.colorScheme.caption,
                )
            }
        }
        data.translationBar?.takeIf { appearance.showTranslateButton }?.let { bar ->
            TranslationBar(
                state = bar,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        if (visibleTitleParts.size > 1) {
            Column(verticalArrangement = Arrangement.spacedBy(BilingualTextDefaults.Spacing)) {
                PlatformText(
                    text = visibleTitleParts[0],
                    style = PlatformTheme.typography.title.asBilingualOriginal(),
                    color = StatusComponentDefaults.secondaryColor,
                )
                BilingualDivider()
                PlatformText(
                    text = visibleTitleParts[1],
                    style = PlatformTheme.typography.title,
                )
            }
        } else {
            visibleTitleParts.firstOrNull()?.let { title ->
                PlatformText(
                    text = title,
                    style = PlatformTheme.typography.title,
                )
            }
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (visibleDescriptionParts.isNotEmpty()) {
                val descModifier =
                    if (data.media != null) {
                        Modifier.weight(1f)
                    } else {
                        Modifier
                    }
                if (visibleDescriptionParts.size > 1) {
                    Column(
                        modifier = descModifier,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        val originalDescColor =
                            StatusComponentDefaults.secondaryColor.let { base ->
                                base.copy(alpha = base.alpha * 0.72f)
                            }
                        PlatformText(
                            text = visibleDescriptionParts[0],
                            style = PlatformTheme.typography.caption.asBilingualOriginal(),
                            maxLines = 3,
                            color = originalDescColor,
                        )
                        BilingualDivider()
                        PlatformText(
                            text = visibleDescriptionParts[1],
                            style = PlatformTheme.typography.caption,
                            maxLines = 4,
                            color = PlatformTheme.colorScheme.caption,
                        )
                    }
                } else {
                    PlatformText(
                        text = visibleDescriptionParts.first(),
                        style = PlatformTheme.typography.caption,
                        maxLines = 5,
                        color = PlatformTheme.colorScheme.caption,
                        modifier = descModifier,
                    )
                }
            }
            data.media?.let {
                NetworkImage(
                    model = it,
                    contentDescription = it.accessibleDescription(),
                    modifier =
                        Modifier
                            .let {
                                if (visibleDescriptionParts.isNotEmpty()) {
                                    it.size(80.dp)
                                } else {
                                    it.aspectRatio(16f / 9f)
                                }
                            }.clip(
                                PlatformTheme.shapes.medium,
                            ),
                )
            }
        }
    }
}

package dev.dimension.flare.ui.component.status

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.dimension.flare.ui.component.AvatarComponent
import dev.dimension.flare.ui.component.AvatarScaleRole
import dev.dimension.flare.ui.component.BilingualDivider
import dev.dimension.flare.ui.component.DateTimeText
import dev.dimension.flare.ui.component.FlareDividerDefaults
import dev.dimension.flare.ui.component.LocalPostLineSpacing
import dev.dimension.flare.ui.component.LocalTimelineAppearance
import dev.dimension.flare.ui.component.NetworkImage
import dev.dimension.flare.ui.component.RichText
import dev.dimension.flare.ui.component.TranslationBar
import dev.dimension.flare.ui.component.asBilingualOriginal
import dev.dimension.flare.ui.component.platform.PlatformText
import dev.dimension.flare.ui.component.scaledAvatarSize
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.TranslationDisplayState
import dev.dimension.flare.ui.model.UiMedia
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.strings.ComposeUiString
import dev.dimension.flare.ui.strings.composeString
import dev.dimension.flare.ui.theme.PlatformContentColor
import dev.dimension.flare.ui.theme.PlatformTheme

@Composable
internal fun ReplyPreviewComponent(
    preview: UiTimelineV2.ReplyPreview,
    showMedia: Boolean,
) {
    val uriHandler = LocalUriHandler.current
    val target = preview.target as? ClickEvent.Deeplink
    var expanded by rememberSaveable(target) { mutableStateOf(false) }
    val isExpanded = expanded && preview.canExpandInline
    val items = if (isExpanded) preview.items else preview.items.take(preview.collapsedItemCount)
    val guideColor = FlareDividerDefaults.color
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .drawBehind {
                    if (items.isNotEmpty()) {
                        val width = 1.dp.toPx()
                        val start = if (layoutDirection == LayoutDirection.Ltr) 0f else size.width - width
                        drawRect(guideColor, topLeft = Offset(start, 0f), size = Size(width, size.height))
                    }
                }.padding(start = 12.dp, top = 2.dp, bottom = 2.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        items.forEach { reply ->
            key(reply.accountType, reply.statusKey) {
                ReplyPreviewRow(reply, limitText = target != null, showMedia = showMedia)
            }
        }
        if (target != null || preview.canExpandInline) {
            val count = preview.actionCount
            val label =
                when {
                    isExpanded -> composeString(ComposeUiString.mastodon_item_show_less)
                    count != null -> composeString(ComposeUiString.reply_preview_view_all_count, count)
                    target != null -> composeString(ComposeUiString.reply_preview_view_all)
                    else -> composeString(ComposeUiString.reply_preview_show_more)
                }
            PlatformText(
                text = label,
                style = replyPreviewSecondaryTextStyle(),
                color = PlatformTheme.colorScheme.primary,
                fontWeight = FontWeight.Medium,
                modifier =
                    Modifier
                        .clickable(role = Role.Button) {
                            if (target != null) uriHandler.openUri(target.url) else expanded = !expanded
                        }.padding(vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun ReplyPreviewRow(
    reply: UiTimelineV2.Post,
    limitText: Boolean,
    showMedia: Boolean,
) {
    val appearance = LocalTimelineAppearance.current
    val translated = reply.translationDisplayState == TranslationDisplayState.Translated
    val showOriginal = appearance.aiConfig.showOriginalWithTranslation
    val warnings = reply.contentWarning?.visiblePostText(translated, showOriginal).orEmpty()
    val canRevealWarning = !appearance.expandContentWarning && warnings.any { !it.isEmpty }
    var warningRevealed by rememberSaveable(reply.content.original, reply.contentWarning?.original) { mutableStateOf(false) }
    val bodyVisible = !canRevealWarning || warningRevealed
    val contents = if (bodyVisible) reply.content.visiblePostText(translated, showOriginal) else warnings
    val thumbnail =
        if (bodyVisible && showMedia && appearance.showMedia && (appearance.showSensitiveContent || !reply.sensitive)) {
            reply.images.filterIsInstance<UiMedia.Image>().firstOrNull { appearance.showSensitiveContent || !it.sensitive }
        } else {
            null
        }
    val uriHandler = LocalUriHandler.current
    val target = reply.clickEvent as? ClickEvent.Deeplink
    Row(
        modifier =
            Modifier.fillMaxWidth().let {
                if (target == null) it else it.clickable(role = Role.Button) { uriHandler.openUri(target.url) }
            },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            reply.user?.let { user ->
                val subtitle = reply.authorSubtitle
                val showSubtitle = subtitle.isNotBlank()
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    AvatarComponent(
                        data = user.avatar,
                        size = scaledAvatarSize(AvatarScaleRole.Inline),
                        modifier = Modifier.background(PlatformTheme.colorScheme.outline),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        RichText(
                            user.name,
                            modifier =
                                Modifier.alignByBaseline().layout { measurable, constraints ->
                                    val maxWidth =
                                        if (showSubtitle && constraints.hasBoundedWidth) {
                                            (constraints.maxWidth * 0.6f).toInt().coerceAtLeast(constraints.minWidth)
                                        } else {
                                            constraints.maxWidth
                                        }
                                    val name = measurable.measure(constraints.copy(maxWidth = maxWidth))
                                    layout(name.width, name.height) { name.placeRelative(0, 0) }
                                },
                            maxLines = 1,
                            textStyle = PlatformTheme.typography.postBody.copy(fontWeight = FontWeight.SemiBold),
                        )
                        if (showSubtitle) {
                            PlatformText(
                                text = subtitle,
                                modifier = Modifier.alignByBaseline(),
                                style = replyPreviewSecondaryTextStyle(),
                                color = StatusComponentDefaults.secondaryColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
            reply.translationBar?.takeIf { appearance.showTranslateButton }?.let { bar ->
                TranslationBar(
                    state = bar,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            val nonEmptyContents = contents.filter { !it.isEmpty }
            val isBilingual = nonEmptyContents.size > 1
            nonEmptyContents.forEachIndexed { index, text ->
                val isOriginalInBilingual = isBilingual && index == 0
                RichText(
                    text,
                    maxLines = if (limitText) 3 else Int.MAX_VALUE,
                    color = if (isOriginalInBilingual) StatusComponentDefaults.secondaryColor else PlatformContentColor.current,
                    textStyle =
                        if (isOriginalInBilingual) {
                            PlatformTheme.typography.postBody.asBilingualOriginal()
                        } else {
                            PlatformTheme.typography.postBody
                        },
                    postLineSpacing = LocalPostLineSpacing.current,
                )
                if (isOriginalInBilingual) {
                    BilingualDivider(modifier = Modifier.padding(vertical = 4.dp))
                }
            }
            if (canRevealWarning) {
                PlatformText(
                    text =
                        composeString(
                            if (warningRevealed) {
                                ComposeUiString.mastodon_item_show_less
                            } else {
                                ComposeUiString.mastodon_item_show_more
                            },
                        ),
                    style = PlatformTheme.typography.postBody,
                    color = PlatformTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                    modifier =
                        Modifier
                            .clickable(role = Role.Button) { warningRevealed = !warningRevealed }
                            .padding(vertical = 4.dp),
                )
            }
            DateTimeText(
                data = reply.createdAt,
                style = replyPreviewSecondaryTextStyle(),
                color = PlatformTheme.colorScheme.caption,
            )
        }
        if (thumbnail != null) {
            NetworkImage(
                model = thumbnail.preview,
                contentDescription = thumbnail.description?.takeIf { it.isNotBlank() },
                modifier = Modifier.size(42.dp).clip(PlatformTheme.shapes.small),
            )
        }
    }
}

@Composable
private fun replyPreviewSecondaryTextStyle(): TextStyle {
    val postBody = PlatformTheme.typography.postBody
    return postBody.copy(
        fontSize = (postBody.fontSize.value - 2).coerceAtLeast(1f).sp,
        lineHeight = TextUnit.Unspecified,
    )
}

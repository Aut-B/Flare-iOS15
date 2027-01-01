package dev.dimension.flare.ui.component.status

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastForEach
import androidx.compose.ui.zIndex
import compose.icons.FontAwesomeIcons
import compose.icons.fontawesomeicons.Solid
import compose.icons.fontawesomeicons.solid.Check
import compose.icons.fontawesomeicons.solid.Xmark
import dev.dimension.flare.data.datasource.microblog.ActionMenu
import dev.dimension.flare.data.model.PostActionStyle
import dev.dimension.flare.data.model.TimelineDisplayMode
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.model.vvoHost
import dev.dimension.flare.ui.component.AvatarComponent
import dev.dimension.flare.ui.component.AvatarScaleRole
import dev.dimension.flare.ui.component.FAIcon
import dev.dimension.flare.ui.component.LocalTimelineAppearance
import dev.dimension.flare.ui.component.VerticalDivider
import dev.dimension.flare.ui.component.platform.PlatformButton
import dev.dimension.flare.ui.component.platform.PlatformFilledTonalButton
import dev.dimension.flare.ui.component.platform.PlatformText
import dev.dimension.flare.ui.component.platform.PlatformTextStyle
import dev.dimension.flare.ui.component.scaledAvatarSize
import dev.dimension.flare.ui.component.toImageVector
import dev.dimension.flare.ui.model.ClickContext
import dev.dimension.flare.ui.model.UiIcon
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.asTimelinePostItem
import dev.dimension.flare.ui.model.mapper.MisskeyAchievement
import dev.dimension.flare.ui.strings.ComposeUiString
import dev.dimension.flare.ui.strings.composeString
import dev.dimension.flare.ui.theme.PlatformContentColor
import dev.dimension.flare.ui.theme.PlatformTheme
import dev.dimension.flare.ui.theme.isLightTheme
import dev.dimension.flare.ui.theme.screenHorizontalPadding

@Composable
internal fun UiTimelineComponent(
    item: UiTimelineV2,
    modifier: Modifier = Modifier,
    detailStatusKey: MicroBlogKey? = null,
) {
    val isGallery = LocalEffectiveTimelineDisplayMode.current == TimelineDisplayMode.Gallery
    val horizontalPadding = if (isGallery) screenHorizontalPadding else StatusComponentDefaults.horizontalPadding
    when (item) {
        is UiTimelineV2.Gap -> {
            PlatformButton(
                onClick = { item.onActivate?.invoke {} },
                enabled = !item.loading,
                modifier = modifier.fillMaxWidth().padding(horizontal = if (isGallery) 8.dp else horizontalPadding, vertical = 8.dp),
            ) {
                dev.dimension.flare.ui.component.platform.PlatformText(
                    composeString(
                        when {
                            item.loading -> ComposeUiString.timeline_loading_missing_posts
                            item.failed -> ComposeUiString.timeline_retry_missing_posts
                            else -> ComposeUiString.timeline_load_missing_posts
                        },
                    ),
                )
            }
        }

        is UiTimelineV2.Post -> {
            StatusContent(
                data = item.asTimelinePostItem() ?: return,
                detailStatusKey = detailStatusKey,
                modifier = modifier,
            )
        }

        is UiTimelineV2.TimelinePostItem -> {
            StatusContent(
                data = item,
                detailStatusKey = detailStatusKey,
                modifier = modifier,
            )
        }

        is UiTimelineV2.User -> {
            UserContent(
                item,
                modifier =
                    modifier.padding(horizontal = horizontalPadding, vertical = 8.dp),
            )
        }

        is UiTimelineV2.UserList -> {
            UserListContent(
                data = item,
                modifier =
                    modifier.padding(horizontal = horizontalPadding, vertical = 8.dp),
            )
        }

        is UiTimelineV2.Feed -> {
            FeedComponent(
                data = item,
                modifier = modifier,
            )
        }

        is UiTimelineV2.Message -> {
            TopMessageComponent(
                data = item,
                topMessageOnly = true,
                modifier =
                    modifier
                        .padding(horizontal = horizontalPadding, vertical = 8.dp)
                        .fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun UserContent(
    item: UiTimelineV2.User,
    modifier: Modifier = Modifier,
) {
    val uriHandler = LocalUriHandler.current
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item.message?.let { message ->
            TopMessageComponent(
                data = message,
                topMessageOnly = false,
                modifier =
                    Modifier
                        .fillMaxWidth(),
            )
        }
        CommonStatusHeaderComponent(
            data = item.value,
            onUserClick = {
                item.value.onClicked.invoke(
                    ClickContext(
                        launcher = {
                            uriHandler.openUri(it)
                        },
                    ),
                )
            },
        )
        if (item.button.isNotEmpty()) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item.button.fastForEach { button ->
                    when ((button.text as? ActionMenu.Item.Text.Localized)?.type) {
                        ActionMenu.Item.Text.Localized.Type.AcceptFollowRequest -> {
                            PlatformFilledTonalButton(
                                onClick = {
                                    button.onClicked.invoke(
                                        ClickContext(
                                            launcher = {
                                                uriHandler.openUri(it)
                                            },
                                        ),
                                    )
                                },
                            ) {
                                FAIcon(
                                    FontAwesomeIcons.Solid.Check,
                                    contentDescription =
                                        composeString(
                                            ComposeUiString.notification_item_accept_follow_request,
                                        ),
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                PlatformText(
                                    text =
                                        composeString(
                                            ComposeUiString.notification_item_accept_follow_request,
                                        ),
                                )
                            }
                        }

                        ActionMenu.Item.Text.Localized.Type.RejectFollowRequest -> {
                            PlatformButton(
                                onClick = {
                                    button.onClicked.invoke(
                                        ClickContext(
                                            launcher = {
                                                uriHandler.openUri(it)
                                            },
                                        ),
                                    )
                                },
                                content = {
                                    FAIcon(
                                        FontAwesomeIcons.Solid.Xmark,
                                        contentDescription =
                                            composeString(
                                                ComposeUiString.notification_item_reject_follow_request,
                                            ),
                                        tint = PlatformTheme.colorScheme.error,
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    PlatformText(
                                        text =
                                            composeString(
                                                ComposeUiString.notification_item_reject_follow_request,
                                            ),
                                        color = PlatformTheme.colorScheme.error,
                                    )
                                },
                            )
                        }

                        else -> {}
                    }
                }
            }
        }
    }
}

@Composable
private fun UserListContent(
    data: UiTimelineV2.UserList,
    modifier: Modifier = Modifier,
) {
    val uriHandler = LocalUriHandler.current
    val lightTheme = isLightTheme()
    val quoteSurfaceColor =
        PlatformTheme.colorScheme.cardAlt.copy(
            alpha = if (lightTheme) 0.42f else 0.36f,
        )
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        data.message?.let { message ->
            TopMessageComponent(
                data = message,
                topMessageOnly = false,
                modifier =
                    Modifier
                        .fillMaxWidth(),
            )
        }
        when {
            data.users.size == 1 -> {
                val user = data.users.first()
                CompositionLocalProvider(
                    PlatformTextStyle provides PlatformTheme.typography.body.merge(PlatformTextStyle.current),
                ) {
                    CommonStatusHeaderComponent(
                        data = user,
                        onUserClick = {
                            user.onClicked.invoke(
                                ClickContext(
                                    launcher = {
                                        uriHandler.openUri(it)
                                    },
                                ),
                            )
                        },
                    )
                }
            }

            data.users.size > 1 -> {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    items(
                        count = data.users.size,
                        key = { index -> "${data.users[index].key}:$index" },
                    ) { index ->
                        val user = data.users[index]
                        val displayName = user.name.innerText.ifBlank { user.handle.display }
                        Box(
                            modifier =
                                Modifier
                                    .size(44.dp)
                                    .clip(CircleShape)
                                    .clickable {
                                        user.onClicked.invoke(
                                            ClickContext(
                                                launcher = {
                                                    uriHandler.openUri(it)
                                                },
                                            ),
                                        )
                                    },
                            contentAlignment = Alignment.Center,
                        ) {
                            AvatarComponent(
                                data = user.avatar,
                                size = 36.dp,
                                contentDescription = composeString(ComposeUiString.profile_open_user, displayName),
                                modifier =
                                    Modifier.border(
                                        width = 1.dp,
                                        color = PlatformTheme.colorScheme.cardAlt,
                                        shape = CircleShape,
                                    ),
                            )
                        }
                    }
                }
                val showsSummary =
                    data.message?.user == null &&
                        data.message?.type !is UiTimelineV2.Message.Type.Raw
                if (showsSummary) {
                    val names =
                        data.users
                            .map { user ->
                                user.name.innerText
                                    .ifBlank { user.handle.display }
                                    .trim()
                            }.filter { it.isNotEmpty() }
                    val summaryText =
                        when {
                            names.isEmpty() -> {
                                null
                            }

                            names.size == 1 -> {
                                names[0]
                            }

                            names.size == 2 -> {
                                "${names[0]}, ${names[1]}"
                            }

                            names.size == 3 -> {
                                composeString(
                                    ComposeUiString.notification_actor_summary_one_other,
                                    "${names[0]}, ${names[1]}",
                                )
                            }

                            else -> {
                                composeString(
                                    ComposeUiString.notification_actor_summary_others,
                                    "${names[0]}, ${names[1]}",
                                    names.size - 2,
                                )
                            }
                        }
                    if (summaryText != null) {
                        PlatformText(
                            text = summaryText,
                            style = PlatformTheme.typography.caption,
                            color = StatusComponentDefaults.secondaryColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
        val status = data.post
        if (status != null) {
            CompositionLocalProvider(
                LocalStatusQuoteAttachmentShape provides StatusComponentDefaults.quoteAttachmentShape,
                LocalStatusBackgroundColor provides quoteSurfaceColor,
                LocalTimelineAppearance provides
                    LocalTimelineAppearance.current.copy(
                        postActionStyle = PostActionStyle.Hidden,
                    ),
            ) {
                CommonStatusComponent(
                    item = status,
                    modifier =
                        Modifier
                            .clip(StatusComponentDefaults.quoteShape)
                            .background(quoteSurfaceColor)
                            .padding(StatusComponentDefaults.quotePadding),
                    isQuote = true,
                )
            }
        }
    }
}

@Composable
private fun StatusContent(
    data: UiTimelineV2.TimelinePostItem,
    detailStatusKey: MicroBlogKey?,
    modifier: Modifier = Modifier,
) {
    val post = data.displayPost
    val presentation = data.presentation
    val appearance = LocalTimelineAppearance.current
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (presentation.inlineParents.any()) {
            val postAvatarSize = scaledAvatarSize(AvatarScaleRole.Post)
            Layout(
                content = {
                    CompositionLocalProvider(
                        LocalTimelineAppearance provides
                            appearance.copy(
                                fullWidthPost = false,
                            ),
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            presentation.inlineParents.fastForEach {
                                val parentShowsActions =
                                    it.displayPost.hasVisiblePostActions(
                                        appearance = appearance,
                                        isDetail = false,
                                    )
                                CommonStatusComponent(
                                    item = it.displayPost,
                                    quotes = it.presentation.quotes,
                                    isDetail = false,
                                    showReplyTo = false,
                                    allowMediaCarousel = true,
                                    carouselOuterHorizontalPadding = StatusComponentDefaults.horizontalPadding,
                                    modifier =
                                        Modifier.padding(
                                            start = StatusComponentDefaults.horizontalPadding,
                                            top = StatusComponentDefaults.topPadding,
                                            end = StatusComponentDefaults.horizontalPadding,
                                            bottom = StatusComponentDefaults.postBottomPadding(parentShowsActions),
                                        ),
                                )
                            }
                        }
                    }
                    VerticalDivider(
                        modifier =
                            Modifier
                                .zIndex(-1f)
                                .padding(
                                    start = StatusComponentDefaults.horizontalPadding,
                                ).padding(
                                    start = postAvatarSize / 2,
                                ).padding(
                                    top = postAvatarSize / 2,
                                ).let {
                                    if (presentation.message == null) {
                                        it.offset(y = postAvatarSize / 2)
                                    } else {
                                        it
                                    }
                                },
                    )
                },
                measurePolicy = { measurables, constraints ->
                    val divider = measurables.last()
                    val content = measurables.first()
                    val placeables = content.measure(constraints)
                    val dividerPlaceable =
                        divider.measure(
                            Constraints(
                                maxWidth = constraints.maxWidth,
                                minWidth = constraints.minWidth,
                                maxHeight = placeables.measuredHeight,
                                minHeight = placeables.measuredHeight,
                            ),
                        )
                    layout(
                        width = placeables.width,
                        height = placeables.height,
                    ) {
                        dividerPlaceable.placeRelative(
                            x = 0,
                            y = 0,
                        )
                        placeables.placeRelative(0, 0)
                    }
                },
            )
        }
        Column {
            presentation.message?.let { message ->
                TopMessageComponent(
                    data = message,
                    topMessageOnly = false,
                    isPost = true,
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .padding(top = StatusComponentDefaults.topPadding)
                            .padding(
                                horizontal = StatusComponentDefaults.horizontalPadding,
                            ),
                )
            }
            val isDetail = post.statusKey == detailStatusKey
            val showsActions =
                post.hasVisiblePostActions(
                    appearance = appearance,
                    isDetail = isDetail,
                )
            CommonStatusComponent(
                item = post,
                isDetail = isDetail,
                maxLines = Int.MAX_VALUE.takeIf { detailStatusKey?.host == vvoHost },
                showReplyTo = presentation.inlineParents.isEmpty(),
                allowMediaCarousel = true,
                carouselOuterHorizontalPadding = StatusComponentDefaults.horizontalPadding,
                modifier =
                    Modifier
                        .padding(
                            horizontal = StatusComponentDefaults.horizontalPadding,
                        ).padding(
                            top = if (presentation.message == null) StatusComponentDefaults.topPadding else 2.dp,
                            bottom = StatusComponentDefaults.postBottomPadding(showsActions),
                        ),
                quotes = presentation.quotes,
                replyPreview = presentation.replyPreview,
            )
        }
    }
}

@Composable
private fun TopMessageComponent(
    data: UiTimelineV2.Message,
    topMessageOnly: Boolean,
    modifier: Modifier = Modifier,
    isPost: Boolean = false,
) {
    val appearance = LocalTimelineAppearance.current
    val isGallery = LocalEffectiveTimelineDisplayMode.current == TimelineDisplayMode.Gallery
    val usePostStyle = isPost || !isGallery
    val uriHandler = LocalUriHandler.current
    val icon = data.icon.toImageVector()
    val text: String? =
        when (val type = data.type) {
            is UiTimelineV2.Message.Type.Raw -> {
                type.content
            }

            is UiTimelineV2.Message.Type.Unknown -> {
                type.rawType.ifBlank { null }
            }

            is UiTimelineV2.Message.Type.Localized -> {
                when (type.data) {
                    UiTimelineV2.Message.Type.Localized.MessageId.Mention -> {
                        composeString(ComposeUiString.mastodon_notification_item_mentioned_you)
                    }

                    UiTimelineV2.Message.Type.Localized.MessageId.NewPost -> {
                        composeString(ComposeUiString.mastodon_notification_item_posted_status)
                    }

                    UiTimelineV2.Message.Type.Localized.MessageId.Repost -> {
                        composeString(ComposeUiString.mastodon_notification_item_reblogged_your_status)
                    }

                    UiTimelineV2.Message.Type.Localized.MessageId.Follow -> {
                        composeString(ComposeUiString.mastodon_notification_item_followed_you)
                    }

                    UiTimelineV2.Message.Type.Localized.MessageId.FollowRequest -> {
                        composeString(ComposeUiString.mastodon_notification_item_requested_follow)
                    }

                    UiTimelineV2.Message.Type.Localized.MessageId.Favourite -> {
                        composeString(ComposeUiString.mastodon_notification_item_favourited_your_status)
                    }

                    UiTimelineV2.Message.Type.Localized.MessageId.PollEnded -> {
                        composeString(ComposeUiString.mastodon_notification_item_poll_ended)
                    }

                    UiTimelineV2.Message.Type.Localized.MessageId.PostUpdated -> {
                        composeString(ComposeUiString.mastodon_notification_item_updated_status)
                    }

                    UiTimelineV2.Message.Type.Localized.MessageId.Reply -> {
                        composeString(ComposeUiString.misskey_notification_item_replied_to_you)
                    }

                    UiTimelineV2.Message.Type.Localized.MessageId.Quote -> {
                        composeString(ComposeUiString.misskey_notification_item_quoted_your_status)
                    }

                    UiTimelineV2.Message.Type.Localized.MessageId.Reaction -> {
                        composeString(ComposeUiString.misskey_notification_item_reacted_to_your_status)
                    }

                    UiTimelineV2.Message.Type.Localized.MessageId.FollowRequestAccepted -> {
                        composeString(ComposeUiString.misskey_notification_item_follow_request_accepted)
                    }

                    UiTimelineV2.Message.Type.Localized.MessageId.ScheduledNotePosted -> {
                        composeString(ComposeUiString.misskey_notification_item_scheduled_note_posted)
                    }

                    UiTimelineV2.Message.Type.Localized.MessageId.ScheduledNotePostFailed -> {
                        composeString(ComposeUiString.misskey_notification_item_scheduled_note_post_failed)
                    }

                    UiTimelineV2.Message.Type.Localized.MessageId.RoleAssigned -> {
                        composeString(ComposeUiString.misskey_notification_item_role_assigned)
                    }

                    UiTimelineV2.Message.Type.Localized.MessageId.ChatRoomInvitationReceived -> {
                        composeString(ComposeUiString.misskey_notification_item_chat_room_invitation_received)
                    }

                    UiTimelineV2.Message.Type.Localized.MessageId.AchievementEarned -> {
                        runCatching {
                            MisskeyAchievement.valueOf(type.args.getOrNull(0).orEmpty())
                        }.getOrNull()?.let { achievement ->
                            composeString(
                                ComposeUiString.misskey_notification_item_achievement_earned,
                                composeString(achievement.titleResId),
                                composeString(achievement.descriptionResId),
                            )
                        }
                            ?: composeString(
                                ComposeUiString.misskey_notification_item_achievement_earned,
                                type.args.getOrNull(0).orEmpty(),
                                "",
                            )
                    }

                    UiTimelineV2.Message.Type.Localized.MessageId.App -> {
                        composeString(ComposeUiString.misskey_notification_item_app)
                    }

                    UiTimelineV2.Message.Type.Localized.MessageId.ExportCompleted -> {
                        composeString(ComposeUiString.misskey_notification_item_export_completed)
                    }

                    UiTimelineV2.Message.Type.Localized.MessageId.Test -> {
                        composeString(ComposeUiString.misskey_notification_item_test)
                    }

                    UiTimelineV2.Message.Type.Localized.MessageId.Login -> {
                        composeString(ComposeUiString.misskey_notification_item_login)
                    }

                    UiTimelineV2.Message.Type.Localized.MessageId.CreateToken -> {
                        composeString(ComposeUiString.misskey_notification_item_create_token)
                    }

                    UiTimelineV2.Message.Type.Localized.MessageId.StarterpackJoined -> {
                        composeString(ComposeUiString.bluesky_notification_item_starterpack_joined)
                    }

                    UiTimelineV2.Message.Type.Localized.MessageId.Pinned -> {
                        composeString(ComposeUiString.mastodon_item_pinned)
                    }

                    UiTimelineV2.Message.Type.Localized.MessageId.Like -> {
                        composeString(ComposeUiString.vvo_notification_like)
                    }
                }
            }
        }

    if (text != null) {
        val defaultIconColor =
            when {
                usePostStyle -> StatusComponentDefaults.secondaryColor
                topMessageOnly -> PlatformContentColor.current
                else -> PlatformTheme.colorScheme.caption
            }
        val iconColor =
            if (LocalUseSemanticNotificationIcons.current) {
                semanticNotificationIconColor(data.icon, fallback = defaultIconColor)
            } else {
                defaultIconColor
            }
        StatusRetweetHeaderComponent(
            icon = icon,
            user = data.user,
            text = text,
            isPost = usePostStyle,
            standalone = topMessageOnly && usePostStyle,
            isAbovePost = isPost && !isGallery,
            iconColor = iconColor,
            textColor = if (topMessageOnly && !isGallery) StatusComponentDefaults.contentColor else defaultIconColor,
            textStyle =
                if (usePostStyle) {
                    PlatformTheme.typography.postBody
                } else if (topMessageOnly) {
                    PlatformTextStyle.current
                } else {
                    PlatformTheme.typography.caption
                },
            modifier =
                Modifier
                    .clickable {
                        data.onClicked.invoke(
                            ClickContext(
                                launcher = {
                                    uriHandler.openUri(it)
                                },
                            ),
                        )
                    }.let {
                        if (!appearance.fullWidthPost && !topMessageOnly) {
                            val avatarSize = scaledAvatarSize(if (isPost) AvatarScaleRole.Post else AvatarScaleRole.Standard)
                            it.padding(
                                start =
                                    if (usePostStyle) {
                                        val iconSize =
                                            with(LocalDensity.current) {
                                                PlatformTheme.typography.postBody.fontSize
                                                    .toDp()
                                            }
                                        (avatarSize - iconSize).coerceAtLeast(0.dp)
                                    } else {
                                        (avatarSize - PlatformTheme.typography.caption.fontSize.value.dp).coerceAtLeast(0.dp)
                                    },
                            )
                        } else {
                            it
                        }
                    }.then(modifier)
                    .fillMaxWidth(),
        )
    }
}

@Composable
private fun semanticNotificationIconColor(
    icon: UiIcon,
    fallback: Color,
): Color {
    val light = isLightTheme()
    return when (icon) {
        UiIcon.Like,
        UiIcon.Unlike,
        UiIcon.Heart,
        UiIcon.Favourite,
        UiIcon.React,
        -> if (light) Color(0xFFE91E63) else Color(0xFFF472B6)

        UiIcon.Retweet,
        UiIcon.Unretweet,
        -> PlatformTheme.colorScheme.retweetColor

        UiIcon.Reply,
        UiIcon.Comment,
        UiIcon.Quote,
        UiIcon.Mention,
        -> PlatformTheme.colorScheme.primary

        UiIcon.Follow -> if (light) Color(0xFF5C6BC0) else Color(0xFF9FA8DA)

        UiIcon.Poll -> if (light) Color(0xFF8E24AA) else Color(0xFFCE93D8)

        else -> fallback
    }
}

private val MisskeyAchievement.titleResId: ComposeUiString
    get() =
        when (this) {
            MisskeyAchievement.NOTES1 -> {
                ComposeUiString.misskey_achievement_notes1_title
            }

            MisskeyAchievement.NOTES10 -> {
                ComposeUiString.misskey_achievement_notes10_title
            }

            MisskeyAchievement.NOTES100 -> {
                ComposeUiString.misskey_achievement_notes100_title
            }

            MisskeyAchievement.NOTES500 -> {
                ComposeUiString.misskey_achievement_notes500_title
            }

            MisskeyAchievement.NOTES1000 -> {
                ComposeUiString.misskey_achievement_notes1000_title
            }

            MisskeyAchievement.NOTES5000 -> {
                ComposeUiString.misskey_achievement_notes5000_title
            }

            MisskeyAchievement.NOTES10000 -> {
                ComposeUiString.misskey_achievement_notes10000_title
            }

            MisskeyAchievement.NOTES20000 -> {
                ComposeUiString.misskey_achievement_notes20000_title
            }

            MisskeyAchievement.NOTES30000 -> {
                ComposeUiString.misskey_achievement_notes30000_title
            }

            MisskeyAchievement.NOTES40000 -> {
                ComposeUiString.misskey_achievement_notes40000_title
            }

            MisskeyAchievement.NOTES50000 -> {
                ComposeUiString.misskey_achievement_notes50000_title
            }

            MisskeyAchievement.NOTES60000 -> {
                ComposeUiString.misskey_achievement_notes60000_title
            }

            MisskeyAchievement.NOTES70000 -> {
                ComposeUiString.misskey_achievement_notes70000_title
            }

            MisskeyAchievement.NOTES80000 -> {
                ComposeUiString.misskey_achievement_notes80000_title
            }

            MisskeyAchievement.NOTES90000 -> {
                ComposeUiString.misskey_achievement_notes90000_title
            }

            MisskeyAchievement.NOTES100000 -> {
                ComposeUiString.misskey_achievement_notes100000_title
            }

            MisskeyAchievement.LOGIN3 -> {
                ComposeUiString.misskey_achievement_login3_title
            }

            MisskeyAchievement.LOGIN7 -> {
                ComposeUiString.misskey_achievement_login7_title
            }

            MisskeyAchievement.LOGIN15 -> {
                ComposeUiString.misskey_achievement_login15_title
            }

            MisskeyAchievement.LOGIN30 -> {
                ComposeUiString.misskey_achievement_login30_title
            }

            MisskeyAchievement.LOGIN60 -> {
                ComposeUiString.misskey_achievement_login60_title
            }

            MisskeyAchievement.LOGIN100 -> {
                ComposeUiString.misskey_achievement_login100_title
            }

            MisskeyAchievement.LOGIN200 -> {
                ComposeUiString.misskey_achievement_login200_title
            }

            MisskeyAchievement.LOGIN300 -> {
                ComposeUiString.misskey_achievement_login300_title
            }

            MisskeyAchievement.LOGIN400 -> {
                ComposeUiString.misskey_achievement_login400_title
            }

            MisskeyAchievement.LOGIN500 -> {
                ComposeUiString.misskey_achievement_login500_title
            }

            MisskeyAchievement.LOGIN600 -> {
                ComposeUiString.misskey_achievement_login600_title
            }

            MisskeyAchievement.LOGIN700 -> {
                ComposeUiString.misskey_achievement_login700_title
            }

            MisskeyAchievement.LOGIN800 -> {
                ComposeUiString.misskey_achievement_login800_title
            }

            MisskeyAchievement.LOGIN900 -> {
                ComposeUiString.misskey_achievement_login900_title
            }

            MisskeyAchievement.LOGIN1000 -> {
                ComposeUiString.misskey_achievement_login1000_title
            }

            MisskeyAchievement.NOTE_CLIPPED1 -> {
                ComposeUiString.misskey_achievement_note_clipped1_title
            }

            MisskeyAchievement.NOTE_FAVORITED1 -> {
                ComposeUiString.misskey_achievement_note_favorited1_title
            }

            MisskeyAchievement.MY_NOTE_FAVORITED1 -> {
                ComposeUiString.misskey_achievement_my_note_favorited1_title
            }

            MisskeyAchievement.PROFILE_FILLED -> {
                ComposeUiString.misskey_achievement_profile_filled_title
            }

            MisskeyAchievement.MARKED_AS_CAT -> {
                ComposeUiString.misskey_achievement_marked_as_cat_title
            }

            MisskeyAchievement.FOLLOWING1 -> {
                ComposeUiString.misskey_achievement_following1_title
            }

            MisskeyAchievement.FOLLOWING10 -> {
                ComposeUiString.misskey_achievement_following10_title
            }

            MisskeyAchievement.FOLLOWING50 -> {
                ComposeUiString.misskey_achievement_following50_title
            }

            MisskeyAchievement.FOLLOWING100 -> {
                ComposeUiString.misskey_achievement_following100_title
            }

            MisskeyAchievement.FOLLOWING300 -> {
                ComposeUiString.misskey_achievement_following300_title
            }

            MisskeyAchievement.FOLLOWERS1 -> {
                ComposeUiString.misskey_achievement_followers1_title
            }

            MisskeyAchievement.FOLLOWERS10 -> {
                ComposeUiString.misskey_achievement_followers10_title
            }

            MisskeyAchievement.FOLLOWERS50 -> {
                ComposeUiString.misskey_achievement_followers50_title
            }

            MisskeyAchievement.FOLLOWERS100 -> {
                ComposeUiString.misskey_achievement_followers100_title
            }

            MisskeyAchievement.FOLLOWERS300 -> {
                ComposeUiString.misskey_achievement_followers300_title
            }

            MisskeyAchievement.FOLLOWERS500 -> {
                ComposeUiString.misskey_achievement_followers500_title
            }

            MisskeyAchievement.FOLLOWERS1000 -> {
                ComposeUiString.misskey_achievement_followers1000_title
            }

            MisskeyAchievement.COLLECT_ACHIEVEMENTS30 -> {
                ComposeUiString.misskey_achievement_collect_achievements30_title
            }

            MisskeyAchievement.VIEW_ACHIEVEMENTS3MIN -> {
                ComposeUiString.misskey_achievement_view_achievements3min_title
            }

            MisskeyAchievement.I_LOVE_MISSKEY -> {
                ComposeUiString.misskey_achievement_i_love_misskey_title
            }

            MisskeyAchievement.FOUND_TREASURE -> {
                ComposeUiString.misskey_achievement_found_treasure_title
            }

            MisskeyAchievement.CLIENT30MIN -> {
                ComposeUiString.misskey_achievement_client30min_title
            }

            MisskeyAchievement.CLIENT60MIN -> {
                ComposeUiString.misskey_achievement_client60min_title
            }

            MisskeyAchievement.NOTE_DELETED_WITHIN1MIN -> {
                ComposeUiString.misskey_achievement_note_deleted_within1min_title
            }

            MisskeyAchievement.POSTED_AT_LATE_NIGHT -> {
                ComposeUiString.misskey_achievement_posted_at_late_night_title
            }

            MisskeyAchievement.POSTED_AT_0MIN0SEC -> {
                ComposeUiString.misskey_achievement_posted_at_0min0sec_title
            }

            MisskeyAchievement.SELF_QUOTE -> {
                ComposeUiString.misskey_achievement_self_quote_title
            }

            MisskeyAchievement.HTL20NPM -> {
                ComposeUiString.misskey_achievement_htl20npm_title
            }

            MisskeyAchievement.VIEW_INSTANCE_CHART -> {
                ComposeUiString.misskey_achievement_view_instance_chart_title
            }

            MisskeyAchievement.OUTPUT_HELLO_WORLD_ON_SCRATCHPAD -> {
                ComposeUiString.misskey_achievement_output_hello_world_on_scratchpad_title
            }

            MisskeyAchievement.OPEN3WINDOWS -> {
                ComposeUiString.misskey_achievement_open3windows_title
            }

            MisskeyAchievement.DRIVE_FOLDER_CIRCULAR_REFERENCE -> {
                ComposeUiString.misskey_achievement_drive_folder_circular_reference_title
            }

            MisskeyAchievement.REACT_WITHOUT_READ -> {
                ComposeUiString.misskey_achievement_react_without_read_title
            }

            MisskeyAchievement.CLICKED_CLICK_HERE -> {
                ComposeUiString.misskey_achievement_clicked_click_here_title
            }

            MisskeyAchievement.JUST_PLAIN_LUCKY -> {
                ComposeUiString.misskey_achievement_just_plain_lucky_title
            }

            MisskeyAchievement.SET_NAME_TO_SYUILO -> {
                ComposeUiString.misskey_achievement_set_name_to_syuilo_title
            }

            MisskeyAchievement.PASSED_SINCE_ACCOUNT_CREATED1 -> {
                ComposeUiString.misskey_achievement_passed_since_account_created1_title
            }

            MisskeyAchievement.PASSED_SINCE_ACCOUNT_CREATED2 -> {
                ComposeUiString.misskey_achievement_passed_since_account_created2_title
            }

            MisskeyAchievement.PASSED_SINCE_ACCOUNT_CREATED3 -> {
                ComposeUiString.misskey_achievement_passed_since_account_created3_title
            }

            MisskeyAchievement.LOGGED_IN_ON_BIRTHDAY -> {
                ComposeUiString.misskey_achievement_logged_in_on_birthday_title
            }

            MisskeyAchievement.LOGGED_IN_ON_NEW_YEARS_DAY -> {
                ComposeUiString.misskey_achievement_logged_in_on_new_years_day_title
            }

            MisskeyAchievement.COOKIE_CLICKED -> {
                ComposeUiString.misskey_achievement_cookie_clicked_title
            }

            MisskeyAchievement.BRAIN_DIVER -> {
                ComposeUiString.misskey_achievement_brain_diver_title
            }

            MisskeyAchievement.SMASH_TEST_NOTIFICATION_BUTTON -> {
                ComposeUiString.misskey_achievement_smash_test_notification_button_title
            }

            MisskeyAchievement.TUTORIAL_COMPLETED -> {
                ComposeUiString.misskey_achievement_tutorial_completed_title
            }

            MisskeyAchievement.BUBBLE_GAME_EXPLODING_HEAD -> {
                ComposeUiString.misskey_achievement_bubble_game_exploding_head_title
            }

            MisskeyAchievement.BUBBLE_GAME_DOUBLE_EXPLODING_HEAD -> {
                ComposeUiString.misskey_achievement_bubble_game_double_exploding_head_title
            }
        }

private val MisskeyAchievement.descriptionResId: ComposeUiString
    get() =
        when (this) {
            MisskeyAchievement.NOTES1 -> {
                ComposeUiString.misskey_achievement_notes1_description
            }

            MisskeyAchievement.NOTES10 -> {
                ComposeUiString.misskey_achievement_notes10_description
            }

            MisskeyAchievement.NOTES100 -> {
                ComposeUiString.misskey_achievement_notes100_description
            }

            MisskeyAchievement.NOTES500 -> {
                ComposeUiString.misskey_achievement_notes500_description
            }

            MisskeyAchievement.NOTES1000 -> {
                ComposeUiString.misskey_achievement_notes1000_description
            }

            MisskeyAchievement.NOTES5000 -> {
                ComposeUiString.misskey_achievement_notes5000_description
            }

            MisskeyAchievement.NOTES10000 -> {
                ComposeUiString.misskey_achievement_notes10000_description
            }

            MisskeyAchievement.NOTES20000 -> {
                ComposeUiString.misskey_achievement_notes20000_description
            }

            MisskeyAchievement.NOTES30000 -> {
                ComposeUiString.misskey_achievement_notes30000_description
            }

            MisskeyAchievement.NOTES40000 -> {
                ComposeUiString.misskey_achievement_notes40000_description
            }

            MisskeyAchievement.NOTES50000 -> {
                ComposeUiString.misskey_achievement_notes50000_description
            }

            MisskeyAchievement.NOTES60000 -> {
                ComposeUiString.misskey_achievement_notes60000_description
            }

            MisskeyAchievement.NOTES70000 -> {
                ComposeUiString.misskey_achievement_notes70000_description
            }

            MisskeyAchievement.NOTES80000 -> {
                ComposeUiString.misskey_achievement_notes80000_description
            }

            MisskeyAchievement.NOTES90000 -> {
                ComposeUiString.misskey_achievement_notes90000_description
            }

            MisskeyAchievement.NOTES100000 -> {
                ComposeUiString.misskey_achievement_notes100000_description
            }

            MisskeyAchievement.LOGIN3 -> {
                ComposeUiString.misskey_achievement_login3_description
            }

            MisskeyAchievement.LOGIN7 -> {
                ComposeUiString.misskey_achievement_login7_description
            }

            MisskeyAchievement.LOGIN15 -> {
                ComposeUiString.misskey_achievement_login15_description
            }

            MisskeyAchievement.LOGIN30 -> {
                ComposeUiString.misskey_achievement_login30_description
            }

            MisskeyAchievement.LOGIN60 -> {
                ComposeUiString.misskey_achievement_login60_description
            }

            MisskeyAchievement.LOGIN100 -> {
                ComposeUiString.misskey_achievement_login100_description
            }

            MisskeyAchievement.LOGIN200 -> {
                ComposeUiString.misskey_achievement_login200_description
            }

            MisskeyAchievement.LOGIN300 -> {
                ComposeUiString.misskey_achievement_login300_description
            }

            MisskeyAchievement.LOGIN400 -> {
                ComposeUiString.misskey_achievement_login400_description
            }

            MisskeyAchievement.LOGIN500 -> {
                ComposeUiString.misskey_achievement_login500_description
            }

            MisskeyAchievement.LOGIN600 -> {
                ComposeUiString.misskey_achievement_login600_description
            }

            MisskeyAchievement.LOGIN700 -> {
                ComposeUiString.misskey_achievement_login700_description
            }

            MisskeyAchievement.LOGIN800 -> {
                ComposeUiString.misskey_achievement_login800_description
            }

            MisskeyAchievement.LOGIN900 -> {
                ComposeUiString.misskey_achievement_login900_description
            }

            MisskeyAchievement.LOGIN1000 -> {
                ComposeUiString.misskey_achievement_login1000_description
            }

            MisskeyAchievement.NOTE_CLIPPED1 -> {
                ComposeUiString.misskey_achievement_note_clipped1_description
            }

            MisskeyAchievement.NOTE_FAVORITED1 -> {
                ComposeUiString.misskey_achievement_note_favorited1_description
            }

            MisskeyAchievement.MY_NOTE_FAVORITED1 -> {
                ComposeUiString.misskey_achievement_my_note_favorited1_description
            }

            MisskeyAchievement.PROFILE_FILLED -> {
                ComposeUiString.misskey_achievement_profile_filled_description
            }

            MisskeyAchievement.MARKED_AS_CAT -> {
                ComposeUiString.misskey_achievement_marked_as_cat_description
            }

            MisskeyAchievement.FOLLOWING1 -> {
                ComposeUiString.misskey_achievement_following1_description
            }

            MisskeyAchievement.FOLLOWING10 -> {
                ComposeUiString.misskey_achievement_following10_description
            }

            MisskeyAchievement.FOLLOWING50 -> {
                ComposeUiString.misskey_achievement_following50_description
            }

            MisskeyAchievement.FOLLOWING100 -> {
                ComposeUiString.misskey_achievement_following100_description
            }

            MisskeyAchievement.FOLLOWING300 -> {
                ComposeUiString.misskey_achievement_following300_description
            }

            MisskeyAchievement.FOLLOWERS1 -> {
                ComposeUiString.misskey_achievement_followers1_description
            }

            MisskeyAchievement.FOLLOWERS10 -> {
                ComposeUiString.misskey_achievement_followers10_description
            }

            MisskeyAchievement.FOLLOWERS50 -> {
                ComposeUiString.misskey_achievement_followers50_description
            }

            MisskeyAchievement.FOLLOWERS100 -> {
                ComposeUiString.misskey_achievement_followers100_description
            }

            MisskeyAchievement.FOLLOWERS300 -> {
                ComposeUiString.misskey_achievement_followers300_description
            }

            MisskeyAchievement.FOLLOWERS500 -> {
                ComposeUiString.misskey_achievement_followers500_description
            }

            MisskeyAchievement.FOLLOWERS1000 -> {
                ComposeUiString.misskey_achievement_followers1000_description
            }

            MisskeyAchievement.COLLECT_ACHIEVEMENTS30 -> {
                ComposeUiString.misskey_achievement_collect_achievements30_description
            }

            MisskeyAchievement.VIEW_ACHIEVEMENTS3MIN -> {
                ComposeUiString.misskey_achievement_view_achievements3min_description
            }

            MisskeyAchievement.I_LOVE_MISSKEY -> {
                ComposeUiString.misskey_achievement_i_love_misskey_description
            }

            MisskeyAchievement.FOUND_TREASURE -> {
                ComposeUiString.misskey_achievement_found_treasure_description
            }

            MisskeyAchievement.CLIENT30MIN -> {
                ComposeUiString.misskey_achievement_client30min_description
            }

            MisskeyAchievement.CLIENT60MIN -> {
                ComposeUiString.misskey_achievement_client60min_description
            }

            MisskeyAchievement.NOTE_DELETED_WITHIN1MIN -> {
                ComposeUiString.misskey_achievement_note_deleted_within1min_description
            }

            MisskeyAchievement.POSTED_AT_LATE_NIGHT -> {
                ComposeUiString.misskey_achievement_posted_at_late_night_description
            }

            MisskeyAchievement.POSTED_AT_0MIN0SEC -> {
                ComposeUiString.misskey_achievement_posted_at_0min0sec_description
            }

            MisskeyAchievement.SELF_QUOTE -> {
                ComposeUiString.misskey_achievement_self_quote_description
            }

            MisskeyAchievement.HTL20NPM -> {
                ComposeUiString.misskey_achievement_htl20npm_description
            }

            MisskeyAchievement.VIEW_INSTANCE_CHART -> {
                ComposeUiString.misskey_achievement_view_instance_chart_description
            }

            MisskeyAchievement.OUTPUT_HELLO_WORLD_ON_SCRATCHPAD -> {
                ComposeUiString.misskey_achievement_output_hello_world_on_scratchpad_description
            }

            MisskeyAchievement.OPEN3WINDOWS -> {
                ComposeUiString.misskey_achievement_open3windows_description
            }

            MisskeyAchievement.DRIVE_FOLDER_CIRCULAR_REFERENCE -> {
                ComposeUiString.misskey_achievement_drive_folder_circular_reference_description
            }

            MisskeyAchievement.REACT_WITHOUT_READ -> {
                ComposeUiString.misskey_achievement_react_without_read_description
            }

            MisskeyAchievement.CLICKED_CLICK_HERE -> {
                ComposeUiString.misskey_achievement_clicked_click_here_description
            }

            MisskeyAchievement.JUST_PLAIN_LUCKY -> {
                ComposeUiString.misskey_achievement_just_plain_lucky_description
            }

            MisskeyAchievement.SET_NAME_TO_SYUILO -> {
                ComposeUiString.misskey_achievement_set_name_to_syuilo_description
            }

            MisskeyAchievement.PASSED_SINCE_ACCOUNT_CREATED1 -> {
                ComposeUiString.misskey_achievement_passed_since_account_created1_description
            }

            MisskeyAchievement.PASSED_SINCE_ACCOUNT_CREATED2 -> {
                ComposeUiString.misskey_achievement_passed_since_account_created2_description
            }

            MisskeyAchievement.PASSED_SINCE_ACCOUNT_CREATED3 -> {
                ComposeUiString.misskey_achievement_passed_since_account_created3_description
            }

            MisskeyAchievement.LOGGED_IN_ON_BIRTHDAY -> {
                ComposeUiString.misskey_achievement_logged_in_on_birthday_description
            }

            MisskeyAchievement.LOGGED_IN_ON_NEW_YEARS_DAY -> {
                ComposeUiString.misskey_achievement_logged_in_on_new_years_day_description
            }

            MisskeyAchievement.COOKIE_CLICKED -> {
                ComposeUiString.misskey_achievement_cookie_clicked_description
            }

            MisskeyAchievement.BRAIN_DIVER -> {
                ComposeUiString.misskey_achievement_brain_diver_description
            }

            MisskeyAchievement.SMASH_TEST_NOTIFICATION_BUTTON -> {
                ComposeUiString.misskey_achievement_smash_test_notification_button_description
            }

            MisskeyAchievement.TUTORIAL_COMPLETED -> {
                ComposeUiString.misskey_achievement_tutorial_completed_description
            }

            MisskeyAchievement.BUBBLE_GAME_EXPLODING_HEAD -> {
                ComposeUiString.misskey_achievement_bubble_game_exploding_head_description
            }

            MisskeyAchievement.BUBBLE_GAME_DOUBLE_EXPLODING_HEAD -> {
                ComposeUiString.misskey_achievement_bubble_game_double_exploding_head_description
            }
        }

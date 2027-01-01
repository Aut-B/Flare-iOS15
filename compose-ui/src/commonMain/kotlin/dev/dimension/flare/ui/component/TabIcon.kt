package dev.dimension.flare.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.painter.ColorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.NullRequestData
import dev.dimension.flare.data.model.IconType
import dev.dimension.flare.data.model.ProxyRef
import dev.dimension.flare.data.model.tab.UiTimelineTabItem
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.ui.component.platform.PlatformText
import dev.dimension.flare.ui.component.platform.PlatformTextStyle
import dev.dimension.flare.ui.model.UiIcon
import dev.dimension.flare.ui.model.UiStrings
import dev.dimension.flare.ui.model.UiText
import dev.dimension.flare.ui.model.onLoading
import dev.dimension.flare.ui.model.onSuccess
import dev.dimension.flare.ui.model.toUiImage
import dev.dimension.flare.ui.presenter.home.FavIconPresenter
import dev.dimension.flare.ui.presenter.home.UserPresenter
import dev.dimension.flare.ui.presenter.invoke
import dev.dimension.flare.ui.strings.ComposeUiString
import dev.dimension.flare.ui.strings.composeString
import dev.dimension.flare.ui.theme.PlatformContentColor
import dev.dimension.flare.ui.theme.PlatformTheme
import moe.tlaster.precompose.molecule.producePresenter

private val FavIconShape = RoundedCornerShape(4.dp)

public val LocalExternalTextResolver: androidx.compose.runtime.ProvidableCompositionLocal<(UiText.ExternalRef) -> String> =
    staticCompositionLocalOf { { text: UiText.ExternalRef -> text.fallbackText() } }

@Composable
public fun UiText.resolveText(): String =
    when (this) {
        is UiText.Localized -> composeString(string.res)
        is UiText.Raw -> string
        is UiText.ExternalRef -> LocalExternalTextResolver.current(this)
    }

@Composable
public fun Text(
    text: UiText,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    style: TextStyle = PlatformTextStyle.current,
) {
    PlatformText(
        text =
            text.resolveText(),
        modifier = modifier,
        color = color,
        fontSize = fontSize,
        style = style,
        maxLines = 1,
    )
}

@Composable
public fun TabIcon(
    tabItem: UiTimelineTabItem,
    icon: IconType = tabItem.icon,
    title: UiText = tabItem.title,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    iconOnly: Boolean = false,
    color: Color = PlatformContentColor.current,
) {
    TabIcon(
        icon = icon,
        title = title,
        modifier = modifier,
        size = size,
        iconOnly = iconOnly,
        color = color,
    )
}

@Composable
public fun TabIcon(
    icon: IconType,
    title: UiText,
    modifier: Modifier = Modifier,
    iconOnly: Boolean = false,
    color: Color = PlatformContentColor.current,
    size: Dp = 24.dp,
) {
    TabIcon(icon, title.resolveText(), modifier, iconOnly, color, size)
}

@Composable
public fun TabIcon(
    icon: IconType,
    contentDescription: String? = null,
    modifier: Modifier = Modifier,
    iconOnly: Boolean = false,
    color: Color = PlatformContentColor.current,
    size: Dp = 24.dp,
    fitHeight: Boolean = false,
) {
    when (icon) {
        is IconType.Avatar -> {
            val userState by producePresenter(key = "avatar:${icon.accountKey}") {
                remember(icon.accountKey) {
                    UserPresenter(
                        AccountType.Specific(icon.accountKey),
                        icon.accountKey,
                    )
                }.invoke()
            }
            userState.user
                .onSuccess {
                    AvatarComponent(it.avatar, size = size, modifier = modifier)
                }.onLoading {
                    AvatarComponent(null, size = size, modifier = modifier.placeholder(true))
                }
        }

        is IconType.Material -> {
            TabMaterialIcon(
                icon = icon.icon,
                contentDescription = contentDescription,
                size = size,
                fitHeight = fitHeight,
                color = color,
                modifier = modifier,
            )
        }

        is IconType.Mixed -> {
            if (iconOnly) {
                TabMaterialIcon(
                    icon = icon.icon,
                    contentDescription = contentDescription,
                    size = size,
                    fitHeight = fitHeight,
                    color = color,
                    modifier = modifier,
                )
            } else {
                val userState by producePresenter(key = "avatar:${icon.accountKey}") {
                    remember(icon.accountKey) {
                        UserPresenter(
                            AccountType.Specific(icon.accountKey),
                            icon.accountKey,
                        )
                    }.invoke()
                }
                Box(
                    modifier = modifier,
                ) {
                    userState.user
                        .onSuccess {
                            AvatarComponent(it.avatar, size = size)
                        }.onLoading {
                            AvatarComponent(
                                null,
                                size = size,
                                modifier = Modifier.placeholder(true),
                            )
                        }
                    FAIcon(
                        imageVector = icon.icon.toImageVector(),
                        contentDescription = contentDescription,
                        modifier =
                            Modifier
                                .size(size / 2)
                                .align(Alignment.BottomEnd)
                                .background(PlatformTheme.colorScheme.card, shape = CircleShape)
                                .padding(2.dp),
                    )
                }
            }
        }

        is IconType.Url -> {
            val media =
                if (icon.pluginId == null) {
                    remember(icon) { icon.image }
                } else {
                    key(icon) { remember { icon.observeImage() }.collectAsState(initial = null).value }
                }
            val fallback = icon.fallback
            if (fallback == null) {
                NetworkImage(
                    media,
                    contentDescription = contentDescription,
                    modifier =
                        modifier
                            .size(size)
                            .clip(FavIconShape),
                    contentScale = ContentScale.Fit,
                )
            } else {
                val allowHardware = LocalNetworkImageAllowHardware.current
                val shareObserver = shareImageObserver(media?.url)
                val placeholderColor = PlatformTheme.colorScheme.outline
                val request = rememberMediaImageRequest(media, crossfade = allowHardware && shareObserver == null)
                var failed by remember(icon.url, request) { mutableStateOf(false) }
                if (failed || media == null) {
                    TabMaterialIcon(
                        icon = fallback,
                        contentDescription = contentDescription,
                        size = size,
                        fitHeight = fitHeight,
                        color = color,
                        modifier = modifier,
                    )
                } else {
                    AsyncImage(
                        onLoading = shareObserver,
                        onSuccess = shareObserver,
                        onError = { state ->
                            if (state.result.request.data != NullRequestData) {
                                failed = true
                            }
                            shareObserver?.invoke(state)
                        },
                        model = request,
                        contentDescription = contentDescription,
                        contentScale = ContentScale.Crop,
                        placeholder = remember(placeholderColor) { ColorPainter(placeholderColor) },
                        modifier =
                            modifier
                                .size(size)
                                .clip(FavIconShape),
                    )
                }
            }
        }

        is IconType.FavIcon -> {
            FavIcon(icon.host, modifier, contentDescription?.let(UiText::Raw), size)
        }
    }
}

@Composable
private fun TabMaterialIcon(
    icon: UiIcon,
    contentDescription: String?,
    size: Dp,
    fitHeight: Boolean,
    color: Color,
    modifier: Modifier = Modifier,
) {
    if (fitHeight) {
        FAIcon(
            imageVector = icon.toImageVector(),
            contentDescription = contentDescription,
            height = size,
            modifier = modifier,
            tint = color,
        )
    } else {
        FAIcon(
            imageVector = icon.toImageVector(),
            contentDescription = contentDescription,
            modifier = modifier.size(size),
            tint = color,
        )
    }
}

@Composable
public fun FavIcon(
    host: String,
    modifier: Modifier = Modifier,
    title: UiText? = null,
    size: Dp = 24.dp,
) {
    val iconState by producePresenter(key = "fav:$host") {
        remember(host) {
            FavIconPresenter(
                host,
            )
        }.invoke()
    }
    iconState
        .onSuccess {
            NetworkImage(
                it.toUiImage(proxy = ProxyRef.Global),
                contentDescription = title?.resolveText(),
                modifier =
                    modifier
                        .size(size)
                        .clip(FavIconShape),
                contentScale = ContentScale.Fit,
            )
        }.onLoading {
            Box(
                modifier =
                    modifier
                        .size(size)
                        .clip(FavIconShape)
                        .placeholder(true),
            ) {
            }
        }
}

internal val UiStrings.res: ComposeUiString
    get() =
        when (this) {
            UiStrings.Default -> ComposeUiString.tab_settings_default

            UiStrings.Home -> ComposeUiString.home_tab_home_title

            UiStrings.Notifications -> ComposeUiString.home_tab_notifications_title

            UiStrings.Discover -> ComposeUiString.home_tab_discover_title

            UiStrings.Me -> ComposeUiString.home_tab_me_title

            UiStrings.Settings -> ComposeUiString.settings_title

            UiStrings.MastodonLocal -> ComposeUiString.mastodon_tab_local_title

            UiStrings.MastodonPublic -> ComposeUiString.mastodon_tab_public_title

            UiStrings.Featured -> ComposeUiString.home_tab_featured_title

            UiStrings.ForYou -> ComposeUiString.home_tab_for_you_title

            UiStrings.Popular -> ComposeUiString.home_tab_popular_title

            UiStrings.Bookmark -> ComposeUiString.home_tab_bookmarks_title

            UiStrings.Favourite -> ComposeUiString.home_tab_favorite_title

            UiStrings.Following -> ComposeUiString.home_tab_following_title

            UiStrings.List -> ComposeUiString.home_tab_list_title

            UiStrings.Feeds -> ComposeUiString.home_tab_feeds_title

            UiStrings.DirectMessage -> ComposeUiString.dm_list_title

            UiStrings.Rss -> ComposeUiString.rss_title

            UiStrings.Social -> ComposeUiString.social_title

            UiStrings.Antenna -> ComposeUiString.antenna_title

            UiStrings.MixedTimeline -> ComposeUiString.mixed_timeline_title

            UiStrings.Liked -> ComposeUiString.liked_title

            UiStrings.AllRssFeeds -> ComposeUiString.all_rss_feeds_title

            UiStrings.Posts -> ComposeUiString.posts_title

            UiStrings.PostsWithReplies -> ComposeUiString.posts_with_replies_title

            UiStrings.Highlights -> ComposeUiString.profile_tab_highlights

            UiStrings.Reposts -> ComposeUiString.tab_settings_filter_repost

            UiStrings.Comments -> ComposeUiString.status_detail_comments

            UiStrings.ByPopularity -> ComposeUiString.status_detail_by_popularity

            UiStrings.ByTime -> ComposeUiString.status_detail_by_time

            UiStrings.Replies -> ComposeUiString.status_detail_replies

            UiStrings.Quotes -> ComposeUiString.status_detail_quotes

            UiStrings.Relevance -> ComposeUiString.status_detail_relevance

            UiStrings.Recency -> ComposeUiString.status_detail_recency

            UiStrings.Likes -> ComposeUiString.status_detail_likes

            UiStrings.Oldest -> ComposeUiString.status_detail_oldest

            UiStrings.RepostedBy -> ComposeUiString.status_detail_reposted_by

            UiStrings.LikedBy -> ComposeUiString.status_detail_liked_by

            UiStrings.Reactions -> ComposeUiString.status_detail_reactions

            UiStrings.AllReactions -> ComposeUiString.status_detail_all_reactions

            UiStrings.Users -> ComposeUiString.search_tab_users

            UiStrings.Hashtags -> ComposeUiString.search_tab_hashtags

            UiStrings.Top -> ComposeUiString.search_filter_top

            UiStrings.Latest -> ComposeUiString.search_filter_latest

            UiStrings.Creators -> ComposeUiString.search_tab_creators

            UiStrings.Realtime -> ComposeUiString.search_filter_realtime

            UiStrings.Articles -> ComposeUiString.profile_tab_articles

            UiStrings.WeiboFriendsCircle -> ComposeUiString.weibo_friends_circle_title

            UiStrings.WeiboPrivateFollowing -> ComposeUiString.weibo_private_following_title

            UiStrings.Media -> ComposeUiString.media_title

            UiStrings.Channel -> ComposeUiString.channel_title

            UiStrings.Login -> ComposeUiString.login_button

            UiStrings.Verify -> ComposeUiString.login_button

            UiStrings.Cancel -> ComposeUiString.cancel_button

            UiStrings.Next -> ComposeUiString.service_select_next_button

            UiStrings.Username -> ComposeUiString.bluesky_login_username_hint

            UiStrings.Password -> ComposeUiString.bluesky_login_password_hint

            UiStrings.Otp -> ComposeUiString.bluesky_login_auth_factor_token_hint

            UiStrings.OAuthLogin -> ComposeUiString.bluesky_login_oauth_button

            UiStrings.PasswordLogin -> ComposeUiString.bluesky_login_use_password_button

            UiStrings.QrConnect -> ComposeUiString.nostr_login_qr_button

            UiStrings.QrLoginNewCode -> ComposeUiString.plugin_login_qr_new_code

            UiStrings.QrLoginRetrySave -> ComposeUiString.plugin_login_qr_retry_save

            UiStrings.CredentialImport -> ComposeUiString.nostr_login_title

            UiStrings.ExternalSigner -> ComposeUiString.nostr_login_amber_button

            UiStrings.WebCookieLogin -> ComposeUiString.login_button

            UiStrings.NostrLoginAccount -> ComposeUiString.nostr_login_account_hint

            UiStrings.PixivRankingWeek -> ComposeUiString.pixiv_ranking_week_title

            UiStrings.PixivRankingMonth -> ComposeUiString.pixiv_ranking_month_title

            UiStrings.PixivRankingDayMale -> ComposeUiString.pixiv_ranking_day_male_title

            UiStrings.PixivRankingDayFemale -> ComposeUiString.pixiv_ranking_day_female_title

            UiStrings.PixivRankingWeekOriginal -> ComposeUiString.pixiv_ranking_week_original_title

            UiStrings.PixivRankingWeekRookie -> ComposeUiString.pixiv_ranking_week_rookie_title

            UiStrings.PixivRankingDayManga -> ComposeUiString.pixiv_ranking_day_manga_title

            UiStrings.PixivRankingDayAi -> ComposeUiString.pixiv_ranking_day_ai_title

            UiStrings.PixivRankingDayR18 -> ComposeUiString.pixiv_ranking_day_r18_title

            UiStrings.PixivRankingWeekR18 -> ComposeUiString.pixiv_ranking_week_r18_title

            UiStrings.PixivRankingDayR18Ai -> ComposeUiString.pixiv_ranking_day_r18_ai_title

            UiStrings.Illustrations -> ComposeUiString.illustrations_title

            UiStrings.Manga -> ComposeUiString.manga_title

            UiStrings.FanboxSupported -> ComposeUiString.fanbox_supported_title

            UiStrings.FanboxRecommendedCreators -> ComposeUiString.fanbox_recommended_creators_title

            UiStrings.PixivPrivateFollowing -> ComposeUiString.pixiv_private_following_title

            UiStrings.PixivPrivateBookmarks,
            UiStrings.PixivPrivateFavourites,
            -> ComposeUiString.pixiv_private_favourites_title

            UiStrings.BlueskyFixDelegationScopes -> ComposeUiString.bluesky_login_fix_delegation_scopes_button

            UiStrings.AccountEditTitle -> ComposeUiString.account_edit_title

            UiStrings.AccountSettingsTitle -> ComposeUiString.account_settings_title

            UiStrings.AccountEditProfile -> ComposeUiString.account_edit_profile

            UiStrings.AccountEditSave -> ComposeUiString.account_edit_save

            UiStrings.AccountEditDiscardTitle -> ComposeUiString.account_edit_discard_title

            UiStrings.AccountEditDiscardMessage -> ComposeUiString.account_edit_discard_message

            UiStrings.AccountEditDiscardConfirm -> ComposeUiString.account_edit_discard_confirm

            UiStrings.AccountEditDisplayName -> ComposeUiString.account_edit_display_name

            UiStrings.AccountEditBio -> ComposeUiString.account_edit_bio

            UiStrings.AccountEditAvatar -> ComposeUiString.account_edit_avatar

            UiStrings.AccountEditBanner -> ComposeUiString.account_edit_banner

            UiStrings.AccountEditChooseImage -> ComposeUiString.account_edit_choose_image

            UiStrings.AccountEditEnterImageUrl -> ComposeUiString.account_edit_enter_image_url

            UiStrings.AccountEditRemoveImage -> ComposeUiString.account_edit_remove_image

            UiStrings.AccountEditSectionProfileInfo -> ComposeUiString.account_edit_section_profile_info

            UiStrings.AccountEditSectionProfileFields -> ComposeUiString.account_edit_section_profile_fields

            UiStrings.AccountEditSectionIdentityLinks -> ComposeUiString.account_edit_section_identity_links

            UiStrings.AccountEditSectionAccountOptions -> ComposeUiString.account_edit_section_account_options

            UiStrings.AccountEditSectionPostingDefaults -> ComposeUiString.account_edit_section_posting_defaults

            UiStrings.AccountEditSectionPrivacy -> ComposeUiString.account_edit_section_privacy

            UiStrings.AccountEditSectionAccountSettings -> ComposeUiString.account_edit_section_account_settings

            UiStrings.AccountEditFieldLocation -> ComposeUiString.account_edit_field_location

            UiStrings.AccountEditFieldWebsite -> ComposeUiString.account_edit_field_website

            UiStrings.AccountEditFieldBirthday -> ComposeUiString.account_edit_field_birthday

            UiStrings.AccountEditFieldName -> ComposeUiString.account_edit_field_name

            UiStrings.AccountEditFieldNip05 -> ComposeUiString.account_edit_field_nip05

            UiStrings.AccountEditFieldLud16 -> ComposeUiString.account_edit_field_lud16

            UiStrings.AccountEditFieldPronouns -> ComposeUiString.account_edit_field_pronouns

            UiStrings.AccountEditFieldLocked -> ComposeUiString.account_edit_field_locked

            UiStrings.AccountEditFieldBot -> ComposeUiString.account_edit_field_bot

            UiStrings.AccountEditFieldCat -> ComposeUiString.account_edit_field_cat

            UiStrings.AccountEditFieldDiscoverable -> ComposeUiString.account_edit_field_discoverable

            UiStrings.AccountEditFieldExplorable -> ComposeUiString.account_edit_field_explorable

            UiStrings.AccountEditFieldHideOnlineStatus -> ComposeUiString.account_edit_field_hide_online_status

            UiStrings.AccountEditFieldAlwaysMarkNsfw -> ComposeUiString.account_edit_field_always_mark_nsfw

            UiStrings.AccountEditFieldDefaultPrivacy -> ComposeUiString.account_edit_field_default_privacy

            UiStrings.AccountEditFieldDefaultSensitive -> ComposeUiString.account_edit_field_default_sensitive

            UiStrings.AccountEditFieldProtected -> ComposeUiString.account_edit_field_protected

            UiStrings.AccountEditFieldCustomFields -> ComposeUiString.account_edit_field_custom_fields

            UiStrings.AccountEditFieldKeyPlaceholder -> ComposeUiString.account_edit_field_key_placeholder

            UiStrings.AccountEditFieldValuePlaceholder -> ComposeUiString.account_edit_field_value_placeholder

            UiStrings.AccountEditAddField -> ComposeUiString.account_edit_add_field

            UiStrings.AccountEditPrivacyPublic -> ComposeUiString.account_edit_privacy_public

            UiStrings.AccountEditPrivacyUnlisted -> ComposeUiString.account_edit_privacy_unlisted

            UiStrings.AccountEditPrivacyPrivate -> ComposeUiString.account_edit_privacy_private

            UiStrings.NostrManageRelays -> ComposeUiString.nostr_manage_relays

            UiStrings.AccountEditErrorTooLong -> ComposeUiString.account_edit_error_too_long

            UiStrings.AccountEditErrorBlank -> ComposeUiString.account_edit_error_blank

            UiStrings.AccountEditErrorInvalidUrl -> ComposeUiString.account_edit_error_invalid_url

            UiStrings.AccountEditErrorInvalidDate -> ComposeUiString.account_edit_error_invalid_date

            UiStrings.AccountEditReset -> ComposeUiString.account_edit_reset

            UiStrings.AccountEditNone -> ComposeUiString.account_edit_none

            UiStrings.AccountEditRetry -> ComposeUiString.account_edit_retry

            UiStrings.AccountEditSaveFailed -> ComposeUiString.account_edit_save_failed

            UiStrings.Videos -> ComposeUiString.profile_tab_videos

            UiStrings.Original -> ComposeUiString.profile_tab_original

            UiStrings.Gallery -> ComposeUiString.profile_tab_gallery

            UiStrings.Novels -> ComposeUiString.profile_tab_novels

            UiStrings.StarterPacks -> ComposeUiString.profile_tab_starter_packs

            UiStrings.Clips -> ComposeUiString.profile_tab_clips

            UiStrings.Pages -> ComposeUiString.profile_tab_pages

            UiStrings.Plans -> ComposeUiString.profile_tab_plans
        }

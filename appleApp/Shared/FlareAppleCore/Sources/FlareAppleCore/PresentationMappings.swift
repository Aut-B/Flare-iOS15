import Foundation
import KotlinSharedUI
import SwiftUI

public func loginCookieSnapshot(
    cookies: [HTTPCookie],
    probes: [LoginCookieProbe],
    fallbackUrl: String,
    userAgent: String? = nil
) -> LoginCookieSnapshot {
    let fallbackURL = URL(string: fallbackUrl)
    let rawHeader =
        cookies
            .filter { $0.matchesRequest(url: fallbackURL) }
            .map { "\($0.name)=\($0.value)" }
            .joined(separator: "; ")
    let preferredCookies = cookies.sortedByRequestSpecificity()
    var seen = Set<[String]>()
    let values = probes.flatMap { probe -> [LoginCookieValue] in
        let url = URL(string: probe.url)
        let names = Set(probe.names)
        return preferredCookies.compactMap { cookie in
            guard cookie.matchesRequest(url: url), probe.captureAll || names.contains(cookie.name),
                seen.insert([probe.url, cookie.name, cookie.domain, cookie.path]).inserted else { return nil }
            let attributes = LoginCookieAttributes(
                domain: cookie.domain,
                hostOnly: nil,
                path: cookie.path,
                expiresAt: cookie.expiresDate.map { KotlinLong(longLong: Int64($0.timeIntervalSince1970 * 1000)) },
                session: KotlinBoolean(bool: cookie.isSessionOnly),
                secure: KotlinBoolean(bool: cookie.isSecure),
                httpOnly: KotlinBoolean(bool: cookie.isHTTPOnly),
                sameSite: nil
            )
            return LoginCookieValue(sourceUrl: probe.url, name: cookie.name, value: cookie.value, attributes: attributes)
        }
    }
    return LoginCookieSnapshot(
        values: values,
        rawHeader: rawHeader.isEmpty ? nil : rawHeader,
        userAgent: userAgent
    )
}

/// Builds strict host-only HTTPS session cookies scoped solely to `challengeURL`.
public func sessionChallengeSeedCookies(
    _ seedCookies: [SessionChallengeSeedCookie],
    challengeURL: URL
) -> [HTTPCookie] {
    guard challengeURL.scheme?.lowercased() == "https",
          let host = challengeURL.host,
          !host.isEmpty,
          challengeURL.user == nil,
          challengeURL.password == nil
    else {
        return []
    }
    return seedCookies.compactMap { seed in
        guard !seed.name.isEmpty else { return nil }
        return HTTPCookie(properties: [
            .originURL: challengeURL,
            .path: "/",
            .name: seed.name,
            .value: seed.value,
            .secure: "TRUE",
        ])
    }
}

/// Collects cookies matching the declared challenge probe URLs and cookie names.
public func sessionChallengeCookieSnapshot(
    cookies: [HTTPCookie],
    probes: [SessionChallengeCookieProbe],
    userAgent: String? = nil
) -> SessionChallengeCookieSnapshot {
    let preferredCookies = cookies.sortedByRequestSpecificity()
    var seen = Set<[String]>()
    let values = probes.flatMap { probe -> [SessionChallengeCookieValue] in
        let url = URL(string: probe.url)
        let names = Set(probe.cookies.map(\.name))
        return preferredCookies.compactMap { cookie in
            guard cookie.matchesRequest(url: url),
                  names.contains(cookie.name),
                  seen.insert([probe.url, cookie.name, cookie.domain, cookie.path]).inserted
            else {
                return nil
            }
            let validDomain = cookie.domain.count <= 253 && !cookie.domain.containsISOControl
                ? cookie.domain
                : nil
            let validPath = cookie.path.hasPrefix("/") && cookie.path.count <= 8_192 && !cookie.path.containsISOControl
                ? cookie.path
                : nil
            let rawSameSite = cookie.sameSitePolicy?.rawValue.lowercased()
            let sameSite = (rawSameSite == "strict" || rawSameSite == "lax" || rawSameSite == "none")
                ? rawSameSite
                : nil
            let attributes = SessionChallengeCookieAttributes(
                domain: validDomain,
                hostOnly: nil,
                path: validPath,
                expiresAt: cookie.expiresDate.map { KotlinLong(longLong: Int64($0.timeIntervalSince1970 * 1000)) },
                session: KotlinBoolean(bool: cookie.isSessionOnly),
                secure: KotlinBoolean(bool: cookie.isSecure),
                httpOnly: KotlinBoolean(bool: cookie.isHTTPOnly),
                sameSite: sameSite
            )
            return SessionChallengeCookieValue(
                sourceUrl: probe.url,
                name: cookie.name,
                value: cookie.value,
                attributes: attributes
            )
        }
    }
    return SessionChallengeCookieSnapshot(
        cookies: values,
        userAgent: userAgent
    )
}

private extension String {
    var containsISOControl: Bool {
        unicodeScalars.contains { CharacterSet.controlCharacters.contains($0) }
    }
}

private extension Array where Element == HTTPCookie {
    func sortedByRequestSpecificity() -> [HTTPCookie] {
        sorted {
            if $0.path.count != $1.path.count { return $0.path.count > $1.path.count }
            let domains = [$0.domain, $1.domain].map { $0.trimmingCharacters(in: CharacterSet(charactersIn: ".")) }
            if domains[0].count != domains[1].count { return domains[0].count > domains[1].count }
            return !$0.domain.hasPrefix(".") && $1.domain.hasPrefix(".")
        }
    }
}

extension HTTPCookie {
    func matchesRequest(url: URL?) -> Bool {
        guard let url, let host = url.host?.lowercased() else { return false }
        if isSecure && url.scheme?.lowercased() != "https" { return false }

        let rawDomain = domain.lowercased()
        let cookieDomain = rawDomain.trimmingCharacters(in: CharacterSet(charactersIn: "."))
        let domainMatches =
            rawDomain.hasPrefix(".")
                ? host == cookieDomain || host.hasSuffix(".\(cookieDomain)")
                : host == cookieDomain
        let requestPath = url.path.isEmpty ? "/" : url.path
        let cookiePath = path.isEmpty ? "/" : path
        let pathMatches =
            requestPath == cookiePath ||
            (requestPath.hasPrefix(cookiePath) &&
                (cookiePath.hasSuffix("/") || requestPath.dropFirst(cookiePath.count).first == "/"))
        return domainMatches && pathMatches
    }
}

public func localizedPresentationString(
    _ key: String,
    fallback: String,
    arguments: [String] = []
) -> String {
    FlareAppleCoreLocalization.string(key, fallback: fallback, arguments: arguments)
}

public func openProfileAccessibilityLabel(handle: String) -> String {
    localizedPresentationString(
        "profile_open_user",
        fallback: "Open profile for %@",
        arguments: [handle]
    )
}

public func galleryMetricName(_ icon: UiIcon) -> String {
    switch icon {
    case .eye:
        localizedPresentationString("gallery_views", fallback: "Views")
    case .heart:
        localizedPresentationString("gallery_bookmarks", fallback: "Bookmarks")
    default:
        localizedPresentationString("gallery_engagement", fallback: "Engagement")
    }
}

public extension UiTimelineV2 {
    var timelineContentPost: UiTimelineV2.Post? {
        switch onEnum(of: self) {
        case .post(let post):
            return post
        case .timelinePostItem(let item):
            return item.presentation.repost ?? item.post
        default:
            return nil
        }
    }
}

public extension UiText {
    var text: String {
        switch onEnum(of: self) {
        case .localized(let localized):
            localized.string.text
        case .raw(let raw):
            raw.string
        case .externalRef(let external):
            PluginTextResolverV1.shared.resolve(text: external)
        }
    }
}

public extension UiStrings {
    var text: String {
        switch self {
        case .home:
            localizedPresentationString("home_tab_home_title", fallback: "Home")
        case .notifications:
            localizedPresentationString("home_tab_notifications_title", fallback: "Notifications")
        case .discover:
            localizedPresentationString("discover_title", fallback: "Discover")
        case .me:
            localizedPresentationString("home_tab_me_title", fallback: "Me")
        case .settings:
            localizedPresentationString("settings_title", fallback: "Settings")
        case .mastodonLocal:
            localizedPresentationString("mastodon_local_timeline", fallback: "Local")
        case .mastodonPublic:
            localizedPresentationString("mastodon_tab_public_title", fallback: "Public")
        case .featured:
            localizedPresentationString("home_tab_featured_title", fallback: "Featured")
        case .forYou:
            localizedPresentationString("home_tab_for_you_title", fallback: "For You")
        case .popular:
            localizedPresentationString("home_tab_popular_title", fallback: "Popular")
        case .bookmark:
            localizedPresentationString("home_tab_bookmarks_title", fallback: "Bookmarks")
        case .favourite:
            localizedPresentationString("home_tab_favorite_title", fallback: "Favorites")
        case .list:
            localizedPresentationString("all_lists_title", fallback: "Lists")
        case .feeds:
            localizedPresentationString("bluesky_feeds_title", fallback: "Feeds")
        case .directMessage:
            localizedPresentationString("direct_messages_title", fallback: "Direct Messages")
        case .rss:
            localizedPresentationString("rss_title", fallback: "Subscriptions")
        case .antenna:
            localizedPresentationString("antenna_title", fallback: "Antennas")
        case .mixedTimeline:
            localizedPresentationString("mixed_timeline_title", fallback: "Mixed")
        case .social:
            localizedPresentationString("social_title", fallback: "Social")
        case .liked:
            localizedPresentationString("liked_tab_title", fallback: "Liked")
        case .allRssFeeds:
            localizedPresentationString("all_rss_feeds_title", fallback: "All Subscriptions")
        case .posts:
            localizedPresentationString("local_history_status", fallback: "Posts")
        case .channel:
            localizedPresentationString("channel_title", fallback: "Channel")
        case .default:
            localizedPresentationString("Default", fallback: "Default")
        case .login:
            localizedPresentationString("Login", fallback: "Log in")
        case .verify:
            localizedPresentationString("verify_button", fallback: "Verify")
        case .cancel:
            localizedPresentationString("Cancel", fallback: "Cancel")
        case .next:
            localizedPresentationString("service_select_next_button", fallback: "Next")
        case .username:
            localizedPresentationString("bluesky_login_username_hint", fallback: "Username")
        case .password:
            localizedPresentationString("bluesky_login_password_hint", fallback: "Password")
        case .otp:
            localizedPresentationString("bluesky_login_auth_factor_token_hint", fallback: "One-time Password")
        case .oauthLogin:
            localizedPresentationString("bluesky_login_oauth_button", fallback: "OAuth Login")
        case .blueskyFixDelegationScopes:
            localizedPresentationString(
                "bluesky_login_fix_delegation_scopes_button",
                fallback: "Fix Tranquil permissions"
            )
        case .passwordLogin:
            localizedPresentationString("bluesky_login_use_password_button", fallback: "Password Login")
        case .qrConnect:
            localizedPresentationString("nostr_login_qr_button", fallback: "QR Connect")
        case .qrLoginNewCode:
            localizedPresentationString("plugin_login_qr_new_code", fallback: "Generate a new code")
        case .qrLoginRetrySave:
            localizedPresentationString("plugin_login_qr_retry_save", fallback: "Retry saving account")
        case .credentialImport:
            localizedPresentationString("nostr_login_title", fallback: "Credential Import")
        case .externalSigner:
            localizedPresentationString("nostr_login_amber_button", fallback: "External Signer")
        case .webCookieLogin:
            localizedPresentationString("Login", fallback: "Log in")
        case .nostrLoginAccount:
            localizedPresentationString("nostr_login_account_hint", fallback: "Nostr Account")
        case .pixivRankingWeek:
            localizedPresentationString("pixiv_ranking_week_title", fallback: "Weekly Ranking")
        case .pixivRankingMonth:
            localizedPresentationString("pixiv_ranking_month_title", fallback: "Monthly Ranking")
        case .pixivRankingDayMale:
            localizedPresentationString("pixiv_ranking_day_male_title", fallback: "Popular with men")
        case .pixivRankingDayFemale:
            localizedPresentationString("pixiv_ranking_day_female_title", fallback: "Popular with women")
        case .pixivRankingWeekOriginal:
            localizedPresentationString("pixiv_ranking_week_original_title", fallback: "Original Ranking")
        case .pixivRankingWeekRookie:
            localizedPresentationString("pixiv_ranking_week_rookie_title", fallback: "Rookie Ranking")
        case .pixivRankingDayManga:
            localizedPresentationString("pixiv_ranking_day_manga_title", fallback: "Manga Ranking")
        case .pixivRankingDayAi:
            localizedPresentationString("pixiv_ranking_day_ai_title", fallback: "AI Daily Ranking")
        case .pixivRankingDayR18:
            localizedPresentationString("pixiv_ranking_day_r18_title", fallback: "R-18 Daily Ranking")
        case .pixivRankingWeekR18:
            localizedPresentationString("pixiv_ranking_week_r18_title", fallback: "R-18 Weekly Ranking")
        case .pixivRankingDayR18Ai:
            localizedPresentationString("pixiv_ranking_day_r18_ai_title", fallback: "R-18 AI Daily Ranking")
        case .pixivPrivateFollowing:
            localizedPresentationString("pixiv_private_following_title", fallback: "Private Following")
        case .pixivPrivateBookmarks, .pixivPrivateFavourites:
            localizedPresentationString("pixiv_private_favourites_title", fallback: "Private Favorites")
        case .illustrations:
            localizedPresentationString("illustrations_title", fallback: "Illustrations")
        case .manga:
            localizedPresentationString("manga_title", fallback: "Manga")
        case .fanboxSupported:
            localizedPresentationString("fanbox_supported_title", fallback: "Supporting")
        case .fanboxRecommendedCreators:
            localizedPresentationString("fanbox_recommended_creators_title", fallback: "Recommended creators")
        case .following:
            localizedPresentationString("matrix_following", fallback: "Following")
        case .postsWithReplies:
            localizedPresentationString("posts_with_replies_title", fallback: "Posts and replies")
        case .highlights:
            localizedPresentationString("profile_tab_highlights", fallback: "Highlights")
        case .comments:
            localizedPresentationString("status_detail_comments", fallback: "Comments")
        case .byPopularity:
            localizedPresentationString("status_detail_by_popularity", fallback: "By popularity")
        case .byTime:
            localizedPresentationString("status_detail_by_time", fallback: "By time")
        case .replies:
            localizedPresentationString("status_detail_replies", fallback: "Replies")
        case .quotes:
            localizedPresentationString("status_detail_quotes", fallback: "Quotes")
        case .relevance:
            localizedPresentationString("status_detail_relevance", fallback: "Most relevant")
        case .recency:
            localizedPresentationString("status_detail_recency", fallback: "Latest")
        case .likes:
            localizedPresentationString("status_detail_likes", fallback: "Most liked")
        case .oldest:
            localizedPresentationString("status_detail_oldest", fallback: "Oldest")
        case .repostedBy:
            localizedPresentationString("status_detail_reposted_by", fallback: "Reposted by")
        case .likedBy:
            localizedPresentationString("status_detail_liked_by", fallback: "Liked by")
        case .reactions:
            localizedPresentationString("status_detail_reactions", fallback: "Reactions")
        case .allReactions:
            localizedPresentationString("status_detail_all_reactions", fallback: "All reactions")
        case .users:
            localizedPresentationString("search_tab_users", fallback: "Users")
        case .hashtags:
            localizedPresentationString("search_tab_hashtags", fallback: "Hashtags")
        case .top:
            localizedPresentationString("search_filter_top", fallback: "Top")
        case .latest:
            localizedPresentationString("search_filter_latest", fallback: "Latest")
        case .creators:
            localizedPresentationString("search_tab_creators", fallback: "Creators")
        case .realtime:
            localizedPresentationString("search_filter_realtime", fallback: "Realtime")
        case .reposts:
            localizedPresentationString("vvo_status_reposts", fallback: "Reposts")
        case .articles:
            localizedPresentationString("profile_tab_articles", fallback: "Articles")
        case .weiboFriendsCircle:
            localizedPresentationString("weibo_friends_circle_title", fallback: "Friends Circle")
        case .weiboPrivateFollowing:
            localizedPresentationString("weibo_private_following_title", fallback: "Private Following")
        case .media:
            localizedPresentationString("appearance_media_group_title", fallback: "Media")
        case .accountEditTitle:
            localizedPresentationString("account_edit_title", fallback: "Edit account")
        case .accountSettingsTitle:
            localizedPresentationString("account_settings_title", fallback: "Account settings")
        case .accountEditProfile:
            localizedPresentationString("account_edit_profile", fallback: "Edit profile")
        case .accountEditSave:
            localizedPresentationString("account_edit_save", fallback: "Save")
        case .accountEditDiscardTitle:
            localizedPresentationString("account_edit_discard_title", fallback: "Discard changes?")
        case .accountEditDiscardMessage:
            localizedPresentationString("account_edit_discard_message", fallback: "You have unsaved changes. Discard them?")
        case .accountEditDiscardConfirm:
            localizedPresentationString("account_edit_discard_confirm", fallback: "Discard")
        case .accountEditDisplayName:
            localizedPresentationString("account_edit_display_name", fallback: "Display name")
        case .accountEditBio:
            localizedPresentationString("account_edit_bio", fallback: "Bio")
        case .accountEditAvatar:
            localizedPresentationString("account_edit_avatar", fallback: "Avatar")
        case .accountEditBanner:
            localizedPresentationString("account_edit_banner", fallback: "Banner")
        case .accountEditChooseImage:
            localizedPresentationString("account_edit_choose_image", fallback: "Choose image")
        case .accountEditEnterImageUrl:
            localizedPresentationString("account_edit_enter_image_url", fallback: "Enter image URL")
        case .accountEditRemoveImage:
            localizedPresentationString("account_edit_remove_image", fallback: "Remove image")
        case .accountEditSectionProfileInfo:
            localizedPresentationString("account_edit_section_profile_info", fallback: "Profile info")
        case .accountEditSectionProfileFields:
            localizedPresentationString("account_edit_section_profile_fields", fallback: "Profile fields")
        case .accountEditSectionIdentityLinks:
            localizedPresentationString("account_edit_section_identity_links", fallback: "Identity & links")
        case .accountEditSectionAccountOptions:
            localizedPresentationString("account_edit_section_account_options", fallback: "Account options")
        case .accountEditSectionPostingDefaults:
            localizedPresentationString("account_edit_section_posting_defaults", fallback: "Posting defaults")
        case .accountEditSectionPrivacy:
            localizedPresentationString("account_edit_section_privacy", fallback: "Privacy")
        case .accountEditSectionAccountSettings:
            localizedPresentationString("account_edit_section_account_settings", fallback: "Account settings")
        case .accountEditFieldLocation:
            localizedPresentationString("account_edit_field_location", fallback: "Location")
        case .accountEditFieldWebsite:
            localizedPresentationString("account_edit_field_website", fallback: "Website")
        case .accountEditFieldBirthday:
            localizedPresentationString("account_edit_field_birthday", fallback: "Birthday")
        case .accountEditFieldName:
            localizedPresentationString("account_edit_field_name", fallback: "Name")
        case .accountEditFieldNip05:
            localizedPresentationString("account_edit_field_nip05", fallback: "NIP-05 address")
        case .accountEditFieldLud16:
            localizedPresentationString("account_edit_field_lud16", fallback: "Lightning address")
        case .accountEditFieldPronouns:
            localizedPresentationString("account_edit_field_pronouns", fallback: "Pronouns")
        case .accountEditFieldLocked:
            localizedPresentationString("account_edit_field_locked", fallback: "Require follow approval")
        case .accountEditFieldBot:
            localizedPresentationString("account_edit_field_bot", fallback: "Bot account")
        case .accountEditFieldCat:
            localizedPresentationString("account_edit_field_cat", fallback: "Cat account")
        case .accountEditFieldDiscoverable:
            localizedPresentationString("account_edit_field_discoverable", fallback: "Discoverable")
        case .accountEditFieldExplorable:
            localizedPresentationString("account_edit_field_explorable", fallback: "Show in explore")
        case .accountEditFieldHideOnlineStatus:
            localizedPresentationString("account_edit_field_hide_online_status", fallback: "Hide online status")
        case .accountEditFieldAlwaysMarkNsfw:
            localizedPresentationString("account_edit_field_always_mark_nsfw", fallback: "Always mark media as sensitive")
        case .accountEditFieldDefaultPrivacy:
            localizedPresentationString("account_edit_field_default_privacy", fallback: "Default post privacy")
        case .accountEditFieldDefaultSensitive:
            localizedPresentationString("account_edit_field_default_sensitive", fallback: "Mark media as sensitive by default")
        case .accountEditFieldProtected:
            localizedPresentationString("account_edit_field_protected", fallback: "Protect your posts")
        case .accountEditFieldCustomFields:
            localizedPresentationString("account_edit_field_custom_fields", fallback: "Custom fields")
        case .accountEditFieldKeyPlaceholder:
            localizedPresentationString("account_edit_field_key_placeholder", fallback: "Label")
        case .accountEditFieldValuePlaceholder:
            localizedPresentationString("account_edit_field_value_placeholder", fallback: "Value")
        case .accountEditAddField:
            localizedPresentationString("account_edit_add_field", fallback: "Add field")
        case .accountEditPrivacyPublic:
            localizedPresentationString("account_edit_privacy_public", fallback: "Public")
        case .accountEditPrivacyUnlisted:
            localizedPresentationString("account_edit_privacy_unlisted", fallback: "Unlisted")
        case .accountEditPrivacyPrivate:
            localizedPresentationString("account_edit_privacy_private", fallback: "Followers only")
        case .nostrManageRelays:
            localizedPresentationString("nostr_manage_relays", fallback: "Manage relays")
        case .accountEditErrorTooLong:
            localizedPresentationString("account_edit_error_too_long", fallback: "Too long")
        case .accountEditErrorBlank:
            localizedPresentationString("account_edit_error_blank", fallback: "Cannot be blank")
        case .accountEditErrorInvalidUrl:
            localizedPresentationString("account_edit_error_invalid_url", fallback: "Invalid URL")
        case .accountEditErrorInvalidDate:
            localizedPresentationString("account_edit_error_invalid_date", fallback: "Invalid date (YYYY-MM-DD)")
        case .accountEditReset:
            localizedPresentationString("account_edit_reset", fallback: "Reset")
        case .accountEditNone:
            localizedPresentationString("account_edit_none", fallback: "None")
        case .accountEditRetry:
            localizedPresentationString("account_edit_retry", fallback: "Retry")
        case .accountEditSaveFailed:
            localizedPresentationString("account_edit_save_failed", fallback: "Failed to save profile")
        case .videos:
            localizedPresentationString("profile_tab_videos", fallback: "Videos")
        case .original:
            localizedPresentationString("profile_tab_original", fallback: "Original")
        case .gallery:
            localizedPresentationString("profile_tab_gallery", fallback: "Gallery")
        case .novels:
            localizedPresentationString("profile_tab_novels", fallback: "Novels")
        case .starterPacks:
            localizedPresentationString("profile_tab_starter_packs", fallback: "Starter Packs")
        case .clips:
            localizedPresentationString("profile_tab_clips", fallback: "Clips")
        case .pages:
            localizedPresentationString("profile_tab_pages", fallback: "Pages")
        case .plans:
            localizedPresentationString("profile_tab_plans", fallback: "Plans")
        }
    }
}

public extension ActionMenuItemText {
    var resolvedString: String {
        switch onEnum(of: self) {
        case .raw(let raw):
            raw.text
        case .localized(let localized):
            switch localized.type {
            case .like:
                localizedPresentationString("like", fallback: "like")
            case .unlike:
                localizedPresentationString("unlike", fallback: "Unlike")
            case .retweet:
                localizedPresentationString("Repost", fallback: "Repost")
            case .unretweet:
                localizedPresentationString("retweet_remove", fallback: "Remove repost")
            case .reply:
                localizedPresentationString("compose_title_reply", fallback: "compose_title_reply")
            case .comment:
                localizedPresentationString("comment", fallback: "comment")
            case .quote:
                localizedPresentationString("compose_title_quote", fallback: "compose_title_quote")
            case .bookmark:
                localizedPresentationString("bookmark_add", fallback: "Add bookmark")
            case .unbookmark:
                localizedPresentationString("bookmark_remove", fallback: "Remove bookmark")
            case .more:
                localizedPresentationString("more", fallback: "more")
            case .delete:
                localizedPresentationString("delete", fallback: "delete")
            case .report:
                localizedPresentationString("bluesky_report", fallback: "bluesky_report")
            case .react:
                localizedPresentationString("reaction_add", fallback: "Add reaction")
            case .share:
                localizedPresentationString("fx_share", fallback: "Share")
            case .fxShare:
                localizedPresentationString("share_via_fxembed", fallback: "Share via FxEmbed")
            case .unReact:
                localizedPresentationString("reaction_remove", fallback: "Remove reaction")
            case .editUserList:
                localizedPresentationString("edit_user_in_list", fallback: "Edit user in list")
            case .sendMessage:
                localizedPresentationString("send_message", fallback: "Send message")
            case .mute:
                localizedPresentationString("mute", fallback: "Mute")
            case .unMute:
                localizedPresentationString("unmute", fallback: "Unmute")
            case .block:
                localizedPresentationString("block", fallback: "Block")
            case .unBlock:
                localizedPresentationString("unblock", fallback: "Unblock")
            case .blockWithHandleParameter:
                localizedPresentationString(
                    "block_user_with_handle %@",
                    fallback: "Block %@",
                    arguments: [localized.parameters.first ?? ""]
                )
            case .muteWithHandleParameter:
                localizedPresentationString(
                    "mute_user_with_handle %@",
                    fallback: "Mute %@",
                    arguments: [localized.parameters.first ?? ""]
                )
            case .acceptFollowRequest:
                localizedPresentationString("accept_follow_request", fallback: "Accept follow request")
            case .rejectFollowRequest:
                localizedPresentationString("reject_follow_request", fallback: "Reject follow request")
            case .retryTranslation:
                localizedPresentationString("Retry translation", fallback: "Retry translation")
            case .translate:
                localizedPresentationString("Translate", fallback: "Translate")
            case .showOriginal:
                localizedPresentationString("Show original", fallback: "Show original")
            case .favorite:
                localizedPresentationString("Favorite", fallback: "Favorite")
            case .unFavorite:
                localizedPresentationString("misskey_channel_unfavorite", fallback: "misskey_channel_unfavorite")
            }
        }
    }
}

public extension UiIcon {
    var image: Image {
        Image(fontAwesome: fontAwesomeIcon)
    }

    var fontAwesomeIcon: FontAwesomeIcon {
        switch self {
        case .home:
            .house
        case .notification:
            .bell
        case .search:
            .magnifyingGlass
        case .profile:
            .circleUser
        case .settings:
            .gear
        case .local:
            .users
        case .world:
            .globe
        case .featured:
            .rectangleList
        case .bookmark:
            .bookmark
        case .unbookmark:
            .bookmarkFill
        case .heart, .like:
            .heart
        case .unlike:
            .heartFill
        case .twitter:
            .twitter
        case .x:
            .xTwitter
        case .mastodon:
            .mastodon
        case .misskey:
            .misskey
        case .bluesky:
            .bluesky
        case .nostr:
            .nostr
        case .weibo:
            .weibo
        case .pixiv:
            .pixiv
        case .fanbox:
            .pixiv
        case .list:
            .list
        case .feeds, .rss:
            .squareRss
        case .messages, .chatMessage:
            .message
        case .channel:
            .tv
        case .retweet, .unretweet:
            .retweet
        case .reply, .quote:
            .reply
        case .comment:
            .commentDots
        case .more:
            .ellipsis
        case .moreVerticel:
            .ellipsisVertical
        case .delete:
            .trash
        case .report, .info:
            .circleInfo
        case .eye:
            .eye
        case .react:
            .plus
        case .unReact:
            .minus
        case .share:
            .shareNodes
        case .mute, .unMute:
            .volumeXmark
        case .block, .unBlock:
            .userSlash
        case .follow:
            .userPlus
        case .favourite:
            .starFill
        case .unFavourite:
            .star
        case .mention:
            .at
        case .poll:
            .squarePollHorizontal
        case .edit:
            .pen
        case .pin:
            .thumbtack
        case .check:
            .check
        case .translate:
            .language
        case .screenshot:
            .image
        }
    }
}

public extension UiMangaStatus {
    var localizedLabel: String {
        switch self {
        case .ongoing:
            localizedPresentationString("manga_status_ongoing", fallback: "Ongoing")
        case .completed:
            localizedPresentationString("manga_status_completed", fallback: "Completed")
        case .hiatus:
            localizedPresentationString("manga_status_hiatus", fallback: "Hiatus")
        case .cancelled:
            localizedPresentationString("manga_status_cancelled", fallback: "Cancelled")
        }
    }
}

public extension MangaReadingDirection {
    var localizedLabel: String {
        switch self {
        case .rtl:
            localizedPresentationString("manga_reader_direction_rtl", fallback: "Right to Left")
        case .ltr:
            localizedPresentationString("manga_reader_direction_ltr", fallback: "Left to Right")
        case .webtoon:
            localizedPresentationString("manga_reader_direction_webtoon", fallback: "Webtoon")
        }
    }
}

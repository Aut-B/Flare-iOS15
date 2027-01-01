package dev.dimension.flare.feature.plugin.wire

import dev.dimension.flare.feature.plugin.abi.PluginAbiV1
import dev.dimension.flare.feature.plugin.abi.PluginJsonV1
import dev.dimension.flare.feature.plugin.host.PluginUrlPolicy
import dev.dimension.flare.feature.plugin.host.isCookieValueChar
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlin.native.HiddenFromObjC
import kotlin.time.Instant

@HiddenFromObjC
public object WireLimitsV1 {
    public const val MAX_PAGE_SIZE: Int = 100
    public const val MAX_PAGE_ITEMS: Int = 200
    public const val MAX_ID_LENGTH: Int = 512
    public const val MAX_CURSOR_LENGTH: Int = 4_096
    public const val MAX_ENTITY_TOKEN_LENGTH: Int = 8_192
    public const val MAX_ACTION_TOKEN_LENGTH: Int = 8_192
    public const val MAX_PENDING_PAYLOAD_BYTES: Int = 64 * 1_024
    public const val MAX_CREDENTIAL_BYTES: Int = 64 * 1_024
    public const val MAX_ERROR_TEXT_LENGTH: Int = 4_096
    public const val MAX_RICH_TEXT_LENGTH: Int = 1_000_000
    public const val MAX_MEDIA_HEADERS: Int = 32
    public const val MAX_MEDIA_HEADER_VALUE_LENGTH: Int = 8_192
    public const val MAX_MEDIA_HEADER_BYTES: Int = 64 * 1_024
    public const val MAX_USER_AGENT_LENGTH: Int = 1_024
    public const val MAX_CHALLENGE_SEED_COOKIES: Int = 32
    public const val MAX_CHALLENGE_SEED_COOKIE_BYTES: Int = 64 * 1_024
}

@HiddenFromObjC
public fun TimelinePageLoadRequestV2.requireValid() {
    require(pageId.isWireName()) { "Invalid timeline page ID" }
    page.requireValid()
}

@HiddenFromObjC
public fun PostContextTabsV2.requireValid() {
    require(tabs.size <= 16) { "Too many post context tabs" }
    val tabIds = tabs.mapTo(mutableSetOf(), PostContextTabV2::id)
    require(tabIds.size == tabs.size && tabIds.all(String::isWireName)) { "Invalid or duplicate post context tab ID" }
    require(replyTabId == null || replyTabId in tabIds) { "Unknown post context reply tab ID" }
    tabs.forEach { tab ->
        tab.title.requireValid()
        tab.filter?.let { filter ->
            require(filter.options.size in 1..32) { "Invalid number of post context filter options" }
            val optionIds = filter.options.mapTo(mutableSetOf(), PostContextFilterOptionV2::id)
            require(optionIds.size == filter.options.size && optionIds.all(String::isWireName)) {
                "Invalid or duplicate post context filter option ID"
            }
            require(filter.defaultOptionId in optionIds) { "Unknown default post context filter option" }
            filter.options.forEach { it.title.requireValid() }
        }
    }
}

@HiddenFromObjC
public fun PostContextPageRequestV2.requireValid() {
    key.requireValid()
    require(tabId.isWireName()) { "Invalid post context tab ID" }
    require(filterId == null || filterId.isWireName()) { "Invalid post context filter option ID" }
    page.requireValid()
}

@HiddenFromObjC
public fun SearchPageRequestV1.requireValid() {
    require(query.length <= 4_096) { "Search query is too long" }
    require(tabId.isWireName()) { "Invalid search tab ID" }
    require(filterId == null || filterId.isWireName()) { "Invalid search filter option ID" }
    page.requireValid()
}

@HiddenFromObjC
public fun SearchSuggestRequestV1.requireValid() {
    require(query.length <= 4_096) { "Search query is too long" }
    require(limit in 1..20) { "Invalid search suggest limit" }
}

@HiddenFromObjC
public fun SearchSuggestionsV1.requireValid() {
    require(users.size <= WireLimitsV1.MAX_PAGE_ITEMS) { "Too many suggested users" }
    require(hashtags.size <= WireLimitsV1.MAX_PAGE_ITEMS) { "Too many suggested hashtags" }
    users.forEach(ProfileV1::requireValid)
    hashtags.forEach(HashtagV1::requireValid)
}

@HiddenFromObjC
public fun PageRequestV1.requireValid() {
    require(limit in 1..WireLimitsV1.MAX_PAGE_SIZE) { "Invalid page size" }
    require(cursor == null || cursor.length <= WireLimitsV1.MAX_CURSOR_LENGTH) { "Cursor is too large" }
    require(parameters.size <= 32) { "Too many page parameters" }
    require(parameters.all { (key, value) -> key.isWireName() && value.length <= 4_096 }) {
        "Invalid page parameter"
    }
}

@HiddenFromObjC
public fun <T> PageV1<T>.requireValid() {
    require(items.size <= WireLimitsV1.MAX_PAGE_ITEMS) { "Too many page items" }
    require(olderCursor == null || olderCursor.length <= WireLimitsV1.MAX_CURSOR_LENGTH) { "Older cursor is too large" }
    require(newerCursor == null || newerCursor.length <= WireLimitsV1.MAX_CURSOR_LENGTH) { "Newer cursor is too large" }
}

@HiddenFromObjC
public fun <T> PageV1<T>.requireValid(validateItem: (T) -> Unit) {
    requireValid()
    items.forEach(validateItem)
}

@HiddenFromObjC
public fun ComposeConfigV2.requireValid(
    allowExtendedVisibility: Boolean = false,
    requireSupportedTypes: Boolean = true,
) {
    require(!requireSupportedTypes || supportedTypes.isNotEmpty()) { "Compose supportedTypes must not be empty" }
    text?.let { require(it.maxLength in 1..1_000_000) { "Invalid compose text limit" } }
    media?.let {
        require(it.maxCount in 0..100) { "Invalid compose media count" }
        require(it.minCountForNew in 0..it.maxCount) { "Invalid compose minimum media count" }
        require(it.maxBytes in 1..1_073_741_824) { "Invalid compose media byte limit" }
        require(it.altTextMaxLength in 0..100_000) { "Invalid alt text limit" }
        require(it.supportedMimeTypes.size <= 128) { "Too many MIME types" }
        require(it.supportedMimeTypes.all(MIME_TYPE::matches)) { "Invalid MIME type" }
    }
    visibility?.let {
        require(it.allowed.isNotEmpty()) { "Visibility set is empty" }
        require(it.default in it.allowed) { "Default visibility is not allowed" }
        require(allowExtendedVisibility || it.allowed.none(VisibilityV1::isExtended)) {
            "Extended visibility requires compose/v3"
        }
    }
    poll?.let { require(it.maxOptions in 2..100) { "Invalid poll option limit" } }
    language?.let { require(it.maxCount in 1..32) { "Invalid language count" } }
}

@HiddenFromObjC
public fun ProfileV1.requireValid() {
    key.requireValid()
    require(handle.isNotBlank() && handle.length <= 512 && handle.none(Char::isISOControl)) { "Invalid profile handle" }
    require(displayName.length <= 1_024) { "Profile display name is too long" }
    displayNameRichText?.let {
        require(it.value.length <= 8_192) { "Rich profile display name is too long" }
        it.requireValid()
    }
    sourceLanguages.requireLanguages()
    avatarUrl.requireHttpsUrl()
    bannerUrl.requireHttpsUrl()
    url.requireHttpsUrl()
    description?.requireValid()
    require(fields.size <= 128) { "Too many profile fields" }
    require(fields.map(ProfileFieldV1::name).distinct().size == fields.size) { "Duplicate profile field" }
    fields.forEach { field ->
        require(field.name.length <= 1_024 && field.name.none(Char::isISOControl)) { "Invalid profile field name" }
        field.value.requireValid()
    }
    listOf(followersCount, followingCount, postsCount).filterNotNull().forEach {
        require(it >= 0) { "Invalid profile count" }
    }
    require(entityToken == null || entityToken.length <= WireLimitsV1.MAX_ENTITY_TOKEN_LENGTH) {
        "Profile entity token is too large"
    }
    actions.requireValid()
}

@HiddenFromObjC
public fun PostV1.requireValid() {
    key.requireValid()
    target?.requireValid()
    author?.requireValid()
    createdAt.requireTimestamp()
    content.requireValid()
    require(authorSubtitle == null || (authorSubtitle.length <= 1_024 && authorSubtitle.none(Char::isISOControl))) {
        "Invalid post author subtitle"
    }
    require(visibility?.isExtended != true && (extendedVisibility == null || (visibility == null && extendedVisibility.isExtended))) {
        "Use extendedVisibility alone for friends or selfOnly"
    }
    url.requireHttpsUrl(required = detailType == PostDetailTypeV1.Link)
    require(media.size <= 100) { "Too many media items" }
    media.forEach(MediaV1::requireValid)
    replyTo?.requireValid()
    require(spoilerText == null || spoilerText.length <= WireLimitsV1.MAX_RICH_TEXT_LENGTH) { "Post spoiler is too long" }
    listOf(favouritesCount, repostsCount, repliesCount).filterNotNull().forEach {
        require(it >= 0) { "Invalid post count" }
    }
    require(entityToken == null || entityToken.length <= WireLimitsV1.MAX_ENTITY_TOKEN_LENGTH) {
        "Post entity token is too large"
    }
    actions.requireValid()
    sourceLanguages.requireLanguages()
    require(replyToHandle == null || replyToHandle.length <= 512) { "Reply handle is too long" }
    require(references.size <= 100) { "Too many references" }
    references.forEach { it.key.requireValid() }
    sourceChannel?.let {
        require(it.id.isNotBlank() && it.id.length <= 512 && it.name.length <= 1_024) { "Invalid source channel" }
    }
    card?.let {
        require(it.title.length <= 16_384 && (it.description?.length ?: 0) <= WireLimitsV1.MAX_RICH_TEXT_LENGTH) { "Invalid card" }
        it.url.requireHttpsUrl(required = true)
        it.media?.requireValid()
    }
    poll?.requireValid()
    require(emojiReactions.size <= 100) { "Too many reactions" }
    require(emojiReactions.map { it.name }.distinct().size == emojiReactions.size) { "Duplicate reaction" }
    emojiReactions.forEach {
        require(it.name.isNotBlank() && it.name.length <= 512 && it.count >= 0) { "Invalid reaction" }
        it.url.requireHttpsUrl(required = !it.isUnicode)
        it.actionToken.requireActionToken()
    }
}

@HiddenFromObjC
public fun HashtagV1.requireValid() {
    require(name.isNotBlank() && name.length <= 1_024 && name.none(Char::isISOControl)) { "Invalid hashtag" }
    url.requireHttpsUrl()
}

@HiddenFromObjC
public fun RelationV1.requireValid() {
    profileKey.requireValid()
    require(actionTokens.size <= SemanticActionV1.entries.size) { "Too many relation action tokens" }
    require(actionTokens.values.all { it.length <= WireLimitsV1.MAX_ACTION_TOKEN_LENGTH }) { "Relation action token is too large" }
}

@HiddenFromObjC
public fun SocialListV1.requireValid() {
    require(id.isNotBlank() && id.length <= WireLimitsV1.MAX_ID_LENGTH) { "Invalid list ID" }
    require(title.isNotBlank() && title.length <= 4_096) { "Invalid list title" }
    require(memberCount == null || memberCount >= 0) { "Invalid list member count" }
    require(description == null || description.length <= 4_096) { "List description is too long" }
    avatarUrl.requireHttpsUrl()
    creator?.requireValid()
    require(entityToken == null || entityToken.length <= WireLimitsV1.MAX_ENTITY_TOKEN_LENGTH) { "List entity token is too large" }
}

@HiddenFromObjC
public fun DirectMessageRoomV1.requireValid() {
    key.requireValid()
    require(title.length <= 4_096) { "Direct-message room title is too long" }
    require(participants.size <= 256) { "Too many direct-message participants" }
    participants.forEach(ProfileV1::requireValid)
    lastMessage?.let { message ->
        message.requireValid()
        require(message.roomKey == key) { "Direct-message room contains a message from another room" }
    }
    require(unreadCount >= 0) { "Invalid direct-message unread count" }
    require(entityToken == null || entityToken.length <= WireLimitsV1.MAX_ENTITY_TOKEN_LENGTH) {
        "Direct-message room entity token is too large"
    }
}

@HiddenFromObjC
public fun DirectMessageV1.requireValid() {
    key.requireValid()
    roomKey.requireValid()
    sender.requireValid()
    createdAt.requireTimestamp()
    content.requireValid()
    when (val body = body) {
        is DirectMessageBodyV1.Media -> body.media.requireValid()
        is DirectMessageBodyV1.Post -> body.post.requireValid()
        DirectMessageBodyV1.Deleted, null -> Unit
    }
    require(entityToken == null || entityToken.length <= WireLimitsV1.MAX_ENTITY_TOKEN_LENGTH) {
        "Direct-message entity token is too large"
    }
}

@HiddenFromObjC
public fun ArticleV1.requireValid() {
    key.requireValid()
    require(title.isNotBlank() && title.length <= 16_384) { "Invalid article title" }
    author?.requireValid()
    attribution?.let {
        require(author == null) { "Provide either an article author or attribution" }
        require(listOfNotNull(it.siteName, it.byline).all { text -> text.length <= 1_024 && text.none(Char::isISOControl) }) {
            "Invalid article attribution"
        }
        it.iconUrl.requireHttpsUrl()
    }
    createdAt?.requireTimestamp()
    content.requireValid()
    url.requireHttpsUrl()
    coverUrl.requireHttpsUrl()
    require(blocks.size <= 200) { "Too many article blocks" }
    blocks.forEach(ArticleBlockV1::requireValid)
}

private fun ArticleBlockV1.requireValid() {
    when (this) {
        is ArticleBlockV1.Text -> {
            content.requireValid()
        }

        is ArticleBlockV1.Image -> {
            require(media.type == MediaTypeV1.Image) { "Article image block requires image media" }
            media.requireValid()
        }

        is ArticleBlockV1.Video -> {
            require(media.type == MediaTypeV1.Video) { "Article video block requires video media" }
            media.requireValid()
        }

        is ArticleBlockV1.File -> {
            require(name.isNotBlank() && name.length <= 512 && name.none { it == '/' || it == '\\' || it.isISOControl() }) {
                "Invalid article file name"
            }
            require(name != "." && name != ".." && (sizeBytes == null || sizeBytes >= 0)) { "Invalid article file" }
            require(extension == null || FILE_EXTENSION.matches(extension)) { "Invalid article file extension" }
            url.requireHttpsUrl(required = true)
            customHeaders.requireValidMediaHeaders()
        }

        is ArticleBlockV1.Embed -> {
            require((title?.length ?: 0) <= 16_384 && (description?.length ?: 0) <= WireLimitsV1.MAX_RICH_TEXT_LENGTH) {
                "Invalid article embed metadata"
            }
            url.requireHttpsUrl(required = true)
            imageUrl.requireHttpsUrl()
        }

        is ArticleBlockV1.ContentGate -> {
            require(feeRequired == null || feeRequired >= 0) { "Invalid article subscription fee" }
            actionUrl.requireHttpsUrl()
        }
    }
}

@HiddenFromObjC
public fun GalleryV1.requireValid() {
    key.requireValid()
    require(title.length <= 16_384) { "Gallery title is too long" }
    author?.requireValid()
    createdAt.requireTimestamp()
    content?.requireValid()
    url.requireHttpsUrl(required = true)
    require(images.isNotEmpty() && images.size <= 100) { "Invalid gallery image count" }
    images.forEach(MediaV1::requireValid)
    require(entityToken == null || entityToken.length <= WireLimitsV1.MAX_ENTITY_TOKEN_LENGTH) {
        "Gallery entity token is too large"
    }
    actions.requireValid()
}

@HiddenFromObjC
public fun MangaV1.requireValid(mediaNetwork: Boolean = true) {
    key.requireValid()
    require(title.isNotBlank() && title.length <= 16_384) { "Invalid manga title" }
    require(altTitles.size <= 64 && altTitles.all { it.isNotBlank() && it.length <= 4_096 && it.none(Char::isISOControl) }) {
        "Invalid manga alternate titles"
    }
    cover?.let {
        require(mediaNetwork) { "Plugin has no media network permission" }
        require(it.type == MediaTypeV1.Image) { "Manga cover must be an image" }
        it.requireValid()
    }
    author?.let {
        it.requireValid()
        require(mediaNetwork || (it.avatarUrl.isNullOrBlank() && it.bannerUrl.isNullOrBlank())) {
            "Plugin has no media network permission"
        }
    }
    require(authors.size <= 64 && authors.all { it.isNotBlank() && it.length <= 1_024 && it.none(Char::isISOControl) }) {
        "Invalid manga authors"
    }
    require(artists.size <= 64 && artists.all { it.isNotBlank() && it.length <= 1_024 && it.none(Char::isISOControl) }) {
        "Invalid manga artists"
    }
    content?.let {
        it.requireValid()
        if (it.format == RichTextFormatV1.Html) {
            val html = it.validatedHtml()
            require(mediaNetwork || (html.getElementsByTag("img").isEmpty() && html.getElementsByTag("emoji").isEmpty())) {
                "Plugin has no media network permission"
            }
        }
    }
    url.requireHttpsUrl()
    updatedAt?.requireTimestamp()
    require(tags == null || tagGroups == null) { "Manga cannot declare both tags and tagGroups" }
    tags?.let {
        require(it.size <= 200) { "Too many manga tags" }
        it.forEach(MangaTagV1::requireValid)
    }
    tagGroups?.let { groups ->
        require(groups.size <= 64) { "Too many manga tag groups" }
        val groupIds = groups.mapTo(mutableSetOf(), MangaTagGroupV1::id)
        require(groupIds.size == groups.size && groupIds.all(String::isMangaId)) { "Invalid or duplicate manga tag group ID" }
        groups.forEach { group ->
            group.title.requireValid()
            require(group.tags.size <= 200) { "Too many tags in manga tag group" }
            group.tags.forEach(MangaTagV1::requireValid)
        }
    }
    require(chapters == null || chapterGroups == null) { "Manga cannot declare both chapters and chapterGroups" }
    chapterGroups?.let { groups ->
        require(groups.size <= 32) { "Too many manga chapter groups" }
        val groupIds = groups.mapTo(mutableSetOf(), MangaChapterGroupV1::id)
        require(groupIds.size == groups.size && groupIds.all(String::isMangaId)) { "Invalid or duplicate manga chapter group ID" }
        groups.forEach { it.title.requireValid() }
    }
    val allChapters = chapters ?: chapterGroups?.flatMap(MangaChapterGroupV1::chapters).orEmpty()
    require(allChapters.size <= 5_000) { "Too many manga chapters" }
    val chapterIds = HashSet<String>(allChapters.size)
    allChapters.forEach { chapter ->
        require(chapter.id.isMangaId()) { "Invalid manga chapter ID" }
        require(chapterIds.add(chapter.id)) { "Duplicate manga chapter ID" }
        require(chapter.title.isNotBlank() && chapter.title.length <= 4_096) { "Invalid manga chapter title" }
        require(chapter.subtitle == null || chapter.subtitle.length <= 4_096) { "Manga chapter subtitle is too long" }
        chapter.uploadedAt?.requireTimestamp()
        chapter.url.requireHttpsUrl()
        if (chapter.locked) {
            require(!chapter.url.isNullOrBlank() || !url.isNullOrBlank()) {
                "Locked manga chapter requires chapter.url or manga.url"
            }
        }
        require(chapter.entityToken == null || chapter.entityToken.length <= WireLimitsV1.MAX_ENTITY_TOKEN_LENGTH) {
            "Manga chapter entity token is too large"
        }
    }
    require(entityToken == null || entityToken.length <= WireLimitsV1.MAX_ENTITY_TOKEN_LENGTH) {
        "Manga entity token is too large"
    }
    actions.requireValid()
    sourceLanguages.requireLanguages()
}

@HiddenFromObjC
public fun MangaTagV1.requireValid() {
    require(name.isNotBlank() && name.length <= 1_024 && name.none(Char::isISOControl)) { "Invalid manga tag" }
    target?.requireValid()
}

@HiddenFromObjC
public fun MangaPagesRequestV1.requireValid() {
    key.requireValid()
    require(chapterId.isMangaId()) { "Invalid manga chapter ID" }
    require(entityToken == null || entityToken.length <= WireLimitsV1.MAX_ENTITY_TOKEN_LENGTH) {
        "Manga entity token is too large"
    }
    require(chapterToken == null || chapterToken.length <= WireLimitsV1.MAX_ENTITY_TOKEN_LENGTH) {
        "Manga chapter token is too large"
    }
    require(offset == null || offset >= 0) { "Invalid manga pages offset" }
    require(limit == null || limit in 1..2_000) { "Invalid manga pages limit" }
    require(cursor == null || (cursor.isNotBlank() && cursor.length <= WireLimitsV1.MAX_CURSOR_LENGTH)) {
        "Invalid manga pages cursor"
    }
    require(!(offset != null && cursor != null)) {
        "Manga pages request cannot specify both offset and cursor"
    }
}

@HiddenFromObjC
public fun MangaPagesV1.requireValid(
    mediaNetwork: Boolean,
    pageImageSupported: Boolean,
) {
    require(pages.size in 1..2_000) { "Invalid manga page count" }
    require(offset == null || offset >= 0) { "Invalid manga pages offset" }
    require(totalCount == null || totalCount in 1..50_000) { "Invalid manga pages totalCount" }
    require(nextCursor == null || (nextCursor.isNotBlank() && nextCursor.length <= WireLimitsV1.MAX_CURSOR_LENGTH)) {
        "Invalid manga pages nextCursor"
    }
    totalCount?.let { total ->
        require((offset ?: 0).toLong() + pages.size.toLong() <= total.toLong()) {
            "Manga pages exceed totalCount"
        }
    }
    require(endReached || nextCursor != null) {
        "Manga pages with endReached = false requires nextCursor"
    }
    val pageIds = HashSet<String>(pages.size)
    pages.forEach { page ->
        require(pageIds.add(page.id)) { "Duplicate manga page ID" }
        page.requireValid(mediaNetwork = mediaNetwork, pageImageSupported = pageImageSupported)
    }
}

@HiddenFromObjC
public fun MangaPagesV1.requireValid(
    mediaNetwork: Boolean,
    pageImageSupported: Boolean,
    request: MangaPagesRequestV1,
) {
    request.requireValid()
    requireValid(mediaNetwork = mediaNetwork, pageImageSupported = pageImageSupported)
    if (request.cursor != null) {
        require(totalCount == null) { "Cursor manga pages response cannot specify totalCount" }
        return
    }
    val requestedOffset = request.offset
    if (requestedOffset != null && requestedOffset > 0) {
        require(totalCount != null) { "Range manga pages response requires totalCount" }
        val returnedOffset = requireNotNull(offset) { "Range manga pages response requires offset" }
        require(returnedOffset <= requestedOffset && requestedOffset.toLong() < returnedOffset.toLong() + pages.size.toLong()) {
            "Manga pages response offset does not cover requested offset"
        }
    } else {
        require(offset == null || offset == 0) { "Initial manga pages response offset must be 0" }
    }
}

@HiddenFromObjC
public fun MangaPageV1.requireValid(
    mediaNetwork: Boolean,
    pageImageSupported: Boolean,
) {
    require(mediaNetwork) { "Plugin has no media network permission" }
    require(id.isMangaId()) { "Invalid manga page ID" }
    require((media != null) xor (pageToken != null)) { "Manga page must provide exactly one of media or pageToken" }
    media?.requireValidMangaPageMedia(mediaNetwork)
    pageToken?.let {
        require(pageImageSupported) { "Manga pageToken requires negotiated manga.pageImage operation" }
        require(it.isNotBlank() && it.length <= WireLimitsV1.MAX_ENTITY_TOKEN_LENGTH) { "Invalid manga pageToken" }
    }
    previewUrl.requireHttpsUrl()
    require(width == null || width in 1..100_000) { "Invalid manga page width" }
    require(height == null || height in 1..100_000) { "Invalid manga page height" }
    customHeaders.requireValidMediaHeaders()
}

@HiddenFromObjC
public fun MediaV1.requireValidMangaPageMedia(mediaNetwork: Boolean) {
    require(mediaNetwork) { "Plugin has no media network permission" }
    require(type == MediaTypeV1.Image || type == MediaTypeV1.Gif) { "Manga page media must be image or gif" }
    requireValid()
    url.requireStrictMangaHttpsUrl("Invalid manga page media url")
    previewUrl?.requireStrictMangaHttpsUrl("Invalid manga page media previewUrl")
}

@HiddenFromObjC
public fun MangaPageImageRequestV1.requireValid() {
    key.requireValid()
    require(chapterId.isMangaId()) { "Invalid manga chapter ID" }
    require(pageId.isMangaId()) { "Invalid manga page ID" }
    require(pageToken.isNotBlank() && pageToken.length <= WireLimitsV1.MAX_ENTITY_TOKEN_LENGTH) { "Invalid manga pageToken" }
    require(entityToken == null || entityToken.length <= WireLimitsV1.MAX_ENTITY_TOKEN_LENGTH) {
        "Manga entity token is too large"
    }
    require(chapterToken == null || chapterToken.length <= WireLimitsV1.MAX_ENTITY_TOKEN_LENGTH) {
        "Manga chapter token is too large"
    }
    require(attempt == null || attempt in 0..100) { "Invalid manga page image attempt" }
    failedUrl?.let { url ->
        require(reason == MangaPageImageReasonV1.ImageLoadFailed) {
            "Manga page failedUrl requires imageLoadFailed reason"
        }
        url.requireStrictMangaHttpsUrl("Invalid manga page failedUrl")
    }
}

private fun String.requireStrictMangaHttpsUrl(message: String) {
    require(
        isNotBlank() &&
            startsWith("https://", ignoreCase = true) &&
            none(Char::isISOControl) &&
            none(Char::isWhitespace) &&
            '#' !in this,
    ) {
        message
    }
    val authority = substringAfter("://").substringBefore('/').substringBefore('?')
    require(authority.isNotBlank()) { message }
    PluginUrlPolicy.requireHttpsUrl(this)
}

@HiddenFromObjC
public fun TimelineDescriptorV1.requireValid() {
    require(id.isWireName()) { "Invalid timeline ID" }
    title.requireValid()
    iconUrl.requireHttpsUrl()
    require(parameters.size <= 32) { "Too many timeline parameters" }
    require(parameters.all { (key, value) -> key.isWireName() && value.length <= 4_096 }) { "Invalid timeline parameter" }
}

@HiddenFromObjC
public fun TimelineSectionV1.requireValid() {
    require(id.isWireName()) { "Invalid timeline section ID" }
    title.requireValid()
    timelines.requireValid(TimelineDescriptorV1::requireValid)
}

@HiddenFromObjC
public fun MutationResultV1.requireValid() {
    when (this) {
        is MutationResultV1.UpdatedPost -> {
            post.requireValid()
        }

        is MutationResultV1.UpdatedProfile -> {
            profile.requireValid()
            relation?.requireValid()
            require(relation == null || relation.profileKey == profile.key) { "Profile relation identity mismatch" }
        }

        is MutationResultV1.UpdatedRelation -> {
            relation.requireValid()
        }

        MutationResultV1.Deleted,
        MutationResultV1.NoChange,
        -> {}

        is MutationResultV1.Invalidate -> {
            require(keys.size <= WireLimitsV1.MAX_PAGE_ITEMS) { "Too many invalidated entities" }
            require(keys.distinct().size == keys.size) { "Duplicate invalidated entity" }
            keys.forEach(EntityKeyV1::requireValid)
        }
    }
}

@HiddenFromObjC
public fun MutationResultV1.requireDeleteResult() {
    requireValid()
    require(this === MutationResultV1.Deleted || this === MutationResultV1.NoChange) {
        "Delete operation returned an incompatible mutation result"
    }
}

@HiddenFromObjC
public fun MutationResultV1.requirePostMutationResult(expectedKey: EntityKeyV1) {
    requireValid()
    expectedKey.requireValid()
    when (this) {
        is MutationResultV1.UpdatedPost -> {
            require(post.key == expectedKey) { "Post mutation returned a different post" }
        }

        is MutationResultV1.Invalidate -> {
            require(keys.isNotEmpty() && keys.all { it == expectedKey }) {
                "Post mutation invalidated an unrelated entity"
            }
        }

        MutationResultV1.Deleted,
        MutationResultV1.NoChange,
        -> {}

        is MutationResultV1.UpdatedProfile,
        is MutationResultV1.UpdatedRelation,
        -> {
            require(false) { "Post mutation returned an incompatible mutation result" }
        }
    }
}

@HiddenFromObjC
public fun MutationResultV1.requireRelationMutationResult(expectedKey: EntityKeyV1) {
    requireValid()
    expectedKey.requireValid()
    when (this) {
        is MutationResultV1.UpdatedRelation -> {
            require(relation.profileKey == expectedKey) { "Relation mutation returned a different profile" }
        }

        MutationResultV1.NoChange -> {}

        else -> {
            require(false) { "Relation mutation returned an incompatible mutation result" }
        }
    }
}

@HiddenFromObjC
public fun ComposeResultV1.requireValid() {
    post.requireValid()
}

@HiddenFromObjC
public fun CountResultV1.requireValid() {
    require(value >= 0) { "Invalid count" }
}

@HiddenFromObjC
public fun WireTextV1.requireValid() {
    require((value != null) xor (key != null)) { "Wire text must contain exactly one of value or key" }
    require(value == null || value.isNotBlank()) { "Wire text value is blank" }
    require(value == null || value.length <= WireLimitsV1.MAX_ERROR_TEXT_LENGTH) { "Wire text is too long" }
    if (key != null) {
        require(key.isWireName()) { "Invalid Wire text key" }
        require(!fallback.isNullOrBlank()) { "Localized Wire text requires a fallback" }
        require(fallback.length <= WireLimitsV1.MAX_ERROR_TEXT_LENGTH) { "Wire text fallback is too long" }
    }
    require(args.size <= 16) { "Too many Wire text arguments" }
    require(
        args.all { (name, value) ->
            name.isWireName() &&
                if (value.isString) {
                    value.content.length <= 1_024
                } else {
                    value.booleanOrNull != null || value.doubleOrNull?.isFinite() == true
                }
        },
    ) { "Invalid Wire text arguments" }
}

@HiddenFromObjC
public fun CookieSnapshotV1.requireValid() {
    require(cookies.size <= 512) { "Too many Cookie values" }
    require(
        cookies.all { cookie ->
            cookie.sourceUrl.length <= 8_192 &&
                COOKIE_NAME.matches(cookie.name) &&
                cookie.value.length <= MAX_COOKIE_VALUE_LENGTH
        },
    ) { "Invalid Cookie snapshot" }
    cookies.forEach { cookie ->
        cookie.attributes?.let { attributes ->
            require(attributes.domain == null || (attributes.domain.length <= 253 && attributes.domain.none(Char::isISOControl))) {
                "Invalid Cookie domain"
            }
            require(
                attributes.path == null ||
                    (attributes.path.length <= 8_192 && attributes.path.startsWith('/') && attributes.path.none(Char::isISOControl)),
            ) {
                "Invalid Cookie path"
            }
            require(attributes.sameSite == null || attributes.sameSite in setOf("strict", "lax", "none")) { "Invalid Cookie SameSite" }
        }
    }
    val normalized = copy(userAgent = normalizeUserAgent(userAgent))
    require(encodedSize(normalized, CookieSnapshotV1.serializer()) <= WireLimitsV1.MAX_PENDING_PAYLOAD_BYTES) {
        "Cookie snapshot is too large"
    }
}

@HiddenFromObjC
public fun CookieCheckRequestV1.requireValid() {
    require(methodId.isWireName()) { "Invalid login method ID" }
    require(origin.isNotBlank() && origin.length <= 8_192) { "Invalid login origin" }
    require(flowId.isNotBlank() && flowId.length <= WireLimitsV1.MAX_ID_LENGTH) { "Invalid login flow ID" }
    cookies.requireValid()
    require(pendingPayload == null || encodedJsonSize(pendingPayload) <= WireLimitsV1.MAX_PENDING_PAYLOAD_BYTES) {
        "Login pending payload is too large"
    }
    require(userAgent == null || normalizeUserAgent(userAgent) == userAgent) { "Invalid userAgent" }
}

@HiddenFromObjC
public fun SessionChallengeCompleteRequestV1.requireValid() {
    require(challengeUrl.none(Char::isISOControl) && challengeUrl.none(Char::isWhitespace) && '#' !in challengeUrl) {
        "Invalid challenge URL"
    }
    PluginUrlPolicy.requireHttpsUrl(challengeUrl)
    cookies.requireValid()
    require(cookies.userAgent == null) { "Nested challenge cookie snapshot cannot carry userAgent" }
    require(pendingPayload == null || encodedJsonSize(pendingPayload) <= WireLimitsV1.MAX_PENDING_PAYLOAD_BYTES) {
        "Challenge pending payload is too large"
    }
    require(userAgent == null || normalizeUserAgent(userAgent) == userAgent) { "Invalid userAgent" }
}

@HiddenFromObjC
public fun SessionChallengeResultV1.requireValid() {
    when (this) {
        is SessionChallengeResultV1.Pending -> {
            require(pendingPayload == null || encodedJsonSize(pendingPayload) <= WireLimitsV1.MAX_PENDING_PAYLOAD_BYTES) {
                "Challenge pending payload is too large"
            }
        }

        SessionChallengeResultV1.Completed -> {}
    }
}

@HiddenFromObjC
public fun PluginChallengeV1.requireValid() {
    require(url.none(Char::isISOControl) && url.none(Char::isWhitespace) && '#' !in url) {
        "Invalid challenge URL"
    }
    PluginUrlPolicy.requireHttpsUrl(url)
    require(seedCookies.size <= WireLimitsV1.MAX_CHALLENGE_SEED_COOKIES) { "Too many challenge seed cookies" }
    var totalBytes = 0
    seedCookies.forEach { cookie ->
        require(
            COOKIE_NAME.matches(cookie.name) &&
                cookie.value.length <= MAX_COOKIE_VALUE_LENGTH &&
                cookie.value.all(::isCookieValueChar),
        ) {
            "Invalid challenge seed cookie"
        }
        totalBytes += cookie.name.encodeToByteArray().size + cookie.value.encodeToByteArray().size
    }
    require(totalBytes <= WireLimitsV1.MAX_CHALLENGE_SEED_COOKIE_BYTES) { "Challenge seed cookies are too large" }
}

@HiddenFromObjC
public fun PluginErrorV1.requireValid() {
    message.requireValid()
    require(retryAfterSeconds == null || retryAfterSeconds in 0..604_800) { "Invalid retry delay" }
    require(remoteCode == null || remoteCode.length <= 512) { "Remote error code is too long" }
    if (code == PluginErrorCodeV1.ChallengeRequired) {
        requireNotNull(challenge) { "ChallengeRequired error requires challenge metadata" }.requireValid()
    } else {
        require(challenge == null) { "Challenge metadata is only valid for ChallengeRequired errors" }
    }
}

@HiddenFromObjC
public fun normalizeUserAgent(raw: String?): String? {
    if (raw.isNullOrBlank() || raw.any(Char::isISOControl)) return null
    return raw.trim().takeIf { it.isNotEmpty() && it.length <= WireLimitsV1.MAX_USER_AGENT_LENGTH }
}

@HiddenFromObjC
public fun LoginTransitionV1.requireValid() {
    when (this) {
        is LoginTransitionV1.Pending -> {
            require(pendingPayload == null || encodedJsonSize(pendingPayload) <= WireLimitsV1.MAX_PENDING_PAYLOAD_BYTES) {
                "Login pending payload is too large"
            }
        }

        is LoginTransitionV1.ExternalBrowser -> {
            require(url.isNotBlank() && url.length <= 8_192) { "Invalid external login URL" }
            require(encodedJsonSize(pendingPayload) <= WireLimitsV1.MAX_PENDING_PAYLOAD_BYTES) {
                "Login pending payload is too large"
            }
        }

        is LoginTransitionV1.WebCookie -> {
            require(startUrl.isNotBlank() && startUrl.length <= 8_192) { "Invalid Cookie login URL" }
        }

        is LoginTransitionV1.QrCode -> {
            require(
                content.isNotBlank() && content.none(Char::isISOControl) &&
                    content.encodeToByteArray(throwOnInvalidSequence = true).size <= 1_024,
            ) { "Invalid login QR content" }
            require(expiresInMillis in 1..900_000) { "Invalid login QR lifetime" }
            require(pollIntervalMillis in 1_000..30_000) { "Invalid login QR polling interval" }
            require(encodedJsonSize(pendingPayload) <= WireLimitsV1.MAX_PENDING_PAYLOAD_BYTES) { "Login pending payload is too large" }
        }

        is LoginTransitionV1.QrPending -> {
            require(pendingPayload == null || encodedJsonSize(pendingPayload) <= WireLimitsV1.MAX_PENDING_PAYLOAD_BYTES) {
                "Login pending payload is too large"
            }
        }

        LoginTransitionV1.QrExpired -> {}

        is LoginTransitionV1.Success -> {
            value.requireValid()
        }
    }
}

@HiddenFromObjC
public fun LoginSuccessV1.requireValid() {
    require(accountId.isNotBlank() && accountId.length <= WireLimitsV1.MAX_ID_LENGTH) { "Invalid login account ID" }
    require(origin.isNotBlank() && origin.length <= 8_192) { "Invalid login origin" }
    require(encodedJsonSize(credential) <= WireLimitsV1.MAX_CREDENTIAL_BYTES) { "Login credential is too large" }
    profile.requireValid()
    require(capabilities.size <= 32) { "Too many negotiated capabilities" }
    require(
        capabilities.all { (capability, operations) ->
            CAPABILITY_ID.matches(capability) &&
                operations.size <= 32 &&
                operations.all(METHOD_NAME::matches)
        },
    ) { "Invalid negotiated capabilities" }
    composeConfig.withLegacyComposeTypes(capabilities.keys.usesLegacyCompose())?.requireValid(
        requireSupportedTypes = PluginAbiV1.Capabilities.COMPOSE in capabilities || PluginAbiV1.Capabilities.COMPOSE_V1 in capabilities,
    )
    composeConfigV3?.let {
        require("publish" in capabilities[PluginAbiV1.Capabilities.COMPOSE_V3].orEmpty()) { "composeConfigV3 requires compose/v3" }
        it.requireValid(allowExtendedVisibility = true)
    }
}

private fun encodedJsonSize(value: JsonElement): Int =
    PluginJsonV1
        .encodeToString(JsonElement.serializer(), value)
        .encodeToByteArray()
        .size

private fun <T> encodedSize(
    value: T,
    serializer: kotlinx.serialization.KSerializer<T>,
): Int =
    PluginJsonV1
        .encodeToString(serializer, value)
        .encodeToByteArray()
        .size

@HiddenFromObjC
public fun EntityKeyV1.requireValid() {
    require(id.isNotBlank() && id.length <= WireLimitsV1.MAX_ID_LENGTH) { "Invalid entity id" }
    require(host.isNotBlank() && host.length <= 253) { "Invalid entity host" }
    PluginUrlPolicy.requireOrigin("https://$host")
}

internal fun RichTextV1.requireValid() {
    require(value.length <= WireLimitsV1.MAX_RICH_TEXT_LENGTH) { "Rich text is too large" }
    if (format == RichTextFormatV1.Html) validatedHtml()
}

internal fun MediaV1.requireValid() {
    if (type == MediaTypeV1.Unknown) return
    customHeaders.requireValidMediaHeaders()
    require(id.isNotBlank() && id.length <= WireLimitsV1.MAX_ID_LENGTH) { "Invalid media ID" }
    url.requireHttpsUrl(required = true)
    previewUrl.requireHttpsUrl()
    downloadUrl.requireHttpsUrl()
    originalFrameUrl.requireHttpsUrl()
    if (type == MediaTypeV1.Ugoira) {
        requireNotNull(ugoiraKey) { "Ugoira requires an entity key" }.requireValid()
        previewUrl.requireHttpsUrl(required = true)
    } else {
        require(ugoiraKey == null && originalFrameUrl == null) { "Only Ugoira accepts frame metadata" }
    }
    require(description == null || description.length <= 100_000) { "Media description is too long" }
    require(width == null || width in 1..100_000) { "Invalid media width" }
    require(height == null || height in 1..100_000) { "Invalid media height" }
    require(durationMillis == null || durationMillis in 0..604_800_000) { "Invalid media duration" }
}

private fun Map<String, String>.requireValidMediaHeaders() {
    require(size <= WireLimitsV1.MAX_MEDIA_HEADERS) { "Too many media headers" }
    require(keys.map(String::lowercase).distinct().size == size) { "Duplicate media header" }
    var bytes = 0
    forEach { (name, value) ->
        val lower = name.lowercase()
        require(
            MEDIA_HEADER_NAME.matches(name) && lower !in RESERVED_MEDIA_HEADERS && !lower.startsWith("proxy-") &&
                !lower.startsWith("sec-"),
        ) { "Media header is not allowed" }
        require(value.length <= WireLimitsV1.MAX_MEDIA_HEADER_VALUE_LENGTH && value.none(Char::isISOControl)) {
            "Invalid media header value"
        }
        bytes += name.encodeToByteArray().size + value.encodeToByteArray().size
    }
    require(bytes <= WireLimitsV1.MAX_MEDIA_HEADER_BYTES) { "Media headers are too large" }
}

private val MEDIA_HEADER_NAME = Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]{1,128}")
private val RESERVED_MEDIA_HEADERS =
    setOf(
        "host",
        "connection",
        "content-length",
        "keep-alive",
        "te",
        "trailer",
        "transfer-encoding",
        "upgrade",
        "accept-encoding",
        "range",
        "if-range",
        "if-none-match",
        "if-modified-since",
    )

internal fun List<ActionDescriptorV1>.requireValid() {
    require(size <= SemanticActionV1.entries.size) { "Too many actions" }
    require(map(ActionDescriptorV1::action).distinct().size == size) { "Duplicate action" }
    require(all { it.actionToken == null || it.actionToken.length <= WireLimitsV1.MAX_ACTION_TOKEN_LENGTH }) {
        "Action token is too large"
    }
    require(all { it.label == null || it.label.length <= 1_024 }) { "Action label is too long" }
    require(all { it.count == null || it.count >= 0 }) { "Invalid action count" }
}

internal fun String.requireTimestamp() {
    require(length <= 128) { "Timestamp is too long" }
    Instant.parse(this)
}

internal fun String?.requireHttpsUrl(required: Boolean = false) {
    if (isNullOrBlank()) {
        require(!required) { "Required HTTPS URL is missing" }
        return
    }
    require(length <= 8_192) { "URL is too long" }
    require(startsWith("https://", ignoreCase = true) && none(Char::isISOControl)) { "URL must be absolute HTTPS" }
    val authority = substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
    require(authority.isNotBlank() && authority.none(Char::isWhitespace)) { "URL must have a valid host" }
    val parsed = Url(this)
    require(parsed.protocol == URLProtocol.HTTPS && parsed.host.isNotBlank() && parsed.user == null && parsed.password == null) {
        "URL must use HTTPS without credentials"
    }
}

private fun String.isWireName(): Boolean = WIRE_NAME.matches(this)

private fun String.isMangaId(): Boolean = isNotBlank() && length <= WireLimitsV1.MAX_ID_LENGTH && none(Char::isISOControl)

private val WIRE_NAME = Regex("[A-Za-z][A-Za-z0-9_.-]{0,127}")
private val FILE_EXTENSION = Regex("[A-Za-z0-9]{1,24}")
private val MIME_TYPE = Regex("[A-Za-z0-9!#$&^_.+-]+/(?:[A-Za-z0-9!#$&^_.+-]+|\\*)")
private val COOKIE_NAME = Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]{1,128}")
private val CAPABILITY_ID = Regex("[a-z0-9.-]+/[a-z0-9.-]+")
private val METHOD_NAME = Regex("[A-Za-z][A-Za-z0-9_.-]{0,127}")
private const val MAX_COOKIE_VALUE_LENGTH = 16 * 1_024

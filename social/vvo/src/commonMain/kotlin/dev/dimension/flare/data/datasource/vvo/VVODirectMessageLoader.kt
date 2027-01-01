package dev.dimension.flare.data.datasource.vvo

import dev.dimension.flare.common.JSON
import dev.dimension.flare.common.UploadMedia
import dev.dimension.flare.data.datasource.microblog.loader.DirectMessageDelta
import dev.dimension.flare.data.datasource.microblog.loader.DirectMessageLoader
import dev.dimension.flare.data.datasource.microblog.paging.PagingRequest
import dev.dimension.flare.data.datasource.microblog.paging.PagingResult
import dev.dimension.flare.data.model.ProxyRef
import dev.dimension.flare.data.network.appendMedia
import dev.dimension.flare.data.network.vvo.VVOService
import dev.dimension.flare.data.network.vvo.model.DirectMessageAttachment
import dev.dimension.flare.data.network.vvo.model.DirectMessageData
import dev.dimension.flare.data.network.vvo.model.DirectMessageEntry
import dev.dimension.flare.data.network.vvo.model.DirectMessageRoomData
import dev.dimension.flare.data.network.vvo.model.User
import dev.dimension.flare.data.network.vvo.model.VVODateSerializer
import dev.dimension.flare.data.network.vvo.model.VVOResponse
import dev.dimension.flare.data.platform.VVO_PLATFORM_ID
import dev.dimension.flare.data.repository.LoginExpiredException
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.model.vvoHost
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.UiDMItem
import dev.dimension.flare.ui.model.UiDMRoom
import dev.dimension.flare.ui.model.UiHandle
import dev.dimension.flare.ui.model.UiIcon
import dev.dimension.flare.ui.model.UiMedia
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiState
import dev.dimension.flare.ui.model.asType
import dev.dimension.flare.ui.model.mapper.render
import dev.dimension.flare.ui.model.mapper.renderVVOText
import dev.dimension.flare.ui.model.toUiImage
import dev.dimension.flare.ui.render.toUi
import dev.dimension.flare.ui.render.toUiPlainText
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.TransitionHandler
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

internal class VVODirectMessageLoader(
    private val service: VVOService,
    private val accountKey: MicroBlogKey,
) : DirectMessageLoader {
    override val platformId: String = VVO_PLATFORM_ID
    override val persistRoomLastMessage: Boolean = false
    override val useLatestNonNullRemoteCursor: Boolean = true

    private val roomPrefix = "vvo-dm:${accountKey.id}:"
    private val groupRoomPrefix = "vvo-group:${accountKey.id}:"
    private val sendMutex = Mutex()

    override suspend fun loadRooms(
        pageSize: Int,
        request: PagingRequest,
    ): PagingResult<UiDMRoom> =
        messageRequest {
            val page =
                when (request) {
                    PagingRequest.Refresh -> 1
                    is PagingRequest.Append -> request.nextKey.toInt()
                    is PagingRequest.Prepend -> return@messageRequest PagingResult()
                }
            val body = service.directMessageApi().getDirectMessageRooms(page).requireData()
            val rows = (body as? JsonArray) ?: ((body as? JsonObject)?.get("data") as? JsonArray)
            val rooms =
                JSON
                    .decodeFromJsonElement<List<DirectMessageRoomData>>(checkNotNull(rows))
                    .mapNotNull { it.toRoom() }
                    .distinctBy { it.key }
            check(rows.isEmpty() || rooms.isNotEmpty())
            PagingResult(data = rooms, nextKey = (page + 1).toString().takeIf { rows.isNotEmpty() })
        }

    override suspend fun loadMessages(
        roomKey: MicroBlogKey,
        pageSize: Int,
        request: PagingRequest,
    ): PagingResult<UiDMItem> =
        messageRequest {
            val target = roomKey.roomTarget()
            val maxId =
                when (request) {
                    PagingRequest.Refresh -> null
                    is PagingRequest.Append -> request.nextKey
                    is PagingRequest.Prepend -> return@messageRequest PagingResult()
                }
            val boundary = maxId?.toULong()
            val count = pageSize.coerceIn(2, CHAT_PAGE_SIZE)
            val chat = history(target, count, maxId = maxId)
            val entries = chat.entries(isGroup = target.isGroup)
            val messages = chat.items(roomKey, target).filter { boundary == null || it.remoteCursor!!.toULong() < boundary }
            val oldest = entries.oldestId()
            check(boundary == null || oldest == null || oldest <= boundary)
            PagingResult(
                data = messages,
                nextKey = oldest?.toString()?.takeIf { entries.size >= count && (boundary == null || oldest < boundary) },
            )
        }

    override suspend fun fetchNewMessages(
        roomKey: MicroBlogKey,
        cursor: String?,
    ): DirectMessageDelta =
        messageRequest {
            val target = roomKey.roomTarget()
            val boundary = cursor?.toULong()
            val updates = linkedMapOf<MicroBlogKey, UiDMItem>()
            var maxId: ULong? = null
            repeat(5) {
                val chat = history(target, CHAT_PAGE_SIZE, maxId = maxId?.toString(), sinceId = cursor)
                val entries = chat.entries(isGroup = target.isGroup)
                for (item in chat.items(roomKey, target)) {
                    if (boundary == null || item.remoteCursor!!.toULong() > boundary) {
                        updates[item.key] = item
                    }
                }
                val oldest = entries.oldestId()
                if (boundary == null || entries.size < CHAT_PAGE_SIZE || oldest == null || oldest <= boundary) {
                    return@messageRequest DirectMessageDelta(messages = updates.values.toList())
                }
                check(maxId == null || oldest < maxId)
                maxId = oldest
            }
            // shortcut: Keep the previous cursor if the gap exceeds five pages; refresh the conversation to reload history.
            error("Weibo direct message sync did not finish")
        }

    override suspend fun sendMessage(
        roomKey: MicroBlogKey,
        message: String,
    ): UiDMItem =
        sendMutex.withLock {
            submitMessage(roomKey, message)
        }

    override suspend fun sendImage(
        roomKey: MicroBlogKey,
        image: UploadMedia,
    ): UiDMItem = sendMutex.withLock { submitMessage(roomKey, "分享图片", image) }

    private suspend fun submitMessage(
        roomKey: MicroBlogKey,
        message: String,
        image: UploadMedia? = null,
    ): UiDMItem {
        val (target, before, fileId, response) =
            messageRequest {
                val target = roomKey.roomTarget()
                require(message.isNotBlank())
                val st = sessionToken()
                val fileId = image?.let { uploadImage(target, it, st) }
                val baseline = history(target, count = 1).entries(isGroup = target.isGroup)
                val before = baseline.mapNotNull { it.messageId?.toULong() }.maxOrNull()
                val response =
                    try {
                        when (target) {
                            is RoomTarget.Direct -> {
                                service.directMessageApi().postDirectMessage(
                                    uid = target.id,
                                    content = message,
                                    st = st,
                                    fileId = fileId,
                                    mediaType = if (fileId == null) null else 1,
                                )
                            }

                            is RoomTarget.Group -> {
                                service.directMessageApi().postGroupMessage(
                                    gid = target.id,
                                    content = message,
                                    st = st,
                                    referer = target.chatReferer,
                                    fileId = fileId,
                                    mediaType = if (fileId == null) null else 1,
                                )
                            }
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: ClientRequestException) {
                        if (error.response.status != HttpStatusCode.RequestTimeout) throw error
                        null
                    } catch (_: Exception) {
                        null
                    }
                response?.takeIf { it.ok != null || it.httpCode == 401L }?.requireSuccess()
                MessageSubmission(target, before, fileId, response)
            }
        // The POST may already have delivered the message when confirmation needs to reauthenticate.
        val confirmed =
            messageRequest {
                val sent =
                    response
                        ?.data
                        ?.decodeMessageDataOrSingleEntry()
                        ?.confirmedMessage(roomKey, target, message, before, fileId)
                sent ?: checkNotNull(
                    history(target, CHAT_PAGE_SIZE, sinceId = before?.toString())
                        .confirmedMessage(roomKey, target, message, before, fileId),
                ) { "Weibo did not confirm the sent message" }
            }
        val timestamped =
            if (confirmed.timestamp.value == Instant.DISTANT_PAST) {
                confirmed.copy(timestamp = Clock.System.now().toUi())
            } else {
                confirmed
            }
        // An outbound receipt can be newer than an incoming message that has not been fetched yet.
        return timestamped.copy(remoteCursor = null)
    }

    private sealed interface RoomTarget {
        val id: String
        val isGroup: Boolean
        val chatReferer: String
        val uploadTargetField: String

        fun matchesRecipient(recipient: String?): Boolean

        data class Direct(
            override val id: String,
        ) : RoomTarget {
            override val isGroup: Boolean = false
            override val chatReferer: String = "https://$vvoHost/message/chat?uid=$id&name=msgbox"
            override val uploadTargetField: String = "tuid"

            override fun matchesRecipient(recipient: String?): Boolean = recipient == null || recipient == id
        }

        data class Group(
            override val id: String,
        ) : RoomTarget {
            override val isGroup: Boolean = true
            override val chatReferer: String = "https://$vvoHost/message/chat?gid=$id&name=msgbox"
            override val uploadTargetField: String = "tochatid"

            override fun matchesRecipient(recipient: String?): Boolean = recipient == null || recipient == id || recipient == "0"
        }
    }

    private data class MessageSubmission(
        val target: RoomTarget,
        val before: ULong?,
        val fileId: String?,
        val response: VVOResponse<JsonElement>?,
    )

    private suspend fun uploadImage(
        target: RoomTarget,
        image: UploadMedia,
        st: String,
    ): String =
        coroutineScope {
            image.validate("Weibo")
            require(image.mimeType.startsWith("image/"))
            val body =
                MultiPartFormDataContent(
                    formData {
                        append(target.uploadTargetField, target.id)
                        append("st", st)
                        appendMedia("file", image, this@coroutineScope)
                    },
                )
            val uploadResponse =
                when (target) {
                    is RoomTarget.Direct -> {
                        service.directMessageApi().uploadDirectMessageImage(
                            body = body,
                            referer = target.chatReferer,
                            xsrfToken = st,
                        )
                    }

                    is RoomTarget.Group -> {
                        service.directMessageApi().uploadGroupMessageImage(
                            body = body,
                            referer = target.chatReferer,
                            xsrfToken = st,
                        )
                    }
                }
            val data = uploadResponse.requireData() as? JsonObject
            val fileId = data?.get("fids").firstValidFileId() ?: data?.get("fid").firstValidFileId()
            checkNotNull(fileId)
        }

    override suspend fun loadBadgeCount(): Int =
        messageRequest {
            val result = service.remindUnread(time = Clock.System.now().epochSeconds, st = sessionToken())
            result
                .requireData()
                .dm
                ?.coerceIn(0, Int.MAX_VALUE.toLong())
                ?.toInt() ?: 0
        }

    override suspend fun fetchRoomInfo(roomKey: MicroBlogKey): UiDMRoom? = null

    override fun createRoom(userKey: MicroBlogKey): Flow<UiState<UiDMRoom>> = flowOf(UiState.Error(UnsupportedOperationException()))

    override suspend fun canSend(userKey: MicroBlogKey): Boolean = false

    override suspend fun deleteMessage(
        roomKey: MicroBlogKey,
        messageKey: MicroBlogKey,
    ): Unit = throw UnsupportedOperationException()

    override suspend fun leaveRoom(roomKey: MicroBlogKey): Unit = throw UnsupportedOperationException()

    private suspend fun sessionToken(): String {
        val config = service.config().data
        if (config?.login != true || (config.uid != null && config.uid != accountKey.id)) throw loginExpired()
        return checkNotNull(config.st?.takeIf(String::isNotBlank))
    }

    private suspend fun history(
        target: RoomTarget,
        count: Int,
        maxId: String? = null,
        sinceId: String? = null,
    ): DirectMessageData {
        val response =
            when (target) {
                is RoomTarget.Direct -> {
                    service.directMessageApi().getDirectMessages(
                        uid = target.id,
                        count = count,
                        maxId = maxId,
                        sinceId = sinceId,
                    )
                }

                is RoomTarget.Group -> {
                    service.directMessageApi().getGroupMessages(
                        gid = target.id,
                        count = count,
                        maxId = maxId,
                        sinceId = sinceId,
                        isContinuous = 1.takeIf { sinceId != null && maxId == null },
                    )
                }
            }
        return JSON.decodeFromJsonElement(response.requireData())
    }

    private fun DirectMessageRoomData.toRoom(): UiDMRoom? {
        val schemeGid =
            scheme?.let {
                ROOM_GID
                    .find(it)
                    ?.groupValues
                    ?.get(1)
                    ?.takeIf { id -> (id.toULongOrNull() ?: 0u) > 0u }
            }
        val schemeUid =
            scheme?.let {
                ROOM_UID
                    .find(it)
                    ?.groupValues
                    ?.get(1)
                    ?.toLongOrNull()
                    ?.takeIf { id -> id > 0 }
            }
        val isGroupByUserType = schemeUid == null && user?.type?.longOrNull == 2L
        val gid = schemeGid ?: user?.id?.takeIf { isGroupByUserType && it > 0 }?.toString()
        if (gid != null) {
            val key = MicroBlogKey(groupRoomPrefix + gid, accountKey.host)
            val groupName =
                user?.screenName?.takeIf { it.isNotBlank() }
                    ?: user?.name?.takeIf { it.isNotBlank() }
                    ?: gid
            val groupAvatar =
                (user?.avatarHD.toUiImage() ?: user?.profileImageURL.toUiImage() ?: user?.avatarLarge.toUiImage())
                    ?.copy(proxy = ProxyRef.forAccount(accountKey))
            val previewProfile =
                syntheticGroupProfile(
                    key = MicroBlogKey("vvo-group-preview:${accountKey.id}:$gid", accountKey.host),
                    name = groupName,
                    avatar = groupAvatar,
                )
            return UiDMRoom(
                key = key,
                users = persistentListOf(),
                lastMessage =
                    UiDMItem(
                        key = key.copy(id = "${key.id}:preview"),
                        user = previewProfile,
                        content = UiDMItem.Message.Text(renderVVOText(text.orEmpty(), accountKey)),
                        timestamp = createdAt.toMessageTime().toUi(),
                        isFromMe = false,
                        sendState = null,
                        showSender = false,
                    ),
                unreadCount = unread?.coerceAtLeast(0) ?: 0,
                title = groupName.toUiPlainText(persistentListOf("zh-CN")),
                avatar = groupAvatar,
                isGroup = true,
            )
        }
        val uid = user?.id?.takeIf { it > 0 } ?: schemeUid ?: return null
        val profile = (user ?: User()).copy(id = uid, screenName = user?.screenName ?: uid.toString()).render(accountKey)
        val key = MicroBlogKey(roomPrefix + uid, accountKey.host)
        return UiDMRoom(
            key = key,
            users = persistentListOf(profile),
            lastMessage =
                UiDMItem(
                    key = key.copy(id = "${key.id}:preview"),
                    user = profile,
                    content = UiDMItem.Message.Text(renderVVOText(text.orEmpty(), accountKey)),
                    timestamp = createdAt.toMessageTime().toUi(),
                    isFromMe = false,
                    sendState = null,
                    showSender = false,
                ),
            unreadCount = unread?.coerceAtLeast(0) ?: 0,
        )
    }

    private fun DirectMessageData.items(
        roomKey: MicroBlogKey,
        target: RoomTarget,
    ): List<UiDMItem> {
        val isGroup = target.isGroup
        val ordered =
            entries(isGroup).let { list ->
                if (isGroup && list.size >= 2) {
                    val firstId = list.first().messageId?.toULongOrNull()
                    val lastId = list.last().messageId?.toULongOrNull()
                    if (firstId != null && lastId != null && firstId < lastId) list.asReversed() else list
                } else {
                    list
                }
            }
        return ordered
            .mapNotNull { item(roomKey, it, isGroup) }
            .distinctBy { it.key }
    }

    private fun DirectMessageData.item(
        roomKey: MicroBlogKey,
        entry: DirectMessageEntry,
        isGroup: Boolean,
    ): UiDMItem? {
        val id = entry.messageId ?: return null
        val isNotice = entry.isSystemNotice
        if (isGroup && isNotice) {
            val noticeText = entry.resolvedText.takeIf { it.isNotBlank() } ?: return null
            return UiDMItem(
                key = roomKey.copy(id = "${roomKey.id}:$id"),
                user =
                    syntheticGroupProfile(
                        key = MicroBlogKey("vvo-group-system", accountKey.host),
                        name = "",
                        avatar = null,
                    ),
                content = UiDMItem.Message.Text(renderVVOText(noticeText, accountKey)),
                timestamp = entry.createdAt.toMessageTime().toUi(),
                isFromMe = false,
                sendState = null,
                showSender = false,
                remoteCursor = id,
            )
        }
        val sender = entry.resolvedSenderId ?: return null
        val user = users?.get(sender.toString()) ?: entry.resolvedFromUser ?: User()
        val displayName =
            user.screenName?.takeIf { it.isNotBlank() }
                ?: user.name?.takeIf { it.isNotBlank() }
                ?: entry.senderName?.takeIf { it.isNotBlank() }
                ?: sender.toString()
        val isFromMe = sender.toString() == accountKey.id
        return UiDMItem(
            key = roomKey.copy(id = "${roomKey.id}:$id"),
            user = user.copy(id = sender, screenName = displayName).render(accountKey),
            content =
                entry
                    .toImageMedia()
                    ?.let { UiDMItem.Message.Media(it) }
                    ?: UiDMItem.Message.Text(renderVVOText(entry.resolvedText, accountKey)),
            timestamp = entry.createdAt.toMessageTime().toUi(),
            isFromMe = isFromMe,
            sendState = null,
            showSender = isGroup && !isFromMe,
            remoteCursor = id,
        )
    }

    private fun DirectMessageData.confirmedMessage(
        roomKey: MicroBlogKey,
        target: RoomTarget,
        text: String,
        before: ULong?,
        fileId: String?,
    ): UiDMItem? =
        msgs
            .orEmpty()
            .filter { entry ->
                val id = entry.messageId?.toULong()
                // The endpoint is scoped to the target even when the mobile response omits recipient_id.
                val recipient = entry.recipientId?.contentOrNull
                id != null &&
                    !entry.isSystemNotice &&
                    (before == null || id > before) &&
                    entry.resolvedSenderId?.toString() == accountKey.id &&
                    target.matchesRecipient(recipient) &&
                    (fileId == null || entry.resolvedFileId == fileId)
            }.distinctBy { it.messageId }
            .mapNotNull { item(roomKey, it, target.isGroup) }
            .singleOrNull {
                if (fileId == null) {
                    (it.content as? UiDMItem.Message.Text)?.text?.raw == text
                } else {
                    it.content is UiDMItem.Message.Media
                }
            }

    private fun syntheticGroupProfile(
        key: MicroBlogKey,
        name: String,
        avatar: UiMedia.Image?,
    ): UiProfile =
        UiProfile(
            key = key,
            handle = UiHandle(raw = name, host = accountKey.host),
            avatar = avatar,
            nameInternal = name.toUiPlainText(persistentListOf("zh-CN")),
            platformId = VVO_PLATFORM_ID,
            platformIcon = UiIcon.Weibo.asType(),
            clickEvent = ClickEvent.Noop,
            banner = null,
            description = null,
            matrices =
                UiProfile.Matrices(
                    fansCount = 0,
                    followsCount = 0,
                    statusesCount = 0,
                    platformFansCount = null,
                ),
            mark = persistentListOf(),
            bottomContent = null,
        )

    private fun MicroBlogKey.roomTarget(): RoomTarget {
        require(host == accountKey.host)
        return when {
            id.startsWith(roomPrefix) -> {
                RoomTarget.Direct(id.removePrefix(roomPrefix).also { require((it.toLongOrNull() ?: 0) > 0) })
            }

            id.startsWith(groupRoomPrefix) -> {
                RoomTarget.Group(id.removePrefix(groupRoomPrefix).also { require((it.toULongOrNull() ?: 0u) > 0u) })
            }

            else -> {
                throw IllegalArgumentException("Unsupported Weibo direct message room key")
            }
        }
    }

    private fun loginExpired() = LoginExpiredException(accountKey = accountKey, platformId = platformId)

    private fun VVOResponse<*>.requireSuccess() {
        if (ok == -100L || httpCode == 401L) throw loginExpired()
        check(ok == 1L)
    }

    private fun <T : Any> VVOResponse<T>.requireData(): T {
        requireSuccess()
        return checkNotNull(data)
    }

    // Response exceptions and decoding failures may include private message bodies.
    private suspend inline fun <T> messageRequest(request: () -> T): T {
        val attemptedCredential = service.activeCredential()
        return try {
            request()
        } catch (error: CancellationException) {
            throw error
        } catch (error: LoginExpiredException) {
            if (service.recoverSession(accountKey, attemptedCredential)) {
                return retryRecoveredMessageRequest(request)
            }
            throw error
        } catch (error: ClientRequestException) {
            if (error.response.status == HttpStatusCode.Unauthorized) {
                if (service.recoverSession(accountKey, attemptedCredential)) {
                    return retryRecoveredMessageRequest(request)
                }
                throw loginExpired()
            }
            error("Weibo direct message request failed (${error.response.status.value})")
        } catch (_: Exception) {
            error("Weibo direct message request failed")
        }
    }

    private inline fun <T> retryRecoveredMessageRequest(request: () -> T): T =
        try {
            request()
        } catch (error: CancellationException) {
            throw error
        } catch (error: LoginExpiredException) {
            throw error
        } catch (error: ClientRequestException) {
            if (error.response.status == HttpStatusCode.Unauthorized) throw loginExpired()
            error("Weibo direct message request failed (${error.response.status.value})")
        } catch (_: Exception) {
            error("Weibo direct message request failed")
        }
}

private const val CHAT_PAGE_SIZE = 20
private val ROOM_UID = Regex("[?&]uid=(\\d+)(?:&|$)")
private val ROOM_GID = Regex("[?&]gid=(\\d+)(?:&|$)")
private val AGE = Regex("(\\d{1,6})\\s*(秒|分钟|小时|天)前")
private val SHORT_MESSAGE_DATE = Regex("\\d{2}-\\d{2}")
private val MESSAGE_TIME_ZONE = TimeZoneContext.System.get("Asia/Shanghai")
private val IMAGE_DOMAINS = listOf("sinaimg.cn", "weibo.cn", "weibo.com")

private fun JsonElement.decodeMessageDataOrSingleEntry(): DirectMessageData? {
    val decoded = runCatching { JSON.decodeFromJsonElement<DirectMessageData>(this) }.getOrNull()
    if (decoded?.msgs != null) return decoded
    val entry = runCatching { JSON.decodeFromJsonElement<DirectMessageEntry>(this) }.getOrNull()
    return entry?.takeIf { it.messageId != null }?.let { DirectMessageData(msgs = listOf(it)) }
}

private val DirectMessageEntry.messageId: String?
    get() = (idstr ?: id?.contentOrNull)?.takeIf { (it.toULongOrNull() ?: 0u) > 0u }

private val DirectMessageEntry.resolvedFromUser: User?
    get() = (fromUser as? JsonObject)?.let { runCatching { JSON.decodeFromJsonElement<User>(it) }.getOrNull() }

private val DirectMessageEntry.resolvedSenderId: Long?
    get() =
        senderId?.contentOrNull?.toLongOrNull()?.takeIf { it > 0 }
            ?: fromUid?.contentOrNull?.toLongOrNull()?.takeIf { it > 0 }
            ?: resolvedFromUser?.id?.takeIf { it > 0 }

private val DirectMessageEntry.isSystemNotice: Boolean
    get() = dmType?.intOrNull == 9

private fun JsonElement?.firstValidFileId(): String? =
    when (this) {
        is JsonPrimitive -> {
            contentOrNull
                ?.split(',')
                ?.asSequence()
                ?.map { it.trim() }
                ?.firstOrNull { (it.toULongOrNull() ?: 0u) > 0u }
        }

        is JsonArray -> {
            firstNotNullOfOrNull { it.firstValidFileId() }
        }

        else -> {
            null
        }
    }

private val DirectMessageEntry.firstFid: String?
    get() = fids.firstValidFileId()

private val DirectMessageEntry.resolvedFileId: String?
    get() = imageAttachment()?.fileId ?: firstFid

private val DirectMessageEntry.resolvedText: String
    get() = text ?: content.orEmpty()

private fun DirectMessageEntry.toImageMedia(): UiMedia.Image? {
    if (mediaType != null && mediaType.intOrNull != 1) return null
    val allowIdFallback = mediaType?.intOrNull == 1 || resolvedText == "分享图片"
    return imageAttachment()?.toImage(allowIdFallback = allowIdFallback)
        ?: firstFid?.takeIf { allowIdFallback }?.let { fid ->
            DirectMessageAttachment(fidstr = JsonPrimitive(fid)).toImage(allowIdFallback = true)
        }
}

private fun DirectMessageData.entries(isGroup: Boolean = false): List<DirectMessageEntry> =
    checkNotNull(msgs).also { entries ->
        check(
            entries.isEmpty() ||
                entries.any { entry ->
                    entry.messageId != null &&
                        (entry.resolvedSenderId != null || (isGroup && entry.isSystemNotice))
                },
        )
    }

private fun List<DirectMessageEntry>.oldestId(): ULong? = mapNotNull { it.messageId?.toULong() }.minOrNull()

private fun DirectMessageEntry.imageAttachment(): DirectMessageAttachment? {
    if (mediaType != null && mediaType.intOrNull != 1) return null
    val data =
        (attachment as? JsonObject)
            ?: (attachment as? JsonArray)?.firstOrNull { it is JsonObject } as? JsonObject
            ?: return null
    return runCatching { JSON.decodeFromJsonElement<DirectMessageAttachment>(data) }.getOrNull()
}

private val DirectMessageAttachment.fileId: String?
    get() = (fidstr?.contentOrNull ?: fid?.contentOrNull)?.takeIf { (it.toULongOrNull() ?: 0u) > 0u }

private fun DirectMessageAttachment.toImage(allowIdFallback: Boolean): UiMedia.Image? {
    val preview = thumbnail?.url?.weiboImageUrl()
    val original = originalImage?.url?.weiboImageUrl()
    val fid = fileId?.takeIf { allowIdFallback }
    val url =
        original ?: preview ?: fid?.let {
            "https://attachment.api.weibo.com/2/mss/msget?fid=$it&imageType=origin&source=2390714039"
        } ?: return null
    val size = if (original == null) thumbnail else originalImage
    return UiMedia.Image(
        url = url,
        previewUrl = preview ?: url,
        description = null,
        width = size?.width?.takeIf { it.isFinite() && it > 0 } ?: 0f,
        height = size?.height?.takeIf { it.isFinite() && it > 0 } ?: 0f,
        sensitive = false,
        customHeaders = persistentMapOf(HttpHeaders.Referrer to "https://$vvoHost/"),
    )
}

private fun String.weiboImageUrl(): String? {
    val normalized =
        when {
            startsWith("//") -> "https:$this"
            startsWith("http://") -> "https://${removePrefix("http://")}"
            startsWith("https://") -> this
            else -> return null
        }
    val url = runCatching { Url(normalized) }.getOrNull() ?: return null
    val host = url.host
    return url
        .takeIf {
            it.protocol == URLProtocol.HTTPS && it.port == 443 && it.user == null && it.password == null &&
                IMAGE_DOMAINS.any { domain -> host == domain || host.endsWith(".$domain") }
        }?.toString()
}

private fun JsonPrimitive?.toMessageTime(): Instant {
    val value = this?.contentOrNull?.trim() ?: return Instant.DISTANT_PAST
    value.toLongOrNull()?.takeIf { it > 0 }?.let {
        return if (it < 100_000_000_000L) Instant.fromEpochSeconds(it) else Instant.fromEpochMilliseconds(it)
    }
    val absolute = JSON.decodeFromJsonElement(VVODateSerializer, JsonPrimitive(value))
    if (absolute != Instant.DISTANT_PAST) return absolute
    if (value == "刚刚") return Clock.System.now()
    AGE.matchEntire(value)?.destructured?.let { (number, unit) ->
        val elapsed = number.toInt()
        return Clock.System.now() -
            when (unit) {
                "秒" -> elapsed.seconds
                "分钟" -> elapsed.minutes
                "小时" -> elapsed.hours
                else -> elapsed.days
            }
    }
    return runCatching {
        LocalDateTime
            .parse(value.replace(' ', 'T'))
            .toInstant(MESSAGE_TIME_ZONE, TransitionHandler.USE_OFFSET_BEFORE)
    }.getOrNull()
        ?: runCatching { value.toMessageDate()?.atStartOfDayIn(MESSAGE_TIME_ZONE) }.getOrNull()
        ?: Instant.DISTANT_PAST
}

private fun String.toMessageDate(): LocalDate? {
    runCatching { LocalDate.parse(this) }.getOrNull()?.let { return it }
    if (!SHORT_MESSAGE_DATE.matches(this)) return null

    val today =
        Clock.System
            .now()
            .toLocalDateTime(MESSAGE_TIME_ZONE)
            .date
    val thisYear = runCatching { LocalDate.parse("${today.year}-$this") }.getOrNull()
    return thisYear?.takeIf { it <= today }
        ?: runCatching { LocalDate.parse("${today.year - 1}-$this") }.getOrNull()
}

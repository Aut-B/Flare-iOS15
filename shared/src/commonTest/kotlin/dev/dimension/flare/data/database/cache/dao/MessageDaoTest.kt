package dev.dimension.flare.data.database.cache.dao

import androidx.room3.Room
import dev.dimension.flare.RobolectricTest
import dev.dimension.flare.common.TestFormatter
import dev.dimension.flare.data.database.cache.CacheDatabase
import dev.dimension.flare.data.database.cache.model.DbDirectMessageTimeline
import dev.dimension.flare.data.database.cache.model.DbMessageItem
import dev.dimension.flare.data.database.createDatabaseDriver
import dev.dimension.flare.di.startKoin
import dev.dimension.flare.di.testSingle
import dev.dimension.flare.memoryDatabaseBuilder
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.humanizer.PlatformFormatter
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.UiDMItem
import dev.dimension.flare.ui.model.UiDMRoom
import dev.dimension.flare.ui.model.UiHandle
import dev.dimension.flare.ui.model.UiMedia
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.render.toUi
import dev.dimension.flare.ui.render.toUiPlainText
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Instant

class MessageDaoTest : RobolectricTest() {
    private lateinit var db: CacheDatabase

    @BeforeTest
    fun setup() {
        db =
            Room
                .memoryDatabaseBuilder<CacheDatabase>()
                .setDriver(createDatabaseDriver())
                .setQueryCoroutineContext(Dispatchers.Unconfined)
                .build()
        startKoin {
            modules(
                module {
                    testSingle<PlatformFormatter> { TestFormatter() }
                },
            )
        }
    }

    @AfterTest
    fun tearDown() {
        db.close()
        stopKoin()
    }

    @Test
    fun directMessageTimeline_roundTripsUiModelContent() =
        runTest {
            val accountKey = MicroBlogKey("did:me", "bsky.social")
            val userKey = MicroBlogKey("did:other", "bsky.social")
            val roomKey = MicroBlogKey("room-1", "bsky.social")
            val messageKey = MicroBlogKey("message-1", "bsky.social")
            val user = user(userKey)
            val message =
                UiDMItem(
                    key = messageKey,
                    user = user,
                    content = UiDMItem.Message.Text("hello dm".toUiPlainText()),
                    timestamp = Instant.fromEpochMilliseconds(123).toUi(),
                    isFromMe = false,
                    sendState = null,
                    showSender = false,
                )
            val room =
                UiDMRoom(
                    key = roomKey,
                    users = listOf(user).toImmutableList(),
                    lastMessage = message,
                    unreadCount = 2,
                )

            db.messageDao().insertMessages(
                listOf(
                    DbMessageItem(
                        messageKey = messageKey,
                        roomKey = roomKey,
                        userKey = userKey,
                        timestamp = 123,
                        content = message,
                        showSender = false,
                        remoteCursor = "cursor-1",
                    ),
                ),
            )
            db.messageDao().insertTimeline(
                listOf(
                    DbDirectMessageTimeline(
                        accountType = AccountType.Specific(accountKey),
                        roomKey = roomKey,
                        sortId = 123,
                        unreadCount = 2,
                        content = room,
                    ),
                ),
            )

            val savedRoom =
                assertNotNull(
                    db
                        .messageDao()
                        .getRoomInfo(roomKey, AccountType.Specific(accountKey))
                        .first(),
                )
            val savedLastMessage = assertNotNull(savedRoom.content.lastMessage)
            val savedText = assertIs<UiDMItem.Message.Text>(savedLastMessage.content)
            assertEquals("hello dm", savedText.text.raw)
            assertEquals("cursor-1", db.messageDao().getLatestMessage(roomKey)?.remoteCursor)
        }

    @Test
    fun groupRoomMetadata_roundTripsThroughProtobufCache() =
        runTest {
            val accountKey = MicroBlogKey("42", "m.weibo.cn")
            val roomKey = MicroBlogKey("vvo-group:42:5001", "m.weibo.cn")
            val avatar =
                UiMedia.Image(
                    url = "https://example.com/group.jpg",
                    previewUrl = "https://example.com/group.jpg",
                    description = null,
                    width = 0f,
                    height = 0f,
                    sensitive = false,
                )
            val room =
                UiDMRoom(
                    key = roomKey,
                    users = persistentListOf(),
                    lastMessage = null,
                    unreadCount = 3,
                    title = "测试群聊".toUiPlainText(),
                    avatar = avatar,
                    isGroup = true,
                )

            db.messageDao().insertTimeline(
                listOf(
                    DbDirectMessageTimeline(
                        accountType = AccountType.Specific(accountKey),
                        roomKey = roomKey,
                        sortId = 456,
                        unreadCount = 3,
                        content = room,
                    ),
                ),
            )

            val savedRoom =
                assertNotNull(
                    db
                        .messageDao()
                        .getRoomInfo(roomKey, AccountType.Specific(accountKey))
                        .first(),
                )
            assertEquals(true, savedRoom.content.isGroup)
            assertEquals("测试群聊", savedRoom.content.title?.raw)
            assertEquals("https://example.com/group.jpg", savedRoom.content.avatar?.url)
            assertEquals(emptyList(), savedRoom.content.users)
        }

    @Test
    fun directMessageCursor_canSkipARecentSendReceipt() =
        runTest {
            val host = "example.test"
            val roomKey = MicroBlogKey("room-1", host)
            val received =
                UiDMItem(
                    key = MicroBlogKey("100", host),
                    user = user(MicroBlogKey("peer", host)),
                    content = UiDMItem.Message.Text("received".toUiPlainText()),
                    timestamp = Instant.fromEpochMilliseconds(100).toUi(),
                    isFromMe = false,
                    sendState = null,
                    showSender = false,
                    remoteCursor = "100",
                )
            val sent =
                received.copy(
                    key = MicroBlogKey("102", host),
                    user = user(MicroBlogKey("me", host)),
                    timestamp = Instant.fromEpochMilliseconds(102).toUi(),
                    isFromMe = true,
                    remoteCursor = null,
                )
            val dao = db.messageDao()
            dao.insertMessages(
                listOf(received, sent).map { item ->
                    DbMessageItem(
                        messageKey = item.key,
                        roomKey = roomKey,
                        userKey = item.user.key,
                        timestamp = item.timestamp.value.toEpochMilliseconds(),
                        content = item,
                        showSender = false,
                        remoteCursor = item.remoteCursor,
                    )
                },
            )

            assertEquals(sent.key, dao.getLatestMessage(roomKey)?.messageKey)
            assertNull(dao.getLatestRemoteCursor(roomKey, requireNonNull = false))
            assertEquals("100", dao.getLatestRemoteCursor(roomKey, requireNonNull = true))
        }

    @Test
    fun localDirectMessage_updatesSendStateInsideUiModel() =
        runTest {
            val accountKey = MicroBlogKey("did:me", "bsky.social")
            val roomKey = MicroBlogKey("room-1", "bsky.social")
            val messageKey = MicroBlogKey("local-message", "bsky.social")
            val sending =
                UiDMItem(
                    key = messageKey,
                    user = user(accountKey),
                    content = UiDMItem.Message.Text("pending".toUiPlainText()),
                    timestamp = Instant.fromEpochMilliseconds(456).toUi(),
                    isFromMe = true,
                    sendState = UiDMItem.SendState.Sending,
                    showSender = false,
                )

            db.messageDao().insertMessages(
                listOf(
                    DbMessageItem(
                        messageKey = messageKey,
                        roomKey = roomKey,
                        userKey = accountKey,
                        timestamp = 456,
                        content = sending,
                        showSender = false,
                        isLocal = true,
                    ),
                ),
            )
            db.messageDao().insertMessages(
                listOf(
                    assertNotNull(db.messageDao().getMessage(messageKey)).copy(
                        content = sending.copy(sendState = UiDMItem.SendState.Failed),
                    ),
                ),
            )

            assertEquals(
                UiDMItem.SendState.Failed,
                db
                    .messageDao()
                    .getMessage(messageKey)
                    ?.content
                    ?.sendState,
            )
        }

    private fun user(key: MicroBlogKey): UiProfile =
        UiProfile(
            key = key,
            handle = UiHandle(raw = key.id, host = key.host),
            avatar = "",
            nameInternal = key.id.toUiPlainText(),
            platformId = "Bluesky",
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
}

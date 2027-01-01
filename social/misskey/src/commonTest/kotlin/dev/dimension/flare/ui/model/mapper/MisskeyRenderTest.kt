package dev.dimension.flare.ui.model.mapper

import dev.dimension.flare.common.TestFormatter
import dev.dimension.flare.data.datasource.microblog.ActionMenu
import dev.dimension.flare.data.datasource.microblog.PostActionFamily
import dev.dimension.flare.data.datasource.microblog.PostEvent
import dev.dimension.flare.data.network.misskey.api.model.DriveFile
import dev.dimension.flare.data.network.misskey.api.model.DriveFileProperties
import dev.dimension.flare.data.network.misskey.api.model.Note
import dev.dimension.flare.data.network.misskey.api.model.Notification
import dev.dimension.flare.data.network.misskey.api.model.Poll
import dev.dimension.flare.data.network.misskey.api.model.User
import dev.dimension.flare.data.network.misskey.api.model.UserLite
import dev.dimension.flare.data.network.misskey.api.model.Visibility
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.model.ReferenceType
import dev.dimension.flare.ui.humanizer.PlatformFormatter
import dev.dimension.flare.ui.model.UiMedia
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.postEventOrNull
import org.koin.core.annotation.Module
import org.koin.core.annotation.Single
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.plugin.module.dsl.modules
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours

class MisskeyRenderTest {
    private val accountKey = MicroBlogKey(id = "me", host = "misskey.io")

    @BeforeTest
    fun setup() {
        startKoin {
            modules(MisskeyRenderTestModule::class)
        }
    }

    @AfterTest
    fun tearDown() {
        stopKoin()
    }

    @Test
    fun mediaIsRecognized() {
        val note =
            createNote(
                id = "note-media",
                user = createUser("user-media"),
                text = "has media",
                files =
                    listOf(
                        createFile(
                            id = "file-image",
                            type = "image/png",
                            url = "https://cdn.misskey.io/image.png",
                            thumbnailUrl = "https://cdn.misskey.io/image-thumb.png",
                            width = 800.0,
                            height = 600.0,
                            isSensitive = true,
                        ),
                        createFile(
                            id = "file-video",
                            type = "video/mp4",
                            url = "https://cdn.misskey.io/video.mp4",
                            thumbnailUrl = "https://cdn.misskey.io/video-thumb.jpg",
                            width = 1920.0,
                            height = 1080.0,
                        ),
                    ),
            )

        val rendered = rootPostOf(note.render(accountKey))
        assertEquals(2, rendered.images.size)

        val image = assertIs<UiMedia.Image>(rendered.images[0])
        assertEquals("https://cdn.misskey.io/image.png", image.url)
        assertEquals("https://cdn.misskey.io/image-thumb.png", image.previewUrl)
        assertEquals(800f, image.width)
        assertEquals(600f, image.height)
        assertTrue(image.sensitive)

        val video = assertIs<UiMedia.Video>(rendered.images[1])
        assertEquals("https://cdn.misskey.io/video.mp4", video.url)
        assertEquals("https://cdn.misskey.io/video-thumb.jpg", video.thumbnailUrl)
        assertEquals(1920f, video.width)
        assertEquals(1080f, video.height)
    }

    @Test
    fun quoteIsRecognized() {
        val quoted =
            createNote(
                id = "note-quoted",
                user = createUser("user-quoted"),
                text = "quoted content",
            )
        val note =
            createNote(
                id = "note-main",
                user = createUser("user-main"),
                text = "main content",
                renote = quoted,
            )

        val rendered = timelinePostItemOf(note.render(accountKey))
        assertEquals(1, rendered.presentation.quotes.size)
        assertEquals(
            "quoted content",
            rendered.presentation.quotes
                .first()
                .content.original.innerText,
        )
    }

    @Test
    fun parentsAreRecognized() {
        val parent =
            createNote(
                id = "note-parent",
                user = createUser("user-parent"),
                text = "parent content",
            )
        val child =
            createNote(
                id = "note-child",
                user = createUser("user-child"),
                text = "child content",
                reply = parent,
                replyId = parent.id,
            )

        val rendered = rootPostOf(child.render(accountKey))
        assertEquals(
            listOf("note-parent"),
            rendered.references
                .filter { it.type == ReferenceType.Reply }
                .map { it.statusKey.id },
        )
    }

    @Test
    fun reactionChipKeepsTotalCountWhenReacting() {
        val note =
            createNote(
                id = "note-reactions",
                user = createUser("user-reactions"),
                text = "react to me",
                reactions = mapOf("👍" to 3L, "🎉" to 2L),
            )

        val rendered = rootPostOf(note.render(accountKey))
        val action =
            rendered.actions
                .filterIsInstance<ActionMenu.Item>()
                .first { it.actionFamily == PostActionFamily.React }
        val reaction = rendered.emojiReactions.first { it.name == "👍" }
        val event =
            assertIs<PostEvent.Misskey.React>(
                assertNotNull(reaction.clickEvent.postEventOrNull()).postEvent,
            )

        assertEquals(5L, action.count?.value)
        assertEquals(6L, event.nextActionMenu().count?.value)
    }

    @Test
    fun repostShowsMessageAndUsesRepostedContent() {
        val original =
            createNote(
                id = "note-original",
                user = createUser("user-original"),
                text = "original content",
            )
        val repost =
            createNote(
                id = "note-repost-wrapper",
                user = createUser("user-reposter"),
                text = null,
                renote = original,
            )

        val rendered = timelinePostItemOf(repost.render(accountKey))
        val message = assertNotNull(rendered.presentation.message)
        val type = assertIs<UiTimelineV2.Message.Type.Localized>(message.type)
        val repostInternal = assertNotNull(rendered.presentation.repost)

        assertEquals(UiTimelineV2.Message.Type.Localized.MessageId.Repost, type.data)
        assertEquals("user-reposter", message.user?.key?.id)
        assertTrue(
            rendered.post.content.original.innerText
                .isBlank(),
        )
        assertEquals("note-repost-wrapper", rendered.statusKey.id)
        assertEquals("original content", repostInternal.content.original.innerText)
        assertEquals("note-original", repostInternal.statusKey.id)
    }

    @Test
    fun repostWithQuoteShowsMessagePostAndQuote() {
        val quoted =
            createNote(
                id = "note-quoted-2",
                user = createUser("user-quoted-2"),
                text = "quoted payload",
            )
        val original =
            createNote(
                id = "note-original-2",
                user = createUser("user-original-2"),
                text = "original payload",
                renote = quoted,
            )
        val repost =
            createNote(
                id = "note-repost-wrapper-2",
                user = createUser("user-reposter-2"),
                text = null,
                renote = original,
            )

        val rendered = timelinePostItemOf(repost.render(accountKey))
        val message = assertNotNull(rendered.presentation.message)
        val type = assertIs<UiTimelineV2.Message.Type.Localized>(message.type)
        val repostInternal = assertNotNull(rendered.presentation.repost)

        assertEquals(UiTimelineV2.Message.Type.Localized.MessageId.Repost, type.data)
        assertTrue(
            rendered.post.content.original.innerText
                .isBlank(),
        )
        assertEquals("note-repost-wrapper-2", rendered.statusKey.id)
        assertEquals("original payload", repostInternal.content.original.innerText)
        assertEquals(1, rendered.presentation.quotes.size)
        assertEquals(
            "quoted payload",
            rendered.presentation.quotes
                .first()
                .content.original.innerText,
        )
    }

    @Test
    fun mfmQuoteDoesNotIntroduceExtraBlankLines() {
        val note =
            createNote(
                id = "note-mfm-quote",
                user = createUser("user-mfm-quote"),
                text = "before\n\n> quoted\n\nafter",
            )

        val rendered = rootPostOf(note.render(accountKey))

        assertEquals("beforequotedafter", rendered.content.original.innerText)
    }

    @Test
    fun latestMisskeyNotificationTypesAreLocalized() {
        val user = createUser("user-notification")

        val cases =
            listOf(
                "scheduledNotePosted" to UiTimelineV2.Message.Type.Localized.MessageId.ScheduledNotePosted,
                "scheduledNotePostFailed" to UiTimelineV2.Message.Type.Localized.MessageId.ScheduledNotePostFailed,
                "roleAssigned" to UiTimelineV2.Message.Type.Localized.MessageId.RoleAssigned,
                "chatRoomInvitationReceived" to UiTimelineV2.Message.Type.Localized.MessageId.ChatRoomInvitationReceived,
                "exportCompleted" to UiTimelineV2.Message.Type.Localized.MessageId.ExportCompleted,
                "test" to UiTimelineV2.Message.Type.Localized.MessageId.Test,
                "login" to UiTimelineV2.Message.Type.Localized.MessageId.Login,
                "createToken" to UiTimelineV2.Message.Type.Localized.MessageId.CreateToken,
            )

        cases.forEach { (type, expected) ->
            val notification =
                Notification(
                    id = "notification-$type",
                    createdAt = "2024-01-01T00:00:00Z",
                    type = type,
                    user = user,
                )

            val rendered = notification.render(accountKey)
            val message =
                when (rendered) {
                    is UiTimelineV2.Message -> rendered

                    is UiTimelineV2.TimelinePostItem -> assertNotNull(rendered.presentation.message)

                    is UiTimelineV2.Post -> error("Expected post notification to carry a presentation message")

                    is UiTimelineV2.User -> assertNotNull(rendered.message)

                    is UiTimelineV2.Feed,
                    is UiTimelineV2.Gap,
                    is UiTimelineV2.UserList,
                    -> error("Unexpected rendered timeline item: ${rendered::class.simpleName}")
                }
            val localized = assertIs<UiTimelineV2.Message.Type.Localized>(message.type)
            assertEquals(expected, localized.data)
        }
    }

    private fun createUser(id: String): UserLite =
        UserLite(
            id = id,
            username = id,
            name = id,
            host = null,
            avatarUrl = "https://misskey.io/$id.png",
        )

    @Test
    fun notificationKeepsOnlyExplicitApiParentsAndQuotes() {
        val user = createUser("actor")
        val root = createNote("root", user, "root")
        val parent = createNote("parent", user, "parent", reply = root, replyId = root.id)
        val quote = createNote("quote", user, "quote")
        val reply = createNote("reply", user, "reply", reply = parent, replyId = parent.id, renote = quote)
        val notification = Notification("notification", "2024-01-02T00:00:00Z", "reply", user = user, note = reply)

        val rendered = assertIs<UiTimelineV2.TimelinePostItem>(notification.render(accountKey))

        assertEquals("notification", rendered.presentation.notificationKey?.id)
        assertEquals(listOf("root", "parent"), rendered.presentation.inlineParents.map { it.statusKey.id })
        assertEquals(listOf("quote"), rendered.presentation.quotes.map { it.statusKey.id })
        val withoutEmbeddedParent = notification.copy(note = reply.copy(reply = null))
        val withoutParent = assertIs<UiTimelineV2.TimelinePostItem>(withoutEmbeddedParent.render(accountKey))
        assertEquals(emptyList(), withoutParent.presentation.inlineParents)
    }

    @Test
    fun userAndUserLiteRenderPopulateCanonicalProfileUrl() {
        val baseUser =
            User(
                id = "1",
                username = "alice",
                host = "fed.example",
                url = "https://fed.example/users/alice",
                createdAt = "2024-01-01T00:00:00Z",
                isLocked = false,
                isSilenced = false,
                isSuspended = false,
                fields = emptyList(),
                followersCount = 0.0,
                followingCount = 0.0,
                notesCount = 0.0,
                pinnedNoteIds = emptyList(),
                pinnedNotes = emptyList(),
                publicReactions = false,
            )
        val userWithExplicitUrl = baseUser.render(accountKey)
        val userWithNullUrl = baseUser.copy(id = "2", username = "bob", host = "misskey.io", url = null).render(accountKey)
        val remoteUserWithoutUrl = baseUser.copy(id = "2b", username = "bob", host = "fed.example", url = null).render(accountKey)
        val userWithBlankUrlAndUsername = baseUser.copy(id = "3", username = "  ", host = null, url = "  ").render(accountKey)
        val userLiteLocal = UserLite(id = "4", username = "carol", host = null).render(accountKey)
        val userLiteSameHost = UserLite(id = "4b", username = "dave", host = "misskey.io").render(accountKey)
        val userLiteRemote = UserLite(id = "1", username = "alice", host = "fed.example").render(accountKey)
        val userLiteBlank = UserLite(id = "5", username = "  ", host = null).render(accountKey)

        assertEquals("https://fed.example/users/alice", userWithExplicitUrl.url)
        assertEquals("https://misskey.io/@bob", userWithNullUrl.url)
        assertNull(remoteUserWithoutUrl.url)
        assertNull(userWithBlankUrlAndUsername.url)
        assertEquals("https://${accountKey.host}/@carol", userLiteLocal.url)
        assertEquals("https://${accountKey.host}/@dave", userLiteSameHost.url)
        assertNull(userLiteRemote.url)
        assertNull(userLiteBlank.url)
    }

    @Test
    fun indefiniteMisskeyPollWithoutExpiresAtRemainsVotable() {
        val note =
            createNote(
                id = "note-indefinite-poll",
                user = createUser("user-poll"),
                text = "pick one",
                poll =
                    Poll(
                        choices =
                            listOf(
                                Poll.Choice(text = "Yes", votes = 2, isVoted = false),
                                Poll.Choice(text = "No", votes = 3, isVoted = false),
                            ),
                        expiresAt = null,
                        multiple = false,
                    ),
            )

        val poll = assertNotNull(rootPostOf(note.render(accountKey)).poll)
        assertFalse(poll.expired)
        assertNull(poll.expiredAt)
        assertTrue(poll.canVote)
        assertEquals(0.4f, poll.options[0].percentage)
        assertEquals(0.6f, poll.options[1].percentage)
    }

    @Test
    fun misskeyPollWithFutureAndPastExpiresAtMapsExpirationAndOwnVotes() {
        val futureNote =
            createNote(
                id = "note-future-poll",
                user = createUser("user-poll"),
                text = "active poll",
                poll =
                    Poll(
                        choices =
                            listOf(
                                Poll.Choice(text = "A", votes = 0, isVoted = false),
                                Poll.Choice(text = "B", votes = 0, isVoted = false),
                            ),
                        expiresAt = Clock.System.now() + 1.hours,
                        multiple = false,
                    ),
            )
        val expiredNote =
            createNote(
                id = "note-expired-poll",
                user = createUser("user-poll"),
                text = "ended poll",
                poll =
                    Poll(
                        choices =
                            listOf(
                                Poll.Choice(text = "A", votes = 3, isVoted = true),
                                Poll.Choice(text = "B", votes = 1, isVoted = false),
                            ),
                        expiresAt = Clock.System.now() - 1.hours,
                        multiple = false,
                    ),
            )

        val futurePoll = assertNotNull(rootPostOf(futureNote.render(accountKey)).poll)
        assertFalse(futurePoll.expired)
        assertNotNull(futurePoll.expiredAt)
        assertTrue(futurePoll.canVote)

        val expiredPoll = assertNotNull(rootPostOf(expiredNote.render(accountKey)).poll)
        assertTrue(expiredPoll.expired)
        assertFalse(expiredPoll.canVote)
        assertEquals(listOf(0), expiredPoll.ownVotes)
        assertEquals(0.75f, expiredPoll.options[0].percentage)
        assertEquals(0.25f, expiredPoll.options[1].percentage)
    }

    private fun createFile(
        id: String,
        type: String,
        url: String,
        thumbnailUrl: String,
        width: Double,
        height: Double,
        isSensitive: Boolean = false,
    ): DriveFile =
        DriveFile(
            id = id,
            createdAt = "2024-01-01T00:00:00Z",
            name = id,
            type = type,
            md5 = "md5-$id",
            propertySize = 1.0,
            isSensitive = isSensitive,
            properties = DriveFileProperties(width = width, height = height),
            url = url,
            thumbnailUrl = thumbnailUrl,
            comment = null,
        )

    private fun createNote(
        id: String,
        user: UserLite,
        text: String?,
        reply: Note? = null,
        replyId: String? = null,
        renote: Note? = null,
        files: List<DriveFile>? = null,
        reactions: Map<String, Long> = emptyMap(),
        poll: Poll? = null,
    ): Note =
        Note(
            id = id,
            createdAt = "2024-01-01T00:00:00Z",
            text = text,
            userId = user.id,
            user = user,
            visibility = Visibility.Public,
            reactions = reactions,
            renoteCount = 0.0,
            repliesCount = 0.0,
            replyId = replyId,
            renoteId = renote?.id,
            reply = reply,
            renote = renote,
            files = files,
            poll = poll,
        )

    private fun rootPostOf(item: UiTimelineV2): UiTimelineV2.Post =
        when (item) {
            is UiTimelineV2.TimelinePostItem -> item.post
            is UiTimelineV2.Post -> item
            else -> error("Expected post timeline item, got ${item::class.simpleName}")
        }

    private fun timelinePostItemOf(item: UiTimelineV2): UiTimelineV2.TimelinePostItem = assertIs<UiTimelineV2.TimelinePostItem>(item)
}

@Module
internal class MisskeyRenderTestModule {
    @Single
    fun platformFormatter(): PlatformFormatter = TestFormatter()
}

package dev.dimension.flare.data.datasource.misskey

import androidx.datastore.core.DataStore
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import dev.dimension.flare.common.TestFormatter
import dev.dimension.flare.data.datasource.microblog.ActionMenu
import dev.dimension.flare.data.datasource.microblog.DatabaseUpdater
import dev.dimension.flare.data.datasource.microblog.PostEvent
import dev.dimension.flare.data.model.ProxySettings
import dev.dimension.flare.data.network.misskey.MisskeyService
import dev.dimension.flare.data.repository.ProxyRepository
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.humanizer.PlatformFormatter
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.UiPoll
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.UiTranslatableText
import dev.dimension.flare.ui.render.toUi
import dev.dimension.flare.ui.render.toUiPlainText
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.time.Clock

class MisskeyVoteTest {
    private val accountKey = MicroBlogKey("me", "example.test")
    private val postKey = MicroBlogKey("poll-note", "remote.test")
    private lateinit var server: HttpServer
    private lateinit var executor: ExecutorService
    private lateinit var votedChoices: CopyOnWriteArrayList<Pair<String, Int>>
    private lateinit var showCalls: AtomicInteger
    private lateinit var failShow: AtomicBoolean
    private lateinit var failVoteChoice: AtomicInteger
    private lateinit var showResponseOverride: AtomicReference<String?>

    @BeforeTest
    fun setup() {
        val proxyRepository =
            ProxyRepository(
                object : DataStore<ProxySettings> {
                    override val data = flowOf(ProxySettings())

                    override suspend fun updateData(transform: suspend (ProxySettings) -> ProxySettings): ProxySettings =
                        error("Read-only test proxy configuration")
                },
            )
        startKoin {
            modules(
                module {
                    single { proxyRepository }
                    single<PlatformFormatter> { TestFormatter() }
                },
            )
        }
        votedChoices = CopyOnWriteArrayList()
        showCalls = AtomicInteger()
        failShow = AtomicBoolean(false)
        failVoteChoice = AtomicInteger(-1)
        showResponseOverride = AtomicReference(null)
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        executor = Executors.newCachedThreadPool()
        server.executor = executor
        server.createContext("/api/notes/polls/vote") { exchange ->
            val json =
                Json.parseToJsonElement(exchange.requestBody.bufferedReader().use { it.readText() }).jsonObject
            val noteId = json.getValue("noteId").jsonPrimitive.content
            val choice = json.getValue("choice").jsonPrimitive.int
            if (choice == failVoteChoice.get()) {
                exchange.respond("""{"error":{"code":"ALREADY_VOTED","message":"failed","id":"err"}}""", status = 400)
                return@createContext
            }
            votedChoices += noteId to choice
            exchange.sendResponseHeaders(204, -1)
            exchange.close()
        }
        server.createContext("/api/notes/show") { exchange ->
            showCalls.incrementAndGet()
            if (failShow.get()) {
                exchange.respond("""{"error":{"code":"INTERNAL_ERROR","message":"boom","id":"err"}}""", status = 500)
            } else {
                val defaultBody =
                    """
                    {
                      "id": "poll-note",
                      "createdAt": "2024-01-01T00:00:00Z",
                      "text": "poll",
                      "userId": "author",
                      "user": {"id": "author", "username": "alice", "host": "remote.test"},
                      "visibility": "public",
                      "reactions": {},
                      "renoteCount": 0,
                      "repliesCount": 0,
                      "poll": {
                        "multiple": true,
                        "expiresAt": null,
                        "choices": [
                          {"text": "A", "votes": 2, "isVoted": true},
                          {"text": "B", "votes": 6, "isVoted": false},
                          {"text": "C", "votes": 2, "isVoted": true}
                        ]
                      }
                    }
                    """.trimIndent()
                exchange.respond(showResponseOverride.get() ?: defaultBody)
            }
        }
        server.start()
    }

    @AfterTest
    fun tearDown() {
        server.stop(0)
        executor.shutdownNow()
        stopKoin()
    }

    @Test
    fun voteSubmitsChoicesAndRefreshesCachedPollFromNotesShow() =
        runTest {
            val source = createSource()
            val updater = RecordingDatabaseUpdater(createInitialPost())

            source.handle(
                event =
                    PostEvent.Misskey.Vote(
                        accountKey = accountKey,
                        postKey = postKey,
                        options = persistentListOf(0, 2),
                    ),
                updater = updater,
            )

            assertEquals(listOf("poll-note" to 0, "poll-note" to 2), votedChoices.toList())
            assertEquals(1, showCalls.get())
            val refreshedPoll = assertNotNull((updater.current as? UiTimelineV2.Post)?.poll)
            assertEquals(listOf(0, 2), refreshedPoll.ownVotes)
            assertEquals(listOf(2L, 6L, 2L), refreshedPoll.options.map { it.votesCount })
            assertEquals(listOf(0.2f, 0.6f, 0.2f), refreshedPoll.options.map { it.percentage })
        }

    @Test
    fun voteStillSucceedsWhenPostVoteNotesShowRefreshFails() =
        runTest {
            failShow.set(true)
            val source = createSource()
            val initial = createInitialPost()
            val updater = RecordingDatabaseUpdater(initial)

            source.handle(
                event =
                    PostEvent.Misskey.Vote(
                        accountKey = accountKey,
                        postKey = postKey,
                        options = persistentListOf(0),
                    ),
                updater = updater,
            )

            assertEquals(listOf("poll-note" to 0), votedChoices.toList())
            assertEquals(1, showCalls.get())
            assertEquals(initial, updater.current)
        }

    @Test
    fun emptyVoteOptionsMakesNoNetworkCalls() =
        runTest {
            val source = createSource()
            val updater = RecordingDatabaseUpdater(createInitialPost())

            source.handle(
                event =
                    PostEvent.Misskey.Vote(
                        accountKey = accountKey,
                        postKey = postKey,
                        options = persistentListOf(),
                    ),
                updater = updater,
            )

            assertEquals(emptyList(), votedChoices.toList())
            assertEquals(0, showCalls.get())
        }

    @Test
    fun voteMergesSucceededChoicesWhenNotesShowOmitsOwnVotes() =
        runTest {
            showResponseOverride.set(
                """
                {
                  "id": "poll-note",
                  "createdAt": "2024-01-01T00:00:00Z",
                  "text": "poll",
                  "userId": "author",
                  "user": {"id": "author", "username": "alice", "host": "remote.test"},
                  "visibility": "public",
                  "reactions": {},
                  "renoteCount": 0,
                  "repliesCount": 0,
                  "poll": {
                    "multiple": false,
                    "expiresAt": null,
                    "choices": [
                      {"text": "A", "votes": 0, "isVoted": false},
                      {"text": "B", "votes": 0, "isVoted": false}
                    ]
                  }
                }
                """.trimIndent(),
            )
            val source = createSource()
            val updater = RecordingDatabaseUpdater(createInitialPost())

            source.handle(
                event =
                    PostEvent.Misskey.Vote(
                        accountKey = accountKey,
                        postKey = postKey,
                        options = persistentListOf(0),
                    ),
                updater = updater,
            )

            val mergedPoll = assertNotNull((updater.current as? UiTimelineV2.Post)?.poll)
            assertEquals(listOf(0), mergedPoll.ownVotes)
            assertEquals(listOf(1L, 0L), mergedPoll.options.map { it.votesCount })
            assertEquals(listOf(1f, 0f), mergedPoll.options.map { it.percentage })
        }

    @Test
    fun partialMultiChoiceFailureRefreshesInsteadOfThrowing() =
        runTest {
            failVoteChoice.set(2)
            showResponseOverride.set(
                """
                {
                  "id": "poll-note",
                  "createdAt": "2024-01-01T00:00:00Z",
                  "text": "poll",
                  "userId": "author",
                  "user": {"id": "author", "username": "alice", "host": "remote.test"},
                  "visibility": "public",
                  "reactions": {},
                  "renoteCount": 0,
                  "repliesCount": 0,
                  "poll": {
                    "multiple": true,
                    "expiresAt": null,
                    "choices": [
                      {"text": "A", "votes": 1, "isVoted": true},
                      {"text": "B", "votes": 3, "isVoted": false},
                      {"text": "C", "votes": 0, "isVoted": false}
                    ]
                  }
                }
                """.trimIndent(),
            )
            val source = createSource()
            val updater = RecordingDatabaseUpdater(createInitialPost())

            source.handle(
                event =
                    PostEvent.Misskey.Vote(
                        accountKey = accountKey,
                        postKey = postKey,
                        options = persistentListOf(0, 2),
                    ),
                updater = updater,
            )

            assertEquals(listOf("poll-note" to 0), votedChoices.toList())
            assertEquals(1, showCalls.get())
            val refreshedPoll = assertNotNull((updater.current as? UiTimelineV2.Post)?.poll)
            assertEquals(listOf(0), refreshedPoll.ownVotes)
            assertEquals(listOf(1L, 3L, 0L), refreshedPoll.options.map { it.votesCount })
            assertEquals(listOf(0.25f, 0.75f, 0f), refreshedPoll.options.map { it.percentage })
        }

    @Test
    fun votePreservesRefreshedCountsWithoutDoubleCountingWhenNotesShowOmitsIsVoted() =
        runTest {
            showResponseOverride.set(
                """
                {
                  "id": "poll-note",
                  "createdAt": "2024-01-01T00:00:00Z",
                  "text": "poll",
                  "userId": "author",
                  "user": {"id": "author", "username": "alice", "host": "remote.test"},
                  "visibility": "public",
                  "reactions": {},
                  "renoteCount": 0,
                  "repliesCount": 0,
                  "poll": {
                    "multiple": false,
                    "expiresAt": null,
                    "choices": [
                      {"text": "A", "votes": 1},
                      {"text": "B", "votes": 0}
                    ]
                  }
                }
                """.trimIndent(),
            )
            val source = createSource()
            val updater = RecordingDatabaseUpdater(createInitialPost())

            source.handle(
                event =
                    PostEvent.Misskey.Vote(
                        accountKey = accountKey,
                        postKey = postKey,
                        options = persistentListOf(0),
                    ),
                updater = updater,
            )

            val refreshedPoll = assertNotNull((updater.current as? UiTimelineV2.Post)?.poll)
            assertEquals(listOf(0), refreshedPoll.ownVotes)
            assertEquals(listOf(1L, 0L), refreshedPoll.options.map { it.votesCount })
            assertEquals(listOf(1f, 0f), refreshedPoll.options.map { it.percentage })
        }

    @Test
    fun partialMultiChoiceFailureRevertsUnsuccessfulOptimisticChoicesWhenRefreshFails() =
        runTest {
            failVoteChoice.set(2)
            failShow.set(true)
            val source = createSource()
            val initialPost = createInitialPost()
            val preVotePoll =
                assertNotNull(initialPost.poll).copy(
                    options =
                        persistentListOf(
                            UiPoll.Option(title = "A", votesCount = 1, percentage = 1f / 6f),
                            UiPoll.Option(title = "B", votesCount = 2, percentage = 2f / 6f),
                            UiPoll.Option(title = "C", votesCount = 3, percentage = 3f / 6f),
                        ),
                )
            val optimisticPost =
                initialPost.copy(
                    poll = assertNotNull(preVotePoll.withVotesApplied(listOf(0, 2))),
                )
            val updater = RecordingDatabaseUpdater(optimisticPost)

            source.handle(
                event =
                    PostEvent.Misskey.Vote(
                        accountKey = accountKey,
                        postKey = postKey,
                        options = persistentListOf(0, 2),
                    ),
                updater = updater,
            )

            assertEquals(listOf("poll-note" to 0), votedChoices.toList())
            assertEquals(1, showCalls.get())
            val reconciledPoll = assertNotNull((updater.current as? UiTimelineV2.Post)?.poll)
            assertEquals(listOf(0), reconciledPoll.ownVotes)
            assertEquals(listOf(2L, 2L, 3L), reconciledPoll.options.map { it.votesCount })
            assertEquals(listOf(2f / 7f, 2f / 7f, 3f / 7f), reconciledPoll.options.map { it.percentage })
        }

    private fun createSource() =
        MisskeyDataSource(
            accountKey,
            lazy { MisskeyService("http://127.0.0.1:${server.address.port}/api/") },
        )

    private fun createInitialPost(): UiTimelineV2.Post =
        UiTimelineV2.Post(
            platformId = "Misskey",
            images = persistentListOf(),
            sensitive = false,
            contentWarning = null,
            user = null,
            content = UiTranslatableText("poll".toUiPlainText()),
            actions = persistentListOf(),
            poll =
                UiPoll(
                    id = "",
                    options =
                        persistentListOf(
                            UiPoll.Option(title = "A", votesCount = 0, percentage = 0f),
                            UiPoll.Option(title = "B", votesCount = 0, percentage = 0f),
                            UiPoll.Option(title = "C", votesCount = 0, percentage = 0f),
                        ),
                    multiple = true,
                    ownVotes = persistentListOf(),
                    voteEvent =
                        PostEvent.Misskey.Vote(
                            accountKey = accountKey,
                            postKey = postKey,
                            options = persistentListOf(),
                        ),
                    expiresAt = null,
                ),
            statusKey = postKey,
            card = null,
            createdAt = Clock.System.now().toUi(),
            emojiReactions = persistentListOf(),
            sourceChannel = null,
            visibility = null,
            replyToHandle = null,
            references = persistentListOf(),
            clickEvent = ClickEvent.Noop,
            accountType = AccountType.Specific(accountKey),
        )

    private fun HttpExchange.respond(
        body: String,
        status: Int = 200,
    ) {
        val bytes = body.encodeToByteArray()
        responseHeaders.add("Content-Type", "application/json")
        sendResponseHeaders(status, bytes.size.toLong())
        responseBody.use { it.write(bytes) }
    }

    private class RecordingDatabaseUpdater(
        var current: UiTimelineV2,
    ) : DatabaseUpdater {
        override suspend fun deleteFromCache(postKey: MicroBlogKey) = Unit

        override suspend fun updateCache(
            postKey: MicroBlogKey,
            update: suspend (UiTimelineV2) -> UiTimelineV2,
        ) {
            current = update(current)
        }

        override suspend fun updateActionMenu(
            postKey: MicroBlogKey,
            newActionMenu: ActionMenu.Item,
        ) = Unit
    }
}

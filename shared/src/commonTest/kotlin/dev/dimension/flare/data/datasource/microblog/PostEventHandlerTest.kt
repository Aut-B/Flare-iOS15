package dev.dimension.flare.data.datasource.microblog

import androidx.room3.Room
import dev.dimension.flare.RobolectricTest
import dev.dimension.flare.common.SerializableImmutableList
import dev.dimension.flare.common.TestFormatter
import dev.dimension.flare.data.database.cache.CacheDatabase
import dev.dimension.flare.data.database.cache.model.DbPagingTimeline
import dev.dimension.flare.data.database.cache.model.DbStatus
import dev.dimension.flare.data.database.createDatabaseDriver
import dev.dimension.flare.data.datasource.microblog.handler.PostEventHandler
import dev.dimension.flare.data.repository.SessionChallengeException
import dev.dimension.flare.data.repository.SessionChallengePromptBus
import dev.dimension.flare.di.startKoin
import dev.dimension.flare.di.testSingle
import dev.dimension.flare.memoryDatabaseBuilder
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.humanizer.PlatformFormatter
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.UiHandle
import dev.dimension.flare.ui.model.UiNumber
import dev.dimension.flare.ui.model.UiPoll
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.UiTranslatableText
import dev.dimension.flare.ui.model.postEventOrNull
import dev.dimension.flare.ui.render.toUi
import dev.dimension.flare.ui.render.toUiPlainText
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock

@OptIn(ExperimentalCoroutinesApi::class)
class PostEventHandlerTest : RobolectricTest() {
    private lateinit var db: CacheDatabase
    private lateinit var fakeRemoteHandler: FakeRemoteHandler
    private lateinit var handler: PostEventHandler

    private val accountKey = MicroBlogKey(id = "user-1", host = "test.social")
    private val postKey = MicroBlogKey(id = "post-1", host = "test.social")

    @BeforeTest
    fun setup() {
        db =
            Room
                .memoryDatabaseBuilder<CacheDatabase>()
                .setDriver(createDatabaseDriver())
                .setQueryCoroutineContext(Dispatchers.Unconfined)
                .build()

        fakeRemoteHandler = FakeRemoteHandler()
    }

    @AfterTest
    fun tearDown() {
        SessionChallengePromptBus.clearForTesting()
        db.close()
        stopKoin()
    }

    @Test
    fun updateActionMenuEventAppliesOptimisticUpdate() =
        runTest {
            startKoin {
                modules(
                    module {
                        testSingle { db }
                        testSingle<CoroutineScope> { this@runTest }
                        testSingle<PlatformFormatter> { TestFormatter() }
                    },
                )
            }

            val original = createPost(actions = persistentListOf(createMenuItem(updateKey = "like", count = 1)))
            insertPost(original)

            handler = PostEventHandler(accountType = AccountType.Specific(accountKey), handler = fakeRemoteHandler)
            handler.handleEvent(TestUpdateMenuEvent(postKey = postKey, updateKey = "like", nextCount = 2))
            advanceUntilIdle()

            val updated = readPost()
            assertNotNull(updated)
            val updatedLike = updated.actions.filterIsInstance<ActionMenu.Item>().first { it.updateKey == "like" }
            assertEquals(2, updatedLike.count?.value)
            assertEquals(1, fakeRemoteHandler.callCount)
        }

    @Test
    fun updateActionMenuEventUpdatesTimelineIdentityRenderHash() =
        runTest {
            startKoin {
                modules(
                    module {
                        testSingle { db }
                        testSingle<CoroutineScope> { this@runTest }
                        testSingle<PlatformFormatter> { TestFormatter() }
                    },
                )
            }

            val original = createPost(actions = persistentListOf(createMenuItem(updateKey = "like", count = 1)))
            insertPost(original)
            db.pagingTimelineDao().insertAll(
                listOf(
                    DbPagingTimeline(
                        pagingKey = "home",
                        statusId = DbStatus.createId(AccountType.Specific(accountKey), postKey),
                        sortId = 1L,
                    ),
                ),
            )
            val beforeIdentity =
                db
                    .pagingTimelineDao()
                    .getTimelinePageIdentities(pagingKey = "home", offset = 0, limit = 1)
                    .single()

            handler = PostEventHandler(accountType = AccountType.Specific(accountKey), handler = fakeRemoteHandler)
            handler.handleEvent(TestUpdateMenuEvent(postKey = postKey, updateKey = "like", nextCount = 2))
            advanceUntilIdle()

            val saved = readStatus()
            assertNotNull(saved)
            val updatedPost = saved.content as UiTimelineV2.Post
            val afterIdentity =
                db
                    .pagingTimelineDao()
                    .getTimelinePageIdentities(pagingKey = "home", offset = 0, limit = 1)
                    .single()
            assertNotEquals(beforeIdentity.contentRevision, afterIdentity.contentRevision)
            assertEquals(updatedPost.renderHash, saved.renderHash)
        }

    @Test
    fun updateActionMenuEventFailureRevertsOriginalData() =
        runTest {
            startKoin {
                modules(
                    module {
                        testSingle { db }
                        testSingle<CoroutineScope> { this@runTest }
                        testSingle<PlatformFormatter> { TestFormatter() }
                    },
                )
            }

            val original = createPost(actions = persistentListOf(createMenuItem(updateKey = "like", count = 1)))
            insertPost(original)

            fakeRemoteHandler.shouldFail = true
            handler = PostEventHandler(accountType = AccountType.Specific(accountKey), handler = fakeRemoteHandler)
            handler.handleEvent(TestUpdateMenuEvent(postKey = postKey, updateKey = "like", nextCount = 2))
            advanceUntilIdle()

            val reverted = readPost()
            assertNotNull(reverted)
            val like = reverted.actions.filterIsInstance<ActionMenu.Item>().first { it.updateKey == "like" }
            assertEquals(1, like.count?.value)
            assertEquals(1, fakeRemoteHandler.callCount)
        }

    @Test
    fun pollEventUpdatesOwnVotesAndOptionCounts() =
        runTest {
            startKoin {
                modules(
                    module {
                        testSingle { db }
                        testSingle<CoroutineScope> { this@runTest }
                        testSingle<PlatformFormatter> { TestFormatter() }
                    },
                )
            }

            val poll =
                UiPoll(
                    id = "poll-1",
                    options =
                        persistentListOf(
                            UiPoll.Option(title = "A", votesCount = 1, percentage = 0.5f),
                            UiPoll.Option(title = "B", votesCount = 2, percentage = 0.5f),
                        ),
                    multiple = false,
                    ownVotes = persistentListOf(),
                    voteEvent = null,
                    expiresAt = null,
                )
            insertPost(createPost(poll = poll))

            handler = PostEventHandler(accountType = AccountType.Specific(accountKey), handler = fakeRemoteHandler)
            handler.handleEvent(
                PostEvent.Mastodon.Vote(
                    id = "poll-1",
                    accountKey = accountKey,
                    postKey = postKey,
                    options = persistentListOf(1),
                ),
            )
            advanceUntilIdle()

            val updated = readPost()
            assertNotNull(updated)
            val updatedPoll = updated.poll
            assertNotNull(updatedPoll)
            assertEquals(listOf(1), updatedPoll.ownVotes)
            assertEquals(1, updatedPoll.options[0].votesCount)
            assertEquals(3, updatedPoll.options[1].votesCount)
            assertEquals(0.25f, updatedPoll.options[0].percentage)
            assertEquals(0.75f, updatedPoll.options[1].percentage)
        }

    @Test
    fun pollEventRecalculatesPercentagesFromZeroVotes() =
        runTest {
            startKoin {
                modules(
                    module {
                        testSingle { db }
                        testSingle<CoroutineScope> { this@runTest }
                        testSingle<PlatformFormatter> { TestFormatter() }
                    },
                )
            }

            val poll =
                UiPoll(
                    id = "",
                    options =
                        persistentListOf(
                            UiPoll.Option(title = "A", votesCount = 0, percentage = 0f),
                            UiPoll.Option(title = "B", votesCount = 0, percentage = 0f),
                        ),
                    multiple = false,
                    ownVotes = persistentListOf(),
                    voteEvent = null,
                    expiresAt = null,
                )
            insertPost(createPost(poll = poll))

            handler = PostEventHandler(accountType = AccountType.Specific(accountKey), handler = fakeRemoteHandler)
            handler.handleEvent(
                PostEvent.Misskey.Vote(
                    accountKey = accountKey,
                    postKey = postKey,
                    options = persistentListOf(1),
                ),
            )
            advanceUntilIdle()

            val updatedPoll = assertNotNull(readPost()?.poll)
            assertEquals(listOf(1), updatedPoll.ownVotes)
            assertEquals(0L, updatedPoll.options[0].votesCount)
            assertEquals(1L, updatedPoll.options[1].votesCount)
            assertEquals(0f, updatedPoll.options[0].percentage)
            assertEquals(1f, updatedPoll.options[1].percentage)
        }

    @Test
    fun pollEventWithEmptyOptionsIsIgnored() =
        runTest {
            startKoin {
                modules(
                    module {
                        testSingle { db }
                        testSingle<CoroutineScope> { this@runTest }
                        testSingle<PlatformFormatter> { TestFormatter() }
                    },
                )
            }

            val poll =
                UiPoll(
                    id = "",
                    options =
                        persistentListOf(
                            UiPoll.Option(title = "A", votesCount = 0, percentage = 0f),
                            UiPoll.Option(title = "B", votesCount = 0, percentage = 0f),
                        ),
                    multiple = false,
                    ownVotes = persistentListOf(),
                    voteEvent = null,
                    expiresAt = null,
                )
            insertPost(createPost(poll = poll))

            handler = PostEventHandler(accountType = AccountType.Specific(accountKey), handler = fakeRemoteHandler)
            handler.handleEvent(
                PostEvent.Misskey.Vote(
                    accountKey = accountKey,
                    postKey = postKey,
                    options = persistentListOf(),
                ),
            )
            advanceUntilIdle()

            val savedPoll = assertNotNull(readPost()?.poll)
            assertEquals(emptyList(), savedPoll.ownVotes)
            assertEquals(0, fakeRemoteHandler.callCount)
        }

    @Test
    fun pollEventWithOutOfRangeOptionsIsIgnored() =
        runTest {
            startKoin {
                modules(
                    module {
                        testSingle { db }
                        testSingle<CoroutineScope> { this@runTest }
                        testSingle<PlatformFormatter> { TestFormatter() }
                    },
                )
            }

            val poll =
                UiPoll(
                    id = "",
                    options =
                        persistentListOf(
                            UiPoll.Option(title = "A", votesCount = 0, percentage = 0f),
                            UiPoll.Option(title = "B", votesCount = 0, percentage = 0f),
                        ),
                    multiple = false,
                    ownVotes = persistentListOf(),
                    voteEvent = null,
                    expiresAt = null,
                )
            insertPost(createPost(poll = poll))

            handler = PostEventHandler(accountType = AccountType.Specific(accountKey), handler = fakeRemoteHandler)
            handler.handleEvent(
                PostEvent.Misskey.Vote(
                    accountKey = accountKey,
                    postKey = postKey,
                    options = persistentListOf(-1, 5),
                ),
            )
            advanceUntilIdle()

            val savedPoll = assertNotNull(readPost()?.poll)
            assertEquals(emptyList(), savedPoll.ownVotes)
            assertEquals(listOf(0L, 0L), savedPoll.options.map { it.votesCount })
            assertEquals(0, fakeRemoteHandler.callCount)
        }

    @Test
    fun pollEventPreservesVotersCountDenominatorForMultipleChoicePolls() =
        runTest {
            startKoin {
                modules(
                    module {
                        testSingle { db }
                        testSingle<CoroutineScope> { this@runTest }
                        testSingle<PlatformFormatter> { TestFormatter() }
                    },
                )
            }

            val poll =
                UiPoll(
                    id = "poll-multi",
                    options =
                        persistentListOf(
                            UiPoll.Option(title = "A", votesCount = 0, percentage = 0f),
                            UiPoll.Option(title = "B", votesCount = 0, percentage = 0f),
                        ),
                    multiple = true,
                    ownVotes = persistentListOf(),
                    voteEvent = null,
                    expiresAt = null,
                    votersCount = 0L,
                )
            insertPost(createPost(poll = poll))

            handler = PostEventHandler(accountType = AccountType.Specific(accountKey), handler = fakeRemoteHandler)
            handler.handleEvent(
                PostEvent.Mastodon.Vote(
                    id = "poll-multi",
                    accountKey = accountKey,
                    postKey = postKey,
                    options = persistentListOf(0, 1),
                ),
            )
            advanceUntilIdle()

            val updatedPoll = assertNotNull(readPost()?.poll)
            assertEquals(listOf(0, 1), updatedPoll.ownVotes)
            assertEquals(listOf(1L, 1L), updatedPoll.options.map { it.votesCount })
            assertEquals(listOf(1f, 1f), updatedPoll.options.map { it.percentage })
        }

    @Test
    fun cachedPluginVoteDispatchesAndRollsBackOnFailure() =
        runTest {
            startKoin {
                modules(
                    module {
                        testSingle { db }
                        testSingle<CoroutineScope> { this@runTest }
                        testSingle<PlatformFormatter> { TestFormatter() }
                    },
                )
            }
            val vote = PostEvent.PluginVote(postKey, accountKey, persistentListOf(), "poll-token")
            val original =
                createPost(
                    poll =
                        UiPoll(
                            "plugin-poll",
                            persistentListOf(UiPoll.Option("A", 1, 0.25f), UiPoll.Option("B", 3, 0.75f)),
                            false,
                            persistentListOf(),
                            vote,
                            null,
                        ),
                )
            insertPost(original)
            val cached = readPost()!!
            var clicked: PostEvent? = null
            cached.poll!!.onVote.invoke(
                dev.dimension.flare.ui.model.ClickContext(
                    dev.dimension.flare.ui.model.UriLauncher {
                        clicked = ClickEvent.Deeplink(it).postEventOrNull()!!.postEvent
                    },
                ),
                persistentListOf(1),
            )
            val event = kotlin.test.assertIs<PostEvent.PluginVote>(clicked)
            assertEquals("poll-token", event.actionToken)
            fakeRemoteHandler.shouldFail = true
            handler = PostEventHandler(AccountType.Specific(accountKey), fakeRemoteHandler)
            handler.handleEvent(event)
            advanceUntilIdle()
            assertEquals(original.poll, readPost()!!.poll)
            assertEquals(1, fakeRemoteHandler.callCount)

            fakeRemoteHandler.shouldFail = false
            handler.handleEvent(event)
            advanceUntilIdle()
            assertEquals(listOf(1), readPost()!!.poll!!.ownVotes)
            assertEquals(4, readPost()!!.poll!!.options[1].votesCount)
        }

    @Test
    fun deleteFromCacheRemovesStatusAndPagingEntry() =
        runTest {
            startKoin {
                modules(
                    module {
                        testSingle { db }
                        testSingle<CoroutineScope> { this@runTest }
                        testSingle<PlatformFormatter> { TestFormatter() }
                    },
                )
            }

            insertPost(createPost())
            db.pagingTimelineDao().insertAll(
                listOf(
                    DbPagingTimeline(
                        pagingKey = "home",
                        statusId = DbStatus.createId(AccountType.Specific(accountKey), postKey),
                        sortId = 1L,
                    ),
                ),
            )

            handler = PostEventHandler(accountType = AccountType.Specific(accountKey), handler = fakeRemoteHandler)
            handler.deleteFromCache(postKey)

            val saved = db.statusDao().get(postKey, AccountType.Specific(accountKey)).first()
            assertNull(saved)
            val exists = db.pagingTimelineDao().existsPaging(AccountType.Specific(accountKey), "home")
            assertTrue(!exists)
        }

    @Test
    fun sessionChallengeOnMutationRevertsCacheEmitsPromptAndRetriesOnCompletion() =
        runTest {
            startKoin {
                modules(
                    module {
                        testSingle { db }
                        testSingle<CoroutineScope> { this@runTest }
                        testSingle<PlatformFormatter> { TestFormatter() }
                    },
                )
            }

            val initialBookmarkMenu =
                semanticPostActionMenu(
                    postKey = postKey,
                    action = SemanticPostAction.Bookmark,
                    actionToken = "tok-1",
                    count = 3,
                    accountKey = accountKey,
                )
            val updatedMenu =
                semanticPostActionMenu(
                    postKey = postKey,
                    action = SemanticPostAction.Unbookmark,
                    actionToken = "tok-2",
                    count = 4,
                    accountKey = accountKey,
                )
            insertPost(createPost(actions = persistentListOf(initialBookmarkMenu)))

            val challenge =
                SessionChallengeException(
                    challengeId = "bookmark-challenge-1",
                    accountKey = accountKey,
                    platformId = "MangaPlat",
                    challengeUrl = "https://manga.example/challenge",
                    displayMessage = "Verify to bookmark",
                )
            var attempts = 0
            handler =
                PostEventHandler(
                    accountType = AccountType.Specific(accountKey),
                    handler =
                        object : PostEventHandler.Handler {
                            override suspend fun handle(
                                event: PostEvent,
                                updater: DatabaseUpdater,
                            ) {
                                attempts++
                                if (attempts == 1) {
                                    throw challenge
                                }
                                updater.updateActionMenu(postKey, updatedMenu)
                            }
                        },
                )

            val event =
                PostEvent.Semantic(
                    postKey = postKey,
                    action = SemanticPostAction.Bookmark,
                    actionToken = "tok-1",
                    count = 3,
                    accountKey = accountKey,
                )
            handler.handleEvent(event)
            advanceUntilIdle()

            // First attempt failed -> cache reverted to initial unbookmarked state and prompt emitted on bus.
            val reverted = readPost()
            assertNotNull(reverted)
            assertEquals(listOf<ActionMenu>(initialBookmarkMenu), reverted.actions)
            val prompt = SessionChallengePromptBus.tryReceive()
            assertNotNull(prompt)
            assertEquals("bookmark-challenge-1", prompt.exception.challengeId)

            // Completing the challenge retries the mutation and persists the bookmarked state.
            prompt.complete()
            advanceUntilIdle()
            assertEquals(2, attempts)
            val completed = readPost()
            assertNotNull(completed)
            assertEquals(listOf<ActionMenu>(updatedMenu), completed.actions)
        }

    private suspend fun insertPost(post: UiTimelineV2.Post) {
        db.statusDao().insert(
            DbStatus(
                statusKey = postKey,
                accountType = AccountType.Specific(accountKey),
                content = post,
                renderHash = post.renderHash,
            ),
        )
    }

    private suspend fun readStatus(): DbStatus? =
        db
            .statusDao()
            .get(postKey, AccountType.Specific(accountKey))
            .first()

    private suspend fun readPost(): UiTimelineV2.Post? =
        readStatus()
            ?.content as? UiTimelineV2.Post

    private fun createPost(
        actions: SerializableImmutableList<ActionMenu> = persistentListOf(),
        poll: UiPoll? = null,
    ): UiTimelineV2.Post =
        UiTimelineV2.Post(
            platformId = "Mastodon",
            images = persistentListOf(),
            sensitive = false,
            contentWarning = null,
            user = createProfile(),
            content = UiTranslatableText("post content".toUiPlainText()),
            actions = actions,
            poll = poll,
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

    private fun createProfile(): UiProfile =
        UiProfile(
            key = MicroBlogKey("author", "test.social"),
            handle =
                UiHandle(
                    raw = "author",
                    host = "test.social",
                ),
            avatar = "https://test.social/author.png",
            nameInternal = "Author".toUiPlainText(),
            platformId = "Mastodon",
            clickEvent = ClickEvent.Noop,
            banner = null,
            description = null,
            matrices = UiProfile.Matrices(fansCount = 0, followsCount = 0, statusesCount = 0, platformFansCount = "0"),
            mark = persistentListOf(),
            bottomContent = null,
        )

    private fun createMenuItem(
        updateKey: String,
        count: Long,
    ) = ActionMenu.Item(
        updateKey = updateKey,
        text = ActionMenu.Item.Text.Raw("like"),
        count = UiNumber(count),
    )

    private class FakeRemoteHandler : PostEventHandler.Handler {
        var shouldFail: Boolean = false
        var callCount: Int = 0

        override suspend fun handle(
            event: PostEvent,
            updater: DatabaseUpdater,
        ) {
            callCount++
            if (shouldFail) {
                error("remote failed")
            }
        }
    }

    private data class TestUpdateMenuEvent(
        override val postKey: MicroBlogKey,
        val updateKey: String,
        val nextCount: Long,
    ) : UpdatePostActionMenuEvent {
        override fun nextActionMenu(): ActionMenu.Item =
            ActionMenu.Item(
                updateKey = updateKey,
                text = ActionMenu.Item.Text.Raw("updated"),
                count = UiNumber(nextCount),
            )
    }
}

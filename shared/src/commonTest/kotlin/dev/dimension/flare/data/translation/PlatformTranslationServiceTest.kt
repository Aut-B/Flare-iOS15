package dev.dimension.flare.data.translation

import androidx.paging.PagingData
import androidx.paging.PagingDataEvent
import androidx.paging.PagingDataPresenter
import androidx.room3.Room
import dev.dimension.flare.RobolectricTest
import dev.dimension.flare.common.Locale
import dev.dimension.flare.common.OnDeviceAI
import dev.dimension.flare.common.encodeJson
import dev.dimension.flare.createTestFileSystem
import dev.dimension.flare.createTestRootPath
import dev.dimension.flare.data.database.cache.CacheDatabase
import dev.dimension.flare.data.database.cache.mapper.saveToDatabase
import dev.dimension.flare.data.database.cache.model.DbStatus
import dev.dimension.flare.data.database.cache.model.DbTranslation
import dev.dimension.flare.data.database.cache.model.TranslationDisplayMode
import dev.dimension.flare.data.database.cache.model.TranslationEntityType
import dev.dimension.flare.data.database.cache.model.TranslationPayload
import dev.dimension.flare.data.database.cache.model.TranslationStatus
import dev.dimension.flare.data.database.cache.model.sourceHash
import dev.dimension.flare.data.database.cache.model.statusTranslationEntityKey
import dev.dimension.flare.data.database.cache.model.translationPayload
import dev.dimension.flare.data.database.createDatabaseDriver
import dev.dimension.flare.data.datasource.microblog.datasource.ArticleDataSource
import dev.dimension.flare.data.datasource.microblog.paging.CacheableRemoteLoader
import dev.dimension.flare.data.datasource.microblog.paging.PagingRequest
import dev.dimension.flare.data.datasource.microblog.paging.PagingResult
import dev.dimension.flare.data.datasource.microblog.paging.TimelineDbPageCache
import dev.dimension.flare.data.datasource.microblog.paging.TimelineDbPageLoader
import dev.dimension.flare.data.datasource.microblog.paging.TimelinePagingMapper
import dev.dimension.flare.data.datastore.AppDataStore
import dev.dimension.flare.data.datastore.model.AppSettings
import dev.dimension.flare.data.io.OkioFileStorage
import dev.dimension.flare.data.network.ai.AiCompletionService
import dev.dimension.flare.data.network.ai.OpenAIService
import dev.dimension.flare.deleteTestRootPath
import dev.dimension.flare.di.testSingle
import dev.dimension.flare.memoryDatabaseBuilder
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.DbAccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.TranslationDisplayState
import dev.dimension.flare.ui.model.UiArticle
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.UiTranslatableText
import dev.dimension.flare.ui.model.asTimelinePostItem
import dev.dimension.flare.ui.model.contentPostOrNull
import dev.dimension.flare.ui.model.createSampleStatus
import dev.dimension.flare.ui.model.createSampleUser
import dev.dimension.flare.ui.presenter.article.articleCommentsFlow
import dev.dimension.flare.ui.render.TranslationTokenKind
import dev.dimension.flare.ui.render.toUiPlainText
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.koin.core.context.startKoin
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

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class PlatformTranslationServiceTest : RobolectricTest() {
    private val root = createTestRootPath()
    private val appDataStore = AppDataStore(OkioFileStorage(createTestFileSystem(), root))
    private lateinit var db: CacheDatabase
    private lateinit var scope: CoroutineScope
    private lateinit var service: PreTranslationService
    private val requests = mutableListOf<String>()
    private var translate: suspend (PreTranslationBatchDocument) -> String? = ::translatedJson
    private val pageLoader by lazy { TimelineDbPageLoader(db, "translation-test", TimelineDbPageCache()) }

    @BeforeTest
    fun setup() =
        runTest {
            db =
                Room
                    .memoryDatabaseBuilder<CacheDatabase>()
                    .setDriver(createDatabaseDriver())
                    .setQueryCoroutineContext(Dispatchers.Unconfined)
                    .build()
            appDataStore.appSettingsStore.updateData {
                it.copy(language = Locale.language, translateConfig = aiPreTranslateConfig().copy(preferPlatformTranslation = true))
            }
        }

    @AfterTest
    fun tearDown() {
        if (::scope.isInitialized) scope.cancel()
        db.close()
        deleteTestRootPath(root)
    }

    @Test
    fun cachedArticleCommentsAreAutomaticallyTranslated() =
        runTest {
            val finishTranslation = CompletableDeferred<Unit>()
            translate = { document ->
                finishTranslation.await()
                translatedJson(document)
            }
            startService()
            val comment = post(key = "comment", original = "source comment")
            val sameLanguage =
                post(key = "same-language", original = "same language").copy(sourceLanguages = persistentListOf(Locale.language))
            var serverComments = listOf(comment, sameLanguage)
            val articleKey = MicroBlogKey("article", comment.statusKey.host)
            val source =
                object : ArticleDataSource {
                    override suspend fun article(articleKey: MicroBlogKey): UiArticle = error("Only comments are loaded")

                    override fun articleComments(articleKey: MicroBlogKey): CacheableRemoteLoader<UiTimelineV2> =
                        object : CacheableRemoteLoader<UiTimelineV2> {
                            override val pagingKey = "article-comments-$articleKey"
                            override val supportPrepend = true

                            override suspend fun load(
                                pageSize: Int,
                                request: PagingRequest,
                            ): PagingResult<UiTimelineV2> = PagingResult(data = serverComments)
                        }
                }
            startKoin {
                modules(
                    module {
                        testSingle { db }
                        testSingle { appDataStore }
                        testSingle<PreTranslationService> { service }
                    },
                )
            }
            try {
                val comments = articleCommentsFlow(flowOf(source), articleKey)
                withCommentItems(comments) { items ->
                    val initial = items.first { it.isNotEmpty() }
                    assertEquals(listOf(comment.statusKey, sameLanguage.statusKey), initial.map { it.statusKey })
                    finishTranslation.complete(Unit)

                    val (translated, original) =
                        items
                            .map { rows -> rows.map { assertNotNull(it.contentPostOrNull()) } }
                            .first { it.firstOrNull()?.translationDisplayState == TranslationDisplayState.Translated }
                    assertEquals("source comment (translated)", translated.content.translation?.raw)
                    assertEquals(TranslationDisplayState.Hidden, original.translationDisplayState)
                    assertEquals(listOf(statusTranslationEntityKey(comment.accountType, comment.statusKey)), requests)
                }

                val newerComment = sameLanguage.copy(statusKey = sameLanguage.statusKey.copy(id = "new-comment"))
                serverComments = listOf(newerComment, comment, sameLanguage)
                withCommentItems(comments) { items ->
                    val refreshed = items.first { it.firstOrNull()?.statusKey == newerComment.statusKey }
                    assertEquals(serverComments.map { it.statusKey }, refreshed.map { it.statusKey })
                }
            } finally {
                stopKoin()
            }
        }

    private suspend fun withCommentItems(
        comments: Flow<PagingData<UiTimelineV2>>,
        assertions: suspend (StateFlow<List<UiTimelineV2>>) -> Unit,
    ) = withContext(Dispatchers.Default) {
        withTimeout(10_000) {
            val items = MutableStateFlow<List<UiTimelineV2>>(emptyList())
            val presenter =
                object : PagingDataPresenter<UiTimelineV2>(mainContext = Dispatchers.Default) {
                    override suspend fun presentPagingDataEvent(event: PagingDataEvent<UiTimelineV2>) {
                        items.value = snapshot().items
                    }
                }
            val collection = launch { comments.collectLatest(presenter::collectFrom) }
            try {
                assertions(items)
            } finally {
                collection.cancel()
            }
        }
    }

    @Test
    fun guestPostsAreEligibleForAutomaticTranslation() =
        runTest {
            startService()
            val guest = post().copy(accountType = AccountType.GuestHost("example.social"))
            service.enqueueStatuses(listOf(save(guest)))

            awaitTranslation(guest) { it.status == TranslationStatus.Completed }
            assertDisplayed(guest, "source sentence (translated)")
        }

    @Test
    fun queuedStatusSnapshotsCannotRecreateDeletedTranslations() =
        runTest {
            startService()
            val status = save(post(platformTranslation = "deleted private translation"))
            db.statusDao().deleteByAccountType(status.accountType)
            service.enqueueStatuses(listOf(status))
            runCurrent()
            assertNull(db.translationDao().get(TranslationEntityType.Status, status.id, Locale.language))
            assertTrue(requests.isEmpty())
        }

    @Test
    fun platformUpdatesKeepTimelineAndDetailTranslated() =
        runTest {
            startService()
            val first = post(platformTranslation = "platform A")
            service.enqueueStatuses(listOf(save(first)))
            val initial = awaitTranslation(first) { it.payload?.content?.raw == "platform A" }
            assertDisplayed(first, "platform A")

            val missing = first.copy(content = first.content.copy(translation = null))
            service.enqueueStatuses(listOf(save(missing)))
            runCurrent()
            assertDisplayed(missing, "platform A")

            val updated = first.copy(content = first.content.copy(translation = "platform B".toUiPlainText()))
            val updatedStatus = save(updated)
            assertDisplayed(updated, "platform A")
            service.enqueueStatuses(listOf(updatedStatus))
            val completed = awaitTranslation(updated) { it.payload?.content?.raw == "platform B" }
            assertEquals(initial.sourceHash, completed.sourceHash)
            assertDisplayed(updated, "platform B")

            service.enqueueStatuses(listOf(updatedStatus))
            runCurrent()
            assertEquals(completed, currentTranslation(updated))
            assertEquals(emptyList(), requests)
        }

    @Test
    fun legacyPlatformCacheMigratesWithoutProviderCallsAndKeepsOriginalMode() =
        runTest {
            startService()
            val post = post()
            val status = save(post)
            val source = requireNotNull(post.translationPayload())
            val payload = TranslationPayload(content = "legacy platform".toUiPlainText())
            val legacy =
                DbTranslation(
                    entityType = TranslationEntityType.Status,
                    entityKey = status.id,
                    targetLanguage = Locale.language,
                    sourceHash = source.legacyPlatformSourceHash("xQt", payload),
                    status = TranslationStatus.Completed,
                    displayMode = TranslationDisplayMode.Original,
                    payload = payload,
                    updatedAt = 1,
                )
            db.translationDao().insert(legacy)
            assertDisplayed(post, "legacy platform", TranslationDisplayState.Hidden)
            service.enqueueStatuses(listOf(status))
            val migrated = awaitTranslation(post) { it.sourceHash == source.sourceHash("platform:xQt") }

            assertNotEquals(legacy.sourceHash, migrated.sourceHash)
            assertEquals(payload, migrated.payload)
            assertEquals(TranslationDisplayMode.Original, migrated.displayMode)
            assertDisplayed(post, "legacy platform", TranslationDisplayState.Hidden)
            assertEquals(emptyList(), requests)
        }

    @Test
    fun providerTranslationRemainsVisibleUntilPlatformImportCompletes() =
        runTest {
            startService()
            val original = post()
            service.enqueueStatuses(listOf(save(original)))
            awaitTranslation(original) { it.status == TranslationStatus.Completed }
            assertDisplayed(original, "source sentence (translated)")

            val platform = original.copy(content = original.content.copy(translation = "platform".toUiPlainText()))
            val status = save(platform)
            assertDisplayed(platform, "source sentence (translated)")
            service.enqueueStatuses(listOf(status))
            awaitTranslation(platform) { it.payload?.content?.raw == "platform" }
            assertDisplayed(platform, "platform")
            assertEquals(listOf(status.id), requests)
        }

    @Test
    fun lateProviderSuccessCannotReplaceCompletedPlatformTranslation() = checkLateProvider(fail = false)

    @Test
    fun lateProviderFailureCannotReplaceCompletedPlatformTranslation() = checkLateProvider(fail = true)

    private fun checkLateProvider(fail: Boolean) =
        runTest {
            val worker = CompletableDeferred<Job>()
            val release = CompletableDeferred<Unit>()
            translate = {
                worker.complete(currentCoroutineContext().job)
                release.await()
                if (fail) error("provider failed")
                translatedJson(it)
            }
            startService()
            val original = post()
            service.enqueueStatuses(listOf(save(original)))
            val job = withTimeout(5_000) { worker.await() }

            val platform = original.copy(content = original.content.copy(translation = "platform".toUiPlainText()))
            service.enqueueStatuses(listOf(save(platform)))
            val imported = awaitTranslation(platform) { it.payload?.content?.raw == "platform" }
            release.complete(Unit)
            withTimeout(5_000) { job.join() }

            assertEquals(imported, currentTranslation(platform))
            assertDisplayed(platform, "platform")
        }

    @Test
    fun queuedProviderWorkDoesNotReplacePlatformTranslationOrCallProvider() =
        runTest {
            val worker = CompletableDeferred<Job>()
            val release = CompletableDeferred<Unit>()
            translate = {
                worker.complete(currentCoroutineContext().job)
                release.await()
                translatedJson(it)
            }
            startService()
            val first = post(key = "first")
            service.enqueueStatuses(listOf(save(first)))
            val job = withTimeout(5_000) { worker.await() }
            val queued = post(key = "queued")
            service.enqueueStatuses(listOf(save(queued)))
            awaitTranslation(queued) { it.status == TranslationStatus.Pending }

            val platform = queued.copy(content = queued.content.copy(translation = "platform".toUiPlainText()))
            service.enqueueStatuses(listOf(save(platform)))
            val imported = awaitTranslation(platform) { it.payload?.content?.raw == "platform" }
            release.complete(Unit)
            withTimeout(5_000) { job.join() }
            runCurrent()

            assertEquals(imported, currentTranslation(platform))
            assertEquals(listOf(statusTranslationEntityKey(first.accountType, first.statusKey)), requests)
        }

    @Test
    fun switchingBackToCompletedTranslationReusesTheProviderResult() =
        runTest {
            startService()
            val post = post()
            val saved = save(post)
            service.enqueueStatuses(listOf(saved))
            val completed = awaitTranslation(post) { it.status == TranslationStatus.Completed }
            service.setStatusDisplayMode(post.accountType, post.statusKey, TranslationDisplayMode.Original)
            awaitTranslation(post) { it.displayMode == TranslationDisplayMode.Original }
            service.retryStatus(post.accountType, post.statusKey)
            val restored = awaitTranslation(post) { it.displayMode == TranslationDisplayMode.Translated }
            runCurrent()
            assertEquals(completed.payload, restored.payload)
            assertEquals(completed.attemptCount, restored.attemptCount)
            assertEquals(listOf(saved.id), requests)
            assertDisplayed(post, "source sentence (translated)")
        }

    @Test
    fun indexTranslateSplitsEightPostsToFitHostedGateway() =
        runTest {
            appDataStore.appSettingsStore.updateData {
                it.copy(translateConfig = it.translateConfig.copy(provider = AppSettings.TranslateConfig.Provider.IndexTranslate))
            }
            translate = { document ->
                check(document.items.size <= 4) { "Gateway timed out translating ${document.items.size} posts" }
                translatedJson(document)
            }
            startService()
            val posts = (1..8).map { post(key = "index-translate-$it") }

            service.enqueueStatuses(posts.map { save(it) })

            for (post in posts) {
                val translation =
                    awaitTranslation(post) { it.status == TranslationStatus.Completed || it.status == TranslationStatus.Failed }
                assertEquals(TranslationStatus.Completed, translation.status, translation.statusReason)
            }
        }

    @Test
    fun completedProviderWorkKeepsTheLatestShowOriginalChoice() =
        runTest {
            val worker = CompletableDeferred<Job>()
            val release = CompletableDeferred<Unit>()
            translate = {
                worker.complete(currentCoroutineContext().job)
                release.await()
                translatedJson(it)
            }
            startService()
            val post = post()
            service.enqueueStatuses(listOf(save(post)))
            val job = withTimeout(5_000) { worker.await() }
            service.setStatusDisplayMode(post.accountType, post.statusKey, TranslationDisplayMode.Original)
            awaitTranslation(post) { it.displayMode == TranslationDisplayMode.Original }
            assertDisplayed(post, null, TranslationDisplayState.Hidden)
            service.retryStatus(post.accountType, post.statusKey)
            awaitTranslation(post) { it.displayMode == TranslationDisplayMode.Translated }
            assertDisplayed(post, null, TranslationDisplayState.Translating)
            assertEquals(1, requests.size)
            service.setStatusDisplayMode(post.accountType, post.statusKey, TranslationDisplayMode.Original)
            awaitTranslation(post) { it.displayMode == TranslationDisplayMode.Original }
            release.complete(Unit)
            withTimeout(5_000) { job.join() }

            assertEquals(TranslationDisplayMode.Original, currentTranslation(post).displayMode)
            assertDisplayed(post, "source sentence (translated)", TranslationDisplayState.Hidden)
        }

    @Test
    fun editedSourceSupersedesTheInFlightProviderAttempt() =
        runTest {
            val worker = CompletableDeferred<Job>()
            val release = CompletableDeferred<Unit>()
            translate = {
                worker.complete(currentCoroutineContext().job)
                release.await()
                translatedJson(it)
            }
            startService()
            val original = post()
            service.enqueueStatuses(listOf(save(original)))
            val job = withTimeout(5_000) { worker.await() }
            val edited = post(original = "edited sentence")
            service.enqueueStatuses(listOf(save(edited)))
            val pending = awaitTranslation(edited) { it.status == TranslationStatus.Pending }
            assertEquals(requireNotNull(edited.translationPayload()).sourceHash("ai"), pending.sourceHash)
            release.complete(Unit)
            withTimeout(5_000) { job.join() }
            awaitTranslation(edited) { it.status == TranslationStatus.Completed }

            assertDisplayed(edited, "edited sentence (translated)")
            assertEquals(pending.sourceHash, currentTranslation(edited).sourceHash)
        }

    private fun TestScope.startService() {
        scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + SupervisorJob())
        val unusedAI =
            object : OnDeviceAI {
                override suspend fun isAvailable(): Boolean = false

                override suspend fun translate(
                    source: String,
                    targetLanguage: String,
                    prompt: String,
                ): String? = error("unused")

                override suspend fun tldr(
                    source: String,
                    targetLanguage: String,
                    prompt: String,
                ): String? = error("unused")
            }
        service =
            OnlinePreTranslationService(
                database = db,
                appDataStore = appDataStore,
                aiCompletionService = AiCompletionService(OpenAIService(), unusedAI),
                coroutineScope = scope,
                batchTranslator = { _, _, _, document, _, _ ->
                    requests.addAll(document.items.map { it.entityKey })
                    translate(document)
                },
            )
    }

    private fun post(
        key: String = "post",
        platformTranslation: String? = null,
        original: String = "source sentence",
    ): UiTimelineV2.Post {
        val sample = createSampleStatus(createSampleUser())
        val foreignLanguage = if (Locale.language.startsWith("en", ignoreCase = true)) "ja" else "en"
        return sample.copy(
            platformId = "xQt",
            statusKey = sample.statusKey.copy(id = key),
            sourceLanguages = persistentListOf(foreignLanguage),
            content =
                UiTranslatableText(
                    original.toUiPlainText(listOf(foreignLanguage)),
                    platformTranslation?.toUiPlainText(),
                ),
        )
    }

    private suspend fun save(post: UiTimelineV2.Post): DbStatus {
        val item = TimelinePagingMapper.toDb(post, "translation-test")
        saveToDatabase(db, listOf(item))
        return item.status.status.data
    }

    private suspend fun currentTranslation(post: UiTimelineV2.Post): DbTranslation =
        assertNotNull(
            db.translationDao().get(
                TranslationEntityType.Status,
                statusTranslationEntityKey(post.accountType, post.statusKey),
                Locale.language,
            ),
        )

    private suspend fun awaitTranslation(
        post: UiTimelineV2.Post,
        predicate: (DbTranslation) -> Boolean,
    ): DbTranslation =
        withTimeout(5_000) {
            db
                .translationDao()
                .find(
                    TranslationEntityType.Status,
                    statusTranslationEntityKey(post.accountType, post.statusKey),
                    Locale.language,
                ).filterNotNull()
                .first(predicate)
        }

    private suspend fun assertDisplayed(
        post: UiTimelineV2.Post,
        text: String?,
        state: TranslationDisplayState = TranslationDisplayState.Translated,
    ) {
        val options = TranslationSettingsSupport.displayOptions(appDataStore.appSettingsStore.data.first())
        val detailData = assertNotNull(db.statusDao().getWithReferencesSync(post.statusKey, post.accountType as DbAccountType))
        val detail = requireNotNull(TimelinePagingMapper.toUi(detailData, "detail", options).asTimelinePostItem()).displayPost
        val page =
            (
                pageLoader.load(0, 20).map { it.toUi(options) }.filterIsInstance<UiTimelineV2.TimelinePostItem>().single {
                    it.statusKey ==
                        post.statusKey
                }
            ).displayPost
        for (rendered in listOf(detail, page)) {
            assertEquals(state, rendered.translationDisplayState)
            assertEquals(text, rendered.content.translation?.raw)
        }
    }

    private fun translatedJson(document: PreTranslationBatchDocument): String =
        document
            .copy(
                items =
                    document.items.map { item ->
                        item.copy(
                            payload =
                                requireNotNull(item.payload).copy(
                                    content =
                                        item.payload.content?.let { content ->
                                            content.copy(
                                                blocks =
                                                    content.blocks.map { block ->
                                                        block.copy(
                                                            tokens =
                                                                block.tokens.map { token ->
                                                                    if (token.kind ==
                                                                        TranslationTokenKind.Translatable
                                                                    ) {
                                                                        token.copy(text = "${token.text} (translated)")
                                                                    } else {
                                                                        token
                                                                    }
                                                                },
                                                        )
                                                    },
                                            )
                                        },
                                ),
                        )
                    },
            ).encodeJson(PreTranslationBatchDocument.serializer())
}

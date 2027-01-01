package dev.dimension.flare.data.datasource.microblog

import androidx.paging.PagingSource
import androidx.room3.Room
import androidx.room3.RoomRawQuery
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import app.cash.molecule.RecompositionMode
import app.cash.molecule.moleculeFlow
import dev.dimension.flare.common.CacheState
import dev.dimension.flare.common.Locale
import dev.dimension.flare.common.OnDeviceAI
import dev.dimension.flare.common.TestFormatter
import dev.dimension.flare.createTestFileSystem
import dev.dimension.flare.createTestRootPath
import dev.dimension.flare.data.database.ReaderFirstPagingSourceDaoReturnTypeConverter
import dev.dimension.flare.data.database.app.AppDatabase
import dev.dimension.flare.data.database.cache.CacheDatabase
import dev.dimension.flare.data.database.cache.TimelineRevisionCallback
import dev.dimension.flare.data.database.cache.connect
import dev.dimension.flare.data.database.cache.mapper.saveToDatabase
import dev.dimension.flare.data.database.cache.mapper.toDbUser
import dev.dimension.flare.data.database.cache.mapper.upsertUser
import dev.dimension.flare.data.database.cache.model.DbList
import dev.dimension.flare.data.database.cache.model.DbListPaging
import dev.dimension.flare.data.database.cache.model.DbListWithContent
import dev.dimension.flare.data.database.cache.model.DbMessageItem
import dev.dimension.flare.data.database.cache.model.DbTranslation
import dev.dimension.flare.data.database.cache.model.DbUserHistory
import dev.dimension.flare.data.database.cache.model.DbUserHistoryWithUser
import dev.dimension.flare.data.database.cache.model.TranslationEntityType
import dev.dimension.flare.data.database.cache.model.TranslationPayload
import dev.dimension.flare.data.database.cache.model.TranslationStatus
import dev.dimension.flare.data.database.cache.model.sourceHash
import dev.dimension.flare.data.database.cache.model.translationEntityKey
import dev.dimension.flare.data.database.cache.model.translationPayload
import dev.dimension.flare.data.database.createDatabaseDriver
import dev.dimension.flare.data.datasource.microblog.handler.PostHandler
import dev.dimension.flare.data.datasource.microblog.handler.UserHandler
import dev.dimension.flare.data.datasource.microblog.loader.PostLoader
import dev.dimension.flare.data.datasource.microblog.loader.UserLoader
import dev.dimension.flare.data.datasource.microblog.paging.DirectMessageItemDbPageLoader
import dev.dimension.flare.data.datasource.microblog.paging.OffsetFromStartPagingKey
import dev.dimension.flare.data.datasource.microblog.paging.OffsetFromStartPagingSource
import dev.dimension.flare.data.datasource.microblog.paging.TimelineDbPageCache
import dev.dimension.flare.data.datasource.microblog.paging.TimelineDbPageLoader
import dev.dimension.flare.data.datasource.microblog.paging.TimelinePageItem
import dev.dimension.flare.data.datasource.microblog.paging.TimelinePagingMapper
import dev.dimension.flare.data.datastore.AppDataStore
import dev.dimension.flare.data.datastore.model.AppSettings
import dev.dimension.flare.data.io.OkioFileStorage
import dev.dimension.flare.data.network.ai.AiCompletionService
import dev.dimension.flare.data.network.ai.OpenAIService
import dev.dimension.flare.data.repository.AccountRepository
import dev.dimension.flare.data.repository.DraftMediaStore
import dev.dimension.flare.data.repository.DraftRepository
import dev.dimension.flare.data.repository.LocalFilterRepository
import dev.dimension.flare.data.repository.ProxyRepository
import dev.dimension.flare.data.translation.NoopPreTranslationService
import dev.dimension.flare.data.translation.OnlinePreTranslationService
import dev.dimension.flare.data.translation.PreTranslationService
import dev.dimension.flare.data.translation.aiPreTranslateConfig
import dev.dimension.flare.data.translation.cacheKey
import dev.dimension.flare.deleteTestRootPath
import dev.dimension.flare.di.startKoin
import dev.dimension.flare.di.testSingle
import dev.dimension.flare.memoryDatabaseBuilder
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.model.PlatformDataSourceContext
import dev.dimension.flare.model.PlatformRegistry
import dev.dimension.flare.model.PlatformRuntimeData
import dev.dimension.flare.model.PlatformSpec
import dev.dimension.flare.testPlatformRuntimeData
import dev.dimension.flare.ui.humanizer.PlatformFormatter
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.TranslationDisplayState
import dev.dimension.flare.ui.model.UiAccount
import dev.dimension.flare.ui.model.UiDMItem
import dev.dimension.flare.ui.model.UiHandle
import dev.dimension.flare.ui.model.UiList
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiState
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.UiTranslatableText
import dev.dimension.flare.ui.presenter.home.ActiveAccountKeyPresenter
import dev.dimension.flare.ui.render.toUi
import dev.dimension.flare.ui.render.toUiPlainText
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class ColdStartWriterIsolationTest {
    @Test
    fun userHandlerEmitsCachedProfileWhileWriterIsHeldAndReceivesLaterUpdates() =
        runBlocking {
            for (autoTranslate in listOf(false, true)) {
                val root = createTestRootPath()
                val dbPath = Files.createTempFile("flare-user-cold-start", ".db")
                val db =
                    Room
                        .databaseBuilder<CacheDatabase>(name = dbPath.toString())
                        .addCallback(TimelineRevisionCallback)
                        .setDriver(BundledSQLiteDriver())
                        .setQueryCoroutineContext(Dispatchers.IO)
                        .build()
                val appDataStore = AppDataStore(OkioFileStorage(createTestFileSystem(), root))
                val releaseWriter = CompletableDeferred<Unit>()
                try {
                    if (autoTranslate) {
                        appDataStore.appSettingsStore.updateData {
                            it.copy(
                                language = Locale.language,
                                translateConfig = aiPreTranslateConfig(),
                            )
                        }
                    }
                    val cached =
                        createProfile(
                            id = "alice",
                            host = "test.social",
                            bio = "Original bio",
                        )
                    db.upsertUser(cached.toDbUser())
                    if (autoTranslate) {
                        val providerKey =
                            AppSettings.TranslateConfig.Provider.AI
                                .cacheKey()
                        db.translationDao().insert(
                            DbTranslation(
                                entityType = TranslationEntityType.Profile,
                                entityKey = cached.translationEntityKey(),
                                targetLanguage = Locale.language,
                                sourceHash = cached.translationPayload().sourceHash(providerKey),
                                status = TranslationStatus.Completed,
                                payload = TranslationPayload(description = "Translated bio".toUiPlainText()),
                                updatedAt = 1L,
                            ),
                        )
                    }
                    // Warm reader connection so schema open is not measured as contention.
                    assertNotNull(db.userDao().getByKey(cached.key))

                    startKoin {
                        modules(
                            module {
                                testSingle { db }
                                testSingle { appDataStore }
                                testSingle<PreTranslationService> { NoopPreTranslationService }
                                testSingle<PlatformFormatter> { TestFormatter() }
                            },
                        )
                    }

                    val writerEntered = CompletableDeferred<Unit>()
                    val writerJob =
                        launch(Dispatchers.IO) {
                            db.connect {
                                writerEntered.complete(Unit)
                                releaseWriter.await()
                            }
                        }
                    try {
                        writerEntered.await()

                        val handler =
                            UserHandler(
                                host = "test.social",
                                loader =
                                    object : UserLoader {
                                        override suspend fun userByHandleAndHost(uiHandle: UiHandle): UiProfile = error("unused")

                                        override suspend fun userById(id: String): UiProfile = error("unused")
                                    },
                            )
                        val updates = Channel<UiProfile>(Channel.UNLIMITED)
                        val collector =
                            launch(Dispatchers.IO) {
                                handler
                                    .userById("alice")
                                    .data
                                    .filterIsInstance<CacheState.Success<UiProfile>>()
                                    .collect { updates.send(it.data) }
                            }
                        try {
                            val first =
                                withTimeoutOrNull(1_000) {
                                    updates.receive()
                                }
                            assertNotNull(
                                first,
                                "Cached active user profile must emit on a reader without waiting for cache.db writer (autoTranslate=$autoTranslate)",
                            )
                            assertEquals(cached.key, first.key)
                            assertEquals("Original bio", first.description?.raw)
                            assertEquals(
                                if (autoTranslate) "Translated bio" else null,
                                first.descriptionTranslation?.raw,
                            )
                            assertEquals(
                                if (autoTranslate) TranslationDisplayState.Translated else TranslationDisplayState.Hidden,
                                first.translationDisplayState,
                            )

                            releaseWriter.complete(Unit)
                            writerJob.join()

                            val updated = cached.copy(nameInternal = "Alice Updated".toUiPlainText())
                            db.upsertUser(updated.toDbUser())
                            val live =
                                withTimeoutOrNull(2_000) {
                                    updates.receiveAsFlow().first { it.name.raw == "Alice Updated" }
                                }
                            assertNotNull(live, "UserHandler must still observe live Room updates once writer is released")
                        } finally {
                            collector.cancelAndJoin()
                        }
                    } finally {
                        releaseWriter.complete(Unit)
                        writerJob.join()
                    }
                } finally {
                    releaseWriter.complete(Unit)
                    stopKoin()
                    db.close()
                    deleteDatabaseFiles(dbPath)
                    deleteTestRootPath(root)
                }
            }
        }

    @Test
    fun preTranslationStartupCleanupSkipsWriterWhenNoStaleRowsAndDefersWhenConfigured() =
        runBlocking {
            val root = createTestRootPath()
            val dbPath = Files.createTempFile("flare-pretranslate-cold-start", ".db")
            val updateCount = AtomicInteger(0)
            val trackingDriver =
                object : SQLiteDriver by BundledSQLiteDriver() {
                    private val delegate = BundledSQLiteDriver()

                    override fun open(fileName: String): SQLiteConnection {
                        val connection = delegate.open(fileName)
                        return object : SQLiteConnection by connection {
                            override fun prepare(sql: String): SQLiteStatement {
                                if (sql.trimStart().startsWith("UPDATE DbTranslation", ignoreCase = true)) {
                                    updateCount.incrementAndGet()
                                }
                                return connection.prepare(sql)
                            }
                        }
                    }
                }
            val db =
                Room
                    .databaseBuilder<CacheDatabase>(name = dbPath.toString())
                    .setDriver(trackingDriver)
                    .setQueryCoroutineContext(Dispatchers.IO)
                    .build()
            val appDataStore = AppDataStore(OkioFileStorage(createTestFileSystem(), root))
            val aiCompletionService = AiCompletionService(OpenAIService(), NoopOnDeviceAI)
            val scope1 = CoroutineScope(Dispatchers.IO + SupervisorJob())
            val scope2 = CoroutineScope(Dispatchers.IO + SupervisorJob())
            try {
                // Case 1: Clean DB (no stale rows) -> zero UPDATE statements even with zero delay.
                db.translationDao().hasStaleInFlight(staleBefore = 1L)
                updateCount.set(0)
                OnlinePreTranslationService(
                    database = db,
                    appDataStore = appDataStore,
                    aiCompletionService = aiCompletionService,
                    coroutineScope = scope1,
                    startupCleanupDelay = Duration.ZERO,
                )
                delay(150)
                assertEquals(0, updateCount.get(), "Startup cleanup must not issue UPDATE when no stale in-flight rows exist")

                // Case 2: Stale row exists with configured delay -> must not update immediately, then cleans up after delay.
                db.translationDao().insert(
                    DbTranslation(
                        entityType = TranslationEntityType.Status,
                        entityKey = "status:stale-1",
                        targetLanguage = Locale.language,
                        sourceHash = "hash",
                        status = TranslationStatus.Translating,
                        updatedAt = 1L,
                    ),
                )
                updateCount.set(0)
                OnlinePreTranslationService(
                    database = db,
                    appDataStore = appDataStore,
                    aiCompletionService = aiCompletionService,
                    coroutineScope = scope2,
                    startupCleanupDelay = 250.milliseconds,
                )
                delay(80)
                assertEquals(0, updateCount.get(), "Deferred startup cleanup must not touch writer during cold-start window")
                assertEquals(
                    TranslationStatus.Translating,
                    db.translationDao().get(TranslationEntityType.Status, "status:stale-1", Locale.language)?.status,
                )

                val cleaned =
                    withTimeout(2_000) {
                        while (true) {
                            val row = db.translationDao().get(TranslationEntityType.Status, "status:stale-1", Locale.language)
                            if (row?.status == TranslationStatus.Failed) {
                                return@withTimeout row
                            }
                            delay(30)
                        }
                        @Suppress("UNREACHABLE_CODE")
                        error("unreachable")
                    }
                assertEquals("stale_in_flight", cleaned.statusReason)
                assertEquals(1, updateCount.get())
            } finally {
                scope1.cancel()
                scope2.cancel()
                db.close()
                deleteDatabaseFiles(dbPath)
                deleteTestRootPath(root)
            }
        }

    @Test
    fun activeAccountKeyPresenterResolvesActiveAndGuestWithoutCreatingAccountServices() =
        runBlocking {
            val main = Executors.newSingleThreadExecutor { Thread(it, "active-account-key-test") }.asCoroutineDispatcher()
            Dispatchers.setMain(main)
            val root = createTestRootPath()
            val storage = OkioFileStorage(createTestFileSystem(), root)
            val app = Room.memoryDatabaseBuilder<AppDatabase>().setDriver(createDatabaseDriver()).build()
            val cache = Room.memoryDatabaseBuilder<CacheDatabase>().setDriver(createDatabaseDriver()).build()
            val scope = CoroutineScope(main + SupervisorJob())
            val dataSourceCreations = AtomicInteger(0)
            val accountKey = MicroBlogKey("alice", "coldstart.example")
            val platformId = "ColdStartTestPlatform"
            try {
                val registry =
                    PlatformRegistry(
                        PlatformRuntimeData(
                            platformSpecs = testPlatformRuntimeData().platformSpecs,
                            extraTimelineSpecs = emptyList(),
                        ),
                    )
                registry.replaceExternal(
                    platformId,
                    object : PlatformSpec by registry.defaultGuest {
                        override val platformId: String = platformId
                        override val isDefaultGuest: Boolean = false

                        override fun createDataSource(context: PlatformDataSourceContext): MicroblogDataSource {
                            dataSourceCreations.incrementAndGet()
                            return object : MicroblogDataSource by UnavailableMicroblogDataSource {}
                        }
                    },
                )
                val accountRepository =
                    AccountRepository(
                        appDatabase = app,
                        coroutineScope = scope,
                        appDataStore = AppDataStore(storage),
                        cacheDatabase = cache,
                        proxyRepository = ProxyRepository(storage),
                        platformRegistry = registry,
                        draftRepository = DraftRepository(app, DraftMediaStore(storage)),
                    )
                accountRepository.addAccount(UiAccount(accountKey, platformId), "credential")
                startKoin {
                    modules(
                        module {
                            testSingle { accountRepository }
                        },
                    )
                }

                withContext(main) {
                    val presenter = ActiveAccountKeyPresenter()
                    val keys = Channel<String>(Channel.UNLIMITED)
                    val job =
                        launch {
                            moleculeFlow(RecompositionMode.Immediate) {
                                presenter.body().accountKey
                            }.collect { keys.send(it) }
                        }
                    try {
                        val activeKey =
                            withTimeout(3_000) {
                                keys.receiveAsFlow().first { it == accountKey.toString() }
                            }
                        assertEquals(accountKey.toString(), activeKey)
                        assertEquals(
                            0,
                            dataSourceCreations.get(),
                            "ActiveAccountKeyPresenter must not instantiate account data sources or profile flows",
                        )

                        // Transient platform unload must keep the last resolved key rather than flashing guest.
                        registry.replaceExternal(platformId, null)
                        delay(50)
                        assertEquals(null, keys.tryReceive().getOrNull()?.takeIf { it == "guest" })

                        accountRepository.delete(accountKey)
                        val guestKey =
                            withTimeout(3_000) {
                                keys.receiveAsFlow().first { it == "guest" }
                            }
                        assertEquals("guest", guestKey)
                        assertEquals(0, dataSourceCreations.get())
                    } finally {
                        job.cancelAndJoin()
                    }
                }
            } finally {
                stopKoin()
                scope.cancel()
                app.close()
                cache.close()
                deleteTestRootPath(root)
                Dispatchers.resetMain()
                main.close()
            }
        }

    @Test
    fun roomPagingSourceFirstLoadDoesNotWaitForHeldWriterAndReconcilesConcurrentWrites() =
        runBlocking {
            val dbPath = Files.createTempFile("flare-room-paging-writer", ".db")
            val db =
                Room
                    .databaseBuilder<CacheDatabase>(name = dbPath.toString())
                    .setDriver(BundledSQLiteDriver())
                    .setQueryCoroutineContext(Dispatchers.IO)
                    .build()
            try {
                db.connect {
                    (1..5).forEach { i ->
                        val profile = createProfile(id = "user-$i", host = "test.social", bio = "Bio $i")
                        db.userDao().insert(profile.toDbUser())
                        db.userDao().insertHistory(
                            DbUserHistory(
                                userKey = profile.key,
                                accountType = AccountType.Guest,
                                lastVisit = i.toLong() * 100L,
                            ),
                        )
                    }
                }
                assertEquals(5, db.userDao().getUserHistory(10).size)

                // Case 1: Unrelated held writer must not block initial load or append/prepend pagination.
                val enteredQuiet = CompletableDeferred<Unit>()
                val releaseQuiet = CompletableDeferred<Unit>()
                val quietWriter =
                    launch(Dispatchers.IO) {
                        db.connect {
                            enteredQuiet.complete(Unit)
                            releaseQuiet.await()
                        }
                    }
                enteredQuiet.await()
                val quietSource = db.userDao().getUserHistory()
                try {
                    val refresh =
                        withTimeoutOrNull(1_000) {
                            quietSource.load(PagingSource.LoadParams.Refresh(key = null, loadSize = 2, placeholdersEnabled = false))
                        }
                    val firstPage = assertIs<PagingSource.LoadResult.Page<Int, DbUserHistoryWithUser>>(refresh)
                    assertEquals(listOf("user-5", "user-4"), firstPage.data.map { it.user.userKey.id })
                    assertEquals(0, firstPage.itemsBefore)
                    assertEquals(3, firstPage.itemsAfter)
                    assertEquals(2, firstPage.nextKey)

                    val append =
                        withTimeoutOrNull(1_000) {
                            quietSource.load(PagingSource.LoadParams.Append(key = 2, loadSize = 2, placeholdersEnabled = false))
                        }
                    val secondPage = assertIs<PagingSource.LoadResult.Page<Int, DbUserHistoryWithUser>>(append)
                    assertEquals(listOf("user-3", "user-2"), secondPage.data.map { it.user.userKey.id })
                    assertEquals(2, secondPage.prevKey)
                    assertEquals(4, secondPage.nextKey)

                    // Tail refresh near end must clamp offset to itemCount - loadSize (5 - 2 = 3), returning a full page.
                    val tailRefresh =
                        withTimeoutOrNull(1_000) {
                            quietSource.load(PagingSource.LoadParams.Refresh(key = 4, loadSize = 2, placeholdersEnabled = false))
                        }
                    val tailPage = assertIs<PagingSource.LoadResult.Page<Int, DbUserHistoryWithUser>>(tailRefresh)
                    assertEquals(listOf("user-2", "user-1"), tailPage.data.map { it.user.userKey.id })
                    assertEquals(3, tailPage.itemsBefore)
                    assertEquals(0, tailPage.itemsAfter)
                    assertEquals(3, tailPage.prevKey)
                    assertEquals(null, tailPage.nextKey)

                    releaseQuiet.complete(Unit)
                    quietWriter.join()
                    delay(150)
                    assertFalse(quietSource.invalid, "No-op writer must not spuriously invalidate Room PagingSource")
                } finally {
                    releaseQuiet.complete(Unit)
                    quietWriter.join()
                    quietSource.invalidate()
                }

                // Case 2: Concurrent write committed before syncTriggers() completes must trigger reconciliation invalidation.
                val enteredMutating = CompletableDeferred<Unit>()
                val commitWrite = CompletableDeferred<Unit>()
                val mutatingWriter =
                    launch(Dispatchers.IO) {
                        db.connect {
                            enteredMutating.complete(Unit)
                            commitWrite.await()
                            val newest = createProfile(id = "user-99", host = "test.social", bio = "Newest")
                            db.userDao().insert(newest.toDbUser())
                            db.userDao().insertHistory(
                                DbUserHistory(
                                    userKey = newest.key,
                                    accountType = AccountType.Guest,
                                    lastVisit = 99_999L,
                                ),
                            )
                        }
                    }
                enteredMutating.await()
                val invalidated = CompletableDeferred<Unit>()
                val racingSource = db.userDao().getUserHistory()
                racingSource.registerInvalidatedCallback { invalidated.complete(Unit) }
                try {
                    val page =
                        withTimeoutOrNull(1_000) {
                            racingSource.load(PagingSource.LoadParams.Refresh(key = null, loadSize = 2, placeholdersEnabled = false))
                        }
                    val loaded = assertIs<PagingSource.LoadResult.Page<Int, DbUserHistoryWithUser>>(page)
                    val firstHistoryUser = loaded.data.first().user
                    assertEquals("user-5", firstHistoryUser.userKey.id)

                    commitWrite.complete(Unit)
                    mutatingWriter.join()
                    assertNotNull(
                        withTimeoutOrNull(2_000) { invalidated.await() },
                        "Room PagingSource must reconcile and invalidate after a write committed before syncTriggers()",
                    )
                } finally {
                    commitWrite.complete(Unit)
                    mutatingWriter.join()
                    racingSource.invalidate()
                }
            } finally {
                db.close()
                deleteDatabaseFiles(dbPath)
            }
        }

    @Test
    fun roomPagingSourcePreservesInvalidationReceivedDuringInitialReadWhenTriggersReady(): Unit =
        runBlocking {
            val dbPath = Files.createTempFile("flare-room-paging-initial-race", ".db")
            val db =
                Room
                    .databaseBuilder<CacheDatabase>(name = dbPath.toString())
                    .setDriver(BundledSQLiteDriver())
                    .setQueryCoroutineContext(Dispatchers.IO)
                    .build()
            try {
                db.connect {
                    (1..3).forEach { i ->
                        val profile = createProfile(id = "user-$i", host = "test.social", bio = "Bio $i")
                        db.userDao().insert(profile.toDbUser())
                        db.userDao().insertHistory(
                            DbUserHistory(
                                userKey = profile.key,
                                accountType = AccountType.Guest,
                                lastVisit = i.toLong() * 100L,
                            ),
                        )
                    }
                }
                assertEquals(3, db.userDao().getUserHistory(10).size)

                val attempt = AtomicInteger(0)
                val enteredInitialRead = CompletableDeferred<Unit>()
                val allowInitialReadFinish = CompletableDeferred<Unit>()
                val invalidated = CompletableDeferred<Unit>()
                val source =
                    ReaderFirstPagingSourceDaoReturnTypeConverter().convert<String>(
                        database = db,
                        tableNames = arrayOf("DbUserHistory", "DbUser"),
                        roomRawQuery = RoomRawQuery("SELECT userKey FROM DbUserHistory ORDER BY lastVisit DESC"),
                        executeAndConvert = {
                            if (attempt.incrementAndGet() == 1) {
                                error("transient initial failure")
                            }
                            enteredInitialRead.complete(Unit)
                            allowInitialReadFinish.await()
                            listOf("snapshot-v1")
                        },
                    )
                source.registerInvalidatedCallback { invalidated.complete(Unit) }
                try {
                    // Attempt 1 starts the observer and fails transiently before itemCount is initialized,
                    // leaving trigger registration ready before Attempt 2 begins the initial read.
                    val firstAttempt =
                        source.load(PagingSource.LoadParams.Refresh(key = null, loadSize = 2, placeholdersEnabled = false))
                    assertIs<PagingSource.LoadResult.Error<Int, String>>(firstAttempt)
                    delay(200)

                    val loadJob =
                        async(Dispatchers.IO) {
                            source.load(PagingSource.LoadParams.Refresh(key = null, loadSize = 2, placeholdersEnabled = false))
                        }
                    assertNotNull(withTimeoutOrNull(2_000) { enteredInitialRead.await() })

                    // Commit a write while the initial read transaction still holds the older snapshot.
                    db.connect {
                        val newest = createProfile(id = "user-99", host = "test.social", bio = "Newest")
                        db.userDao().insert(newest.toDbUser())
                        db.userDao().insertHistory(
                            DbUserHistory(
                                userKey = newest.key,
                                accountType = AccountType.Guest,
                                lastVisit = 99_999L,
                            ),
                        )
                    }
                    // Give InvalidationTracker time to fire while the initial read is still in progress.
                    delay(200)
                    allowInitialReadFinish.complete(Unit)
                    val secondAttempt = loadJob.await()

                    assertNotNull(
                        withTimeoutOrNull(2_000) { invalidated.await() },
                        "Invalidation received during the initial read must not be dropped when triggers are already ready",
                    )
                    assertTrue(source.invalid)
                    assertIs<PagingSource.LoadResult.Invalid<Int, String>>(secondAttempt)
                } finally {
                    allowInitialReadFinish.complete(Unit)
                    source.invalidate()
                }
            } finally {
                db.close()
                deleteDatabaseFiles(dbPath)
            }
        }

    @Test
    fun directMessagePagingSourceDoesNotWaitForHeldWriterAndReconcilesConcurrentWrites() =
        runBlocking {
            val dbPath = Files.createTempFile("flare-dm-paging-writer", ".db")
            val db =
                Room
                    .databaseBuilder<CacheDatabase>(name = dbPath.toString())
                    .setDriver(BundledSQLiteDriver())
                    .setQueryCoroutineContext(Dispatchers.IO)
                    .build()
            val roomKey = MicroBlogKey("room-1", "test.social")
            val sender = createProfile(id = "alice", host = "test.social", bio = "Bio")
            try {
                db.messageDao().insertMessages(
                    listOf(
                        createDbMessage(roomKey = roomKey, sender = sender, id = "msg-1", timestamp = 100L),
                        createDbMessage(roomKey = roomKey, sender = sender, id = "msg-2", timestamp = 200L),
                    ),
                )
                assertEquals(2, db.messageDao().getRoomMessagesPage(roomKey, 0, 20).size)

                val enteredQuiet = CompletableDeferred<Unit>()
                val releaseQuiet = CompletableDeferred<Unit>()
                val quietWriter =
                    launch(Dispatchers.IO) {
                        db.connect {
                            enteredQuiet.complete(Unit)
                            releaseQuiet.await()
                        }
                    }
                enteredQuiet.await()
                val quietSource = OffsetFromStartPagingSource(DirectMessageItemDbPageLoader(db, roomKey))
                try {
                    val result =
                        withTimeoutOrNull(1_000) {
                            quietSource.load(PagingSource.LoadParams.Refresh(key = null, loadSize = 20, placeholdersEnabled = false))
                        }
                    val page = assertIs<PagingSource.LoadResult.Page<OffsetFromStartPagingKey, DbMessageItem>>(result)
                    assertEquals(listOf("msg-2", "msg-1"), page.data.map { it.messageKey.id })
                    releaseQuiet.complete(Unit)
                    quietWriter.join()
                    delay(150)
                    assertFalse(quietSource.invalid, "No-op writer must not spuriously invalidate DM PagingSource")
                } finally {
                    releaseQuiet.complete(Unit)
                    quietWriter.join()
                    quietSource.invalidate()
                }

                val enteredMutating = CompletableDeferred<Unit>()
                val commitWrite = CompletableDeferred<Unit>()
                val mutatingWriter =
                    launch(Dispatchers.IO) {
                        db.connect {
                            enteredMutating.complete(Unit)
                            commitWrite.await()
                            db.messageDao().insertMessages(
                                listOf(createDbMessage(roomKey = roomKey, sender = sender, id = "msg-3", timestamp = 300L)),
                            )
                        }
                    }
                enteredMutating.await()
                val invalidated = CompletableDeferred<Unit>()
                val racingSource = OffsetFromStartPagingSource(DirectMessageItemDbPageLoader(db, roomKey))
                racingSource.registerInvalidatedCallback { invalidated.complete(Unit) }
                try {
                    val result =
                        withTimeoutOrNull(1_000) {
                            racingSource.load(PagingSource.LoadParams.Refresh(key = null, loadSize = 20, placeholdersEnabled = false))
                        }
                    val page = assertIs<PagingSource.LoadResult.Page<OffsetFromStartPagingKey, DbMessageItem>>(result)
                    val firstMessage = page.data.first()
                    assertEquals("msg-2", firstMessage.messageKey.id)

                    commitWrite.complete(Unit)
                    mutatingWriter.join()
                    assertNotNull(
                        withTimeoutOrNull(2_000) { invalidated.await() },
                        "DM PagingSource must reconcile and invalidate after concurrent message insert",
                    )
                } finally {
                    commitWrite.complete(Unit)
                    mutatingWriter.join()
                    racingSource.invalidate()
                }
            } finally {
                db.close()
                deleteDatabaseFiles(dbPath)
            }
        }

    @Test
    fun postHandlerEmitsCachedPostWhileWriterIsHeldAndReceivesLaterUpdates(): Unit =
        runBlocking {
            val root = createTestRootPath()
            val dbPath = Files.createTempFile("flare-post-handler-writer", ".db")
            val db =
                Room
                    .databaseBuilder<CacheDatabase>(name = dbPath.toString())
                    .addCallback(TimelineRevisionCallback)
                    .setDriver(BundledSQLiteDriver())
                    .setQueryCoroutineContext(Dispatchers.IO)
                    .build()
            val appDataStore = AppDataStore(OkioFileStorage(createTestFileSystem(), root))
            val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
            val releaseWriter = CompletableDeferred<Unit>()
            try {
                val statusKey = MicroBlogKey("post-1", "test.social")
                val cachedPost = createPost(statusKey = statusKey, text = "Cached post text")
                db.connect {
                    saveToDatabase(db, listOf(TimelinePagingMapper.toDb(cachedPost, "post_only_$statusKey")))
                }
                assertNotNull(db.statusDao().getWithReferencesSync(statusKey, AccountType.Guest))

                startKoin {
                    modules(
                        module {
                            testSingle { db }
                            testSingle { appDataStore }
                            testSingle<CoroutineScope> { scope }
                            testSingle<PreTranslationService> { NoopPreTranslationService }
                            testSingle<PlatformFormatter> { TestFormatter() }
                        },
                    )
                }

                val writerEntered = CompletableDeferred<Unit>()
                val writerJob =
                    launch(Dispatchers.IO) {
                        db.connect {
                            writerEntered.complete(Unit)
                            releaseWriter.await()
                        }
                    }
                try {
                    writerEntered.await()

                    val handler =
                        PostHandler(
                            accountType = AccountType.Guest,
                            loader =
                                object : PostLoader {
                                    override suspend fun status(statusKey: MicroBlogKey): UiTimelineV2 = error("unused")

                                    override suspend fun deleteStatus(statusKey: MicroBlogKey) = error("unused")
                                },
                        )
                    val updates = Channel<UiTimelineV2>(Channel.UNLIMITED)
                    val collector =
                        launch(Dispatchers.IO) {
                            handler
                                .post(statusKey)
                                .data
                                .filterIsInstance<CacheState.Success<UiTimelineV2>>()
                                .collect { updates.send(it.data) }
                        }
                    try {
                        val first = withTimeoutOrNull(1_000) { updates.receive() }
                        assertNotNull(first, "PostHandler must emit cached post on a reader while cache.db writer is held")
                        val firstPost = assertIs<UiTimelineV2.TimelinePostItem>(first).post
                        assertEquals("Cached post text", firstPost.content.original.raw)

                        releaseWriter.complete(Unit)
                        writerJob.join()

                        val updatedPost = createPost(statusKey = statusKey, text = "Updated post text")
                        db.statusDao().update(statusKey, AccountType.Guest, updatedPost, updatedPost.renderHash, updatedPost.searchText)
                        val live =
                            withTimeoutOrNull(2_000) {
                                updates.receiveAsFlow().first {
                                    val post = (it as UiTimelineV2.TimelinePostItem).post
                                    post.content.original.raw == "Updated post text"
                                }
                            }
                        assertNotNull(live, "PostHandler must still observe live Room updates once writer is released")
                    } finally {
                        collector.cancelAndJoin()
                    }
                } finally {
                    releaseWriter.complete(Unit)
                    writerJob.join()
                }
            } finally {
                releaseWriter.complete(Unit)
                stopKoin()
                scope.cancel()
                db.close()
                deleteDatabaseFiles(dbPath)
                deleteTestRootPath(root)
            }
        }

    @Test
    fun accountRepositoryActiveAccountAndServiceLoadDoNotWaitForAppDbWriter(): Unit =
        runBlocking {
            val root = createTestRootPath()
            val appPath = Files.createTempFile("flare-app-db-writer", ".db")
            val storage = OkioFileStorage(createTestFileSystem(), root)
            val appDb =
                Room
                    .databaseBuilder<AppDatabase>(name = appPath.toString())
                    .setDriver(BundledSQLiteDriver())
                    .setQueryCoroutineContext(Dispatchers.IO)
                    .build()
            val cacheDb = Room.memoryDatabaseBuilder<CacheDatabase>().setDriver(createDatabaseDriver()).build()
            val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
            val releaseWriter = CompletableDeferred<Unit>()
            val accountKey = MicroBlogKey("alice", "coldstart.example")
            val platformId = "AppDbReaderTestPlatform"
            try {
                val registry =
                    PlatformRegistry(
                        PlatformRuntimeData(
                            platformSpecs = testPlatformRuntimeData().platformSpecs,
                            extraTimelineSpecs = emptyList(),
                        ),
                    )
                registry.replaceExternal(
                    platformId,
                    object : PlatformSpec by registry.defaultGuest {
                        override val platformId: String = platformId
                        override val isDefaultGuest: Boolean = false

                        override fun prepareCredential(credentialJson: String): String =
                            if (credentialJson == "\"legacy\"") "\"migrated\"" else credentialJson

                        override fun createDataSource(context: PlatformDataSourceContext): MicroblogDataSource =
                            object : MicroblogDataSource by UnavailableMicroblogDataSource {}
                    },
                )
                val accountRepository =
                    AccountRepository(
                        appDatabase = appDb,
                        coroutineScope = scope,
                        appDataStore = AppDataStore(storage),
                        cacheDatabase = cacheDb,
                        proxyRepository = ProxyRepository(storage),
                        platformRegistry = registry,
                        draftRepository = DraftRepository(appDb, DraftMediaStore(storage)),
                    )
                val localFilterRepository = LocalFilterRepository(appDb, scope)
                val account = UiAccount(accountKey, platformId)
                val migratingKey = MicroBlogKey("migrating", "coldstart.example")
                val migratingAccount = UiAccount(migratingKey, platformId)
                accountRepository.addAccount(account, "credential")
                accountRepository.addAccount(migratingAccount, "legacy")
                assertNotNull(appDb.accountDao().getAccount(accountKey))

                val writerEntered = CompletableDeferred<Unit>()
                val writerJob =
                    launch(Dispatchers.IO) {
                        appDb.connect {
                            writerEntered.complete(Unit)
                            releaseWriter.await()
                        }
                    }
                try {
                    writerEntered.await()

                    val active =
                        withTimeoutOrNull(1_000) {
                            accountRepository.activeAccount.first { it is UiState.Success }
                        }
                    assertNotNull(active, "activeAccount must emit on a reader while app.db writer is held")

                    val byFlow =
                        withTimeoutOrNull(1_000) {
                            accountRepository.getFlow(accountKey).first { it is UiState.Success }
                        }
                    assertEquals(accountKey, assertIs<UiState.Success<UiAccount>>(byFlow).data.accountKey)

                    val found = withTimeoutOrNull(1_000) { accountRepository.find(accountKey) }
                    assertEquals(accountKey, found?.accountKey)

                    val all =
                        withTimeoutOrNull(1_000) {
                            accountRepository.allAccounts.first { it.isNotEmpty() }
                        }
                    assertNotNull(all, "allAccounts must emit on a reader while app.db writer is held")

                    val filters =
                        withTimeoutOrNull(1_000) {
                            localFilterRepository.getFlow(forTimeline = true).first()
                        }
                    assertNotNull(filters, "LocalFilterRepository.getFlow must emit on a reader while app.db writer is held")

                    // Account A migrating credentials waits on app.db writer, but must NOT stall account B's reader path.
                    val migratingJob = launch(Dispatchers.IO) { accountRepository.getOrCreateAccountService(migratingAccount) }
                    delay(50)
                    val service =
                        withTimeoutOrNull(1_000) {
                            accountRepository.getOrCreateAccountService(account)
                        }
                    assertNotNull(
                        service,
                        "getOrCreateAccountService must read unchanged credentials on a reader even while another account waits on app.db writer",
                    )

                    releaseWriter.complete(Unit)
                    writerJob.join()
                    migratingJob.join()

                    val secondKey = MicroBlogKey("bob", "coldstart.example")
                    accountRepository.addAccount(UiAccount(secondKey, platformId), "credential-2")
                    val updatedAll =
                        withTimeoutOrNull(2_000) {
                            accountRepository.allAccounts.first { list -> list.any { it.accountKey == secondKey } }
                        }
                    assertNotNull(updatedAll, "allAccounts must still observe live updates after app.db writer releases")
                } finally {
                    releaseWriter.complete(Unit)
                    writerJob.join()
                }
            } finally {
                releaseWriter.complete(Unit)
                scope.cancel()
                appDb.close()
                cacheDb.close()
                deleteDatabaseFiles(appPath)
                deleteTestRootPath(root)
            }
        }

    @Test
    fun readerFirstPagingSourcesInvalidateSynchronouslyOnUnconfinedDatabase(): Unit =
        runTest {
            val db =
                Room
                    .memoryDatabaseBuilder<CacheDatabase>()
                    .setDriver(createDatabaseDriver())
                    .setQueryCoroutineContext(Dispatchers.Unconfined)
                    .build()
            try {
                val accountType = AccountType.Specific(MicroBlogKey("alice", "test.social"))
                val listPagingKey = "unconfined-lists"
                val listSource = db.listDao().getPagingSource(listPagingKey)
                val initialLists =
                    listSource.load(PagingSource.LoadParams.Refresh(key = null, loadSize = 10, placeholdersEnabled = false))
                val initialListPage = assertIs<PagingSource.LoadResult.Page<Int, DbListWithContent>>(initialLists)
                assertTrue(initialListPage.data.isEmpty())

                val listKey = MicroBlogKey("list-1", "test.social")
                db.connect {
                    db.listDao().insertAllList(
                        listOf(
                            DbList(
                                listKey = listKey,
                                accountType = accountType,
                                content = DbList.ListContent(UiList.List(id = "list-1", title = "First")),
                            ),
                        ),
                    )
                    db.listDao().insertAllPaging(
                        listOf(
                            DbListPaging(
                                accountType = accountType,
                                pagingKey = listPagingKey,
                                listKey = listKey,
                            ),
                        ),
                    )
                }
                assertTrue(
                    listSource.invalid,
                    "ReaderFirstLimitOffsetPagingSource must invalidate synchronously on an Unconfined DB without racing IO threads",
                )

                val roomKey = MicroBlogKey("room-unconfined", "test.social")
                val sender = createProfile(id = "alice", host = "test.social", bio = "Bio")
                val dmSource = OffsetFromStartPagingSource(DirectMessageItemDbPageLoader(db, roomKey))
                val initialMessages =
                    dmSource.load(PagingSource.LoadParams.Refresh(key = null, loadSize = 10, placeholdersEnabled = false))
                val initialMessagePage =
                    assertIs<PagingSource.LoadResult.Page<OffsetFromStartPagingKey, DbMessageItem>>(initialMessages)
                assertTrue(initialMessagePage.data.isEmpty())

                db.messageDao().insertMessages(
                    listOf(createDbMessage(roomKey = roomKey, sender = sender, id = "msg-1", timestamp = 100L)),
                )
                assertTrue(
                    dmSource.invalid,
                    "ReaderFirstTableDbPageLoader must invalidate synchronously on an Unconfined DB without racing IO threads",
                )

                val timelinePagingKey = "unconfined-timeline"
                val timelineSource =
                    OffsetFromStartPagingSource(TimelineDbPageLoader(db, timelinePagingKey, TimelineDbPageCache()))
                val initialTimeline =
                    timelineSource.load(PagingSource.LoadParams.Refresh(key = null, loadSize = 10, placeholdersEnabled = false))
                val initialTimelinePage =
                    assertIs<PagingSource.LoadResult.Page<OffsetFromStartPagingKey, TimelinePageItem>>(initialTimeline)
                assertTrue(initialTimelinePage.data.isEmpty())

                val post = createPost(statusKey = MicroBlogKey("post-unconfined-1", "test.social"), text = "Hello")
                db.connect {
                    saveToDatabase(db, listOf(TimelinePagingMapper.toDb(post, timelinePagingKey)))
                }
                assertTrue(
                    timelineSource.invalid,
                    "TimelineDbPageLoader must invalidate synchronously on an Unconfined DB without racing IO threads",
                )
            } finally {
                db.close()
            }
        }

    private suspend fun deleteDatabaseFiles(dbPath: Path) {
        val files = listOf("", "-wal", "-shm").map { dbPath.resolveSibling(dbPath.fileName.toString() + it) }
        repeat(10) { attempt ->
            var locked = false
            for (file in files) {
                try {
                    Files.deleteIfExists(file)
                } catch (_: FileSystemException) {
                    locked = true
                }
            }
            if (!locked) return
            delay((attempt + 1) * 20L)
        }
        files.forEach { file ->
            runCatching { Files.deleteIfExists(file) }
                .onFailure { file.toFile().deleteOnExit() }
        }
    }

    private fun createPost(
        statusKey: MicroBlogKey,
        text: String,
    ): UiTimelineV2.Post =
        UiTimelineV2.Post(
            platformId = "Mastodon",
            images = persistentListOf(),
            sensitive = false,
            contentWarning = null,
            user = null,
            content = UiTranslatableText(text.toUiPlainText()),
            actions = persistentListOf(),
            poll = null,
            statusKey = statusKey,
            card = null,
            createdAt = Instant.fromEpochMilliseconds(1_000L).toUi(),
            references = persistentListOf(),
            clickEvent = ClickEvent.Noop,
            accountType = AccountType.Guest,
        )

    private fun createDbMessage(
        roomKey: MicroBlogKey,
        sender: UiProfile,
        id: String,
        timestamp: Long,
    ): DbMessageItem {
        val messageKey = MicroBlogKey(id, roomKey.host)
        return DbMessageItem(
            messageKey = messageKey,
            roomKey = roomKey,
            userKey = sender.key,
            timestamp = timestamp,
            content =
                UiDMItem(
                    key = messageKey,
                    user = sender,
                    content = UiDMItem.Message.Text("Hello $id".toUiPlainText()),
                    timestamp = Instant.fromEpochMilliseconds(timestamp).toUi(),
                    isFromMe = false,
                    sendState = null,
                    showSender = true,
                ),
            showSender = true,
        )
    }

    private fun createProfile(
        id: String,
        host: String,
        bio: String,
    ): UiProfile =
        UiProfile(
            key = MicroBlogKey(id = id, host = host),
            handle = UiHandle(raw = id, host = host),
            avatar = "https://$host/$id.png",
            nameInternal = id.toUiPlainText(),
            platformId = "Mastodon",
            clickEvent = ClickEvent.Noop,
            banner = null,
            description = bio.toUiPlainText(),
            matrices = UiProfile.Matrices(fansCount = 0, followsCount = 0, statusesCount = 0, platformFansCount = "0"),
            mark = persistentListOf(),
            bottomContent = null,
        )

    private object NoopOnDeviceAI : OnDeviceAI {
        override suspend fun isAvailable(): Boolean = false

        override suspend fun translate(
            source: String,
            targetLanguage: String,
            prompt: String,
        ): String? = null

        override suspend fun tldr(
            source: String,
            targetLanguage: String,
            prompt: String,
        ): String? = null
    }
}

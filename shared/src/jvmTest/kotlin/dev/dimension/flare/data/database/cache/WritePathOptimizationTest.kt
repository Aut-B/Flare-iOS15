package dev.dimension.flare.data.database.cache

import androidx.paging.ExperimentalPagingApi
import androidx.paging.LoadType
import androidx.paging.PagingConfig
import androidx.paging.PagingState
import androidx.paging.RemoteMediator
import androidx.room3.Room
import androidx.room3.useWriterConnection
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.async.prepare
import androidx.sqlite.async.step
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import dev.dimension.flare.common.Locale
import dev.dimension.flare.common.OnDeviceAI
import dev.dimension.flare.common.TestFormatter
import dev.dimension.flare.common.encodeJson
import dev.dimension.flare.createTestFileSystem
import dev.dimension.flare.createTestRootPath
import dev.dimension.flare.data.database.cache.mapper.saveToDatabase
import dev.dimension.flare.data.database.cache.mapper.toDbUser
import dev.dimension.flare.data.database.cache.mapper.upsertUser
import dev.dimension.flare.data.database.cache.mapper.upsertUsers
import dev.dimension.flare.data.database.cache.model.DbStatus
import dev.dimension.flare.data.database.cache.model.DbTranslation
import dev.dimension.flare.data.database.cache.model.DbUser
import dev.dimension.flare.data.database.cache.model.TranslationDisplayMode
import dev.dimension.flare.data.database.cache.model.TranslationEntityType
import dev.dimension.flare.data.database.cache.model.TranslationPayload
import dev.dimension.flare.data.database.cache.model.TranslationStatus
import dev.dimension.flare.data.database.cache.model.profileTranslationEntityKey
import dev.dimension.flare.data.database.cache.model.sourceHash
import dev.dimension.flare.data.database.cache.model.translationPayload
import dev.dimension.flare.data.datasource.microblog.MixedRemoteMediator
import dev.dimension.flare.data.datasource.microblog.handler.PostHandler
import dev.dimension.flare.data.datasource.microblog.handler.RelationHandler
import dev.dimension.flare.data.datasource.microblog.loader.PostLoader
import dev.dimension.flare.data.datasource.microblog.loader.RelationActionType
import dev.dimension.flare.data.datasource.microblog.loader.RelationLoader
import dev.dimension.flare.data.datasource.microblog.paging.CacheableRemoteLoader
import dev.dimension.flare.data.datasource.microblog.paging.OffsetFromStartPagingKey
import dev.dimension.flare.data.datasource.microblog.paging.PagingRequest
import dev.dimension.flare.data.datasource.microblog.paging.PagingResult
import dev.dimension.flare.data.datasource.microblog.paging.TimelinePageItem
import dev.dimension.flare.data.datasource.microblog.paging.TimelinePagingMapper
import dev.dimension.flare.data.datasource.microblog.paging.TimelineRemoteMediator
import dev.dimension.flare.data.datastore.AppDataStore
import dev.dimension.flare.data.io.OkioFileStorage
import dev.dimension.flare.data.model.tab.TimelineMergePolicy
import dev.dimension.flare.data.network.ai.AiCompletionService
import dev.dimension.flare.data.network.ai.OpenAIService
import dev.dimension.flare.data.translation.OnlinePreTranslationService
import dev.dimension.flare.data.translation.PreTranslationBatchDocument
import dev.dimension.flare.data.translation.PreTranslationBatchPayload
import dev.dimension.flare.data.translation.PreTranslationService
import dev.dimension.flare.data.translation.PreTranslationStoreSupport
import dev.dimension.flare.data.translation.aiPreTranslateConfig
import dev.dimension.flare.data.translation.cacheKey
import dev.dimension.flare.data.translation.canonicalTranslationLanguage
import dev.dimension.flare.deleteTestRootPath
import dev.dimension.flare.di.startKoin
import dev.dimension.flare.di.testSingle
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.DbAccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.model.ReferenceType
import dev.dimension.flare.ui.humanizer.PlatformFormatter
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.UiHandle
import dev.dimension.flare.ui.model.UiIcon
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiRelation
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.UiTranslatableText
import dev.dimension.flare.ui.model.createSampleUser
import dev.dimension.flare.ui.render.TranslationDocument
import dev.dimension.flare.ui.render.TranslationTokenKind
import dev.dimension.flare.ui.render.toUi
import dev.dimension.flare.ui.render.toUiPlainText
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.Path
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

@OptIn(ExperimentalPagingApi::class)
class WritePathOptimizationTest {
    @Test
    fun preTranslationPreparesOutsideWriterLockAndPreservesConcurrentMutations(): Unit =
        runBlocking {
            val root = createTestRootPath()
            val appDataStore = AppDataStore(OkioFileStorage(createTestFileSystem(), root))
            try {
                appDataStore.appSettingsStore.updateData {
                    it.copy(
                        language = Locale.language,
                        translateConfig = aiPreTranslateConfig().copy(preTranslate = true),
                    )
                }
                withTempDatabaseAndScope { db, driver, scope ->
                    val providerCacheKey = aiPreTranslateConfig().provider.cacheKey()
                    val foreignLang = if (canonicalTranslationLanguage(Locale.language) == "ja") "ko" else "ja"
                    val foreignText = sampleTextForLanguage(foreignLang)
                    val s1 = createPost("concurrent-mode", foreignText, listOf(foreignLang))
                    val s2 = createPost("concurrent-completed", foreignText, listOf(foreignLang))
                    val s3 = createPost("normal-translate", foreignText, listOf(foreignLang))

                    val items = listOf(s1, s2, s3).map { TimelinePagingMapper.toDb(it, "pre-tx-test") }
                    saveToDatabase(db, items)
                    val savedS1 = items[0].status.status.data
                    val savedS2 = items[1].status.status.data
                    val savedS3 = items[2].status.status.data
                    val hashS1 = requireNotNull(savedS1.content.translationPayload()).sourceHash(providerCacheKey)
                    val hashS2 = requireNotNull(savedS2.content.translationPayload()).sourceHash(providerCacheKey)

                    db.translationDao().insert(
                        DbTranslation(
                            entityType = TranslationEntityType.Status,
                            entityKey = savedS1.id,
                            targetLanguage = Locale.language,
                            sourceHash = hashS1,
                            status = TranslationStatus.Failed,
                            displayMode = TranslationDisplayMode.Auto,
                            attemptCount = 1,
                            updatedAt = 1L,
                        ),
                    )

                    val translatedKeys = Collections.synchronizedList(mutableListOf<String>())
                    val service =
                        OnlinePreTranslationService(
                            database = db,
                            appDataStore = appDataStore,
                            aiCompletionService = AiCompletionService(OpenAIService(), unusedAI()),
                            coroutineScope = scope,
                            batchTranslator = { _, _, _, document, _, _ ->
                                translatedKeys.addAll(document.items.map { it.entityKey })
                                translatedJson(document)
                            },
                        )

                    val writerAcquired = CompletableDeferred<Unit>()
                    val preparedReadDone = CompletableDeferred<Unit>()
                    driver.onAfterStep { sql ->
                        if (
                            writerAcquired.isCompleted &&
                            sql.startsWith("SELECT", ignoreCase = true) &&
                            sql.contains("FROM DbTranslation", ignoreCase = true) &&
                            sql.contains("entityKey IN", ignoreCase = true)
                        ) {
                            preparedReadDone.complete(Unit)
                        }
                    }

                    val concurrentPayload = TranslationPayload(content = "Concurrent completed translation".toUiPlainText())
                    val writerJob =
                        launch(Dispatchers.IO) {
                            db.connect {
                                writerAcquired.complete(Unit)
                                withTimeout(3_000) { preparedReadDone.await() }
                                db.translationDao().updateDisplayMode(
                                    entityType = TranslationEntityType.Status,
                                    entityKey = savedS1.id,
                                    targetLanguage = Locale.language,
                                    displayMode = TranslationDisplayMode.Original,
                                    updatedAt = 100L,
                                )
                                db.translationDao().insert(
                                    DbTranslation(
                                        entityType = TranslationEntityType.Status,
                                        entityKey = savedS2.id,
                                        targetLanguage = Locale.language,
                                        sourceHash = hashS2,
                                        status = TranslationStatus.Completed,
                                        displayMode = TranslationDisplayMode.Auto,
                                        payload = concurrentPayload,
                                        updatedAt = 100L,
                                    ),
                                )
                            }
                        }

                    withTimeout(3_000) { writerAcquired.await() }
                    driver.reset()
                    service.enqueueStatuses(listOf(savedS1, savedS2, savedS3))
                    writerJob.join()

                    val row1 = awaitTranslation(db, savedS1.id) { it.status == TranslationStatus.Completed }
                    val row2 = assertNotNull(db.translationDao().get(TranslationEntityType.Status, savedS2.id, Locale.language))
                    val row3 = awaitTranslation(db, savedS3.id) { it.status == TranslationStatus.Completed }

                    assertEquals(TranslationDisplayMode.Original, row1.displayMode)
                    assertEquals(TranslationStatus.Completed, row2.status)
                    assertEquals(concurrentPayload, row2.payload)
                    assertEquals(TranslationStatus.Completed, row3.status)
                    assertTrue(savedS2.id !in translatedKeys, "Concurrent Completed row must not be re-translated: $translatedKeys")
                    assertTrue(savedS3.id in translatedKeys)
                }
            } finally {
                deleteTestRootPath(root)
            }
        }

    @Test
    fun preTranslationDropsStalePreparedCandidatesWhenStatusEditedOrDeletedConcurrently(): Unit =
        runBlocking {
            val root = createTestRootPath()
            val appDataStore = AppDataStore(OkioFileStorage(createTestFileSystem(), root))
            try {
                appDataStore.appSettingsStore.updateData {
                    it.copy(
                        language = Locale.language,
                        translateConfig =
                            aiPreTranslateConfig().copy(
                                preTranslate = true,
                                preferPlatformTranslation = true,
                            ),
                    )
                }
                withTempDatabaseAndScope { db, driver, scope ->
                    val providerCacheKey = aiPreTranslateConfig().provider.cacheKey()
                    val foreignLang = if (canonicalTranslationLanguage(Locale.language) == "ja") "ko" else "ja"
                    val foreignTextV1 = sampleTextForLanguage(foreignLang)
                    val foreignTextV2 = "$foreignTextV1 (edited v2)"
                    val sameLangTextV1 = sampleTextForLanguage(Locale.language)

                    val pProviderV1 = createPost("stale-provider", foreignTextV1, listOf(foreignLang))
                    val pSkippedV1 = createPost("stale-skipped", sameLangTextV1, listOf(Locale.language))
                    val pPlatformV1 =
                        createPost("stale-platform", foreignTextV1, listOf(foreignLang)).copy(
                            content =
                                UiTranslatableText(
                                    foreignTextV1.toUiPlainText(listOf(foreignLang)),
                                    "Platform translation v1".toUiPlainText(),
                                ),
                        )
                    val pDeletedV1 = createPost("stale-deleted", foreignTextV1, listOf(foreignLang))
                    val pEditedOnlyV1 = createPost("stale-reprepare", foreignTextV1, listOf(foreignLang))
                    val pControl = createPost("stale-control", foreignTextV1, listOf(foreignLang))

                    val items =
                        listOf(pProviderV1, pSkippedV1, pPlatformV1, pDeletedV1, pEditedOnlyV1, pControl)
                            .map { TimelinePagingMapper.toDb(it, "stale-status-test") }
                    saveToDatabase(db, items)
                    val savedStatuses = items.map { it.status.status.data }
                    val savedProvider = savedStatuses[0]
                    val savedSkipped = savedStatuses[1]
                    val savedPlatform = savedStatuses[2]
                    val savedDeleted = savedStatuses[3]
                    val savedEditedOnly = savedStatuses[4]
                    val savedControl = savedStatuses[5]

                    val pProviderV2 = createPost("stale-provider", foreignTextV2, listOf(foreignLang))
                    val pSkippedV2 = createPost("stale-skipped", foreignTextV2, listOf(foreignLang))
                    val pPlatformV2 = createPost("stale-platform", foreignTextV2, listOf(foreignLang))
                    val pEditedOnlyV2 = createPost("stale-reprepare", foreignTextV2, listOf(foreignLang))
                    val hashProviderV2 = requireNotNull(pProviderV2.translationPayload()).sourceHash(providerCacheKey)
                    val hashSkippedV2 = requireNotNull(pSkippedV2.translationPayload()).sourceHash(providerCacheKey)
                    val hashPlatformV2 = requireNotNull(pPlatformV2.translationPayload()).sourceHash(providerCacheKey)
                    val hashEditedOnlyV2 = requireNotNull(pEditedOnlyV2.translationPayload()).sourceHash(providerCacheKey)

                    val translatedKeys = Collections.synchronizedList(mutableListOf<String>())
                    val service =
                        OnlinePreTranslationService(
                            database = db,
                            appDataStore = appDataStore,
                            aiCompletionService = AiCompletionService(OpenAIService(), unusedAI()),
                            coroutineScope = scope,
                            batchTranslator = { _, _, _, document, _, _ ->
                                translatedKeys.addAll(document.items.map { it.entityKey })
                                translatedJson(document)
                            },
                        )

                    val writerAcquired = CompletableDeferred<Unit>()
                    val preparedReadDone = CompletableDeferred<Unit>()
                    driver.onAfterStep { sql ->
                        if (
                            writerAcquired.isCompleted &&
                            sql.startsWith("SELECT", ignoreCase = true) &&
                            sql.contains("FROM DbTranslation", ignoreCase = true) &&
                            sql.contains("entityKey IN", ignoreCase = true)
                        ) {
                            preparedReadDone.complete(Unit)
                        }
                    }

                    val writerJob =
                        launch(Dispatchers.IO) {
                            db.connect {
                                writerAcquired.complete(Unit)
                                withTimeout(3_000) { preparedReadDone.await() }
                                listOf(pProviderV2, pSkippedV2, pPlatformV2, pEditedOnlyV2).forEach { edited ->
                                    db.statusDao().update(
                                        statusKey = edited.statusKey,
                                        accountType = edited.accountType as DbAccountType,
                                        content = edited,
                                        renderHash = edited.renderHash,
                                        text = edited.searchText,
                                    )
                                }
                                db.statusDao().delete(
                                    statusKey = pDeletedV1.statusKey,
                                    accountType = pDeletedV1.accountType as DbAccountType,
                                )
                                db.translationDao().insertAll(
                                    listOf(
                                        DbTranslation(
                                            entityType = TranslationEntityType.Status,
                                            entityKey = savedProvider.id,
                                            targetLanguage = Locale.language,
                                            sourceHash = hashProviderV2,
                                            status = TranslationStatus.Pending,
                                            displayMode = TranslationDisplayMode.Auto,
                                            attemptCount = 1,
                                            updatedAt = 200L,
                                        ),
                                        DbTranslation(
                                            entityType = TranslationEntityType.Status,
                                            entityKey = savedSkipped.id,
                                            targetLanguage = Locale.language,
                                            sourceHash = hashSkippedV2,
                                            status = TranslationStatus.Pending,
                                            displayMode = TranslationDisplayMode.Auto,
                                            attemptCount = 1,
                                            updatedAt = 200L,
                                        ),
                                        DbTranslation(
                                            entityType = TranslationEntityType.Status,
                                            entityKey = savedPlatform.id,
                                            targetLanguage = Locale.language,
                                            sourceHash = hashPlatformV2,
                                            status = TranslationStatus.Pending,
                                            displayMode = TranslationDisplayMode.Auto,
                                            attemptCount = 1,
                                            updatedAt = 200L,
                                        ),
                                    ),
                                )
                            }
                        }

                    withTimeout(3_000) { writerAcquired.await() }
                    service.enqueueStatuses(savedStatuses)
                    writerJob.join()

                    val controlRow = awaitTranslation(db, savedControl.id) { it.status == TranslationStatus.Completed }
                    val editedOnlyRow = awaitTranslation(db, savedEditedOnly.id) { it.status == TranslationStatus.Completed }
                    val providerRow = assertNotNull(db.translationDao().get(TranslationEntityType.Status, savedProvider.id, Locale.language))
                    val skippedRow = assertNotNull(db.translationDao().get(TranslationEntityType.Status, savedSkipped.id, Locale.language))
                    val platformRow = assertNotNull(db.translationDao().get(TranslationEntityType.Status, savedPlatform.id, Locale.language))
                    val deletedRow = db.translationDao().get(TranslationEntityType.Status, savedDeleted.id, Locale.language)

                    assertEquals(TranslationStatus.Completed, controlRow.status)
                    assertEquals(hashEditedOnlyV2, editedOnlyRow.sourceHash)
                    assertEquals("$foreignTextV2 (translated)", editedOnlyRow.payload?.content?.raw)

                    assertEquals(hashProviderV2, providerRow.sourceHash)
                    assertEquals(TranslationStatus.Pending, providerRow.status)
                    assertEquals(1, providerRow.attemptCount)

                    assertEquals(hashSkippedV2, skippedRow.sourceHash)
                    assertEquals(TranslationStatus.Pending, skippedRow.status)
                    assertEquals(1, skippedRow.attemptCount)

                    assertEquals(hashPlatformV2, platformRow.sourceHash)
                    assertEquals(TranslationStatus.Pending, platformRow.status)
                    assertEquals(1, platformRow.attemptCount)

                    assertNull(deletedRow, "Deleted status must not receive an orphaned DbTranslation row")
                    assertTrue(savedProvider.id !in translatedKeys, "Stale V1 provider candidate must not be translated: $translatedKeys")
                    assertTrue(savedDeleted.id !in translatedKeys, "Deleted status must not be translated: $translatedKeys")
                }
            } finally {
                deleteTestRootPath(root)
            }
        }

    @Test
    fun preTranslationDropsStalePreparedProfileWhenProfileEditedConcurrently(): Unit =
        runBlocking {
            val root = createTestRootPath()
            val appDataStore = AppDataStore(OkioFileStorage(createTestFileSystem(), root))
            try {
                appDataStore.appSettingsStore.updateData {
                    it.copy(
                        language = Locale.language,
                        translateConfig = aiPreTranslateConfig().copy(preTranslate = true),
                    )
                }
                withTempDatabaseAndScope { db, driver, scope ->
                    val providerCacheKey = aiPreTranslateConfig().provider.cacheKey()
                    val foreignLang = if (canonicalTranslationLanguage(Locale.language) == "ja") "ko" else "ja"
                    val bioV1 = sampleTextForLanguage(foreignLang)
                    val bioV2 = "$bioV1 (edited profile v2)"
                    val userKey = MicroBlogKey("stale-profile-1", "example.social")
                    val profileV1 =
                        profile(userKey, "Profile V1", "profile_v1").copy(
                            description = bioV1.toUiPlainText(listOf(foreignLang)),
                        )
                    val profileV2 =
                        profile(userKey, "Profile V2", "profile_v1").copy(
                            description = bioV2.toUiPlainText(listOf(foreignLang)),
                        )
                    val dbUserV1 = profileV1.toDbUser()
                    val dbUserV2 = profileV2.toDbUser()
                    db.upsertUser(dbUserV1)
                    val profileEntityKey = profileTranslationEntityKey(userKey)
                    val hashProfileV2 = requireNotNull(profileV2.translationPayload()).sourceHash(providerCacheKey)

                    val controlPost = createPost("profile-stale-control", bioV1, listOf(foreignLang))
                    val controlItem = TimelinePagingMapper.toDb(controlPost, "profile-stale-control")
                    saveToDatabase(db, listOf(controlItem))
                    val savedControl = controlItem.status.status.data

                    val translatedKeys = Collections.synchronizedList(mutableListOf<String>())
                    val service =
                        OnlinePreTranslationService(
                            database = db,
                            appDataStore = appDataStore,
                            aiCompletionService = AiCompletionService(OpenAIService(), unusedAI()),
                            coroutineScope = scope,
                            batchTranslator = { _, _, _, document, _, _ ->
                                translatedKeys.addAll(document.items.map { it.entityKey })
                                translatedJson(document)
                            },
                        )

                    val writerAcquired = CompletableDeferred<Unit>()
                    val preparedReadDone = CompletableDeferred<Unit>()
                    val profileCommitDone = CompletableDeferred<Unit>()
                    val profileSecondReadDone = CompletableDeferred<Unit>()
                    val completedTxCount = AtomicInteger(0)
                    driver.onAfterStep { sql ->
                        if (
                            writerAcquired.isCompleted &&
                            sql.startsWith("SELECT", ignoreCase = true) &&
                            sql.contains("FROM DbTranslation", ignoreCase = true) &&
                            sql.contains("entityKey =", ignoreCase = true)
                        ) {
                            if (!preparedReadDone.isCompleted) {
                                preparedReadDone.complete(Unit)
                            } else if (profileCommitDone.isCompleted) {
                                profileSecondReadDone.complete(Unit)
                            }
                        }
                        if (
                            preparedReadDone.isCompleted &&
                            (sql.startsWith("END", ignoreCase = true) || sql.startsWith("COMMIT", ignoreCase = true)) &&
                            completedTxCount.incrementAndGet() >= 2
                        ) {
                            profileCommitDone.complete(Unit)
                        }
                    }

                    val writerJob =
                        launch(Dispatchers.IO) {
                            db.connect {
                                writerAcquired.complete(Unit)
                                withTimeout(3_000) { preparedReadDone.await() }
                                db.userDao().insert(dbUserV2)
                                db.translationDao().insert(
                                    DbTranslation(
                                        entityType = TranslationEntityType.Profile,
                                        entityKey = profileEntityKey,
                                        targetLanguage = Locale.language,
                                        sourceHash = hashProfileV2,
                                        status = TranslationStatus.Pending,
                                        displayMode = TranslationDisplayMode.Auto,
                                        attemptCount = 1,
                                        updatedAt = 200L,
                                    ),
                                )
                            }
                        }

                    withTimeout(3_000) { writerAcquired.await() }
                    service.enqueueProfile(dbUserV1)
                    writerJob.join()
                    withTimeout(3_000) { profileCommitDone.await() }
                    withTimeout(3_000) { profileSecondReadDone.await() }

                    // Enqueue a control status to flush any follow-up translation work on the session semaphore.
                    service.enqueueStatuses(listOf(savedControl))
                    awaitTranslation(db, savedControl.id) { it.status == TranslationStatus.Completed }

                    val profileRow =
                        assertNotNull(db.translationDao().get(TranslationEntityType.Profile, profileEntityKey, Locale.language))
                    assertEquals(hashProfileV2, profileRow.sourceHash)
                    assertEquals(TranslationStatus.Pending, profileRow.status)
                    assertEquals(1, profileRow.attemptCount)
                    assertTrue(profileEntityKey !in translatedKeys, "Stale V1 profile candidate must not be translated: $translatedKeys")
                }
            } finally {
                deleteTestRootPath(root)
            }
        }

    @Test
    fun twentySameLanguageStatusesPersistViaSingleBatchedInsertAll(): Unit =
        runBlocking {
            val root = createTestRootPath()
            val appDataStore = AppDataStore(OkioFileStorage(createTestFileSystem(), root))
            try {
                appDataStore.appSettingsStore.updateData {
                    it.copy(
                        language = Locale.language,
                        translateConfig = aiPreTranslateConfig().copy(preTranslate = true),
                    )
                }
                withTempDatabaseAndScope { db, driver, scope ->
                    val posts =
                        (0 until 20).map { index ->
                            createPost(
                                id = "same-lang-$index",
                                text = sampleTextForLanguage(Locale.language),
                                sourceLanguages = listOf(Locale.language),
                            )
                        }
                    val mapped = TimelinePagingMapper.toDb(posts, "batch-skip")
                    saveToDatabase(db, mapped)
                    val savedStatuses = mapped.map { it.status.status.data }

                    val service =
                        OnlinePreTranslationService(
                            database = db,
                            appDataStore = appDataStore,
                            aiCompletionService = AiCompletionService(OpenAIService(), unusedAI()),
                            coroutineScope = scope,
                            batchTranslator = { _, _, _, _, _, _ -> error("Should not translate same-language statuses") },
                        )

                    delay(50)
                    driver.reset()
                    service.enqueueStatuses(savedStatuses)

                    savedStatuses.forEach { status ->
                        val skipped = awaitTranslation(db, status.id) { it.status == TranslationStatus.Skipped }
                        assertEquals(PreTranslationStoreSupport.SKIPPED_SAME_LANGUAGE_REASON, skipped.statusReason)
                    }

                    val insertPrepares =
                        driver.preparedSql().count {
                            it.startsWith("INSERT", ignoreCase = true) &&
                                it.contains("DbTranslation", ignoreCase = true)
                        }
                    val executedQueries = driver.queries()
                    val insertSavepoints =
                        executedQueries
                            .withIndex()
                            .filter { it.value.startsWith("INSERT", ignoreCase = true) && it.value.contains("DbTranslation", ignoreCase = true) }
                    val beginIndicesBeforeInserts =
                        insertSavepoints
                            .map { (idx, _) ->
                                executedQueries.subList(0, idx).indexOfLast { it.startsWith("BEGIN IMMEDIATE", ignoreCase = true) }
                            }.toSet()
                    assertEquals(
                        1,
                        insertPrepares,
                        "Expected 1 batched insertAll prepared statement for 20 skipped rows, got $insertPrepares: ${driver.preparedSql()}",
                    )
                    assertEquals(
                        20,
                        insertSavepoints.size,
                        "Expected 20 DbTranslation inserts, got ${insertSavepoints.size}",
                    )
                    assertEquals(
                        1,
                        beginIndicesBeforeInserts.size,
                        "Expected all 20 skipped inserts inside 1 single write transaction, got $beginIndicesBeforeInserts: $executedQueries",
                    )
                }
            } finally {
                deleteTestRootPath(root)
            }
        }

    @Test
    fun unchangedUserUpsertSkipsBlobReadAndWritesNothing(): Unit =
        runBlocking {
            withTempDatabase { db, driver ->
                val user = profile(MicroBlogKey("unchanged-1", "example.social"), "Alice", "alice")
                db.upsertUser(user.toDbUser())

                val changesBefore = db.totalChanges()
                driver.reset()
                db.upsertUser(user.toDbUser())

                val queries = driver.queries()
                val versionQueries =
                    queries.filter {
                        it.startsWith("SELECT", ignoreCase = true) &&
                            it.contains("DbUser", ignoreCase = true) &&
                            it.contains("contentFingerprint", ignoreCase = true)
                    }
                val contentBlobReads =
                    queries.count {
                        it.startsWith("SELECT", ignoreCase = true) &&
                            it.contains("FROM DbUser", ignoreCase = true) &&
                            (it.contains("SELECT *", ignoreCase = true) || Regex("\\bcontent\\b").containsMatchIn(it))
                    }
                val writeQueries =
                    queries.count {
                        !it.contains("room_table_modification_log", ignoreCase = true) &&
                            (
                                it.startsWith("INSERT", ignoreCase = true) ||
                                    it.startsWith("UPDATE", ignoreCase = true) ||
                                    it.startsWith("DELETE", ignoreCase = true)
                            )
                    }
                assertTrue(versionQueries.isNotEmpty(), "Expected getVersionsByKeys query, executed: $queries")
                assertEquals(0, contentBlobReads, "Expected 0 DbUser.content BLOB reads, executed: $queries")
                assertEquals(0, writeQueries, "Expected 0 writes for unchanged user, executed: $queries")
                assertEquals(changesBefore, db.totalChanges())
            }
        }

    @Test
    fun userUpsertHandlesCanonicalHandleReassignmentCollisionsAndSwaps(): Unit =
        runBlocking {
            withTempDatabase { db, _ ->
                val oldOwner = profile(MicroBlogKey("old-owner", "example.social"), "Alice Old", "alice")
                val newOwner = profile(MicroBlogKey("new-owner", "example.social"), "Alice New", "alice")
                db.upsertUser(oldOwner.toDbUser())

                // Existing owner conflict across separate upsert calls.
                db.upsertUser(newOwner.toDbUser())
                assertNull(db.userDao().getByKey(oldOwner.key))
                assertEquals("Alice New", db.userDao().getByKey(newOwner.key)?.name)

                // Collision within the same batch: last entry wins.
                val batchFirst = profile(MicroBlogKey("batch-1", "example.social"), "Batch First", "shared-handle")
                val batchSecond = profile(MicroBlogKey("batch-2", "example.social"), "Batch Second", "shared-handle")
                db.upsertUsers(listOf(batchFirst.toDbUser(), batchSecond.toDbUser()))
                assertNull(db.userDao().getByKey(batchFirst.key))
                assertEquals("Batch Second", db.userDao().getByKey(batchSecond.key)?.name)

                // Handle swap between two existing users in the same batch.
                val swapA = profile(MicroBlogKey("swap-a", "swap.social"), "Swap A", "handle-a")
                val swapB = profile(MicroBlogKey("swap-b", "swap.social"), "Swap B", "handle-b")
                db.upsertUsers(listOf(swapA.toDbUser(), swapB.toDbUser()))
                db.upsertUsers(
                    listOf(
                        swapA.copy(handle = UiHandle(raw = "handle-b", host = "swap.social")).toDbUser(),
                        swapB.copy(handle = UiHandle(raw = "handle-a", host = "swap.social")).toDbUser(),
                    ),
                )
                assertEquals("@handle-b@swap.social", db.userDao().getByKey(swapA.key)?.canonicalHandle)
                assertEquals("@handle-a@swap.social", db.userDao().getByKey(swapB.key)?.canonicalHandle)
            }
        }

    @Test
    fun concurrentUserUpsertForSameNewKeyReconcilesWithoutPrimaryKeyCrash(): Unit =
        runBlocking {
            withTempDatabase { db, driver ->
                val userKey = MicroBlogKey("race-user", "race.social")
                val userA = profile(userKey, "Race A", "race-a").toDbUser()
                val userB = profile(userKey, "Race B", "race-b").toDbUser()
                val firstReadDone = CompletableDeferred<Unit>()
                val secondReadDone = CompletableDeferred<Unit>()
                val readCount = AtomicInteger(0)
                driver.onAfterStep { sql ->
                    if (
                        sql.startsWith("SELECT", ignoreCase = true) &&
                        sql.contains("FROM DbUser", ignoreCase = true) &&
                        sql.contains("contentFingerprint", ignoreCase = true)
                    ) {
                        when (readCount.incrementAndGet()) {
                            1 -> firstReadDone.complete(Unit)
                            2 -> secondReadDone.complete(Unit)
                        }
                    }
                }
                val writerHeld = CompletableDeferred<Unit>()
                val releaseWriter = CompletableDeferred<Unit>()
                val holder =
                    launch(Dispatchers.IO) {
                        db.connect {
                            writerHeld.complete(Unit)
                            releaseWriter.await()
                        }
                    }
                withTimeout(3_000) { writerHeld.await() }

                val upsert1 = launch(Dispatchers.IO) { db.upsertUser(userA) }
                val upsert2 = launch(Dispatchers.IO) { db.upsertUser(userB) }
                // Let both callers finish their unlocked getVersionsByKeys read while the writer lock is held.
                withTimeout(3_000) {
                    firstReadDone.await()
                    secondReadDone.await()
                }
                releaseWriter.complete(Unit)
                holder.join()
                upsert1.join()
                upsert2.join()

                val persisted = assertNotNull(db.userDao().getByKey(userKey))
                assertTrue(persisted.name == "Race A" || persisted.name == "Race B")

                // Also verify two concurrent brand-new keys claiming the same (canonicalHandle, host).
                val sharedA = profile(MicroBlogKey("race-handle-a", "race.social"), "Shared A", "same-handle").toDbUser()
                val sharedB = profile(MicroBlogKey("race-handle-b", "race.social"), "Shared B", "same-handle").toDbUser()
                val jobA = launch(Dispatchers.IO) { db.upsertUser(sharedA) }
                val jobB = launch(Dispatchers.IO) { db.upsertUser(sharedB) }
                jobA.join()
                jobB.join()
                assertNotNull(db.userDao().getByCanonicalHandleAndHost(sharedA.canonicalHandle, sharedA.host))
            }
        }

    @Test
    fun concurrentUserUpsertPreservesNewerV2FieldWhenIncomingFieldIsBlank(): Unit =
        runBlocking {
            withTempDatabase { db, driver ->
                val userKey = MicroBlogKey("merge-race-user", "race.social")
                val v1 =
                    profile(userKey, "OldName", "merge-handle")
                        .copy(description = "OldBio".toUiPlainText())
                        .toDbUser()
                val v2 =
                    profile(userKey, "NewNameV2", "merge-handle")
                        .copy(description = "OldBio".toUiPlainText())
                        .toDbUser()
                val incomingProfile =
                    profile(userKey, "", "merge-handle")
                        .copy(description = "NewBio".toUiPlainText())
                val incomingWithBlankName =
                    DbUser(
                        userKey = userKey,
                        name = "",
                        canonicalHandle = incomingProfile.handle.canonical,
                        host = userKey.host,
                        content = incomingProfile,
                    )
                db.upsertUser(v1)

                val preMergeReadDone = CompletableDeferred<Unit>()
                val writerHeld = CompletableDeferred<Unit>()
                driver.onAfterStep { sql ->
                    if (
                        writerHeld.isCompleted &&
                        sql.startsWith("SELECT", ignoreCase = true) &&
                        sql.contains("FROM DbUser", ignoreCase = true) &&
                        !sql.contains("contentFingerprint", ignoreCase = true) &&
                        sql.contains("userKey IN", ignoreCase = true)
                    ) {
                        preMergeReadDone.complete(Unit)
                    }
                }

                val writerJob =
                    launch(Dispatchers.IO) {
                        db.connect {
                            writerHeld.complete(Unit)
                            withTimeout(3_000) { preMergeReadDone.await() }
                            db.userDao().insert(v2)
                        }
                    }
                withTimeout(3_000) { writerHeld.await() }
                val upsertJob = launch(Dispatchers.IO) { db.upsertUser(incomingWithBlankName) }

                writerJob.join()
                upsertJob.join()

                assertTrue(preMergeReadDone.isCompleted, "Expected pre-merge getByKeys read to complete before v2 write")
                val persisted = assertNotNull(db.userDao().getByKey(userKey))
                assertEquals("NewNameV2", persisted.name)
                assertEquals("NewNameV2", persisted.content.name.raw)
                assertEquals("NewBio", persisted.content.description?.raw)
            }
        }

    @Test
    fun relationBlockDeletesAllSixMatchPathsAndPresentationRefsWithoutFullHydration(): Unit =
        runBlocking {
            val accountKey = MicroBlogKey("viewer", "test.social")
            val accountType = AccountType.Specific(accountKey)
            val blockedUser = profile(MicroBlogKey("blocked", "test.social"), "Blocked", "blocked")
            val otherUser = profile(MicroBlogKey("other", "test.social"), "Other", "other")
            withTempDatabaseAndScope { db, driver, scope ->
                startKoin {
                    modules(
                        module {
                            testSingle { db }
                            testSingle<CoroutineScope> { scope }
                            testSingle<PlatformFormatter> { TestFormatter() }
                        },
                    )
                }
                try {
                        val unrelated =
                            (0 until 200).map { index ->
                                TimelinePagingMapper.toDb(
                                createPost("unrelated-$index", "Unrelated $index", user = otherUser, accountType = accountType),
                                pagingKey = "home",
                                sortId = index.toLong(),
                            )
                        }

                    val blockedDirect =
                        createPost("blocked-direct", "Direct", user = blockedUser, accountType = accountType)
                    val blockedQuotedTarget =
                        createPost("blocked-quoted-target", "Quoted target", user = blockedUser, accountType = accountType)
                    val quoteWrapper =
                        UiTimelineV2.TimelinePostItem(
                            post =
                                createPost(
                                    "wrapper-quote",
                                    "Quoting blocked",
                                    user = otherUser,
                                    accountType = accountType,
                                    references = persistentListOf(UiTimelineV2.Post.Reference(blockedQuotedTarget.statusKey, ReferenceType.Quote)),
                                ),
                            presentation = UiTimelineV2.PostPresentation(quotes = persistentListOf(blockedQuotedTarget)),
                        )
                    val blockedRepostTarget =
                        createPost("blocked-repost-target", "Repost target", user = blockedUser, accountType = accountType)
                    val repostWrapper =
                        UiTimelineV2.TimelinePostItem(
                            post =
                                createPost(
                                    "wrapper-repost",
                                    "Reposting blocked",
                                    user = otherUser,
                                    accountType = accountType,
                                    references = persistentListOf(UiTimelineV2.Post.Reference(blockedRepostTarget.statusKey, ReferenceType.Retweet)),
                                ),
                            presentation = UiTimelineV2.PostPresentation(repost = blockedRepostTarget),
                        )
                    val blockedParentTarget =
                        createPost("blocked-parent-target", "Inline parent", user = blockedUser, accountType = accountType)
                    val inlineParentWrapper =
                        UiTimelineV2.TimelinePostItem(
                            post =
                                createPost(
                                    "wrapper-parent",
                                    "Replying to blocked",
                                    user = otherUser,
                                    accountType = accountType,
                                ),
                            presentation =
                                UiTimelineV2.PostPresentation(
                                    inlineParents = persistentListOf(UiTimelineV2.TimelinePostItem(blockedParentTarget)),
                                ),
                        )
                    val messageWrapper =
                        UiTimelineV2.TimelinePostItem(
                            post = createPost("wrapper-message", "Message match", user = otherUser, accountType = accountType),
                            presentation =
                                UiTimelineV2.PostPresentation(
                                    message =
                                        UiTimelineV2.Message(
                                            user = blockedUser,
                                            statusKey = MicroBlogKey("msg-1", "test.social"),
                                            icon = UiIcon.Notification,
                                            type = UiTimelineV2.Message.Type.Localized(UiTimelineV2.Message.Type.Localized.MessageId.Repost),
                                            createdAt = Instant.fromEpochMilliseconds(5_000L).toUi(),
                                            clickEvent = ClickEvent.Noop,
                                            accountType = accountType,
                                        ),
                                ),
                        )
                    val userListItem =
                        UiTimelineV2.UserList(
                            message = null,
                            users = persistentListOf(otherUser, blockedUser),
                            createdAt = Instant.fromEpochMilliseconds(6_000L).toUi(),
                            statusKey = MicroBlogKey("user-list-1", "test.social"),
                            post = null,
                            accountType = accountType,
                        )
                    val directMessageItem =
                        UiTimelineV2.Message(
                            user = blockedUser,
                            statusKey = MicroBlogKey("direct-msg-1", "test.social"),
                            icon = UiIcon.Notification,
                            type = UiTimelineV2.Message.Type.Localized(UiTimelineV2.Message.Type.Localized.MessageId.Follow),
                            createdAt = Instant.fromEpochMilliseconds(7_000L).toUi(),
                            clickEvent = ClickEvent.Noop,
                            accountType = accountType,
                        )
                    val userWithBlockedMessage =
                        UiTimelineV2.User(
                            message =
                                UiTimelineV2.Message(
                                    user = blockedUser,
                                    statusKey = MicroBlogKey("user-msg-1", "test.social"),
                                    icon = UiIcon.Notification,
                                    type = UiTimelineV2.Message.Type.Localized(UiTimelineV2.Message.Type.Localized.MessageId.Follow),
                                    createdAt = Instant.fromEpochMilliseconds(8_000L).toUi(),
                                    clickEvent = ClickEvent.Noop,
                                    accountType = accountType,
                                ),
                            value = otherUser,
                            createdAt = Instant.fromEpochMilliseconds(8_000L).toUi(),
                            statusKey = MicroBlogKey("user-item-with-blocked-msg", "test.social"),
                            accountType = accountType,
                        )

                    val matchedDbItems =
                        listOf(
                            blockedDirect,
                            quoteWrapper,
                            repostWrapper,
                            inlineParentWrapper,
                            messageWrapper,
                            userListItem,
                            directMessageItem,
                            userWithBlockedMessage,
                        ).mapIndexed { index, item ->
                            TimelinePagingMapper.toDb(item, pagingKey = "home", sortId = 1_000L + index)
                        }
                    saveToDatabase(db, unrelated + matchedDbItems)

                    val deletedTimelineIds = matchedDbItems.mapTo(mutableSetOf()) { it.timeline._id }
                    driver.reset()

                    val handler = RelationHandler(accountType = accountType, dataSource = NoopRelationLoader())
                    handler.block(blockedUser.key).join()

                    val remaining = db.pagingTimelineDao().getByPagingKey("home")
                    assertEquals(200, remaining.size)
                    assertTrue(remaining.none { it._id in deletedTimelineIds })

                    val remainingPresentationRefs =
                        db.pagingTimelineDao().getPresentationReferences("home", deletedTimelineIds.toList())
                    assertEquals(0, remainingPresentationRefs.size)

                    val statusBlobReads = driver.statusContentRowsRead()
                    assertTrue(
                        statusBlobReads < 20,
                        "Expected < 20 DbStatus.content BLOB rows read, but read $statusBlobReads",
                    )
                } finally {
                    scope.coroutineContext.job.cancelAndJoin()
                    stopKoin()
                }
            }
        }

    @Test
    fun timelineRefreshWithElevenHundredStaleRowsDeletesCleanlyWithoutLoadingTimelineBlobs(): Unit =
        runBlocking {
            withTempDatabase { db, driver ->
                val pagingKey = "large-refresh"
                val quoted = createPost("shared-quote", "Quoted")
                val staleItems =
                    (0 until 1_100).map { index ->
                        val item =
                            UiTimelineV2.TimelinePostItem(
                                post =
                                    createPost(
                                        "stale-$index",
                                        "Stale $index",
                                        references = persistentListOf(UiTimelineV2.Post.Reference(quoted.statusKey, ReferenceType.Quote)),
                                    ),
                                presentation = UiTimelineV2.PostPresentation(quotes = persistentListOf(quoted)),
                            )
                        TimelinePagingMapper.toDb(item, pagingKey = pagingKey, sortId = index.toLong())
                    }
                saveToDatabase(db, staleItems)
                val staleIds = staleItems.map { it.timeline._id }

                val freshPosts = listOf(createPost("fresh-1", "Fresh 1"), createPost("fresh-2", "Fresh 2"))
                val mediator =
                    TimelineRemoteMediator(
                        loader =
                            object : CacheableRemoteLoader<UiTimelineV2> {
                                override val pagingKey = pagingKey

                                override suspend fun load(
                                    pageSize: Int,
                                    request: PagingRequest,
                                ): PagingResult<UiTimelineV2> = PagingResult(data = freshPosts)
                            },
                        database = db,
                        allowLongText = false,
                    )

                driver.reset()
                val result =
                    mediator.load(
                        loadType = LoadType.REFRESH,
                        state = PagingState<OffsetFromStartPagingKey, TimelinePageItem>(emptyList(), null, PagingConfig(20), 0),
                    )
                assertIs<RemoteMediator.MediatorResult.Success>(result)
                val refreshQueries = driver.queries()

                val remaining = db.pagingTimelineDao().getByPagingKey(pagingKey)
                assertEquals(setOf("fresh-1@test.social", "fresh-2@test.social"), remaining.map { it.statusId.substringAfter("_") }.toSet())
                staleIds.chunked(500).forEach { chunk ->
                    assertEquals(0, db.pagingTimelineDao().getPresentationReferences(pagingKey, chunk).size)
                }

                val fullTimelineBlobReads =
                    refreshQueries.count {
                        it.startsWith("SELECT *", ignoreCase = true) &&
                            it.contains("FROM DbPagingTimeline", ignoreCase = true)
                    }
                assertEquals(
                    0,
                    fullTimelineBlobReads,
                    "Refresh stale detection must not load full DbPagingTimeline BLOB rows: $refreshQueries",
                )
            }
        }

    @Test
    fun firstHomeTimelineRefreshGapAndPostFetchEnqueuePreTranslationAfterCommit(): Unit =
        runBlocking {
            val root = createTestRootPath()
            val appDataStore = AppDataStore(OkioFileStorage(createTestFileSystem(), root))
            try {
                appDataStore.appSettingsStore.updateData {
                    it.copy(
                        language = Locale.language,
                        translateConfig = aiPreTranslateConfig().copy(preTranslate = true),
                    )
                }
                withTempDatabaseAndScope { db, _, scope ->
                    val foreign = if (canonicalTranslationLanguage(Locale.language) == "ja") "fr" else "ja"
                    val translatedKeys = Collections.synchronizedList(mutableListOf<String>())
                    val realService =
                        OnlinePreTranslationService(
                            database = db,
                            appDataStore = appDataStore,
                            aiCompletionService = AiCompletionService(OpenAIService(), unusedAI()),
                            coroutineScope = scope,
                            batchTranslator = { _, _, _, document, _, _ ->
                                translatedKeys.addAll(document.items.map { it.entityKey })
                                translatedJson(document)
                            },
                        )

                    val visibleCountsAtEnqueue = Collections.synchronizedList(mutableListOf<Pair<String, Int>>())
                    val checkingService =
                        object : PreTranslationService by realService {
                            override fun enqueueStatuses(
                                statuses: List<DbStatus>,
                                allowLongText: Boolean,
                            ) {
                                val ids = statuses.map { it.id }
                                // Query via a separate WAL reader at the exact instant enqueueStatuses is called.
                                val visibleCount =
                                    runBlocking(Dispatchers.IO) {
                                        db.pagingTimelineDao().getPageStatuses(ids).size
                                    }
                                visibleCountsAtEnqueue += ids.joinToString(",") to visibleCount
                                realService.enqueueStatuses(statuses, allowLongText)
                            }
                        }

                    // 1. First refresh on retained home timeline (brand-new uncommitted statuses).
                    val pagingKey = "home-first-refresh"
                    val firstRefreshPost =
                        createPost(
                            id = "first-refresh-1",
                            text = "Bonjour le monde depuis la premiere actualisation",
                            sourceLanguages = listOf(foreign),
                        )
                    var response = PagingResult<UiTimelineV2>(data = listOf(firstRefreshPost), nextKey = "cursor-1")
                    val mediator =
                        TimelineRemoteMediator(
                            loader =
                                object : CacheableRemoteLoader<UiTimelineV2> {
                                    override val pagingKey = pagingKey

                                    override suspend fun load(
                                        pageSize: Int,
                                        request: PagingRequest,
                                    ): PagingResult<UiTimelineV2> = response
                                },
                            database = db,
                            allowLongText = false,
                            preTranslationService = checkingService,
                            retainHistory = true,
                        )
                    val firstResult =
                        mediator.load(
                            loadType = LoadType.REFRESH,
                            state = PagingState<OffsetFromStartPagingKey, TimelinePageItem>(emptyList(), null, PagingConfig(20), 0),
                        )
                    assertIs<RemoteMediator.MediatorResult.Success>(firstResult)

                    val firstStatusId = DbStatus.createId(AccountType.Guest, firstRefreshPost.statusKey)
                    assertEquals(
                        listOf(firstStatusId to 1),
                        visibleCountsAtEnqueue.toList(),
                        "First refresh must commit DbStatus before calling enqueueStatuses so WAL readers see it",
                    )
                    val firstTranslation = awaitTranslation(db, firstStatusId) { it.status == TranslationStatus.Completed }
                    assertEquals(TranslationStatus.Completed, firstTranslation.status)
                    assertTrue(firstStatusId in translatedKeys)

                    // 2. Gap load on retained home timeline.
                    val newerPost =
                        createPost(
                            id = "second-refresh-head",
                            text = "Salut tout le monde",
                            sourceLanguages = listOf(foreign),
                        ).copy(createdAt = Instant.fromEpochMilliseconds(2_000L).toUi())
                    response = PagingResult(data = listOf(newerPost), nextKey = "gap-cursor")
                    assertIs<RemoteMediator.MediatorResult.Success>(
                        mediator.load(
                            loadType = LoadType.REFRESH,
                            state = PagingState<OffsetFromStartPagingKey, TimelinePageItem>(emptyList(), null, PagingConfig(20), 0),
                        ),
                    )
                    val gapItem =
                        db.pagingTimelineDao().getTimelinePage(pagingKey, 0, 10)
                            .map { it.status.status.data.content }
                            .filterIsInstance<UiTimelineV2.Gap>()
                            .single()
                    val gapPost =
                        createPost(
                            id = "gap-post-1",
                            text = "Message dans le trou de la chronologie",
                            sourceLanguages = listOf(foreign),
                        ).copy(createdAt = Instant.fromEpochMilliseconds(1_500L).toUi())
                    response = PagingResult(data = listOf(gapPost), nextKey = null)
                    visibleCountsAtEnqueue.clear()
                    mediator.loadGap(gapItem)

                    val gapStatusId = DbStatus.createId(AccountType.Guest, gapPost.statusKey)
                    assertEquals(
                        listOf(gapStatusId to 1),
                        visibleCountsAtEnqueue.toList(),
                        "loadGap must commit DbStatus before calling enqueueStatuses so WAL readers see it",
                    )
                    val gapTranslation = awaitTranslation(db, gapStatusId) { it.status == TranslationStatus.Completed }
                    assertEquals(TranslationStatus.Completed, gapTranslation.status)

                    // 3. Single post detail fetch via PostHandler.post().
                    val detailPost =
                        createPost(
                            id = "detail-post-1",
                            text = "Details de publication",
                            sourceLanguages = listOf(foreign),
                        )
                    val detailStatusId = DbStatus.createId(AccountType.Guest, detailPost.statusKey)
                    startKoin {
                        modules(
                            org.koin.dsl.module {
                                testSingle { db }
                                testSingle { appDataStore }
                                testSingle<CoroutineScope> { scope }
                                testSingle<PreTranslationService> { checkingService }
                                testSingle<PlatformFormatter> { TestFormatter() }
                            },
                        )
                    }
                    try {
                        visibleCountsAtEnqueue.clear()
                        val handler =
                            PostHandler(
                                loader =
                                    object : PostLoader {
                                        override suspend fun status(statusKey: MicroBlogKey): UiTimelineV2 = detailPost

                                        override suspend fun deleteStatus(statusKey: MicroBlogKey) = Unit
                                    },
                                accountType = AccountType.Guest,
                            )
                        handler
                            .post(detailPost.statusKey)
                            .refreshState
                            .first { it is androidx.paging.LoadState.NotLoading }
                        assertEquals(
                            listOf(detailStatusId to 1),
                            visibleCountsAtEnqueue.toList(),
                            "PostHandler.post must commit DbStatus before calling enqueueStatuses so WAL readers see it",
                        )
                        val detailTranslation = awaitTranslation(db, detailStatusId) { it.status == TranslationStatus.Completed }
                        assertEquals(TranslationStatus.Completed, detailTranslation.status)
                    } finally {
                        org.koin.core.context.stopKoin()
                    }
                }
            } finally {
                deleteTestRootPath(root)
            }
        }

    @Test
    fun mixedRemoteMediatorAppendSkipsFullScanAndExcludesCachedRootAndInlineParent(): Unit =
        runBlocking {
            withTempDatabase { db, driver ->
                val cachedInlineParent = createPost("inline-parent", "Inline parent")
                val cachedRoot = createPost("cached-root", "Cached root")
                val brandNew = createPost("brand-new", "Brand new")
                var appendReturned = false
                val subLoader =
                    object : CacheableRemoteLoader<UiTimelineV2> {
                        override val pagingKey = "sub-mixed"

                        override suspend fun load(
                            pageSize: Int,
                            request: PagingRequest,
                        ): PagingResult<UiTimelineV2> =
                            when (request) {
                                PagingRequest.Refresh -> {
                                    PagingResult(data = listOf(cachedRoot), nextKey = "page-2")
                                }

                                is PagingRequest.Append -> {
                                    appendReturned = true
                                    PagingResult(data = listOf(cachedRoot, cachedInlineParent, brandNew), nextKey = null)
                                }

                                is PagingRequest.Prepend -> {
                                    PagingResult()
                                }
                            }
                    }
                val mixed = MixedRemoteMediator(db, listOf(subLoader), TimelineMergePolicy.TimePerPage)
                val initial = mixed.load(pageSize = 20, request = PagingRequest.Refresh)
                val nextKey = assertNotNull(initial.nextKey)

                val cachedItems =
                    buildList {
                        add(
                            TimelinePagingMapper.toDb(
                                UiTimelineV2.TimelinePostItem(
                                    post = cachedRoot,
                                    presentation =
                                        UiTimelineV2.PostPresentation(
                                            inlineParents = persistentListOf(UiTimelineV2.TimelinePostItem(cachedInlineParent)),
                                        ),
                                ),
                                pagingKey = mixed.pagingKey,
                                sortId = 0L,
                            ),
                        )
                        repeat(499) { index ->
                            add(
                                TimelinePagingMapper.toDb(
                                    createPost("filler-$index", "Filler $index"),
                                    pagingKey = mixed.pagingKey,
                                    sortId = (index + 1).toLong(),
                                ),
                            )
                        }
                    }
                saveToDatabase(db, cachedItems)

                driver.reset()
                val appended = mixed.load(pageSize = 20, request = PagingRequest.Append(nextKey))
                assertTrue(appendReturned)
                assertEquals(listOf(brandNew.statusKey), appended.data.map { it.statusKey })

                val executedQueries = driver.queries()
                val fullScanQueries =
                    executedQueries.filter {
                        it.contains("SELECT statusId FROM DbPagingTimeline WHERE pagingKey", ignoreCase = true) &&
                            !it.contains("statusId IN", ignoreCase = true)
                    }
                val batchedPresenceQueries =
                    executedQueries.filter {
                        it.contains("SELECT statusId FROM DbPagingTimeline", ignoreCase = true) &&
                            it.contains("statusId IN (?,?,?)", ignoreCase = true)
                    }
                assertEquals(
                    0,
                    fullScanQueries.size,
                    "MixedRemoteMediator Append must not call getStatusIdsWithInlineParents: $fullScanQueries",
                )
                assertEquals(
                    1,
                    batchedPresenceQueries.size,
                    "MixedRemoteMediator Append must batch all 3 candidate statusIds into 1 presence query, executed: $executedQueries",
                )
            }
        }

    private suspend fun withTempDatabaseAndScope(block: suspend (CacheDatabase, RecordingDriver, CoroutineScope) -> Unit) {
        withTempDatabase { db, driver ->
            val uncaught = Collections.synchronizedList(mutableListOf<Throwable>())
            val handler = CoroutineExceptionHandler { _, throwable -> uncaught += throwable }
            val scope = CoroutineScope(Dispatchers.IO + SupervisorJob() + handler)
            try {
                block(db, driver, scope)
            } finally {
                scope.coroutineContext.job.cancelAndJoin()
            }
            assertTrue(uncaught.isEmpty(), "Unexpected uncaught coroutine exceptions: $uncaught")
        }
    }

    private suspend fun withTempDatabase(block: suspend (CacheDatabase, RecordingDriver) -> Unit) {
        val path = Files.createTempFile("flare-write-path-", ".db")
        val driver = RecordingDriver()
        val db =
            Room
                .databaseBuilder<CacheDatabase>(name = path.toString())
                .setDriver(driver)
                .setJournalMode(androidx.room3.RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
                .setQueryCoroutineContext(Dispatchers.IO)
                .build()
        try {
            block(db, driver)
        } finally {
            db.close()
            deleteDatabaseFiles(path)
        }
    }

    private suspend fun CacheDatabase.totalChanges(): Long =
        useWriterConnection { connection ->
            connection.usePrepared("SELECT total_changes()") { statement ->
                check(statement.step())
                statement.getLong(0)
            }
        }

    private suspend fun awaitTranslation(
        db: CacheDatabase,
        entityKey: String,
        predicate: (DbTranslation) -> Boolean,
    ): DbTranslation =
        withTimeout(5_000) {
            db
                .translationDao()
                .find(
                    entityType = TranslationEntityType.Status,
                    entityKey = entityKey,
                    targetLanguage = Locale.language,
                ).filterNotNull()
                .first(predicate)
        }

    private suspend fun deleteDatabaseFiles(path: Path) {
        val files = listOf("", "-wal", "-shm").map { path.resolveSibling(path.fileName.toString() + it) }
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
        id: String,
        text: String,
        sourceLanguages: List<String> = emptyList(),
        user: UiProfile? = null,
        accountType: AccountType = AccountType.Guest,
        references: kotlinx.collections.immutable.ImmutableList<UiTimelineV2.Post.Reference> = persistentListOf(),
    ) = UiTimelineV2.Post(
        platformId = "xQt",
        images = persistentListOf(),
        sensitive = false,
        contentWarning = null,
        user = user,
        content = UiTranslatableText(text.toUiPlainText(sourceLanguages)),
        sourceLanguages = persistentListOf(*sourceLanguages.toTypedArray()),
        actions = persistentListOf(),
        poll = null,
        statusKey = MicroBlogKey(id = id, host = "test.social"),
        card = null,
        createdAt = Instant.fromEpochMilliseconds(1_000L).toUi(),
        references = references,
        clickEvent = ClickEvent.Noop,
        accountType = accountType,
    )

    private fun profile(
        key: MicroBlogKey,
        name: String,
        handle: String,
    ) = createSampleUser().copy(
        key = key,
        avatar = null,
        nameInternal = name.toUiPlainText(),
        handle = UiHandle(raw = handle, host = key.host),
    )

    private fun sampleTextForLanguage(languageTag: String): String =
        when (canonicalTranslationLanguage(languageTag)) {
            "zh-hant" -> "這是一段繁體中文的測試內容，用來確認自動語言偵測可以正確略過。"
            "zh-hans", "zh" -> "这是一段简体中文的测试内容，用来确认自动语言检测可以正确跳过。"
            "ja" -> "これは自動言語検出が正しくスキップされるか確認するためのテスト文章です。"
            "ko" -> "이것은 자동 언어 감지가 올바르게 건너뛰어지는지 확인하기 위한 테스트 문장입니다."
            else -> "This is a simple English sentence that should be detected as the same language."
        }

    private fun translatedJson(document: PreTranslationBatchDocument): String =
        document
            .copy(
                items =
                    document.items.map { item ->
                        item.copy(
                            detectedSourceLanguage = "ja",
                            payload =
                                requireNotNull(item.payload).let { payload ->
                                    PreTranslationBatchPayload(
                                        content = payload.content?.translated(),
                                        contentWarning = payload.contentWarning?.translated(),
                                        title = payload.title?.translated(),
                                        description = payload.description?.translated(),
                                    )
                                },
                        )
                    },
            ).encodeJson(PreTranslationBatchDocument.serializer())

    private fun TranslationDocument.translated(): TranslationDocument =
        copy(
            blocks =
                blocks.map { block ->
                    block.copy(
                        tokens =
                            block.tokens.map { token ->
                                if (token.kind == TranslationTokenKind.Translatable) {
                                    token.copy(text = "${token.text} (translated)")
                                } else {
                                    token
                                }
                            },
                    )
                },
        )

    private fun unusedAI(): OnDeviceAI =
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

    private class NoopRelationLoader : RelationLoader {
        override val supportedTypes: Set<RelationActionType> = RelationActionType.entries.toSet()

        override suspend fun relation(userKey: MicroBlogKey): UiRelation = UiRelation()

        override suspend fun follow(userKey: MicroBlogKey) = Unit

        override suspend fun unfollow(userKey: MicroBlogKey) = Unit

        override suspend fun block(userKey: MicroBlogKey) = Unit

        override suspend fun unblock(userKey: MicroBlogKey) = Unit

        override suspend fun mute(userKey: MicroBlogKey) = Unit

        override suspend fun unmute(userKey: MicroBlogKey) = Unit
    }

    private class RecordingDriver(
        private val delegate: SQLiteDriver = BundledSQLiteDriver(),
    ) : SQLiteDriver by delegate {
        private val recordedQueries = Collections.synchronizedList(mutableListOf<String>())
        private val recordedPrepared = Collections.synchronizedList(mutableListOf<String>())
        private val statusContentRowCount = AtomicInteger(0)
        private val afterStepHook = AtomicReference<((String) -> Unit)?>(null)

        fun onAfterStep(hook: (String) -> Unit) {
            afterStepHook.set(hook)
        }

        fun reset() {
            synchronized(recordedQueries) { recordedQueries.clear() }
            synchronized(recordedPrepared) { recordedPrepared.clear() }
            statusContentRowCount.set(0)
        }

        fun queries(): List<String> = synchronized(recordedQueries) { recordedQueries.toList() }

        fun preparedSql(): List<String> = synchronized(recordedPrepared) { recordedPrepared.toList() }

        fun statusContentRowsRead(): Int = statusContentRowCount.get()

        override fun open(fileName: String): SQLiteConnection {
            val connection = delegate.open(fileName)
            return object : SQLiteConnection by connection {
                override fun prepare(sql: String): SQLiteStatement {
                    val trimmed = sql.trim()
                    recordedPrepared += trimmed
                    val readsStatusContent =
                        trimmed.startsWith("SELECT", ignoreCase = true) &&
                            trimmed.contains("DbStatus", ignoreCase = true) &&
                            (
                                trimmed.contains("status_content", ignoreCase = true) ||
                                    trimmed.contains("SELECT *", ignoreCase = true) ||
                                    Regex("DbStatus\\.`?content`?", RegexOption.IGNORE_CASE).containsMatchIn(trimmed)
                            )
                    val statement = connection.prepare(sql)
                    return object : SQLiteStatement by statement {
                        private var firstStep = true

                        override fun step(): Boolean {
                            if (firstStep) {
                                recordedQueries += trimmed
                            }
                            firstStep = false
                            val hasRow = statement.step()
                            if (hasRow && readsStatusContent) {
                                statusContentRowCount.incrementAndGet()
                            }
                            afterStepHook.get()?.invoke(trimmed)
                            return hasRow
                        }

                        override fun reset() {
                            statement.reset()
                            firstStep = true
                        }
                    }
                }
            }
        }
    }
}

package dev.dimension.flare.data.translation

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
import dev.dimension.flare.data.database.cache.model.TranslationStatus
import dev.dimension.flare.data.database.cache.model.sourceHash
import dev.dimension.flare.data.database.cache.model.statusTranslationEntityKey
import dev.dimension.flare.data.database.cache.model.translationPayload
import dev.dimension.flare.data.database.createDatabaseDriver
import dev.dimension.flare.data.datasource.microblog.paging.TimelinePagingMapper
import dev.dimension.flare.data.datastore.AppDataStore
import dev.dimension.flare.data.io.OkioFileStorage
import dev.dimension.flare.data.network.ai.AiCompletionService
import dev.dimension.flare.data.network.ai.OpenAIService
import dev.dimension.flare.deleteTestRootPath
import dev.dimension.flare.memoryDatabaseBuilder
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.DbAccountType
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.UiTranslatableText
import dev.dimension.flare.ui.model.createSampleStatus
import dev.dimension.flare.ui.model.createSampleUser
import dev.dimension.flare.ui.render.TranslationDocument
import dev.dimension.flare.ui.render.TranslationTokenKind
import dev.dimension.flare.ui.render.toUi
import dev.dimension.flare.ui.render.toUiPlainText
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class PreTranslationServiceProfileAndFeedTest : RobolectricTest() {
    private val root = createTestRootPath()
    private val appDataStore = AppDataStore(OkioFileStorage(createTestFileSystem(), root))
    private lateinit var db: CacheDatabase
    private lateinit var scope: CoroutineScope
    private lateinit var service: PreTranslationService
    private val requests = mutableListOf<String>()
    private var detectedLanguageToReturn: String? = null

    @BeforeTest
    fun setup() =
        runTest {
            db =
                Room
                    .memoryDatabaseBuilder<CacheDatabase>()
                    .setDriver(createDatabaseDriver())
                    .setQueryCoroutineContext(Dispatchers.Unconfined)
                    .build()
        }

    @AfterTest
    fun tearDown() {
        if (::scope.isInitialized) scope.cancel()
        db.close()
        deleteTestRootPath(root)
    }

    @Test
    fun manualRetryTranslatesGuestFeedWhenPreTranslateDisabledAndPersistsDetectedSourceLanguage() =
        runTest {
            appDataStore.appSettingsStore.updateData {
                it.copy(
                    language = Locale.language,
                    translateConfig = aiPreTranslateConfig().copy(preTranslate = false),
                )
            }
            detectedLanguageToReturn = "ja"
            startService()
            val feed =
                UiTimelineV2.Feed(
                    title = "Morning Digest",
                    description = "Latest news from around the world",
                    url = "https://example.com/feed/guest-1",
                    createdAt = Instant.fromEpochMilliseconds(1_000L).toUi(),
                    source = UiTimelineV2.Feed.Source(name = "Example Feed", icon = null),
                    accountType = AccountType.Guest,
                )
            val saved = saveFeed(feed)

            service.retryStatus(AccountType.Guest, feed.statusKey)

            val completed = awaitTranslation(saved.id) { it.status == TranslationStatus.Completed }
            assertEquals(TranslationDisplayMode.Translated, completed.displayMode)
            assertEquals("Morning Digest (translated)", completed.payload?.title?.raw)
            assertEquals("Latest news from around the world (translated)", completed.payload?.description?.raw)
            assertEquals("ja", completed.payload?.detectedSourceLanguage)
            assertEquals(listOf(saved.id), requests)
        }

    @Test
    fun autoEnqueueWithEmptySourceLanguagesSkipsSameLanguageViaLanguageDetector() =
        runTest {
            appDataStore.appSettingsStore.updateData {
                it.copy(
                    language = Locale.language,
                    translateConfig = aiPreTranslateConfig().copy(preTranslate = true),
                )
            }
            startService()
            val post =
                createPost(
                    key = "same-lang-detected",
                    original = sampleTextForLanguage(Locale.language),
                    sourceLanguages = emptyList(),
                )
            val saved = savePost(post)

            service.enqueueStatuses(listOf(saved))

            val skipped = awaitTranslation(saved.id) { it.status == TranslationStatus.Skipped }
            assertEquals(PreTranslationStoreSupport.SKIPPED_SAME_LANGUAGE_REASON, skipped.statusReason)
            runCurrent()
            assertTrue(requests.isEmpty())
        }

    @Test
    fun autoEnqueueWithEmptySourceLanguagesSkipsExcludedLanguageViaLanguageDetector() =
        runTest {
            val excludedLanguage = if (canonicalTranslationLanguage(Locale.language) == "ja") "ko" else "ja"
            appDataStore.appSettingsStore.updateData {
                it.copy(
                    language = Locale.language,
                    translateConfig =
                        aiPreTranslateConfig().copy(
                            preTranslate = true,
                            autoTranslateExcludedLanguages = listOf(excludedLanguage),
                        ),
                )
            }
            startService()
            val post =
                createPost(
                    key = "excluded-lang-detected",
                    original = sampleTextForLanguage(excludedLanguage),
                    sourceLanguages = emptyList(),
                )
            val saved = savePost(post)

            service.enqueueStatuses(listOf(saved))

            val skipped = awaitTranslation(saved.id) { it.status == TranslationStatus.Skipped }
            assertEquals(PreTranslationStoreSupport.SKIPPED_EXCLUDED_LANGUAGE_REASON, skipped.statusReason)
            runCurrent()
            assertTrue(requests.isEmpty())
        }

    @Test
    fun manualRetryTranslatesPostsPreviouslySkippedAsExcludedOrSameLanguage() =
        runTest {
            val providerCacheKey = aiPreTranslateConfig().provider.cacheKey()
            appDataStore.appSettingsStore.updateData {
                it.copy(
                    language = Locale.language,
                    translateConfig =
                        aiPreTranslateConfig().copy(
                            preTranslate = false,
                            autoTranslateExcludedLanguages = listOf(Locale.language),
                        ),
                )
            }
            detectedLanguageToReturn = "en"
            startService()

            val cases =
                listOf(
                    "skipped-excluded" to PreTranslationStoreSupport.SKIPPED_EXCLUDED_LANGUAGE_REASON,
                    "skipped-same" to PreTranslationStoreSupport.SKIPPED_SAME_LANGUAGE_REASON,
                )
            cases.forEach { (key, reason) ->
                val post =
                    createPost(
                        key = key,
                        original = "Manual override sentence",
                        sourceLanguages = listOf(Locale.language),
                    )
                val saved = savePost(post)
                val sourcePayload = requireNotNull(post.translationPayload())
                db.translationDao().insert(
                    DbTranslation(
                        entityType = TranslationEntityType.Status,
                        entityKey = saved.id,
                        targetLanguage = Locale.language,
                        sourceHash = sourcePayload.sourceHash(providerCacheKey),
                        status = TranslationStatus.Skipped,
                        statusReason = reason,
                        updatedAt = 1L,
                    ),
                )

                service.retryStatus(post.accountType, post.statusKey)

                val completed = awaitTranslation(saved.id) { it.status == TranslationStatus.Completed }
                assertEquals(TranslationDisplayMode.Translated, completed.displayMode)
                assertEquals("Manual override sentence (translated)", completed.payload?.content?.raw)
                assertEquals("en", completed.payload?.detectedSourceLanguage)
            }
            assertEquals(
                cases.map { (key, _) ->
                    val sample = createSampleStatus(createSampleUser())
                    statusTranslationEntityKey(sample.accountType, sample.statusKey.copy(id = key))
                },
                requests,
            )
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
                    translatedJson(document, detectedLanguageToReturn)
                },
            )
    }

    private fun createPost(
        key: String,
        original: String,
        sourceLanguages: List<String>,
    ): UiTimelineV2.Post {
        val sample = createSampleStatus(createSampleUser())
        return sample.copy(
            platformId = "xQt",
            statusKey = sample.statusKey.copy(id = key),
            sourceLanguages = persistentListOf(*sourceLanguages.toTypedArray()),
            content = UiTranslatableText(original.toUiPlainText(sourceLanguages)),
        )
    }

    private suspend fun savePost(post: UiTimelineV2.Post): DbStatus {
        val item = TimelinePagingMapper.toDb(post, "translation-test")
        saveToDatabase(db, listOf(item))
        return item.status.status.data
    }

    private suspend fun saveFeed(feed: UiTimelineV2.Feed): DbStatus {
        val dbStatus =
            DbStatus(
                statusKey = feed.statusKey,
                accountType = feed.accountType as DbAccountType,
                content = feed,
                renderHash = feed.renderHash,
            )
        db.statusDao().insert(dbStatus)
        return dbStatus
    }

    private suspend fun awaitTranslation(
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

    private fun sampleTextForLanguage(languageTag: String): String =
        when (canonicalTranslationLanguage(languageTag)) {
            "zh-hant" -> "這是一段繁體中文的測試內容，用來確認自動語言偵測可以正確略過。"
            "zh-hans", "zh" -> "这是一段简体中文的测试内容，用来确认自动语言检测可以正确跳过。"
            "ja" -> "これは自動言語検出が正しくスキップされるか確認するためのテスト文章です。"
            "ko" -> "이것은 자동 언어 감지가 올바르게 건너뛰어지는지 확인하기 위한 테스트 문장입니다."
            else -> "This is a simple English sentence that should be detected as the same language."
        }

    private fun translatedJson(
        document: PreTranslationBatchDocument,
        detectedSourceLanguage: String?,
    ): String =
        document
            .copy(
                items =
                    document.items.map { item ->
                        item.copy(
                            detectedSourceLanguage = detectedSourceLanguage,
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
}

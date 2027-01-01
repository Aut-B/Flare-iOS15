package dev.dimension.flare.data.translation

import dev.dimension.flare.common.Locale
import dev.dimension.flare.common.decodeJson
import dev.dimension.flare.common.encodeJson
import dev.dimension.flare.data.database.cache.CacheDatabase
import dev.dimension.flare.data.database.cache.connect
import dev.dimension.flare.data.database.cache.dao.DbStatusVersion
import dev.dimension.flare.data.database.cache.dao.DbUserVersion
import dev.dimension.flare.data.database.cache.model.DbStatus
import dev.dimension.flare.data.database.cache.model.DbTranslation
import dev.dimension.flare.data.database.cache.model.DbUser
import dev.dimension.flare.data.database.cache.model.TranslationDisplayMode
import dev.dimension.flare.data.database.cache.model.TranslationEntityType
import dev.dimension.flare.data.database.cache.model.TranslationPayload
import dev.dimension.flare.data.database.cache.model.TranslationStatus
import dev.dimension.flare.data.database.cache.model.effectiveTranslationCacheKey
import dev.dimension.flare.data.database.cache.model.matchesPlatformTranslation
import dev.dimension.flare.data.database.cache.model.platformTranslationPayload
import dev.dimension.flare.data.database.cache.model.profileTranslationEntityKey
import dev.dimension.flare.data.database.cache.model.sourceHash
import dev.dimension.flare.data.database.cache.model.statusTranslationEntityKey
import dev.dimension.flare.data.database.cache.model.translationEntityKey
import dev.dimension.flare.data.database.cache.model.translationPayload
import dev.dimension.flare.data.datastore.AppDataStore
import dev.dimension.flare.data.datastore.model.AppSettings
import dev.dimension.flare.data.network.ai.AiCompletionService
import dev.dimension.flare.data.repository.tryRun
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.DbAccountType
import dev.dimension.flare.model.MicroBlogKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlin.time.Clock
import kotlin.time.Duration

internal interface PreTranslationService {
    fun enqueueStatuses(
        statuses: List<DbStatus>,
        allowLongText: Boolean = false,
    )

    fun enqueueProfile(user: DbUser)

    fun retryStatus(
        accountType: AccountType,
        statusKey: MicroBlogKey,
    )

    fun setStatusDisplayMode(
        accountType: AccountType,
        statusKey: MicroBlogKey,
        mode: TranslationDisplayMode,
    )

    fun retryProfile(userKey: MicroBlogKey)

    fun setProfileDisplayMode(
        userKey: MicroBlogKey,
        mode: TranslationDisplayMode,
    )
}

internal data object NoopPreTranslationService : PreTranslationService {
    override fun enqueueStatuses(
        statuses: List<DbStatus>,
        allowLongText: Boolean,
    ) = Unit

    override fun enqueueProfile(user: DbUser) = Unit

    override fun retryStatus(
        accountType: AccountType,
        statusKey: MicroBlogKey,
    ) = Unit

    override fun setStatusDisplayMode(
        accountType: AccountType,
        statusKey: MicroBlogKey,
        mode: TranslationDisplayMode,
    ) = Unit

    override fun retryProfile(userKey: MicroBlogKey) = Unit

    override fun setProfileDisplayMode(
        userKey: MicroBlogKey,
        mode: TranslationDisplayMode,
    ) = Unit
}

internal class OnlinePreTranslationService(
    private val database: CacheDatabase,
    private val appDataStore: AppDataStore,
    private val aiCompletionService: AiCompletionService,
    private val coroutineScope: CoroutineScope,
    private val batchTranslator: suspend (
        AppSettings,
        AiCompletionService,
        String,
        PreTranslationBatchDocument,
        String,
        String,
    ) -> String? = TranslationProvider::translateBatchDocumentJson,
    private val startupCleanupDelay: Duration = Duration.ZERO,
) : PreTranslationService {
    private val sessionMutex = Mutex()
    private val executionSession =
        MutableStateFlow(
            PreTranslationExecutionSession(
                generation = 0L,
                executionKey = "",
                scope = createExecutionScope(),
            ),
        )
    private var nextGeneration: Long = 0L

    init {
        coroutineScope.launch {
            cleanupStaleInFlightTranslations()
        }
        coroutineScope.launch {
            combine(
                appDataStore.appSettingsStore.data,
                pluginTranslationServiceOrNull()?.providers ?: flowOf(emptyList()),
            ) { settings, _ -> settings.preTranslationExecutionKey() }
                .distinctUntilChanged()
                .collect { executionKey ->
                    rotateExecutionSession(executionKey)
                }
        }
    }

    override fun enqueueStatuses(
        statuses: List<DbStatus>,
        allowLongText: Boolean,
    ) {
        val snapshot = statuses.distinctBy { it.id }
        if (snapshot.isEmpty()) {
            return
        }
        launchPreparedCandidates(requirePreTranslation = true) { settings ->
            prepareStatusCandidates(
                statuses = snapshot,
                targetLanguage = settings.targetLanguage,
                autoTranslateExcludedLanguages = settings.autoTranslateExcludedLanguages,
                providerCacheKey = settings.providerCacheKey,
                preferPlatformTranslation = settings.preferPlatformTranslation,
                allowLongText = allowLongText,
            )
        }
    }

    override fun enqueueProfile(user: DbUser) {
        launchPreparedCandidates(requirePreTranslation = true) { settings ->
            prepareProfileCandidate(
                user = user,
                targetLanguage = settings.targetLanguage,
                autoTranslateExcludedLanguages = settings.autoTranslateExcludedLanguages,
                providerCacheKey = settings.providerCacheKey,
            )
        }
    }

    override fun retryStatus(
        accountType: AccountType,
        statusKey: MicroBlogKey,
    ) {
        launchPreparedCandidates(
            requirePreTranslation = false,
            beforePrepare = {
                updateStatusDisplayMode(
                    accountType = accountType,
                    statusKey = statusKey,
                    mode = TranslationDisplayMode.Translated,
                )
            },
        ) { settings ->
            prepareRetryCandidates(
                accountType = accountType,
                statusKey = statusKey,
                targetLanguage = settings.targetLanguage,
                providerCacheKey = settings.providerCacheKey,
                preferPlatformTranslation = settings.preferPlatformTranslation,
            )
        }
    }

    override fun setStatusDisplayMode(
        accountType: AccountType,
        statusKey: MicroBlogKey,
        mode: TranslationDisplayMode,
    ) {
        coroutineScope.launch {
            updateStatusDisplayMode(
                accountType = accountType,
                statusKey = statusKey,
                mode = mode,
            )
        }
    }

    override fun retryProfile(userKey: MicroBlogKey) {
        launchPreparedCandidates(
            requirePreTranslation = false,
            beforePrepare = {
                updateProfileDisplayMode(
                    userKey = userKey,
                    mode = TranslationDisplayMode.Translated,
                )
            },
        ) { settings ->
            prepareProfileRetryCandidate(
                userKey = userKey,
                targetLanguage = settings.targetLanguage,
                providerCacheKey = settings.providerCacheKey,
            )
        }
    }

    override fun setProfileDisplayMode(
        userKey: MicroBlogKey,
        mode: TranslationDisplayMode,
    ) {
        coroutineScope.launch {
            updateProfileDisplayMode(
                userKey = userKey,
                mode = mode,
            )
        }
    }

    private fun launchPreparedCandidates(
        requirePreTranslation: Boolean,
        beforePrepare: suspend () -> Unit = {},
        prepareCandidates: suspend (ActivePreTranslationSettings) -> PreparedTranslationBatch,
    ) {
        coroutineScope.launch {
            val settings = activeTranslationSettings(requirePreTranslation = requirePreTranslation) ?: return@launch
            val session = executionSessionFor(settings) ?: return@launch
            session.scope.launch {
                beforePrepare()
                processPreparedCandidates(
                    session = session,
                    settings = settings,
                    prepareCandidates = { prepareCandidates(settings) },
                )
            }
        }
    }

    private suspend fun updateStatusDisplayMode(
        accountType: AccountType,
        statusKey: MicroBlogKey,
        mode: TranslationDisplayMode,
    ) {
        database.translationDao().updateDisplayMode(
            entityType = TranslationEntityType.Status,
            entityKey = statusTranslationEntityKey(accountType, statusKey),
            targetLanguage = currentTargetLanguage(),
            displayMode = mode,
            updatedAt = Clock.System.now().toEpochMilliseconds(),
        )
    }

    private suspend fun updateProfileDisplayMode(
        userKey: MicroBlogKey,
        mode: TranslationDisplayMode,
    ) {
        database.translationDao().updateDisplayMode(
            entityType = TranslationEntityType.Profile,
            entityKey = profileTranslationEntityKey(userKey),
            targetLanguage = currentTargetLanguage(),
            displayMode = mode,
            updatedAt = Clock.System.now().toEpochMilliseconds(),
        )
    }

    private suspend fun rotateExecutionSession(executionKey: String): PreTranslationExecutionSession =
        sessionMutex.withLock {
            val current = executionSession.value
            if (current.executionKey == executionKey) {
                return@withLock current
            }
            current.scope.coroutineContext[Job]?.cancel()
            if (current.executionKey.isNotEmpty()) {
                database.translationDao().deleteInFlight()
            }
            createExecutionSession(executionKey).also {
                executionSession.value = it
            }
        }

    private suspend fun executionSessionFor(settings: ActivePreTranslationSettings): PreTranslationExecutionSession? {
        executionSession.value
            .takeIf { it.executionKey == settings.executionKey }
            ?.let {
                return it
            }
        val latestExecutionKey =
            appDataStore.appSettingsStore.data
                .first()
                .preTranslationExecutionKey()
        if (latestExecutionKey != settings.executionKey) {
            return null
        }
        return rotateExecutionSession(latestExecutionKey)
    }

    private fun createExecutionSession(executionKey: String): PreTranslationExecutionSession {
        nextGeneration += 1
        return PreTranslationExecutionSession(
            generation = nextGeneration,
            executionKey = executionKey,
            scope = createExecutionScope(),
        )
    }

    private fun createExecutionScope(): CoroutineScope =
        CoroutineScope(
            coroutineScope.coroutineContext +
                SupervisorJob(coroutineScope.coroutineContext[Job]),
        )

    private suspend fun ensureCurrentExecutionSession(session: PreTranslationExecutionSession) {
        currentCoroutineContext().ensureActive()
        if (
            executionSession.value.generation != session.generation ||
            executionSession.value.executionKey != session.executionKey
        ) {
            throw CancellationException("Pre-translation session rotated")
        }
    }

    private suspend fun processPreparedCandidates(
        session: PreTranslationExecutionSession,
        settings: ActivePreTranslationSettings,
        prepareCandidates: suspend () -> PreparedTranslationBatch,
    ) {
        val providerCandidates = mutableListOf<PreparedTranslationCandidate>()
        var remainingAttempts = 2
        while (remainingAttempts > 0) {
            remainingAttempts -= 1
            ensureCurrentExecutionSession(session)
            val prepared = prepareCandidates()
            if (prepared.isEmpty) {
                break
            }
            val commitResult =
                database.connect {
                    ensureCurrentExecutionSession(session)
                    val updatedAt = Clock.System.now().toEpochMilliseconds()
                    val latestStatusVersions = loadLatestStatusVersions(prepared)
                    val latestUserVersions = loadLatestUserVersions(prepared)
                    var hasStaleExistingEntity = false

                    fun <T> List<T>.filterFresh(versionOf: (T) -> ObservedEntityVersion?): List<T> =
                        filter { entry ->
                            when (checkEntityVersion(versionOf(entry), latestStatusVersions, latestUserVersions)) {
                                EntityVersionCheck.Fresh -> true
                                EntityVersionCheck.StaleChanged -> {
                                    hasStaleExistingEntity = true
                                    false
                                }

                                EntityVersionCheck.Deleted -> false
                            }
                        }

                    val freshPrepared =
                        PreparedTranslationBatch(
                            skipped = prepared.skipped.filterFresh { it.observedEntityVersion },
                            platformCompleted = prepared.platformCompleted.filterFresh { it.observedEntityVersion },
                            providerPending = prepared.providerPending.filterFresh { it.observedEntityVersion },
                        )
                    if (freshPrepared.isEmpty) {
                        return@connect CommitPreparedResult(
                            providerCandidates = emptyList(),
                            hasStaleExistingEntity = hasStaleExistingEntity,
                        )
                    }
                    val latestByKey = loadLatestTranslations(freshPrepared)
                    val rowsToInsert = mutableListOf<DbTranslation>()
                    val activeProviderCandidates = mutableListOf<PreparedTranslationCandidate>()
                    freshPrepared.skipped.forEach { entry ->
                        reconcileSkippedTranslation(
                            entry = entry,
                            latest = latestByKey[entry.record.entityType to entry.record.entityKey],
                            updatedAt = updatedAt,
                        )?.let(rowsToInsert::add)
                    }
                    freshPrepared.platformCompleted.forEach { entry ->
                        reconcilePlatformCandidate(
                            entry = entry,
                            latest = latestByKey[entry.candidate.entityType to entry.candidate.entityKey],
                            updatedAt = updatedAt,
                        )?.let(rowsToInsert::add)
                    }
                    freshPrepared.providerPending.forEach { entry ->
                        reconcileProviderCandidate(
                            entry = entry,
                            latest = latestByKey[entry.candidate.entityType to entry.candidate.entityKey],
                        )?.let { reconciled ->
                            activeProviderCandidates += reconciled
                            rowsToInsert +=
                                PreTranslationStoreSupport.toDbTranslation(
                                    candidate = reconciled,
                                    status = TranslationStatus.Pending,
                                    updatedAt = updatedAt,
                                )
                        }
                    }
                    if (rowsToInsert.isNotEmpty()) {
                        database.translationDao().insertAll(rowsToInsert)
                    }
                    CommitPreparedResult(
                        providerCandidates = activeProviderCandidates,
                        hasStaleExistingEntity = hasStaleExistingEntity,
                    )
                }
            providerCandidates += commitResult.providerCandidates
            if (!commitResult.hasStaleExistingEntity) {
                break
            }
        }
        if (providerCandidates.isEmpty()) {
            return
        }
        session.semaphore.withPermit {
            ensureCurrentExecutionSession(session)
            translatePreparedCandidates(
                session = session,
                settings = settings,
                candidates = providerCandidates,
            )
        }
    }

    private suspend fun activeTranslationSettings(requirePreTranslation: Boolean): ActivePreTranslationSettings? {
        val appSettings = appDataStore.appSettingsStore.data.first()
        val targetLanguage = currentTargetLanguage()
        val canTranslate =
            if (requirePreTranslation) {
                appSettings.translateConfig.preTranslate
            } else {
                true
            }
        if (!canTranslate || targetLanguage.isBlank()) {
            return null
        }
        return ActivePreTranslationSettings(
            targetLanguage = targetLanguage,
            autoTranslateExcludedLanguages = appSettings.translateConfig.autoTranslateExcludedLanguages,
            appSettings = appSettings,
            providerCacheKey = appSettings.translationProviderCacheKey(),
            preferPlatformTranslation =
                appSettings.translateConfig.preTranslate && appSettings.translateConfig.preferPlatformTranslation,
            executionKey = appSettings.preTranslationExecutionKey(),
        )
    }

    private fun currentTargetLanguage(): String = Locale.language

    private suspend fun cleanupStaleInFlightTranslations() {
        try {
            if (startupCleanupDelay > Duration.ZERO) {
                delay(startupCleanupDelay)
            }
            val updatedAt = Clock.System.now().toEpochMilliseconds()
            val staleBefore = updatedAt - PreTranslationStoreSupport.STALE_TRANSLATION_TIMEOUT.inWholeMilliseconds
            if (!database.translationDao().hasStaleInFlight(staleBefore = staleBefore)) {
                return
            }
            database.translationDao().markStaleInFlightAsFailed(
                staleBefore = staleBefore,
                statusReason = PreTranslationStoreSupport.FAILED_STALE_IN_FLIGHT_REASON,
                updatedAt = updatedAt,
            )
        } catch (error: Exception) {
            if (error is CancellationException) throw error
        }
    }

    private suspend fun prepareRetryCandidates(
        accountType: AccountType,
        statusKey: MicroBlogKey,
        targetLanguage: String,
        providerCacheKey: String,
        preferPlatformTranslation: Boolean,
    ): PreparedTranslationBatch {
        val dbAccountType = accountType as? DbAccountType ?: return PreparedTranslationBatch()
        val status =
            database
                .statusDao()
                .getWithReferencesSync(
                    statusKey = statusKey,
                    accountType = dbAccountType,
                ) ?: return PreparedTranslationBatch()
        return prepareStatusCandidates(
            statuses = listOfNotNull(status.status.data) + status.references.mapNotNull { it.status?.data },
            targetLanguage = targetLanguage,
            autoTranslateExcludedLanguages = emptyList(),
            providerCacheKey = providerCacheKey,
            preferPlatformTranslation = preferPlatformTranslation,
            allowLongText = true,
            preferredDisplayMode = TranslationDisplayMode.Translated,
            isManualRequest = true,
        )
    }

    private suspend fun prepareProfileRetryCandidate(
        userKey: MicroBlogKey,
        targetLanguage: String,
        providerCacheKey: String,
    ): PreparedTranslationBatch {
        val user = database.userDao().getByKeys(listOf(userKey)).firstOrNull() ?: return PreparedTranslationBatch()
        return prepareProfileCandidate(
            user = user,
            targetLanguage = targetLanguage,
            autoTranslateExcludedLanguages = emptyList(),
            providerCacheKey = providerCacheKey,
            preferredDisplayMode = TranslationDisplayMode.Translated,
            isManualRequest = true,
            fromStorage = true,
        )
    }

    private suspend fun prepareStatusCandidates(
        statuses: List<DbStatus>,
        targetLanguage: String,
        autoTranslateExcludedLanguages: List<String>,
        providerCacheKey: String,
        preferPlatformTranslation: Boolean,
        allowLongText: Boolean,
        preferredDisplayMode: TranslationDisplayMode? = null,
        isManualRequest: Boolean = false,
    ): PreparedTranslationBatch {
        // A share picker can hold an older snapshot after the timeline saves an edit.
        val storedById =
            statuses
                .map { it.id }
                .chunked(500)
                .flatMap { database.pagingTimelineDao().getPageStatuses(it) }
                .associateBy { it.id }
        val deduplicated = statuses.mapNotNull { storedById[it.id] }.distinctBy { it.translationEntityKey() }
        if (deduplicated.isEmpty()) {
            return PreparedTranslationBatch()
        }
        val existingByKey =
            deduplicated
                .map { it.translationEntityKey() }
                .chunked(500)
                .flatMap { chunk ->
                    database.translationDao().getByEntityKeys(
                        entityType = TranslationEntityType.Status,
                        entityKeys = chunk,
                        targetLanguage = targetLanguage,
                    )
                }.associateBy { it.entityKey }
        val now = Clock.System.now().toEpochMilliseconds()
        val skipped = mutableListOf<PreparedSkippedTranslation>()
        val platformCompleted = mutableListOf<PreparedCandidateEntry>()
        val providerPending = mutableListOf<PreparedCandidateEntry>()
        deduplicated.forEach { status ->
            val entityKey = status.translationEntityKey()
            val sourcePayload = status.content.translationPayload() ?: return@forEach
            val existing = existingByKey[entityKey]
            val platformCacheKey = status.content.effectiveTranslationCacheKey(providerCacheKey, preferPlatformTranslation = true)
            val platformPayload =
                if (preferPlatformTranslation) {
                    status.content.platformTranslationPayload()
                        ?: existing
                            ?.takeIf {
                                it.status == TranslationStatus.Completed &&
                                    it.matchesPlatformTranslation(sourcePayload, platformCacheKey)
                            }?.payload
                } else {
                    null
                }
            when (
                val outcome =
                    prepareCandidate(
                        entityType = TranslationEntityType.Status,
                        entityKey = entityKey,
                        payload = sourcePayload,
                        sourceLanguages = PreTranslationContentRules.sourceLanguages(status.content),
                        existing = existing,
                        targetLanguage = targetLanguage,
                        autoTranslateExcludedLanguages = autoTranslateExcludedLanguages,
                        providerCacheKey = providerCacheKey,
                        now = now,
                        allowLongText = allowLongText,
                        preferredDisplayMode = preferredDisplayMode,
                        platformPayload = platformPayload,
                        platformCacheKey = platformCacheKey.takeIf { platformPayload != null },
                        isManualRequest = isManualRequest,
                        observedEntityVersion =
                            ObservedEntityVersion.Status(
                                statusId = status.id,
                                contentFingerprint = status.contentFingerprint,
                                renderHash = status.renderHash,
                            ),
                    )
            ) {
                PreparedCandidateOutcome.None -> Unit
                is PreparedCandidateOutcome.Skipped -> skipped += outcome.entry
                is PreparedCandidateOutcome.Candidate ->
                    if (outcome.entry.candidate.platformPayload != null) {
                        platformCompleted += outcome.entry
                    } else {
                        providerPending += outcome.entry
                    }
            }
        }
        return PreparedTranslationBatch(
            skipped = skipped,
            platformCompleted = platformCompleted,
            providerPending = providerPending,
        )
    }

    private suspend fun prepareProfileCandidate(
        user: DbUser,
        targetLanguage: String,
        autoTranslateExcludedLanguages: List<String>,
        providerCacheKey: String,
        preferredDisplayMode: TranslationDisplayMode? = null,
        isManualRequest: Boolean = false,
        fromStorage: Boolean = false,
    ): PreparedTranslationBatch {
        val storedUser =
            if (fromStorage) {
                user
            } else {
                database.userDao().getByKeys(listOf(user.userKey)).firstOrNull()
            }
        val effectiveUser = storedUser ?: user
        val observedEntityVersion =
            storedUser?.let {
                ObservedEntityVersion.Profile(
                    userKey = it.userKey,
                    contentFingerprint = it.contentFingerprint,
                )
            }
        return when (
            val outcome =
                prepareCandidate(
                    entityType = TranslationEntityType.Profile,
                    entityKey = effectiveUser.translationEntityKey(),
                    payload = effectiveUser.content.translationPayload(),
                    sourceLanguages = effectiveUser.content.sourceLanguages,
                    existing =
                        database
                            .translationDao()
                            .get(
                                entityType = TranslationEntityType.Profile,
                                entityKey = effectiveUser.translationEntityKey(),
                                targetLanguage = targetLanguage,
                            ),
                    targetLanguage = targetLanguage,
                    autoTranslateExcludedLanguages = autoTranslateExcludedLanguages,
                    providerCacheKey = providerCacheKey,
                    now = Clock.System.now().toEpochMilliseconds(),
                    allowLongText = true,
                    preferredDisplayMode = preferredDisplayMode,
                    isManualRequest = isManualRequest,
                    observedEntityVersion = observedEntityVersion,
                )
        ) {
            PreparedCandidateOutcome.None -> PreparedTranslationBatch()
            is PreparedCandidateOutcome.Skipped -> PreparedTranslationBatch(skipped = listOf(outcome.entry))
            is PreparedCandidateOutcome.Candidate -> PreparedTranslationBatch(providerPending = listOf(outcome.entry))
        }
    }

    private fun prepareCandidate(
        entityType: TranslationEntityType,
        entityKey: String,
        payload: TranslationPayload?,
        sourceLanguages: List<String>,
        existing: DbTranslation?,
        targetLanguage: String,
        autoTranslateExcludedLanguages: List<String>,
        providerCacheKey: String,
        now: Long,
        allowLongText: Boolean,
        preferredDisplayMode: TranslationDisplayMode? = null,
        platformPayload: TranslationPayload? = null,
        platformCacheKey: String? = null,
        isManualRequest: Boolean = false,
        observedEntityVersion: ObservedEntityVersion? = null,
    ): PreparedCandidateOutcome {
        if (payload == null) {
            return PreparedCandidateOutcome.None
        }
        if (!allowLongText && payload.content?.isLongText == true) {
            return PreparedCandidateOutcome.None
        }
        val sourceHash = payload.sourceHash(platformCacheKey ?: providerCacheKey)
        val displayMode = preferredDisplayMode ?: existing?.displayMode ?: TranslationDisplayMode.Auto
        val sourceDocument = PreTranslationPayloadSupport.toBatchPayload(payload, targetLanguage)
        val sampleText = payload.sampleText()
        val skipReason =
            if (PreTranslationContentRules.isNonTranslatableOnly(payload)) {
                PreTranslationStoreSupport.SKIPPED_NON_TRANSLATABLE_ONLY_REASON
            } else {
                val autoSkipReason =
                    if (isManualRequest) {
                        null
                    } else {
                        TranslationBarPolicy.autoTranslationSkipReason(
                            sourceLanguages = sourceLanguages,
                            sampleText = sampleText,
                            targetLanguage = targetLanguage,
                            excludedLanguages = autoTranslateExcludedLanguages,
                        )
                    }
                when {
                    autoSkipReason == TranslationBarPolicy.AutoTranslationSkipReason.SameLanguage -> {
                        PreTranslationStoreSupport.SKIPPED_SAME_LANGUAGE_REASON
                    }

                    autoSkipReason == TranslationBarPolicy.AutoTranslationSkipReason.ExcludedLanguage -> {
                        PreTranslationStoreSupport.SKIPPED_EXCLUDED_LANGUAGE_REASON
                    }

                    PreTranslationPayloadSupport.isEmpty(sourceDocument) -> {
                        PreTranslationStoreSupport.SKIPPED_EMPTY_REASON
                    }

                    else -> {
                        null
                    }
                }
            }
        if (skipReason != null) {
            val providerSourceHash = payload.sourceHash(providerCacheKey)
            val platformSourceHash = platformCacheKey?.let { payload.sourceHash(it) }
            if (existing != null && existing.displayMode != TranslationDisplayMode.Auto) {
                val matchesProvider = existing.sourceHash == providerSourceHash
                val matchesPlatform = platformCacheKey != null && existing.matchesPlatformTranslation(payload, platformCacheKey)
                if (matchesProvider || matchesPlatform) return PreparedCandidateOutcome.None
            }
            val skippedRecord =
                PreTranslationStoreSupport.buildSkippedTranslationIfNeeded(
                    entityType = entityType,
                    entityKey = entityKey,
                    targetLanguage = targetLanguage,
                    sourceHash = sourceHash,
                    displayMode = displayMode,
                    existing = existing,
                    statusReason = skipReason,
                    updatedAt = now,
                ) ?: return PreparedCandidateOutcome.None
            return PreparedCandidateOutcome.Skipped(
                PreparedSkippedTranslation(
                    record = skippedRecord,
                    observedExisting = existing,
                    providerSourceHash = providerSourceHash,
                    platformSourceHash = platformSourceHash,
                    observedEntityVersion = observedEntityVersion,
                ),
            )
        }
        val canManuallyRetrySkipped =
            isManualRequest &&
                existing?.status == TranslationStatus.Skipped &&
                existing.statusReason != PreTranslationStoreSupport.SKIPPED_NON_TRANSLATABLE_ONLY_REASON &&
                existing.statusReason != PreTranslationStoreSupport.SKIPPED_EMPTY_REASON
        if (
            !canManuallyRetrySkipped &&
            !PreTranslationStoreSupport.shouldTranslate(existing = existing, sourceHash = sourceHash) &&
            (platformPayload == null || existing?.payload == platformPayload)
        ) {
            return PreparedCandidateOutcome.None
        }
        return PreparedCandidateOutcome.Candidate(
            PreparedCandidateEntry(
                candidate =
                    PreparedTranslationCandidate(
                        entityType = entityType,
                        entityKey = entityKey,
                        targetLanguage = targetLanguage,
                        sourceHash = sourceHash,
                        sourcePayload = payload,
                        sourceDocument = sourceDocument,
                        attemptCount = (existing?.attemptCount ?: 0) + 1,
                        displayMode = displayMode,
                        platformPayload = platformPayload,
                    ),
                observedExisting = existing,
                isManualRequest = isManualRequest,
                observedEntityVersion = observedEntityVersion,
            ),
        )
    }

    private suspend fun loadLatestStatusVersions(
        prepared: PreparedTranslationBatch,
    ): Map<String, DbStatusVersion> {
        val statusIds =
            prepared
                .observedEntityVersions()
                .mapNotNull { (it as? ObservedEntityVersion.Status)?.statusId }
                .distinct()
        if (statusIds.isEmpty()) {
            return emptyMap()
        }
        return statusIds
            .chunked(500)
            .flatMap { chunk -> database.statusDao().getVersions(chunk) }
            .associateBy { it.id }
    }

    private suspend fun loadLatestUserVersions(
        prepared: PreparedTranslationBatch,
    ): Map<MicroBlogKey, DbUserVersion> {
        val userKeys =
            prepared
                .observedEntityVersions()
                .mapNotNull { (it as? ObservedEntityVersion.Profile)?.userKey }
                .distinct()
        if (userKeys.isEmpty()) {
            return emptyMap()
        }
        return userKeys
            .chunked(500)
            .flatMap { chunk -> database.userDao().getVersionsByKeys(chunk) }
            .associateBy { it.userKey }
    }

    private fun checkEntityVersion(
        observed: ObservedEntityVersion?,
        latestStatusVersions: Map<String, DbStatusVersion>,
        latestUserVersions: Map<MicroBlogKey, DbUserVersion>,
    ): EntityVersionCheck =
        when (observed) {
            null -> EntityVersionCheck.Fresh
            is ObservedEntityVersion.Status -> {
                val latest = latestStatusVersions[observed.statusId]
                when {
                    latest == null -> EntityVersionCheck.Deleted
                    latest.contentFingerprint == observed.contentFingerprint && latest.renderHash == observed.renderHash -> {
                        EntityVersionCheck.Fresh
                    }

                    else -> EntityVersionCheck.StaleChanged
                }
            }

            is ObservedEntityVersion.Profile -> {
                val latest = latestUserVersions[observed.userKey]
                when {
                    latest == null -> EntityVersionCheck.Deleted
                    latest.contentFingerprint == observed.contentFingerprint -> EntityVersionCheck.Fresh
                    else -> EntityVersionCheck.StaleChanged
                }
            }
        }

    private suspend fun loadLatestTranslations(
        prepared: PreparedTranslationBatch,
    ): Map<Pair<TranslationEntityType, String>, DbTranslation> {
        val lookupKeys =
            buildList {
                prepared.skipped.forEach { add(Triple(it.record.entityType, it.record.targetLanguage, it.record.entityKey)) }
                prepared.platformCompleted.forEach {
                    add(Triple(it.candidate.entityType, it.candidate.targetLanguage, it.candidate.entityKey))
                }
                prepared.providerPending.forEach {
                    add(Triple(it.candidate.entityType, it.candidate.targetLanguage, it.candidate.entityKey))
                }
            }
        return lookupKeys
            .groupBy({ it.first to it.second }, { it.third })
            .flatMap { (typeAndLanguage, keys) ->
                keys
                    .distinct()
                    .chunked(500)
                    .flatMap { chunk ->
                        database.translationDao().getByEntityKeys(
                            entityType = typeAndLanguage.first,
                            entityKeys = chunk,
                            targetLanguage = typeAndLanguage.second,
                        )
                    }
            }.associateBy { it.entityType to it.entityKey }
    }

    private fun reconcileSkippedTranslation(
        entry: PreparedSkippedTranslation,
        latest: DbTranslation?,
        updatedAt: Long,
    ): DbTranslation? {
        val record = entry.record
        if (latest == null) {
            return record
        }
        if (PreTranslationStoreSupport.matchesSkipped(latest, record.sourceHash, record.statusReason.orEmpty())) {
            return null
        }
        if (
            latest.sourceHash == record.sourceHash &&
            (
                latest.status == TranslationStatus.Completed ||
                    latest.status == TranslationStatus.Pending ||
                    latest.status == TranslationStatus.Translating
            )
        ) {
            return null
        }
        if (
            latest.displayMode != TranslationDisplayMode.Auto &&
            (
                latest.sourceHash == entry.providerSourceHash ||
                    (entry.platformSourceHash != null && latest.sourceHash == entry.platformSourceHash)
            )
        ) {
            return null
        }
        return record.copy(
            displayMode = reconcileDisplayMode(record.displayMode, entry.observedExisting, latest),
            attemptCount = maxOf(record.attemptCount, latest.attemptCount),
            updatedAt = updatedAt,
        )
    }

    private fun reconcilePlatformCandidate(
        entry: PreparedCandidateEntry,
        latest: DbTranslation?,
        updatedAt: Long,
    ): DbTranslation? {
        val candidate = entry.candidate
        if (latest != null && latest.status == TranslationStatus.Completed && latest.sourceHash == candidate.sourceHash) {
            if (latest.payload == candidate.platformPayload || latest != entry.observedExisting) {
                return null
            }
        }
        val reconciled =
            candidate.copy(
                displayMode = reconcileDisplayMode(candidate.displayMode, entry.observedExisting, latest),
                attemptCount =
                    if (latest != null && latest.attemptCount >= candidate.attemptCount) {
                        latest.attemptCount + 1
                    } else {
                        candidate.attemptCount
                    },
            )
        return PreTranslationStoreSupport.toDbTranslation(
            candidate = reconciled,
            status = TranslationStatus.Completed,
            updatedAt = updatedAt,
            payload = reconciled.platformPayload,
        )
    }

    private fun reconcileProviderCandidate(
        entry: PreparedCandidateEntry,
        latest: DbTranslation?,
    ): PreparedTranslationCandidate? {
        val candidate = entry.candidate
        if (latest != null) {
            val canManuallyRetrySkipped =
                entry.isManualRequest &&
                    latest.status == TranslationStatus.Skipped &&
                    PreTranslationStoreSupport.canRetrySkippedManually(latest)
            if (
                !canManuallyRetrySkipped &&
                !PreTranslationStoreSupport.shouldTranslate(existing = latest, sourceHash = candidate.sourceHash)
            ) {
                return null
            }
        }
        return candidate.copy(
            displayMode = reconcileDisplayMode(candidate.displayMode, entry.observedExisting, latest),
            attemptCount =
                if (latest != null && latest.attemptCount >= candidate.attemptCount) {
                    latest.attemptCount + 1
                } else {
                    candidate.attemptCount
                },
        )
    }

    private fun reconcileDisplayMode(
        requestedMode: TranslationDisplayMode,
        observedExisting: DbTranslation?,
        latest: DbTranslation?,
    ): TranslationDisplayMode =
        when {
            latest == null -> requestedMode
            observedExisting != null && latest.displayMode != observedExisting.displayMode -> latest.displayMode
            observedExisting == null && latest.displayMode != TranslationDisplayMode.Auto -> latest.displayMode
            requestedMode == TranslationDisplayMode.Auto -> latest.displayMode
            else -> requestedMode
        }

    private suspend fun translatePreparedCandidates(
        session: PreTranslationExecutionSession,
        settings: ActivePreTranslationSettings,
        candidates: List<PreparedTranslationCandidate>,
    ) {
        PreTranslationStoreSupport
            .chunkCandidatesForBatching(candidates, settings.appSettings.translateConfig.provider)
            .forEach { batch ->
                translateBatch(
                    session = session,
                    settings = settings,
                    candidates = batch,
                )
            }
    }

    private suspend fun translateBatch(
        session: PreTranslationExecutionSession,
        settings: ActivePreTranslationSettings,
        candidates: List<PreparedTranslationCandidate>,
    ) {
        if (candidates.isEmpty()) {
            return
        }
        ensureCurrentExecutionSession(session)
        val startedAt = Clock.System.now().toEpochMilliseconds()
        val translatingRecords =
            candidates.map { candidate ->
                candidate to
                    PreTranslationStoreSupport.toDbTranslation(
                        candidate = candidate,
                        status = TranslationStatus.Translating,
                        updatedAt = startedAt,
                    )
            }
        val activeCandidates = updateInFlightTranslations(session, translatingRecords)
        if (activeCandidates.isEmpty()) {
            return
        }

        val failure =
            runBatchTranslationWithRetry(
                session = session,
                settings = settings,
                candidates = activeCandidates,
            ).exceptionOrNull()
        if (failure != null) {
            ensureCurrentExecutionSession(session)
            val failedAt = Clock.System.now().toEpochMilliseconds()
            val failedRecords =
                activeCandidates.map { candidate ->
                    candidate to
                        PreTranslationStoreSupport.toDbTranslation(
                            candidate = candidate,
                            status = TranslationStatus.Failed,
                            updatedAt = failedAt,
                            statusReason = failure.message,
                        )
                }
            updateInFlightTranslations(session, failedRecords)
        }
    }

    private suspend fun runBatchTranslationWithRetry(
        session: PreTranslationExecutionSession,
        settings: ActivePreTranslationSettings,
        candidates: List<PreparedTranslationCandidate>,
    ): Result<Unit> {
        var lastFailure: Throwable? = null
        repeat(PreTranslationStoreSupport.PRE_TRANSLATION_BATCH_MAX_ATTEMPTS) { attempt ->
            try {
                ensureCurrentExecutionSession(session)
                val sourceDocument =
                    PreTranslationBatchDocument(
                        targetLanguage = settings.targetLanguage,
                        items = candidates.map(PreTranslationStoreSupport::toBatchItem),
                    )
                val sourceJson =
                    sourceDocument.encodeJson(
                        PreTranslationBatchDocument.serializer(),
                    )
                val promptTemplate = AiPlaceholderTranslationSupport.buildPromptTemplate(sourceDocument)
                val prompt =
                    TranslationPromptFormatter.buildTranslatePrompt(
                        settings = settings.appSettings,
                        targetLanguage = settings.targetLanguage,
                        sourceTemplate = promptTemplate,
                    )
                val translatedJson =
                    batchTranslator(
                        settings.appSettings,
                        aiCompletionService,
                        sourceJson,
                        sourceDocument,
                        settings.targetLanguage,
                        prompt,
                    ) ?: error("Pre-translation returned empty response")
                ensureCurrentExecutionSession(session)
                settings.appSettings.withCurrentTranslationProvider(settings.providerCacheKey) {
                    applyBatchResult(
                        session = session,
                        translatedJson = translatedJson,
                        candidates = candidates,
                    )
                }
                return Result.success(Unit)
            } catch (throwable: Throwable) {
                if (throwable is CancellationException) {
                    throw throwable
                }
                lastFailure = throwable
                if (attempt < PreTranslationStoreSupport.PRE_TRANSLATION_BATCH_MAX_ATTEMPTS - 1) {
                    delay(PreTranslationStoreSupport.PRE_TRANSLATION_BATCH_RETRY_DELAY)
                }
            }
        }
        return Result.failure(requireNotNull(lastFailure))
    }

    private suspend fun applyBatchResult(
        session: PreTranslationExecutionSession,
        translatedJson: String,
        candidates: List<PreparedTranslationCandidate>,
    ) {
        ensureCurrentExecutionSession(session)
        val translatedDocument =
            TranslationResponseSanitizer
                .clean(translatedJson)
                .decodeJson(PreTranslationBatchDocument.serializer())
        val translatedItems = translatedDocument.items.associateBy { it.entityKey }
        val updatedAt = Clock.System.now().toEpochMilliseconds()
        val preparedRecords =
            candidates.map { candidate ->
                candidate to
                    tryRun {
                        val translatedItem =
                            translatedItems[candidate.entityKey]
                                ?: error("Missing translated item for ${candidate.entityKey}")
                        translatedDbTranslation(
                            candidate = candidate,
                            translatedItem = translatedItem,
                            updatedAt = updatedAt,
                        )
                    }.getOrElse { throwable ->
                        PreTranslationStoreSupport.toDbTranslation(
                            candidate = candidate,
                            status = TranslationStatus.Failed,
                            updatedAt = updatedAt,
                            statusReason = throwable.message,
                        )
                    }
            }
        updateInFlightTranslations(session, preparedRecords)
    }

    private suspend fun updateInFlightTranslations(
        session: PreTranslationExecutionSession,
        records: List<Pair<PreparedTranslationCandidate, DbTranslation>>,
    ): List<PreparedTranslationCandidate> =
        database.connect {
            ensureCurrentExecutionSession(session)
            records.mapNotNull { (candidate, record) ->
                val updated =
                    database.translationDao().updateInFlight(
                        id = record.id,
                        sourceHash = record.sourceHash,
                        attemptCount = record.attemptCount,
                        status = record.status,
                        payload = record.payload,
                        statusReason = record.statusReason,
                        updatedAt = record.updatedAt,
                    )
                candidate.takeIf { updated != 0 }
            }
        }

    private fun translatedDbTranslation(
        candidate: PreparedTranslationCandidate,
        translatedItem: PreTranslationBatchItem,
        updatedAt: Long,
    ): DbTranslation =
        when (translatedItem.status) {
            PreTranslationBatchItemStatus.Completed -> {
                val translatedPayload =
                    PreTranslationPayloadSupport.applyBatchPayload(
                        sourcePayload = candidate.sourcePayload,
                        sourceDocument = candidate.sourceDocument,
                        translatedDocument = translatedItem.payload ?: error("Missing translated payload"),
                    )
                if (translatedPayload == candidate.sourcePayload) {
                    PreTranslationStoreSupport.toDbTranslation(
                        candidate = candidate,
                        status = TranslationStatus.Skipped,
                        updatedAt = updatedAt,
                        statusReason = PreTranslationStoreSupport.SKIPPED_UNCHANGED_REASON,
                    )
                } else {
                    PreTranslationStoreSupport.toDbTranslation(
                        candidate = candidate,
                        status = TranslationStatus.Completed,
                        updatedAt = updatedAt,
                        payload = translatedPayload.copy(detectedSourceLanguage = translatedItem.detectedSourceLanguage),
                    )
                }
            }

            PreTranslationBatchItemStatus.Skipped -> {
                PreTranslationStoreSupport.toDbTranslation(
                    candidate = candidate,
                    status = TranslationStatus.Skipped,
                    updatedAt = updatedAt,
                    statusReason =
                        translatedItem.reason ?: PreTranslationStoreSupport.SKIPPED_AI_SAME_LANGUAGE_REASON,
                )
            }
        }
}

private fun TranslationPayload.sampleText(): String =
    listOfNotNull(
        title?.raw,
        contentWarning?.raw,
        content?.raw,
        description?.raw,
    ).filter { it.isNotBlank() }
        .joinToString("\n")

private data class PreTranslationExecutionSession(
    val generation: Long,
    val executionKey: String,
    val scope: CoroutineScope,
    val semaphore: Semaphore = Semaphore(permits = 1),
)

private data class PreparedSkippedTranslation(
    val record: DbTranslation,
    val observedExisting: DbTranslation?,
    val providerSourceHash: String,
    val platformSourceHash: String?,
    val observedEntityVersion: ObservedEntityVersion? = null,
)

private data class PreparedCandidateEntry(
    val candidate: PreparedTranslationCandidate,
    val observedExisting: DbTranslation?,
    val isManualRequest: Boolean,
    val observedEntityVersion: ObservedEntityVersion? = null,
)

private sealed interface ObservedEntityVersion {
    data class Status(
        val statusId: String,
        val contentFingerprint: Long,
        val renderHash: Int,
    ) : ObservedEntityVersion

    data class Profile(
        val userKey: MicroBlogKey,
        val contentFingerprint: Long,
    ) : ObservedEntityVersion
}

private enum class EntityVersionCheck {
    Fresh,
    StaleChanged,
    Deleted,
}

private data class CommitPreparedResult(
    val providerCandidates: List<PreparedTranslationCandidate>,
    val hasStaleExistingEntity: Boolean,
)

private data class PreparedTranslationBatch(
    val skipped: List<PreparedSkippedTranslation> = emptyList(),
    val platformCompleted: List<PreparedCandidateEntry> = emptyList(),
    val providerPending: List<PreparedCandidateEntry> = emptyList(),
) {
    val isEmpty: Boolean
        get() = skipped.isEmpty() && platformCompleted.isEmpty() && providerPending.isEmpty()

    fun observedEntityVersions(): List<ObservedEntityVersion> =
        buildList {
            skipped.forEach { it.observedEntityVersion?.let(::add) }
            platformCompleted.forEach { it.observedEntityVersion?.let(::add) }
            providerPending.forEach { it.observedEntityVersion?.let(::add) }
        }
}

private sealed interface PreparedCandidateOutcome {
    data object None : PreparedCandidateOutcome

    data class Skipped(
        val entry: PreparedSkippedTranslation,
    ) : PreparedCandidateOutcome

    data class Candidate(
        val entry: PreparedCandidateEntry,
    ) : PreparedCandidateOutcome
}

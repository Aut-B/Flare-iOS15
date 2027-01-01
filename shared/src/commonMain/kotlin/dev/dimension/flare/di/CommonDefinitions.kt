package dev.dimension.flare.di

import dev.dimension.flare.common.InAppNotification
import dev.dimension.flare.common.PlatformDispatchers
import dev.dimension.flare.data.database.cache.CacheDatabase
import dev.dimension.flare.data.datastore.AppDataStore
import dev.dimension.flare.data.network.ai.AiCompletionService
import dev.dimension.flare.data.repository.AccountRepository
import dev.dimension.flare.data.repository.DraftMediaStore
import dev.dimension.flare.data.repository.DraftRepository
import dev.dimension.flare.data.translation.OnlinePreTranslationService
import dev.dimension.flare.data.translation.PreTranslationService
import dev.dimension.flare.data.translation.PreTranslationStoreSupport
import dev.dimension.flare.ui.presenter.compose.ComposeUseCase
import dev.dimension.flare.ui.presenter.compose.SaveDraftUseCase
import dev.dimension.flare.ui.presenter.compose.SendDraftUseCase
import dev.dimension.flare.ui.presenter.settings.AccountProfileSaveUseCase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single

@Single
internal fun coroutineScope(): CoroutineScope = CoroutineScope(SupervisorJob() + PlatformDispatchers.IO)

@Single(binds = [PreTranslationService::class])
internal fun preTranslationService(
    database: CacheDatabase,
    appDataStore: AppDataStore,
    aiCompletionService: AiCompletionService,
    coroutineScope: CoroutineScope,
): PreTranslationService =
    OnlinePreTranslationService(
        database = database,
        appDataStore = appDataStore,
        aiCompletionService = aiCompletionService,
        coroutineScope = coroutineScope,
        startupCleanupDelay = PreTranslationStoreSupport.STARTUP_CLEANUP_DELAY,
    )

@Single
internal fun sendDraftUseCase(
    draftRepository: DraftRepository,
    accountRepository: AccountRepository,
    draftMediaStore: DraftMediaStore,
): SendDraftUseCase =
    SendDraftUseCase(
        draftRepository = draftRepository,
        accountRepository = accountRepository,
        draftMediaStore = draftMediaStore,
    )

@Single
internal fun composeUseCase(
    coroutineScope: CoroutineScope,
    @Provided inAppNotification: InAppNotification,
    appDataStore: AppDataStore,
    saveDraftUseCase: SaveDraftUseCase,
    sendDraftUseCase: SendDraftUseCase,
    accountRepository: AccountRepository,
): ComposeUseCase =
    ComposeUseCase(
        scope = coroutineScope,
        inAppNotification = inAppNotification,
        appDataStore = appDataStore,
        saveDraftUseCase = saveDraftUseCase,
        sendDraftUseCase = sendDraftUseCase,
        accountMutationMutex = accountRepository.accountMutationMutex,
        accountExists = { key -> accountRepository.find(key) != null },
    )

@Single
internal fun accountProfileSaveUseCase(
    coroutineScope: CoroutineScope,
    cacheDatabase: CacheDatabase,
    @Provided inAppNotification: InAppNotification,
): AccountProfileSaveUseCase =
    AccountProfileSaveUseCase(
        scope = coroutineScope,
        inAppNotification = inAppNotification,
        cacheDatabase = cacheDatabase,
    )

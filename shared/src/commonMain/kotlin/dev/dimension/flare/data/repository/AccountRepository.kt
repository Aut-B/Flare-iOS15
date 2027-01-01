package dev.dimension.flare.data.repository

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.room3.withReadTransaction
import dev.dimension.flare.common.Locale
import dev.dimension.flare.common.decodeJson
import dev.dimension.flare.common.encodeJson
import dev.dimension.flare.data.database.app.AppDatabase
import dev.dimension.flare.data.database.app.model.DbAccount
import dev.dimension.flare.data.database.cache.CacheDatabase
import dev.dimension.flare.data.database.cache.clearGuestPluginData
import dev.dimension.flare.data.database.cache.clearHomeTimelinesForAccount
import dev.dimension.flare.data.database.cache.connect
import dev.dimension.flare.data.database.cache.invalidateGuestPluginCachedContent
import dev.dimension.flare.data.database.observeReaderFirst
import dev.dimension.flare.data.datasource.microblog.ComposeData
import dev.dimension.flare.data.datasource.microblog.MicroblogDataSource
import dev.dimension.flare.data.datasource.microblog.UnavailableMicroblogDataSource
import dev.dimension.flare.data.datasource.microblog.capabilities
import dev.dimension.flare.data.datastore.AppDataStore
import dev.dimension.flare.data.model.IconType
import dev.dimension.flare.data.plugin.timelineProcessorServiceOrNull
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.model.PlatformDataSourceContext
import dev.dimension.flare.model.PlatformRegistry
import dev.dimension.flare.model.PlatformSpec
import dev.dimension.flare.model.UnsupportedPlatformException
import dev.dimension.flare.ui.model.UiAccount
import dev.dimension.flare.ui.model.UiIcon
import dev.dimension.flare.ui.model.UiState
import dev.dimension.flare.ui.model.UiText
import dev.dimension.flare.ui.model.asType
import dev.dimension.flare.ui.model.collectAsUiState
import dev.dimension.flare.ui.model.takeSuccess
import dev.dimension.flare.ui.presenter.compose.ComposeStatus
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.serializer
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import kotlin.native.HiddenFromObjC
import kotlin.time.Clock
import kotlin.uuid.Uuid

internal sealed interface AccountChange {
    data class Added(
        val account: UiAccount,
    ) : AccountChange

    data class Removed(
        val accountKey: MicroBlogKey,
    ) : AccountChange
}

@Stable
@Single
internal class AccountRepository internal constructor(
    private val appDatabase: AppDatabase,
    private val coroutineScope: CoroutineScope,
    internal val appDataStore: AppDataStore,
    private val cacheDatabase: CacheDatabase,
    private val proxyRepository: ProxyRepository,
    @Provided internal val platformRegistry: PlatformRegistry,
    private val draftRepository: DraftRepository,
) {
    @OptIn(ExperimentalCoroutinesApi::class)
    internal val activeAccount: Flow<UiState<UiAccount>> by lazy {
        platformRegistry.platforms.flatMapLatest { platforms ->
            val platformIds = platforms.map { it.platformId }
            appDatabase
                .observeReaderFirst("DbAccount") {
                    appDatabase.withReadTransaction {
                        appDatabase.accountDao().getActiveAccount(platformIds) to appDatabase.accountDao().getAllAccounts()
                    }
                }.map { (active, accounts) ->
                    when {
                        active != null -> {
                            UiState.Success(active.toUi(platformRegistry))
                        }

                        accounts.isNotEmpty() -> {
                            UiState.Error(
                                NoAvailableAccountException(accounts.map { it.platformId }.distinct()),
                            )
                        }

                        else -> {
                            UiState.Error(NoActiveAccountException)
                        }
                    }
                }.distinctUntilChangedBy { state ->
                    when (state) {
                        is UiState.Success -> state.data.accountKey
                        is UiState.Error -> state.throwable
                        is UiState.Loading -> state
                    }
                }
        }
    }
    internal val allAccounts: Flow<ImmutableList<UiAccount>> by lazy {
        appDatabase
            .observeReaderFirst("DbAccount") { appDatabase.accountDao().getSortedAccounts() }
            .combine(platformRegistry.platforms) { accounts, _ ->
                accounts.map { it.toUi(platformRegistry) }.toImmutableList()
            }.distinctUntilChanged()
    }
    private val dataSourceCacheMutex = Mutex()
    private val credentialPreparationMapMutex = Mutex()
    private val credentialPreparationMutexes = mutableMapOf<MicroBlogKey, Mutex>()
    private val replyPublications =
        MutableSharedFlow<Pair<MicroBlogKey, MicroBlogKey>>(extraBufferCapacity = 32, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    internal val publishedReplies = replyPublications.asSharedFlow()

    // A replacement becomes available after its old source closes. Deleted accounts stay unavailable until restored.
    internal val dataSourceRevisions = MutableStateFlow<Map<MicroBlogKey, Deferred<Boolean>>>(emptyMap())
    private val dataSourceCache = MutableStateFlow<Map<MicroBlogKey, Pair<PlatformSpec, AccountMicroblogDataSource>>>(emptyMap())

    private fun removeDataSource(
        key: MicroBlogKey,
        revision: Deferred<Boolean>? = null,
    ): MicroblogDataSource? {
        val previous = dataSourceCache.value[key]?.second?.dataSource
        dataSourceCache.value -= key
        if (revision != null) dataSourceRevisions.value += key to revision
        return previous
    }

    internal fun peekDataSource(accountType: AccountType): MicroblogDataSource? =
        when (accountType) {
            AccountType.Guest -> {
                platformRegistry.defaultGuest.guestDataSource(
                    host = "mastodon.social",
                    locale = Locale.language,
                )
            }

            is AccountType.GuestHost -> {
                platformRegistry.defaultGuest.guestDataSource(
                    host = accountType.host,
                    locale = Locale.language,
                )
            }

            // Guest plugin availability follows the registry, including updates and uninstall.
            is AccountType.GuestPlugin -> {
                null
            }

            is AccountType.Specific -> {
                dataSourceCache.value[accountType.accountKey]?.let { (spec, service) ->
                    service.dataSource.takeIf { platformRegistry.get(spec.platformId) === spec }
                }
            }
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    internal val allAccountServices: Flow<ImmutableList<AccountMicroblogDataSource>> by lazy {
        combine(allAccounts, platformRegistry.platforms, dataSourceRevisions) { accounts, platforms, _ ->
            accounts.filter { account -> platforms.any { it.platformId == account.platformId } }
        }.mapLatest { accounts ->
            accounts.mapNotNull { account ->
                try {
                    getOrCreateAccountService(account)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Throwable) {
                    null
                }
            }.toImmutableList()
        }.distinctUntilChanged()
    }

    private val accountChangeChannel = Channel<AccountChange>(Channel.UNLIMITED)
    internal val accountChanges: Flow<AccountChange> = accountChangeChannel.receiveAsFlow()

    internal val accountMutationMutex = Mutex()
    private val pendingDeletions =
        coroutineScope.async {
            val removedAccounts =
                try {
                    proxyRepository.settings.first().removedAccounts
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    error.printStackTrace()
                    return@async
                }
            for (key in removedAccounts) {
                try {
                    accountMutationMutex.withLock { deleteAccount(MicroBlogKey.valueOf(key)) }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    // Keep the tombstone so a later startup or login can retry cleanup.
                    error.printStackTrace()
                }
            }
        }

    internal suspend fun <T> withAccountChanges(block: suspend () -> T): T {
        pendingDeletions.await()
        return accountMutationMutex.withLock { block() }
    }

    internal suspend fun <T> refreshAccountCache(
        accountType: AccountType,
        fetch: suspend () -> T,
        save: suspend (T) -> Unit,
    ) {
        if (accountType !is AccountType.Specific) return save(fetch())
        val key = accountType.accountKey
        val sessionId = appDatabase.accountDao().getSessionId(key) ?: throw NoActiveAccountException
        val result = fetch()
        withAccountChanges {
            if (!isSessionActive(key, sessionId)) throw NoActiveAccountException
            save(result)
        }
    }

    internal suspend fun <T> restoreAccounts(
        keys: List<MicroBlogKey>,
        block: suspend () -> T,
    ): T =
        withAccountChanges {
            restoreAccountsLocked(keys) {
                block().also {
                    keys.forEach { key ->
                        appDatabase.accountDao().getAccount(key)?.let { account ->
                            val restored = platformRegistry.get(account.platformId)?.restoreCredential(account.credential_json)
                            appDatabase.accountDao().insert(
                                account.copy(
                                    credential_json = restored ?: account.credential_json,
                                    session_id = Uuid.random().toString(),
                                ),
                            )
                        }
                    }
                }
            }
        }

    private suspend fun <T> restoreAccountsLocked(
        keys: List<MicroBlogKey>,
        block: suspend () -> T,
    ): T {
        val removed = if (keys.isEmpty()) emptySet() else proxyRepository.settings.first().removedAccounts
        keys.distinct().filter { it.toString() in removed }.forEach { deleteAccount(it) }
        // A failed settings write rolls back the DB; cancellation cannot split restoration from commit.
        return withContext(NonCancellable) {
            val available = CompletableDeferred<Boolean>()
            var retired = emptyList<MicroblogDataSource>()
            try {
                appDatabase.connect {
                    block().also {
                        if (keys.isNotEmpty()) {
                            proxyRepository.restoreAccounts(keys)
                            val challenges =
                                org.koin.mp.KoinPlatformTools
                                    .defaultContext()
                                    .getOrNull()
                                    ?.getOrNull<SessionChallengeCoordinator>()
                            keys.forEach { key -> challenges?.invalidateAccountChallenges(key) }
                            retired = dataSourceCacheMutex.withLock { keys.mapNotNull { key -> removeDataSource(key, available) } }
                        }
                    }
                }
            } finally {
                try {
                    retired.forEach { (it as? AutoCloseable)?.close() }
                } finally {
                    available.complete(true)
                }
            }
        }
    }

    internal suspend inline fun <reified T : Any> addAccount(
        account: UiAccount,
        credential: T,
    ) = addAccount(
        account = account,
        credential = credential,
        serializer = serializer(),
    )

    internal suspend fun <T : Any> addAccount(
        account: UiAccount,
        credential: T,
        serializer: KSerializer<T>,
        beforeCommit: () -> Unit = {},
    ) {
        withAccountChanges {
            val existingAccount = appDatabase.accountDao().getAccount(account.accountKey)
            require(existingAccount == null || existingAccount.platformId == account.platformId) {
                "This account belongs to another platform"
            }
            restoreAccountsLocked(listOf(account.accountKey)) {
                val credentialJson = credential.encodeJson(serializer)
                val dbAccount =
                    existingAccount?.copy(
                        platformId = account.platformId,
                        credential_json = credentialJson,
                        last_active = Clock.System.now().toEpochMilliseconds(),
                        session_id = Uuid.random().toString(),
                    ) ?: DbAccount(
                        account_key = account.accountKey,
                        platformId = account.platformId,
                        credential_json = credentialJson,
                        last_active = Clock.System.now().toEpochMilliseconds(),
                        sort_id = appDatabase.accountDao().getMaxSortId()?.plus(1) ?: 0L,
                        session_id = Uuid.random().toString(),
                    )
                beforeCommit()
                appDatabase.accountDao().insert(dbAccount)
            }
            if (existingAccount == null) {
                check(accountChangeChannel.trySend(AccountChange.Added(account)).isSuccess)
            }
        }
    }

    internal inline fun <reified T : Any> updateCredential(
        accountKey: MicroBlogKey,
        credential: T,
    ) = updateCredential(
        accountKey = accountKey,
        credential = credential,
        serializer = serializer(),
    )

    internal fun <T : Any> updateCredential(
        accountKey: MicroBlogKey,
        credential: T,
        serializer: KSerializer<T>,
    ) = coroutineScope.launch {
        appDatabase.accountDao().setCredential(
            accountKey,
            credential.encodeJson(serializer),
        )
    }

    internal fun updateAccountOrder(accounts: List<MicroBlogKey>) =
        coroutineScope.launch {
            appDatabase.connect {
                accounts.forEachIndexed { index, accountKey ->
                    appDatabase.accountDao().setSortId(
                        accountKey,
                        index.toLong(),
                    )
                }
            }
        }

    internal suspend fun setActiveAccount(accountKey: MicroBlogKey) {
        val account = appDatabase.accountDao().getAccount(accountKey)
        if (account != null) {
            if (!platformRegistry.isRegistered(account.platformId)) {
                throw UnsupportedPlatformException(account.platformId)
            }
            appDatabase.accountDao().setLastActive(
                accountKey,
                Clock.System.now().toEpochMilliseconds(),
            )
        }
    }

    internal suspend fun delete(accountKey: MicroBlogKey): Unit =
        withAccountChanges {
            proxyRepository.removeAccount(accountKey)
            deleteAccount(accountKey)
        }

    internal suspend fun deleteAccounts(
        platformId: String,
        ownsCredential: (String) -> Boolean,
        beforeDelete: suspend () -> Unit,
    ): Unit =
        withAccountChanges {
            val guestHost = platformRegistry.get(platformId)?.standaloneGuestHost
            val platformAccounts =
                appDatabase
                    .accountDao()
                    .getAllAccounts()
                    .filter { it.platformId == platformId }
            val accounts = platformAccounts.filter { ownsCredential(it.credential_json) }
            beforeDelete()
            accounts.forEach { proxyRepository.removeAccount(it.account_key) }
            accounts.forEach { deleteAccount(it.account_key) }
            if (accounts.size == platformAccounts.size) {
                val preservedHosts =
                    appDatabase
                        .accountDao()
                        .getAllAccounts()
                        .mapTo(hashSetOf()) { it.account_key.host }
                cacheDatabase.clearGuestPluginData(
                    platformId = platformId,
                    additionalHosts = setOfNotNull(guestHost),
                    preservedHosts = preservedHosts,
                    nonCursorPagingKeys = setOf(STATUS_HISTORY_PAGING_KEY),
                )
            }
        }

    internal suspend fun clearRemovedGuestPlatform(platformId: String) {
        val preservedHosts =
            appDatabase
                .accountDao()
                .getAllAccounts()
                .mapTo(hashSetOf()) { it.account_key.host }
        cacheDatabase.clearGuestPluginData(
            platformId = platformId,
            preservedHosts = preservedHosts,
            nonCursorPagingKeys = setOf(STATUS_HISTORY_PAGING_KEY),
        )
    }

    private suspend fun deleteAccount(accountKey: MicroBlogKey) {
        val previous = dataSourceCacheMutex.withLock { removeDataSource(accountKey, CompletableDeferred(false)) }
        credentialPreparationMapMutex.withLock { credentialPreparationMutexes.remove(accountKey) }
        (previous as? AutoCloseable)?.close()
        org.koin.mp.KoinPlatformTools
            .defaultContext()
            .getOrNull()
            ?.getOrNull<dev.dimension.flare.data.translation.image.ImageTranslationRepository>()
            ?.removeOwner(accountKey)
        org.koin.mp.KoinPlatformTools
            .defaultContext()
            .getOrNull()
            ?.getOrNull<SessionChallengeCoordinator>()
            ?.invalidateAccountChallenges(accountKey)
        appDataStore.composeConfigData.updateData {
            it.copy(
                lastAccounts = it.lastAccounts.filterNot { key -> key == accountKey },
            )
        }
        if (appDatabase.accountDao().getAccount(accountKey) != null) {
            check(accountChangeChannel.trySend(AccountChange.Removed(accountKey)).isSuccess)
        }
        cacheDatabase.connect {
            val accountType = AccountType.Specific(accountKey)
            cacheDatabase.messageDao().exclusiveRoomKeys(accountType).forEach { roomKey ->
                cacheDatabase.messageDao().deleteRoomMessages(roomKey)
                cacheDatabase.messageDao().deleteRoomReference(roomKey)
                cacheDatabase.messageDao().deleteRoom(roomKey)
            }
            cacheDatabase.listDao().deleteExclusiveMembersByAccountType(accountType)
            cacheDatabase.listDao().deletePagingByAccountType(accountType)
            cacheDatabase.listDao().deleteByAccountType(accountType)
            cacheDatabase.userDao().deleteRelationsByAccountType(accountType)
            cacheDatabase.userDao().deleteProfileTabsByAccountType(accountType)
            cacheDatabase.translationDao().deleteByAccountType(accountType)
            cacheDatabase.statusReferenceDao().deleteByAccountType(accountType)
            cacheDatabase.pagingTimelineDao().deletePresentationReferencesByAccountType(accountType)
            cacheDatabase.pluginPostWidgetDao().deleteByAccountType(accountType)
            cacheDatabase.mangaProgressDao().deleteByAccountType(accountType)
            invalidateCachedContent(accountKey)
        }
        timelineProcessorServiceOrNull()?.clearAccount(AccountType.Specific(accountKey))
        appDatabase.connect {
            draftRepository.deleteAccount(accountKey)
            appDatabase.accountDao().delete(accountKey)
        }
        // Finish selection cleanup before a replacement account can be added.
        listOf(appDataStore.notificationPreferences, appDataStore.discoverPreferences).forEach { preferences ->
            try {
                preferences.updateData {
                    if (it.selectedAccountKey == accountKey) it.copy(selectedAccountKey = null) else it
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                error.printStackTrace()
            }
        }
    }

    private suspend fun invalidateCachedContent(accountKey: MicroBlogKey) {
        cacheDatabase.clearHomeTimelinesForAccount(accountKey)
        cacheDatabase.pagingTimelineDao().deleteByAccountType(
            AccountType.Specific(accountKey),
        )
        cacheDatabase.statusDao().deleteByAccountType(
            AccountType.Specific(accountKey),
        )
        cacheDatabase.userDao().deleteHistoryByAccountType(
            AccountType.Specific(accountKey),
        )
        cacheDatabase.searchProfileHistoryDao().deleteByAccountType(
            AccountType.Specific(accountKey),
        )
        cacheDatabase.emojiDao().clearHistoryByAccountType(
            AccountType.Specific(accountKey),
        )
        cacheDatabase.emojiHistoryCache.clear(AccountType.Specific(accountKey))
        cacheDatabase.messageDao().clearMessageTimeline(
            AccountType.Specific(accountKey),
        )
    }

    internal fun getFlow(accountKey: MicroBlogKey): Flow<UiState<UiAccount>> =
        appDatabase
            .observeReaderFirst("DbAccount") { appDatabase.accountDao().getAccount(accountKey) }
            .combine(platformRegistry.platforms) { account, _ ->
                if (account == null) {
                    UiState.Error(NoActiveAccountException)
                } else {
                    UiState.Success(account.toUi(platformRegistry))
                }
            }

    internal suspend fun find(accountKey: MicroBlogKey): UiAccount? =
        appDatabase
            .accountDao()
            .getAccount(accountKey)
            ?.toUi(platformRegistry)

    internal inline fun <reified T : Any> credentialFlow(accountKey: MicroBlogKey): Flow<T> =
        credentialFlow(
            accountKey = accountKey,
            serializer = serializer(),
        )

    internal fun <T : Any> credentialFlow(
        accountKey: MicroBlogKey,
        serializer: KSerializer<T>,
    ): Flow<T> =
        appDatabase
            .observeReaderFirst("DbAccount") { appDatabase.accountDao().getAccount(accountKey) }
            .mapNotNull { it }
            // 凭据损坏（半截 JSON / 覆盖安装留下的旧格式）时，decode 抛出的异常
            // 发生在协程里，Kotlin/Native 会直接把进程 abort —— 表现就是
            // 「登录 Instagram 以后每次冷启动都闪退」。这里逐行容错：
            // 解不出来就跳过，让上层显示「需要重新登录」，而不是整机崩溃。
            .mapNotNull { row ->
                runCatching {
                    row.credential_json.decodeJson(serializer)
                }.getOrNull()
            }

    internal suspend fun invalidatePlatform(platformId: String) {
        val accounts =
            appDatabase
                .accountDao()
                .getAllAccounts()
                .filter { it.platformId == platformId }
        accounts.forEach { account ->
            val previous = dataSourceCacheMutex.withLock { removeDataSource(account.account_key) }
            if (previous is AutoCloseable) previous.close()
            invalidateCachedContent(account.account_key)
        }
        cacheDatabase.invalidateGuestPluginCachedContent(
            platformId = platformId,
            nonCursorPagingKeys = setOf(STATUS_HISTORY_PAGING_KEY),
        )
    }

    internal suspend fun publish(
        account: UiAccount,
        data: ComposeData,
        progress: () -> Unit,
    ) {
        val compose =
            getOrCreateDataSource(account).capabilities.compose
                ?: error("Account does not support compose: ${account.accountKey}")
        compose.compose(data, progress)
        val reply = data.referenceStatus?.composeStatus as? ComposeStatus.Reply
        if (reply != null) {
            val post = if (reply is ComposeStatus.VVOComment) reply.statusKey.copy(id = reply.rootId) else reply.statusKey
            replyPublications.tryEmit(account.accountKey to post)
        }
    }

    internal suspend fun getOrCreateDataSource(account: UiAccount): MicroblogDataSource =
        getOrCreateAccountService(account)?.dataSource ?: run {
            platformRegistry.require(account.platformId)
            throw NoSuchElementException("Account not found: ${account.accountKey}")
        }

    internal suspend fun getOrCreateAccountService(account: UiAccount): AccountMicroblogDataSource? {
        val key = account.accountKey
        while (true) {
            val spec = platformRegistry.get(account.platformId) ?: return null
            val (revision, existing) = dataSourceCacheMutex.withLock { dataSourceRevisions.value[key] to dataSourceCache.value[key] }
            if (revision?.await() == false) return null
            if (existing?.first === spec) return existing.second
            val accountPreparationMutex =
                credentialPreparationMapMutex.withLock {
                    credentialPreparationMutexes.getOrPut(key) { Mutex() }
                }
            val dbAccount =
                accountPreparationMutex.withLock {
                    val stored =
                        appDatabase.accountDao().getAccount(key)?.takeIf { it.platformId == spec.platformId }
                            ?: return@withLock null
                    val prepared = spec.prepareCredential(stored.credential_json)
                    if (prepared == stored.credential_json) {
                        stored
                    } else {
                        appDatabase.connect {
                            val current =
                                appDatabase.accountDao().getAccount(key)?.takeIf { it.platformId == spec.platformId }
                                    ?: return@connect null
                            val updated =
                                if (current.credential_json == stored.credential_json) {
                                    prepared
                                } else {
                                    spec.prepareCredential(current.credential_json)
                                }
                            if (updated != current.credential_json) {
                                appDatabase.accountDao().setCredential(key, updated)
                            }
                            current.copy(credential_json = updated)
                        }
                    }
                } ?: return null
            val source =
                spec.createDataSource(
                    RepositoryPlatformDataSourceContext(key, dbAccount.credential_json, dbAccount.session_id, spec, revision),
                )
            var toClose: MicroblogDataSource? = source
            try {
                val cached =
                    dataSourceCacheMutex.withLock {
                        if (platformRegistry.get(account.platformId) !== spec || dataSourceRevisions.value[key] !== revision) {
                            return@withLock null
                        }
                        val current = dataSourceCache.value[key]
                        if (current?.first === spec) {
                            current.second
                        } else {
                            val service = AccountMicroblogDataSource(key, spec.platformId, source, dbAccount.session_id)
                            dataSourceCache.value += key to (spec to service)
                            toClose = current?.second?.dataSource
                            service
                        }
                    }
                if (cached != null) {
                    if (toClose === cached.dataSource) toClose = null
                    return cached
                }
            } finally {
                (toClose as? AutoCloseable)?.close()
            }
        }
    }

    private inner class RepositoryPlatformDataSourceContext(
        override val accountKey: MicroBlogKey,
        private val credentialJson: String,
        private val sessionId: String,
        private val spec: PlatformSpec,
        private val revision: Deferred<Boolean>?,
    ) : PlatformDataSourceContext {
        override fun <T : Any> credential(serializer: KSerializer<T>): T = credentialJson.decodeJson(serializer)

        override fun <T : Any> credentialFlow(serializer: KSerializer<T>): Flow<T> =
            appDatabase.accountDao().get(accountKey).map { record ->
                if (record == null || record.session_id != sessionId) throw CancellationException("Account session was replaced")
                record.credential_json.decodeJson(serializer)
            }

        override suspend fun <T : Any> updateCredential(
            serializer: KSerializer<T>,
            credential: T,
        ) {
            appDatabase.connect {
                val record = appDatabase.accountDao().getAccount(accountKey)
                if (record == null || record.session_id != sessionId) throw CancellationException("Account session was replaced")
                appDatabase.accountDao().setCredential(accountKey, credential.encodeJson(serializer))
            }
        }

        override suspend fun <T : Any> mutateCredential(
            serializer: KSerializer<T>,
            update: (T) -> T?,
        ): T? =
            appDatabase.connect {
                val account = appDatabase.accountDao().getAccount(accountKey) ?: throw CancellationException("Account was removed")
                if (account.session_id != sessionId) throw CancellationException("Account session was replaced")
                val current = account.credential_json.decodeJson(serializer)
                val next = update(current) ?: return@connect null
                if (next != current) appDatabase.accountDao().setCredential(accountKey, next.encodeJson(serializer))
                next
            }

        override suspend fun invalidateCachedContent() {
            this@AccountRepository.invalidateCachedContent(accountKey)
        }

        override suspend fun invalidateDataSource() {
            val available = CompletableDeferred<Boolean>()
            try {
                val previous =
                    appDatabase.connect {
                        val record = appDatabase.accountDao().getAccount(accountKey)
                        if (record?.session_id != sessionId) throw CancellationException("Account session was replaced")
                        dataSourceCacheMutex.withLock {
                            if (platformRegistry.get(spec.platformId) !== spec || dataSourceRevisions.value[accountKey] !== revision) {
                                return@withLock null
                            }
                            removeDataSource(accountKey, available)
                        }
                    }
                (previous as? AutoCloseable)?.close()
            } finally {
                available.complete(true)
            }
        }
    }

    internal suspend fun isSessionActive(
        accountKey: MicroBlogKey,
        sessionId: String,
    ): Boolean =
        accountKey.toString() !in proxyRepository.settings.first().removedAccounts &&
            appDatabase.accountDao().getSessionId(accountKey) == sessionId
}

private fun DbAccount.toUi(platformRegistry: PlatformRegistry): UiAccount {
    val registered = platformRegistry.get(platformId)?.metadata
    val displayName = registered?.displayName ?: platformId
    val icon = registered?.icon ?: UiIcon.Info.asType()
    val displayNameText = registered?.displayNameText ?: UiText.Raw(displayName)
    return UiAccount(
        accountKey = account_key,
        platformId = platformId,
        platformDisplayName = displayName,
        platformIcon = icon,
        platformDisplayNameText = displayNameText,
        platformAvailable = platformRegistry.isRegistered(platformId),
    )
}

@HiddenFromObjC
public data object NoActiveAccountException : Exception("No active account.")

@HiddenFromObjC
public class NoAvailableAccountException(
    public val platformIds: List<String>,
) : Exception("No available account. Unregistered platforms: ${platformIds.joinToString()}")

@Immutable
public data class LoginExpiredException(
    val accountKey: MicroBlogKey,
    val platformId: String,
) : Exception("Login expired.")

@Immutable
public data class RequireReLoginException(
    val accountKey: MicroBlogKey,
    val platformId: String,
) : Exception("Login required.")

@Immutable
public data class SessionChallengeException(
    val challengeId: String,
    val accountKey: MicroBlogKey,
    val platformId: String,
    val challengeUrl: String,
    val displayMessage: String,
) : Exception(displayMessage)

@Composable
internal fun accountProvider(
    accountType: AccountType,
    repository: AccountRepository,
): State<UiState<UiAccount>> =
    produceState<UiState<UiAccount>>(
        initialValue = UiState.Loading(),
        key1 = accountType,
    ) {
        when (accountType) {
            AccountType.Guest,
            is AccountType.GuestHost,
            is AccountType.GuestPlugin,
            -> {
                flowOf(
                    UiState.Error(
                        NoActiveAccountException,
                    ),
                )
            }

            is AccountType.Specific -> {
                repository.getFlow(accountType.accountKey)
            }
        }.collect {
            value = it
        }
    }

@Composable
internal fun accountServiceProvider(
    accountType: AccountType,
    repository: AccountRepository,
): UiState<MicroblogDataSource> {
    val peeked =
        remember(accountType, repository) {
            repository.peekDataSource(accountType)
        }
    if (accountType !is AccountType.Specific && peeked != null) {
        return UiState.Success(peeked)
    }
    val initialState = peeked?.let { UiState.Success(it) } ?: UiState.Loading()
    val state =
        remember(accountType, repository) {
            mutableStateOf(initialState)
        }
    val flow =
        remember(accountType, repository) {
            accountServiceStateFlow(
                accountType = accountType,
                repository = repository,
            )
        }
    LaunchedEffect(state, flow) {
        flow
            .catch {
                state.value = UiState.Error(it)
            }.collect {
                state.value = it?.let { service -> UiState.Success(service) } ?: UiState.Loading()
            }
    }
    return state.value
}

internal fun accountServiceFlow(
    accountType: AccountType,
    repository: AccountRepository,
): Flow<MicroblogDataSource> = accountServiceStateFlow(accountType, repository).filterNotNull().distinctUntilChanged()

@OptIn(ExperimentalCoroutinesApi::class)
private fun accountServiceStateFlow(
    accountType: AccountType,
    repository: AccountRepository,
): Flow<MicroblogDataSource?> =
    when (accountType) {
        AccountType.Guest -> {
            flowOf(
                repository.platformRegistry.defaultGuest.guestDataSource(
                    host = "mastodon.social",
                    locale = Locale.language,
                ),
            )
        }

        is AccountType.GuestHost -> {
            flowOf(
                repository.platformRegistry.defaultGuest.guestDataSource(
                    host = accountType.host,
                    locale = Locale.language,
                ),
            )
        }

        is AccountType.GuestPlugin -> {
            repository.platformRegistry.platforms
                .map { specs -> specs.firstOrNull { it.platformId == accountType.platformId } }
                .distinctUntilChanged()
                .map { spec ->
                    if (spec == null) {
                        UnavailableMicroblogDataSource
                    } else {
                        try {
                            spec.guestDataSource(accountType.host, Locale.language)
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: IllegalArgumentException) {
                            UnavailableMicroblogDataSource
                        } catch (_: UnsupportedOperationException) {
                            UnavailableMicroblogDataSource
                        }
                    }
                }.distinctUntilChanged()
        }

        is AccountType.Specific -> {
            repository
                .getFlow(accountType.accountKey)
                .map { it.takeSuccess() }
                .distinctUntilChangedBy { it?.platformId }
                .combine(repository.platformRegistry.platforms) { account, platforms ->
                    if (account == null) null else account to platforms.firstOrNull { it.platformId == account.platformId }
                }.distinctUntilChanged()
                .combine(repository.dataSourceRevisions.map { it[accountType.accountKey] }.distinctUntilChanged()) { selected, revision ->
                    selected to revision
                }.transformLatest { (selected, revision) ->
                    if (selected == null || repository.peekDataSource(accountType) == null) emit(null)
                    if (selected != null && revision?.await() != false) {
                        val (account, spec) = selected
                        if (spec == null) {
                            emit(UnavailableMicroblogDataSource)
                        } else {
                            emit(
                                try {
                                    repository.getOrCreateAccountService(account)?.dataSource
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (_: Throwable) {
                                    UnavailableMicroblogDataSource
                                },
                            )
                        }
                    }
                }.onStart {
                    repository.peekDataSource(accountType)?.let { emit(it) }
                }.distinctUntilChanged()
        }
    }

internal fun activeAccountFlow(repository: AccountRepository): Flow<UiAccount?> =
    repository
        .activeAccount
        .map { it.takeSuccess() }
        .distinctUntilChangedBy { it?.accountKey }

internal fun allAccountServicesFlow(repository: AccountRepository): Flow<ImmutableList<MicroblogDataSource>> =
    repository.allAccountServices.map { accounts -> accounts.map { it.dataSource }.toImmutableList() }.distinctUntilChanged()

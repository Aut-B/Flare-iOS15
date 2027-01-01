package dev.dimension.flare.data.repository

import androidx.room3.Room
import dev.dimension.flare.common.PlatformDispatchers
import dev.dimension.flare.createTestFileSystem
import dev.dimension.flare.createTestRootPath
import dev.dimension.flare.data.database.app.AppDatabase
import dev.dimension.flare.data.database.cache.CacheDatabase
import dev.dimension.flare.data.database.cache.clearGuestPluginData
import dev.dimension.flare.data.database.createDatabaseDriver
import dev.dimension.flare.data.datastore.AppDataStore
import dev.dimension.flare.data.io.OkioFileStorage
import dev.dimension.flare.data.model.ProxyRef
import dev.dimension.flare.deleteTestRootPath
import dev.dimension.flare.memoryDatabaseBuilder
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.model.PlatformRegistry
import dev.dimension.flare.testPlatformRuntimeData
import dev.dimension.flare.ui.model.UiAccount
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.createSampleUser
import dev.dimension.flare.ui.model.withProxy
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class SearchProfileHistoryRepositoryTest {
    @Test
    fun isolatesProfilesPerAccountTypeAndHydratesProxy() =
        runTest {
            val cacheDatabase = inMemoryCacheDatabase()
            var now = 100L
            val repository = SearchProfileHistoryRepository(cacheDatabase, backgroundScope) { now }
            try {
                val accountA = AccountType.Specific(MicroBlogKey("alice", "a.example"))
                val accountB = AccountType.Specific(MicroBlogKey("bob", "b.example"))
                val profileForA = profile("target-a", "a.example").withProxy(ProxyRef.forAccountType(accountB))
                val profileForB = profile("target-b", "b.example").withProxy(ProxyRef.Unbound)

                repository.recordSearchedProfile(accountA, profileForA).join()
                now = 200L
                repository.recordSearchedProfile(accountB, profileForB).join()

                val listA = repository.observeRecentProfiles(accountA).first()
                assertEquals(listOf(profileForA.key), listA.map { it.key })
                assertEquals(ProxyRef.forAccountType(accountA), listA.single().avatar?.proxy)
                assertEquals(ProxyRef.forAccountType(accountA), listA.single().banner?.proxy)

                val listB = repository.observeRecentProfiles(accountB).first()
                assertEquals(listOf(profileForB.key), listB.map { it.key })
                assertEquals(ProxyRef.forAccountType(accountB), listB.single().avatar?.proxy)
            } finally {
                cacheDatabase.close()
            }
        }

    @Test
    fun evictsOldestBeyondTwentyAndBumpsOnReinsert() =
        runTest {
            val cacheDatabase = inMemoryCacheDatabase()
            var now = 1L
            val repository = SearchProfileHistoryRepository(cacheDatabase, backgroundScope) { now }
            try {
                val account = AccountType.Specific(MicroBlogKey("alice", "a.example"))
                repeat(25) { index ->
                    val number = index + 1
                    now = number.toLong()
                    repository.recordSearchedProfile(account, profile("user-$number")).join()
                }

                val afterInitialInserts = repository.observeRecentProfiles(account).first()
                assertEquals(20, afterInitialInserts.size)
                assertEquals((25 downTo 6).map { MicroBlogKey("user-$it", "example.social") }, afterInitialInserts.map { it.key })

                // Re-record the 20th entry (user-6); it must move to index 0 with no duplicate.
                now = 26L
                repository.recordSearchedProfile(account, profile("user-6")).join()

                val afterReinsert = repository.observeRecentProfiles(account).first()
                assertEquals(20, afterReinsert.size)
                assertEquals(
                    (listOf(6) + (25 downTo 7)).map { MicroBlogKey("user-$it", "example.social") },
                    afterReinsert.map { it.key },
                )
            } finally {
                cacheDatabase.close()
            }
        }

    @Test
    fun deleteSingleAndClearByAccountTypeLeavesOtherAccountIntact() =
        runTest {
            val cacheDatabase = inMemoryCacheDatabase()
            var now = 10L
            val repository = SearchProfileHistoryRepository(cacheDatabase, backgroundScope) { now }
            try {
                val accountA = AccountType.Specific(MicroBlogKey("alice", "a.example"))
                val accountB = AccountType.Specific(MicroBlogKey("bob", "b.example"))
                val u1 = profile("u-1")
                val u2 = profile("u-2")
                val u3 = profile("u-3")

                repository.recordSearchedProfile(accountA, u1).join()
                now = 20L
                repository.recordSearchedProfile(accountA, u2).join()
                now = 30L
                repository.recordSearchedProfile(accountB, u3).join()

                repository.deleteSearchedProfile(accountA, u1.key).join()
                assertEquals(listOf(u2.key), repository.observeRecentProfiles(accountA).first().map { it.key })
                assertEquals(listOf(u3.key), repository.observeRecentProfiles(accountB).first().map { it.key })

                repository.clearSearchedProfiles(accountA).join()
                assertEquals(emptyList(), repository.observeRecentProfiles(accountA).first())
                assertEquals(listOf(u3.key), repository.observeRecentProfiles(accountB).first().map { it.key })
            } finally {
                cacheDatabase.close()
            }
        }

    @Test
    fun guestPluginCleanupClearsOnlyMatchingGuestType() =
        runTest {
            val cacheDatabase = inMemoryCacheDatabase()
            var now = 10L
            val repository = SearchProfileHistoryRepository(cacheDatabase, backgroundScope) { now }
            try {
                val guestA = AccountType.GuestPlugin(platformId = "PluginA", host = "a.plugin")
                val guestB = AccountType.GuestPlugin(platformId = "PluginB", host = "b.plugin")
                val specific = AccountType.Specific(MicroBlogKey("alice", "a.example"))

                repository.recordSearchedProfile(guestA, profile("g-a", "a.plugin")).join()
                now = 20L
                repository.recordSearchedProfile(guestB, profile("g-b", "b.plugin")).join()
                now = 30L
                repository.recordSearchedProfile(specific, profile("s-1", "a.example")).join()

                cacheDatabase.clearGuestPluginData(platformId = "PluginA")

                assertEquals(emptyList(), repository.observeRecentProfiles(guestA).first())
                assertEquals(listOf(MicroBlogKey("g-b", "b.plugin")), repository.observeRecentProfiles(guestB).first().map { it.key })
                assertEquals(listOf(MicroBlogKey("s-1", "a.example")), repository.observeRecentProfiles(specific).first().map { it.key })
            } finally {
                cacheDatabase.close()
            }
        }

    @Test
    fun accountRemovalClearsProfileHistoryForRemovedAccountOnly() =
        runTest {
            val root = createTestRootPath()
            val fileStorage = OkioFileStorage(createTestFileSystem(), root)
            val appDataStore = AppDataStore(fileStorage)
            val appDatabase =
                Room
                    .memoryDatabaseBuilder<AppDatabase>()
                    .setDriver(createDatabaseDriver())
                    .setQueryCoroutineContext(PlatformDispatchers.IO)
                    .build()
            val cacheDatabase = inMemoryCacheDatabase()
            val registry = PlatformRegistry(testPlatformRuntimeData())
            val accountRepository =
                AccountRepository(
                    appDatabase = appDatabase,
                    coroutineScope = backgroundScope,
                    appDataStore = appDataStore,
                    cacheDatabase = cacheDatabase,
                    proxyRepository = ProxyRepository(fileStorage),
                    platformRegistry = registry,
                    draftRepository = DraftRepository(appDatabase, DraftMediaStore(fileStorage)),
                )
            val repository = SearchProfileHistoryRepository(cacheDatabase, backgroundScope) { 100L }
            try {
                val accountAKey = MicroBlogKey("alice", "a.example")
                val accountBKey = MicroBlogKey("bob", "b.example")
                val accountA = AccountType.Specific(accountAKey)
                val accountB = AccountType.Specific(accountBKey)
                accountRepository.addAccount(UiAccount(accountAKey, registry.defaultGuest.platformId), "token-a")
                accountRepository.addAccount(UiAccount(accountBKey, registry.defaultGuest.platformId), "token-b")

                repository.recordSearchedProfile(accountA, profile("p-a")).join()
                repository.recordSearchedProfile(accountB, profile("p-b")).join()

                accountRepository.delete(accountAKey)

                assertEquals(emptyList(), repository.observeRecentProfiles(accountA).first())
                assertEquals(listOf(MicroBlogKey("p-b", "example.social")), repository.observeRecentProfiles(accountB).first().map { it.key })
            } finally {
                cacheDatabase.close()
                appDatabase.close()
                deleteTestRootPath(root)
            }
        }

    private fun inMemoryCacheDatabase(): CacheDatabase =
        Room
            .memoryDatabaseBuilder<CacheDatabase>()
            .setDriver(createDatabaseDriver())
            .setQueryCoroutineContext(PlatformDispatchers.IO)
            .build()

    private fun profile(
        id: String,
        host: String = "example.social",
    ): UiProfile {
        val base = createSampleUser()
        return base.copy(
            key = MicroBlogKey(id = id, host = host),
            handle = base.handle.copy(raw = id, host = host),
        )
    }
}

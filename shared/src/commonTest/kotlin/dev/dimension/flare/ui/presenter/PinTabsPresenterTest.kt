package dev.dimension.flare.ui.presenter

import androidx.room3.Room
import app.cash.molecule.RecompositionMode
import app.cash.molecule.moleculeFlow
import dev.dimension.flare.RobolectricTest
import dev.dimension.flare.createTestFileSystem
import dev.dimension.flare.createTestRootPath
import dev.dimension.flare.data.database.cache.CacheDatabase
import dev.dimension.flare.data.database.createDatabaseDriver
import dev.dimension.flare.data.datastore.AppDataStore
import dev.dimension.flare.data.datastore.model.HomeTimelinePosition
import dev.dimension.flare.data.io.OkioFileStorage
import dev.dimension.flare.data.model.HomeTimelineTabItem
import dev.dimension.flare.data.model.tab.GroupSource
import dev.dimension.flare.data.model.tab.SYSTEM_HOME_MIXED_TIMELINE_ID
import dev.dimension.flare.data.model.tab.TabSettingsV2
import dev.dimension.flare.data.model.tab.TimelineMergePolicy
import dev.dimension.flare.data.model.tab.TimelineResolver
import dev.dimension.flare.data.model.tab.TimelineSlot
import dev.dimension.flare.data.model.tab.TimelineSlotContent
import dev.dimension.flare.data.model.tab.UiTimelineTabItem
import dev.dimension.flare.data.model.tab.toTimelineSlotOrNull
import dev.dimension.flare.data.repository.SettingsRepository
import dev.dimension.flare.data.repository.normalizeSystemHomeMixedTimeline
import dev.dimension.flare.deleteTestRootPath
import dev.dimension.flare.di.startKoin
import dev.dimension.flare.di.testSingle
import dev.dimension.flare.memoryDatabaseBuilder
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.testPlatformRuntimeData
import dev.dimension.flare.ui.model.TimelineReadingPosition
import dev.dimension.flare.ui.model.takeSuccess
import dev.dimension.flare.unavailableAccountService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import okio.Path
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class PinTabsPresenterTest : RobolectricTest() {
    private lateinit var cacheDatabase: CacheDatabase
    private lateinit var root: Path
    private lateinit var timelineResolver: TimelineResolver
    private lateinit var appDataStore: AppDataStore
    private lateinit var settingsRepository: SettingsRepository
    private lateinit var appScope: CoroutineScope

    @BeforeTest
    fun setup() {
        cacheDatabase =
            Room
                .memoryDatabaseBuilder<CacheDatabase>()
                .setDriver(createDatabaseDriver())
                .setQueryCoroutineContext(Dispatchers.Unconfined)
                .build()
        root = createTestRootPath()
        val fileStorage = OkioFileStorage(createTestFileSystem(), root)
        timelineResolver = TimelineResolver(testPlatformRuntimeData(), unavailableAccountService())
        appDataStore = AppDataStore(fileStorage)
        appScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        settingsRepository =
            SettingsRepository(
                fileStorage = fileStorage,
                cacheDatabase = cacheDatabase,
                appDataStore = appDataStore,
                timelineResolver = timelineResolver,
            )
        startKoin {
            modules(
                module {
                    testSingle { settingsRepository }
                    testSingle { timelineResolver }
                    testSingle<CoroutineScope> { appScope }
                },
            )
        }
    }

    @AfterTest
    fun tearDown() {
        appScope.cancel()
        cacheDatabase.close()
        stopKoin()
        deleteTestRootPath(root)
    }

    @Test
    fun pinTabUpdatesPersistedSystemHomeMixedTimelineAndClearsSavedPosition() =
        runTest {
            val first = accountSlot("1", "mastodon.social")
            val second = accountSlot("2", "bsky.social")
            val third = accountSlot("3", "misskey.io")
            settingsRepository.updateTabSettingsV2 {
                TabSettingsV2(
                    homeSlots = listOf(first, second).normalizeSystemHomeMixedTimeline(enabled = true),
                )
            }
            appDataStore.homeTimelinePreferences.updateData {
                it.copy(
                    positions =
                        mapOf(
                            SYSTEM_HOME_MIXED_TIMELINE_ID to HomeTimelinePosition("source", TimelineReadingPosition(1, 0.0), 1L),
                        ),
                )
            }

            withPresenterState { state ->
                val thirdTab = timelineResolver.toTabItem(third)
                state().pinTab(thirdTab)
                awaitAppScopeIdle()
                advanceUntilIdle()

                val persistedSlots = settingsRepository.tabSettingsV2.first().homeSlots
                assertEquals(
                    listOf(SYSTEM_HOME_MIXED_TIMELINE_ID, first.id, second.id, third.id),
                    persistedSlots.map { it.id },
                )
                val systemGroup = assertIs<TimelineSlotContent.Group>(persistedSlots.first().content)
                assertEquals(
                    listOf(first.id, second.id, third.id),
                    systemGroup.children.map { it.id },
                )
                assertNull(
                    appDataStore.homeTimelinePreferences.data
                        .first()
                        .positions[SYSTEM_HOME_MIXED_TIMELINE_ID],
                )
                assertTrue(state().pins.takeSuccess()!!.contains(thirdTab))
            }
        }

    @Test
    fun pinTabDoesNotAutoEnableSystemHomeMixedTimelineWhenGoingFromOneToTwoTabs() =
        runTest {
            val first = accountSlot("1", "mastodon.social")
            val second = accountSlot("2", "bsky.social")
            settingsRepository.updateTabSettingsV2 {
                TabSettingsV2(homeSlots = listOf(first))
            }

            withPresenterState { state ->
                val secondTab = timelineResolver.toTabItem(second)
                state().pinTab(secondTab)
                awaitAppScopeIdle()
                advanceUntilIdle()

                val persistedSlots = settingsRepository.tabSettingsV2.first().homeSlots
                assertEquals(listOf(first.id, second.id), persistedSlots.map { it.id })
                assertTrue(state().pins.takeSuccess()!!.contains(secondTab))
            }
        }

    @Test
    fun pinTabDoesNotReEnableMixedTimelineWhenStaleSingleChildSystemHomeExists() =
        runTest {
            val first = accountSlot("1", "mastodon.social")
            val second = accountSlot("2", "bsky.social")
            val staleSystemHome =
                TimelineSlot(
                    id = SYSTEM_HOME_MIXED_TIMELINE_ID,
                    content =
                        TimelineSlotContent.Group(
                            children = listOf(first),
                            source = GroupSource.SystemHome,
                            mergePolicy = TimelineMergePolicy.TimePerPage,
                        ),
                )
            settingsRepository.updateTabSettingsV2 {
                TabSettingsV2(homeSlots = listOf(staleSystemHome, first))
            }

            withPresenterState { state ->
                val secondTab = timelineResolver.toTabItem(second)
                state().pinTab(secondTab)
                awaitAppScopeIdle()
                advanceUntilIdle()

                val persistedSlots = settingsRepository.tabSettingsV2.first().homeSlots
                assertEquals(listOf(first.id, second.id), persistedSlots.map { it.id })
                assertTrue(state().pins.takeSuccess()!!.contains(secondTab))
            }
        }

    @Test
    fun pinTabsPreservesOrderInSingleUpdate() =
        runTest {
            val first = accountSlot("1", "mastodon.social")
            val second = accountSlot("2", "bsky.social")
            val third = accountSlot("3", "misskey.io")
            val fourth = accountSlot("4", "pixiv.net")
            settingsRepository.updateTabSettingsV2 {
                TabSettingsV2(
                    homeSlots = listOf(first, second).normalizeSystemHomeMixedTimeline(enabled = true),
                )
            }

            withPresenterState { state ->
                val thirdTab = timelineResolver.toTabItem(third)
                val fourthTab = timelineResolver.toTabItem(fourth)
                state().pinTabs(listOf(thirdTab, fourthTab, thirdTab))
                awaitAppScopeIdle()
                advanceUntilIdle()

                val persistedSlots = settingsRepository.tabSettingsV2.first().homeSlots
                assertEquals(
                    listOf(SYSTEM_HOME_MIXED_TIMELINE_ID, first.id, second.id, third.id, fourth.id),
                    persistedSlots.map { it.id },
                )
                val systemGroup = assertIs<TimelineSlotContent.Group>(persistedSlots.first().content)
                assertEquals(
                    listOf(first.id, second.id, third.id, fourth.id),
                    systemGroup.children.map { it.id },
                )
            }
        }

    @Test
    fun unpinTabUpdatesPersistedSystemHomeChildrenWhenTwoOrMoreTabsRemain() =
        runTest {
            val first = accountSlot("1", "mastodon.social")
            val second = accountSlot("2", "bsky.social")
            val third = accountSlot("3", "misskey.io")
            settingsRepository.updateTabSettingsV2 {
                TabSettingsV2(
                    homeSlots = listOf(first, second, third).normalizeSystemHomeMixedTimeline(enabled = true),
                )
            }
            appDataStore.homeTimelinePreferences.updateData {
                it.copy(
                    positions =
                        mapOf(
                            SYSTEM_HOME_MIXED_TIMELINE_ID to HomeTimelinePosition("source", TimelineReadingPosition(1, 0.0), 1L),
                        ),
                )
            }

            withPresenterState { state ->
                val thirdTab = timelineResolver.toTabItem(third)
                state().unpinTab(thirdTab)
                awaitAppScopeIdle()
                advanceUntilIdle()

                val persistedSlots = settingsRepository.tabSettingsV2.first().homeSlots
                assertEquals(
                    listOf(SYSTEM_HOME_MIXED_TIMELINE_ID, first.id, second.id),
                    persistedSlots.map { it.id },
                )
                val systemGroup = assertIs<TimelineSlotContent.Group>(persistedSlots.first().content)
                assertEquals(
                    listOf(first.id, second.id),
                    systemGroup.children.map { it.id },
                )
                assertNull(
                    appDataStore.homeTimelinePreferences.data
                        .first()
                        .positions[SYSTEM_HOME_MIXED_TIMELINE_ID],
                )
                assertFalse(state().pins.takeSuccess()!!.contains(thirdTab))
            }
        }

    @Test
    fun unpinTabRemovesPersistedSystemHomeSlotWhenFewerThanTwoTabsRemain() =
        runTest {
            val first = accountSlot("1", "mastodon.social")
            val second = accountSlot("2", "bsky.social")
            settingsRepository.updateTabSettingsV2 {
                TabSettingsV2(
                    homeSlots = listOf(first, second).normalizeSystemHomeMixedTimeline(enabled = true),
                )
            }

            withPresenterState { state ->
                val secondTab = timelineResolver.toTabItem(second)
                state().unpinTab(secondTab)
                awaitAppScopeIdle()
                advanceUntilIdle()

                val persistedSlots = settingsRepository.tabSettingsV2.first().homeSlots
                assertEquals(listOf(first.id), persistedSlots.map { it.id })
                assertFalse(state().pins.takeSuccess()!!.contains(secondTab))
            }
        }

    @Test
    fun unpinTabOfSystemHomeMixedTimelineDoesNotRecreateIt() =
        runTest {
            val first = accountSlot("1", "mastodon.social")
            val second = accountSlot("2", "bsky.social")
            val initialSlots = listOf(first, second).normalizeSystemHomeMixedTimeline(enabled = true)
            settingsRepository.updateTabSettingsV2 {
                TabSettingsV2(homeSlots = initialSlots)
            }

            withPresenterState { state ->
                val systemHomeTab = timelineResolver.toTabItem(initialSlots.first())
                state().unpinTab(systemHomeTab)
                awaitAppScopeIdle()
                advanceUntilIdle()

                val persistedSlots = settingsRepository.tabSettingsV2.first().homeSlots
                assertEquals(listOf(first.id, second.id), persistedSlots.map { it.id })
            }
        }

    @Test
    fun removeHomeTimelineTabBySourceIdRemovesSystemHomeWhenFewerThanTwoTabsRemain() =
        runTest {
            val first = accountSlot("1", "mastodon.social")
            val second = accountSlot("2", "bsky.social")
            settingsRepository.updateTabSettingsV2 {
                TabSettingsV2(
                    homeSlots = listOf(first, second).normalizeSystemHomeMixedTimeline(enabled = true),
                )
            }

            settingsRepository.removeHomeTimelineTabBySourceId(second.id)
            val persistedSlots = settingsRepository.tabSettingsV2.first().homeSlots
            assertEquals(listOf(first.id), persistedSlots.map { it.id })
        }

    @Test
    fun updatePinsReplacesOriginalInPlaceAndPreservesActiveSystemHomeMixedTimeline() =
        runTest {
            val first = accountSlot("1", "mastodon.social")
            val oldFeed = accountSlot("2", "old.example")
            val newFeed = accountSlot("3", "new.example")
            settingsRepository.updateTabSettingsV2 {
                TabSettingsV2(
                    homeSlots = listOf(first, oldFeed).normalizeSystemHomeMixedTimeline(enabled = true),
                )
            }

            withPresenterState { state ->
                val oldTab = timelineResolver.toTabItem(oldFeed)
                val newTab = timelineResolver.toTabItem(newFeed)
                state().updatePins(pin = listOf(newTab), unpin = listOf(oldTab))
                awaitAppScopeIdle()
                advanceUntilIdle()

                val persistedSlots = settingsRepository.tabSettingsV2.first().homeSlots
                assertEquals(
                    listOf(SYSTEM_HOME_MIXED_TIMELINE_ID, first.id, newFeed.id),
                    persistedSlots.map { it.id },
                )
                val systemGroup = assertIs<TimelineSlotContent.Group>(persistedSlots.first().content)
                assertEquals(
                    listOf(first.id, newFeed.id),
                    systemGroup.children.map { it.id },
                )
                assertFalse(state().pins.takeSuccess()!!.contains(oldTab))
                assertTrue(state().pins.takeSuccess()!!.contains(newTab))
            }
        }

    @Test
    fun updatePinsPreservesMiddleSlotOrderWhenReplacingOriginal() =
        runTest {
            val first = accountSlot("1", "mastodon.social")
            val oldFeed = accountSlot("2", "old.example")
            val third = accountSlot("3", "bsky.social")
            val newFeed = accountSlot("4", "new.example")
            settingsRepository.updateTabSettingsV2 {
                TabSettingsV2(homeSlots = listOf(first, oldFeed, third))
            }

            withPresenterState { state ->
                val oldTab = timelineResolver.toTabItem(oldFeed)
                val newTab = timelineResolver.toTabItem(newFeed)
                state().updatePins(pin = listOf(newTab), unpin = listOf(oldTab))
                awaitAppScopeIdle()
                advanceUntilIdle()

                val persistedSlots = settingsRepository.tabSettingsV2.first().homeSlots
                assertEquals(listOf(first.id, newFeed.id, third.id), persistedSlots.map { it.id })
            }
        }

    @Test
    fun updatePinsUnpinsOriginalWhenEditingUrlWithPinDisabled() =
        runTest {
            val first = accountSlot("1", "mastodon.social")
            val oldFeed = accountSlot("2", "old.example")
            val newFeed = accountSlot("3", "new.example")
            settingsRepository.updateTabSettingsV2 {
                TabSettingsV2(
                    homeSlots = listOf(first, oldFeed).normalizeSystemHomeMixedTimeline(enabled = true),
                )
            }

            withPresenterState { state ->
                val oldTab = timelineResolver.toTabItem(oldFeed)
                val newTab = timelineResolver.toTabItem(newFeed)
                state().updatePins(pin = emptyList(), unpin = listOf(oldTab, newTab))
                awaitAppScopeIdle()
                advanceUntilIdle()

                val persistedSlots = settingsRepository.tabSettingsV2.first().homeSlots
                assertEquals(listOf(first.id), persistedSlots.map { it.id })
                assertFalse(state().pins.takeSuccess()!!.contains(oldTab))
                assertFalse(state().pins.takeSuccess()!!.contains(newTab))
            }
        }

    @Test
    fun updatePinsRemovesOriginalWithoutDuplicatingAlreadyPinnedTarget() =
        runTest {
            val first = accountSlot("1", "mastodon.social")
            val oldFeed = accountSlot("2", "old.example")
            val existingNewFeed = accountSlot("3", "new.example")
            settingsRepository.updateTabSettingsV2 {
                TabSettingsV2(
                    homeSlots = listOf(first, oldFeed, existingNewFeed).normalizeSystemHomeMixedTimeline(enabled = true),
                )
            }

            withPresenterState { state ->
                val oldTab = timelineResolver.toTabItem(oldFeed)
                val newTab = timelineResolver.toTabItem(existingNewFeed)
                state().updatePins(pin = listOf(newTab), unpin = listOf(oldTab))
                awaitAppScopeIdle()
                advanceUntilIdle()

                val persistedSlots = settingsRepository.tabSettingsV2.first().homeSlots
                assertEquals(
                    listOf(SYSTEM_HOME_MIXED_TIMELINE_ID, first.id, existingNewFeed.id),
                    persistedSlots.map { it.id },
                )
                val systemGroup = assertIs<TimelineSlotContent.Group>(persistedSlots.first().content)
                assertEquals(listOf(first.id, existingNewFeed.id), systemGroup.children.map { it.id })
            }
        }

    @Test
    fun updatePinsKeepsTabInPlaceWhenOriginalAndTargetHaveSameId() =
        runTest {
            val first = accountSlot("1", "mastodon.social")
            val feed = accountSlot("2", "same.example")
            val third = accountSlot("3", "bsky.social")
            settingsRepository.updateTabSettingsV2 {
                TabSettingsV2(homeSlots = listOf(first, feed, third))
            }

            withPresenterState { state ->
                val tab = timelineResolver.toTabItem(feed)
                state().updatePins(pin = listOf(tab), unpin = listOf(tab))
                awaitAppScopeIdle()
                advanceUntilIdle()

                val persistedSlots = settingsRepository.tabSettingsV2.first().homeSlots
                assertEquals(listOf(first.id, feed.id, third.id), persistedSlots.map { it.id })
            }
        }

    private suspend fun TestScope.withPresenterState(block: suspend (() -> PinTabsPresenter.State<UiTimelineTabItem>) -> Unit) {
        val presenter = TestPinTabsPresenter()
        var latestState: PinTabsPresenter.State<UiTimelineTabItem>? = null
        val job =
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                moleculeFlow(RecompositionMode.Immediate) { presenter.body() }.collect {
                    latestState = it
                }
            }
        advanceUntilIdle()
        try {
            block { latestState!! }
        } finally {
            job.cancel()
        }
    }

    private suspend fun awaitAppScopeIdle() {
        appScope.coroutineContext.job.children
            .toList()
            .forEach { it.join() }
    }

    private fun accountSlot(
        id: String,
        host: String,
    ) = HomeTimelineTabItem(AccountType.Specific(MicroBlogKey(id, host))).toTimelineSlotOrNull()!!

    private class TestPinTabsPresenter : PinTabsPresenter<UiTimelineTabItem>() {
        override fun getTimelineTabItem(item: UiTimelineTabItem): UiTimelineTabItem = item
    }
}

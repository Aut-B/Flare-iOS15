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
import dev.dimension.flare.data.io.OkioFileStorage
import dev.dimension.flare.data.model.BottomBarBehavior
import dev.dimension.flare.data.model.tab.TimelineResolver
import dev.dimension.flare.data.repository.SettingsRepository
import dev.dimension.flare.deleteTestRootPath
import dev.dimension.flare.di.startKoin
import dev.dimension.flare.di.testSingle
import dev.dimension.flare.memoryDatabaseBuilder
import dev.dimension.flare.testPlatformRuntimeData
import dev.dimension.flare.unavailableAccountService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsPresenterTest : RobolectricTest() {
    @Test
    fun updateBottomBarBehaviorPersistsAcrossGlobalAppearance() =
        runTest {
            Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
            val root = createTestRootPath()
            val cacheDatabase =
                Room
                    .memoryDatabaseBuilder<CacheDatabase>()
                    .setDriver(createDatabaseDriver())
                    .setQueryCoroutineContext(Dispatchers.Unconfined)
                    .build()
            val fileStorage = OkioFileStorage(createTestFileSystem(), root)
            val appDataStore = AppDataStore(fileStorage)
            val settingsRepository =
                SettingsRepository(
                    fileStorage = fileStorage,
                    cacheDatabase = cacheDatabase,
                    appDataStore = appDataStore,
                    timelineResolver = TimelineResolver(testPlatformRuntimeData(), unavailableAccountService()),
                )
            val scope = CoroutineScope(backgroundScope.coroutineContext + Job(backgroundScope.coroutineContext[Job]))
            startKoin {
                modules(
                    module {
                        testSingle { settingsRepository }
                        testSingle<CoroutineScope> { scope }
                    },
                )
            }
            try {
                assertEquals(
                    BottomBarBehavior.MinimizeOnScroll,
                    settingsRepository.globalAppearance.first().bottomBarBehavior,
                )

                val presenter = SettingsPresenter()
                val states = moleculeFlow(RecompositionMode.Immediate) { presenter.body() }.stateIn(scope)
                val state = states.value

                state.updateBottomBarBehavior(BottomBarBehavior.AlwaysShow)
                val fixed = settingsRepository.globalAppearance.first { it.bottomBarBehavior == BottomBarBehavior.AlwaysShow }
                assertEquals(BottomBarBehavior.AlwaysShow, fixed.bottomBarBehavior)

                state.updateBottomBarBehavior(BottomBarBehavior.MinimizeOnScroll)
                val minimizing =
                    settingsRepository.globalAppearance.first { it.bottomBarBehavior == BottomBarBehavior.MinimizeOnScroll }
                assertEquals(BottomBarBehavior.MinimizeOnScroll, minimizing.bottomBarBehavior)
            } finally {
                scope.cancel()
                cacheDatabase.close()
                stopKoin()
                deleteTestRootPath(root)
                Dispatchers.resetMain()
            }
        }
}

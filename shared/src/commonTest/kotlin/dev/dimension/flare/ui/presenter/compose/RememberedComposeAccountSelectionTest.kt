package dev.dimension.flare.ui.presenter.compose

import androidx.datastore.core.DataStore
import dev.dimension.flare.data.datastore.model.ComposeConfigData
import dev.dimension.flare.model.MicroBlogKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class RememberedComposeAccountSelectionTest {
    private val accountMutationMutex = Mutex()
    private var existingAccounts = emptyList<MicroBlogKey>()
    private val firstAccount = MicroBlogKey("alice", "example.social")
    private val secondAccount = MicroBlogKey("bob", "example.social")
    private val pluginAccount = MicroBlogKey("carol", "plugin.social")

    @Test
    fun recreatedSelectionRestoresLastManuallySelectedAccounts() =
        runTest {
            val preferences = MemoryComposeConfigDataStore()
            val original = newSelection(preferences, this)
            updateAccounts(original, listOf(firstAccount, secondAccount))
            original.restore()
            assertEquals(listOf(firstAccount), original.selectedAccountKeys.first())

            original.toggleAccount(secondAccount)
            assertEquals(listOf(firstAccount, secondAccount), original.selectedAccountKeys.first())

            original.toggleAccount(firstAccount)
            assertEquals(listOf(secondAccount), original.selectedAccountKeys.first())

            val reopened = newSelection(preferences, this)
            updateAccounts(reopened, listOf(firstAccount, secondAccount))
            reopened.restore()
            assertEquals(listOf(secondAccount), reopened.selectedAccountKeys.first())
        }

    @Test
    fun cannotDeselectLastRemainingAccount() =
        runTest {
            val preferences = MemoryComposeConfigDataStore(listOf(secondAccount))
            val selection = newSelection(preferences, this)
            updateAccounts(selection, listOf(firstAccount, secondAccount))
            selection.restore()

            selection.toggleAccount(secondAccount)
            advanceUntilIdle()
            assertEquals(listOf(secondAccount), selection.selectedAccountKeys.first())
            assertEquals(listOf(secondAccount), preferences.snapshot.value.lastAccounts)
            assertEquals(emptyList(), preferences.writes)
        }

    @Test
    fun restorationWaitsForPreferencesInsteadOfSelectingFirstAccount() =
        runTest {
            val readGate = CompletableDeferred<Unit>()
            val preferences = MemoryComposeConfigDataStore(listOf(secondAccount), beforeRead = { readGate.await() })
            val selection = newSelection(preferences, this)
            updateAccounts(selection, listOf(firstAccount, secondAccount))
            val restore = launch(start = CoroutineStart.UNDISPATCHED) { selection.restore() }
            assertEquals(emptyList(), selection.selectedAccountKeys.first())

            readGate.complete(Unit)
            restore.join()
            assertEquals(listOf(secondAccount), selection.selectedAccountKeys.first())
        }

    @Test
    fun manualSelectionWinsOverLateRestoration() =
        runTest {
            val readGate = CompletableDeferred<Unit>()
            val preferences = MemoryComposeConfigDataStore(listOf(secondAccount), beforeRead = { readGate.await() })
            val selection = newSelection(preferences, this)
            updateAccounts(selection, listOf(firstAccount, secondAccount))
            val restore = launch(start = CoroutineStart.UNDISPATCHED) { selection.restore() }
            selection.toggleAccount(firstAccount)

            readGate.complete(Unit)
            restore.join()
            advanceUntilIdle()
            assertEquals(listOf(firstAccount), selection.selectedAccountKeys.first())
            assertEquals(listOf(firstAccount), preferences.snapshot.value.lastAccounts)
        }

    @Test
    fun rapidTogglesAreWrittenInOrderEvenAfterPageCloses() =
        runTest {
            val writeGate = CompletableDeferred<Unit>()
            val preferences = MemoryComposeConfigDataStore(listOf(firstAccount), beforeWrite = { writeGate.await() })
            val selection = newSelection(preferences, this)
            updateAccounts(selection, listOf(firstAccount, secondAccount))
            selection.restore()

            val page =
                launch {
                    selection.toggleAccount(secondAccount)
                    selection.toggleAccount(firstAccount)
                    selection.toggleAccount(firstAccount)
                }
            page.join()
            page.cancelAndJoin()
            assertEquals(listOf(secondAccount, firstAccount), selection.selectedAccountKeys.first())
            assertEquals(listOf(firstAccount), preferences.snapshot.value.lastAccounts)

            writeGate.complete(Unit)
            advanceUntilIdle()
            assertEquals(
                listOf(
                    listOf(firstAccount, secondAccount),
                    listOf(secondAccount),
                    listOf(secondAccount, firstAccount),
                ),
                preferences.writes,
            )
            assertEquals(listOf(secondAccount, firstAccount), preferences.snapshot.value.lastAccounts)
        }

    @Test
    fun reopeningWaitsForPreviousPagesPendingSave() =
        runTest {
            val writeGate = CompletableDeferred<Unit>()
            val preferences = MemoryComposeConfigDataStore(listOf(firstAccount), beforeWrite = { writeGate.await() })
            val original = newSelection(preferences, this)
            updateAccounts(original, listOf(firstAccount, secondAccount))
            original.restore()
            original.toggleAccount(secondAccount)

            val reopened = newSelection(preferences, this)
            updateAccounts(reopened, listOf(firstAccount, secondAccount))
            val restore = launch(start = CoroutineStart.UNDISPATCHED) { reopened.restore() }
            try {
                assertEquals(emptyList(), reopened.selectedAccountKeys.first())
            } finally {
                writeGate.complete(Unit)
            }
            restore.join()
            assertEquals(listOf(firstAccount, secondAccount), reopened.selectedAccountKeys.first())
        }

    @Test
    fun lateArrivingPluginAccountRestoresWithoutOverwritingPreference() =
        runTest {
            val preferences = MemoryComposeConfigDataStore(listOf(pluginAccount))
            existingAccounts = listOf(firstAccount, pluginAccount)
            val selection = newSelection(preferences, this)
            selection.updateAccounts(listOf(firstAccount))
            selection.restore()
            advanceUntilIdle()

            // Temporarily falls back to first available account without clobbering saved preference.
            assertEquals(listOf(firstAccount), selection.selectedAccountKeys.first())
            assertEquals(listOf(pluginAccount), preferences.snapshot.value.lastAccounts)
            assertEquals(emptyList(), preferences.writes)

            // Once plugin loads, remembered account is restored.
            selection.updateAccounts(listOf(firstAccount, pluginAccount))
            advanceUntilIdle()
            assertEquals(listOf(pluginAccount), selection.selectedAccountKeys.first())
            assertEquals(listOf(pluginAccount), preferences.snapshot.value.lastAccounts)
        }

    @Test
    fun partialRememberedMultiAccountRestoresMissingPluginAccountWhenLoaded() =
        runTest {
            val preferences = MemoryComposeConfigDataStore(listOf(firstAccount, pluginAccount))
            existingAccounts = listOf(firstAccount, secondAccount, pluginAccount)
            val selection = newSelection(preferences, this)
            selection.updateAccounts(listOf(firstAccount, secondAccount))
            selection.restore()
            advanceUntilIdle()

            assertEquals(listOf(firstAccount), selection.selectedAccountKeys.first())
            assertEquals(listOf(firstAccount, pluginAccount), preferences.snapshot.value.lastAccounts)

            selection.updateAccounts(listOf(firstAccount, secondAccount, pluginAccount))
            advanceUntilIdle()
            assertEquals(listOf(firstAccount, pluginAccount), selection.selectedAccountKeys.first())
        }

    @Test
    fun manualSelectionBeforeLatePluginLoadsIsNotOverriddenWhenPluginArrives() =
        runTest {
            val preferences = MemoryComposeConfigDataStore(listOf(pluginAccount))
            existingAccounts = listOf(firstAccount, secondAccount, pluginAccount)
            val selection = newSelection(preferences, this)
            selection.updateAccounts(listOf(firstAccount, secondAccount))
            selection.restore()
            selection.toggleAccount(secondAccount)
            advanceUntilIdle()

            selection.updateAccounts(listOf(firstAccount, secondAccount, pluginAccount))
            advanceUntilIdle()
            assertEquals(listOf(firstAccount, secondAccount), selection.selectedAccountKeys.first())
            assertEquals(listOf(firstAccount, secondAccount), preferences.snapshot.value.lastAccounts)
        }

    @Test
    fun deletedRememberedAccountIsPrunedAndNotRestoredOnReopen() =
        runTest {
            val deleted = MicroBlogKey("deleted", "example.social")
            val preferences = MemoryComposeConfigDataStore(listOf(deleted, secondAccount))
            val selection = newSelection(preferences, this)
            updateAccounts(selection, listOf(firstAccount, secondAccount))
            selection.restore()
            advanceUntilIdle()

            assertEquals(listOf(secondAccount), selection.selectedAccountKeys.first())
            assertEquals(listOf(secondAccount), preferences.snapshot.value.lastAccounts)
        }

    @Test
    fun deletedRememberedAccountIsNotResurrectedIfReaddedInSameSession() =
        runTest {
            val preferences = MemoryComposeConfigDataStore(listOf(secondAccount))
            val selection = newSelection(preferences, this)
            updateAccounts(selection, listOf(firstAccount, secondAccount))
            selection.restore()
            assertEquals(listOf(secondAccount), selection.selectedAccountKeys.first())

            updateAccounts(selection, listOf(firstAccount))
            advanceUntilIdle()
            assertEquals(listOf(firstAccount), selection.selectedAccountKeys.first())
            assertEquals(emptyList(), preferences.snapshot.value.lastAccounts)

            updateAccounts(selection, listOf(secondAccount, firstAccount))
            advanceUntilIdle()
            assertEquals(listOf(firstAccount), selection.selectedAccountKeys.first())
            assertEquals(emptyList(), preferences.snapshot.value.lastAccounts)
        }

    @Test
    fun accountReorderingDoesNotChangeDefaultSelection() =
        runTest {
            val preferences = MemoryComposeConfigDataStore()
            val selection = newSelection(preferences, this)
            updateAccounts(selection, listOf(firstAccount, secondAccount))
            selection.restore()
            assertEquals(listOf(firstAccount), selection.selectedAccountKeys.first())

            updateAccounts(selection, listOf(secondAccount, firstAccount))
            advanceUntilIdle()
            assertEquals(listOf(firstAccount), selection.selectedAccountKeys.first())
            assertEquals(emptyList(), preferences.writes)
        }

    @Test
    fun queuedDeletionCannotBeUndoneByEarlierSelectionWrite() =
        runTest {
            val preferences = MemoryComposeConfigDataStore(listOf(firstAccount))
            val selection = newSelection(preferences, this)
            updateAccounts(selection, listOf(firstAccount, secondAccount))
            selection.restore()

            // Simulate an in-flight AccountRepository.deleteAccount holding accountMutationMutex.
            val deletionGate = CompletableDeferred<Unit>()
            val deletion =
                launch(start = CoroutineStart.UNDISPATCHED) {
                    accountMutationMutex.withLock {
                        deletionGate.await()
                        existingAccounts = listOf(firstAccount)
                        preferences.updateData {
                            it.copy(lastAccounts = it.lastAccounts.filterNot { key -> key == secondAccount })
                        }
                    }
                }
            selection.toggleAccount(secondAccount)
            deletionGate.complete(Unit)
            deletion.join()
            advanceUntilIdle()

            // The queued toggleAccount must observe accountExists(secondAccount) == false and not resurrect it.
            assertEquals(listOf(firstAccount), preferences.snapshot.value.lastAccounts)
            selection.updateAccounts(listOf(firstAccount))
            advanceUntilIdle()
            assertEquals(listOf(firstAccount), selection.selectedAccountKeys.first())
        }

    @Test
    fun nonPersistingSelectionRestoresWithoutWritingOrPruning() =
        runTest {
            val deleted = MicroBlogKey("deleted", "example.social")
            val preferences = MemoryComposeConfigDataStore(listOf(deleted, secondAccount))
            val selection = newSelection(preferences, this, persistByDefault = false)
            updateAccounts(selection, listOf(firstAccount, secondAccount))
            selection.restore()
            advanceUntilIdle()

            assertEquals(listOf(secondAccount), selection.selectedAccountKeys.first())
            assertEquals(listOf(deleted, secondAccount), preferences.snapshot.value.lastAccounts)

            selection.toggleAccount(firstAccount)
            advanceUntilIdle()
            assertEquals(listOf(secondAccount, firstAccount), selection.selectedAccountKeys.first())
            assertEquals(listOf(deleted, secondAccount), preferences.snapshot.value.lastAccounts)
            assertEquals(emptyList(), preferences.writes)
        }

    @Test
    fun draftOverrideStopsPersistenceAndDoesNotOverwriteLastAccounts() =
        runTest {
            val preferences = MemoryComposeConfigDataStore(listOf(secondAccount))
            val selection = newSelection(preferences, this)
            updateAccounts(selection, listOf(firstAccount, secondAccount))
            selection.restore()
            assertEquals(listOf(secondAccount), selection.selectedAccountKeys.first())

            selection.overrideSelection(listOf(firstAccount), persist = false)
            assertEquals(listOf(firstAccount), selection.selectedAccountKeys.first())
            selection.toggleAccount(secondAccount)
            advanceUntilIdle()
            assertEquals(listOf(firstAccount, secondAccount), selection.selectedAccountKeys.first())
            assertEquals(listOf(secondAccount), preferences.snapshot.value.lastAccounts)
            assertEquals(emptyList(), preferences.writes)
        }

    @Test
    fun unreadablePreferencesAndFailedWritesKeepSelectionUsable() =
        runTest {
            val preferences =
                MemoryComposeConfigDataStore(
                    beforeRead = { error("read failed") },
                    beforeWrite = { error("write failed") },
                )
            val selection = newSelection(preferences, this)
            updateAccounts(selection, listOf(firstAccount, secondAccount))
            selection.restore()
            assertEquals(listOf(firstAccount), selection.selectedAccountKeys.first())

            selection.toggleAccount(secondAccount)
            advanceUntilIdle()
            assertEquals(listOf(firstAccount, secondAccount), selection.selectedAccountKeys.first())
            assertEquals(emptyList(), preferences.snapshot.value.lastAccounts)
        }

    private fun newSelection(
        preferences: DataStore<ComposeConfigData>,
        scope: CoroutineScope,
        persistByDefault: Boolean = true,
    ) = RememberedComposeAccountSelection(
        preferences = preferences,
        appScope = scope,
        accountMutationMutex = accountMutationMutex,
        accountExists = { it in existingAccounts },
        persistByDefault = persistByDefault,
    )

    private fun updateAccounts(
        selection: RememberedComposeAccountSelection,
        keys: List<MicroBlogKey>,
    ) {
        existingAccounts = keys
        selection.updateAccounts(keys)
    }
}

private class MemoryComposeConfigDataStore(
    initialAccounts: List<MicroBlogKey> = emptyList(),
    private val beforeRead: suspend () -> Unit = {},
    private val beforeWrite: suspend () -> Unit = {},
) : DataStore<ComposeConfigData> {
    val snapshot = MutableStateFlow(ComposeConfigData(lastAccounts = initialAccounts))
    val writes = mutableListOf<List<MicroBlogKey>>()
    private val mutex = Mutex()
    private var initialized = false
    override val data = snapshot

    override suspend fun updateData(transform: suspend (t: ComposeConfigData) -> ComposeConfigData): ComposeConfigData =
        mutex.withLock {
            if (!initialized) {
                beforeRead()
                initialized = true
            }
            val updated = transform(snapshot.value)
            if (updated != snapshot.value) {
                beforeWrite()
                snapshot.value = updated
                writes.add(updated.lastAccounts)
            }
            snapshot.value
        }
}

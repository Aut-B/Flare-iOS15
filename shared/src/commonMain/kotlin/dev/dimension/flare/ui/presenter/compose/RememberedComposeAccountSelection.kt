package dev.dimension.flare.ui.presenter.compose

import androidx.datastore.core.DataStore
import dev.dimension.flare.data.datastore.model.ComposeConfigData
import dev.dimension.flare.model.MicroBlogKey
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class RememberedComposeAccountSelection(
    private val preferences: DataStore<ComposeConfigData>,
    private val appScope: CoroutineScope,
    private val accountMutationMutex: Mutex,
    private val accountExists: suspend (MicroBlogKey) -> Boolean,
    persistByDefault: Boolean = true,
) {
    private data class RememberedKeysState(
        val keys: List<MicroBlogKey> = emptyList(),
        val generation: Long = 0L,
    )

    private val selected = MutableStateFlow<ImmutableList<MicroBlogKey>>(persistentListOf())
    val selectedAccountKeys: StateFlow<ImmutableList<MicroBlogKey>> = selected.asStateFlow()

    private val rememberedState = MutableStateFlow(RememberedKeysState())
    private var availableAccounts: List<MicroBlogKey>? = null
    private var restored = false
    private var overrideActive = false
    private var persistenceEnabled = persistByDefault
    private var lastCheckedMissing: Set<MicroBlogKey> = emptySet()

    val isPersistenceEnabled: Boolean
        get() = persistenceEnabled

    suspend fun restore() {
        if (restored || overrideActive) return
        val saved =
            try {
                // Wait behind saves from a closing or concurrent compose session without altering preferences.
                accountMutationMutex.withLock {
                    preferences.updateData { it }.lastAccounts
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                error.printStackTrace()
                emptyList()
            }
        if (!restored && !overrideActive) {
            rememberedState.update { state ->
                RememberedKeysState(
                    keys = saved.distinct(),
                    generation = state.generation + 1,
                )
            }
            lastCheckedMissing = emptySet()
            restored = true
        }
        resolveSelection()
    }

    fun updateAccounts(keys: List<MicroBlogKey>) {
        availableAccounts = keys.distinct()
        resolveSelection()
    }

    fun toggleAccount(key: MicroBlogKey) {
        val keys = availableAccounts ?: return
        if (key !in keys) return
        val current = selected.value.filter { it in keys }
        val next =
            if (key in current) {
                if (current.size <= 1) {
                    return
                }
                (current - key).toImmutableList()
            } else {
                (current + key).toImmutableList()
            }
        restored = true
        rememberedState.update { state ->
            RememberedKeysState(
                keys = next,
                generation = state.generation + 1,
            )
        }
        lastCheckedMissing = emptySet()
        selected.value = next
        if (persistenceEnabled) {
            persist { config ->
                val existing = next.filter { accountExists(it) }
                if (existing.isNotEmpty()) {
                    config.copy(lastAccounts = existing)
                } else {
                    config
                }
            }
        }
    }

    fun overrideSelection(
        keys: List<MicroBlogKey>,
        persist: Boolean = false,
    ) {
        val normalized = keys.distinct().toImmutableList()
        restored = true
        overrideActive = true
        persistenceEnabled = persist
        rememberedState.update { state ->
            RememberedKeysState(
                keys = normalized,
                generation = state.generation + 1,
            )
        }
        lastCheckedMissing = emptySet()
        selected.value = normalized
    }

    private fun resolveSelection() {
        if (overrideActive) return
        val keys = availableAccounts ?: return
        if (!restored) return

        val remembered = rememberedState.value
        val matched = remembered.keys.filter { it in keys }
        val missing = remembered.keys.filter { it !in keys }
        val fallbackCurrent = selected.value.filter { it in keys }
        selected.value =
            matched.takeIf { it.isNotEmpty() }?.toImmutableList()
                ?: fallbackCurrent.takeIf { it.isNotEmpty() }?.toImmutableList()
                ?: keys.firstOrNull()?.let { persistentListOf(it) }
                ?: persistentListOf()

        if (missing.isEmpty()) {
            lastCheckedMissing = emptySet()
        } else if (persistenceEnabled) {
            val missingSet = missing.toSet()
            if (missingSet != lastCheckedMissing) {
                lastCheckedMissing = missingSet
                val expectedGeneration = remembered.generation
                persist { config ->
                    val stale = missingSet.filterNot { accountExists(it) }.toSet()
                    if (stale.isEmpty()) {
                        config
                    } else {
                        rememberedState.update { state ->
                            if (state.generation == expectedGeneration) {
                                state.copy(keys = state.keys.filterNot { it in stale })
                            } else {
                                state
                            }
                        }
                        val pruned = config.lastAccounts.filterNot { it in stale }
                        if (pruned == config.lastAccounts) config else config.copy(lastAccounts = pruned)
                    }
                }
            }
        }
    }

    private fun persist(transform: suspend (ComposeConfigData) -> ComposeConfigData) {
        // Enqueue in click order, with a lifetime independent of the compose screen.
        appScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                accountMutationMutex.withLock {
                    preferences.updateData { transform(it) }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                error.printStackTrace()
            }
        }
    }
}

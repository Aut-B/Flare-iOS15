package dev.dimension.flare.data.database.cache

import dev.dimension.flare.model.AccountType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

internal class EmojiHistoryMemoryCache {
    private data class AccountCache(
        val loadedFromDb: Boolean,
        val shortcodes: List<String>,
    )

    private data class CacheSnapshot(
        val generation: Long = 0L,
        val entries: Map<AccountType.Specific, AccountCache> = emptyMap(),
    )

    private val state = MutableStateFlow(CacheSnapshot())

    fun currentGeneration(): Long = state.value.generation

    fun peek(accountType: AccountType.Specific): List<String>? =
        state.value.entries[accountType]
            ?.takeIf { it.loadedFromDb }
            ?.shortcodes

    fun seedFromDatabase(
        accountType: AccountType.Specific,
        shortcodes: List<String>,
        expectedGeneration: Long? = null,
    ): List<String> {
        var mergedResult: List<String> = emptyList()
        state.update { snapshot ->
            if (expectedGeneration != null && snapshot.generation != expectedGeneration) {
                mergedResult = snapshot.entries[accountType]?.shortcodes.orEmpty()
                return@update snapshot
            }
            val existing = snapshot.entries[accountType]
            val merged =
                if (existing != null && existing.loadedFromDb) {
                    existing.shortcodes
                } else {
                    val pending = existing?.shortcodes.orEmpty()
                    (pending + shortcodes).distinct()
                }
            mergedResult = merged
            snapshot.copy(
                entries = snapshot.entries + (accountType to AccountCache(loadedFromDb = true, shortcodes = merged)),
            )
        }
        return mergedResult
    }

    fun recordUsage(
        accountType: AccountType.Specific,
        shortcode: String,
    ) {
        state.update { snapshot ->
            val existing = snapshot.entries[accountType]
            val existingCodes = existing?.shortcodes.orEmpty()
            val updated =
                buildList(existingCodes.size + 1) {
                    add(shortcode)
                    for (code in existingCodes) {
                        if (code != shortcode) add(code)
                    }
                }
            snapshot.copy(
                entries =
                    snapshot.entries +
                        (
                            accountType to
                                AccountCache(
                                    loadedFromDb = existing?.loadedFromDb ?: false,
                                    shortcodes = updated,
                                )
                        ),
            )
        }
    }

    fun clear(accountType: AccountType.Specific) {
        state.update { snapshot ->
            CacheSnapshot(
                generation = snapshot.generation + 1L,
                entries = snapshot.entries - accountType,
            )
        }
    }

    fun clearAll() {
        state.update { snapshot ->
            CacheSnapshot(
                generation = snapshot.generation + 1L,
                entries = emptyMap(),
            )
        }
    }
}

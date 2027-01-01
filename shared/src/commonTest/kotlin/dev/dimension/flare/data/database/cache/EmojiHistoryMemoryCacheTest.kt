package dev.dimension.flare.data.database.cache

import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class EmojiHistoryMemoryCacheTest {
    private val accountA = AccountType.Specific(MicroBlogKey("1", "misskey.io"))
    private val accountB = AccountType.Specific(MicroBlogKey("2", "mastodon.social"))

    @Test
    fun `seedFromDatabase populates cache and recordUsage promotes to front without duplicates`() {
        val cache = EmojiHistoryMemoryCache()
        assertNull(cache.peek(accountA))

        val seeded = cache.seedFromDatabase(accountA, listOf("cat", "dog", "cat", "fox"))
        assertEquals(listOf("cat", "dog", "fox"), seeded)
        assertEquals(listOf("cat", "dog", "fox"), cache.peek(accountA))

        cache.recordUsage(accountA, "fox")
        assertEquals(listOf("fox", "cat", "dog"), cache.peek(accountA))

        cache.recordUsage(accountA, "owl")
        assertEquals(listOf("owl", "fox", "cat", "dog"), cache.peek(accountA))
    }

    @Test
    fun `recordUsage before cold database load does not expose partial cache and merges ahead of db`() {
        val cache = EmojiHistoryMemoryCache()

        cache.recordUsage(accountA, "fresh")
        assertNull(cache.peek(accountA))

        val merged = cache.seedFromDatabase(accountA, listOf("older", "fresh", "oldest"))
        assertEquals(listOf("fresh", "older", "oldest"), merged)
        assertEquals(listOf("fresh", "older", "oldest"), cache.peek(accountA))
    }

    @Test
    fun `clear removes single account and clearAll resets every account`() {
        val cache = EmojiHistoryMemoryCache()
        cache.seedFromDatabase(accountA, listOf("a1"))
        cache.seedFromDatabase(accountB, listOf("b1"))

        cache.clear(accountA)
        assertNull(cache.peek(accountA))
        assertEquals(listOf("b1"), cache.peek(accountB))

        cache.clearAll()
        assertNull(cache.peek(accountB))
    }

    @Test
    fun `stale seedFromDatabase after clear or clearAll does not resurrect cleared history`() {
        val cache = EmojiHistoryMemoryCache()
        val generationBeforeClear = cache.currentGeneration()
        cache.clear(accountA)

        val afterAccountClear =
            cache.seedFromDatabase(
                accountType = accountA,
                shortcodes = listOf("stale"),
                expectedGeneration = generationBeforeClear,
            )
        assertEquals(emptyList(), afterAccountClear)
        assertNull(cache.peek(accountA))

        val generationBeforeClearAll = cache.currentGeneration()
        cache.clearAll()

        val afterClearAll =
            cache.seedFromDatabase(
                accountType = accountB,
                shortcodes = listOf("stale_b"),
                expectedGeneration = generationBeforeClearAll,
            )
        assertEquals(emptyList(), afterClearAll)
        assertNull(cache.peek(accountB))
    }
}

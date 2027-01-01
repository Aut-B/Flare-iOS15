package dev.dimension.flare.ui.component

import dev.dimension.flare.ui.model.UiEmoji
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmojiPickerCatalogTest {
    private fun emoji(
        code: String,
        category: String = "",
        keywords: List<String> = listOf(code),
    ) = UiEmoji(
        shortcode = code,
        url = "https://example.test/$code.png",
        category = category,
        searchKeywords = keywords.toImmutableList(),
        insertText = " :$code: ",
    )

    @Test
    fun capsRecentAt24AndDeduplicatesPreservingOrder() {
        val history = listOf(emoji("a"), emoji("b"), emoji("a")) + (1..30).map { emoji("e$it") }
        val snapshot =
            buildEmojiPickerSnapshot(
                data = persistentMapOf("Pack" to persistentListOf(emoji("a"))),
                history = history,
                otherCategoryLabel = "Other",
            )
        assertEquals(24, snapshot.recent.size)
        assertEquals(listOf("a", "b", "e1"), snapshot.recent.take(3).map { it.shortcode })
    }

    @Test
    fun normalizesAndMergesBlankCategoriesWithoutCollidingWithNamedOther() {
        val snapshot =
            buildEmojiPickerSnapshot(
                data =
                    persistentMapOf(
                        "" to persistentListOf(emoji("u1")),
                        "   " to persistentListOf(emoji("u2")),
                        "Other" to persistentListOf(emoji("named1")),
                        "Empty" to persistentListOf(),
                    ),
                history = emptyList(),
                otherCategoryLabel = "Other",
            )
        assertEquals(2, snapshot.categories.size)
        assertEquals(EMOJI_PICKER_UNCATEGORIZED_ID, snapshot.categories[0].id)
        assertEquals("Other", snapshot.categories[0].displayName)
        assertEquals(listOf("u1", "u2"), snapshot.categories[0].emojis.map { it.shortcode })
        assertEquals("Other", snapshot.categories[1].id)
        assertEquals(listOf("named1"), snapshot.categories[1].emojis.map { it.shortcode })
        assertEquals(3, snapshot.totalEmojiCount)
    }

    @Test
    fun searchesAcrossShortcodeKeywordsAndCategoryNameWithDeduplication() {
        val shared = emoji("blobcat", category = "Cats", keywords = listOf("blobcat", "meow"))
        val sticker = emoji("yay", category = "Reactions", keywords = listOf("yay", "party"))
        val snapshot =
            buildEmojiPickerSnapshot(
                data =
                    persistentMapOf(
                        "Cats" to persistentListOf(shared),
                        "Favorites" to persistentListOf(shared, sticker),
                    ),
                history = emptyList(),
                otherCategoryLabel = "Other",
            )
        assertEquals(listOf("blobcat"), searchEmojiPicker(snapshot, "  MEOW ").map { it.shortcode })
        assertEquals(listOf("blobcat"), searchEmojiPicker(snapshot, "cats").map { it.shortcode })
        assertEquals(listOf("blobcat", "yay"), searchEmojiPicker(snapshot, "fav").map { it.shortcode })
        assertTrue(searchEmojiPicker(snapshot, "   ").isEmpty())
    }

    @Test
    fun resolvesStaleFilterBackToAllAndComputesIsMultiSection() {
        val singleOnly =
            buildEmojiPickerSnapshot(
                data = persistentMapOf("Only" to persistentListOf(emoji("a"))),
                history = emptyList(),
                otherCategoryLabel = "Other",
            )
        assertFalse(singleOnly.isMultiSection)
        assertEquals(EmojiPickerFilter.All, resolveEmojiPickerFilter(singleOnly, EmojiPickerFilter.Recent))
        assertEquals(EmojiPickerFilter.All, resolveEmojiPickerFilter(singleOnly, EmojiPickerFilter.Category("Gone")))
        assertEquals(
            EmojiPickerFilter.Category("Only"),
            resolveEmojiPickerFilter(singleOnly, EmojiPickerFilter.Category("Only")),
        )

        val withRecent =
            buildEmojiPickerSnapshot(
                data = persistentMapOf("Only" to persistentListOf(emoji("a"))),
                history = listOf(emoji("a")),
                otherCategoryLabel = "Other",
            )
        assertTrue(withRecent.isMultiSection)
        assertEquals(EmojiPickerFilter.Recent, resolveEmojiPickerFilter(withRecent, EmojiPickerFilter.Recent))
    }

    @Test
    fun categoryNavItemsHaveUniqueKeysEvenWhenServerNamesCategoriesAllOrRecent() {
        val snapshot =
            buildEmojiPickerSnapshot(
                data =
                    persistentMapOf(
                        "all" to persistentListOf(emoji("a1")),
                        "recent" to persistentListOf(emoji("r1")),
                    ),
                history = listOf(emoji("a1")),
                otherCategoryLabel = "Other",
            )
        val navItems =
            buildEmojiCategoryNavItems(
                snapshot = snapshot,
                allLabel = "All",
                recentLabel = "Recent",
            )
        val keys = navItems.map { it.key }
        assertEquals(4, keys.size)
        assertEquals(keys.size, keys.toSet().size)
    }
}

package dev.dimension.flare.ui.component

import androidx.compose.runtime.Immutable
import dev.dimension.flare.ui.model.UiEmoji
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList

internal const val EMOJI_PICKER_MAX_RECENT_COUNT = 24
internal const val EMOJI_PICKER_UNCATEGORIZED_ID = "__uncategorized__"

@Immutable
internal sealed interface EmojiPickerFilter {
    data object All : EmojiPickerFilter

    data object Recent : EmojiPickerFilter

    data class Category(
        val id: String,
    ) : EmojiPickerFilter
}

@Immutable
internal data class EmojiPickerCategory(
    val id: String,
    val displayName: String,
    val emojis: ImmutableList<UiEmoji>,
    val representative: UiEmoji,
)

@Immutable
internal data class EmojiPickerSnapshot(
    val recent: ImmutableList<UiEmoji>,
    val categories: ImmutableList<EmojiPickerCategory>,
    val totalEmojiCount: Int,
) {
    val isMultiSection: Boolean
        get() = categories.size > 1 || (recent.isNotEmpty() && categories.isNotEmpty())
}

internal fun buildEmojiPickerSnapshot(
    data: ImmutableMap<String, ImmutableList<UiEmoji>>,
    history: List<UiEmoji>,
    otherCategoryLabel: String,
): EmojiPickerSnapshot {
    val recentSeen = LinkedHashSet<String>()
    val recent =
        buildList {
            for (emoji in history) {
                if (size >= EMOJI_PICKER_MAX_RECENT_COUNT) break
                if (recentSeen.add(emoji.shortcode)) {
                    add(emoji)
                }
            }
        }.toImmutableList()

    val grouped = LinkedHashMap<String, MutableList<UiEmoji>>()
    val displayNames = HashMap<String, String>()
    for ((rawKey, emojis) in data) {
        if (emojis.isEmpty()) continue
        val isBlank = rawKey.isBlank()
        val id = if (isBlank) EMOJI_PICKER_UNCATEGORIZED_ID else rawKey
        val label = if (isBlank) otherCategoryLabel else rawKey
        displayNames.putIfAbsent(id, label)
        grouped.getOrPut(id) { mutableListOf() }.addAll(emojis)
    }

    var total = 0
    val categories =
        grouped.entries
            .map { (id, items) ->
                total += items.size
                val immutableItems = items.toImmutableList()
                EmojiPickerCategory(
                    id = id,
                    displayName = displayNames.getValue(id),
                    emojis = immutableItems,
                    representative = immutableItems.first(),
                )
            }.toImmutableList()

    return EmojiPickerSnapshot(
        recent = recent,
        categories = categories,
        totalEmojiCount = total,
    )
}

internal fun searchEmojiPicker(
    snapshot: EmojiPickerSnapshot,
    query: String,
): ImmutableList<UiEmoji> {
    val trimmed = query.trim()
    if (trimmed.isEmpty()) return persistentListOf()

    val seen = HashSet<String>()
    val matches = mutableListOf<UiEmoji>()
    for (category in snapshot.categories) {
        val categoryMatches = category.displayName.contains(trimmed, ignoreCase = true)
        for (emoji in category.emojis) {
            if (categoryMatches ||
                emoji.shortcode.contains(trimmed, ignoreCase = true) ||
                emoji.searchKeywords.any { it.contains(trimmed, ignoreCase = true) }
            ) {
                if (seen.add(emoji.shortcode)) {
                    matches.add(emoji)
                }
            }
        }
    }
    return matches.toImmutableList()
}

internal fun resolveEmojiPickerFilter(
    snapshot: EmojiPickerSnapshot,
    current: EmojiPickerFilter,
): EmojiPickerFilter =
    when (current) {
        EmojiPickerFilter.All -> {
            EmojiPickerFilter.All
        }

        EmojiPickerFilter.Recent -> {
            if (snapshot.recent.isNotEmpty()) EmojiPickerFilter.Recent else EmojiPickerFilter.All
        }

        is EmojiPickerFilter.Category -> {
            if (snapshot.categories.any { it.id == current.id }) current else EmojiPickerFilter.All
        }
    }

package dev.dimension.flare.data.database.cache

internal object CacheSearchQuerySupport {
    private const val MIN_FTS5_TRIGRAM_LENGTH = 3

    fun toLikePattern(query: String): String =
        buildString(query.length + 2) {
            append('%')
            query.forEach { char ->
                when (char) {
                    '\\', '%', '_' -> {
                        append('\\')
                        append(char)
                    }

                    else -> {
                        append(char)
                    }
                }
            }
            append('%')
        }

    fun toFts5Phrase(query: String): String = "\"${query.replace("\"", "\"\"")}\""

    fun supportsFts5TrigramQuery(trimmedQuery: String): Boolean {
        // SQLite FTS5's trigram tokenizer counts Unicode code points, not UTF-16 code units.
        var codePointCount = 0
        var index = 0
        while (index < trimmedQuery.length) {
            val current = trimmedQuery[index]
            index +=
                if (current.isHighSurrogate() &&
                    index + 1 < trimmedQuery.length &&
                    trimmedQuery[index + 1].isLowSurrogate()
                ) {
                    2
                } else {
                    1
                }
            codePointCount++
            if (codePointCount >= MIN_FTS5_TRIGRAM_LENGTH) {
                return true
            }
        }
        return false
    }
}

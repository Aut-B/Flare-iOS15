package dev.dimension.flare.ui.model

import androidx.compose.runtime.Immutable

@Immutable
public data class TranslationBarState(
    public val status: Status,
    public val sourceLanguageCode: String? = null,
    public val sourceLanguageDisplayName: String? = null,
    public val clickEvent: ClickEvent = ClickEvent.Noop,
) {
    public enum class Status {
        Idle,
        Translating,
        Translated,
        Failed,
    }
}

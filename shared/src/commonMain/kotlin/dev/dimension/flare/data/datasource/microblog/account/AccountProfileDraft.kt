package dev.dimension.flare.data.datasource.microblog.account

import androidx.compose.runtime.Immutable
import de.cketti.codepoints.deluxe.codePointSequence
import dev.dimension.flare.common.FileItem
import dev.dimension.flare.common.graphemeCount
import dev.dimension.flare.data.datasource.microblog.ComposeConfig
import dev.dimension.flare.ui.model.UiMedia
import dev.dimension.flare.ui.model.UiText
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlin.native.HiddenFromObjC

@Immutable
public enum class TextLengthMode {
    CodePoints,
    Graphemes,
    Utf16Chars,
}

@HiddenFromObjC
public fun String.countTextLength(mode: TextLengthMode): Int =
    when (mode) {
        TextLengthMode.CodePoints -> codePointSequence().count()
        TextLengthMode.Graphemes -> graphemeCount()
        TextLengthMode.Utf16Chars -> length
    }

@HiddenFromObjC
@Immutable
public data class ProfileImageSlot(
    public val currentImage: UiMedia.Image? = null,
    public val currentUrl: String? = currentImage?.url,
    public val supportsUpload: Boolean = true,
    public val supportsUrlInput: Boolean = false,
    public val canRemove: Boolean = false,
    public val supportedMimeTypes: Set<String>? = null,
    public val maxSizeBytes: Long? = null,
    public val compression: ComposeConfig.Media.Compression? = null,
    public val requireHttpsUrl: Boolean = false,
)

@HiddenFromObjC
@Immutable
public data class ProfileTextSlot(
    public val value: String,
    public val maxLength: Int? = null,
    public val lengthMode: TextLengthMode = TextLengthMode.CodePoints,
    public val allowBlank: Boolean = true,
    public val placeholder: UiText? = null,
)

@Immutable
public sealed interface ProfileImageChange {
    @Immutable
    public data object Unchanged : ProfileImageChange

    @Immutable
    public data class Upload(
        public val file: FileItem,
    ) : ProfileImageChange

    @Immutable
    public data class SetUrl(
        public val url: String,
    ) : ProfileImageChange

    @Immutable
    public data object Remove : ProfileImageChange
}

@HiddenFromObjC
@Immutable
public data class AccountEditSection(
    public val id: String,
    public val title: UiText? = null,
    public val fields: ImmutableList<AccountEditField>,
)

@Immutable
public sealed interface AccountEditField {
    public val id: String
    public val label: UiText
    public val description: UiText?

    @Immutable
    public data class Text(
        override val id: String,
        override val label: UiText,
        override val description: UiText? = null,
        public val value: String,
        public val placeholder: UiText? = null,
        public val maxLength: Int? = null,
        public val lengthMode: TextLengthMode = TextLengthMode.CodePoints,
        public val singleLine: Boolean = true,
        public val inputKind: InputKind = InputKind.Plain,
    ) : AccountEditField {
        @Immutable
        public enum class InputKind {
            Plain,
            Url,
            Date,
        }
    }

    @Immutable
    public data class Toggle(
        override val id: String,
        override val label: UiText,
        override val description: UiText? = null,
        public val value: Boolean,
    ) : AccountEditField

    @Immutable
    public data class KeyValueList(
        override val id: String,
        override val label: UiText,
        override val description: UiText? = null,
        public val items: ImmutableList<Entry>,
        public val maxItems: Int,
        public val maxKeyLength: Int? = null,
        public val maxValueLength: Int? = null,
        public val keyPlaceholder: UiText? = null,
        public val valuePlaceholder: UiText? = null,
    ) : AccountEditField {
        @Immutable
        public data class Entry(
            public val key: String,
            public val value: String,
        )
    }

    @Immutable
    public data class SingleSelect(
        override val id: String,
        override val label: UiText,
        override val description: UiText? = null,
        public val selectedId: String?,
        public val options: ImmutableList<Option>,
        public val allowNone: Boolean = false,
    ) : AccountEditField {
        @Immutable
        public data class Option(
            public val id: String,
            public val label: UiText,
        )
    }
}

@HiddenFromObjC
@Immutable
public data class AccountProfileDraft(
    public val banner: ProfileImageSlot? = null,
    public val avatar: ProfileImageSlot? = null,
    public val displayName: ProfileTextSlot? = null,
    public val bio: ProfileTextSlot? = null,
    public val sections: ImmutableList<AccountEditSection> = persistentListOf(),
    public val dynamicSettingEntries: ImmutableList<AccountSettingEntry> = persistentListOf(),
    public val revision: String? = null,
    @HiddenFromObjC
    public val opaqueState: Any? = null,
)

@HiddenFromObjC
@Immutable
public sealed interface AccountEditFieldValue {
    @Immutable
    public data class Text(
        public val value: String,
    ) : AccountEditFieldValue

    @Immutable
    public data class Toggle(
        public val value: Boolean,
    ) : AccountEditFieldValue

    @Immutable
    public data class KeyValueList(
        public val items: List<AccountEditField.KeyValueList.Entry>,
    ) : AccountEditFieldValue

    @Immutable
    public data class SingleSelect(
        public val selectedId: String?,
    ) : AccountEditFieldValue
}

@HiddenFromObjC
@Immutable
public data class AccountProfileSubmission(
    public val banner: ProfileImageChange = ProfileImageChange.Unchanged,
    public val avatar: ProfileImageChange = ProfileImageChange.Unchanged,
    public val displayName: String? = null,
    public val bio: String? = null,
    public val fieldValues: Map<String, AccountEditFieldValue> = emptyMap(),
)

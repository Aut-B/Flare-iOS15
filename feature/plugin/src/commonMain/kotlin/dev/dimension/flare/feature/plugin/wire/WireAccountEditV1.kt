package dev.dimension.flare.feature.plugin.wire

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.native.HiddenFromObjC

@HiddenFromObjC
@Serializable
public enum class TextLengthModeV1 {
    @SerialName("codePoints")
    CodePoints,

    @SerialName("graphemes")
    Graphemes,

    @SerialName("utf16Chars")
    Utf16Chars,
}

@HiddenFromObjC
@Serializable
public enum class TextInputKindV1 {
    @SerialName("plain")
    Plain,

    @SerialName("url")
    Url,

    @SerialName("date")
    Date,
}

@HiddenFromObjC
@Serializable
public data class ProfileImageSlotV1(
    val currentUrl: String? = null,
    val supportsUpload: Boolean = true,
    val supportsUrlInput: Boolean = false,
    val canRemove: Boolean = false,
    val supportedMimeTypes: Set<String>? = null,
    val maxBytes: Long? = null,
)

@HiddenFromObjC
@Serializable
public data class ProfileTextSlotV1(
    val value: String,
    val maxLength: Int? = null,
    val lengthMode: TextLengthModeV1 = TextLengthModeV1.CodePoints,
    val allowBlank: Boolean = true,
    val placeholder: WireTextV1? = null,
)

@HiddenFromObjC
@Serializable
public data class AccountEditKeyValueEntryV1(
    val key: String,
    val value: String,
)

@HiddenFromObjC
@Serializable
public data class AccountEditSelectOptionV1(
    val id: String,
    val label: WireTextV1,
)

@HiddenFromObjC
@Serializable
public sealed interface AccountEditFieldV1 {
    public val id: String
    public val label: WireTextV1
    public val description: WireTextV1?

    @Serializable
    @SerialName("text")
    public data class Text(
        override val id: String,
        override val label: WireTextV1,
        override val description: WireTextV1? = null,
        val value: String = "",
        val placeholder: WireTextV1? = null,
        val maxLength: Int? = null,
        val lengthMode: TextLengthModeV1 = TextLengthModeV1.CodePoints,
        val singleLine: Boolean = true,
        val inputKind: TextInputKindV1 = TextInputKindV1.Plain,
    ) : AccountEditFieldV1

    @Serializable
    @SerialName("toggle")
    public data class Toggle(
        override val id: String,
        override val label: WireTextV1,
        override val description: WireTextV1? = null,
        val value: Boolean = false,
    ) : AccountEditFieldV1

    @Serializable
    @SerialName("keyValueList")
    public data class KeyValueList(
        override val id: String,
        override val label: WireTextV1,
        override val description: WireTextV1? = null,
        val items: List<AccountEditKeyValueEntryV1> = emptyList(),
        val maxItems: Int,
        val maxKeyLength: Int? = null,
        val maxValueLength: Int? = null,
        val keyPlaceholder: WireTextV1? = null,
        val valuePlaceholder: WireTextV1? = null,
    ) : AccountEditFieldV1

    @Serializable
    @SerialName("singleSelect")
    public data class SingleSelect(
        override val id: String,
        override val label: WireTextV1,
        override val description: WireTextV1? = null,
        val selectedId: String? = null,
        val options: List<AccountEditSelectOptionV1>,
        val allowNone: Boolean = false,
    ) : AccountEditFieldV1
}

@HiddenFromObjC
@Serializable
public data class AccountEditSectionV1(
    val id: String,
    val title: WireTextV1? = null,
    val fields: List<AccountEditFieldV1> = emptyList(),
)

@HiddenFromObjC
@Serializable
public data class AccountEditLinkV1(
    val id: String,
    val title: WireTextV1,
    val subtitle: WireTextV1? = null,
    val icon: HostIconV1 = HostIconV1.Settings,
    val url: String,
)

@HiddenFromObjC
@Serializable
public data class AccountEditDraftV1(
    val banner: ProfileImageSlotV1? = null,
    val avatar: ProfileImageSlotV1? = null,
    val displayName: ProfileTextSlotV1? = null,
    val bio: ProfileTextSlotV1? = null,
    val sections: List<AccountEditSectionV1> = emptyList(),
    val links: List<AccountEditLinkV1> = emptyList(),
    val revision: String? = null,
)

@HiddenFromObjC
@Serializable
public sealed interface ProfileImageUpdateV1 {
    @Serializable
    @SerialName("unchanged")
    public data object Unchanged : ProfileImageUpdateV1

    @Serializable
    @SerialName("upload")
    public data class Upload(
        val asset: ComposeAssetV1,
    ) : ProfileImageUpdateV1

    @Serializable
    @SerialName("setUrl")
    public data class SetUrl(
        val url: String,
    ) : ProfileImageUpdateV1

    @Serializable
    @SerialName("remove")
    public data object Remove : ProfileImageUpdateV1
}

@HiddenFromObjC
@Serializable
public sealed interface AccountEditFieldValueV1 {
    @Serializable
    @SerialName("text")
    public data class Text(
        val value: String,
    ) : AccountEditFieldValueV1

    @Serializable
    @SerialName("toggle")
    public data class Toggle(
        val value: Boolean,
    ) : AccountEditFieldValueV1

    @Serializable
    @SerialName("keyValueList")
    public data class KeyValueList(
        val items: List<AccountEditKeyValueEntryV1>,
    ) : AccountEditFieldValueV1

    @Serializable
    @SerialName("singleSelect")
    public data class SingleSelect(
        val selectedId: String? = null,
    ) : AccountEditFieldValueV1
}

@HiddenFromObjC
@Serializable
public data class AccountEditUpdateRequestV1(
    val revision: String? = null,
    val displayName: String? = null,
    val bio: String? = null,
    val avatar: ProfileImageUpdateV1 = ProfileImageUpdateV1.Unchanged,
    val banner: ProfileImageUpdateV1 = ProfileImageUpdateV1.Unchanged,
    val values: Map<String, AccountEditFieldValueV1> = emptyMap(),
)

@HiddenFromObjC
@Serializable
public data class AccountEditUpdateResultV1(
    val profile: ProfileV1? = null,
)

public fun AccountEditDraftV1.requireValid(allowMediaNetwork: Boolean) {
    banner?.requireValid(allowMediaNetwork = allowMediaNetwork, slotName = "banner")
    avatar?.requireValid(allowMediaNetwork = allowMediaNetwork, slotName = "avatar")
    displayName?.requireValid("displayName")
    bio?.requireValid("bio")
    require(revision == null || (revision.length <= MAX_REVISION_LENGTH && revision.none(Char::isISOControl))) {
        "Invalid account edit revision"
    }
    require(sections.size <= MAX_SECTIONS) { "Too many account edit sections" }
    val sectionIds = mutableSetOf<String>()
    val fieldIds = mutableSetOf<String>()
    var totalFields = 0
    sections.forEach { section ->
        section.id.requireAccountEditId("section")
        require(sectionIds.add(section.id)) { "Duplicate account edit section ID: ${section.id}" }
        section.title?.requireValid()
        totalFields += section.fields.size
        require(totalFields <= MAX_TOTAL_FIELDS) { "Too many account edit fields" }
        section.fields.forEach { field ->
            field.id.requireAccountEditId("field")
            require(fieldIds.add(field.id)) { "Duplicate account edit field ID: ${field.id}" }
            field.requireValid()
        }
    }
    require(links.size <= MAX_LINKS) { "Too many account edit links" }
    val linkIds = mutableSetOf<String>()
    links.forEach { link ->
        link.id.requireAccountEditId("link")
        require(linkIds.add(link.id)) { "Duplicate account edit link ID: ${link.id}" }
        link.title.requireValid()
        link.subtitle?.requireValid()
        link.url.requireHttpsUrl(required = true)
    }
}

public fun AccountEditUpdateResultV1.requireValid(allowMediaNetwork: Boolean) {
    profile?.let { value ->
        value.requireValid()
        if (!allowMediaNetwork) {
            require(value.avatarUrl.isNullOrBlank()) { "Plugin has no media network permission for profile avatarUrl" }
            require(value.bannerUrl.isNullOrBlank()) { "Plugin has no media network permission for profile bannerUrl" }
            value.displayNameRichText?.requireNoHtmlMedia()
            value.description?.requireNoHtmlMedia()
            value.fields.forEach { it.value.requireNoHtmlMedia() }
        }
    }
}

private fun RichTextV1.requireNoHtmlMedia() {
    if (format == RichTextFormatV1.Html) {
        val html = validatedHtml()
        require(html.getElementsByTag("img").isEmpty() && html.getElementsByTag("emoji").isEmpty()) {
            "Plugin has no media network permission for profile HTML media"
        }
    }
}

private fun ProfileImageSlotV1.requireValid(
    allowMediaNetwork: Boolean,
    slotName: String,
) {
    if (!allowMediaNetwork) {
        require(currentUrl == null) { "Plugin has no media network permission for $slotName currentUrl" }
        require(!supportsUrlInput) { "Plugin has no media network permission for $slotName supportsUrlInput" }
    }
    currentUrl?.let { url ->
        url.requireHttpsUrl(required = true)
    }
    supportedMimeTypes?.let { mimes ->
        require(mimes.isNotEmpty() && mimes.size <= MAX_MIME_TYPES && mimes.all(ACCOUNT_EDIT_MIME_TYPE::matches)) {
            "Invalid supportedMimeTypes for $slotName"
        }
    }
    maxBytes?.let { bytes ->
        require(bytes in 1..MAX_IMAGE_BYTES) { "Invalid maxBytes for $slotName" }
    }
}

private fun ProfileTextSlotV1.requireValid(slotName: String) {
    require(value.length <= MAX_TEXT_VALUE_LENGTH) { "$slotName value is too long" }
    require(maxLength == null || maxLength in 1..MAX_TEXT_VALUE_LENGTH) { "Invalid $slotName maxLength" }
    placeholder?.requireValid()
}

private fun AccountEditFieldV1.requireValid() {
    label.requireValid()
    description?.requireValid()
    when (this) {
        is AccountEditFieldV1.Text -> {
            require(value.length <= MAX_TEXT_VALUE_LENGTH) { "Account edit text field value is too long" }
            require(maxLength == null || maxLength in 1..MAX_TEXT_VALUE_LENGTH) { "Invalid text field maxLength" }
            placeholder?.requireValid()
        }

        is AccountEditFieldV1.Toggle -> Unit

        is AccountEditFieldV1.KeyValueList -> {
            require(maxItems in 1..MAX_KEY_VALUE_ITEMS) { "Account edit keyValueList maxItems must be in 1..$MAX_KEY_VALUE_ITEMS" }
            require(items.size <= maxItems) { "Account edit keyValueList exceeds maxItems" }
            require(maxKeyLength == null || maxKeyLength in 1..MAX_KEY_LENGTH) { "Invalid keyValueList maxKeyLength" }
            require(maxValueLength == null || maxValueLength in 1..MAX_TEXT_VALUE_LENGTH) { "Invalid keyValueList maxValueLength" }
            keyPlaceholder?.requireValid()
            valuePlaceholder?.requireValid()
            items.forEach { entry ->
                require(entry.key.length <= MAX_KEY_LENGTH && entry.value.length <= MAX_TEXT_VALUE_LENGTH) {
                    "Invalid keyValueList entry length"
                }
            }
        }

        is AccountEditFieldV1.SingleSelect -> {
            require(options.size in 1..MAX_SELECT_OPTIONS) { "Account edit singleSelect options size must be in 1..$MAX_SELECT_OPTIONS" }
            val optionIds = mutableSetOf<String>()
            options.forEach { option ->
                option.id.requireAccountEditId("option")
                require(optionIds.add(option.id)) { "Duplicate account edit option ID: ${option.id}" }
                option.label.requireValid()
            }
            require(selectedId == null || selectedId in optionIds) {
                "Unknown selectedId for singleSelect field: $id"
            }
        }
    }
}

private fun String.requireAccountEditId(kind: String) {
    require(ACCOUNT_EDIT_ID.matches(this)) { "Invalid account edit $kind ID: $this" }
}

private const val MAX_SECTIONS = 16
private const val MAX_TOTAL_FIELDS = 64
private const val MAX_KEY_VALUE_ITEMS = 20
private const val MAX_SELECT_OPTIONS = 50
private const val MAX_LINKS = 16
private const val MAX_MIME_TYPES = 128
private const val MAX_IMAGE_BYTES = 1_073_741_824L
private const val MAX_TEXT_VALUE_LENGTH = 100_000
private const val MAX_KEY_LENGTH = 10_000
private const val MAX_REVISION_LENGTH = 512
private val ACCOUNT_EDIT_ID = Regex("[A-Za-z][A-Za-z0-9_.-]{0,63}")
private val ACCOUNT_EDIT_MIME_TYPE = Regex("[A-Za-z0-9!#$&^_.+-]+/(?:[A-Za-z0-9!#$&^_.+-]+|\\*)")

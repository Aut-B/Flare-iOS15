package dev.dimension.flare.data.datasource.misskey

import dev.dimension.flare.common.UploadMedia
import dev.dimension.flare.data.datasource.microblog.ComposeConfig
import dev.dimension.flare.data.datasource.microblog.account.AccountEditField
import dev.dimension.flare.data.datasource.microblog.account.AccountEditFieldValue
import dev.dimension.flare.data.datasource.microblog.account.AccountEditSection
import dev.dimension.flare.data.datasource.microblog.account.AccountProfileDraft
import dev.dimension.flare.data.datasource.microblog.account.AccountProfileEditor
import dev.dimension.flare.data.datasource.microblog.account.AccountProfileSubmission
import dev.dimension.flare.data.datasource.microblog.account.AccountSettingsAvailability
import dev.dimension.flare.data.datasource.microblog.account.AccountSettingsCapability
import dev.dimension.flare.data.datasource.microblog.account.ProfileImageChange
import dev.dimension.flare.data.datasource.microblog.account.ProfileImageSlot
import dev.dimension.flare.data.datasource.microblog.account.ProfileTextSlot
import dev.dimension.flare.data.datasource.microblog.account.TextLengthMode
import dev.dimension.flare.data.model.ProxyRef
import dev.dimension.flare.data.network.misskey.api.AccountApi
import dev.dimension.flare.data.network.misskey.api.model.DriveFile
import dev.dimension.flare.data.network.misskey.api.model.MisskeyMeProfile
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.shared.image.ImageCompressor
import dev.dimension.flare.ui.model.UiStrings
import dev.dimension.flare.ui.model.UiText
import dev.dimension.flare.ui.model.asText
import dev.dimension.flare.ui.model.toUiImage
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject

internal val MISSKEY_AVATAR_COMPRESSION =
    ComposeConfig.Media.Compression(
        maxSizeBytes = 4L * 1024 * 1024,
        maxWidth = 1024,
        maxHeight = 1024,
    )

internal val MISSKEY_BANNER_COMPRESSION =
    ComposeConfig.Media.Compression(
        maxSizeBytes = 4L * 1024 * 1024,
        maxWidth = 2048,
        maxHeight = 1024,
    )

private const val MAX_DISPLAY_NAME_LENGTH = 50
private const val MAX_BIO_LENGTH = 500
private const val MAX_LOCATION_LENGTH = 50
private const val MAX_FIELDS_COUNT = 4

private const val SECTION_PROFILE_INFO = "profile_info"
private const val SECTION_ACCOUNT_OPTIONS = "account_options"

private const val FIELD_LOCATION = "location"
private const val FIELD_BIRTHDAY = "birthday"
private const val FIELD_CUSTOM_FIELDS = "fields"

private const val FIELD_IS_LOCKED = "is_locked"
private const val FIELD_IS_BOT = "is_bot"
private const val FIELD_IS_CAT = "is_cat"
private const val FIELD_IS_EXPLORABLE = "is_explorable"
private const val FIELD_HIDE_ONLINE_STATUS = "hide_online_status"
private const val FIELD_ALWAYS_MARK_NSFW = "always_mark_nsfw"

private val TOGGLE_KEYS: List<Triple<String, String, (MisskeyMeProfile) -> Boolean?>> =
    listOf(
        Triple(FIELD_IS_LOCKED, "isLocked", MisskeyMeProfile::isLocked),
        Triple(FIELD_IS_BOT, "isBot", MisskeyMeProfile::isBot),
        Triple(FIELD_IS_CAT, "isCat", MisskeyMeProfile::isCat),
        Triple(FIELD_IS_EXPLORABLE, "isExplorable", MisskeyMeProfile::isExplorable),
        Triple(FIELD_HIDE_ONLINE_STATUS, "hideOnlineStatus", MisskeyMeProfile::hideOnlineStatus),
        Triple(FIELD_ALWAYS_MARK_NSFW, "alwaysMarkNsfw", MisskeyMeProfile::alwaysMarkNsfw),
    )

internal class MisskeyAccountSettingsCapability(
    private val profileEditorFactory: () -> AccountProfileEditor,
) : AccountSettingsCapability {
    override val availability: Flow<AccountSettingsAvailability> =
        flowOf(
            AccountSettingsAvailability(
                canEditProfile = true,
                hasAccountSettings = false,
            ),
        )

    override val profileEditor: AccountProfileEditor by lazy {
        profileEditorFactory()
    }
}

internal class MisskeyAccountProfileEditor(
    private val accountKey: MicroBlogKey,
    private val accountApi: AccountApi,
    private val uploadDriveFile: suspend (UploadMedia) -> DriveFile?,
    private val imageCompressor: ImageCompressor,
    private val onProfileUpdated: suspend () -> Unit,
) : AccountProfileEditor {
    override suspend fun loadDraft(): AccountProfileDraft {
        val profile = accountApi.iMe(JsonObject(emptyMap()))
        val proxyRef = ProxyRef.forAccount(accountKey)
        return AccountProfileDraft(
            banner =
                ProfileImageSlot(
                    currentImage = profile.bannerUrl.toUiImage(proxy = proxyRef),
                    supportsUpload = true,
                    supportsUrlInput = false,
                    canRemove = true,
                    maxSizeBytes = MISSKEY_BANNER_COMPRESSION.maxSizeBytes,
                    compression = MISSKEY_BANNER_COMPRESSION,
                ),
            avatar =
                ProfileImageSlot(
                    currentImage = profile.avatarUrl.toUiImage(proxy = proxyRef),
                    supportsUpload = true,
                    supportsUrlInput = false,
                    canRemove = true,
                    maxSizeBytes = MISSKEY_AVATAR_COMPRESSION.maxSizeBytes,
                    compression = MISSKEY_AVATAR_COMPRESSION,
                ),
            displayName =
                ProfileTextSlot(
                    value = profile.name.orEmpty(),
                    maxLength = MAX_DISPLAY_NAME_LENGTH,
                    lengthMode = TextLengthMode.CodePoints,
                    allowBlank = true,
                ),
            bio =
                ProfileTextSlot(
                    value = profile.description.orEmpty(),
                    maxLength = MAX_BIO_LENGTH,
                    lengthMode = TextLengthMode.CodePoints,
                    allowBlank = true,
                ),
            sections =
                persistentListOf(
                    AccountEditSection(
                        id = SECTION_PROFILE_INFO,
                        title = UiStrings.AccountEditSectionProfileInfo.asText(),
                        fields =
                            persistentListOf(
                                AccountEditField.Text(
                                    id = FIELD_LOCATION,
                                    label = UiStrings.AccountEditFieldLocation.asText(),
                                    value = profile.location.orEmpty(),
                                    maxLength = MAX_LOCATION_LENGTH,
                                    lengthMode = TextLengthMode.CodePoints,
                                    singleLine = true,
                                    inputKind = AccountEditField.Text.InputKind.Plain,
                                ),
                                AccountEditField.Text(
                                    id = FIELD_BIRTHDAY,
                                    label = UiStrings.AccountEditFieldBirthday.asText(),
                                    value = profile.birthday.orEmpty(),
                                    placeholder = UiText.Raw("YYYY-MM-DD"),
                                    singleLine = true,
                                    inputKind = AccountEditField.Text.InputKind.Date,
                                ),
                                AccountEditField.KeyValueList(
                                    id = FIELD_CUSTOM_FIELDS,
                                    label = UiStrings.AccountEditFieldCustomFields.asText(),
                                    items =
                                        profile.fields
                                            .orEmpty()
                                            .map { field ->
                                                AccountEditField.KeyValueList.Entry(
                                                    key = field.name,
                                                    value = field.value,
                                                )
                                            }.toImmutableList(),
                                    maxItems = MAX_FIELDS_COUNT,
                                    keyPlaceholder = UiStrings.AccountEditFieldKeyPlaceholder.asText(),
                                    valuePlaceholder = UiStrings.AccountEditFieldValuePlaceholder.asText(),
                                ),
                            ),
                    ),
                    AccountEditSection(
                        id = SECTION_ACCOUNT_OPTIONS,
                        title = UiStrings.AccountEditSectionAccountOptions.asText(),
                        fields =
                            persistentListOf(
                                AccountEditField.Toggle(
                                    id = FIELD_IS_LOCKED,
                                    label = UiStrings.AccountEditFieldLocked.asText(),
                                    value = profile.isLocked ?: false,
                                ),
                                AccountEditField.Toggle(
                                    id = FIELD_IS_BOT,
                                    label = UiStrings.AccountEditFieldBot.asText(),
                                    value = profile.isBot ?: false,
                                ),
                                AccountEditField.Toggle(
                                    id = FIELD_IS_CAT,
                                    label = UiStrings.AccountEditFieldCat.asText(),
                                    value = profile.isCat ?: false,
                                ),
                                AccountEditField.Toggle(
                                    id = FIELD_IS_EXPLORABLE,
                                    label = UiStrings.AccountEditFieldExplorable.asText(),
                                    value = profile.isExplorable ?: false,
                                ),
                                AccountEditField.Toggle(
                                    id = FIELD_HIDE_ONLINE_STATUS,
                                    label = UiStrings.AccountEditFieldHideOnlineStatus.asText(),
                                    value = profile.hideOnlineStatus ?: false,
                                ),
                                AccountEditField.Toggle(
                                    id = FIELD_ALWAYS_MARK_NSFW,
                                    label = UiStrings.AccountEditFieldAlwaysMarkNsfw.asText(),
                                    value = profile.alwaysMarkNsfw ?: false,
                                ),
                            ),
                    ),
                ),
            opaqueState = profile,
        )
    }

    override suspend fun saveProfile(
        draft: AccountProfileDraft,
        submission: AccountProfileSubmission,
    ) {
        val initial = draft.opaqueState as? MisskeyMeProfile
        // Prepare (validate & compress) all uploads before performing any network mutation.
        val preparedAvatar =
            (submission.avatar as? ProfileImageChange.Upload)?.let { change ->
                change.file.uploadMedia().prepareProfileImage(imageCompressor, MISSKEY_AVATAR_COMPRESSION)
            }
        val preparedBanner =
            (submission.banner as? ProfileImageChange.Upload)?.let { change ->
                change.file.uploadMedia().prepareProfileImage(imageCompressor, MISSKEY_BANNER_COMPRESSION)
            }

        val patch =
            buildPatchObject(
                draft = draft,
                initial = initial,
                submission = submission,
                uploadedAvatarId = preparedAvatar?.let { uploadAndRequireId(it) },
                uploadedBannerId = preparedBanner?.let { uploadAndRequireId(it) },
            )
        if (patch.isEmpty()) {
            return
        }

        accountApi.iUpdateRaw(patch)
        onProfileUpdated()
    }

    private suspend fun uploadAndRequireId(media: UploadMedia): String =
        checkNotNull(uploadDriveFile(media)?.id) {
            "Misskey media upload did not return an ID"
        }

    private fun buildPatchObject(
        draft: AccountProfileDraft,
        initial: MisskeyMeProfile?,
        submission: AccountProfileSubmission,
        uploadedAvatarId: String?,
        uploadedBannerId: String?,
    ): JsonObject =
        buildJsonObject {
            putNullableStringIfChanged(
                key = "name",
                baseline = draft.displayName?.value ?: initial?.name.orEmpty(),
                submitted = submission.displayName,
            )
            putNullableStringIfChanged(
                key = "description",
                baseline = draft.bio?.value ?: initial?.description.orEmpty(),
                submitted = submission.bio,
            )
            putNullableStringIfChanged(
                key = "location",
                baseline = draft.textFieldValue(FIELD_LOCATION) ?: initial?.location.orEmpty(),
                submitted = submission.fieldValues.textValue(FIELD_LOCATION),
            )
            putNullableStringIfChanged(
                key = "birthday",
                baseline = (draft.textFieldValue(FIELD_BIRTHDAY) ?: initial?.birthday.orEmpty()).trim(),
                submitted = submission.fieldValues.textValue(FIELD_BIRTHDAY)?.trim(),
            )

            val submittedFields =
                (submission.fieldValues[FIELD_CUSTOM_FIELDS] as? AccountEditFieldValue.KeyValueList)?.items
            if (submittedFields != null) {
                val baselineFields =
                    (
                        draft.keyValueListItems(FIELD_CUSTOM_FIELDS)
                            ?: initial?.fields.orEmpty().map {
                                AccountEditField.KeyValueList.Entry(key = it.name, value = it.value)
                            }
                    ).filterNonBlankEntries()
                val normalizedSubmitted = submittedFields.filterNonBlankEntries()
                if (normalizedSubmitted != baselineFields) {
                    put(
                        "fields",
                        buildJsonArray {
                            normalizedSubmitted.forEach { entry ->
                                add(
                                    buildJsonObject {
                                        put("name", JsonPrimitive(entry.key))
                                        put("value", JsonPrimitive(entry.value))
                                    },
                                )
                            }
                        },
                    )
                }
            }

            for ((fieldId, jsonKey, initialSelector) in TOGGLE_KEYS) {
                val submittedToggle = submission.fieldValues.toggleValue(fieldId) ?: continue
                val baselineToggle = draft.toggleFieldValue(fieldId) ?: initial?.let(initialSelector) ?: false
                if (submittedToggle != baselineToggle) {
                    put(jsonKey, JsonPrimitive(submittedToggle))
                }
            }

            when (submission.avatar) {
                is ProfileImageChange.Upload -> put("avatarId", JsonPrimitive(requireNotNull(uploadedAvatarId)))
                ProfileImageChange.Remove -> put("avatarId", JsonNull)
                ProfileImageChange.Unchanged, is ProfileImageChange.SetUrl -> Unit
            }
            when (submission.banner) {
                is ProfileImageChange.Upload -> put("bannerId", JsonPrimitive(requireNotNull(uploadedBannerId)))
                ProfileImageChange.Remove -> put("bannerId", JsonNull)
                ProfileImageChange.Unchanged, is ProfileImageChange.SetUrl -> Unit
            }
        }

    private fun kotlinx.serialization.json.JsonObjectBuilder.putNullableStringIfChanged(
        key: String,
        baseline: String,
        submitted: String?,
    ) {
        if (submitted == null || submitted == baseline || (baseline.isEmpty() && submitted.isBlank())) return
        if (submitted.isBlank()) {
            put(key, JsonNull)
        } else {
            put(key, JsonPrimitive(submitted))
        }
    }

    private fun List<AccountEditField.KeyValueList.Entry>.filterNonBlankEntries(): List<AccountEditField.KeyValueList.Entry> =
        filter { it.key.isNotBlank() || it.value.isNotBlank() }

    private fun AccountProfileDraft.textFieldValue(id: String): String? =
        sections
            .asSequence()
            .flatMap { it.fields }
            .filterIsInstance<AccountEditField.Text>()
            .firstOrNull { it.id == id }
            ?.value

    private fun AccountProfileDraft.toggleFieldValue(id: String): Boolean? =
        sections
            .asSequence()
            .flatMap { it.fields }
            .filterIsInstance<AccountEditField.Toggle>()
            .firstOrNull { it.id == id }
            ?.value

    private fun AccountProfileDraft.keyValueListItems(id: String): List<AccountEditField.KeyValueList.Entry>? =
        sections
            .asSequence()
            .flatMap { it.fields }
            .filterIsInstance<AccountEditField.KeyValueList>()
            .firstOrNull { it.id == id }
            ?.items

    private fun Map<String, AccountEditFieldValue>.textValue(id: String): String? =
        (this[id] as? AccountEditFieldValue.Text)?.value

    private fun Map<String, AccountEditFieldValue>.toggleValue(id: String): Boolean? =
        (this[id] as? AccountEditFieldValue.Toggle)?.value
}

internal suspend fun UploadMedia.prepareProfileImage(
    imageCompressor: ImageCompressor,
    compression: ComposeConfig.Media.Compression,
): UploadMedia {
    require(!isVideo) { "Misskey profile images do not support $mimeType: $name" }
    require(size > 0 && mimeType.startsWith("image/")) { "Misskey profile images require a non-empty image file: $name" }
    return compressImage(imageCompressor, compression).also {
        it.validate("Misskey", maxBytes = compression.maxSizeBytes)
    }
}

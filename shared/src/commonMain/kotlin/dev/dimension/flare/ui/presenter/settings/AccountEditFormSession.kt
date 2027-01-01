package dev.dimension.flare.ui.presenter.settings

import dev.dimension.flare.common.FileItem
import dev.dimension.flare.data.datasource.microblog.account.AccountEditField
import dev.dimension.flare.data.datasource.microblog.account.AccountEditFieldValue
import dev.dimension.flare.data.datasource.microblog.account.AccountEditValidation
import dev.dimension.flare.data.datasource.microblog.account.AccountEditValidationError
import dev.dimension.flare.data.datasource.microblog.account.AccountProfileDraft
import dev.dimension.flare.data.datasource.microblog.account.AccountProfileSubmission
import dev.dimension.flare.data.datasource.microblog.account.AccountSettingEntry
import dev.dimension.flare.data.datasource.microblog.account.ProfileImageChange
import dev.dimension.flare.data.datasource.microblog.account.ProfileImageSlot
import dev.dimension.flare.data.datasource.microblog.account.ProfileTextSlot
import dev.dimension.flare.data.datasource.microblog.account.countTextLength
import dev.dimension.flare.data.model.ProxyRef
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.toUiImage
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList

internal data class AccountEditFormSession(
    val initialDraft: AccountProfileDraft,
    val banner: ProfileImageChange = ProfileImageChange.Unchanged,
    val avatar: ProfileImageChange = ProfileImageChange.Unchanged,
    val displayName: String? = initialDraft.displayName?.value,
    val bio: String? = initialDraft.bio?.value,
    val fieldValues: Map<String, AccountEditFieldValue> = initialDraft.initialFieldValues(),
    val keyValueRows: Map<String, List<EditableKeyValueRow>> = initialDraft.initialKeyValueRows(),
    val nextKeyValueRowId: Long = keyValueRows.nextRowId(),
) {
    private val baselineFieldValues: Map<String, AccountEditFieldValue> = initialDraft.initialFieldValues()

    val hasUnsavedChanges: Boolean
        get() =
            banner != ProfileImageChange.Unchanged ||
                avatar != ProfileImageChange.Unchanged ||
                displayName != initialDraft.displayName?.value ||
                bio != initialDraft.bio?.value ||
                fieldValues != baselineFieldValues

    fun updateDisplayName(value: String): AccountEditFormSession =
        if (initialDraft.displayName == null || value == displayName) this else copy(displayName = value)

    fun updateBio(value: String): AccountEditFormSession =
        if (initialDraft.bio == null || value == bio) this else copy(bio = value)

    fun setAvatarFile(file: FileItem): AccountEditFormSession {
        val slot = initialDraft.avatar ?: return this
        if (!slot.supportsUpload) return this
        return copy(avatar = ProfileImageChange.Upload(file))
    }

    fun setAvatarUrl(url: String): AccountEditFormSession {
        val slot = initialDraft.avatar ?: return this
        if (!slot.supportsUrlInput) return this
        val next = ProfileImageChange.SetUrl(url)
        return if (next == avatar) this else copy(avatar = next)
    }

    fun removeAvatar(): AccountEditFormSession {
        val slot = initialDraft.avatar ?: return this
        if (!slot.canRemove || avatar == ProfileImageChange.Remove) return this
        return copy(avatar = ProfileImageChange.Remove)
    }

    fun resetAvatar(): AccountEditFormSession =
        if (initialDraft.avatar == null || avatar == ProfileImageChange.Unchanged) {
            this
        } else {
            copy(avatar = ProfileImageChange.Unchanged)
        }

    fun setBannerFile(file: FileItem): AccountEditFormSession {
        val slot = initialDraft.banner ?: return this
        if (!slot.supportsUpload) return this
        return copy(banner = ProfileImageChange.Upload(file))
    }

    fun setBannerUrl(url: String): AccountEditFormSession {
        val slot = initialDraft.banner ?: return this
        if (!slot.supportsUrlInput) return this
        val next = ProfileImageChange.SetUrl(url)
        return if (next == banner) this else copy(banner = next)
    }

    fun removeBanner(): AccountEditFormSession {
        val slot = initialDraft.banner ?: return this
        if (!slot.canRemove || banner == ProfileImageChange.Remove) return this
        return copy(banner = ProfileImageChange.Remove)
    }

    fun resetBanner(): AccountEditFormSession =
        if (initialDraft.banner == null || banner == ProfileImageChange.Unchanged) {
            this
        } else {
            copy(banner = ProfileImageChange.Unchanged)
        }

    fun updateTextField(
        fieldId: String,
        value: String,
    ): AccountEditFormSession {
        if (findField(fieldId) !is AccountEditField.Text) return this
        val next = AccountEditFieldValue.Text(value)
        if (fieldValues[fieldId] == next) return this
        return copy(fieldValues = fieldValues + (fieldId to next))
    }

    fun updateToggleField(
        fieldId: String,
        value: Boolean,
    ): AccountEditFormSession {
        if (findField(fieldId) !is AccountEditField.Toggle) return this
        val next = AccountEditFieldValue.Toggle(value)
        if (fieldValues[fieldId] == next) return this
        return copy(fieldValues = fieldValues + (fieldId to next))
    }

    fun updateKeyValueKey(
        fieldId: String,
        rowId: Long,
        key: String,
    ): AccountEditFormSession {
        if (findField(fieldId) !is AccountEditField.KeyValueList) return this
        val currentRows = keyValueRows[fieldId] ?: return this
        val index = currentRows.indexOfFirst { it.id == rowId }
        if (index < 0 || currentRows[index].key == key) return this
        val updatedRows = currentRows.toMutableList()
        updatedRows[index] = updatedRows[index].copy(key = key)
        val nextValue = updatedRows.toFieldValue()
        return copy(
            fieldValues = fieldValues + (fieldId to nextValue),
            keyValueRows = keyValueRows + (fieldId to updatedRows),
        )
    }

    fun updateKeyValueValue(
        fieldId: String,
        rowId: Long,
        value: String,
    ): AccountEditFormSession {
        if (findField(fieldId) !is AccountEditField.KeyValueList) return this
        val currentRows = keyValueRows[fieldId] ?: return this
        val index = currentRows.indexOfFirst { it.id == rowId }
        if (index < 0 || currentRows[index].value == value) return this
        val updatedRows = currentRows.toMutableList()
        updatedRows[index] = updatedRows[index].copy(value = value)
        val nextValue = updatedRows.toFieldValue()
        return copy(
            fieldValues = fieldValues + (fieldId to nextValue),
            keyValueRows = keyValueRows + (fieldId to updatedRows),
        )
    }

    fun addKeyValueItem(fieldId: String): AccountEditFormSession {
        val field = findField(fieldId) as? AccountEditField.KeyValueList ?: return this
        val currentRows = keyValueRows[fieldId].orEmpty()
        if (currentRows.size >= field.maxItems) return this
        val rowId = nextKeyValueRowId
        val updatedRows = currentRows + EditableKeyValueRow(id = rowId, key = "", value = "")
        return copy(
            fieldValues = fieldValues + (fieldId to updatedRows.toFieldValue()),
            keyValueRows = keyValueRows + (fieldId to updatedRows),
            nextKeyValueRowId = rowId + 1L,
        )
    }

    fun removeKeyValueItem(
        fieldId: String,
        rowId: Long,
    ): AccountEditFormSession {
        if (findField(fieldId) !is AccountEditField.KeyValueList) return this
        val currentRows = keyValueRows[fieldId] ?: return this
        val updatedRows = currentRows.filterNot { it.id == rowId }
        if (updatedRows.size == currentRows.size) return this
        return copy(
            fieldValues = fieldValues + (fieldId to updatedRows.toFieldValue()),
            keyValueRows = keyValueRows + (fieldId to updatedRows),
        )
    }

    fun updateSingleSelectField(
        fieldId: String,
        selectedId: String?,
    ): AccountEditFormSession {
        val field = findField(fieldId) as? AccountEditField.SingleSelect ?: return this
        if (selectedId != null && field.options.none { it.id == selectedId }) return this
        val next = AccountEditFieldValue.SingleSelect(selectedId)
        if (fieldValues[fieldId] == next) return this
        return copy(fieldValues = fieldValues + (fieldId to next))
    }

    fun toFormState(accountKey: MicroBlogKey): AccountEditFormState =
        AccountEditFormState(
            banner = initialDraft.banner?.toEditableImageState(banner, accountKey),
            avatar = initialDraft.avatar?.toEditableImageState(avatar, accountKey),
            displayName = initialDraft.displayName?.toEditableTextState(displayName),
            bio = initialDraft.bio?.toEditableTextState(bio),
            sections =
                initialDraft.sections
                    .map { section ->
                        EditableSectionState(
                            id = section.id,
                            title = section.title,
                            fields = section.fields.map { it.toEditableFieldState(fieldValues, keyValueRows) }.toImmutableList(),
                        )
                    }.toImmutableList(),
        )

    fun toSubmission(): AccountProfileSubmission =
        AccountProfileSubmission(
            banner = banner.normalizedForSubmission(),
            avatar = avatar.normalizedForSubmission(),
            displayName = initialDraft.displayName?.let { displayName ?: it.value },
            bio = initialDraft.bio?.let { bio ?: it.value },
            fieldValues = fieldValues,
        )

    fun afterSave(submission: AccountProfileSubmission): AccountEditFormSession {
        val updatedSections =
            initialDraft.sections
                .map { section ->
                    section.copy(
                        fields =
                            section.fields
                                .map { field ->
                                    when (field) {
                                        is AccountEditField.Text -> {
                                            val submitted = submission.fieldValues[field.id] as? AccountEditFieldValue.Text
                                            if (submitted != null) field.copy(value = submitted.value) else field
                                        }

                                        is AccountEditField.Toggle -> {
                                            val submitted = submission.fieldValues[field.id] as? AccountEditFieldValue.Toggle
                                            if (submitted != null) field.copy(value = submitted.value) else field
                                        }

                                        is AccountEditField.KeyValueList -> {
                                            val submitted = submission.fieldValues[field.id] as? AccountEditFieldValue.KeyValueList
                                            if (submitted != null) field.copy(items = submitted.items.toImmutableList()) else field
                                        }

                                        is AccountEditField.SingleSelect -> {
                                            val submitted = submission.fieldValues[field.id] as? AccountEditFieldValue.SingleSelect
                                            if (submitted != null) field.copy(selectedId = submitted.selectedId) else field
                                        }
                                    }
                                }.toImmutableList(),
                    )
                }.toImmutableList()
        val updatedDraft =
            initialDraft.copy(
                banner = initialDraft.banner?.afterSave(submission.banner),
                avatar = initialDraft.avatar?.afterSave(submission.avatar),
                displayName = initialDraft.displayName?.let { slot -> slot.copy(value = submission.displayName ?: slot.value) },
                bio = initialDraft.bio?.let { slot -> slot.copy(value = submission.bio ?: slot.value) },
                sections = updatedSections,
            )
        return AccountEditFormSession(
            initialDraft = updatedDraft,
            keyValueRows = keyValueRows,
            nextKeyValueRowId = nextKeyValueRowId,
        )
    }

    private fun findField(fieldId: String): AccountEditField? {
        for (section in initialDraft.sections) {
            for (field in section.fields) {
                if (field.id == fieldId) return field
            }
        }
        return null
    }
}

internal fun AccountEditFormState.hasValidationErrors(): Boolean =
    banner?.error != null ||
        avatar?.error != null ||
        displayName?.error != null ||
        bio?.error != null ||
        sections.any { section -> section.fields.any { it.error != null } }

internal fun mergeSettingEntries(
    staticEntries: ImmutableList<AccountSettingEntry>,
    dynamicEntries: ImmutableList<AccountSettingEntry>,
): ImmutableList<AccountSettingEntry> {
    if (dynamicEntries.isEmpty()) return staticEntries
    val seen = HashSet<String>(staticEntries.size + dynamicEntries.size)
    val merged = ArrayList<AccountSettingEntry>(staticEntries.size + dynamicEntries.size)
    for (entry in staticEntries) {
        if (seen.add(entry.id)) {
            merged.add(entry)
        }
    }
    for (entry in dynamicEntries) {
        if (seen.add(entry.id)) {
            merged.add(entry)
        }
    }
    return merged.toImmutableList()
}

private fun AccountProfileDraft.initialFieldValues(): Map<String, AccountEditFieldValue> =
    buildMap {
        for (section in sections) {
            for (field in section.fields) {
                put(
                    field.id,
                    when (field) {
                        is AccountEditField.Text -> AccountEditFieldValue.Text(field.value)
                        is AccountEditField.Toggle -> AccountEditFieldValue.Toggle(field.value)
                        is AccountEditField.KeyValueList -> AccountEditFieldValue.KeyValueList(field.items.toList())
                        is AccountEditField.SingleSelect -> AccountEditFieldValue.SingleSelect(field.selectedId)
                    },
                )
            }
        }
    }

private fun AccountProfileDraft.initialKeyValueRows(): Map<String, List<EditableKeyValueRow>> {
    var nextId = 1L
    return buildMap {
        for (section in sections) {
            for (field in section.fields) {
                if (field is AccountEditField.KeyValueList) {
                    put(
                        field.id,
                        field.items.map { entry ->
                            EditableKeyValueRow(
                                id = nextId++,
                                key = entry.key,
                                value = entry.value,
                            )
                        },
                    )
                }
            }
        }
    }
}

private fun Map<String, List<EditableKeyValueRow>>.nextRowId(): Long =
    (values.asSequence().flatten().maxOfOrNull { it.id } ?: 0L) + 1L

private fun List<EditableKeyValueRow>.toFieldValue(): AccountEditFieldValue.KeyValueList =
    AccountEditFieldValue.KeyValueList(
        map { AccountEditField.KeyValueList.Entry(key = it.key, value = it.value) },
    )

private fun ProfileImageSlot.toEditableImageState(
    change: ProfileImageChange,
    accountKey: MicroBlogKey,
): EditableImageState =
    EditableImageState(
        currentImage = currentImage,
        currentUrl = currentUrl,
        proxy = currentImage?.proxy ?: ProxyRef.forAccount(accountKey),
        supportsUpload = supportsUpload,
        supportsUrlInput = supportsUrlInput,
        canRemove = canRemove,
        supportedMimeTypes = supportedMimeTypes?.toImmutableList(),
        maxSizeBytes = maxSizeBytes,
        change = change,
        error = validateImageChange(change, requireHttpsUrl = requireHttpsUrl),
    )

private fun ProfileTextSlot.toEditableTextState(currentValue: String?): EditableTextState {
    val resolvedValue = currentValue ?: value
    return EditableTextState(
        value = resolvedValue,
        currentLength = resolvedValue.countTextLength(lengthMode),
        maxLength = maxLength,
        lengthMode = lengthMode,
        allowBlank = allowBlank,
        placeholder = placeholder,
        error = AccountEditValidation.validateTextSlot(this, resolvedValue),
    )
}

private fun AccountEditField.toEditableFieldState(
    fieldValues: Map<String, AccountEditFieldValue>,
    keyValueRows: Map<String, List<EditableKeyValueRow>>,
): EditableFieldState =
    when (this) {
        is AccountEditField.Text -> {
            val fieldValue = (fieldValues[id] as? AccountEditFieldValue.Text) ?: AccountEditFieldValue.Text(value)
            EditableFieldState.Text(
                id = id,
                label = label,
                description = description,
                value = fieldValue.value,
                placeholder = placeholder,
                currentLength = fieldValue.value.countTextLength(lengthMode),
                maxLength = maxLength,
                lengthMode = lengthMode,
                singleLine = singleLine,
                inputKind = inputKind,
                error = AccountEditValidation.validateField(this, fieldValue),
            )
        }

        is AccountEditField.Toggle -> {
            val fieldValue = (fieldValues[id] as? AccountEditFieldValue.Toggle) ?: AccountEditFieldValue.Toggle(value)
            EditableFieldState.Toggle(
                id = id,
                label = label,
                description = description,
                value = fieldValue.value,
                error = AccountEditValidation.validateField(this, fieldValue),
            )
        }

        is AccountEditField.KeyValueList -> {
            val fieldValue =
                (fieldValues[id] as? AccountEditFieldValue.KeyValueList) ?: AccountEditFieldValue.KeyValueList(items)
            val rows =
                keyValueRows[id]
                    ?: fieldValue.items.mapIndexed { index, entry ->
                        EditableKeyValueRow(id = -(index + 1L), key = entry.key, value = entry.value)
                    }
            EditableFieldState.KeyValueList(
                id = id,
                label = label,
                description = description,
                items = rows.toImmutableList(),
                maxItems = maxItems,
                maxKeyLength = maxKeyLength,
                maxValueLength = maxValueLength,
                keyPlaceholder = keyPlaceholder,
                valuePlaceholder = valuePlaceholder,
                error = AccountEditValidation.validateField(this, fieldValue),
            )
        }

        is AccountEditField.SingleSelect -> {
            val fieldValue =
                (fieldValues[id] as? AccountEditFieldValue.SingleSelect) ?: AccountEditFieldValue.SingleSelect(selectedId)
            EditableFieldState.SingleSelect(
                id = id,
                label = label,
                description = description,
                selectedId = fieldValue.selectedId,
                options = options,
                allowNone = allowNone,
                error = AccountEditValidation.validateField(this, fieldValue),
            )
        }
    }

private fun validateImageChange(
    change: ProfileImageChange,
    requireHttpsUrl: Boolean,
): AccountEditValidationError? =
    when (change) {
        is ProfileImageChange.SetUrl ->
            if (!AccountEditValidation.validateImageUrl(change.url, requireHttps = requireHttpsUrl)) {
                AccountEditValidationError.InvalidUrl
            } else {
                null
            }

        ProfileImageChange.Unchanged,
        is ProfileImageChange.Upload,
        ProfileImageChange.Remove,
        -> null
    }

private fun ProfileImageChange.normalizedForSubmission(): ProfileImageChange =
    when (this) {
        is ProfileImageChange.SetUrl -> ProfileImageChange.SetUrl(url.trim())
        ProfileImageChange.Unchanged,
        is ProfileImageChange.Upload,
        ProfileImageChange.Remove,
        -> this
    }

private fun ProfileImageSlot.afterSave(change: ProfileImageChange): ProfileImageSlot =
    when (change) {
        ProfileImageChange.Unchanged,
        is ProfileImageChange.Upload,
        -> this

        is ProfileImageChange.SetUrl ->
            copy(
                currentImage = currentImage?.let { change.url.toUiImage(proxy = it.proxy) },
                currentUrl = change.url,
            )

        ProfileImageChange.Remove -> copy(currentImage = null, currentUrl = null)
    }

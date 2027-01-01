package dev.dimension.flare.feature.plugin.adapter

import dev.dimension.flare.data.datasource.microblog.account.AccountEditField
import dev.dimension.flare.data.datasource.microblog.account.AccountEditFieldValue
import dev.dimension.flare.data.datasource.microblog.account.AccountEditSection
import dev.dimension.flare.data.datasource.microblog.account.AccountEditValidation
import dev.dimension.flare.data.datasource.microblog.account.AccountProfileDraft
import dev.dimension.flare.data.datasource.microblog.account.AccountProfileEditor
import dev.dimension.flare.data.datasource.microblog.account.AccountProfileSubmission
import dev.dimension.flare.data.datasource.microblog.account.AccountSettingDestination
import dev.dimension.flare.data.datasource.microblog.account.AccountSettingEntry
import dev.dimension.flare.data.datasource.microblog.account.AccountSettingsAvailability
import dev.dimension.flare.data.datasource.microblog.account.AccountSettingsCapability
import dev.dimension.flare.data.datasource.microblog.account.ProfileImageChange
import dev.dimension.flare.data.datasource.microblog.account.ProfileImageSlot
import dev.dimension.flare.data.datasource.microblog.account.ProfileTextSlot
import dev.dimension.flare.data.datasource.microblog.account.TextLengthMode
import dev.dimension.flare.data.model.ProxyRef
import dev.dimension.flare.feature.plugin.abi.PluginAbiV1
import dev.dimension.flare.feature.plugin.host.PluginAsset
import dev.dimension.flare.feature.plugin.host.PluginCallTimeoutV1
import dev.dimension.flare.feature.plugin.lifecycle.RunningPluginV1
import dev.dimension.flare.feature.plugin.manifest.toUiText
import dev.dimension.flare.feature.plugin.wire.AccountEditDraftV1
import dev.dimension.flare.feature.plugin.wire.AccountEditFieldV1
import dev.dimension.flare.feature.plugin.wire.AccountEditFieldValueV1
import dev.dimension.flare.feature.plugin.wire.AccountEditKeyValueEntryV1
import dev.dimension.flare.feature.plugin.wire.AccountEditLinkV1
import dev.dimension.flare.feature.plugin.wire.AccountEditSectionV1
import dev.dimension.flare.feature.plugin.wire.AccountEditUpdateRequestV1
import dev.dimension.flare.feature.plugin.wire.AccountEditUpdateResultV1
import dev.dimension.flare.feature.plugin.wire.ComposeAssetV1
import dev.dimension.flare.feature.plugin.wire.EmptyRequestV1
import dev.dimension.flare.feature.plugin.wire.ProfileImageSlotV1
import dev.dimension.flare.feature.plugin.wire.ProfileImageUpdateV1
import dev.dimension.flare.feature.plugin.wire.ProfileTextSlotV1
import dev.dimension.flare.feature.plugin.wire.TextInputKindV1
import dev.dimension.flare.feature.plugin.wire.TextLengthModeV1
import dev.dimension.flare.feature.plugin.wire.requireHttpsUrl
import dev.dimension.flare.feature.plugin.wire.requireValid
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiIcon
import dev.dimension.flare.ui.model.UiMedia
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiStrings
import dev.dimension.flare.ui.model.UiText
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class PluginAccountSettingsV1(
    private val plugin: RunningPluginV1,
    private val accountKey: MicroBlogKey,
    private val originHost: String,
    private val capabilities: PluginSessionCapabilitiesV1,
    private val invoker: PluginAccountInvokerV1,
    private val mapper: PluginWireMapperV1,
    private val mediaNetwork: Boolean,
    private val updateUser: suspend (UiProfile) -> Unit,
    private val refreshUserById: suspend () -> Unit,
    supportsPluginSettingsPage: Boolean = dev.dimension.flare.feature.plugin.host.supportsPluginSettingsPage,
) : AccountSettingsCapability {
    private val pluginId: String = plugin.installed.pluginId
    private val mediaProxy: ProxyRef = ProxyRef.Account(accountKey)

    private val canEditProfile: Boolean =
        plugin.installed.manifest.apiVersion >= 2 &&
            capabilities.canExpose(PluginAbiV1.Capabilities.ACCOUNT_EDIT) &&
            capabilities.canExpose(PluginAbiV1.Capabilities.PROFILE)

    private val staticEntries: ImmutableList<AccountSettingEntry> =
        if (plugin.installed.manifest.settings != null && supportsPluginSettingsPage) {
            val title = plugin.installed.manifest.name.toUiText(pluginId)
            persistentListOf(
                AccountSettingEntry.Navigation(
                    id = "plugin_settings:$pluginId",
                    title = title,
                    subtitle = UiText.Localized(UiStrings.Settings),
                    icon = UiIcon.Settings,
                    destination =
                        AccountSettingDestination.PluginSettingsPage(
                            pluginId = pluginId,
                            title = title,
                        ),
                ),
            )
        } else {
            persistentListOf()
        }

    override val availability: StateFlow<AccountSettingsAvailability> =
        MutableStateFlow(
            AccountSettingsAvailability(
                canEditProfile = canEditProfile,
                hasAccountSettings = staticEntries.isNotEmpty(),
            ),
        ).asStateFlow()

    override val settingEntries: StateFlow<ImmutableList<AccountSettingEntry>> =
        MutableStateFlow(staticEntries).asStateFlow()

    override val profileEditor: AccountProfileEditor? =
        if (canEditProfile) {
            Editor()
        } else {
            null
        }

    private inner class Editor : AccountProfileEditor {
        override suspend fun loadDraft(): AccountProfileDraft {
            capabilities.requireOperation(PluginAbiV1.Capabilities.ACCOUNT_EDIT, "load")
            val wire =
                invoker.invoke(
                    capabilityId = PluginAbiV1.Capabilities.ACCOUNT_EDIT,
                    operation = "load",
                    request = EmptyRequestV1,
                    requestSerializer = EmptyRequestV1.serializer(),
                    responseSerializer = AccountEditDraftV1.serializer(),
                    validate = { it.requireValid(allowMediaNetwork = mediaNetwork) },
                )
            return AccountProfileDraft(
                banner = wire.banner?.toHost(mediaProxy),
                avatar = wire.avatar?.toHost(mediaProxy),
                displayName = wire.displayName?.toHost(pluginId),
                bio = wire.bio?.toHost(pluginId),
                sections = wire.sections.map { it.toHost(pluginId) }.toImmutableList(),
                dynamicSettingEntries = wire.links.map { it.toHost(pluginId) }.toImmutableList(),
                revision = wire.revision,
                opaqueState = wire,
            )
        }

        override suspend fun saveProfile(
            draft: AccountProfileDraft,
            submission: AccountProfileSubmission,
        ) {
            capabilities.requireOperation(PluginAbiV1.Capabilities.ACCOUNT_EDIT, "update")
            val displayName = validateTextSlotSubmission("displayName", draft.displayName, submission.displayName)
            val bio = validateTextSlotSubmission("bio", draft.bio, submission.bio)
            val assets = linkedMapOf<String, PluginAsset>()
            val avatar = prepareImageUpdate("avatar", draft.avatar, submission.avatar, assets)
            val banner = prepareImageUpdate("banner", draft.banner, submission.banner, assets)
            val values = prepareFieldValues(draft, submission.fieldValues)
            val request =
                AccountEditUpdateRequestV1(
                    revision = draft.revision,
                    displayName = displayName,
                    bio = bio,
                    avatar = avatar,
                    banner = banner,
                    values = values,
                )
            val result =
                invoker.invoke(
                    capabilityId = PluginAbiV1.Capabilities.ACCOUNT_EDIT,
                    operation = "update",
                    request = request,
                    requestSerializer = AccountEditUpdateRequestV1.serializer(),
                    responseSerializer = AccountEditUpdateResultV1.serializer(),
                    timeout = PluginCallTimeoutV1.Extended,
                    assets = assets,
                    validate = { it.requireValid(allowMediaNetwork = mediaNetwork) },
                )
            val updated = result.profile
            if (updated != null) {
                require(updated.key.id == accountKey.id && updated.key.host.equals(originHost, ignoreCase = true)) {
                    "Updated profile identity mismatch"
                }
                updateUser(mapper.profile(updated))
            } else {
                refreshUserById()
            }
        }
    }

    private fun validateTextSlotSubmission(
        slotName: String,
        slot: ProfileTextSlot?,
        submitted: String?,
    ): String? {
        if (slot == null) {
            require(submitted == null) { "Unexpected $slotName for undeclared slot" }
            return null
        }
        val value = requireNotNull(submitted) { "Missing $slotName for declared slot" }
        require(AccountEditValidation.validateTextSlot(slot, value) == null) { "Invalid $slotName value" }
        return value
    }

    private suspend fun prepareImageUpdate(
        slotName: String,
        slot: ProfileImageSlot?,
        change: ProfileImageChange,
        assets: MutableMap<String, PluginAsset>,
    ): ProfileImageUpdateV1 =
        when (change) {
            ProfileImageChange.Unchanged -> {
                ProfileImageUpdateV1.Unchanged
            }

            ProfileImageChange.Remove -> {
                require(slot != null && slot.canRemove) { "Profile image removal is not supported for $slotName" }
                ProfileImageUpdateV1.Remove
            }

            is ProfileImageChange.SetUrl -> {
                require(slot != null && slot.supportsUrlInput && mediaNetwork) {
                    "Profile image URL input is not supported for $slotName"
                }
                change.url.requireHttpsUrl(required = true)
                ProfileImageUpdateV1.SetUrl(change.url)
            }

            is ProfileImageChange.Upload -> {
                require(slot != null && slot.supportsUpload) { "Profile image upload is not supported for $slotName" }
                val asset = change.file.toPluginAsset()
                require(asset.size >= 0) { "Invalid profile image size for $slotName" }
                slot.maxSizeBytes?.let { maxBytes ->
                    require(asset.size <= maxBytes) { "Profile image $slotName exceeds maximum size of $maxBytes bytes" }
                }
                val supported = slot.supportedMimeTypes?.mapTo(linkedSetOf(), String::lowercase)
                val actualMime =
                    asset.mimeType
                        ?.substringBefore(';')
                        ?.trim()
                        ?.lowercase()
                require(supported == null || (actualMime != null && supported.any { it.matchesMimeType(actualMime) })) {
                    "Profile image $slotName type is not supported"
                }
                assets[slotName] = asset
                ProfileImageUpdateV1.Upload(
                    ComposeAssetV1(
                        handle = slotName,
                        fileName = asset.fileName,
                        mimeType = asset.mimeType,
                    ),
                )
            }
        }

    private fun prepareFieldValues(
        draft: AccountProfileDraft,
        submittedValues: Map<String, AccountEditFieldValue>,
    ): Map<String, AccountEditFieldValueV1> {
        val declaredFields = linkedMapOf<String, AccountEditField>()
        draft.sections.forEach { section ->
            section.fields.forEach { field ->
                declaredFields[field.id] = field
            }
        }
        require(submittedValues.keys == declaredFields.keys) {
            "Submitted account edit fields must match declared draft fields"
        }
        return declaredFields.mapValues { (fieldId, field) ->
            val value = submittedValues.getValue(fieldId)
            when (field) {
                is AccountEditField.Text -> {
                    require(value is AccountEditFieldValue.Text) { "Expected text value for field $fieldId" }
                    require(AccountEditValidation.validateField(field, value) == null) { "Invalid value for field $fieldId" }
                    AccountEditFieldValueV1.Text(value.value)
                }

                is AccountEditField.Toggle -> {
                    require(value is AccountEditFieldValue.Toggle) { "Expected toggle value for field $fieldId" }
                    AccountEditFieldValueV1.Toggle(value.value)
                }

                is AccountEditField.KeyValueList -> {
                    require(value is AccountEditFieldValue.KeyValueList) { "Expected keyValueList value for field $fieldId" }
                    require(AccountEditValidation.validateField(field, value) == null) { "Invalid value for field $fieldId" }
                    AccountEditFieldValueV1.KeyValueList(
                        value.items.map { AccountEditKeyValueEntryV1(key = it.key, value = it.value) },
                    )
                }

                is AccountEditField.SingleSelect -> {
                    require(value is AccountEditFieldValue.SingleSelect) { "Expected singleSelect value for field $fieldId" }
                    require(AccountEditValidation.validateField(field, value) == null) { "Invalid value for field $fieldId" }
                    require(value.selectedId == null || field.options.any { it.id == value.selectedId }) {
                        "Unknown selected option for field $fieldId"
                    }
                    AccountEditFieldValueV1.SingleSelect(value.selectedId)
                }
            }
        }
    }
}

private fun ProfileImageSlotV1.toHost(proxy: ProxyRef): ProfileImageSlot =
    ProfileImageSlot(
        currentImage =
            currentUrl?.let { url ->
                UiMedia.Image(
                    url = url,
                    previewUrl = url,
                    description = null,
                    height = 0f,
                    width = 0f,
                    sensitive = false,
                    proxy = proxy,
                )
            },
        currentUrl = currentUrl,
        supportsUpload = supportsUpload,
        supportsUrlInput = supportsUrlInput,
        canRemove = canRemove,
        supportedMimeTypes = supportedMimeTypes,
        maxSizeBytes = maxBytes,
        compression = null,
        requireHttpsUrl = true,
    )

private fun ProfileTextSlotV1.toHost(pluginId: String): ProfileTextSlot =
    ProfileTextSlot(
        value = value,
        maxLength = maxLength,
        lengthMode = lengthMode.toHost(),
        allowBlank = allowBlank,
        placeholder = placeholder?.toUiText(pluginId),
    )

private fun AccountEditSectionV1.toHost(pluginId: String): AccountEditSection =
    AccountEditSection(
        id = id,
        title = title?.toUiText(pluginId),
        fields = fields.map { it.toHost(pluginId) }.toImmutableList(),
    )

private fun AccountEditFieldV1.toHost(pluginId: String): AccountEditField =
    when (this) {
        is AccountEditFieldV1.Text -> {
            AccountEditField.Text(
                id = id,
                label = label.toUiText(pluginId),
                description = description?.toUiText(pluginId),
                value = value,
                placeholder = placeholder?.toUiText(pluginId),
                maxLength = maxLength,
                lengthMode = lengthMode.toHost(),
                singleLine = singleLine,
                inputKind =
                    when (inputKind) {
                        TextInputKindV1.Plain -> AccountEditField.Text.InputKind.Plain
                        TextInputKindV1.Url -> AccountEditField.Text.InputKind.Url
                        TextInputKindV1.Date -> AccountEditField.Text.InputKind.Date
                    },
            )
        }

        is AccountEditFieldV1.Toggle -> {
            AccountEditField.Toggle(
                id = id,
                label = label.toUiText(pluginId),
                description = description?.toUiText(pluginId),
                value = value,
            )
        }

        is AccountEditFieldV1.KeyValueList -> {
            AccountEditField.KeyValueList(
                id = id,
                label = label.toUiText(pluginId),
                description = description?.toUiText(pluginId),
                items =
                    items
                        .map { AccountEditField.KeyValueList.Entry(key = it.key, value = it.value) }
                        .toImmutableList(),
                maxItems = maxItems,
                maxKeyLength = maxKeyLength,
                maxValueLength = maxValueLength,
                keyPlaceholder = keyPlaceholder?.toUiText(pluginId),
                valuePlaceholder = valuePlaceholder?.toUiText(pluginId),
            )
        }

        is AccountEditFieldV1.SingleSelect -> {
            AccountEditField.SingleSelect(
                id = id,
                label = label.toUiText(pluginId),
                description = description?.toUiText(pluginId),
                selectedId = selectedId,
                options =
                    options
                        .map { AccountEditField.SingleSelect.Option(id = it.id, label = it.label.toUiText(pluginId)) }
                        .toImmutableList(),
                allowNone = allowNone,
            )
        }
    }

private fun AccountEditLinkV1.toHost(pluginId: String): AccountSettingEntry.Navigation =
    AccountSettingEntry.Navigation(
        id = id,
        title = title.toUiText(pluginId),
        subtitle = subtitle?.toUiText(pluginId),
        icon = icon.toUiIcon(),
        destination = AccountSettingDestination.ExternalUrl(url),
    )

private fun TextLengthModeV1.toHost(): TextLengthMode =
    when (this) {
        TextLengthModeV1.CodePoints -> TextLengthMode.CodePoints
        TextLengthModeV1.Graphemes -> TextLengthMode.Graphemes
        TextLengthModeV1.Utf16Chars -> TextLengthMode.Utf16Chars
    }

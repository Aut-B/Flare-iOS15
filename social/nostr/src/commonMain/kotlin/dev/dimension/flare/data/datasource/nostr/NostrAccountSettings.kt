package dev.dimension.flare.data.datasource.nostr

import dev.dimension.flare.common.ShareUrlPolicy
import dev.dimension.flare.common.UploadMedia
import dev.dimension.flare.data.datasource.microblog.ComposeConfig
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
import dev.dimension.flare.data.model.ProxyRef
import dev.dimension.flare.data.network.nostr.NostrBlossomUploader
import dev.dimension.flare.data.network.nostr.NostrMetadataFetchResult
import dev.dimension.flare.data.network.nostr.parseContentJsonObject
import dev.dimension.flare.data.platform.NostrCredential
import dev.dimension.flare.data.platform.effectivePubkeyHex
import dev.dimension.flare.data.platform.effectiveSigner
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.shared.image.ImageCompressor
import dev.dimension.flare.ui.model.UiIcon
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiStrings
import dev.dimension.flare.ui.model.asText
import dev.dimension.flare.ui.model.toUiImage
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

internal const val NOSTR_RELAYS_ENTRY_ID = "nostr.relays"
internal const val NOSTR_PROFILE_IMAGE_MAX_BYTES = 4L * 1024 * 1024

internal val NOSTR_AVATAR_COMPRESSION =
    ComposeConfig.Media.Compression(
        maxSizeBytes = NOSTR_PROFILE_IMAGE_MAX_BYTES,
        maxWidth = 1024,
        maxHeight = 1024,
    )

internal val NOSTR_BANNER_COMPRESSION =
    ComposeConfig.Media.Compression(
        maxSizeBytes = NOSTR_PROFILE_IMAGE_MAX_BYTES,
        maxWidth = 2048,
        maxHeight = 1024,
    )

private const val SECTION_IDENTITY_LINKS = "identity_links"
private const val SECTION_ACCOUNT_OPTIONS = "account_options"

private const val KEY_DISPLAY_NAME = "display_name"
private const val KEY_ABOUT = "about"
private const val KEY_PICTURE = "picture"
private const val KEY_BANNER = "banner"
private const val FIELD_NAME = "name"
private const val FIELD_WEBSITE = "website"
private const val FIELD_NIP05 = "nip05"
private const val FIELD_LUD16 = "lud16"
private const val FIELD_PRONOUNS = "pronouns"
private const val FIELD_BOT = "bot"

internal class NostrProfileDraftState(
    initialJson: JsonObject,
    val initialTags: List<Array<String>> = emptyList(),
) {
    var latestJson: JsonObject = initialJson
        private set

    fun recordSaved(updatedJson: JsonObject) {
        latestJson = updatedJson
    }
}

internal class NostrAccountSettingsCapability(
    private val accountKey: MicroBlogKey,
    private val credentialFlow: Flow<NostrCredential>,
    private val profileEditorFactory: () -> AccountProfileEditor,
) : AccountSettingsCapability {
    private val relaySettingEntries: ImmutableList<AccountSettingEntry> =
        persistentListOf(
            AccountSettingEntry.Navigation(
                id = NOSTR_RELAYS_ENTRY_ID,
                title = UiStrings.NostrManageRelays.asText(),
                icon = UiIcon.List,
                destination = AccountSettingDestination.NostrRelays(accountKey),
            ),
        )

    private val editorInstance: AccountProfileEditor by lazy {
        profileEditorFactory()
    }

    override val availability: Flow<AccountSettingsAvailability> =
        credentialFlow
            .map { credential ->
                AccountSettingsAvailability(
                    canEditProfile = credential.effectiveSigner != null,
                    hasAccountSettings = true,
                )
            }.distinctUntilChanged()

    override val settingEntries: Flow<ImmutableList<AccountSettingEntry>> =
        flowOf(relaySettingEntries)

    override val profileEditor: AccountProfileEditor?
        get() {
            val stateFlow = credentialFlow as? StateFlow<NostrCredential>
            return if (stateFlow != null && stateFlow.value.effectiveSigner == null) {
                null
            } else {
                editorInstance
            }
        }
}

internal class NostrAccountProfileEditor(
    private val accountKey: MicroBlogKey,
    private val credentialFlow: Flow<NostrCredential>,
    private val serviceManager: NostrServiceManager,
    private val imageCompressor: ImageCompressor,
    private val onProfileUpdated: suspend (UiProfile) -> Unit,
) : AccountProfileEditor {
    override suspend fun loadDraft(): AccountProfileDraft {
        val credential = requireWritableCredential()
        val pubKeyHex = credential.effectivePubkeyHex(accountKey)
        val (rawJson, revision, initialTags) =
            when (val result = serviceManager.withService { it.fetchLatestMetadataEventResult(pubKeyHex) }) {
                is NostrMetadataFetchResult.Failed -> throw IllegalStateException(result.message)
                NostrMetadataFetchResult.ConfirmedEmpty -> Triple(JsonObject(emptyMap()), null, emptyList())
                is NostrMetadataFetchResult.Found -> {
                    val json =
                        result.event.parseContentJsonObject()
                            ?: throw IllegalStateException("Failed to parse kind-0 profile metadata JSON")
                    Triple(json, result.event.id, result.event.tags.map { it.copyOf() })
                }
            }

        val avatarUrl = rawJson.stringOrNull(KEY_PICTURE)?.trim()?.takeIf { it.isNotEmpty() }
        val bannerUrl = rawJson.stringOrNull(KEY_BANNER)?.trim()?.takeIf { it.isNotEmpty() }

        return AccountProfileDraft(
            banner =
                ProfileImageSlot(
                    currentImage = bannerUrl.toUiImage(proxy = ProxyRef.System),
                    currentUrl = bannerUrl,
                    supportsUpload = true,
                    supportsUrlInput = true,
                    canRemove = true,
                    maxSizeBytes = NOSTR_PROFILE_IMAGE_MAX_BYTES,
                    compression = NOSTR_BANNER_COMPRESSION,
                ),
            avatar =
                ProfileImageSlot(
                    currentImage = avatarUrl.toUiImage(proxy = ProxyRef.System),
                    currentUrl = avatarUrl,
                    supportsUpload = true,
                    supportsUrlInput = true,
                    canRemove = true,
                    maxSizeBytes = NOSTR_PROFILE_IMAGE_MAX_BYTES,
                    compression = NOSTR_AVATAR_COMPRESSION,
                ),
            displayName =
                ProfileTextSlot(
                    value = rawJson.stringOrNull(KEY_DISPLAY_NAME).orEmpty(),
                    allowBlank = true,
                ),
            bio =
                ProfileTextSlot(
                    value = rawJson.stringOrNull(KEY_ABOUT).orEmpty(),
                    allowBlank = true,
                ),
            sections =
                persistentListOf(
                    AccountEditSection(
                        id = SECTION_IDENTITY_LINKS,
                        title = UiStrings.AccountEditSectionIdentityLinks.asText(),
                        fields =
                            persistentListOf(
                                AccountEditField.Text(
                                    id = FIELD_NAME,
                                    label = UiStrings.AccountEditFieldName.asText(),
                                    value = rawJson.stringOrNull(FIELD_NAME).orEmpty(),
                                    singleLine = true,
                                    inputKind = AccountEditField.Text.InputKind.Plain,
                                ),
                                AccountEditField.Text(
                                    id = FIELD_WEBSITE,
                                    label = UiStrings.AccountEditFieldWebsite.asText(),
                                    value = rawJson.stringOrNull(FIELD_WEBSITE).orEmpty(),
                                    singleLine = true,
                                    inputKind = AccountEditField.Text.InputKind.Url,
                                ),
                                AccountEditField.Text(
                                    id = FIELD_NIP05,
                                    label = UiStrings.AccountEditFieldNip05.asText(),
                                    value = rawJson.stringOrNull(FIELD_NIP05).orEmpty(),
                                    singleLine = true,
                                    inputKind = AccountEditField.Text.InputKind.Plain,
                                ),
                                AccountEditField.Text(
                                    id = FIELD_LUD16,
                                    label = UiStrings.AccountEditFieldLud16.asText(),
                                    value = rawJson.stringOrNull(FIELD_LUD16).orEmpty(),
                                    singleLine = true,
                                    inputKind = AccountEditField.Text.InputKind.Plain,
                                ),
                                AccountEditField.Text(
                                    id = FIELD_PRONOUNS,
                                    label = UiStrings.AccountEditFieldPronouns.asText(),
                                    value = rawJson.stringOrNull(FIELD_PRONOUNS).orEmpty(),
                                    singleLine = true,
                                    inputKind = AccountEditField.Text.InputKind.Plain,
                                ),
                            ),
                    ),
                    AccountEditSection(
                        id = SECTION_ACCOUNT_OPTIONS,
                        title = UiStrings.AccountEditSectionAccountOptions.asText(),
                        fields =
                            persistentListOf(
                                AccountEditField.Toggle(
                                    id = FIELD_BOT,
                                    label = UiStrings.AccountEditFieldBot.asText(),
                                    value = rawJson.booleanOrNull(FIELD_BOT) ?: false,
                                ),
                            ),
                    ),
                ),
            revision = revision,
            opaqueState = NostrProfileDraftState(rawJson, initialTags),
        )
    }

    override suspend fun saveProfile(
        draft: AccountProfileDraft,
        submission: AccountProfileSubmission,
    ) {
        val credential = requireWritableCredential()
        val state =
            checkNotNull(draft.opaqueState as? NostrProfileDraftState) {
                "Missing Nostr profile metadata state"
            }

        val websiteValue = submission.fieldValues.textValue(FIELD_WEBSITE)
        if (websiteValue != null) {
            require(AccountEditValidation.validateHttpUrl(websiteValue)) {
                "Website must be a valid http or https URL"
            }
        }
        val validatedAvatarUrl = submission.avatar.validateSetUrl(KEY_PICTURE)
        val validatedBannerUrl = submission.banner.validateSetUrl(KEY_BANNER)

        // Validate and compress all uploads before performing any network mutation.
        val preparedAvatar =
            (submission.avatar as? ProfileImageChange.Upload)?.let { change ->
                change.file.uploadMedia().prepareNostrProfileImage(imageCompressor, NOSTR_AVATAR_COMPRESSION)
            }
        val preparedBanner =
            (submission.banner as? ProfileImageChange.Upload)?.let { change ->
                change.file.uploadMedia().prepareNostrProfileImage(imageCompressor, NOSTR_BANNER_COMPRESSION)
            }

        val mediaServerUrl = credential.mediaServerUrl.ifBlank { NostrBlossomUploader.DEFAULT_SERVER_URL }
        val uploadedAvatarUrl = preparedAvatar?.let { uploadBlossomImage(mediaServerUrl, it) }
        val uploadedBannerUrl = preparedBanner?.let { uploadBlossomImage(mediaServerUrl, it) }

        val base = state.latestJson
        val updatedJson =
            mergeKind0Metadata(
                base = base,
                submission = submission,
                websiteValue = websiteValue?.trim(),
                avatarUrl = uploadedAvatarUrl ?: validatedAvatarUrl,
                bannerUrl = uploadedBannerUrl ?: validatedBannerUrl,
            )
        if (updatedJson == base) {
            return
        }

        val updatedProfile =
            serviceManager.withService { service ->
                service.publishMetadata(
                    contentJson = updatedJson,
                    tags = state.initialTags.map { it.copyOf() },
                )
            }
        state.recordSaved(updatedJson)
        onProfileUpdated(updatedProfile)
    }

    private suspend fun requireWritableCredential(): NostrCredential {
        val credential = credentialFlow.first()
        check(credential.effectiveSigner != null) {
            "This Nostr account is read-only. Connect a signer to edit your profile."
        }
        return credential
    }

    private suspend fun uploadBlossomImage(
        serverUrl: String,
        media: UploadMedia,
    ): String {
        val uploaded =
            serviceManager.withService { service ->
                service.uploadMedia(
                    serverUrl = serverUrl,
                    media = media,
                    altText = null,
                )
            }
        return requireNotNull(ShareUrlPolicy.normalize(uploaded.url)) {
            "Blossom upload returned an invalid image URL"
        }
    }

    private fun mergeKind0Metadata(
        base: JsonObject,
        submission: AccountProfileSubmission,
        websiteValue: String?,
        avatarUrl: String?,
        bannerUrl: String?,
    ): JsonObject =
        JsonObject(
            base.toMutableMap().apply {
                putOptionalString(KEY_DISPLAY_NAME, submission.displayName, base.stringOrNull(KEY_DISPLAY_NAME))
                putOptionalString(KEY_ABOUT, submission.bio, base.stringOrNull(KEY_ABOUT))
                putOptionalString(FIELD_NAME, submission.fieldValues.textValue(FIELD_NAME), base.stringOrNull(FIELD_NAME))
                putOptionalString(FIELD_WEBSITE, websiteValue, base.stringOrNull(FIELD_WEBSITE))
                putOptionalString(FIELD_NIP05, submission.fieldValues.textValue(FIELD_NIP05), base.stringOrNull(FIELD_NIP05))
                putOptionalString(FIELD_LUD16, submission.fieldValues.textValue(FIELD_LUD16), base.stringOrNull(FIELD_LUD16))
                putOptionalString(FIELD_PRONOUNS, submission.fieldValues.textValue(FIELD_PRONOUNS), base.stringOrNull(FIELD_PRONOUNS))

                (submission.fieldValues[FIELD_BOT] as? AccountEditFieldValue.Toggle)?.value?.let { bot ->
                    val baselineBot = base.booleanOrNull(FIELD_BOT)
                    when {
                        bot -> put(FIELD_BOT, JsonPrimitive(true))
                        baselineBot == true -> put(FIELD_BOT, JsonPrimitive(false))
                    }
                }

                applyImageChange(KEY_PICTURE, submission.avatar, avatarUrl)
                applyImageChange(KEY_BANNER, submission.banner, bannerUrl)
            },
        )

    private fun MutableMap<String, JsonElement>.putOptionalString(
        key: String,
        submitted: String?,
        baseline: String?,
    ) {
        if (submitted == null) return
        if (submitted.isBlank()) {
            if (!baseline.isNullOrBlank()) {
                remove(key)
            }
        } else if (submitted != baseline) {
            put(key, JsonPrimitive(submitted))
        }
    }

    private fun MutableMap<String, JsonElement>.applyImageChange(
        key: String,
        change: ProfileImageChange,
        resolvedUrl: String?,
    ) {
        when (change) {
            is ProfileImageChange.Upload,
            is ProfileImageChange.SetUrl,
            -> put(key, JsonPrimitive(requireNotNull(resolvedUrl)))

            ProfileImageChange.Remove -> remove(key)
            ProfileImageChange.Unchanged -> Unit
        }
    }

    private fun ProfileImageChange.validateSetUrl(slotName: String): String? =
        when (this) {
            is ProfileImageChange.SetUrl ->
                requireNotNull(ShareUrlPolicy.normalize(url)) {
                    "Nostr $slotName URL must be a valid http or https URL"
                }

            else -> null
        }

    private fun Map<String, AccountEditFieldValue>.textValue(id: String): String? =
        (this[id] as? AccountEditFieldValue.Text)?.value

    private fun JsonObject.stringOrNull(key: String): String? {
        val primitive = this[key] as? JsonPrimitive ?: return null
        return if (primitive.isString) primitive.content else null
    }

    private fun JsonObject.booleanOrNull(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.booleanOrNull
}

internal suspend fun UploadMedia.prepareNostrProfileImage(
    imageCompressor: ImageCompressor,
    compression: ComposeConfig.Media.Compression,
): UploadMedia {
    require(!isVideo) { "Nostr profile images do not support $mimeType: $name" }
    require(size > 0 && mimeType.startsWith("image/")) { "Nostr profile images require a non-empty image file: $name" }
    return compressImage(imageCompressor, compression).also {
        it.validate("Nostr", maxBytes = compression.maxSizeBytes)
    }
}

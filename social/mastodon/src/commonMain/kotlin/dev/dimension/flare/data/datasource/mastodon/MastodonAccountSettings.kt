package dev.dimension.flare.data.datasource.mastodon

import com.fleeksoft.ksoup.nodes.Element
import com.fleeksoft.ksoup.nodes.TextNode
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
import dev.dimension.flare.data.network.mastodon.MastodonCredentialsUpdate
import dev.dimension.flare.data.network.mastodon.MastodonException
import dev.dimension.flare.data.network.mastodon.api.AccountResources
import dev.dimension.flare.data.network.mastodon.api.model.Account
import dev.dimension.flare.data.network.mastodon.api.model.Field
import dev.dimension.flare.data.network.mastodon.api.model.parsedFields
import dev.dimension.flare.data.network.mastodon.updateCredentialsMultipart
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.shared.image.ImageCompressor
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiStrings
import dev.dimension.flare.ui.model.asText
import dev.dimension.flare.ui.model.mapper.render
import dev.dimension.flare.ui.model.toUiImage
import dev.dimension.flare.ui.render.parseHtml
import io.ktor.client.plugins.ResponseException
import io.ktor.http.HttpStatusCode
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

internal val MASTODON_AVATAR_COMPRESSION =
    ComposeConfig.Media.Compression(
        maxSizeBytes = 2L * 1024 * 1024,
        maxWidth = 1024,
        maxHeight = 1024,
    )

internal val MASTODON_BANNER_COMPRESSION =
    ComposeConfig.Media.Compression(
        maxSizeBytes = 2L * 1024 * 1024,
        maxWidth = 2048,
        maxHeight = 1024,
    )

private const val MAX_DISPLAY_NAME_LENGTH = 30
private const val MAX_BIO_LENGTH = 500
private const val MAX_FIELDS_COUNT = 4
private const val MAX_FIELD_NAME_LENGTH = 255
private const val MAX_FIELD_VALUE_LENGTH = 255

private const val SECTION_PROFILE_FIELDS = "profile_fields"
private const val SECTION_ACCOUNT_OPTIONS = "account_options"
private const val SECTION_POSTING_DEFAULTS = "posting_defaults"

private const val FIELD_CUSTOM_FIELDS = "fields"
private const val FIELD_LOCKED = "locked"
private const val FIELD_BOT = "bot"
private const val FIELD_DISCOVERABLE = "discoverable"
private const val FIELD_DEFAULT_PRIVACY = "default_privacy"
private const val FIELD_DEFAULT_SENSITIVE = "default_sensitive"

private const val PRIVACY_PUBLIC = "public"
private const val PRIVACY_UNLISTED = "unlisted"
private const val PRIVACY_PRIVATE = "private"
private val PRIVACY_OPTION_IDS = setOf(PRIVACY_PUBLIC, PRIVACY_UNLISTED, PRIVACY_PRIVATE)

internal class MastodonAccountSettingsCapability(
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

internal class MastodonAccountProfileEditor(
    private val accountKey: MicroBlogKey,
    private val resources: AccountResources,
    private val imageCompressor: ImageCompressor,
    private val onProfileUpdated: suspend (UiProfile) -> Unit,
) : AccountProfileEditor {
    override suspend fun loadDraft(): AccountProfileDraft {
        val account = resources.verifyCredentials()
        val proxyRef = ProxyRef.forAccount(accountKey)
        val rawNote = account.source?.note ?: stripHtml(account.note.orEmpty())
        val rawFields =
            account.source?.parsedFields()
                ?: account.fields?.map { field ->
                    Field(
                        name = field.name.orEmpty(),
                        value = stripHtml(field.value.orEmpty()),
                    )
                }.orEmpty()
        val sourcePrivacy = account.source?.privacy?.takeIf { it.isNotBlank() }
        val hasUnknownPrivacy = sourcePrivacy != null && sourcePrivacy !in PRIVACY_OPTION_IDS

        return AccountProfileDraft(
            banner =
                ProfileImageSlot(
                    currentImage = account.header.toUiImage(proxy = proxyRef),
                    supportsUpload = true,
                    supportsUrlInput = false,
                    canRemove = true,
                    maxSizeBytes = MASTODON_BANNER_COMPRESSION.maxSizeBytes,
                    compression = MASTODON_BANNER_COMPRESSION,
                ),
            avatar =
                ProfileImageSlot(
                    currentImage = account.avatar.toUiImage(proxy = proxyRef),
                    supportsUpload = true,
                    supportsUrlInput = false,
                    canRemove = true,
                    maxSizeBytes = MASTODON_AVATAR_COMPRESSION.maxSizeBytes,
                    compression = MASTODON_AVATAR_COMPRESSION,
                ),
            displayName =
                ProfileTextSlot(
                    value = account.displayName.orEmpty(),
                    maxLength = MAX_DISPLAY_NAME_LENGTH,
                    lengthMode = TextLengthMode.CodePoints,
                    allowBlank = true,
                ),
            bio =
                ProfileTextSlot(
                    value = rawNote,
                    maxLength = MAX_BIO_LENGTH,
                    lengthMode = TextLengthMode.CodePoints,
                    allowBlank = true,
                ),
            sections =
                persistentListOf(
                    AccountEditSection(
                        id = SECTION_PROFILE_FIELDS,
                        title = UiStrings.AccountEditSectionProfileFields.asText(),
                        fields =
                            persistentListOf(
                                AccountEditField.KeyValueList(
                                    id = FIELD_CUSTOM_FIELDS,
                                    label = UiStrings.AccountEditFieldCustomFields.asText(),
                                    items =
                                        rawFields
                                            .map { field ->
                                                AccountEditField.KeyValueList.Entry(
                                                    key = field.name.orEmpty(),
                                                    value = field.value.orEmpty(),
                                                )
                                            }.toImmutableList(),
                                    maxItems = MAX_FIELDS_COUNT,
                                    maxKeyLength = MAX_FIELD_NAME_LENGTH,
                                    maxValueLength = MAX_FIELD_VALUE_LENGTH,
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
                                    id = FIELD_LOCKED,
                                    label = UiStrings.AccountEditFieldLocked.asText(),
                                    value = account.locked ?: false,
                                ),
                                AccountEditField.Toggle(
                                    id = FIELD_BOT,
                                    label = UiStrings.AccountEditFieldBot.asText(),
                                    value = account.bot ?: false,
                                ),
                                AccountEditField.Toggle(
                                    id = FIELD_DISCOVERABLE,
                                    label = UiStrings.AccountEditFieldDiscoverable.asText(),
                                    value = account.discoverable ?: false,
                                ),
                            ),
                    ),
                    AccountEditSection(
                        id = SECTION_POSTING_DEFAULTS,
                        title = UiStrings.AccountEditSectionPostingDefaults.asText(),
                        fields =
                            persistentListOf(
                                AccountEditField.SingleSelect(
                                    id = FIELD_DEFAULT_PRIVACY,
                                    label = UiStrings.AccountEditFieldDefaultPrivacy.asText(),
                                    selectedId = if (hasUnknownPrivacy) null else (sourcePrivacy ?: PRIVACY_PUBLIC),
                                    options =
                                        persistentListOf(
                                            AccountEditField.SingleSelect.Option(
                                                id = PRIVACY_PUBLIC,
                                                label = UiStrings.AccountEditPrivacyPublic.asText(),
                                            ),
                                            AccountEditField.SingleSelect.Option(
                                                id = PRIVACY_UNLISTED,
                                                label = UiStrings.AccountEditPrivacyUnlisted.asText(),
                                            ),
                                            AccountEditField.SingleSelect.Option(
                                                id = PRIVACY_PRIVATE,
                                                label = UiStrings.AccountEditPrivacyPrivate.asText(),
                                            ),
                                        ),
                                    allowNone = hasUnknownPrivacy,
                                ),
                                AccountEditField.Toggle(
                                    id = FIELD_DEFAULT_SENSITIVE,
                                    label = UiStrings.AccountEditFieldDefaultSensitive.asText(),
                                    value = account.source?.sensitive ?: false,
                                ),
                            ),
                    ),
                ),
        )
    }

    override suspend fun saveProfile(
        draft: AccountProfileDraft,
        submission: AccountProfileSubmission,
    ) {
        val avatarUpload =
            (submission.avatar as? ProfileImageChange.Upload)?.let { change ->
                change.file.uploadMedia().prepareProfileImage(imageCompressor, MASTODON_AVATAR_COMPRESSION)
            }
        val headerUpload =
            (submission.banner as? ProfileImageChange.Upload)?.let { change ->
                change.file.uploadMedia().prepareProfileImage(imageCompressor, MASTODON_BANNER_COMPRESSION)
            }

        var updatedAccount: Account? = null
        var clearAvatarFallback = false
        var clearHeaderFallback = false

        val finalAccount =
            try {
                if (submission.avatar is ProfileImageChange.Remove) {
                    try {
                        updatedAccount = resources.deleteAvatar()
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Throwable) {
                        if (error.isMissingDeleteEndpoint()) {
                            clearAvatarFallback = true
                        } else {
                            throw error
                        }
                    }
                }

                if (submission.banner is ProfileImageChange.Remove) {
                    try {
                        updatedAccount = resources.deleteHeader()
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Throwable) {
                        if (error.isMissingDeleteEndpoint()) {
                            clearHeaderFallback = true
                        } else {
                            throw error
                        }
                    }
                }

                val credentialsUpdate =
                    MastodonCredentialsUpdate(
                        displayName = submission.displayName,
                        note = submission.bio,
                        locked = submission.fieldValues.toggleValue(FIELD_LOCKED),
                        bot = submission.fieldValues.toggleValue(FIELD_BOT),
                        discoverable = submission.fieldValues.toggleValue(FIELD_DISCOVERABLE),
                        privacy = submission.fieldValues.singleSelectValue(FIELD_DEFAULT_PRIVACY),
                        sensitive = submission.fieldValues.toggleValue(FIELD_DEFAULT_SENSITIVE),
                        fields = resolveFieldsForSubmission(draft, submission),
                        avatar = avatarUpload,
                        header = headerUpload,
                        clearAvatar = clearAvatarFallback,
                        clearHeader = clearHeaderFallback,
                    )

                if (credentialsUpdate.hasChanges || updatedAccount == null) {
                    resources.updateCredentialsMultipart(credentialsUpdate)
                } else {
                    updatedAccount
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                updatedAccount?.let { partialAccount ->
                    try {
                        onProfileUpdated(partialAccount.render(accountKey = accountKey, host = accountKey.host))
                    } catch (refreshCancelled: CancellationException) {
                        throw refreshCancelled
                    } catch (refreshError: Throwable) {
                        error.addSuppressed(refreshError)
                    }
                }
                throw error
            }

        onProfileUpdated(finalAccount.render(accountKey = accountKey, host = accountKey.host))
    }

    private fun resolveFieldsForSubmission(
        draft: AccountProfileDraft,
        submission: AccountProfileSubmission,
    ): List<Pair<String, String>>? {
        val submitted = (submission.fieldValues[FIELD_CUSTOM_FIELDS] as? AccountEditFieldValue.KeyValueList)?.items ?: return null
        val nonBlank = submitted.filter { it.key.isNotBlank() || it.value.isNotBlank() }
        if (nonBlank.isNotEmpty()) {
            return nonBlank.map { it.key to it.value }
        }
        val hadExistingFields =
            draft.sections
                .asSequence()
                .flatMap { it.fields }
                .filterIsInstance<AccountEditField.KeyValueList>()
                .firstOrNull { it.id == FIELD_CUSTOM_FIELDS }
                ?.items
                ?.isNotEmpty() == true
        return if (hadExistingFields) emptyList() else null
    }

    private fun Map<String, AccountEditFieldValue>.toggleValue(id: String): Boolean? =
        (this[id] as? AccountEditFieldValue.Toggle)?.value

    private fun Map<String, AccountEditFieldValue>.singleSelectValue(id: String): String? =
        (this[id] as? AccountEditFieldValue.SingleSelect)?.selectedId
}

internal suspend fun UploadMedia.prepareProfileImage(
    imageCompressor: ImageCompressor,
    compression: ComposeConfig.Media.Compression,
): UploadMedia {
    require(!isVideo) { "Mastodon profile images do not support $mimeType: $name" }
    require(size > 0 && mimeType.startsWith("image/")) { "Mastodon profile images require a non-empty image file: $name" }
    return compressImage(imageCompressor, compression).also {
        it.validate("Mastodon", maxBytes = compression.maxSizeBytes)
    }
}

private fun Throwable.isMissingDeleteEndpoint(): Boolean =
    when (this) {
        is MastodonException ->
            statusCode == HttpStatusCode.NotFound.value ||
                statusCode == HttpStatusCode.MethodNotAllowed.value

        is ResponseException ->
            response.status == HttpStatusCode.NotFound ||
                response.status == HttpStatusCode.MethodNotAllowed

        else -> false
    }

private fun stripHtml(html: String): String {
    if (html.isEmpty()) return ""
    val body = parseHtml(html)
    body.select("br").forEach { it.replaceWith(TextNode("\n")) }
    val paragraphs = body.children().filter { it.nameIs("p") }
    val onlyParagraphs =
        paragraphs.isNotEmpty() &&
            body.childNodes().all { node ->
                (node is Element && node.nameIs("p")) || (node is TextNode && node.isBlank())
            }
    return if (onlyParagraphs) {
        paragraphs.joinToString("\n") { it.wholeText() }.trim()
    } else {
        body.wholeText().trim()
    }
}

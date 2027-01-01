package dev.dimension.flare.data.datasource.xqt

import de.jensklingenberg.ktorfit.Response
import dev.dimension.flare.common.PlatformDispatchers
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
import dev.dimension.flare.data.network.xqt.XQT_JSON
import dev.dimension.flare.data.network.xqt.api.UserApi
import dev.dimension.flare.data.network.xqt.api.V11PostApi
import dev.dimension.flare.data.network.xqt.model.User
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.shared.image.ImageCompressor
import dev.dimension.flare.ui.model.UiStrings
import dev.dimension.flare.ui.model.asText
import dev.dimension.flare.ui.model.toUiImage
import io.ktor.client.statement.bodyAsText
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okio.buffer
import okio.use
import kotlin.io.encoding.Base64

internal val XQT_SUPPORTED_IMAGE_INPUT_MIME_TYPES =
    setOf("image/jpeg", "image/png", "image/gif", "image/webp", "image/heic", "image/heif")

internal val XQT_PROFILE_IMAGE_MIME_TYPES = setOf("image/jpeg", "image/png", "image/gif")

internal val XQT_AVATAR_COMPRESSION =
    ComposeConfig.Media.Compression(
        maxSizeBytes = 2L * 1024 * 1024,
        maxWidth = 1024,
        maxHeight = 1024,
    )

internal val XQT_BANNER_COMPRESSION =
    ComposeConfig.Media.Compression(
        maxSizeBytes = 5L * 1024 * 1024,
        maxWidth = 2048,
        maxHeight = 1024,
    )

private const val MAX_DISPLAY_NAME_LENGTH = 50
private const val MAX_BIO_LENGTH = 160
private const val MAX_LOCATION_LENGTH = 30
private const val MAX_URL_LENGTH = 100

private const val SECTION_PROFILE_INFO = "profile_info"
private const val SECTION_PRIVACY = "privacy"

private const val FIELD_LOCATION = "location"
private const val FIELD_URL = "url"
private const val FIELD_PROTECTED = "protected"

internal data class XqtProfileBaseline(
    val displayName: String,
    val bio: String,
    val location: String,
    val url: String,
    val isProtected: Boolean,
)

internal class XQTAccountSettingsCapability(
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

internal class XQTAccountProfileEditor(
    private val accountKey: MicroBlogKey,
    private val userApi: UserApi,
    private val v11PostApi: V11PostApi,
    private val imageCompressor: ImageCompressor,
    private val onProfileUpdated: suspend () -> Unit,
) : AccountProfileEditor {
    override suspend fun loadDraft(): AccountProfileDraft {
        val response = userApi.userById(accountKey.id)
        check(response.isSuccessful) { "Could not load X profile (HTTP ${response.code})" }
        val body = checkNotNull(response.body()) { "X returned no profile data" }
        check(body.errors.isNullOrEmpty()) { "Could not load X profile: ${body.errors?.firstOrNull()?.message}" }
        val user = checkNotNull(body.data.user.result as? User) { "X user profile is unavailable" }

        val proxyRef = ProxyRef.forAccount(accountKey)
        val displayName = user.legacy.name?.takeIf { it.isNotEmpty() } ?: user.core?.name.orEmpty()
        val bio = user.legacy.description ?: user.profileBio?.description.orEmpty()
        val location = user.legacy.location ?: user.location?.location.orEmpty()
        val url = user.expandedProfileUrl()
        val isProtected = user.privacy?.protected ?: (user.legacy.protected == true)
        val avatarUrl =
            (user.legacy.profileImageUrlHttps ?: user.avatar?.imageUrl)
                ?.replace("_normal.", ".")
        val bannerUrl = user.legacy.profileBannerUrl

        return AccountProfileDraft(
            banner =
                ProfileImageSlot(
                    currentImage = bannerUrl.toUiImage(proxy = proxyRef),
                    supportsUpload = true,
                    supportsUrlInput = false,
                    canRemove = true,
                    supportedMimeTypes = XQT_SUPPORTED_IMAGE_INPUT_MIME_TYPES,
                    maxSizeBytes = XQT_BANNER_COMPRESSION.maxSizeBytes,
                    compression = XQT_BANNER_COMPRESSION,
                ),
            avatar =
                ProfileImageSlot(
                    currentImage = avatarUrl.toUiImage(proxy = proxyRef),
                    supportsUpload = true,
                    supportsUrlInput = false,
                    canRemove = false,
                    supportedMimeTypes = XQT_SUPPORTED_IMAGE_INPUT_MIME_TYPES,
                    maxSizeBytes = XQT_AVATAR_COMPRESSION.maxSizeBytes,
                    compression = XQT_AVATAR_COMPRESSION,
                ),
            displayName =
                ProfileTextSlot(
                    value = displayName,
                    maxLength = MAX_DISPLAY_NAME_LENGTH,
                    lengthMode = TextLengthMode.CodePoints,
                    allowBlank = false,
                ),
            bio =
                ProfileTextSlot(
                    value = bio,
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
                                    value = location,
                                    maxLength = MAX_LOCATION_LENGTH,
                                    lengthMode = TextLengthMode.CodePoints,
                                    singleLine = true,
                                    inputKind = AccountEditField.Text.InputKind.Plain,
                                ),
                                AccountEditField.Text(
                                    id = FIELD_URL,
                                    label = UiStrings.AccountEditFieldWebsite.asText(),
                                    value = url,
                                    maxLength = MAX_URL_LENGTH,
                                    lengthMode = TextLengthMode.CodePoints,
                                    singleLine = true,
                                    inputKind = AccountEditField.Text.InputKind.Url,
                                ),
                            ),
                    ),
                    AccountEditSection(
                        id = SECTION_PRIVACY,
                        title = UiStrings.AccountEditSectionPrivacy.asText(),
                        fields =
                            persistentListOf(
                                AccountEditField.Toggle(
                                    id = FIELD_PROTECTED,
                                    label = UiStrings.AccountEditFieldProtected.asText(),
                                    value = isProtected,
                                ),
                            ),
                    ),
                ),
            opaqueState =
                XqtProfileBaseline(
                    displayName = displayName,
                    bio = bio,
                    location = location,
                    url = url,
                    isProtected = isProtected,
                ),
        )
    }

    override suspend fun saveProfile(
        draft: AccountProfileDraft,
        submission: AccountProfileSubmission,
    ) {
        val initial = draft.opaqueState as? XqtProfileBaseline
        val baselineName = draft.displayName?.value ?: initial?.displayName.orEmpty()
        val baselineBio = draft.bio?.value ?: initial?.bio.orEmpty()
        val baselineLocation = draft.textFieldValue(FIELD_LOCATION) ?: initial?.location.orEmpty()
        val baselineUrl = draft.textFieldValue(FIELD_URL) ?: initial?.url.orEmpty()
        val baselineProtected = draft.toggleFieldValue(FIELD_PROTECTED) ?: initial?.isProtected ?: false

        val nameToSend = changedValue(baselineName, submission.displayName)
        if (nameToSend != null) {
            require(nameToSend.isNotBlank()) { "X display name cannot be blank" }
        }
        val descriptionToSend = changedValue(baselineBio, submission.bio)
        val locationToSend = changedValue(baselineLocation, submission.fieldValues.textValue(FIELD_LOCATION))
        val urlToSend = changedValue(baselineUrl, submission.fieldValues.textValue(FIELD_URL))
        val hasProfileTextChanges =
            nameToSend != null || descriptionToSend != null || locationToSend != null || urlToSend != null

        val submittedProtected = submission.fieldValues.toggleValue(FIELD_PROTECTED)
        val protectedToSend = submittedProtected?.takeIf { it != baselineProtected }

        // Prepare (validate & compress) all uploads before executing any HTTP mutation.
        val preparedAvatar =
            (submission.avatar as? ProfileImageChange.Upload)?.let { change ->
                change.file.uploadMedia().prepareProfileImage(imageCompressor, XQT_AVATAR_COMPRESSION)
            }
        val preparedBanner =
            (submission.banner as? ProfileImageChange.Upload)?.let { change ->
                change.file.uploadMedia().prepareProfileImage(imageCompressor, XQT_BANNER_COMPRESSION)
            }

        var anySucceeded = false
        var primaryFailure: Throwable? = null
        try {
            if (hasProfileTextChanges) {
                v11PostApi
                    .postUpdateProfile(
                        name = nameToSend,
                        description = descriptionToSend,
                        location = locationToSend,
                        url = urlToSend,
                        skipStatus = true,
                    ).requireSuccess("update X profile")
                anySucceeded = true
            }

            if (preparedAvatar != null) {
                val base64Avatar = Base64.encode(preparedAvatar.readAllBytes())
                v11PostApi
                    .postUpdateProfileImage(image = base64Avatar)
                    .requireSuccess("update X profile image")
                anySucceeded = true
            }

            if (preparedBanner != null) {
                val base64Banner = Base64.encode(preparedBanner.readAllBytes())
                v11PostApi
                    .postUpdateProfileBanner(banner = base64Banner)
                    .requireSuccess("update X profile banner")
                anySucceeded = true
            } else if (submission.banner is ProfileImageChange.Remove) {
                v11PostApi
                    .postRemoveProfileBanner()
                    .requireSuccess("remove X profile banner")
                anySucceeded = true
            }

            if (protectedToSend != null) {
                v11PostApi
                    .postUpdateAccountSettings(isProtected = protectedToSend)
                    .requireSuccess("update X account settings")
                anySucceeded = true
            }
        } catch (error: Throwable) {
            primaryFailure = error
            throw error
        } finally {
            if (anySucceeded) {
                try {
                    onProfileUpdated()
                } catch (refreshError: Throwable) {
                    if (primaryFailure == null) {
                        throw refreshError
                    }
                    if (refreshError is CancellationException && primaryFailure !is CancellationException) {
                        throw refreshError
                    }
                    if (refreshError !== primaryFailure) {
                        primaryFailure.addSuppressed(refreshError)
                    }
                }
            }
        }
    }

    private fun changedValue(
        baseline: String,
        submitted: String?,
    ): String? = submitted?.takeUnless { it == baseline || (baseline.isEmpty() && it.isBlank()) }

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

    private fun Map<String, AccountEditFieldValue>.textValue(id: String): String? =
        (this[id] as? AccountEditFieldValue.Text)?.value

    private fun Map<String, AccountEditFieldValue>.toggleValue(id: String): Boolean? =
        (this[id] as? AccountEditFieldValue.Toggle)?.value
}

private fun User.expandedProfileUrl(): String {
    val urlEntities = legacy.entities?.url?.urls.orEmpty()
    val matched = urlEntities.firstOrNull { it.url == legacy.url }?.expandedUrl?.takeIf { it.isNotBlank() }
    val first = urlEntities.firstNotNullOfOrNull { it.expandedUrl?.takeIf(String::isNotBlank) }
    return matched ?: first ?: legacy.url.orEmpty()
}

private suspend fun UploadMedia.prepareProfileImage(
    imageCompressor: ImageCompressor,
    compression: ComposeConfig.Media.Compression,
): UploadMedia {
    val normalizedInputMime = mimeType.substringBefore(';').trim().lowercase()
    require(!isVideo && normalizedInputMime in XQT_SUPPORTED_IMAGE_INPUT_MIME_TYPES) {
        "X profile images do not support $mimeType: $name"
    }
    require(size > 0) {
        "X profile images require a non-empty image file: $name"
    }
    return compressImage(imageCompressor, compression).also {
        it.validate("X", acceptedTypes = XQT_PROFILE_IMAGE_MIME_TYPES, maxBytes = compression.maxSizeBytes)
    }
}

private suspend fun UploadMedia.readAllBytes(): ByteArray =
    withContext(PlatformDispatchers.IO) {
        openSource().buffer().use { it.readByteArray() }
    }

private suspend fun Response<*>.requireSuccess(action: String) {
    if (isSuccessful) return
    val detail = extractXqtErrorDetail(this)
    val suffix = if (detail != null) ": $detail" else ""
    error("Could not $action (HTTP $code)$suffix")
}

private suspend fun extractXqtErrorDetail(response: Response<*>): String? {
    val rawText =
        (response.errorBody() as? String)?.takeIf { it.isNotBlank() }
            ?: try {
                response.raw().bodyAsText()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                null
            }?.takeIf { it.isNotBlank() }
            ?: return null
    val parsedMessage =
        runCatching {
            val firstError =
                XQT_JSON
                    .parseToJsonElement(rawText)
                    .jsonObject["errors"]
                    ?.jsonArray
                    ?.firstOrNull()
                    ?.jsonObject
            val message = firstError?.get("message")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            val errorCode = firstError?.get("code")?.jsonPrimitive?.longOrNull
            when {
                message != null && errorCode != null -> "$message (code $errorCode)"
                message != null -> message
                errorCode != null -> "code $errorCode"
                else -> null
            }
        }.getOrNull()
    return parsedMessage ?: rawText.take(200)
}

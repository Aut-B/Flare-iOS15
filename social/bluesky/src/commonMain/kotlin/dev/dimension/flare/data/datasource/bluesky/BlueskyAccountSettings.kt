package dev.dimension.flare.data.datasource.bluesky

import app.bsky.actor.GetProfileQueryParams
import com.atproto.repo.GetRecordQueryParams
import com.atproto.repo.PutRecordRequest
import dev.dimension.flare.common.PlatformDispatchers
import dev.dimension.flare.common.UploadMedia
import dev.dimension.flare.data.datasource.microblog.ComposeConfig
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
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.shared.image.ImageCompressor
import dev.dimension.flare.ui.model.mapper.bskyJson
import dev.dimension.flare.ui.model.toUiImage
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.buffer
import okio.use
import sh.christian.ozone.BlueskyApi
import sh.christian.ozone.api.Cid
import sh.christian.ozone.api.Did
import sh.christian.ozone.api.Nsid
import sh.christian.ozone.api.RKey
import sh.christian.ozone.api.model.Blob
import sh.christian.ozone.api.response.AtpException
import sh.christian.ozone.api.response.AtpResponse

private const val PROFILE_COLLECTION = "app.bsky.actor.profile"
private const val PROFILE_RKEY = "self"
private const val RECORD_NOT_FOUND_ERROR = "RecordNotFound"
private const val INVALID_SWAP_ERROR = "InvalidSwap"
private const val MAX_DISPLAY_NAME_GRAPHEMES = 64
private const val MAX_DESCRIPTION_GRAPHEMES = 256

internal const val BLUESKY_PROFILE_IMAGE_MAX_BYTES = 950L * 1024

internal val BLUESKY_SUPPORTED_IMAGE_INPUT_MIME_TYPES =
    setOf("image/jpeg", "image/png", "image/webp", "image/heic", "image/heif")

private val BLUESKY_UPLOAD_IMAGE_MIME_TYPES =
    setOf("image/jpeg", "image/png")

internal val BLUESKY_PROFILE_IMAGE_COMPRESSION =
    ComposeConfig.Media.Compression(
        maxSizeBytes = BLUESKY_PROFILE_IMAGE_MAX_BYTES,
        maxWidth = 2000,
        maxHeight = 2000,
    )

internal data class BlueskyProfileRecordState(
    val record: JsonObject,
    val existingCid: Cid?,
)

internal class BlueskyAccountSettingsCapability(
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

internal class BlueskyAccountProfileEditor(
    private val accountKey: MicroBlogKey,
    private val getService: suspend () -> BlueskyApi,
    private val imageCompressor: ImageCompressor,
    private val onProfileUpdated: suspend () -> Unit,
) : AccountProfileEditor {
    private data class SavedRevisionLineage(
        val ancestorCids: Set<Cid?>,
        val latestRecord: JsonObject,
        val latestCid: Cid,
    )

    private val revisionMutex = Mutex()
    private val writeMutex = Mutex()
    private var savedLineage: SavedRevisionLineage? = null

    override suspend fun loadDraft(): AccountProfileDraft {
        val service = getService()
        val did = Did(did = accountKey.id)
        val (recordResponse, profile) =
            coroutineScope {
                val recordDeferred =
                    async {
                        service.getRecord(
                            GetRecordQueryParams(
                                repo = did,
                                collection = Nsid(PROFILE_COLLECTION),
                                rkey = RKey(PROFILE_RKEY),
                            ),
                        )
                    }
                val profileDeferred =
                    async {
                        service.getProfile(GetProfileQueryParams(actor = did)).requireOrThrowAtp()
                    }
                val record =
                    when (val response = recordDeferred.await()) {
                        is AtpResponse.Success -> response.response
                        is AtpResponse.Failure -> {
                            if (response.error?.error == RECORD_NOT_FOUND_ERROR) {
                                null
                            } else {
                                throw response.asException()
                            }
                        }
                    }
                record to profileDeferred.await()
            }

        val rawRecord =
            recordResponse?.value?.decodeAs<JsonObject>()
                ?: JsonObject(mapOf("\$type" to JsonPrimitive(PROFILE_COLLECTION)))
        val existingCid = recordResponse?.cid
        revisionMutex.withLock {
            val lineage = savedLineage
            if (lineage != null && existingCid != lineage.latestCid && existingCid !in lineage.ancestorCids) {
                savedLineage = null
            }
        }
        val proxyRef = ProxyRef.forAccount(accountKey)

        return AccountProfileDraft(
            banner =
                ProfileImageSlot(
                    currentImage = profile.banner?.uri.toUiImage(proxy = proxyRef),
                    supportsUpload = true,
                    supportsUrlInput = false,
                    canRemove = true,
                    supportedMimeTypes = BLUESKY_SUPPORTED_IMAGE_INPUT_MIME_TYPES,
                    maxSizeBytes = BLUESKY_PROFILE_IMAGE_MAX_BYTES,
                    compression = BLUESKY_PROFILE_IMAGE_COMPRESSION,
                ),
            avatar =
                ProfileImageSlot(
                    currentImage = profile.avatar?.uri.toUiImage(proxy = proxyRef),
                    supportsUpload = true,
                    supportsUrlInput = false,
                    canRemove = true,
                    supportedMimeTypes = BLUESKY_SUPPORTED_IMAGE_INPUT_MIME_TYPES,
                    maxSizeBytes = BLUESKY_PROFILE_IMAGE_MAX_BYTES,
                    compression = BLUESKY_PROFILE_IMAGE_COMPRESSION,
                ),
            displayName =
                ProfileTextSlot(
                    value = rawRecord["displayName"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    maxLength = MAX_DISPLAY_NAME_GRAPHEMES,
                    lengthMode = TextLengthMode.Graphemes,
                    allowBlank = true,
                ),
            bio =
                ProfileTextSlot(
                    value = rawRecord["description"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                    maxLength = MAX_DESCRIPTION_GRAPHEMES,
                    lengthMode = TextLengthMode.Graphemes,
                    allowBlank = true,
                ),
            revision = existingCid?.cid,
            opaqueState =
                BlueskyProfileRecordState(
                    record = rawRecord,
                    existingCid = existingCid,
                ),
        )
    }

    override suspend fun saveProfile(
        draft: AccountProfileDraft,
        submission: AccountProfileSubmission,
    ) {
        val state =
            checkNotNull(draft.opaqueState as? BlueskyProfileRecordState) {
                "Missing Bluesky profile record state"
            }

        // Validate and compress all uploads before performing any network mutation.
        val preparedAvatar =
            (submission.avatar as? ProfileImageChange.Upload)?.let { change ->
                change.file.uploadMedia().prepareBlueskyProfileImage(imageCompressor)
            }
        val preparedBanner =
            (submission.banner as? ProfileImageChange.Upload)?.let { change ->
                change.file.uploadMedia().prepareBlueskyProfileImage(imageCompressor)
            }

        val service = getService()
        val uploadedAvatar = preparedAvatar?.let { uploadBlobJson(service, it) }
        val uploadedBanner = preparedBanner?.let { uploadBlobJson(service, it) }

        val didWrite =
            writeMutex.withLock {
                val (baseRecord, swapCid, reconciled) =
                    revisionMutex.withLock {
                        val lineage = savedLineage
                        if (lineage != null && state.existingCid != lineage.latestCid && state.existingCid in lineage.ancestorCids) {
                            Triple(lineage.latestRecord, lineage.latestCid, true)
                        } else {
                            Triple(state.record, state.existingCid, false)
                        }
                    }

                val updatedRecord =
                    mergeProfileRecord(
                        base = baseRecord,
                        draft = draft,
                        submission = submission,
                        reconciled = reconciled,
                        uploadedAvatar = uploadedAvatar,
                        uploadedBanner = uploadedBanner,
                    )
                if (swapCid != null && updatedRecord == baseRecord) {
                    return@withLock false
                }

                val response =
                    try {
                        service
                            .putRecord(
                                PutRecordRequest(
                                    repo = Did(did = accountKey.id),
                                    collection = Nsid(PROFILE_COLLECTION),
                                    rkey = RKey(PROFILE_RKEY),
                                    record = updatedRecord.bskyJson(),
                                    swapRecord = swapCid,
                                ),
                            ).requireOrThrowAtp()
                    } catch (error: AtpException) {
                        if (error.error?.error == INVALID_SWAP_ERROR) {
                            revisionMutex.withLock {
                                if (savedLineage?.latestCid == swapCid) {
                                    savedLineage = null
                                }
                            }
                        }
                        throw error
                    }

                revisionMutex.withLock {
                    val previous = savedLineage
                    val nextAncestors =
                        if (previous != null && previous.latestCid == swapCid) {
                            (previous.ancestorCids + swapCid) - response.cid
                        } else {
                            setOf(swapCid) - response.cid
                        }
                    savedLineage =
                        SavedRevisionLineage(
                            ancestorCids = nextAncestors,
                            latestRecord = updatedRecord,
                            latestCid = response.cid,
                        )
                }
                true
            }
        if (didWrite) {
            onProfileUpdated()
        }
    }

    private suspend fun uploadBlobJson(
        service: BlueskyApi,
        media: UploadMedia,
    ): JsonObject {
        val bytes =
            withContext(PlatformDispatchers.IO) {
                media.openSource().buffer().use { it.readByteArray() }
            }
        val blob = service.uploadBlob(bytes).requireOrThrowAtp().blob
        return blob.toProfileRecordBlobJson()
    }

    private fun mergeProfileRecord(
        base: JsonObject,
        draft: AccountProfileDraft,
        submission: AccountProfileSubmission,
        reconciled: Boolean,
        uploadedAvatar: JsonObject?,
        uploadedBanner: JsonObject?,
    ): JsonObject =
        JsonObject(
            base.toMutableMap().apply {
                put("\$type", JsonPrimitive(PROFILE_COLLECTION))
                submission.displayName?.let { displayName ->
                    val draftDisplayName = draft.displayName
                    if (!reconciled || draftDisplayName == null || displayName != draftDisplayName.value) {
                        if (displayName.isBlank()) {
                            remove("displayName")
                        } else {
                            put("displayName", JsonPrimitive(displayName))
                        }
                    }
                }
                submission.bio?.let { bio ->
                    val draftBio = draft.bio
                    if (!reconciled || draftBio == null || bio != draftBio.value) {
                        if (bio.isBlank()) {
                            remove("description")
                        } else {
                            put("description", JsonPrimitive(bio))
                        }
                    }
                }
                when (submission.avatar) {
                    is ProfileImageChange.Upload -> put("avatar", requireNotNull(uploadedAvatar))
                    ProfileImageChange.Remove -> remove("avatar")
                    ProfileImageChange.Unchanged, is ProfileImageChange.SetUrl -> Unit
                }
                when (submission.banner) {
                    is ProfileImageChange.Upload -> put("banner", requireNotNull(uploadedBanner))
                    ProfileImageChange.Remove -> remove("banner")
                    ProfileImageChange.Unchanged, is ProfileImageChange.SetUrl -> Unit
                }
            },
        )
}

internal suspend fun UploadMedia.prepareBlueskyProfileImage(imageCompressor: ImageCompressor): UploadMedia {
    val normalizedInputMime = mimeType.substringBefore(';').trim().lowercase()
    require(!isVideo && !isGif && normalizedInputMime in BLUESKY_SUPPORTED_IMAGE_INPUT_MIME_TYPES) {
        "Bluesky profile images do not support $mimeType: $name"
    }
    require(size > 0) { "Bluesky profile images require a non-empty image file: $name" }
    return compressImage(imageCompressor, BLUESKY_PROFILE_IMAGE_COMPRESSION).also { compressed ->
        val compressedMime = compressed.mimeType.substringBefore(';').trim().lowercase()
        require(!compressed.isGif && !compressedMime.equals("image/gif", ignoreCase = true) && compressedMime in BLUESKY_UPLOAD_IMAGE_MIME_TYPES) {
            "Bluesky profile images must be JPEG or PNG after compression, got ${compressed.mimeType}: ${compressed.name}"
        }
        compressed.validate(
            platform = "Bluesky",
            acceptedTypes = BLUESKY_UPLOAD_IMAGE_MIME_TYPES,
            maxBytes = BLUESKY_PROFILE_IMAGE_MAX_BYTES,
        )
    }
}

internal fun Blob.toProfileRecordBlobJson(): JsonObject =
    bskyJson.encodeToJsonElement(Blob.serializer(), this).jsonObject

private fun <T : Any> AtpResponse<T>.requireOrThrowAtp(): T =
    when (this) {
        is AtpResponse.Success -> response
        is AtpResponse.Failure -> throw asException()
    }

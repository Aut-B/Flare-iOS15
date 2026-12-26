package dev.dimension.flare.data.datasource.nostr

import dev.dimension.flare.common.FileItem
import dev.dimension.flare.common.FileType
import dev.dimension.flare.common.JSON
import dev.dimension.flare.common.SwitchingServiceManager
import dev.dimension.flare.data.datasource.microblog.account.AccountProfileSubmission
import dev.dimension.flare.data.datasource.microblog.account.ProfileImageChange
import dev.dimension.flare.data.network.nostr.NostrService
import dev.dimension.flare.data.network.nostr.QuartzTestRelays
import dev.dimension.flare.data.network.nostr.UnsupportedAmberSignerBridge
import dev.dimension.flare.data.network.nostr.nostrTestEvent
import dev.dimension.flare.data.network.nostr.nostrTestRelayInfoClient
import dev.dimension.flare.data.network.nostr.nostrTestSigner
import dev.dimension.flare.data.network.nostr.parseNostrEventJson
import dev.dimension.flare.data.network.nostr.rustNostrKeyFixtures
import dev.dimension.flare.data.network.nullableFallbackJson
import dev.dimension.flare.data.platform.NostrCredential
import dev.dimension.flare.data.platform.NostrSignerCredential
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.shared.image.ImageCompressor
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiTimelineV2
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.HashingSink
import okio.blackholeSink
import okio.buffer
import okio.use
import java.io.File
import java.nio.file.Files
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class NostrAccountProfileEditorUploadJvmTest {
    private val signer = nostrTestSigner()
    private val accountKey = MicroBlogKey(signer.pubKey, "nostr")
    private val pngHeader = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)
    private val credential =
        NostrCredential(
            pubkeyHex = accountKey.id,
            signer =
                NostrSignerCredential.LocalKey(
                    rustNostrKeyFixtures
                        .first()
                        .getValue("nsec")
                        .jsonPrimitive.content,
                ),
            mediaServerUrl = "https://blossom.example/api/",
        )

    @Test
    fun saveProfileCompressesUploadsAvatarAndBannerViaBlossomPreservesUnknownKeysAcrossSaves() =
        runTest {
            val avatarFile = createTempFile("avatar-", ".png", pngHeader + byteArrayOf(1, 2, 3))
            val bannerFile = createTempFile("banner-", ".png", pngHeader + byteArrayOf(4, 5, 6))
            val compressedAvatar = pngHeader + byteArrayOf(10, 11, 12, 13)
            val compressedBanner = pngHeader + byteArrayOf(20, 21, 22, 23, 24)
            val compressorCalls = mutableListOf<Pair<Long, Pair<Int, Int>>>()
            val compressor =
                object : ImageCompressor {
                    override suspend fun compress(
                        imageBytes: ByteArray,
                        maxSize: Long,
                        maxDimensions: Pair<Int, Int>,
                    ): ByteArray {
                        compressorCalls += maxSize to maxDimensions
                        return if (imageBytes.contentEquals(avatarFile.readBytes())) {
                            compressedAvatar
                        } else {
                            compressedBanner
                        }
                    }
                }

            val uploadedBytes = mutableListOf<ByteArray>()
            var uploadCount = 0
            val blossomEngine =
                MockEngine { request ->
                    uploadCount++
                    assertEquals(HttpMethod.Put, request.method)
                    assertEquals("https://blossom.example/api/upload", request.url.toString())
                    val body = request.body.toByteArray()
                    uploadedBytes += body
                    val sha256 = sha256Hex(body)
                    val authHeader = assertNotNull(request.headers[HttpHeaders.Authorization])
                    assertTrue(authHeader.startsWith("Nostr "))
                    val authEvent = parseNostrEventJson(Base64.decode(authHeader.removePrefix("Nostr ")).decodeToString())
                    assertTrue(authEvent.verify())
                    assertEquals(24242, authEvent.kind)
                    assertEquals(accountKey.id, authEvent.pubKey)
                    assertEquals(sha256, authEvent.tags.first { it[0] == "x" }[1])
                    val url =
                        if (uploadCount == 1) {
                            "https://cdn.blossom.example/new-avatar.png"
                        } else {
                            "https://cdn.blossom.example/new-banner.png"
                        }
                    respond(
                        """{"url":"$url","sha256":"$sha256","size":${body.size},"type":"image/png"}""",
                        HttpStatusCode.Created,
                        headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }

            HttpClient(blossomEngine) {
                install(ContentNegotiation) { nullableFallbackJson(JSON) }
                expectSuccess = false
            }.use { blossomHttp ->
                QuartzTestRelays(this).use { network ->
                    network.storedEvents +=
                        nostrTestEvent(
                            content =
                                """{"name":"alice","display_name":"Alice","about":"old bio","picture":"https://old/a.png","banner":"https://old/b.png","lud06":"lnurl1abc","custom_app_flag":42}""",
                            kind = 0,
                            time = 100,
                        )
                    val credentials = MutableStateFlow(credential.copy(relays = network.relays.map { it.url }))
                    val service =
                        NostrService(
                            cache = emptyCache,
                            accountKey = accountKey,
                            credential = credentials.value,
                            amberSignerBridge = UnsupportedAmberSignerBridge("Unavailable"),
                            initialRelays = credentials.value.relays,
                            suppliedClient = network.client,
                            relayInfoClient = nostrTestRelayInfoClient(),
                            suppliedBlossomClient = blossomHttp,
                        )
                    val manager = SwitchingServiceManager(credentials, backgroundScope) { service }
                    val updatedProfiles = mutableListOf<UiProfile>()
                    val editor =
                        NostrAccountProfileEditor(
                            accountKey = accountKey,
                            credentialFlow = credentials,
                            serviceManager = manager,
                            imageCompressor = compressor,
                            onProfileUpdated = { updatedProfiles += it },
                        )

                    val draft = editor.loadDraft()
                    editor.saveProfile(
                        draft = draft,
                        submission =
                            AccountProfileSubmission(
                                displayName = "Alice New",
                                avatar = ProfileImageChange.Upload(fileItem(avatarFile, "image/png")),
                                banner = ProfileImageChange.Upload(fileItem(bannerFile, "image/png")),
                            ),
                    )

                    assertEquals(
                        listOf(
                            NOSTR_PROFILE_IMAGE_MAX_BYTES to (1024 to 1024),
                            NOSTR_PROFILE_IMAGE_MAX_BYTES to (2048 to 1024),
                        ),
                        compressorCalls,
                    )
                    assertEquals(2, uploadedBytes.size)
                    assertContentEquals(compressedAvatar, uploadedBytes[0])
                    assertContentEquals(compressedBanner, uploadedBytes[1])

                    val firstKind0 = network.published.filter { it.kind == 0 }.distinctBy { it.id }.single()
                    assertTrue(firstKind0.verify())
                    val firstJson = JSON.parseToJsonElement(firstKind0.content).jsonObject
                    assertEquals("https://cdn.blossom.example/new-avatar.png", firstJson["picture"]?.jsonPrimitive?.content)
                    assertEquals("https://cdn.blossom.example/new-banner.png", firstJson["banner"]?.jsonPrimitive?.content)
                    assertEquals("Alice New", firstJson["display_name"]?.jsonPrimitive?.content)
                    assertEquals("lnurl1abc", firstJson["lud06"]?.jsonPrimitive?.content)
                    assertEquals(42, firstJson["custom_app_flag"]?.jsonPrimitive?.int)

                    val updatedProfile = updatedProfiles.single()
                    assertEquals("https://cdn.blossom.example/new-avatar.png", updatedProfile.avatar?.url)
                    assertEquals("https://cdn.blossom.example/new-banner.png", updatedProfile.banner?.url)

                    // Second save touching only bio must NOT revert uploaded avatar/banner URLs
                    editor.saveProfile(
                        draft = draft,
                        submission =
                            AccountProfileSubmission(
                                displayName = "Alice New",
                                bio = "updated bio",
                                avatar = ProfileImageChange.Unchanged,
                                banner = ProfileImageChange.Unchanged,
                            ),
                    )
                    val secondKind0 = network.published.filter { it.kind == 0 }.distinctBy { it.id }.last()
                    val secondJson = JSON.parseToJsonElement(secondKind0.content).jsonObject
                    assertEquals("updated bio", secondJson["about"]?.jsonPrimitive?.content)
                    assertEquals("https://cdn.blossom.example/new-avatar.png", secondJson["picture"]?.jsonPrimitive?.content)
                    assertEquals("https://cdn.blossom.example/new-banner.png", secondJson["banner"]?.jsonPrimitive?.content)
                    assertEquals("lnurl1abc", secondJson["lud06"]?.jsonPrimitive?.content)
                    assertEquals(42, secondJson["custom_app_flag"]?.jsonPrimitive?.int)
                }
            }
        }

    @Test
    fun saveProfileRejectsInvalidUploadBeforeAnyHttpUploadOrRelayPublish() =
        runTest {
            val badFile = createTempFile("clip-", ".mp4", "not-an-image".encodeToByteArray())
            val goodFile = createTempFile("banner-", ".png", pngHeader + byteArrayOf(4, 5, 6))
            var uploadCount = 0
            val blossomEngine =
                MockEngine {
                    uploadCount++
                    error("Must not upload when any file fails local validation")
                }
            HttpClient(blossomEngine) {
                install(ContentNegotiation) { nullableFallbackJson(JSON) }
                expectSuccess = false
            }.use { blossomHttp ->
                QuartzTestRelays(this).use { network ->
                    network.storedEvents += nostrTestEvent(content = """{"name":"alice"}""", kind = 0, time = 100)
                    val credentials = MutableStateFlow(credential.copy(relays = network.relays.map { it.url }))
                    val service =
                        NostrService(
                            cache = emptyCache,
                            accountKey = accountKey,
                            credential = credentials.value,
                            amberSignerBridge = UnsupportedAmberSignerBridge("Unavailable"),
                            initialRelays = credentials.value.relays,
                            suppliedClient = network.client,
                            relayInfoClient = nostrTestRelayInfoClient(),
                            suppliedBlossomClient = blossomHttp,
                        )
                    val manager = SwitchingServiceManager(credentials, backgroundScope) { service }
                    val editor =
                        NostrAccountProfileEditor(
                            accountKey = accountKey,
                            credentialFlow = credentials,
                            serviceManager = manager,
                            imageCompressor = PassthroughImageCompressor,
                            onProfileUpdated = { error("Must not update profile on invalid upload") },
                        )
                    val draft = editor.loadDraft()
                    assertFailsWith<IllegalArgumentException> {
                        editor.saveProfile(
                            draft = draft,
                            submission =
                                AccountProfileSubmission(
                                    avatar = ProfileImageChange.Upload(fileItem(badFile, "video/mp4")),
                                    banner = ProfileImageChange.Upload(fileItem(goodFile, "image/png")),
                                ),
                        )
                    }
                    assertEquals(0, uploadCount)
                    assertTrue(network.published.isEmpty())
                }
            }
        }

    @Test
    fun saveProfileRejectsInvalidBlossomReturnedUrlWithoutPublishingKind0() =
        runTest {
            val avatarFile = createTempFile("avatar-", ".png", pngHeader + byteArrayOf(1, 2, 3))
            val blossomEngine =
                MockEngine {
                    respond(
                        """{"url":"javascript:alert(1)","sha256":"abc","size":11,"type":"image/png"}""",
                        HttpStatusCode.Created,
                        headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                }
            HttpClient(blossomEngine) {
                install(ContentNegotiation) { nullableFallbackJson(JSON) }
                expectSuccess = false
            }.use { blossomHttp ->
                QuartzTestRelays(this).use { network ->
                    network.storedEvents += nostrTestEvent(content = """{"name":"alice"}""", kind = 0, time = 100)
                    val credentials = MutableStateFlow(credential.copy(relays = network.relays.map { it.url }))
                    val service =
                        NostrService(
                            cache = emptyCache,
                            accountKey = accountKey,
                            credential = credentials.value,
                            amberSignerBridge = UnsupportedAmberSignerBridge("Unavailable"),
                            initialRelays = credentials.value.relays,
                            suppliedClient = network.client,
                            relayInfoClient = nostrTestRelayInfoClient(),
                            suppliedBlossomClient = blossomHttp,
                        )
                    val manager = SwitchingServiceManager(credentials, backgroundScope) { service }
                    val editor =
                        NostrAccountProfileEditor(
                            accountKey = accountKey,
                            credentialFlow = credentials,
                            serviceManager = manager,
                            imageCompressor = PassthroughImageCompressor,
                            onProfileUpdated = { error("Must not update profile on bad Blossom URL") },
                        )
                    val draft = editor.loadDraft()
                    assertFailsWith<IllegalArgumentException> {
                        editor.saveProfile(
                            draft = draft,
                            submission = AccountProfileSubmission(avatar = ProfileImageChange.Upload(fileItem(avatarFile, "image/png"))),
                        )
                    }
                    assertTrue(network.published.isEmpty())
                }
            }
        }

    private fun sha256Hex(bytes: ByteArray): String =
        HashingSink.sha256(blackholeSink()).let { hash ->
            hash.buffer().use { sink -> sink.write(bytes) }
            hash.hash.hex()
        }

    private fun createTempFile(
        prefix: String,
        suffix: String,
        bytes: ByteArray,
    ): File =
        Files.createTempFile(prefix, suffix).toFile().apply {
            deleteOnExit()
            writeBytes(bytes)
        }

    private fun fileItem(
        file: File,
        mimeType: String,
    ): FileItem =
        FileItem(
            file = file,
            name = file.name,
            type = if (mimeType.startsWith("video/")) FileType.Video else FileType.Image,
            mimeType = mimeType,
        )

    private val emptyCache: NostrCache =
        object : NostrCache {
            override suspend fun getProfiles(pubKeys: List<String>): Map<String, UiProfile> = emptyMap()

            override suspend fun getPost(
                accountKey: MicroBlogKey,
                statusKey: MicroBlogKey,
            ): UiTimelineV2.Post? = null
        }

    private object PassthroughImageCompressor : ImageCompressor {
        override suspend fun compress(
            imageBytes: ByteArray,
            maxSize: Long,
            maxDimensions: Pair<Int, Int>,
        ): ByteArray = imageBytes
    }
}

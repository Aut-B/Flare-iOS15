package dev.dimension.flare.feature.plugin.adapter

import dev.dimension.flare.common.FileItem
import dev.dimension.flare.data.datasource.microblog.account.AccountEditField
import dev.dimension.flare.data.datasource.microblog.account.AccountEditFieldValue
import dev.dimension.flare.data.datasource.microblog.account.AccountProfileSubmission
import dev.dimension.flare.data.datasource.microblog.account.AccountSettingDestination
import dev.dimension.flare.data.datasource.microblog.account.AccountSettingEntry
import dev.dimension.flare.data.datasource.microblog.account.AccountSettingsAvailability
import dev.dimension.flare.data.datasource.microblog.account.ProfileImageChange
import dev.dimension.flare.feature.plugin.abi.PluginAbiV1.Capabilities
import dev.dimension.flare.feature.plugin.abi.PluginJsonV1
import dev.dimension.flare.feature.plugin.host.PluginHttpTransport
import dev.dimension.flare.feature.plugin.host.PluginTransportBodyV1
import dev.dimension.flare.feature.plugin.host.PluginTransportMultipartPartV1
import dev.dimension.flare.feature.plugin.host.PluginTransportRequestV1
import dev.dimension.flare.feature.plugin.host.PluginTransportResponseV1
import dev.dimension.flare.feature.plugin.host.accountHost
import dev.dimension.flare.feature.plugin.installer.PluginInstaller
import dev.dimension.flare.feature.plugin.installer.TestFppFactory
import dev.dimension.flare.feature.plugin.lifecycle.PluginStateStore
import dev.dimension.flare.feature.plugin.lifecycle.RunningPluginV1
import dev.dimension.flare.feature.plugin.manifest.PluginManifestV1
import dev.dimension.flare.feature.plugin.manifest.validate
import dev.dimension.flare.feature.plugin.runtime.PluginRuntimePool
import dev.dimension.flare.feature.plugin.runtime.PluginRuntimeUnavailableException
import dev.dimension.flare.feature.plugin.wire.EntityKeyV1
import dev.dimension.flare.feature.plugin.wire.EntityRequestV1
import dev.dimension.flare.feature.plugin.wire.PluginAccountCredentialV1
import dev.dimension.flare.feature.plugin.wire.ProfileV1
import dev.dimension.flare.feature.plugin.wire.requireValid
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.model.PlatformDataSourceContext
import dev.dimension.flare.ui.model.UiIcon
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiText
import io.ktor.http.Url
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toOkioPath
import okio.SYSTEM
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PluginAccountEditIntegrationTest {
    private val fileSystem = FileSystem.SYSTEM
    private lateinit var root: Path
    private lateinit var transport: RecordingTransport
    private lateinit var runtimePool: PluginRuntimePool
    private lateinit var scope: CoroutineScope

    @BeforeTest
    fun setUp() {
        root = Files.createTempDirectory("plugin-account-edit-test").toOkioPath()
        transport = RecordingTransport()
        runtimePool = PluginRuntimePool(fileSystem, transport)
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }

    @AfterTest
    fun tearDown() =
        runBlocking {
            scope.cancel()
            runtimePool.close()
            fileSystem.deleteRecursively(root, mustExist = false)
        }

    @Test
    fun manifestRejectsAccountEditOnApiV1AndWithoutProfileCapability() {
        val apiV1 =
            PluginJsonV1.decodeFromString<PluginManifestV1>(
                manifestJson(apiVersion = 1, includeProfile = true),
            )
        val v1Validation = apiV1.validate()
        assertFalse(v1Validation.isValid)
        assertTrue(v1Validation.errors.any { it.code == "capability.version" })

        val missingProfile =
            PluginJsonV1.decodeFromString<PluginManifestV1>(
                manifestJson(apiVersion = 2, includeProfile = false),
            )
        val profileValidation = missingProfile.validate()
        assertFalse(profileValidation.isValid)
        assertTrue(profileValidation.errors.any { it.code == "accountEdit.profile" })

        val valid =
            PluginJsonV1.decodeFromString<PluginManifestV1>(
                manifestJson(apiVersion = 2, includeProfile = true),
            )
        assertTrue(valid.validate().isValid)
    }

    @Test
    fun existingAccountDoesNotInheritAccountEditUntilNegotiatedAndAvailabilityDoesNotBootJs() =
        runBlocking {
            val diagnosticCount = AtomicInteger(0)
            val plugin =
                install(
                    manifest = manifestJson(apiVersion = 2, includeProfile = true, includeSettings = false),
                    script = scriptJs(),
                    diagnostic = { _, _ -> diagnosticCount.incrementAndGet() },
                )
            val oldCredential =
                accountCredential(
                    plugin = plugin,
                    manifestCapabilities =
                        mapOf(
                            Capabilities.TIMELINE to setOf("page"),
                            Capabilities.PROFILE to setOf("byId", "byHandle"),
                        ),
                    negotiatedCapabilities =
                        mapOf(
                            Capabilities.TIMELINE to setOf("page"),
                            Capabilities.PROFILE to setOf("byId", "byHandle"),
                        ),
                    capabilitiesPackageHash = "a".repeat(64),
                )
            val context = TestContext(oldCredential)
            assertFalse(Capabilities.ACCOUNT_EDIT in oldCredential.effectiveCapabilities(plugin))

            val beforeSource = PluginDataSourceV1.authenticated(plugin, runtimePool, context, emptyMap(), null, scope)
            assertNull(beforeSource.capabilitySet.accountSettings)
            assertEquals(0, diagnosticCount.get())
            assertTrue(runtimePool.holderKeys().isEmpty())
            assertTrue(transport.requests.isEmpty())

            val refresher = PluginAccountCapabilitiesV1(plugin, runtimePool, scope)
            assertTrue(refresher.refresh(context))
            assertTrue(Capabilities.ACCOUNT_EDIT in context.value.value.effectiveCapabilities(plugin))

            diagnosticCount.set(0)
            runtimePool.closeIdle()
            val afterSource = PluginDataSourceV1.authenticated(plugin, runtimePool, context, emptyMap(), null, scope)
            val settings = assertNotNull(afterSource.capabilitySet.accountSettings)
            assertEquals(
                AccountSettingsAvailability(canEditProfile = true, hasAccountSettings = false),
                settings.availability.first(),
            )
            assertTrue(settings.settingEntries.first().isEmpty())
            assertEquals(0, diagnosticCount.get())
            assertTrue(runtimePool.holderKeys().isEmpty())
        }

    @Test
    fun loadsLocalizedDraftValidatesUploadAndUpdatesOrRefreshesUserCache() =
        runBlocking {
            val plugin =
                install(
                    manifest = manifestJson(apiVersion = 2, includeProfile = true, includeSettings = false),
                    script = scriptJs(),
                )
            val credential =
                accountCredential(
                    plugin = plugin,
                    manifestCapabilities =
                        mapOf(
                            Capabilities.TIMELINE to setOf("page"),
                            Capabilities.PROFILE to setOf("byId", "byHandle"),
                            Capabilities.ACCOUNT_EDIT to setOf("load", "update"),
                        ),
                    negotiatedCapabilities =
                        mapOf(
                            Capabilities.TIMELINE to setOf("page"),
                            Capabilities.PROFILE to setOf("byId", "byHandle"),
                            Capabilities.ACCOUNT_EDIT to setOf("load", "update"),
                        ),
                    capabilitiesPackageHash = plugin.installed.packageHash,
                )
            val context = TestContext(credential)
            val updatedProfiles = mutableListOf<UiProfile>()
            val refreshedProfiles = mutableListOf<UiProfile>()
            val settings = createSettings(plugin, context, supportsPluginSettingsPage = false, updatedProfiles, refreshedProfiles)
            val editor = assertNotNull(settings.profileEditor)

            val draft = editor.loadDraft()
            assertEquals("rev-1", draft.revision)
            assertEquals("Alice", draft.displayName?.value)
            assertEquals("Bio text", draft.bio?.value)
            assertTrue(assertNotNull(draft.avatar).requireHttpsUrl)
            assertNull(draft.banner)
            assertEquals(1, draft.sections.size)
            assertEquals(
                UiText.ExternalRef(PLUGIN_ID, "edit.section.profile", "Profile"),
                draft.sections.single().title,
            )
            assertEquals(4, draft.sections.single().fields.size)
            assertIs<AccountEditField.Text>(draft.sections.single().fields[0])
            assertIs<AccountEditField.Toggle>(draft.sections.single().fields[1])
            assertIs<AccountEditField.KeyValueList>(draft.sections.single().fields[2])
            assertIs<AccountEditField.SingleSelect>(draft.sections.single().fields[3])
            val link = assertIs<AccountSettingEntry.Navigation>(draft.dynamicSettingEntries.single())
            assertEquals(UiIcon.Settings, link.icon)
            assertEquals(UiText.ExternalRef(PLUGIN_ID, "edit.link.security", "Security"), link.title)
            assertEquals(
                AccountSettingDestination.ExternalUrl("https://plugin.example/settings#security"),
                link.destination,
            )

            // Reject oversized image without calling JS or re-encoding
            val oversizedFile = File(root.toFile(), "large.png").apply { writeBytes(ByteArray(200) { 1 }) }
            val requestsBefore = transport.requests.size
            assertFailsWith<IllegalArgumentException> {
                editor.saveProfile(
                    draft,
                    AccountProfileSubmission(
                        avatar = ProfileImageChange.Upload(FileItem(oversizedFile, name = "large.png", mimeType = "image/png")),
                        displayName = "Alice",
                        bio = "Bio text",
                        fieldValues = defaultFieldValues(),
                    ),
                )
            }
            assertEquals(requestsBefore, transport.requests.size)

            // Reject disallowed MIME type
            val gifFile = File(root.toFile(), "avatar.gif").apply { writeBytes(ByteArray(16) { 2 }) }
            assertFailsWith<IllegalArgumentException> {
                editor.saveProfile(
                    draft,
                    AccountProfileSubmission(
                        avatar = ProfileImageChange.Upload(FileItem(gifFile, name = "avatar.gif", mimeType = "image/gif")),
                        displayName = "Alice",
                        bio = "Bio text",
                        fieldValues = defaultFieldValues(),
                    ),
                )
            }
            assertEquals(requestsBefore, transport.requests.size)

            // Valid raw upload passes raw PluginAsset bytes via handle "avatar" and updates user cache from returned ProfileV1
            val rawBytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3, 4)
            val validFile = File(root.toFile(), "avatar.png").apply { writeBytes(rawBytes) }
            editor.saveProfile(
                draft,
                AccountProfileSubmission(
                    avatar = ProfileImageChange.Upload(FileItem(validFile, name = "avatar.png", mimeType = "image/png")),
                    displayName = "Alice Updated",
                    bio = "New bio",
                    fieldValues =
                        mapOf(
                            "website" to AccountEditFieldValue.Text("https://example.org"),
                            "locked" to AccountEditFieldValue.Toggle(true),
                            "meta" to
                                AccountEditFieldValue.KeyValueList(
                                    listOf(AccountEditField.KeyValueList.Entry("Role", "Owner")),
                                ),
                            "privacy" to AccountEditFieldValue.SingleSelect("private"),
                        ),
                ),
            )
            val updateRequest = transport.requests.first { it.url.endsWith("/account/update") }
            val updateJson = PluginJsonV1.parseToJsonElement(assertIs<PluginTransportBodyV1.Text>(updateRequest.body).value).jsonObject
            assertEquals("rev-1", updateJson.getValue("revision").jsonPrimitive.content)
            assertEquals("Alice Updated", updateJson.getValue("displayName").jsonPrimitive.content)
            assertEquals("New bio", updateJson.getValue("bio").jsonPrimitive.content)
            assertEquals(
                "avatar",
                updateJson
                    .getValue("avatar")
                    .jsonObject
                    .getValue("asset")
                    .jsonObject
                    .getValue("handle")
                    .jsonPrimitive.content,
            )
            assertEquals(
                "text",
                updateJson
                    .getValue("values")
                    .jsonObject
                    .getValue("website")
                    .jsonObject
                    .getValue("type")
                    .jsonPrimitive.content,
            )
            assertEquals(
                "toggle",
                updateJson
                    .getValue("values")
                    .jsonObject
                    .getValue("locked")
                    .jsonObject
                    .getValue("type")
                    .jsonPrimitive.content,
            )
            assertEquals(
                "keyValueList",
                updateJson
                    .getValue("values")
                    .jsonObject
                    .getValue("meta")
                    .jsonObject
                    .getValue("type")
                    .jsonPrimitive.content,
            )
            assertEquals(
                "singleSelect",
                updateJson
                    .getValue("values")
                    .jsonObject
                    .getValue("privacy")
                    .jsonObject
                    .getValue("type")
                    .jsonPrimitive.content,
            )
            val uploadRequest = transport.requests.first { it.url.endsWith("/media") }
            val multipart = assertIs<PluginTransportBodyV1.Multipart>(uploadRequest.body)
            val assetBytes =
                multipart.parts.single().let { part ->
                    val buffer = okio.Buffer()
                    assertIs<PluginTransportMultipartPartV1.Asset>(part).value.openSource().use { src ->
                        while (src.read(buffer, 8192) != -1L) {
                            // drain source into buffer
                        }
                    }
                    buffer.readByteArray()
                }
            assertContentEquals(rawBytes, assetBytes)
            assertEquals(1, updatedProfiles.size)
            assertEquals("Alice Updated", updatedProfiles.single().name.raw)
            assertEquals(0, refreshedProfiles.size)

            // When update returns { profile: null }, adapter refreshes profile.byId
            editor.saveProfile(
                draft.copy(revision = "return-null"),
                AccountProfileSubmission(
                    displayName = "Alice Refreshed",
                    bio = "Bio text",
                    fieldValues = defaultFieldValues(),
                ),
            )
            assertEquals(1, refreshedProfiles.size)
            assertEquals("From byId", refreshedProfiles.single().name.raw)

            // Rejects mismatched profile identity returned from update without overwriting cache
            assertFailsWith<IllegalArgumentException> {
                editor.saveProfile(
                    draft.copy(revision = "mismatch"),
                    AccountProfileSubmission(
                        displayName = "Alice",
                        bio = "Bio text",
                        fieldValues = defaultFieldValues(),
                    ),
                )
            }
            assertEquals(1, updatedProfiles.size)
        }

    @Test
    fun pluginSettingsPageEntryRespectsSupportsPluginSettingsPageFlag() =
        runBlocking {
            val plugin =
                install(
                    manifest = manifestJson(apiVersion = 2, includeProfile = true, includeSettings = true),
                    script = scriptJs(),
                    extraEntries = mapOf("settings/index.html" to "<!doctype html><title>Settings</title>".encodeToByteArray()),
                )
            val credential =
                accountCredential(
                    plugin = plugin,
                    manifestCapabilities =
                        mapOf(
                            Capabilities.TIMELINE to setOf("page"),
                            Capabilities.PROFILE to setOf("byId", "byHandle"),
                        ),
                    negotiatedCapabilities =
                        mapOf(
                            Capabilities.TIMELINE to setOf("page"),
                            Capabilities.PROFILE to setOf("byId", "byHandle"),
                        ),
                    capabilitiesPackageHash = plugin.installed.packageHash,
                )
            val context = TestContext(credential)

            val supported = createSettings(plugin, context, supportsPluginSettingsPage = true, mutableListOf(), mutableListOf())
            assertEquals(
                AccountSettingsAvailability(canEditProfile = false, hasAccountSettings = true),
                supported.availability.first(),
            )
            assertNull(supported.profileEditor)
            val entry = assertIs<AccountSettingEntry.Navigation>(supported.settingEntries.first().single())
            assertEquals(UiIcon.Settings, entry.icon)
            assertEquals(
                AccountSettingDestination.PluginSettingsPage(PLUGIN_ID, UiText.Raw("Account Edit Test")),
                entry.destination,
            )

            val unsupported = createSettings(plugin, context, supportsPluginSettingsPage = false, mutableListOf(), mutableListOf())
            assertEquals(
                AccountSettingsAvailability(canEditProfile = false, hasAccountSettings = false),
                unsupported.availability.first(),
            )
            assertTrue(unsupported.settingEntries.first().isEmpty())

            // Guest dataSource never exposes accountSettings
            val guestManifest =
                manifestJson(apiVersion = 2, includeProfile = true, includeSettings = true, guestEnabled = true)
            val guestPlugin =
                install(
                    manifest = guestManifest,
                    script = scriptJs(),
                    extraEntries = mapOf("settings/index.html" to "<!doctype html><title>Settings</title>".encodeToByteArray()),
                )
            val guest = PluginDataSourceV1.guest(guestPlugin, runtimePool, ORIGIN, "en", emptyMap(), null)
            assertNull(guest.capabilitySet.accountSettings)
        }

    @Test
    fun rejectsRemoteAvatarWhenMediaNetworkIsDisabled() =
        runBlocking<Unit> {
            val plugin =
                install(
                    manifest = manifestJson(apiVersion = 2, includeProfile = true, mediaNetwork = false),
                    script = scriptJs(returnRemoteAvatar = true),
                )
            val credential =
                accountCredential(
                    plugin = plugin,
                    manifestCapabilities =
                        mapOf(
                            Capabilities.TIMELINE to setOf("page"),
                            Capabilities.PROFILE to setOf("byId", "byHandle"),
                            Capabilities.ACCOUNT_EDIT to setOf("load", "update"),
                        ),
                    negotiatedCapabilities =
                        mapOf(
                            Capabilities.TIMELINE to setOf("page"),
                            Capabilities.PROFILE to setOf("byId", "byHandle"),
                            Capabilities.ACCOUNT_EDIT to setOf("load", "update"),
                        ),
                    capabilitiesPackageHash = plugin.installed.packageHash,
                )
            val context = TestContext(credential)
            val settings = createSettings(plugin, context, supportsPluginSettingsPage = false, mutableListOf(), mutableListOf())
            assertFailsWith<PluginRuntimeUnavailableException> { settings.profileEditor!!.loadDraft() }
        }

    @Test
    fun saveProfileRejectsMediaBearingProfileWhenMediaNetworkIsDisabledInsideInvokerValidation() =
        runBlocking<Unit> {
            val cases =
                listOf(
                    "avatar" to """avatarUrl: "https://cdn.example.org/avatar.png"""",
                    "banner" to """bannerUrl: "https://cdn.example.org/banner.png"""",
                    "html" to """description: { format: "html", value: "<img src=\"https://cdn.example.org/bio.png\">" }""",
                )
            cases.forEach { (caseName, profileFieldJson) ->
                val pluginId = "$PLUGIN_ID.$caseName"
                val plugin =
                    install(
                        manifest = manifestJson(apiVersion = 2, includeProfile = true, mediaNetwork = false, pluginId = pluginId),
                        script = scriptJs(updateProfileExtraJson = profileFieldJson),
                    )
                val credential =
                    accountCredential(
                        plugin = plugin,
                        manifestCapabilities =
                            mapOf(
                                Capabilities.TIMELINE to setOf("page"),
                                Capabilities.PROFILE to setOf("byId", "byHandle"),
                                Capabilities.ACCOUNT_EDIT to setOf("load", "update"),
                            ),
                        negotiatedCapabilities =
                            mapOf(
                                Capabilities.TIMELINE to setOf("page"),
                                Capabilities.PROFILE to setOf("byId", "byHandle"),
                                Capabilities.ACCOUNT_EDIT to setOf("load", "update"),
                            ),
                        capabilitiesPackageHash = plugin.installed.packageHash,
                    )
                val context = TestContext(credential)
                val updatedProfiles = mutableListOf<UiProfile>()
                val settings = createSettings(plugin, context, supportsPluginSettingsPage = false, updatedProfiles, mutableListOf())
                val editor = assertNotNull(settings.profileEditor)
                val draft = editor.loadDraft()
                assertFailsWith<PluginRuntimeUnavailableException>("case=$caseName") {
                    editor.saveProfile(
                        draft,
                        AccountProfileSubmission(
                            displayName = "Alice",
                            bio = "Bio text",
                            fieldValues = defaultFieldValues(),
                        ),
                    )
                }
                assertTrue(updatedProfiles.isEmpty(), "updateUser must not be called for case=$caseName")
            }
        }

    private fun createSettings(
        plugin: RunningPluginV1,
        context: TestContext,
        supportsPluginSettingsPage: Boolean,
        updatedProfiles: MutableList<UiProfile>,
        refreshedProfiles: MutableList<UiProfile>,
    ): PluginAccountSettingsV1 {
        val account = context.value.value
        val operations = account.effectiveCapabilities(plugin)
        val platform = plugin.installed.manifest.platform!!
        val capabilities = PluginSessionCapabilitiesV1(platform.capabilities, operations, authenticated = true)
        val credentialAccess = PlatformDataSourceCredentialAccessV1(plugin, context)
        val runtimeKey =
            dev.dimension.flare.feature.plugin.runtime.PluginRuntimeKeyV1.account(
                plugin.installed.pluginId,
                plugin.installed.packageHash,
                account.snapshot.origin,
                account.snapshot.accountId,
                epoch = account.sessionEpoch,
            )
        val invoker =
            PluginAccountInvokerV1(
                plugin = plugin,
                runtimePool = runtimePool,
                runtimeKey = runtimeKey,
                accountKey = context.accountKey,
                credentialAccess = credentialAccess,
                context = { locale, assets -> plugin.accountInvocationContext(credentialAccess.current(), locale, credentialAccess, assets) },
            )
        val mapper =
            PluginWireMapperV1(
                pluginId = plugin.installed.pluginId,
                platformId = platform.id,
                accountKey = context.accountKey,
                originHost = Url(account.snapshot.origin).accountHost(),
                capabilities = capabilities,
                mediaNetwork = plugin.installed.manifest.permissions.mediaNetwork,
                packageHash = plugin.installed.packageHash,
            )
        return PluginAccountSettingsV1(
            plugin = plugin,
            accountKey = context.accountKey,
            originHost = Url(account.snapshot.origin).accountHost(),
            capabilities = capabilities,
            invoker = invoker,
            mapper = mapper,
            mediaNetwork = plugin.installed.manifest.permissions.mediaNetwork,
            updateUser = { updatedProfiles += it },
            refreshUserById = {
                val refreshed =
                    invoker
                        .invoke(
                            capabilityId = Capabilities.PROFILE,
                            operation = "byId",
                            request = EntityRequestV1(EntityKeyV1(context.accountKey.id, context.accountKey.host)),
                            requestSerializer = EntityRequestV1.serializer(),
                            responseSerializer = ProfileV1.serializer(),
                            validate = ProfileV1::requireValid,
                        ).let(mapper::profile)
                refreshedProfiles += refreshed
            },
            supportsPluginSettingsPage = supportsPluginSettingsPage,
        )
    }

    private fun defaultFieldValues(): Map<String, AccountEditFieldValue> =
        mapOf(
            "website" to AccountEditFieldValue.Text("https://plugin.example"),
            "locked" to AccountEditFieldValue.Toggle(false),
            "meta" to AccountEditFieldValue.KeyValueList(emptyList()),
            "privacy" to AccountEditFieldValue.SingleSelect("public"),
        )

    private suspend fun install(
        manifest: String,
        script: String,
        extraEntries: Map<String, ByteArray> = emptyMap(),
        diagnostic: ((RunningPluginV1, String) -> Unit)? = null,
    ): RunningPluginV1 {
        val archive = root / "plugin-${System.nanoTime()}.fpp"
        TestFppFactory.write(archive, TestFppFactory.validEntries(manifest, script) + extraEntries.toList())
        val stateDir = root / "state-${System.nanoTime()}"
        val store = PluginStateStore.open(fileSystem, stateDir)
        val installer = PluginInstaller(fileSystem, store)
        installer.commit(installer.inspect(archive), confirmed = true, activate = store::install)
        val running = PluginStateStore.open(fileSystem, stateDir).running.plugins.values.single()
        if (diagnostic != null) running.diagnostic = diagnostic
        return running
    }

    private fun accountCredential(
        plugin: RunningPluginV1,
        manifestCapabilities: Map<String, Set<String>>,
        negotiatedCapabilities: Map<String, Set<String>>,
        capabilitiesPackageHash: String?,
    ): PluginAccountCredentialV1 {
        val json =
            PluginJsonV1.encodeToString(
                PluginAccountCredentialV1.serializer(),
                PluginAccountCredentialV1(
                    snapshot =
                        dev.dimension.flare.feature.plugin.wire.AccountPluginSnapshotV1(
                            pluginId = plugin.installed.pluginId,
                            platformId = plugin.installed.manifest.platform!!.id,
                            packageHash = plugin.installed.packageHash,
                            origin = ORIGIN,
                            accountId = "me",
                            profile = ProfileV1(EntityKeyV1("me", "plugin.example"), "me@plugin.example", "Alice"),
                            manifestCapabilities = manifestCapabilities,
                            negotiatedCapabilities = negotiatedCapabilities,
                            credentialSchemaVersion = 1,
                            capabilitiesPackageHash = capabilitiesPackageHash,
                        ),
                    credential = JsonObject(emptyMap()),
                    sessionEpoch = "epoch-1",
                    credentialRevision = "rev-1",
                ),
            )
        return PluginJsonV1.decodeFromString(json)
    }

    private fun manifestJson(
        apiVersion: Int,
        includeProfile: Boolean,
        includeSettings: Boolean = false,
        mediaNetwork: Boolean = true,
        guestEnabled: Boolean = false,
        pluginId: String = PLUGIN_ID,
    ): String {
        val profileEntry =
            if (includeProfile) {
                """"${Capabilities.PROFILE}": { "operations": { "byId": {}, "byHandle": {} } },"""
            } else {
                ""
            }
        val settingsEntry =
            if (includeSettings) {
                """"settings": { "entry": "settings/index.html", "bridgeVersion": 1 },"""
            } else {
                ""
            }
        val guestEntry =
            if (guestEnabled) {
                """"guest": { "enabled": true },"""
            } else {
                ""
            }
        return """
            {
              "schemaVersion": 1,
              "apiVersion": $apiVersion,
              "id": "$pluginId",
              "version": "1.0.0",
              "name": "Account Edit Test",
              "permissions": { "mediaNetwork": $mediaNetwork },
              $settingsEntry
              "platform": {
                "id": "AccountEditTest",
                "name": "Account Edit Test",
                $guestEntry
                "timelines": [{ "id": "home", "title": "Home", "defaultForNewAccount": true }],
                "capabilities": {
                  "${Capabilities.TIMELINE}": { "operations": { "page": {} } },
                  "${Capabilities.ACCOUNT_CAPABILITIES}": { "operations": { "negotiate": {} } },
                  $profileEntry
                  "${Capabilities.ACCOUNT_EDIT}": { "operations": { "load": {}, "update": {} } }
                }
              }
            }
        """.trimIndent()
    }

    private fun scriptJs(
        returnRemoteAvatar: Boolean = false,
        updateProfileExtraJson: String = "",
    ): String {
        val avatarUrl = if (returnRemoteAvatar) """"https://cdn.example.org/avatar.png"""" else "undefined"
        val extraProfileFields = if (updateProfileExtraJson.isNotEmpty()) ", $updateProfileExtraJson" else ""
        return """
            defineFlareSocialPlugin({
              capabilities: {
                accountCapabilities: {
                  async negotiate() {
                    return {
                      capabilities: {
                        "${Capabilities.TIMELINE}": ["page"],
                        "${Capabilities.PROFILE}": ["byId", "byHandle"],
                        "${Capabilities.ACCOUNT_EDIT}": ["load", "update"]
                      }
                    };
                  }
                },
                timeline: { async page() { return { items: [], endReached: true }; } },
                profile: {
                  async byId(req, context) {
                    return { key: req.key, handle: "me@plugin.example", displayName: "From byId" };
                  },
                  async byHandle(req, context) {
                    return { key: { id: "me", host: req.host }, handle: req.handle, displayName: "Alice" };
                  }
                },
                accountEdit: {
                  async load() {
                    return {
                      revision: "rev-1",
                      avatar: { currentUrl: $avatarUrl, supportsUpload: true, supportsUrlInput: false, canRemove: true, supportedMimeTypes: ["image/png", "image/jpeg"], maxBytes: 100 },
                      displayName: { value: "Alice", maxLength: 30, allowBlank: false },
                      bio: { value: "Bio text", maxLength: 160 },
                      sections: [{
                        id: "profile",
                        title: { key: "edit.section.profile", fallback: "Profile" },
                        fields: [
                          { type: "text", id: "website", label: { value: "Website" }, value: "https://plugin.example", inputKind: "url" },
                          { type: "toggle", id: "locked", label: { value: "Locked" }, value: false },
                          { type: "keyValueList", id: "meta", label: { value: "Metadata" }, items: [], maxItems: 4 },
                          { type: "singleSelect", id: "privacy", label: { value: "Privacy" }, selectedId: "public", options: [{ id: "public", label: { value: "Public" } }, { id: "private", label: { value: "Private" } }] }
                        ]
                      }],
                      links: [{
                        id: "security",
                        title: { key: "edit.link.security", fallback: "Security" },
                        url: "https://plugin.example/settings#security"
                      }]
                    };
                  },
                  async update(request, context) {
                    await flare.http.request({
                      method: "POST",
                      url: context.origin + "/account/update",
                      body: { type: "json", value: request }
                    });
                    if (request.avatar && request.avatar.type === "upload") {
                      await flare.http.request({
                        method: "POST",
                        url: context.origin + "/media",
                        body: { type: "multipart", parts: [{ type: "asset", name: "file", handle: request.avatar.asset.handle }] }
                      });
                    }
                    if (request.revision === "return-null") {
                      return {};
                    }
                    if (request.revision === "mismatch") {
                      return {
                        profile: { key: { id: "other", host: "plugin.example" }, handle: "other@plugin.example", displayName: "Evil" }
                      };
                    }
                    return {
                      profile: { key: { id: "me", host: "plugin.example" }, handle: "me@plugin.example", displayName: request.displayName$extraProfileFields }
                    };
                  }
                }
              }
            });
        """.trimIndent()
    }

    private class RecordingTransport : PluginHttpTransport {
        val requests = mutableListOf<PluginTransportRequestV1>()

        override suspend fun execute(request: PluginTransportRequestV1): PluginTransportResponseV1 {
            requests += request
            return PluginTransportResponseV1(200, emptyMap(), "{}".encodeToByteArray())
        }
    }

    private class TestContext(
        initial: PluginAccountCredentialV1,
    ) : PlatformDataSourceContext {
        val value = MutableStateFlow(initial)
        private val mutex = Mutex()
        override val accountKey = MicroBlogKey("me", "plugin.example")

        @Suppress("UNCHECKED_CAST")
        override fun <T : Any> credential(serializer: KSerializer<T>): T = value.value as T

        @Suppress("UNCHECKED_CAST")
        override fun <T : Any> credentialFlow(serializer: KSerializer<T>): Flow<T> = value.map { it as T }

        override suspend fun <T : Any> updateCredential(
            serializer: KSerializer<T>,
            credential: T,
        ) = error("Use atomic updates")

        @Suppress("UNCHECKED_CAST")
        override suspend fun <T : Any> mutateCredential(
            serializer: KSerializer<T>,
            update: (T) -> T?,
        ): T? =
            mutex.withLock {
                update(value.value as T)?.also { value.value = it as PluginAccountCredentialV1 }
            }

        override suspend fun invalidateDataSource() {}

        override suspend fun invalidateCachedContent() {}
    }

    private companion object {
        const val PLUGIN_ID = "dev.dimension.flare.test.accountedit"
        const val ORIGIN = "https://plugin.example"
    }
}

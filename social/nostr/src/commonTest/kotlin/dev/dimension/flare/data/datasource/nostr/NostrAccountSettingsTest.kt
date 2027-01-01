package dev.dimension.flare.data.datasource.nostr

import dev.dimension.flare.common.JSON
import dev.dimension.flare.common.SwitchingServiceManager
import dev.dimension.flare.data.datasource.microblog.account.AccountEditField
import dev.dimension.flare.data.datasource.microblog.account.AccountEditFieldValue
import dev.dimension.flare.data.datasource.microblog.account.AccountProfileSubmission
import dev.dimension.flare.data.datasource.microblog.account.AccountSettingDestination
import dev.dimension.flare.data.datasource.microblog.account.AccountSettingEntry
import dev.dimension.flare.data.datasource.microblog.account.AccountSettingsAvailability
import dev.dimension.flare.data.datasource.microblog.account.AccountSettingsDataSource
import dev.dimension.flare.data.datasource.microblog.account.ProfileImageChange
import dev.dimension.flare.data.network.nostr.Filter
import dev.dimension.flare.data.network.nostr.NostrMetadataFetchResult
import dev.dimension.flare.data.network.nostr.NostrPublicEventCache
import dev.dimension.flare.data.network.nostr.NostrService
import dev.dimension.flare.data.network.nostr.QuartzTestRelays
import dev.dimension.flare.data.network.nostr.UnsupportedAmberSignerBridge
import dev.dimension.flare.data.network.nostr.fetchNostrEventsResult
import dev.dimension.flare.data.network.nostr.nostrTestEvent
import dev.dimension.flare.data.network.nostr.nostrTestRelayInfoClient
import dev.dimension.flare.data.network.nostr.nostrTestSigner
import dev.dimension.flare.data.network.nostr.rustNostrKeyFixtures
import dev.dimension.flare.data.network.nostr.service
import dev.dimension.flare.data.platform.NostrCredential
import dev.dimension.flare.data.platform.NostrSignerCredential
import dev.dimension.flare.di.startKoin
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.shared.image.ImageCompressor
import dev.dimension.flare.ui.model.UiHandle
import dev.dimension.flare.ui.model.UiIcon
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiStrings
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.asText
import dev.dimension.flare.ui.render.toUiPlainText
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.koin.core.context.stopKoin
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class NostrAccountSettingsTest {
    private val signer = nostrTestSigner()
    private val accountKey = MicroBlogKey(signer.pubKey, "nostr")
    private val signableCredential =
        NostrCredential(
            pubkeyHex = accountKey.id,
            signer =
                NostrSignerCredential.LocalKey(
                    rustNostrKeyFixtures
                        .first()
                        .getValue("nsec")
                        .jsonPrimitive.content,
                ),
            mediaServerUrl = "https://blossom.example/",
        )
    private val readOnlyCredential = NostrCredential(pubkeyHex = accountKey.id)

    @AfterTest
    fun tearDown() = stopKoin()

    @Test
    fun readOnlyCredentialReportsNoProfileEditButStillExposesRelaySettingsAndDisablesEditor() =
        runTest {
            stopKoin()
            startKoin().koin.declare<CoroutineScope>(backgroundScope)
            QuartzTestRelays(this).use { network ->
                val credentials = MutableStateFlow(readOnlyCredential.copy(relays = network.relays.map { it.url }))
                val manager = SwitchingServiceManager(credentials, backgroundScope) { network.service(it) }
                NostrDataSource(accountKey, credentials, manager).use { dataSource ->
                    val settingsSource: AccountSettingsDataSource = dataSource
                    val capability = settingsSource.accountSettingsCapability
                    assertEquals(
                        AccountSettingsAvailability(canEditProfile = false, hasAccountSettings = true),
                        capability.availability.first(),
                    )
                    assertEquals(
                        listOf<AccountSettingEntry>(
                            AccountSettingEntry.Navigation(
                                id = "nostr.relays",
                                title = UiStrings.NostrManageRelays.asText(),
                                icon = UiIcon.List,
                                destination = AccountSettingDestination.NostrRelays(accountKey),
                            ),
                        ),
                        capability.settingEntries.first(),
                    )
                    assertNull(capability.profileEditor)
                    assertTrue(network.queries.isEmpty(), "Checking availability must not trigger network queries")
                }
            }
        }

    @Test
    fun coldFlowReadOnlyCapabilityFailsClosedWhenEditorIsInvokedDirectly() =
        runTest {
            QuartzTestRelays(this).use { network ->
                val credentials = flowOf(readOnlyCredential.copy(relays = network.relays.map { it.url }))
                val manager = SwitchingServiceManager(credentials, backgroundScope) { network.service(it) }
                val capability =
                    NostrAccountSettingsCapability(
                        accountKey = accountKey,
                        credentialFlow = credentials,
                        profileEditorFactory = {
                            NostrAccountProfileEditor(
                                accountKey = accountKey,
                                credentialFlow = credentials,
                                serviceManager = manager,
                                imageCompressor = PassthroughImageCompressor,
                                onProfileUpdated = {},
                            )
                        },
                    )
                assertEquals(
                    AccountSettingsAvailability(canEditProfile = false, hasAccountSettings = true),
                    capability.availability.first(),
                )
                val editor = assertNotNull(capability.profileEditor)
                assertFailsWith<IllegalStateException> { editor.loadDraft() }
                assertTrue(network.queries.isEmpty())
            }
        }

    @Test
    fun signableCredentialReportsProfileEditAndRelaySettingsAndReturnsStableEditor() =
        runTest {
            withEditor(signableCredential) { capability, _, _, _ ->
                assertEquals(
                    AccountSettingsAvailability(canEditProfile = true, hasAccountSettings = true),
                    capability.availability.first(),
                )
                assertEquals(
                    listOf<AccountSettingEntry>(
                        AccountSettingEntry.Navigation(
                            id = "nostr.relays",
                            title = UiStrings.NostrManageRelays.asText(),
                            icon = UiIcon.List,
                            destination = AccountSettingDestination.NostrRelays(accountKey),
                        ),
                    ),
                    capability.settingEntries.first(),
                )
                val firstEditor = assertNotNull(capability.profileEditor)
                val secondEditor = assertNotNull(capability.profileEditor)
                assertSame(firstEditor, secondEditor)
            }
        }

    @Test
    fun loadDraftFailsClosedWhenAllRelaysAreSilentAndNeverFallsBackToCaches() =
        runTest {
            QuartzTestRelays(this).use { network ->
                network.silentRelays = network.relays
                val cachedEvent = nostrTestEvent(content = """{"display_name":"Cached"}""", kind = 0, time = 10)
                val service =
                    NostrService(
                        cache = fakeCacheWithProfile("Cached"),
                        accountKey = accountKey,
                        credential = signableCredential.copy(relays = network.relays.map { it.url }),
                        amberSignerBridge = UnsupportedAmberSignerBridge("Unavailable"),
                        initialRelays = network.relays.map { it.url },
                        suppliedClient = network.client,
                        relayInfoClient = nostrTestRelayInfoClient(),
                        publicEventCache = NostrPublicEventCache { _, _ -> listOf(cachedEvent) },
                    )
                val fetchResult = service.fetchLatestMetadataEventResult(accountKey.id)
                assertIs<NostrMetadataFetchResult.Failed>(fetchResult)

                val credentials = MutableStateFlow(signableCredential.copy(relays = network.relays.map { it.url }))
                val manager = SwitchingServiceManager(credentials, backgroundScope) { service }
                val editor =
                    NostrAccountProfileEditor(
                        accountKey = accountKey,
                        credentialFlow = credentials,
                        serviceManager = manager,
                        imageCompressor = PassthroughImageCompressor,
                        onProfileUpdated = { error("Must not update profile on failed load") },
                    )
                assertFailsWith<IllegalStateException> { editor.loadDraft() }
            }
        }

    @Test
    fun loadDraftFailsClosedWhenRelaysDoNotEmitEoseOrHaveNoRelaysOrReturnOnlyInvalidJson() =
        runTest {
            // Case 1: relay emits event without EOSE
            QuartzTestRelays(this).use { network ->
                network.endStoredEvents = false
                network.storedEvents += nostrTestEvent(content = """{"name":"alice"}""", kind = 0, time = 10)
                val service = network.service(signableCredential.copy(relays = network.relays.map { it.url }))
                assertIs<NostrMetadataFetchResult.Failed>(service.fetchLatestMetadataEventResult(accountKey.id))
            }

            // Case 2: empty relay list
            QuartzTestRelays(this).use { network ->
                val emptyClientFetch =
                    network.client.fetchNostrEventsResult(
                        emptySet(),
                        listOf(Filter(authors = listOf(accountKey.id), kinds = listOf(0))),
                    )
                assertFalse(emptyClientFetch.anyRelayServed)
            }

            // Case 3: all returned kind-0 events have invalid JSON
            QuartzTestRelays(this).use { network ->
                network.storedEvents += nostrTestEvent(content = "{broken", kind = 0, time = 20)
                network.storedEvents += nostrTestEvent(content = "[]", kind = 0, time = 10)
                val service = network.service(signableCredential.copy(relays = network.relays.map { it.url }))
                assertIs<NostrMetadataFetchResult.Failed>(service.fetchLatestMetadataEventResult(accountKey.id))
            }
        }

    @Test
    fun fetchLatestMetadataFallsBackToOlderValidJsonEventWhenNewestIsMalformed() =
        runTest {
            withEditor(signableCredential) { _, service, network, _ ->
                val olderValid = nostrTestEvent(content = """{"name":"alice","display_name":"Alice"}""", kind = 0, time = 10)
                val newerBroken = nostrTestEvent(content = "{not-json", kind = 0, time = 20)
                network.storedEvents += listOf(newerBroken, olderValid)

                val result = assertIs<NostrMetadataFetchResult.Found>(service.fetchLatestMetadataEventResult(accountKey.id))
                assertEquals(olderValid.id, result.event.id)
            }
        }

    @Test
    fun loadDraftReturnsEmptyJsonDraftWhenAtLeastOneRelayEmitsEoseWithZeroEvents() =
        runTest {
            withEditor(signableCredential) { capability, service, network, updatedProfiles ->
                network.silentRelays = network.relays.drop(1).toSet()
                assertIs<NostrMetadataFetchResult.ConfirmedEmpty>(service.fetchLatestMetadataEventResult(accountKey.id))

                val editor = assertNotNull(capability.profileEditor)
                val draft = editor.loadDraft()
                assertEquals("", draft.displayName?.value)
                assertEquals("", draft.bio?.value)
                assertNull(draft.avatar?.currentUrl)
                assertNull(draft.banner?.currentUrl)
                assertTrue(assertNotNull(draft.avatar).supportsUpload)
                assertTrue(assertNotNull(draft.avatar).supportsUrlInput)
                assertTrue(assertNotNull(draft.avatar).canRemove)
                assertTrue(assertNotNull(draft.banner).supportsUpload)
                assertTrue(assertNotNull(draft.banner).supportsUrlInput)
                assertTrue(assertNotNull(draft.banner).canRemove)

                editor.saveProfile(
                    draft = draft,
                    submission = AccountProfileSubmission(displayName = "Brand New"),
                )
                val published = network.published.filter { it.kind == 0 }.distinctBy { it.id }.single()
                assertTrue(published.verify())
                val json = JSON.parseToJsonElement(published.content).jsonObject
                assertEquals("Brand New", json["display_name"]?.jsonPrimitive?.content)
                assertEquals("Brand New", updatedProfiles.single().name.raw)
            }
        }

    @Test
    fun saveProfilePreservesUnknownKind0KeysHandlesBotAndClearsRemovedFields() =
        runTest {
            withEditor(signableCredential) { capability, _, network, updatedProfiles ->
                val rawContent =
                    """{"name":"alice","display_name":"Alice","about":"hi","picture":"https://cdn.example/old-avatar.png","banner":"https://cdn.example/old-banner.png","lud06":"lnurl1dp68gurn8ghj7","custom_app_flag":42}"""
                network.storedEvents += nostrTestEvent(content = rawContent, kind = 0, time = 100)

                val editor = assertNotNull(capability.profileEditor)
                val draft = editor.loadDraft()
                assertEquals("Alice", draft.displayName?.value)
                assertEquals("hi", draft.bio?.value)
                assertEquals("https://cdn.example/old-avatar.png", draft.avatar?.currentUrl)
                assertEquals("https://cdn.example/old-banner.png", draft.banner?.currentUrl)
                assertEquals("alice", draft.textField("name")?.value)
                assertEquals(false, draft.toggleField("bot")?.value)

                editor.saveProfile(
                    draft = draft,
                    submission =
                        AccountProfileSubmission(
                            displayName = "Alice Updated",
                            bio = "hi",
                            avatar = ProfileImageChange.SetUrl("https://cdn.example/a.png"),
                            banner = ProfileImageChange.Remove,
                            fieldValues =
                                mapOf(
                                    "name" to AccountEditFieldValue.Text(""),
                                    "website" to AccountEditFieldValue.Text("https://alice.example"),
                                    "nip05" to AccountEditFieldValue.Text("alice@example.com"),
                                    "lud16" to AccountEditFieldValue.Text("alice@wallet.example"),
                                    "pronouns" to AccountEditFieldValue.Text("she/her"),
                                    "bot" to AccountEditFieldValue.Toggle(true),
                                ),
                        ),
                )

                val published = network.published.filter { it.kind == 0 }.distinctBy { it.id }.single()
                assertTrue(published.verify())
                val json = JSON.parseToJsonElement(published.content).jsonObject
                assertEquals("Alice Updated", json["display_name"]?.jsonPrimitive?.content)
                assertEquals("hi", json["about"]?.jsonPrimitive?.content)
                assertEquals("https://cdn.example/a.png", json["picture"]?.jsonPrimitive?.content)
                assertFalse("banner" in json, "Removed banner key must be deleted")
                assertFalse("name" in json, "Cleared optional name key must be deleted")
                assertEquals("https://alice.example", json["website"]?.jsonPrimitive?.content)
                assertEquals("alice@example.com", json["nip05"]?.jsonPrimitive?.content)
                assertEquals("alice@wallet.example", json["lud16"]?.jsonPrimitive?.content)
                assertEquals("she/her", json["pronouns"]?.jsonPrimitive?.content)
                assertEquals(true, json["bot"]?.jsonPrimitive?.boolean)
                assertEquals("lnurl1dp68gurn8ghj7", json["lud06"]?.jsonPrimitive?.content)
                assertEquals(42, json["custom_app_flag"]?.jsonPrimitive?.int)

                val profile = updatedProfiles.single()
                assertEquals("Alice Updated", profile.name.raw)
                assertEquals("https://cdn.example/a.png", profile.avatar?.url)
                assertNull(profile.banner)
                assertTrue(profile.mark.contains(UiProfile.Mark.Bot))

                // Subsequent save in the same session preserves prior SetUrl/Remove and unknown keys
                editor.saveProfile(
                    draft = draft,
                    submission =
                        AccountProfileSubmission(
                            displayName = "Alice Updated",
                            bio = "second bio",
                            avatar = ProfileImageChange.Unchanged,
                            banner = ProfileImageChange.Unchanged,
                            fieldValues = mapOf("bot" to AccountEditFieldValue.Toggle(false)),
                        ),
                )
                val secondPublished = network.published.filter { it.kind == 0 }.distinctBy { it.id }.last()
                val secondJson = JSON.parseToJsonElement(secondPublished.content).jsonObject
                assertEquals("second bio", secondJson["about"]?.jsonPrimitive?.content)
                assertEquals("https://cdn.example/a.png", secondJson["picture"]?.jsonPrimitive?.content)
                assertFalse("banner" in secondJson)
                assertEquals(false, secondJson["bot"]?.jsonPrimitive?.boolean)
                assertEquals("lnurl1dp68gurn8ghj7", secondJson["lud06"]?.jsonPrimitive?.content)
                assertEquals(42, secondJson["custom_app_flag"]?.jsonPrimitive?.int)
            }
        }

    @Test
    fun saveProfileRejectsInvalidImageAndWebsiteUrlsWithoutPublishing() =
        runTest {
            withEditor(signableCredential) { capability, _, network, updatedProfiles ->
                network.storedEvents += nostrTestEvent(content = """{"name":"alice"}""", kind = 0, time = 100)
                val editor = assertNotNull(capability.profileEditor)
                val draft = editor.loadDraft()

                for (badUrl in listOf("", "   ", "javascript:alert(1)", "ftp://cdn.example/a.png", "data:image/png;base64,aaaa")) {
                    assertFailsWith<IllegalArgumentException> {
                        editor.saveProfile(
                            draft = draft,
                            submission = AccountProfileSubmission(avatar = ProfileImageChange.SetUrl(badUrl)),
                        )
                    }
                }
                assertFailsWith<IllegalArgumentException> {
                    editor.saveProfile(
                        draft = draft,
                        submission =
                            AccountProfileSubmission(
                                fieldValues = mapOf("website" to AccountEditFieldValue.Text("javascript:alert(1)")),
                            ),
                    )
                }
                assertTrue(network.published.isEmpty())
                assertTrue(updatedProfiles.isEmpty())
            }
        }

    @Test
    fun saveProfilePreservesPreExistingBlankAndNonStringKeysAndEventTags() =
        runTest {
            withEditor(signableCredential) { capability, _, network, _ ->
                val rawContent =
                    """{"name":"","website":123,"nip05":"   ","display_name":"Alice","about":"hi"}"""
                val existingTags = listOf(listOf("client", "flare-other"), listOf("t", "profile"))
                network.storedEvents += nostrTestEvent(content = rawContent, kind = 0, time = 100, tags = existingTags)

                val editor = assertNotNull(capability.profileEditor)
                val draft = editor.loadDraft()
                assertEquals("", draft.textField("name")?.value)
                assertEquals("", draft.textField("website")?.value)
                assertEquals("   ", draft.textField("nip05")?.value)

                editor.saveProfile(
                    draft = draft,
                    submission =
                        AccountProfileSubmission(
                            displayName = "Alice Updated",
                            bio = "hi",
                            fieldValues =
                                mapOf(
                                    "name" to AccountEditFieldValue.Text(""),
                                    "website" to AccountEditFieldValue.Text(""),
                                    "nip05" to AccountEditFieldValue.Text(""),
                                ),
                        ),
                )

                val published = network.published.filter { it.kind == 0 }.distinctBy { it.id }.single()
                assertTrue(published.verify())
                val json = JSON.parseToJsonElement(published.content).jsonObject
                assertEquals("Alice Updated", json["display_name"]?.jsonPrimitive?.content)
                assertEquals("", json["name"]?.jsonPrimitive?.content)
                assertEquals(123, json["website"]?.jsonPrimitive?.int)
                assertEquals("   ", json["nip05"]?.jsonPrimitive?.content)
                assertEquals(existingTags, published.tags.map { it.toList() })
            }
        }

    @Test
    fun saveProfileLeavesBotAbsentWhenInitiallyAbsentAndFalse() =
        runTest {
            withEditor(signableCredential) { capability, _, network, _ ->
                network.storedEvents += nostrTestEvent(content = """{"name":"alice"}""", kind = 0, time = 100)
                val editor = assertNotNull(capability.profileEditor)
                val draft = editor.loadDraft()
                editor.saveProfile(
                    draft = draft,
                    submission =
                        AccountProfileSubmission(
                            displayName = "Alice",
                            fieldValues = mapOf("bot" to AccountEditFieldValue.Toggle(false)),
                        ),
                )
                val published = network.published.filter { it.kind == 0 }.distinctBy { it.id }.single()
                val json = JSON.parseToJsonElement(published.content).jsonObject
                assertFalse("bot" in json)
            }
        }

    private suspend fun TestScope.withEditor(
        credential: NostrCredential,
        block: suspend (NostrAccountSettingsCapability, NostrService, QuartzTestRelays, MutableList<UiProfile>) -> Unit,
    ) {
        stopKoin()
        startKoin().koin.declare<CoroutineScope>(backgroundScope)
        QuartzTestRelays(this).use { network ->
            val credentials = MutableStateFlow(credential.copy(relays = network.relays.map { it.url }))
            val service = network.service(credentials.value)
            val manager = SwitchingServiceManager(credentials, backgroundScope) { service }
            val updatedProfiles = mutableListOf<UiProfile>()
            val capability =
                NostrAccountSettingsCapability(
                    accountKey = accountKey,
                    credentialFlow = credentials,
                    profileEditorFactory = {
                        NostrAccountProfileEditor(
                            accountKey = accountKey,
                            credentialFlow = credentials,
                            serviceManager = manager,
                            imageCompressor = PassthroughImageCompressor,
                            onProfileUpdated = { updatedProfiles += it },
                        )
                    },
                )
            block(capability, service, network, updatedProfiles)
        }
    }

    private fun dev.dimension.flare.data.datasource.microblog.account.AccountProfileDraft.textField(id: String): AccountEditField.Text? =
        sections
            .asSequence()
            .flatMap { it.fields }
            .filterIsInstance<AccountEditField.Text>()
            .firstOrNull { it.id == id }

    private fun dev.dimension.flare.data.datasource.microblog.account.AccountProfileDraft.toggleField(id: String): AccountEditField.Toggle? =
        sections
            .asSequence()
            .flatMap { it.fields }
            .filterIsInstance<AccountEditField.Toggle>()
            .firstOrNull { it.id == id }

    private fun fakeCacheWithProfile(name: String): NostrCache =
        object : NostrCache {
            override suspend fun getProfiles(pubKeys: List<String>): Map<String, UiProfile> =
                pubKeys.associateWith { pubKey ->
                    UiProfile(
                        key = MicroBlogKey(pubKey, "nostr"),
                        handle = UiHandle(name, "nostr"),
                        avatar = "",
                        nameInternal = name.toUiPlainText(),
                        platformId = "Nostr",
                        clickEvent = dev.dimension.flare.ui.model.ClickEvent.Noop,
                        banner = null,
                        description = null,
                        matrices = UiProfile.Matrices(0, 0, 0),
                        mark = persistentListOf(),
                        bottomContent = null,
                    )
                }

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

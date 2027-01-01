package dev.dimension.flare.ui.presenter.settings

import androidx.room3.Room
import app.cash.molecule.RecompositionMode
import app.cash.molecule.moleculeFlow
import dev.dimension.flare.RobolectricTest
import dev.dimension.flare.common.FileType
import dev.dimension.flare.common.InAppNotification
import dev.dimension.flare.common.Message
import dev.dimension.flare.createTestFileItem
import dev.dimension.flare.createTestFileSystem
import dev.dimension.flare.createTestRootPath
import dev.dimension.flare.data.database.app.AppDatabase
import dev.dimension.flare.data.database.cache.CacheDatabase
import dev.dimension.flare.data.database.cache.mapper.toDbUser
import dev.dimension.flare.data.database.createDatabaseDriver
import dev.dimension.flare.data.datasource.microblog.DataSourceCapabilityProvider
import dev.dimension.flare.data.datasource.microblog.DataSourceCapabilitySet
import dev.dimension.flare.data.datasource.microblog.MicroblogDataSource
import dev.dimension.flare.data.datasource.microblog.UnavailableMicroblogDataSource
import dev.dimension.flare.data.datasource.microblog.account.AccountEditField
import dev.dimension.flare.data.datasource.microblog.account.AccountEditFieldValue
import dev.dimension.flare.data.datasource.microblog.account.AccountEditSection
import dev.dimension.flare.data.datasource.microblog.account.AccountEditValidationError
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
import dev.dimension.flare.data.datastore.AppDataStore
import dev.dimension.flare.data.io.OkioFileStorage
import dev.dimension.flare.data.model.tab.TimelineSpec
import dev.dimension.flare.data.repository.AccountRepository
import dev.dimension.flare.data.repository.DraftMediaStore
import dev.dimension.flare.data.repository.DraftRepository
import dev.dimension.flare.data.repository.ProxyRepository
import dev.dimension.flare.deleteTestRootPath
import dev.dimension.flare.di.startKoin
import dev.dimension.flare.di.testSingle
import dev.dimension.flare.memoryDatabaseBuilder
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.model.PlatformDataSourceContext
import dev.dimension.flare.model.PlatformDeepLink
import dev.dimension.flare.model.PlatformMetadata
import dev.dimension.flare.model.PlatformRegistry
import dev.dimension.flare.model.PlatformRuntimeData
import dev.dimension.flare.model.PlatformSpec
import dev.dimension.flare.ui.model.UiAccount
import dev.dimension.flare.ui.model.UiIcon
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiState
import dev.dimension.flare.ui.model.UiStrings
import dev.dimension.flare.ui.model.UiText
import dev.dimension.flare.ui.model.asText
import dev.dimension.flare.ui.model.asType
import dev.dimension.flare.ui.model.createSampleUser
import dev.dimension.flare.ui.model.takeSuccess
import dev.dimension.flare.ui.model.toUiImage
import dev.dimension.flare.ui.render.toUiPlainText
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okio.Path
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AccountEditPresenterTest : RobolectricTest() {
    private lateinit var root: Path
    private lateinit var appDb: AppDatabase
    private lateinit var cacheDb: CacheDatabase
    private lateinit var scope: CoroutineScope
    private lateinit var repository: AccountRepository
    private lateinit var notifications: RecordingInAppNotification
    private var activeSource: MicroblogDataSource = UnavailableMicroblogDataSource

    private val accountKey = MicroBlogKey(id = "alice", host = "edit.example")
    private val platformId = "TestEditPlatform"

    @BeforeTest
    fun setup() {
        root = createTestRootPath()
        val storage = OkioFileStorage(createTestFileSystem(), root)
        appDb =
            Room
                .memoryDatabaseBuilder<AppDatabase>()
                .setDriver(createDatabaseDriver())
                .setQueryCoroutineContext(Dispatchers.Unconfined)
                .build()
        cacheDb =
            Room
                .memoryDatabaseBuilder<CacheDatabase>()
                .setDriver(createDatabaseDriver())
                .setQueryCoroutineContext(Dispatchers.Unconfined)
                .build()
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val appDataStore = AppDataStore(storage)
        val fakePlatformSpec =
            object : PlatformSpec {
                override val platformId: String = this@AccountEditPresenterTest.platformId
                override val metadata: PlatformMetadata =
                    PlatformMetadata(
                        displayName = "Test Edit",
                        icon = UiIcon.World.asType(),
                    )
                override val isDefaultGuest: Boolean = true
                override val timelineSpecs: ImmutableList<TimelineSpec<out TimelineSpec.Data>> = persistentListOf()

                override fun deepLinks(accountKey: MicroBlogKey): ImmutableList<PlatformDeepLink<*>> = persistentListOf()

                override fun createDataSource(context: PlatformDataSourceContext): MicroblogDataSource = activeSource

                override fun guestDataSource(
                    host: String,
                    locale: String,
                ): MicroblogDataSource = activeSource
            }
        repository =
            AccountRepository(
                appDatabase = appDb,
                coroutineScope = scope,
                appDataStore = appDataStore,
                cacheDatabase = cacheDb,
                proxyRepository = ProxyRepository(storage),
                platformRegistry =
                    PlatformRegistry(
                        PlatformRuntimeData(
                            platformSpecs = listOf(fakePlatformSpec),
                            extraTimelineSpecs = emptyList(),
                        ),
                    ),
                draftRepository = DraftRepository(appDb, DraftMediaStore(storage)),
            )
        notifications = RecordingInAppNotification()
        val saveUseCase =
            AccountProfileSaveUseCase(
                scope = scope,
                inAppNotification = notifications,
                cacheDatabase = cacheDb,
                notificationDispatcher = Dispatchers.Unconfined,
            )
        startKoin {
            modules(
                module {
                    testSingle { cacheDb }
                    testSingle { appDataStore }
                    testSingle { repository }
                    testSingle<CoroutineScope> { scope }
                    testSingle<InAppNotification> { notifications }
                    testSingle { saveUseCase }
                },
            )
        }
    }

    @AfterTest
    fun tearDown() {
        scope.cancel()
        cacheDb.close()
        appDb.close()
        stopKoin()
        deleteTestRootPath(root)
    }

    @Test
    fun settingsOnlyModeNeverLoadsDraftAndExposesStaticEntriesImmediately() =
        runTest {
            withContext(Dispatchers.Default) {
                val relayEntry = nostrRelayEntry()
                val editor = FakeProfileEditor { sampleDraft() }
                val capability =
                    FakeAccountSettingsCapability(
                        availability = AccountSettingsAvailability(canEditProfile = false, hasAccountSettings = true),
                        entries = persistentListOf(relayEntry),
                        profileEditor = editor,
                    )
                attachAccount(capability)

                val states = observePresenter()
                val state =
                    states.await {
                        it.account is UiState.Success &&
                            it.availability.hasAccountSettings &&
                            it.settingEntries.isNotEmpty()
                    }
                assertFalse(state.availability.canEditProfile)
                assertTrue(state.availability.hasAccountSettings)
                assertNull(state.profileDraftState)
                assertFalse(state.canSave)
                assertEquals(listOf<AccountSettingEntry>(relayEntry), state.settingEntries)
                assertEquals(0, editor.loadDraftCalls)
                states.cancel()
            }
        }

    @Test
    fun failedDraftLoadKeepsStaticEntriesLiveAndRetryReloadsDraft() =
        runTest {
            withContext(Dispatchers.Default) {
                val relayEntry = nostrRelayEntry()
                var shouldFail = true
                val expectedDraft = sampleDraft()
                val editor =
                    FakeProfileEditor {
                        if (shouldFail) {
                            throw IllegalStateException("Relay timeout")
                        }
                        expectedDraft
                    }
                val capability =
                    FakeAccountSettingsCapability(
                        availability = AccountSettingsAvailability(canEditProfile = true, hasAccountSettings = true),
                        entries = persistentListOf(relayEntry),
                        profileEditor = editor,
                    )
                attachAccount(capability)

                val states = observePresenter()
                val errorState =
                    states.await {
                        it.profileDraftState is UiState.Error && it.settingEntries.isNotEmpty()
                    }
                assertEquals(listOf<AccountSettingEntry>(relayEntry), errorState.settingEntries)
                assertFalse(errorState.canSave)
                assertEquals(1, editor.loadDraftCalls)

                shouldFail = false
                errorState.retryLoad()
                val loadedState =
                    states.await {
                        it.profileDraftState is UiState.Success
                    }
                assertEquals(2, editor.loadDraftCalls)
                val form = assertNotNull(loadedState.profileDraftState?.takeSuccess())
                assertEquals("Alice", form.displayName?.value)
                assertTrue(loadedState.settingEntries.any { it.id == relayEntry.id })
                states.cancel()
            }
        }

    @Test
    fun mergesStaticAndDynamicSettingEntriesDeduplicatedWithStaticFirst() =
        runTest {
            withContext(Dispatchers.Default) {
                val staticRelay = nostrRelayEntry(subtitle = UiText.Raw("Static"))
                val duplicateDynamicRelay = nostrRelayEntry(subtitle = UiText.Raw("Dynamic"))
                val dynamicLink =
                    AccountSettingEntry.Navigation(
                        id = "plugin.web_security",
                        title = UiText.Raw("Security"),
                        icon = UiIcon.Settings,
                        destination = AccountSettingDestination.ExternalUrl("https://example.org/security"),
                    )
                val capability =
                    FakeAccountSettingsCapability(
                        availability = AccountSettingsAvailability(canEditProfile = true, hasAccountSettings = true),
                        entries = persistentListOf(staticRelay),
                        profileEditor =
                            FakeProfileEditor {
                                sampleDraft(
                                    dynamicEntries = persistentListOf(duplicateDynamicRelay, dynamicLink),
                                )
                            },
                    )
                attachAccount(capability)

                val states = observePresenter()
                val loaded = states.await { it.profileDraftState is UiState.Success }
                assertEquals(listOf<AccountSettingEntry>(staticRelay, dynamicLink), loaded.settingEntries)
                states.cancel()
            }
        }

    @Test
    fun dirtyTrackingAndFieldValidationControlCanSaveAndErrors() =
        runTest {
            withContext(Dispatchers.Default) {
                val draft = sampleDraft()
                val capability =
                    FakeAccountSettingsCapability(
                        availability = AccountSettingsAvailability(canEditProfile = true, hasAccountSettings = false),
                        entries = persistentListOf(),
                        profileEditor = FakeProfileEditor { draft },
                    )
                attachAccount(capability)

                val states = observePresenter()
                val initial = states.await { it.profileDraftState is UiState.Success }
                assertFalse(initial.hasUnsavedChanges)
                assertFalse(initial.canSave)

                // Valid display name change marks dirty and enables save
                initial.updateDisplayName("Bob")
                val renamed = states.await { it.form()?.displayName?.value == "Bob" }
                assertTrue(renamed.hasUnsavedChanges)
                assertTrue(renamed.canSave)
                assertEquals(3, renamed.form()?.displayName?.currentLength)

                // Reverting resets hasUnsavedChanges
                renamed.updateDisplayName("Alice")
                val reverted = states.await { it.form()?.displayName?.value == "Alice" }
                assertFalse(reverted.hasUnsavedChanges)
                assertFalse(reverted.canSave)

                // Blank non-blankable displayName -> Required
                reverted.updateDisplayName("   ")
                val blankName = states.await { it.form()?.displayName?.error == AccountEditValidationError.Required }
                assertTrue(blankName.hasUnsavedChanges)
                assertFalse(blankName.canSave)

                // DisplayName exceeding maxLength -> TooLong
                blankName.updateDisplayName("12345678901")
                val tooLongName = states.await { it.form()?.displayName?.error == AccountEditValidationError.TooLong(10) }
                assertFalse(tooLongName.canSave)
                tooLongName.updateDisplayName("Alice")
                states.await { !it.hasUnsavedChanges }

                // Bio edit & revert
                states.current().updateBio("Updated bio")
                val bioEdited = states.await { it.form()?.bio?.value == "Updated bio" }
                assertTrue(bioEdited.hasUnsavedChanges)
                assertTrue(bioEdited.canSave)
                bioEdited.updateBio("Hello")
                states.await { !it.hasUnsavedChanges }

                // Invalid URL
                states.current().updateTextField("website", "javascript:alert(1)")
                val badUrl = states.await { it.textField("website")?.error == AccountEditValidationError.InvalidUrl }
                assertFalse(badUrl.canSave)
                badUrl.updateTextField("website", "https://example.org")
                states.await { !it.hasUnsavedChanges }

                // Invalid Date
                states.current().updateTextField("birthday", "2023-02-29")
                val badDate = states.await { it.textField("birthday")?.error == AccountEditValidationError.InvalidDate }
                assertFalse(badDate.canSave)
                badDate.updateTextField("birthday", "2000-02-29")
                val validDate = states.await { it.textField("birthday")?.error == null && it.hasUnsavedChanges }
                assertTrue(validDate.canSave)
                validDate.updateTextField("birthday", "")
                states.await { !it.hasUnsavedChanges }

                // Toggle edit & revert
                states.current().updateToggleField("locked", true)
                val toggled = states.await { it.toggleField("locked")?.value == true }
                assertTrue(toggled.hasUnsavedChanges)
                assertTrue(toggled.canSave)
                toggled.updateToggleField("locked", false)
                states.await { !it.hasUnsavedChanges }

                // KeyValueList add/update/length error/remove/revert
                states.current().addKeyValueItem("fields")
                val addedKv = states.await { it.kvField("fields")?.items?.size == 2 }
                assertTrue(addedKv.hasUnsavedChanges)
                val addedRowId = addedKv.kvField("fields")!!.items[1].id
                addedKv.updateKeyValueKey("fields", addedRowId, "toolong")
                addedKv.updateKeyValueValue("fields", addedRowId, "val")
                val badKv = states.await { it.kvField("fields")?.error == AccountEditValidationError.TooLong(5) }
                assertFalse(badKv.canSave)
                badKv.removeKeyValueItem("fields", addedRowId)
                val revertedKv = states.await { it.kvField("fields")?.items?.size == 1 }
                assertFalse(revertedKv.hasUnsavedChanges)

                // SingleSelect null when allowNone = false -> Required; revert resets dirty
                revertedKv.updateSingleSelectField("privacy", null)
                val missingSelect = states.await { it.selectField("privacy")?.error == AccountEditValidationError.Required }
                assertFalse(missingSelect.canSave)
                missingSelect.updateSingleSelectField("privacy", "public")
                val restoredSelect = states.await { it.selectField("privacy")?.selectedId == "public" }
                assertFalse(restoredSelect.hasUnsavedChanges)
                states.cancel()
            }
        }

    @Test
    fun imageStateTransitionsAndUrlValidationWorkForAvatarAndBanner() =
        runTest {
            withContext(Dispatchers.Default) {
                val draft =
                    sampleDraft(
                        avatar =
                            ProfileImageSlot(
                                currentUrl = "https://cdn.example.org/avatar.png",
                                supportsUpload = true,
                                supportsUrlInput = true,
                                canRemove = true,
                            ),
                        banner =
                            ProfileImageSlot(
                                currentUrl = "https://cdn.example.org/banner.png",
                                supportsUpload = true,
                                supportsUrlInput = false,
                                canRemove = false,
                            ),
                    )
                val capability =
                    FakeAccountSettingsCapability(
                        availability = AccountSettingsAvailability(canEditProfile = true, hasAccountSettings = false),
                        entries = persistentListOf(),
                        profileEditor = FakeProfileEditor { draft },
                    )
                attachAccount(capability)

                val states = observePresenter()
                val loaded = states.await { it.profileDraftState is UiState.Success }

                val avatarFile = createTestFileItem(root, "avatar.png", byteArrayOf(1, 2, 3), FileType.Image)
                loaded.setAvatarFile(avatarFile)
                val uploaded = states.await { it.form()?.avatar?.change == ProfileImageChange.Upload(avatarFile) }
                assertTrue(uploaded.hasUnsavedChanges)
                assertTrue(uploaded.canSave)
                assertNull(uploaded.form()?.avatar?.error)

                uploaded.setAvatarUrl("not-a-url")
                val badAvatarUrl = states.await { it.form()?.avatar?.change == ProfileImageChange.SetUrl("not-a-url") }
                assertEquals(AccountEditValidationError.InvalidUrl, badAvatarUrl.form()?.avatar?.error)
                assertFalse(badAvatarUrl.canSave)

                badAvatarUrl.setAvatarUrl("   ")
                val blankAvatarUrl = states.await { it.form()?.avatar?.change == ProfileImageChange.SetUrl("   ") }
                assertEquals(AccountEditValidationError.InvalidUrl, blankAvatarUrl.form()?.avatar?.error)
                assertFalse(blankAvatarUrl.canSave)

                blankAvatarUrl.setAvatarUrl("https://cdn.example.org/new-avatar.png")
                val goodAvatarUrl =
                    states.await {
                        it.form()?.avatar?.change == ProfileImageChange.SetUrl("https://cdn.example.org/new-avatar.png")
                    }
                assertNull(goodAvatarUrl.form()?.avatar?.error)
                assertTrue(goodAvatarUrl.canSave)

                goodAvatarUrl.removeAvatar()
                val removed = states.await { it.form()?.avatar?.change == ProfileImageChange.Remove }
                assertTrue(removed.hasUnsavedChanges)
                assertTrue(removed.canSave)

                removed.resetAvatar()
                val reset = states.await { it.form()?.avatar?.change == ProfileImageChange.Unchanged }
                assertFalse(reset.hasUnsavedChanges)
                assertFalse(reset.canSave)

                // Banner capability guards reject unsupported URL input and removal
                reset.setBannerUrl("https://cdn.example.org/ignored.png")
                reset.updateDisplayName("Alice 2")
                val afterRejectedUrl = states.await { it.form()?.displayName?.value == "Alice 2" }
                assertEquals(ProfileImageChange.Unchanged, afterRejectedUrl.form()?.banner?.change)
                afterRejectedUrl.updateDisplayName("Alice")
                val afterUrlRevert = states.await { it.form()?.displayName?.value == "Alice" }
                assertFalse(afterUrlRevert.hasUnsavedChanges)

                afterUrlRevert.removeBanner()
                afterUrlRevert.updateDisplayName("Alice 3")
                val afterRejectedRemove = states.await { it.form()?.displayName?.value == "Alice 3" }
                assertEquals(ProfileImageChange.Unchanged, afterRejectedRemove.form()?.banner?.change)
                afterRejectedRemove.updateDisplayName("Alice")
                val afterRemoveRevert = states.await { it.form()?.displayName?.value == "Alice" }
                assertFalse(afterRemoveRevert.hasUnsavedChanges)

                val bannerFile = createTestFileItem(root, "banner.png", byteArrayOf(4, 5, 6), FileType.Image)
                afterRemoveRevert.setBannerFile(bannerFile)
                val bannerUploaded = states.await { it.form()?.banner?.change == ProfileImageChange.Upload(bannerFile) }
                assertEquals(ProfileImageChange.Upload(bannerFile), bannerUploaded.form()?.banner?.change)
                bannerUploaded.resetBanner()
                val bannerReset = states.await { it.form()?.banner?.change == ProfileImageChange.Unchanged }
                assertFalse(bannerReset.hasUnsavedChanges)
                states.cancel()
            }
        }

    @Test
    fun switchingToSettingsOnlyCapabilityNeverLoadsDraftFromStaleAvailability() =
        runTest {
            withContext(Dispatchers.Default) {
                val externalPlatformId = "TestExternalEdit"

                fun registerExternal(capability: AccountSettingsCapability) {
                    val source =
                        object : MicroblogDataSource by UnavailableMicroblogDataSource, DataSourceCapabilityProvider {
                            override val authenticatedAccountKey: MicroBlogKey = accountKey
                            override val authenticatedProfile: UiProfile = createSampleUser().copy(key = accountKey)
                            override val capabilitySet: DataSourceCapabilitySet =
                                DataSourceCapabilitySet(accountSettings = capability)
                        }
                    repository.platformRegistry.replaceExternal(
                        externalPlatformId,
                        object : PlatformSpec {
                            override val platformId: String = externalPlatformId
                            override val metadata: PlatformMetadata =
                                PlatformMetadata(
                                    displayName = "Test External Edit",
                                    icon = UiIcon.World.asType(),
                                )
                            override val isDefaultGuest: Boolean = false
                            override val timelineSpecs: ImmutableList<TimelineSpec<out TimelineSpec.Data>> = persistentListOf()

                            override fun deepLinks(accountKey: MicroBlogKey): ImmutableList<PlatformDeepLink<*>> = persistentListOf()

                            override fun createDataSource(context: PlatformDataSourceContext): MicroblogDataSource = source

                            override fun guestDataSource(
                                host: String,
                                locale: String,
                            ): MicroblogDataSource = source
                        },
                    )
                }

                val editor1 = FakeProfileEditor { sampleDraft() }
                val cap1 =
                    FakeAccountSettingsCapability(
                        availability = AccountSettingsAvailability(canEditProfile = true, hasAccountSettings = false),
                        entries = persistentListOf(),
                        profileEditor = editor1,
                    )
                registerExternal(cap1)
                repository.addAccount(UiAccount(accountKey, externalPlatformId), "credential")
                val record = requireNotNull(repository.find(accountKey))
                repository.getOrCreateDataSource(record)

                val states = observePresenter()
                val loaded = states.await { it.profileDraftState is UiState.Success }
                assertEquals(1, editor1.loadDraftCalls)
                assertTrue(loaded.availability.canEditProfile)

                val relayEntry = nostrRelayEntry()
                val availabilityGate = CompletableDeferred<AccountSettingsAvailability>()
                val editor2 = FakeProfileEditor { sampleDraft() }
                val cap2 =
                    object : AccountSettingsCapability {
                        override val availability: Flow<AccountSettingsAvailability> =
                            flow { emit(availabilityGate.await()) }
                        override val settingEntries: Flow<ImmutableList<AccountSettingEntry>> =
                            MutableStateFlow(persistentListOf(relayEntry))
                        override val profileEditor: AccountProfileEditor = editor2
                    }
                registerExternal(cap2)

                val switched = states.await { it.settingEntries == listOf<AccountSettingEntry>(relayEntry) }
                assertFalse(switched.availability.canEditProfile)
                assertNull(switched.profileDraftState)
                assertFalse(switched.canSave)
                assertEquals(0, editor2.loadDraftCalls)

                availabilityGate.complete(AccountSettingsAvailability(canEditProfile = false, hasAccountSettings = true))
                val settled = states.await { it.availability.hasAccountSettings }
                assertFalse(settled.availability.canEditProfile)
                assertNull(settled.profileDraftState)
                assertFalse(settled.canSave)
                assertEquals(0, editor2.loadDraftCalls)
                states.cancel()
            }
        }

    @Test
    fun saveDispatchesInBackgroundAndSurvivesPresenterCancellation() =
        runTest {
            withContext(Dispatchers.Default) {
                val initialDraft = sampleDraft()
                val saveStarted = CompletableDeferred<Unit>()
                val releaseSave = CompletableDeferred<Unit>()
                var capturedDraft: AccountProfileDraft? = null
                var capturedSubmission: AccountProfileSubmission? = null
                val editor =
                    FakeProfileEditor(
                        onLoad = { initialDraft },
                        onSave = { draft, submission ->
                            capturedDraft = draft
                            capturedSubmission = submission
                            saveStarted.complete(Unit)
                            releaseSave.await()
                        },
                    )
                val capability =
                    FakeAccountSettingsCapability(
                        availability = AccountSettingsAvailability(canEditProfile = true, hasAccountSettings = false),
                        entries = persistentListOf(),
                        profileEditor = editor,
                    )
                attachAccount(capability)

                val states = observePresenter()
                val loaded = states.await { it.profileDraftState is UiState.Success }
                assertFalse(loaded.save())
                assertTrue(notifications.events.value.isEmpty())

                loaded.updateDisplayName("Alice 2")
                loaded.updateToggleField("locked", true)
                val edited = states.await { it.form()?.displayName?.value == "Alice 2" && it.toggleField("locked")?.value == true }
                assertTrue(edited.canSave)

                // Dispatching save returns true immediately and resets dirty state before background I/O completes.
                assertTrue(edited.save())
                val dispatched = states.await { !it.hasUnsavedChanges }
                assertFalse(dispatched.canSave)
                assertFalse(dispatched.save())

                withTimeout(5_000) { saveStarted.await() }
                // Closing the UI / cancelling the presenter must not cancel the in-flight background save.
                states.cancel()
                releaseSave.complete(Unit)

                val finalEvents =
                    withTimeout(5_000) {
                        notifications.events.first { events ->
                            events.any { it is NotificationEvent.Success && it.message == Message.AccountEdit }
                        }
                    }
                assertEquals(
                    listOf(
                        NotificationEvent.Progress(Message.AccountEdit, 0, 1),
                        NotificationEvent.Success(Message.AccountEdit),
                    ),
                    finalEvents,
                )
                assertSame(initialDraft, capturedDraft)
                val submission = assertNotNull(capturedSubmission)
                assertEquals("Alice 2", submission.displayName)
                assertEquals("Hello", submission.bio)
                assertEquals(AccountEditFieldValue.Toggle(true), submission.fieldValues["locked"])
                assertEquals(AccountEditFieldValue.Text("https://example.org"), submission.fieldValues["website"])
                assertEquals(AccountEditFieldValue.SingleSelect("public"), submission.fieldValues["privacy"])
                assertEquals(
                    AccountEditFieldValue.KeyValueList(listOf(AccountEditField.KeyValueList.Entry("Blog", "https://blog.example"))),
                    submission.fieldValues["fields"],
                )
            }
        }

    @Test
    fun saveFailureReportsInAppNotificationWithoutCancellingSharedScope() =
        runTest {
            withContext(Dispatchers.Default) {
                val initialDraft = sampleDraft()
                var shouldFailSave = true
                val editor =
                    FakeProfileEditor(
                        onLoad = { initialDraft },
                        onSave = { _, _ ->
                            if (shouldFailSave) {
                                throw IllegalStateException("Network unavailable")
                            }
                        },
                    )
                val capability =
                    FakeAccountSettingsCapability(
                        availability = AccountSettingsAvailability(canEditProfile = true, hasAccountSettings = false),
                        entries = persistentListOf(),
                        profileEditor = editor,
                    )
                attachAccount(capability)

                val states = observePresenter()
                val loaded = states.await { it.profileDraftState is UiState.Success }
                loaded.updateDisplayName("Alice 2")
                val edited = states.await { it.canSave }
                assertTrue(edited.save())

                val afterFailure =
                    withTimeout(5_000) {
                        notifications.events.first { events ->
                            events.any { it is NotificationEvent.Error && it.message == Message.AccountEdit }
                        }
                    }
                val errorEvent = afterFailure.filterIsInstance<NotificationEvent.Error>().single()
                assertEquals(Message.AccountEdit, errorEvent.message)
                assertEquals("Network unavailable", errorEvent.throwable.message)
                assertTrue(scope.isActive)

                // A subsequent edit and save continues working on the intact shared scope.
                shouldFailSave = false
                states.current().updateDisplayName("Alice 3")
                val editedAgain = states.await { it.form()?.displayName?.value == "Alice 3" && it.canSave }
                assertTrue(editedAgain.save())

                withTimeout(5_000) {
                    notifications.events.first { events ->
                        events.any { it is NotificationEvent.Success && it.message == Message.AccountEdit }
                    }
                }
                states.cancel()
            }
        }

    @Test
    fun consecutiveSavesForSameAccountExecuteInStrictFifoOrder() =
        runTest {
            withContext(Dispatchers.Default) {
                val initialDraft = sampleDraft()
                val firstStarted = CompletableDeferred<Unit>()
                val releaseFirst = CompletableDeferred<Unit>()
                val timeline = MutableStateFlow<List<String>>(emptyList())
                val editor =
                    FakeProfileEditor(
                        onLoad = { initialDraft },
                        onSave = { _, submission ->
                            val name = requireNotNull(submission.displayName)
                            timeline.value = timeline.value + "$name:start"
                            if (name == "First") {
                                firstStarted.complete(Unit)
                                releaseFirst.await()
                            }
                            timeline.value = timeline.value + "$name:end"
                        },
                    )
                val capability =
                    FakeAccountSettingsCapability(
                        availability = AccountSettingsAvailability(canEditProfile = true, hasAccountSettings = false),
                        entries = persistentListOf(),
                        profileEditor = editor,
                    )
                attachAccount(capability)

                val states = observePresenter()
                val loaded = states.await { it.profileDraftState is UiState.Success }
                loaded.updateDisplayName("First")
                val firstReady = states.await { it.form()?.displayName?.value == "First" && it.canSave }
                assertTrue(firstReady.save())
                withTimeout(5_000) { firstStarted.await() }

                states.await { !it.hasUnsavedChanges }.updateDisplayName("Second")
                val secondReady = states.await { it.form()?.displayName?.value == "Second" && it.canSave }
                assertTrue(secondReady.save())
                // Second save must remain queued behind First until First completes.
                assertEquals(listOf("First:start"), timeline.value)

                releaseFirst.complete(Unit)
                val recorded = withTimeout(5_000) { timeline.first { it.size == 4 } }
                assertEquals(
                    listOf("First:start", "First:end", "Second:start", "Second:end"),
                    recorded,
                )
                states.cancel()
            }
        }

    @Test
    fun saveTimeoutReportsInAppNotificationErrorWithoutHangingOrCancellingScope() =
        runTest {
            withContext(Dispatchers.Default) {
                val initialDraft = sampleDraft()
                val editor =
                    FakeProfileEditor(
                        onLoad = { initialDraft },
                        onSave = { _, _ ->
                            withTimeout(1) {
                                CompletableDeferred<Unit>().await()
                            }
                        },
                    )
                val capability =
                    FakeAccountSettingsCapability(
                        availability = AccountSettingsAvailability(canEditProfile = true, hasAccountSettings = false),
                        entries = persistentListOf(),
                        profileEditor = editor,
                    )
                attachAccount(capability)

                val states = observePresenter()
                val loaded = states.await { it.profileDraftState is UiState.Success }
                loaded.updateDisplayName("Alice T")
                val edited = states.await { it.canSave }
                assertTrue(edited.save())

                val recorded =
                    withTimeout(5_000) {
                        notifications.events.first { events ->
                            events.any { it is NotificationEvent.Error && it.message == Message.AccountEdit }
                        }
                    }
                val errorEvent = recorded.filterIsInstance<NotificationEvent.Error>().single()
                assertTrue(errorEvent.throwable is TimeoutCancellationException)
                assertTrue(scope.isActive)
                states.cancel()
            }
        }

    @Test
    fun saveReturnsFalseWhenBackgroundScopeIsInactive() =
        runTest {
            withContext(Dispatchers.Default) {
                val initialDraft = sampleDraft()
                val editor = FakeProfileEditor(onLoad = { initialDraft })
                val capability =
                    FakeAccountSettingsCapability(
                        availability = AccountSettingsAvailability(canEditProfile = true, hasAccountSettings = false),
                        entries = persistentListOf(),
                        profileEditor = editor,
                    )
                attachAccount(capability)

                val states = observePresenter()
                val loaded = states.await { it.profileDraftState is UiState.Success }
                loaded.updateDisplayName("Alice X")
                val edited = states.await { it.canSave }

                scope.cancel()
                assertFalse(edited.save())
                assertTrue(edited.hasUnsavedChanges)
            }
        }

    @Test
    fun saveOptimisticallyUpdatesCacheDatabaseBeforeRemoteCompletesAndLeavesUploadsUntouched() =
        runTest {
            withContext(Dispatchers.Default) {
                val initialProfile =
                    createSampleUser().copy(
                        key = accountKey,
                        nameInternal = "Alice".toUiPlainText(),
                        description = "Hello".toUiPlainText(),
                        avatar = "https://example.org/old-avatar.png".toUiImage(),
                        banner = "https://example.org/old-banner.png".toUiImage(),
                        mark = persistentListOf(UiProfile.Mark.Bot),
                        bottomContent =
                            UiProfile.BottomContent.Fields(
                                persistentMapOf("Blog" to "https://blog.example".toUiPlainText()),
                            ),
                    )
                cacheDb.userDao().insert(initialProfile.toDbUser())

                val saveStarted = CompletableDeferred<Unit>()
                val releaseSave = CompletableDeferred<Unit>()
                val editor =
                    FakeProfileEditor(
                        onLoad = { sampleDraft() },
                        onSave = { _, _ ->
                            saveStarted.complete(Unit)
                            releaseSave.await()
                        },
                    )
                val capability =
                    FakeAccountSettingsCapability(
                        availability = AccountSettingsAvailability(canEditProfile = true, hasAccountSettings = false),
                        entries = persistentListOf(),
                        profileEditor = editor,
                    )
                attachAccount(capability)

                val states = observePresenter()
                val loaded = states.await { it.profileDraftState is UiState.Success }
                loaded.updateDisplayName("Alice 2")
                loaded.updateBio("Updated bio")
                loaded.removeBanner()
                loaded.setAvatarFile(createTestFileItem(root, "new.png", byteArrayOf(1, 2, 3), FileType.Image))
                loaded.updateToggleField("locked", true)
                val rowId = loaded.kvField("fields")!!.items.single().id
                loaded.updateKeyValueValue("fields", rowId, "https://flare.example")

                val edited =
                    states.await {
                        it.form()?.displayName?.value == "Alice 2" &&
                            it.form()?.bio?.value == "Updated bio" &&
                            it.form()?.banner?.change == ProfileImageChange.Remove &&
                            it.form()?.avatar?.change is ProfileImageChange.Upload &&
                            it.toggleField("locked")?.value == true &&
                            it.kvField("fields")?.items?.single()?.value == "https://flare.example"
                    }
                assertTrue(edited.save())
                withTimeout(5_000) { saveStarted.await() }

                // Before the remote save finishes, CacheDatabase already reflects optimistic edits,
                // while local file uploads wait for the server CDN URL.
                val cachedDuringSave = assertNotNull(cacheDb.userDao().getByKey(accountKey))
                assertEquals("Alice 2", cachedDuringSave.name)
                assertEquals("Alice 2", cachedDuringSave.content.nameInternal.raw)
                assertEquals("Updated bio", cachedDuringSave.content.description?.raw)
                assertNull(cachedDuringSave.content.banner)
                assertEquals("https://example.org/old-avatar.png", cachedDuringSave.content.avatar?.url)
                assertEquals(ProxyRef.Unbound, cachedDuringSave.content.avatar?.proxy)
                assertTrue(UiProfile.Mark.Locked in cachedDuringSave.content.mark)
                assertTrue(UiProfile.Mark.Bot in cachedDuringSave.content.mark)
                val cachedFields = assertNotNull(cachedDuringSave.content.bottomContent as? UiProfile.BottomContent.Fields)
                assertEquals("https://flare.example", cachedFields.fields["Blog"]?.raw)

                releaseSave.complete(Unit)
                withTimeout(5_000) {
                    notifications.events.first { events ->
                        events.any { it is NotificationEvent.Success && it.message == Message.AccountEdit }
                    }
                }
                states.cancel()
            }
        }

    @Test
    fun saveFailureRollsBackOptimisticCacheDatabaseUpdate() =
        runTest {
            withContext(Dispatchers.Default) {
                val initialDbUser =
                    createSampleUser()
                        .copy(
                            key = accountKey,
                            nameInternal = "Alice".toUiPlainText(),
                            description = "Hello".toUiPlainText(),
                            banner = "https://example.org/old-banner.png".toUiImage(),
                        ).toDbUser()
                cacheDb.userDao().insert(initialDbUser)

                val saveStarted = CompletableDeferred<Unit>()
                val releaseSave = CompletableDeferred<Unit>()
                val editor =
                    FakeProfileEditor(
                        onLoad = { sampleDraft() },
                        onSave = { _, _ ->
                            saveStarted.complete(Unit)
                            releaseSave.await()
                            throw IllegalStateException("Server rejected profile update")
                        },
                    )
                val capability =
                    FakeAccountSettingsCapability(
                        availability = AccountSettingsAvailability(canEditProfile = true, hasAccountSettings = false),
                        entries = persistentListOf(),
                        profileEditor = editor,
                    )
                attachAccount(capability)

                val states = observePresenter()
                val loaded = states.await { it.profileDraftState is UiState.Success }
                loaded.updateDisplayName("Alice 2")
                loaded.removeBanner()
                val edited = states.await { it.form()?.displayName?.value == "Alice 2" && it.form()?.banner?.change == ProfileImageChange.Remove }
                assertTrue(edited.save())
                withTimeout(5_000) { saveStarted.await() }

                val optimistic = assertNotNull(cacheDb.userDao().getByKey(accountKey))
                assertEquals("Alice 2", optimistic.name)
                assertNull(optimistic.content.banner)

                releaseSave.complete(Unit)
                withTimeout(5_000) {
                    notifications.events.first { events ->
                        events.any { it is NotificationEvent.Error && it.message == Message.AccountEdit }
                    }
                }
                assertEquals(initialDbUser, cacheDb.userDao().getByKey(accountKey))
                states.cancel()
            }
        }

    @Test
    fun saveFailureDoesNotOverwriteNewerServerCacheRefreshDuringPartialFailure() =
        runTest {
            withContext(Dispatchers.Default) {
                val initialProfile =
                    createSampleUser().copy(
                        key = accountKey,
                        nameInternal = "Alice".toUiPlainText(),
                        avatar = "https://example.org/old-avatar.png".toUiImage(),
                    )
                cacheDb.userDao().insert(initialProfile.toDbUser())
                val partialServerDbUser =
                    initialProfile
                        .copy(
                            avatar = null,
                            nameInternal = "Alice Server".toUiPlainText(),
                        ).toDbUser()

                val editor =
                    FakeProfileEditor(
                        onLoad = { sampleDraft() },
                        onSave = { _, _ ->
                            // Simulate Mastodon deleteAvatar() refreshing cache before a later PATCH fails.
                            cacheDb.userDao().insert(partialServerDbUser)
                            throw IllegalStateException("Subsequent PATCH failed")
                        },
                    )
                val capability =
                    FakeAccountSettingsCapability(
                        availability = AccountSettingsAvailability(canEditProfile = true, hasAccountSettings = false),
                        entries = persistentListOf(),
                        profileEditor = editor,
                    )
                attachAccount(capability)

                val states = observePresenter()
                val loaded = states.await { it.profileDraftState is UiState.Success }
                loaded.updateDisplayName("Alice 2")
                loaded.removeAvatar()
                val edited = states.await { it.form()?.displayName?.value == "Alice 2" && it.form()?.avatar?.change == ProfileImageChange.Remove }
                assertTrue(edited.save())

                withTimeout(5_000) {
                    notifications.events.first { events ->
                        events.any { it is NotificationEvent.Error && it.message == Message.AccountEdit }
                    }
                }
                assertEquals(partialServerDbUser, cacheDb.userDao().getByKey(accountKey))
                states.cancel()
            }
        }

    @Test
    fun requireHttpsImageUrlValidationAndProxyPropagationWorkCorrectly() =
        runTest {
            withContext(Dispatchers.Default) {
                val explicitProxy = ProxyRef.System
                val draft =
                    sampleDraft(
                        avatar =
                            ProfileImageSlot(
                                currentImage =
                                    dev.dimension.flare.ui.model.UiMedia.Image(
                                        url = "https://cdn.example.org/avatar.png",
                                        previewUrl = "https://cdn.example.org/avatar.png",
                                        description = null,
                                        height = 0f,
                                        width = 0f,
                                        sensitive = false,
                                        proxy = explicitProxy,
                                    ),
                                supportsUpload = true,
                                supportsUrlInput = true,
                                canRemove = true,
                                requireHttpsUrl = true,
                            ),
                        banner =
                            ProfileImageSlot(
                                currentImage = null,
                                currentUrl = "https://cdn.example.org/banner.png",
                                supportsUpload = true,
                                supportsUrlInput = true,
                                canRemove = true,
                                requireHttpsUrl = false,
                            ),
                    )
                val capability =
                    FakeAccountSettingsCapability(
                        availability = AccountSettingsAvailability(canEditProfile = true, hasAccountSettings = false),
                        entries = persistentListOf(),
                        profileEditor = FakeProfileEditor(onLoad = { draft }),
                    )
                attachAccount(capability)

                val states = observePresenter()
                val loaded = states.await { it.profileDraftState is UiState.Success }
                assertEquals(explicitProxy, loaded.form()?.avatar?.proxy)
                assertEquals(ProxyRef.forAccount(accountKey), loaded.form()?.banner?.proxy)

                // Plugin HTTPS-only slot rejects http://, user:pass@, and fragments immediately.
                for (badUrl in listOf("http://cdn.example.org/a.png", "https://user:pass@cdn.example.org/a.png", "https://cdn.example.org/a.png#frag")) {
                    states.current().setAvatarUrl(badUrl)
                    val invalid = states.await { it.form()?.avatar?.change == ProfileImageChange.SetUrl(badUrl) }
                    assertEquals(AccountEditValidationError.InvalidUrl, invalid.form()?.avatar?.error, "Expected rejection for $badUrl")
                    assertFalse(invalid.canSave)
                }

                // Non-HTTPS slot allows http:// and credentialed URLs.
                states.current().setBannerUrl("http://cdn.example.org/b.png")
                val httpBanner = states.await { it.form()?.banner?.change == ProfileImageChange.SetUrl("http://cdn.example.org/b.png") }
                assertNull(httpBanner.form()?.banner?.error)

                // Saving preserves explicit proxy on avatar currentImage.
                states.current().setAvatarUrl("https://cdn.example.org/new.png")
                val validAvatar = states.await { it.form()?.avatar?.change == ProfileImageChange.SetUrl("https://cdn.example.org/new.png") }
                assertNull(validAvatar.form()?.avatar?.error)
                assertTrue(validAvatar.canSave)
                assertTrue(validAvatar.save())
                val saved = states.await { !it.hasUnsavedChanges }
                assertEquals(explicitProxy, saved.form()?.avatar?.proxy)
                assertEquals("https://cdn.example.org/new.png", saved.form()?.avatar?.currentUrl)
                states.cancel()
            }
        }

    @Test
    fun keyValueStableRowIdsSupportConcurrentSingleColumnEditsAndSafeDoubleDelete() =
        runTest {
            withContext(Dispatchers.Default) {
                val draft = sampleDraft()
                val capability =
                    FakeAccountSettingsCapability(
                        availability = AccountSettingsAvailability(canEditProfile = true, hasAccountSettings = false),
                        entries = persistentListOf(),
                        profileEditor = FakeProfileEditor { draft },
                    )
                attachAccount(capability)

                val states = observePresenter()
                val loaded = states.await { it.profileDraftState is UiState.Success }
                val initialRow = loaded.kvField("fields")!!.items.single()
                loaded.addKeyValueItem("fields")
                val twoRows = states.await { it.kvField("fields")?.items?.size == 2 }
                val secondRow = twoRows.kvField("fields")!!.items[1]
                assertTrue(initialRow.id != secondRow.id)

                // Rapid independent key/value edits on the same row must not overwrite the sibling column.
                twoRows.updateKeyValueKey("fields", secondRow.id, "Docs")
                twoRows.updateKeyValueValue("fields", secondRow.id, "https://docs.example")
                val editedRow =
                    states.await {
                        val item = it.kvField("fields")?.items?.firstOrNull { row -> row.id == secondRow.id }
                        item?.key == "Docs" && item.value == "https://docs.example"
                    }

                // Removing row 0 keeps row 1's stable ID; double-deleting row 0 is a safe no-op.
                editedRow.removeKeyValueItem("fields", initialRow.id)
                val afterFirstDelete = states.await { it.kvField("fields")?.items?.size == 1 }
                assertEquals(secondRow.id, afterFirstDelete.kvField("fields")!!.items.single().id)
                afterFirstDelete.removeKeyValueItem("fields", initialRow.id)
                afterFirstDelete.updateKeyValueKey("fields", initialRow.id, "Stale")
                assertEquals(
                    listOf(EditableKeyValueRow(id = secondRow.id, key = "Docs", value = "https://docs.example")),
                    afterFirstDelete.kvField("fields")!!.items,
                )

                // Saving preserves row ID stability.
                assertTrue(afterFirstDelete.save())
                val saved = states.await { !it.hasUnsavedChanges }
                assertEquals(secondRow.id, saved.kvField("fields")!!.items.single().id)
                states.cancel()
            }
        }

    private sealed interface NotificationEvent {
        data class Progress(
            val message: Message,
            val progress: Int,
            val total: Int,
        ) : NotificationEvent

        data class Success(
            val message: Message,
        ) : NotificationEvent

        data class Error(
            val message: Message,
            val throwable: Throwable,
        ) : NotificationEvent
    }

    private class RecordingInAppNotification : InAppNotification {
        val events = MutableStateFlow<List<NotificationEvent>>(emptyList())

        override fun onProgress(
            message: Message,
            progress: Int,
            total: Int,
        ) {
            events.value = events.value + NotificationEvent.Progress(message, progress, total)
        }

        override fun onSuccess(message: Message) {
            events.value = events.value + NotificationEvent.Success(message)
        }

        override fun onError(
            message: Message,
            throwable: Throwable,
        ) {
            events.value = events.value + NotificationEvent.Error(message, throwable)
        }
    }

    private suspend fun attachAccount(capability: AccountSettingsCapability) {
        activeSource =
            object : MicroblogDataSource by UnavailableMicroblogDataSource, DataSourceCapabilityProvider {
                override val authenticatedAccountKey: MicroBlogKey = accountKey
                override val authenticatedProfile: UiProfile = createSampleUser().copy(key = accountKey)
                override val capabilitySet: DataSourceCapabilitySet =
                    DataSourceCapabilitySet(accountSettings = capability)
            }
        repository.addAccount(UiAccount(accountKey, platformId), "credential")
        val record = requireNotNull(repository.find(accountKey))
        repository.getOrCreateDataSource(record)
    }

    private fun observePresenter(): ObservedStates {
        val presenter = AccountEditPresenter(accountKey)
        val flow = MutableStateFlow<AccountEditState?>(null)
        val job =
            scope.launch {
                moleculeFlow(RecompositionMode.Immediate) { presenter.body() }.collect { flow.value = it }
            }
        return ObservedStates(flow, job)
    }

    private class ObservedStates(
        private val flow: MutableStateFlow<AccountEditState?>,
        private val job: kotlinx.coroutines.Job,
    ) {
        fun current(): AccountEditState = requireNotNull(flow.value)

        suspend fun await(predicate: (AccountEditState) -> Boolean): AccountEditState =
            withTimeout(5_000) { flow.filterNotNull().first(predicate) }

        suspend fun cancel() {
            job.cancelAndJoin()
        }
    }

    private fun AccountEditState.form(): AccountEditFormState? = profileDraftState?.takeSuccess()

    private fun AccountEditState.textField(id: String): EditableFieldState.Text? =
        form()
            ?.sections
            ?.flatMap { it.fields }
            ?.filterIsInstance<EditableFieldState.Text>()
            ?.firstOrNull { it.id == id }

    private fun AccountEditState.toggleField(id: String): EditableFieldState.Toggle? =
        form()
            ?.sections
            ?.flatMap { it.fields }
            ?.filterIsInstance<EditableFieldState.Toggle>()
            ?.firstOrNull { it.id == id }

    private fun AccountEditState.kvField(id: String): EditableFieldState.KeyValueList? =
        form()
            ?.sections
            ?.flatMap { it.fields }
            ?.filterIsInstance<EditableFieldState.KeyValueList>()
            ?.firstOrNull { it.id == id }

    private fun AccountEditState.selectField(id: String): EditableFieldState.SingleSelect? =
        form()
            ?.sections
            ?.flatMap { it.fields }
            ?.filterIsInstance<EditableFieldState.SingleSelect>()
            ?.firstOrNull { it.id == id }

    private fun nostrRelayEntry(subtitle: UiText? = null): AccountSettingEntry.Navigation =
        AccountSettingEntry.Navigation(
            id = "nostr.relays",
            title = UiStrings.NostrManageRelays.asText(),
            subtitle = subtitle,
            icon = UiIcon.List,
            destination = AccountSettingDestination.NostrRelays(accountKey),
        )

    private fun sampleDraft(
        avatar: ProfileImageSlot? = ProfileImageSlot(supportsUpload = true, supportsUrlInput = true, canRemove = true),
        banner: ProfileImageSlot? = ProfileImageSlot(supportsUpload = true, supportsUrlInput = true, canRemove = true),
        dynamicEntries: ImmutableList<AccountSettingEntry> = persistentListOf(),
    ): AccountProfileDraft =
        AccountProfileDraft(
            avatar = avatar,
            banner = banner,
            displayName =
                ProfileTextSlot(
                    value = "Alice",
                    maxLength = 10,
                    lengthMode = TextLengthMode.CodePoints,
                    allowBlank = false,
                ),
            bio =
                ProfileTextSlot(
                    value = "Hello",
                    maxLength = 160,
                    lengthMode = TextLengthMode.CodePoints,
                    allowBlank = true,
                ),
            sections =
                persistentListOf(
                    AccountEditSection(
                        id = "profile",
                        title = UiStrings.AccountEditSectionProfileInfo.asText(),
                        fields =
                            persistentListOf(
                                AccountEditField.Text(
                                    id = "website",
                                    label = UiStrings.AccountEditFieldWebsite.asText(),
                                    value = "https://example.org",
                                    inputKind = AccountEditField.Text.InputKind.Url,
                                ),
                                AccountEditField.Text(
                                    id = "birthday",
                                    label = UiStrings.AccountEditFieldBirthday.asText(),
                                    value = "",
                                    inputKind = AccountEditField.Text.InputKind.Date,
                                ),
                                AccountEditField.Toggle(
                                    id = "locked",
                                    label = UiStrings.AccountEditFieldLocked.asText(),
                                    value = false,
                                ),
                                AccountEditField.KeyValueList(
                                    id = "fields",
                                    label = UiStrings.AccountEditFieldCustomFields.asText(),
                                    items = persistentListOf(AccountEditField.KeyValueList.Entry("Blog", "https://blog.example")),
                                    maxItems = 2,
                                    maxKeyLength = 5,
                                    maxValueLength = 30,
                                ),
                                AccountEditField.SingleSelect(
                                    id = "privacy",
                                    label = UiStrings.AccountEditFieldDefaultPrivacy.asText(),
                                    selectedId = "public",
                                    options =
                                        persistentListOf(
                                            AccountEditField.SingleSelect.Option("public", UiStrings.AccountEditPrivacyPublic.asText()),
                                            AccountEditField.SingleSelect.Option("private", UiStrings.AccountEditPrivacyPrivate.asText()),
                                        ),
                                    allowNone = false,
                                ),
                            ),
                    ),
                ),
            dynamicSettingEntries = dynamicEntries,
            revision = "rev-1",
            opaqueState = mapOf("unknown" to "keep"),
        )

    private class FakeAccountSettingsCapability(
        availability: AccountSettingsAvailability,
        entries: ImmutableList<AccountSettingEntry>,
        override val profileEditor: AccountProfileEditor?,
    ) : AccountSettingsCapability {
        override val availability: Flow<AccountSettingsAvailability> = MutableStateFlow(availability)
        override val settingEntries: Flow<ImmutableList<AccountSettingEntry>> = MutableStateFlow(entries)
    }

    private class FakeProfileEditor(
        private val onSave: suspend (AccountProfileDraft, AccountProfileSubmission) -> Unit = { _, _ -> },
        private val onLoad: suspend () -> AccountProfileDraft,
    ) : AccountProfileEditor {
        var loadDraftCalls: Int = 0
            private set

        override suspend fun loadDraft(): AccountProfileDraft {
            loadDraftCalls++
            return onLoad()
        }

        override suspend fun saveProfile(
            draft: AccountProfileDraft,
            submission: AccountProfileSubmission,
        ) {
            onSave(draft, submission)
        }
    }
}

package dev.dimension.flare.ui.presenter.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.dimension.flare.common.FileItem
import dev.dimension.flare.data.datasource.microblog.UnavailableMicroblogDataSource
import dev.dimension.flare.data.datasource.microblog.account.AccountEditField
import dev.dimension.flare.data.datasource.microblog.account.AccountEditValidationError
import dev.dimension.flare.data.datasource.microblog.account.AccountSettingEntry
import dev.dimension.flare.data.datasource.microblog.account.AccountSettingsAvailability
import dev.dimension.flare.data.datasource.microblog.account.ProfileImageChange
import dev.dimension.flare.data.datasource.microblog.account.TextLengthMode
import dev.dimension.flare.data.datasource.microblog.capabilities
import dev.dimension.flare.data.model.ProxyRef
import dev.dimension.flare.data.repository.AccountRepository
import dev.dimension.flare.data.repository.accountProvider
import dev.dimension.flare.data.repository.accountServiceProvider
import dev.dimension.flare.di.koinInject
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiAccount
import dev.dimension.flare.ui.model.UiMedia
import dev.dimension.flare.ui.model.UiState
import dev.dimension.flare.ui.model.UiText
import dev.dimension.flare.ui.model.takeSuccess
import dev.dimension.flare.ui.presenter.PresenterBase
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged

public class AccountEditPresenter(
    private val accountKey: MicroBlogKey,
) : PresenterBase<AccountEditState>() {
    private val accountRepository: AccountRepository by koinInject()
    private val accountProfileSaveUseCase: AccountProfileSaveUseCase by koinInject()

    @Composable
    override fun body(): AccountEditState {
        val accountType = remember(accountKey) { AccountType.Specific(accountKey) }
        val account by accountProvider(accountType = accountType, repository = accountRepository)
        val serviceState = accountServiceProvider(accountType = accountType, repository = accountRepository)
        val currentService = serviceState.takeSuccess()?.takeIf { it !== UnavailableMicroblogDataSource }
        val capability = currentService?.capabilities?.accountSettings
        val (availability, staticSettingEntries) =
            if (capability != null) {
                key(capability) {
                    val initialAvailability =
                        remember {
                            (capability.availability as? StateFlow<AccountSettingsAvailability>)?.value
                                ?: AccountSettingsAvailability()
                        }
                    val currentAvailability =
                        produceState(initialValue = initialAvailability) {
                            capability.availability
                                .catch { emit(AccountSettingsAvailability()) }
                                .distinctUntilChanged()
                                .collect { value = it }
                        }.value
                    val initialEntries =
                        remember {
                            (capability.settingEntries as? StateFlow<ImmutableList<AccountSettingEntry>>)?.value
                                ?: persistentListOf()
                        }
                    val currentEntries =
                        produceState(initialValue = initialEntries) {
                            capability.settingEntries
                                .catch { emit(persistentListOf()) }
                                .distinctUntilChanged()
                                .collect { value = it }
                        }.value
                    currentAvailability to currentEntries
                }
            } else {
                AccountSettingsAvailability() to persistentListOf()
            }
        val profileEditor = capability?.profileEditor

        var reloadTrigger by remember(accountKey, capability, profileEditor) { mutableIntStateOf(0) }
        var formSession by remember(accountKey, capability, profileEditor) { mutableStateOf<AccountEditFormSession?>(null) }
        var draftError by remember(accountKey, capability, profileEditor) { mutableStateOf<Throwable?>(null) }
        var isLoadingDraft by remember(accountKey, capability, profileEditor) { mutableStateOf(false) }

        LaunchedEffect(accountKey, capability, profileEditor, availability.canEditProfile, reloadTrigger) {
            if (!availability.canEditProfile || profileEditor == null) {
                formSession = null
                draftError = null
                isLoadingDraft = false
                return@LaunchedEffect
            }
            formSession = null
            draftError = null
            isLoadingDraft = true
            try {
                val draft = profileEditor.loadDraft()
                formSession = AccountEditFormSession(draft)
                isLoadingDraft = false
            } catch (cancelled: CancellationException) {
                isLoadingDraft = false
                throw cancelled
            } catch (error: Throwable) {
                draftError = error
                isLoadingDraft = false
            }
        }

        val currentFormState =
            remember(formSession, accountKey) {
                formSession?.toFormState(accountKey)
            }
        val profileDraftState: UiState<AccountEditFormState>? =
            when {
                !availability.canEditProfile || profileEditor == null -> null
                currentFormState != null -> UiState.Success(currentFormState)
                draftError != null -> UiState.Error(requireNotNull(draftError))
                else -> UiState.Loading()
            }
        val hasUnsavedChanges =
            availability.canEditProfile && formSession?.hasUnsavedChanges == true
        val canSave =
            availability.canEditProfile &&
                currentFormState != null &&
                hasUnsavedChanges &&
                !currentFormState.hasValidationErrors()
        val settingEntries =
            remember(staticSettingEntries, formSession) {
                mergeSettingEntries(
                    staticEntries = staticSettingEntries,
                    dynamicEntries = formSession?.initialDraft?.dynamicSettingEntries ?: persistentListOf(),
                )
            }

        fun updateSession(transform: (AccountEditFormSession) -> AccountEditFormSession) {
            if (!availability.canEditProfile) return
            val session = formSession ?: return
            val updated = transform(session)
            if (updated !== session) {
                formSession = updated
            }
        }

        return object : AccountEditState {
            override val account: UiState<UiAccount> = account
            override val availability: AccountSettingsAvailability = availability
            override val settingEntries: ImmutableList<AccountSettingEntry> = settingEntries
            override val profileDraftState: UiState<AccountEditFormState>? = profileDraftState
            override val hasUnsavedChanges: Boolean = hasUnsavedChanges
            override val canSave: Boolean = canSave

            override fun retryLoad() {
                if (isLoadingDraft || !availability.canEditProfile || profileEditor == null) return
                reloadTrigger += 1
            }

            override fun updateDisplayName(value: String) {
                updateSession { it.updateDisplayName(value) }
            }

            override fun updateBio(value: String) {
                updateSession { it.updateBio(value) }
            }

            override fun setAvatarFile(file: FileItem) {
                updateSession { it.setAvatarFile(file) }
            }

            override fun setAvatarUrl(url: String) {
                updateSession { it.setAvatarUrl(url) }
            }

            override fun removeAvatar() {
                updateSession { it.removeAvatar() }
            }

            override fun resetAvatar() {
                updateSession { it.resetAvatar() }
            }

            override fun setBannerFile(file: FileItem) {
                updateSession { it.setBannerFile(file) }
            }

            override fun setBannerUrl(url: String) {
                updateSession { it.setBannerUrl(url) }
            }

            override fun removeBanner() {
                updateSession { it.removeBanner() }
            }

            override fun resetBanner() {
                updateSession { it.resetBanner() }
            }

            override fun updateTextField(
                fieldId: String,
                value: String,
            ) {
                updateSession { it.updateTextField(fieldId, value) }
            }

            override fun updateToggleField(
                fieldId: String,
                value: Boolean,
            ) {
                updateSession { it.updateToggleField(fieldId, value) }
            }

            override fun updateKeyValueKey(
                fieldId: String,
                rowId: Long,
                key: String,
            ) {
                updateSession { it.updateKeyValueKey(fieldId, rowId, key) }
            }

            override fun updateKeyValueValue(
                fieldId: String,
                rowId: Long,
                value: String,
            ) {
                updateSession { it.updateKeyValueValue(fieldId, rowId, value) }
            }

            override fun addKeyValueItem(fieldId: String) {
                updateSession { it.addKeyValueItem(fieldId) }
            }

            override fun removeKeyValueItem(
                fieldId: String,
                rowId: Long,
            ) {
                updateSession { it.removeKeyValueItem(fieldId, rowId) }
            }

            override fun updateSingleSelectField(
                fieldId: String,
                selectedId: String?,
            ) {
                updateSession { it.updateSingleSelectField(fieldId, selectedId) }
            }

            override fun save(): Boolean {
                if (!availability.canEditProfile) return false
                val editor = profileEditor ?: return false
                val currentSession = formSession ?: return false
                val formState = currentSession.toFormState(accountKey)
                if (!currentSession.hasUnsavedChanges || formState.hasValidationErrors()) return false

                val submission = currentSession.toSubmission()
                val dispatched =
                    accountProfileSaveUseCase(
                        accountKey = accountKey,
                        editor = editor,
                        initialDraft = currentSession.initialDraft,
                        submission = submission,
                    )
                if (!dispatched) return false
                formSession = currentSession.afterSave(submission)
                return true
            }
        }
    }
}

@Immutable
public interface AccountEditState {
    public val account: UiState<UiAccount>
    public val availability: AccountSettingsAvailability
    public val settingEntries: ImmutableList<AccountSettingEntry>
    public val profileDraftState: UiState<AccountEditFormState>?
    public val hasUnsavedChanges: Boolean
    public val canSave: Boolean

    public fun retryLoad()

    public fun updateDisplayName(value: String)

    public fun updateBio(value: String)

    public fun setAvatarFile(file: FileItem)

    public fun setAvatarUrl(url: String)

    public fun removeAvatar()

    public fun resetAvatar()

    public fun setBannerFile(file: FileItem)

    public fun setBannerUrl(url: String)

    public fun removeBanner()

    public fun resetBanner()

    public fun updateTextField(
        fieldId: String,
        value: String,
    )

    public fun updateToggleField(
        fieldId: String,
        value: Boolean,
    )

    public fun updateKeyValueKey(
        fieldId: String,
        rowId: Long,
        key: String,
    )

    public fun updateKeyValueValue(
        fieldId: String,
        rowId: Long,
        value: String,
    )

    public fun addKeyValueItem(fieldId: String)

    public fun removeKeyValueItem(
        fieldId: String,
        rowId: Long,
    )

    public fun updateSingleSelectField(
        fieldId: String,
        selectedId: String?,
    )

    public fun save(): Boolean
}

@Immutable
public data class AccountEditFormState(
    public val banner: EditableImageState?,
    public val avatar: EditableImageState?,
    public val displayName: EditableTextState?,
    public val bio: EditableTextState?,
    public val sections: ImmutableList<EditableSectionState>,
)

@Immutable
public data class EditableImageState(
    public val currentImage: UiMedia.Image?,
    public val currentUrl: String?,
    public val proxy: ProxyRef,
    public val supportsUpload: Boolean,
    public val supportsUrlInput: Boolean,
    public val canRemove: Boolean,
    public val supportedMimeTypes: ImmutableList<String>?,
    public val maxSizeBytes: Long?,
    public val change: ProfileImageChange,
    public val error: AccountEditValidationError?,
)

@Immutable
public data class EditableKeyValueRow(
    public val id: Long,
    public val key: String,
    public val value: String,
)

@Immutable
public data class EditableTextState(
    public val value: String,
    public val currentLength: Int,
    public val maxLength: Int?,
    public val lengthMode: TextLengthMode,
    public val allowBlank: Boolean,
    public val placeholder: UiText?,
    public val error: AccountEditValidationError?,
)

@Immutable
public data class EditableSectionState(
    public val id: String,
    public val title: UiText?,
    public val fields: ImmutableList<EditableFieldState>,
)

@Immutable
public sealed interface EditableFieldState {
    public val id: String
    public val label: UiText
    public val description: UiText?
    public val error: AccountEditValidationError?

    @Immutable
    public data class Text(
        override val id: String,
        override val label: UiText,
        override val description: UiText?,
        public val value: String,
        public val placeholder: UiText?,
        public val currentLength: Int,
        public val maxLength: Int?,
        public val lengthMode: TextLengthMode,
        public val singleLine: Boolean,
        public val inputKind: AccountEditField.Text.InputKind,
        override val error: AccountEditValidationError?,
    ) : EditableFieldState

    @Immutable
    public data class Toggle(
        override val id: String,
        override val label: UiText,
        override val description: UiText?,
        public val value: Boolean,
        override val error: AccountEditValidationError?,
    ) : EditableFieldState

    @Immutable
    public data class KeyValueList(
        override val id: String,
        override val label: UiText,
        override val description: UiText?,
        public val items: ImmutableList<EditableKeyValueRow>,
        public val maxItems: Int,
        public val maxKeyLength: Int?,
        public val maxValueLength: Int?,
        public val keyPlaceholder: UiText?,
        public val valuePlaceholder: UiText?,
        override val error: AccountEditValidationError?,
    ) : EditableFieldState

    @Immutable
    public data class SingleSelect(
        override val id: String,
        override val label: UiText,
        override val description: UiText?,
        public val selectedId: String?,
        public val options: ImmutableList<AccountEditField.SingleSelect.Option>,
        public val allowNone: Boolean,
        override val error: AccountEditValidationError?,
    ) : EditableFieldState
}

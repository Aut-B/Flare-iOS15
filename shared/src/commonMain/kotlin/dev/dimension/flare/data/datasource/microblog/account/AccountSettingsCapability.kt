package dev.dimension.flare.data.datasource.microblog.account

import androidx.compose.runtime.Immutable
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiIcon
import dev.dimension.flare.ui.model.UiText
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.serialization.Serializable
import kotlin.native.HiddenFromObjC

@HiddenFromObjC
public interface AccountSettingsDataSource {
    public val accountSettingsCapability: AccountSettingsCapability
}

@Immutable
public data class AccountSettingsAvailability(
    public val canEditProfile: Boolean = false,
    public val hasAccountSettings: Boolean = false,
) {
    public val isAvailable: Boolean
        get() = canEditProfile || hasAccountSettings
}

@HiddenFromObjC
public interface AccountSettingsCapability {
    /** Synchronous/in-memory availability flow; must not trigger network calls or boot plugin JS engines. */
    public val availability: Flow<AccountSettingsAvailability>

    /** Static account setting entries that do not depend on loading remote profile drafts. */
    public val settingEntries: Flow<ImmutableList<AccountSettingEntry>>
        get() = flowOf(persistentListOf())

    /** Profile editor; null when profile editing is unsupported (for example read-only Nostr npub). */
    public val profileEditor: AccountProfileEditor?
        get() = null
}

@HiddenFromObjC
public interface AccountProfileEditor {
    /** Loads the raw editable profile draft (not rendered cached UI state). */
    public suspend fun loadDraft(): AccountProfileDraft

    /** Submits edited profile values and updates local user cache upon success. */
    public suspend fun saveProfile(
        draft: AccountProfileDraft,
        submission: AccountProfileSubmission,
    )
}

@Immutable
public sealed interface AccountSettingEntry {
    public val id: String
    public val title: UiText
    public val subtitle: UiText?
    public val icon: UiIcon

    @Immutable
    public data class Navigation(
        override val id: String,
        override val title: UiText,
        override val subtitle: UiText? = null,
        override val icon: UiIcon,
        public val destination: AccountSettingDestination,
    ) : AccountSettingEntry
}

@Immutable
@Serializable
public sealed interface AccountSettingDestination {
    @Immutable
    @Serializable
    public data class NostrRelays(
        public val accountKey: MicroBlogKey,
    ) : AccountSettingDestination

    @Immutable
    @Serializable
    public data class PluginSettingsPage(
        public val pluginId: String,
        public val title: UiText,
    ) : AccountSettingDestination

    @Immutable
    @Serializable
    public data class ExternalUrl(
        public val url: String,
    ) : AccountSettingDestination
}

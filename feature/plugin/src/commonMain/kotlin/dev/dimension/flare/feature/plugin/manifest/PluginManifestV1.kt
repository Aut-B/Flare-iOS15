package dev.dimension.flare.feature.plugin.manifest

import dev.dimension.flare.feature.plugin.abi.PluginAbiV1
import dev.dimension.flare.feature.plugin.wire.ComposeConfigV2
import dev.dimension.flare.feature.plugin.wire.HostIconV1
import dev.dimension.flare.feature.plugin.wire.MediaLayoutV1
import dev.dimension.flare.feature.plugin.wire.PageDirectionV1
import dev.dimension.flare.feature.plugin.wire.TimelineDisplayV1
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlin.native.HiddenFromObjC

@HiddenFromObjC
@Serializable
public data class PluginManifestV1(
    val schemaVersion: Int = PluginAbiV1.MANIFEST_SCHEMA_VERSION,
    val apiVersion: Int,
    val id: String,
    val version: String,
    val defaultLocale: String = "en",
    val name: PluginTextV1,
    val description: PluginTextV1? = null,
    val permissions: PluginPermissionsV1 = PluginPermissionsV1(),
    val platform: PluginPlatformManifestV1? = null,
    val translation: PluginTranslationManifestV1? = null,
    val settings: PluginSettingsManifestV1? = null,
    val platformExtension: PluginPlatformExtensionManifestV1? = null,
    val timelineProcessor: PluginTimelineProcessorManifestV1? = null,
    /** Editor hint only; the Host never resolves this URL. */
    @SerialName("\$schema")
    val schema: String? = null,
)

@HiddenFromObjC
@Serializable
public data class PluginPermissionsV1(
    val authOrigins: Set<String> = emptySet(),
    val mediaNetwork: Boolean = false,
    val httpOrigins: Set<String> = emptySet(),
) {
    // A legacy grant contains only exact HTTPS origins, so it cannot approve remote media.
    @Transient
    internal val timelineProcessorGrant: Set<String> = if (mediaNetwork) httpOrigins + "mediaNetwork" else httpOrigins
}

@HiddenFromObjC
@Serializable
public data class PluginPlatformManifestV1(
    val id: String,
    val name: PluginTextV1,
    val description: PluginTextV1? = null,
    val detector: DetectorManifestV1? = null,
    val loginMethods: List<LoginMethodManifestV1> = emptyList(),
    @Serializable(with = KnownManifestCapabilitiesV1Serializer::class)
    val capabilities: Map<String, CapabilityManifestV1> = emptyMap(),
    val timelines: List<TimelineManifestV1> = emptyList(),
    val profileTabs: List<ProfileTabManifestV1> = emptyList(),
    val searchTabs: List<SearchTabManifestV1> = emptyList(),
    val deepLinks: List<DeepLinkManifestV1> = emptyList(),
    val composeDefaults: ComposeConfigV2? = null,
    val guest: GuestManifestV1? = null,
    val credentialSchemaVersion: Int = 1,
    val timelineSchemaVersion: Int = 1,
    val composeDefaultsV3: ComposeConfigV2? = null,
    val recommendedOrigins: List<RecommendedOriginManifestV1> = emptyList(),
    val allowCustomOrigin: Boolean = true,
    val mediaLayout: MediaLayoutV1? = null,
    val showGalleryContent: Boolean? = null,
)

@HiddenFromObjC
@Serializable
public data class RecommendedOriginManifestV1(
    val origin: String,
    val name: PluginTextV1? = null,
    val description: PluginTextV1? = null,
)

@HiddenFromObjC
@Serializable
public data class DetectorManifestV1(
    val priority: Int = 0,
)

@HiddenFromObjC
@Serializable
public data class GuestManifestV1(
    val enabled: Boolean = true,
    val origin: String? = null,
)

@HiddenFromObjC
@Serializable
public data class CapabilityManifestV1(
    val operations: Map<String, CapabilityOperationManifestV1>,
    val notificationFilters: Set<NotificationFilterKindV1> = emptySet(),
    val relationActions: Set<RelationActionKindV1> = emptySet(),
    val authOrigins: Set<String> = emptySet(),
    val challengeProbes: List<CookieProbeManifestV1> = emptyList(),
)

@HiddenFromObjC
@Serializable
public enum class NotificationFilterKindV1 {
    @SerialName("all")
    All,

    @SerialName("mention")
    Mention,

    @SerialName("comment")
    Comment,

    @SerialName("like")
    Like,
}

@HiddenFromObjC
@Serializable
public enum class RelationActionKindV1 {
    @SerialName("follow")
    Follow,

    @SerialName("block")
    Block,

    @SerialName("mute")
    Mute,
}

@HiddenFromObjC
@Serializable
public data class CapabilityOperationManifestV1(
    val directions: Set<PageDirectionV1> = emptySet(),
)

@HiddenFromObjC
@Serializable
public data class TimelineManifestV1(
    val id: String,
    val title: PluginTextV1,
    val icon: HostIconV1 = HostIconV1.Home,
    val display: TimelineDisplayV1 = TimelineDisplayV1.List,
    val parameters: Map<String, String> = emptyMap(),
    val defaultForNewAccount: Boolean = false,
)

@HiddenFromObjC
@Serializable
public data class ProfileTabManifestV1(
    val id: String,
    val title: PluginTextV1,
    val icon: HostIconV1 = HostIconV1.Profile,
    val display: TimelineDisplayV1 = TimelineDisplayV1.List,
    val parameters: Map<String, String> = emptyMap(),
    val selfOnly: Boolean = false,
)

@HiddenFromObjC
@Serializable
public enum class SearchTabKindV1 {
    @SerialName("timeline")
    Timeline,

    @SerialName("gallery")
    Gallery,

    @SerialName("users")
    Users,

    @SerialName("hashtags")
    Hashtags,
}

@HiddenFromObjC
@Serializable
public data class SearchTabFilterOptionManifestV1(
    val id: String,
    val title: PluginTextV1,
)

@HiddenFromObjC
@Serializable
public data class SearchTabFilterManifestV1(
    val options: List<SearchTabFilterOptionManifestV1>,
    val defaultOptionId: String,
)

@HiddenFromObjC
@Serializable
public data class SearchTabManifestV1(
    val id: String,
    val title: PluginTextV1,
    val kind: SearchTabKindV1,
    val filter: SearchTabFilterManifestV1? = null,
    val parameters: Map<String, String> = emptyMap(),
)

@HiddenFromObjC
@Serializable
public enum class LoginInteractionV1 {
    OAuth,
    Password,
    CredentialImport,
    WebCookie,
    Form,
    QrCode,
}

@HiddenFromObjC
@Serializable
public data class LoginMethodManifestV1(
    val id: String,
    val interaction: LoginInteractionV1,
    val title: PluginTextV1,
    val description: PluginTextV1? = null,
    val fields: List<LoginFieldManifestV1> = emptyList(),
    val cookie: WebCookieManifestV1? = null,
)

@HiddenFromObjC
@Serializable
public enum class LoginFieldTypeV1 {
    Text,
    Username,
    Password,
    Otp,
    Secret,
}

@HiddenFromObjC
@Serializable
public data class LoginFieldManifestV1(
    val id: String,
    val type: LoginFieldTypeV1,
    val label: PluginTextV1,
    val placeholder: PluginTextV1? = null,
    val required: Boolean = true,
)

@HiddenFromObjC
@Serializable
public data class WebCookieManifestV1(
    val startUrl: String,
    val probes: List<CookieProbeManifestV1>,
)

@HiddenFromObjC
@Serializable
public data class CookieProbeManifestV1(
    val url: String,
    val cookies: List<CookieRequirementManifestV1>,
)

@HiddenFromObjC
@Serializable
public data class CookieRequirementManifestV1(
    val name: String,
    val required: Boolean = true,
)

@HiddenFromObjC
@Serializable
public data class DeepLinkManifestV1(
    val origin: String = PluginAbiV1.ACCOUNT_ORIGIN,
    val path: List<DeepLinkPathSegmentV1>,
    val target: DeepLinkTargetV1,
)

@HiddenFromObjC
@Serializable
public sealed interface DeepLinkPathSegmentV1 {
    @Serializable
    @SerialName("literal")
    public data class Literal(
        val value: String,
    ) : DeepLinkPathSegmentV1

    @Serializable
    @SerialName("capture")
    public data class Capture(
        val name: String,
    ) : DeepLinkPathSegmentV1
}

@HiddenFromObjC
@Serializable
public enum class DeepLinkTargetTypeV1 {
    Profile,
    Post,
    Timeline,
    Browser,
}

@HiddenFromObjC
@Serializable
public data class DeepLinkTargetV1(
    val type: DeepLinkTargetTypeV1,
    val value: String? = null,
)

@HiddenFromObjC
@Serializable
public data class PluginMethodTableV1(
    val apiVersion: Int,
    val methods: Set<String>,
)

@HiddenFromObjC
@Serializable
public data class PluginTranslationManifestV1(
    val apiVersion: Int = 1,
    val cache: PluginTranslationCacheManifestV1 = PluginTranslationCacheManifestV1(),
)

@HiddenFromObjC
@Serializable
public data class PluginTranslationCacheManifestV1(
    val storageNamespaces: List<String>? = null,
)

@HiddenFromObjC
@Serializable
public data class PluginSettingsManifestV1(
    val entry: String,
    val bridgeVersion: Int = 1,
)

@HiddenFromObjC
@Serializable
public data class PluginPlatformExtensionManifestV1(
    val apiVersion: Int = 1,
    val targets: List<PluginExtensionTargetV1>,
    val actions: List<PluginExtensionActionV1>,
)

@HiddenFromObjC
@Serializable
public data class PluginExtensionTargetV1(
    val platformId: String,
    val authOrigins: Set<String>,
)

@HiddenFromObjC
@Serializable
public data class PluginExtensionActionV1(
    val id: String,
    val title: PluginTextV1,
    val description: PluginTextV1? = null,
    /** When present, foreground catch-up may run once per date in this timezone. */
    val dailyTimeZone: String? = null,
    /** Empty means all declared targets, preserving existing v2 packages. */
    val platformIds: Set<String> = emptySet(),
)

@HiddenFromObjC
@Serializable
public data class PluginTimelineProcessorManifestV1(
    val apiVersion: Int = 1,
    val maxBatchSize: Int = 20,
    val filter: PluginTimelineFilterManifestV1? = null,
    val cache: PluginTranslationCacheManifestV1 = PluginTranslationCacheManifestV1(),
)

@HiddenFromObjC
@Serializable
public data class PluginTimelineFilterManifestV1(
    val containsAny: List<String> = emptyList(),
    val regex: String? = null,
    val linkHosts: List<String> = emptyList(),
    val requireLinks: Boolean = false,
)

/** Social-only adapters call this after filtering plugins with no social platform. */
public val PluginManifestV1.socialPlatform: PluginPlatformManifestV1
    get() = requireNotNull(platform) { "Plugin has no social platform" }

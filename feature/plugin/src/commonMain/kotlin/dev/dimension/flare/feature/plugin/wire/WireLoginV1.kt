package dev.dimension.flare.feature.plugin.wire

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlin.native.HiddenFromObjC

@HiddenFromObjC
@Serializable
public data class DetectorRequestV1(
    val origin: String,
)

@HiddenFromObjC
@Serializable
public enum class DetectorMatchV1 {
    @SerialName("none")
    None,

    @SerialName("compatible")
    Compatible,

    @SerialName("exact")
    Exact,
}

@HiddenFromObjC
@Serializable
public data class DetectorResultV1(
    val match: DetectorMatchV1,
    val canonicalOrigin: String,
    val software: String? = null,
    val instance: InstanceMetadataV1? = null,
) {
    public val compatibleMode: Boolean
        get() = match == DetectorMatchV1.Compatible
}

@HiddenFromObjC
@Serializable
public data class InstanceMetadataV1(
    val domain: String,
    val title: String = domain,
    val description: String? = null,
    val iconUrl: String? = null,
    val bannerUrl: String? = null,
    val usersCount: Long? = null,
    val registrationEnabled: Boolean? = null,
)

@HiddenFromObjC
@Serializable
public data class LoginBeginRequestV1(
    val methodId: String,
    val origin: String,
    val flowId: String,
    val state: String? = null,
    val redirectUri: String? = null,
    val values: Map<String, String> = emptyMap(),
)

@HiddenFromObjC
@Serializable
public data class LoginResumeRequestV1(
    val methodId: String,
    val origin: String,
    val flowId: String,
    val redirectUri: String? = null,
    val callbackParameters: Map<String, String> = emptyMap(),
    val pendingPayload: JsonElement? = null,
)

@HiddenFromObjC
@Serializable
public data class CookieSnapshotV1(
    val cookies: List<CookieValueV1>,
    val userAgent: String? = null,
)

@HiddenFromObjC
@Serializable
public data class CookieValueV1(
    val sourceUrl: String,
    val name: String,
    val value: String,
    val attributes: CookieAttributesV2? = null,
)

@HiddenFromObjC
@Serializable
public data class CookieAttributesV2(
    val domain: String? = null,
    val hostOnly: Boolean? = null,
    val path: String? = null,
    val expiresAt: Long? = null,
    val session: Boolean? = null,
    val secure: Boolean? = null,
    val httpOnly: Boolean? = null,
    val sameSite: String? = null,
)

@HiddenFromObjC
@Serializable
public data class CookieCheckRequestV1(
    val methodId: String,
    val origin: String,
    val flowId: String,
    val cookies: CookieSnapshotV1,
    val pendingPayload: JsonElement? = null,
    val userAgent: String? = null,
)

@HiddenFromObjC
@Serializable
public data class SessionChallengeCompleteRequestV1(
    val challengeUrl: String,
    val cookies: CookieSnapshotV1,
    val userAgent: String? = null,
    val pendingPayload: JsonElement? = null,
)

@HiddenFromObjC
@Serializable
public sealed interface SessionChallengeResultV1 {
    @Serializable
    @SerialName("pending")
    public data class Pending(
        val pendingPayload: JsonElement? = null,
    ) : SessionChallengeResultV1

    @Serializable
    @SerialName("completed")
    public data object Completed : SessionChallengeResultV1
}

@HiddenFromObjC
@Serializable
public data class QrPollRequestV2(
    val methodId: String,
    val origin: String,
    val flowId: String,
    val pendingPayload: JsonElement,
)

@HiddenFromObjC
@Serializable
public sealed interface LoginTransitionV1 {
    @Serializable
    @SerialName("pending")
    public data class Pending(
        val pendingPayload: JsonElement? = null,
    ) : LoginTransitionV1

    @Serializable
    @SerialName("externalBrowser")
    public data class ExternalBrowser(
        val url: String,
        val pendingPayload: JsonElement,
    ) : LoginTransitionV1

    @Serializable
    @SerialName("webCookie")
    public data class WebCookie(
        val startUrl: String,
    ) : LoginTransitionV1

    @Serializable
    @SerialName("qrCode")
    public data class QrCode(
        val content: String,
        val expiresInMillis: Long,
        val pendingPayload: JsonElement,
        val pollIntervalMillis: Long = 2_000,
    ) : LoginTransitionV1

    @Serializable
    @SerialName("qrPending")
    public data class QrPending(
        val scanned: Boolean,
        val pendingPayload: JsonElement? = null,
    ) : LoginTransitionV1

    @Serializable
    @SerialName("qrExpired")
    public data object QrExpired : LoginTransitionV1

    @Serializable
    @SerialName("success")
    public data class Success(
        val value: LoginSuccessV1,
    ) : LoginTransitionV1
}

@HiddenFromObjC
@Serializable
public data class LoginSuccessV1(
    val accountId: String,
    val origin: String,
    val credential: JsonElement,
    val profile: ProfileV1,
    @Serializable(with = KnownCapabilitySetsV1Serializer::class)
    val capabilities: Map<String, Set<String>>,
    val composeConfig: ComposeConfigV2? = null,
    val composeConfigV3: ComposeConfigV2? = null,
)

@HiddenFromObjC
@Serializable
public data class AccountCapabilitiesV1(
    @Serializable(with = KnownCapabilitySetsV1Serializer::class)
    val capabilities: Map<String, Set<String>>,
    val composeConfig: ComposeConfigV2? = null,
    val composeConfigV3: ComposeConfigV2? = null,
)

@HiddenFromObjC
@Serializable
public data class AccountCapabilitiesRequestV1(
    val previous: AccountCapabilitiesV1,
)

@HiddenFromObjC
@Serializable
public data class AccountPluginSnapshotV1(
    val pluginId: String,
    val platformId: String,
    val packageHash: String,
    val origin: String,
    val accountId: String,
    val profile: ProfileV1,
    @Serializable(with = KnownCapabilitySetsV1Serializer::class)
    val manifestCapabilities: Map<String, Set<String>>,
    @Serializable(with = KnownCapabilitySetsV1Serializer::class)
    val negotiatedCapabilities: Map<String, Set<String>>,
    val composeConfig: ComposeConfigV2? = null,
    val credentialSchemaVersion: Int,
    val composeConfigV3: ComposeConfigV2? = null,
    val capabilitiesPackageHash: String? = null,
)

/** Host-owned credential envelope persisted in Flare's account store. */
@HiddenFromObjC
@Serializable
public data class PluginAccountCredentialV1(
    val snapshot: AccountPluginSnapshotV1,
    val credential: JsonElement,
    val sessionEpoch: String? = null,
    val credentialRevision: String? = null,
)

package dev.dimension.flare.data.platform

import kotlinx.serialization.Serializable
import kotlin.native.HiddenFromObjC

@Serializable
public data class FanboxStoredCookie(
    val name: String,
    val value: String,
    val domain: String,
    val hostOnly: Boolean = false,
    val path: String = "/",
    val expiresAtEpochMillis: Long? = null,
    val secure: Boolean = true,
    val httpOnly: Boolean = false,
)

@Serializable
public data class FanboxCredential(
    val sessionId: String,
    val csrfToken: String? = null,
    val userId: String,
    val creatorId: String? = null,
    val name: String? = null,
    val iconUrl: String? = null,
    val showAdultContent: Boolean = false,
    val isSupporter: Boolean = false,
    val isCreator: Boolean = false,
    val cookies: List<FanboxStoredCookie> = emptyList(),
    val cookiesMigrated: Boolean = false,
    val userAgent: String? = null,
    val popPrivateKeyJwk: String? = null,
)

@HiddenFromObjC
public const val FANBOX_HOST: String = "fanbox.cc"

@HiddenFromObjC
public const val FANBOX_WEB_HOST: String = "www.fanbox.cc"

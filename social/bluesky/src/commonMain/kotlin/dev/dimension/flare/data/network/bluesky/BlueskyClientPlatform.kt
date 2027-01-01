package dev.dimension.flare.data.network.bluesky

internal expect val blueskyClientPlatform: String

internal expect val supportsBlueskyGeolocation: Boolean

internal expect fun defaultBlueskyLocaleTag(): String?

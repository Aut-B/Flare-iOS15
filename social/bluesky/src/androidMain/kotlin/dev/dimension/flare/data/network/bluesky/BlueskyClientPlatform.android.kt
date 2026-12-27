package dev.dimension.flare.data.network.bluesky

import dev.dimension.flare.common.Locale

internal actual val blueskyClientPlatform: String = "android"

internal actual val supportsBlueskyGeolocation: Boolean = true

internal actual fun defaultBlueskyLocaleTag(): String? = Locale.language

package dev.dimension.flare.data.network.bluesky

internal actual val blueskyClientPlatform: String = "web"

// ip.bsky.app/geolocation only grants CORS to https://bsky.app, so browser requests would always fail CORS.
internal actual val supportsBlueskyGeolocation: Boolean = false

// Browser fetch already attaches the real Accept-Language; Locale.language on wasmJs is currently fixed to "en".
internal actual fun defaultBlueskyLocaleTag(): String? = null

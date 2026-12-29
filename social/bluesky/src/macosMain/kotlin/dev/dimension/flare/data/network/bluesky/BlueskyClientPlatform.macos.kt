package dev.dimension.flare.data.network.bluesky

import dev.dimension.flare.common.Locale
import platform.Foundation.NSLocale
import platform.Foundation.preferredLanguages

internal actual val blueskyClientPlatform: String = "web"

internal actual val supportsBlueskyGeolocation: Boolean = true

internal actual fun defaultBlueskyLocaleTag(): String? =
    preferredAppleLanguageTag(NSLocale.preferredLanguages.filterIsInstance<String>()) ?: Locale.language

package dev.dimension.flare.data.model

import androidx.compose.runtime.Immutable
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.PluginMediaPermissions
import dev.dimension.flare.ui.model.UiIcon
import dev.dimension.flare.ui.model.UiMedia
import dev.dimension.flare.ui.model.isSafePluginUrl
import dev.dimension.flare.ui.model.toUiImage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Immutable
@Serializable
public sealed class IconType {
    @Immutable
    @Serializable
    public data class Avatar(
        @SerialName("userKey")
        val accountKey: MicroBlogKey,
    ) : IconType()

    @Immutable
    @Serializable
    public data class Url(
        val url: String,
        val fallback: UiIcon? = null,
        val proxy: ProxyRef = ProxyRef.Global,
        val pluginId: String? = null,
    ) : IconType() {
        public constructor(url: String) : this(url = url, fallback = null)

        public constructor(url: String, fallback: UiIcon?) : this(url, fallback, ProxyRef.Global, null)

        public val image: UiMedia.Image? get() = imageWhenAllowed(pluginId?.let(PluginMediaPermissions::isAllowed) ?: true)

        public fun observeImage(): Flow<UiMedia.Image?> =
            pluginId?.let { PluginMediaPermissions.observe(it).map(::imageWhenAllowed) } ?: flowOf(image)

        private fun imageWhenAllowed(allowed: Boolean): UiMedia.Image? =
            if (allowed && (pluginId == null || url.isSafePluginUrl())) url.toUiImage(proxy = proxy) else null
    }

    @Immutable
    @Serializable
    public data class FavIcon(
        val host: String,
    ) : IconType()

    @Immutable
    @Serializable
    public data class Material(
        val icon: UiIcon,
    ) : IconType()

    @Immutable
    @Serializable
    public data class Mixed(
        val icon: UiIcon,
        @SerialName("userKey")
        val accountKey: MicroBlogKey,
    ) : IconType()
}

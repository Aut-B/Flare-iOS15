package dev.dimension.flare.common

import android.os.Build
import coil3.ImageLoader
import coil3.decode.BitmapFactoryDecoder
import coil3.decode.Decoder
import coil3.decode.StaticImageDecoder
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import dev.dimension.flare.ui.component.staticFirstFrame

internal class StaticFirstFrameBypassDecoderFactory(
    private val delegate: Decoder.Factory,
) : Decoder.Factory {
    override fun create(
        result: SourceFetchResult,
        options: Options,
        imageLoader: ImageLoader,
    ): Decoder? =
        if (options.staticFirstFrame) {
            null
        } else {
            delegate.create(result, options, imageLoader)
        }
}

internal class StaticFirstFrameDecoderFactory : Decoder.Factory {
    private val delegate: Decoder.Factory =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            StaticImageDecoder.Factory()
        } else {
            BitmapFactoryDecoder.Factory()
        }

    override fun create(
        result: SourceFetchResult,
        options: Options,
        imageLoader: ImageLoader,
    ): Decoder? =
        if (options.staticFirstFrame) {
            delegate.create(result, options, imageLoader)
        } else {
            null
        }
}

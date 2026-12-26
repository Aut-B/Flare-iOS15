package dev.dimension.flare.feature.plugin.authoring

import java.util.zip.DataFormatException
import java.util.zip.Inflater

private const val BUNDLED_PLUGIN_SDK_RESOURCE =
    "/dev/dimension/flare/feature/plugin/authoring/bundled-plugin-sdk.deflate"
private val DEFLATE_DUMMY_BYTE = byteArrayOf(0)

internal actual fun loadBundledPluginSdkBytes(): ByteArray =
    checkNotNull(BundledPluginSdk::class.java.getResourceAsStream(BUNDLED_PLUGIN_SDK_RESOURCE)) {
        "Missing bundled plugin SDK resource: $BUNDLED_PLUGIN_SDK_RESOURCE"
    }.use { it.readBytes() }

internal actual fun inflateRawDeflate(
    compressed: ByteArray,
    expectedSize: Int,
): ByteArray {
    require(compressed.isNotEmpty()) { "Bundled plugin SDK compressed payload is empty" }
    require(expectedSize >= 0) { "Invalid bundled plugin SDK uncompressed size: $expectedSize" }
    val output = ByteArray(expectedSize)
    val inflater = Inflater(true)
    try {
        inflater.setInput(compressed)
        var offset = 0
        var fedDummyByte = false
        while (offset < expectedSize && !inflater.finished()) {
            val count = inflater.inflate(output, offset, expectedSize - offset)
            offset += count
            if (count == 0 && !inflater.finished()) {
                if (inflater.needsInput() && !fedDummyByte) {
                    inflater.setInput(DEFLATE_DUMMY_BYTE)
                    fedDummyByte = true
                } else {
                    throw IllegalArgumentException("Truncated or incomplete bundled plugin SDK deflate stream")
                }
            }
        }
        if (offset != expectedSize) {
            throw IllegalArgumentException(
                "Bundled plugin SDK size mismatch: expected $expectedSize, got $offset",
            )
        }
        if (!inflater.finished()) {
            val probe = ByteArray(1)
            while (!inflater.finished()) {
                val extra = inflater.inflate(probe, 0, 1)
                if (extra > 0) {
                    throw IllegalArgumentException(
                        "Decompressed bundled plugin SDK exceeds expected size $expectedSize",
                    )
                }
                if (extra == 0 && !inflater.finished()) {
                    if (inflater.needsInput() && !fedDummyByte) {
                        inflater.setInput(DEFLATE_DUMMY_BYTE)
                        fedDummyByte = true
                    } else {
                        throw IllegalArgumentException("Truncated or incomplete bundled plugin SDK deflate stream")
                    }
                }
            }
        }
        return output
    } catch (e: DataFormatException) {
        throw IllegalArgumentException("Corrupt bundled plugin SDK deflate stream", e)
    } finally {
        inflater.end()
    }
}

@file:OptIn(ExperimentalForeignApi::class)

package dev.dimension.flare.feature.plugin.authoring

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import platform.zlib.MAX_WBITS
import platform.zlib.Z_NO_FLUSH
import platform.zlib.Z_OK
import platform.zlib.Z_STREAM_END
import platform.zlib.inflate
import platform.zlib.inflateEnd
import platform.zlib.inflateInit2
import platform.zlib.z_stream

private const val BMP_CODE_OFFSET = 0x0100
private const val BMP_MASK = 0x7FFF

internal actual fun loadBundledPluginSdkBytes(): ByteArray {
    val result = ByteArray(BUNDLED_PLUGIN_SDK_COMPRESSED_SIZE)
    var bitBuffer = 0
    var bitCount = 0
    var outIndex = 0
    for (chunk in BUNDLED_PLUGIN_SDK_APPLE_CHUNKS) {
        for (i in 0 until chunk.length) {
            val value = chunk[i].code - BMP_CODE_OFFSET
            require(value in 0..BMP_MASK) { "Invalid bundled plugin SDK chunk character code: ${chunk[i].code}" }
            bitBuffer = bitBuffer or (value shl bitCount)
            bitCount += 15
            while (bitCount >= 8 && outIndex < result.size) {
                result[outIndex++] = (bitBuffer and 0xFF).toByte()
                bitBuffer = bitBuffer ushr 8
                bitCount -= 8
            }
        }
    }
    require(outIndex == result.size) {
        "Bundled plugin SDK compressed size mismatch: expected ${result.size}, got $outIndex"
    }
    return result
}

internal actual fun inflateRawDeflate(
    compressed: ByteArray,
    expectedSize: Int,
): ByteArray {
    require(compressed.isNotEmpty()) { "Bundled plugin SDK compressed payload is empty" }
    require(expectedSize >= 0) { "Invalid bundled plugin SDK uncompressed size: $expectedSize" }
    val output = ByteArray(expectedSize)
    memScoped {
        val stream = alloc<z_stream>()
        stream.zalloc = null
        stream.zfree = null
        stream.opaque = null
        stream.next_in = null
        stream.avail_in = 0u
        stream.next_out = null
        stream.avail_out = 0u
        val initResult = inflateInit2(stream.ptr, -MAX_WBITS)
        if (initResult != Z_OK) {
            throw IllegalArgumentException("Failed to initialize zlib inflater: $initResult")
        }
        try {
            compressed.usePinned { inPinned ->
                stream.next_in = inPinned.addressOf(0).reinterpret<UByteVar>()
                stream.avail_in = compressed.size.toUInt()
                var offset = 0
                var lastStatus = Z_OK
                if (expectedSize > 0) {
                    output.usePinned { outPinned ->
                        while (offset < expectedSize && lastStatus != Z_STREAM_END) {
                            val remaining = expectedSize - offset
                            stream.next_out = outPinned.addressOf(offset).reinterpret<UByteVar>()
                            stream.avail_out = remaining.toUInt()
                            lastStatus = inflate(stream.ptr, Z_NO_FLUSH)
                            val produced = remaining - stream.avail_out.toInt()
                            offset += produced
                            if (lastStatus != Z_OK && lastStatus != Z_STREAM_END) {
                                throw IllegalArgumentException(
                                    "Corrupt bundled plugin SDK deflate stream (zlib status $lastStatus)",
                                )
                            }
                            if (produced == 0 && lastStatus != Z_STREAM_END) {
                                throw IllegalArgumentException("Truncated or incomplete bundled plugin SDK deflate stream")
                            }
                        }
                    }
                }
                if (offset != expectedSize) {
                    throw IllegalArgumentException(
                        "Bundled plugin SDK size mismatch: expected $expectedSize, got $offset",
                    )
                }
                if (lastStatus != Z_STREAM_END) {
                    val probe = ByteArray(1)
                    probe.usePinned { probePinned ->
                        stream.next_out = probePinned.addressOf(0).reinterpret<UByteVar>()
                        stream.avail_out = 1u
                        lastStatus = inflate(stream.ptr, Z_NO_FLUSH)
                    }
                    val extra = 1 - stream.avail_out.toInt()
                    if (extra > 0) {
                        throw IllegalArgumentException(
                            "Decompressed bundled plugin SDK exceeds expected size $expectedSize",
                        )
                    }
                    if (lastStatus != Z_STREAM_END) {
                        throw IllegalArgumentException(
                            "Truncated or corrupt bundled plugin SDK deflate stream (zlib status $lastStatus)",
                        )
                    }
                }
            }
        } finally {
            inflateEnd(stream.ptr)
        }
    }
    return output
}

@file:OptIn(ExperimentalForeignApi::class)

package dev.dimension.flare.data.database.cache

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.UByteVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import platform.zlib.MAX_WBITS
import platform.zlib.Z_BEST_SPEED
import platform.zlib.Z_DEFAULT_STRATEGY
import platform.zlib.Z_DEFLATED
import platform.zlib.Z_FINISH
import platform.zlib.Z_NO_FLUSH
import platform.zlib.Z_OK
import platform.zlib.Z_STREAM_END
import platform.zlib.deflate
import platform.zlib.deflateEnd
import platform.zlib.deflateInit2
import platform.zlib.inflate
import platform.zlib.inflateEnd
import platform.zlib.inflateInit2
import platform.zlib.z_stream

internal actual fun compressCacheBlob(raw: ByteArray): ByteArray {
    if (raw.size < CACHE_BLOB_COMPRESSION_THRESHOLD) {
        return wrapRawCacheBlob(raw)
    }
    memScoped {
        val stream = alloc<z_stream>()
        stream.zalloc = null
        stream.zfree = null
        stream.opaque = null
        stream.next_in = null
        stream.avail_in = 0u
        stream.next_out = null
        stream.avail_out = 0u
        val initResult =
            deflateInit2(
                stream.ptr,
                Z_BEST_SPEED,
                Z_DEFLATED,
                -MAX_WBITS,
                8,
                Z_DEFAULT_STRATEGY,
            )
        if (initResult != Z_OK) {
            return wrapRawCacheBlob(raw)
        }
        try {
            raw.usePinned { rawPinned ->
                stream.next_in = rawPinned.addressOf(0).reinterpret<UByteVar>()
                stream.avail_in = raw.size.toUInt()
                // Stored size must be strictly smaller than raw format (raw.size + 1).
                val maxStoredSize = raw.size
                val maxPayloadSize = maxStoredSize - CACHE_BLOB_DEFLATE_HEADER_SIZE
                var buffer = ByteArray(CACHE_BLOB_DEFLATE_HEADER_SIZE + minOf(maxPayloadSize, INITIAL_DEFLATE_BUFFER_SIZE))
                var pos = CACHE_BLOB_DEFLATE_HEADER_SIZE
                while (true) {
                    val remaining = buffer.size - pos
                    val status =
                        buffer.usePinned { outPinned ->
                            stream.next_out = outPinned.addressOf(pos).reinterpret<UByteVar>()
                            stream.avail_out = remaining.toUInt()
                            deflate(stream.ptr, Z_FINISH)
                        }
                    val written = remaining - stream.avail_out.toInt()
                    pos += written
                    when (status) {
                        Z_STREAM_END -> {
                            writeDeflateHeader(buffer, raw.size)
                            return if (pos == buffer.size) buffer else buffer.copyOf(pos)
                        }

                        Z_OK -> {
                            if (pos >= maxStoredSize) {
                                return wrapRawCacheBlob(raw)
                            }
                            if (pos == buffer.size) {
                                val grownPayload = minOf(maxPayloadSize, (pos - CACHE_BLOB_DEFLATE_HEADER_SIZE) * 2)
                                buffer = buffer.copyOf(CACHE_BLOB_DEFLATE_HEADER_SIZE + grownPayload)
                            } else if (written == 0) {
                                return wrapRawCacheBlob(raw)
                            }
                        }

                        else -> {
                            return wrapRawCacheBlob(raw)
                        }
                    }
                }
            }
        } finally {
            deflateEnd(stream.ptr)
        }
    }
    error("Unreachable")
}

internal actual fun decompressCacheBlob(stored: ByteArray): ByteArray {
    if (stored.isEmpty()) {
        throw IllegalArgumentException("Cache blob is empty")
    }
    return when (val format = stored[0]) {
        CACHE_BLOB_FORMAT_RAW -> stored.copyOfRange(1, stored.size)
        CACHE_BLOB_FORMAT_DEFLATE -> inflateCacheBlob(stored)
        else -> throw IllegalArgumentException("Unknown cache blob format: $format")
    }
}

private fun inflateCacheBlob(stored: ByteArray): ByteArray {
    val expectedSize = readDeflateExpectedSize(stored)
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
            stored.usePinned { inPinned ->
                stream.next_in = inPinned.addressOf(CACHE_BLOB_DEFLATE_HEADER_SIZE).reinterpret<UByteVar>()
                stream.avail_in = (stored.size - CACHE_BLOB_DEFLATE_HEADER_SIZE).toUInt()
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
                                throw IllegalArgumentException("Corrupt deflate cache blob (zlib status $lastStatus)")
                            }
                            if (produced == 0 && lastStatus != Z_STREAM_END) {
                                throw IllegalArgumentException("Truncated or incomplete deflate cache blob")
                            }
                        }
                    }
                }
                if (offset != expectedSize) {
                    throw IllegalArgumentException(
                        "Decompressed cache blob size mismatch: expected $expectedSize, got $offset",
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
                            "Decompressed cache blob exceeds declared size $expectedSize",
                        )
                    }
                    if (lastStatus != Z_STREAM_END) {
                        throw IllegalArgumentException(
                            "Truncated or corrupt deflate cache blob (zlib status $lastStatus)",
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

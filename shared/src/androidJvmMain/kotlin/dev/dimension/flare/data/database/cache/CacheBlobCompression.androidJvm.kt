package dev.dimension.flare.data.database.cache

import java.util.zip.DataFormatException
import java.util.zip.Deflater
import java.util.zip.Inflater

private val DEFLATE_DUMMY_BYTE = byteArrayOf(0)

internal actual fun compressCacheBlob(raw: ByteArray): ByteArray {
    if (raw.size < CACHE_BLOB_COMPRESSION_THRESHOLD) {
        return wrapRawCacheBlob(raw)
    }
    val deflater = Deflater(Deflater.BEST_SPEED, true)
    try {
        deflater.setInput(raw)
        deflater.finish()
        // Stored size must be strictly smaller than raw format (raw.size + 1).
        val maxStoredSize = raw.size
        val maxPayloadSize = maxStoredSize - CACHE_BLOB_DEFLATE_HEADER_SIZE
        var buffer = ByteArray(CACHE_BLOB_DEFLATE_HEADER_SIZE + minOf(maxPayloadSize, INITIAL_DEFLATE_BUFFER_SIZE))
        var pos = CACHE_BLOB_DEFLATE_HEADER_SIZE
        while (!deflater.finished()) {
            if (pos == buffer.size) {
                if (pos >= maxStoredSize) {
                    return wrapRawCacheBlob(raw)
                }
                val grownPayload = minOf(maxPayloadSize, (pos - CACHE_BLOB_DEFLATE_HEADER_SIZE) * 2)
                buffer = buffer.copyOf(CACHE_BLOB_DEFLATE_HEADER_SIZE + grownPayload)
            }
            val written = deflater.deflate(buffer, pos, buffer.size - pos)
            pos += written
            if (written == 0 && !deflater.finished() && pos < buffer.size) {
                return wrapRawCacheBlob(raw)
            }
        }
        writeDeflateHeader(buffer, raw.size)
        return if (pos == buffer.size) buffer else buffer.copyOf(pos)
    } finally {
        deflater.end()
    }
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
    val inflater = Inflater(true)
    try {
        inflater.setInput(stored, CACHE_BLOB_DEFLATE_HEADER_SIZE, stored.size - CACHE_BLOB_DEFLATE_HEADER_SIZE)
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
                    throw IllegalArgumentException("Truncated or incomplete deflate cache blob")
                }
            }
        }
        if (offset != expectedSize) {
            throw IllegalArgumentException(
                "Decompressed cache blob size mismatch: expected $expectedSize, got $offset",
            )
        }
        if (!inflater.finished()) {
            val probe = ByteArray(1)
            while (!inflater.finished()) {
                val extra = inflater.inflate(probe, 0, 1)
                if (extra > 0) {
                    throw IllegalArgumentException(
                        "Decompressed cache blob exceeds declared size $expectedSize",
                    )
                }
                if (extra == 0 && !inflater.finished()) {
                    if (inflater.needsInput() && !fedDummyByte) {
                        inflater.setInput(DEFLATE_DUMMY_BYTE)
                        fedDummyByte = true
                    } else {
                        throw IllegalArgumentException("Truncated or incomplete deflate cache blob")
                    }
                }
            }
        }
        return output
    } catch (e: DataFormatException) {
        throw IllegalArgumentException("Corrupt deflate cache blob", e)
    } finally {
        inflater.end()
    }
}

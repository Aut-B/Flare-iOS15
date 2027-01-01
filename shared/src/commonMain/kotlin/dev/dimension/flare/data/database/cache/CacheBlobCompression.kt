package dev.dimension.flare.data.database.cache

internal const val CACHE_BLOB_COMPRESSION_THRESHOLD: Int = 512
internal const val CACHE_BLOB_FORMAT_RAW: Byte = 0
internal const val CACHE_BLOB_FORMAT_DEFLATE: Byte = 1
internal const val CACHE_BLOB_DEFLATE_HEADER_SIZE: Int = 5

internal const val MAX_DECOMPRESSED_CACHE_BLOB_SIZE: Int = 64 * 1024 * 1024
internal const val INITIAL_DEFLATE_BUFFER_SIZE: Int = 4096

internal expect fun compressCacheBlob(raw: ByteArray): ByteArray

internal expect fun decompressCacheBlob(stored: ByteArray): ByteArray

internal fun ByteArray.fnv1a64(): Long {
    var hash = FNV_1A_64_OFFSET_BASIS
    for (byte in this) {
        hash = (hash xor (byte.toLong() and 0xffL)) * FNV_1A_64_PRIME
    }
    return hash
}

internal fun wrapRawCacheBlob(raw: ByteArray): ByteArray {
    val result = ByteArray(raw.size + 1)
    result[0] = CACHE_BLOB_FORMAT_RAW
    raw.copyInto(result, destinationOffset = 1)
    return result
}

internal fun writeDeflateHeader(
    dest: ByteArray,
    uncompressedSize: Int,
) {
    dest[0] = CACHE_BLOB_FORMAT_DEFLATE
    dest[1] = (uncompressedSize and 0xff).toByte()
    dest[2] = ((uncompressedSize ushr 8) and 0xff).toByte()
    dest[3] = ((uncompressedSize ushr 16) and 0xff).toByte()
    dest[4] = ((uncompressedSize ushr 24) and 0xff).toByte()
}

internal fun readDeflateExpectedSize(stored: ByteArray): Int {
    if (stored.size <= CACHE_BLOB_DEFLATE_HEADER_SIZE) {
        throw IllegalArgumentException("Truncated compressed cache blob: ${stored.size} bytes")
    }
    val expectedSize =
        (stored[1].toInt() and 0xff) or
            ((stored[2].toInt() and 0xff) shl 8) or
            ((stored[3].toInt() and 0xff) shl 16) or
            ((stored[4].toInt() and 0xff) shl 24)
    if (expectedSize < 0 || expectedSize > MAX_DECOMPRESSED_CACHE_BLOB_SIZE) {
        throw IllegalArgumentException("Invalid uncompressed cache blob size: $expectedSize")
    }
    return expectedSize
}

private const val FNV_1A_64_OFFSET_BASIS = -3750763034362895579L
private const val FNV_1A_64_PRIME = 1099511628211L

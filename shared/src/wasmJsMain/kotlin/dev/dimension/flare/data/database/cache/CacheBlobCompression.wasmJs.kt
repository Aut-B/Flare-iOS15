package dev.dimension.flare.data.database.cache

internal actual fun compressCacheBlob(raw: ByteArray): ByteArray = wrapRawCacheBlob(raw)

internal actual fun decompressCacheBlob(stored: ByteArray): ByteArray {
    if (stored.isEmpty()) {
        throw IllegalArgumentException("Cache blob is empty")
    }
    return when (val format = stored[0]) {
        CACHE_BLOB_FORMAT_RAW -> stored.copyOfRange(1, stored.size)
        else -> throw IllegalArgumentException("Unsupported cache blob format on WasmJs: $format")
    }
}

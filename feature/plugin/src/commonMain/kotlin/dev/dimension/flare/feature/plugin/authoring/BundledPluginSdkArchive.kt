package dev.dimension.flare.feature.plugin.authoring

internal expect fun loadBundledPluginSdkBytes(): ByteArray

internal expect fun inflateRawDeflate(
    compressed: ByteArray,
    expectedSize: Int,
): ByteArray

internal object BundledPluginSdk {
    val paths: List<String> = BUNDLED_PLUGIN_SDK_PATHS

    private val documents: Map<String, String> by lazy {
        val uncompressed =
            inflateRawDeflate(
                compressed = loadBundledPluginSdkBytes(),
                expectedSize = BUNDLED_PLUGIN_SDK_UNCOMPRESSED_SIZE,
            )
        decodeBundledPluginSdkArchive(uncompressed)
    }

    fun read(path: String): String? = documents[path]
}

private fun decodeBundledPluginSdkArchive(bytes: ByteArray): Map<String, String> {
    var pos = 0
    val entryCount = bytes.readIntBE(pos)
    pos += Int.SIZE_BYTES
    require(entryCount >= 0) { "Invalid bundled plugin SDK entry count: $entryCount" }
    val documents =
        buildMap(entryCount) {
            repeat(entryCount) {
                val pathLength = bytes.readIntBE(pos)
                pos += Int.SIZE_BYTES
                require(pathLength >= 0 && pathLength <= bytes.size - pos) {
                    "Invalid bundled plugin SDK path length: $pathLength"
                }
                val path = bytes.decodeToString(pos, pos + pathLength, throwOnInvalidSequence = true)
                pos += pathLength

                val contentLength = bytes.readIntBE(pos)
                pos += Int.SIZE_BYTES
                require(contentLength >= 0 && contentLength <= bytes.size - pos) {
                    "Invalid bundled plugin SDK content length: $contentLength"
                }
                val content = bytes.decodeToString(pos, pos + contentLength, throwOnInvalidSequence = true)
                pos += contentLength

                put(path, content)
            }
        }
    require(pos == bytes.size) {
        "Unexpected trailing bytes in bundled plugin SDK archive: ${bytes.size - pos}"
    }
    return documents
}

private fun ByteArray.readIntBE(offset: Int): Int {
    require(offset >= 0 && offset <= size - Int.SIZE_BYTES) {
        "Truncated bundled plugin SDK archive at offset $offset (size $size)"
    }
    return ((this[offset].toInt() and 0xFF) shl 24) or
        ((this[offset + 1].toInt() and 0xFF) shl 16) or
        ((this[offset + 2].toInt() and 0xFF) shl 8) or
        (this[offset + 3].toInt() and 0xFF)
}

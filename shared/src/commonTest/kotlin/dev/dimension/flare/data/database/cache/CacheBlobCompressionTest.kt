package dev.dimension.flare.data.database.cache

import dev.dimension.flare.common.isWebPlatform
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class CacheBlobCompressionTest {
    @Test
    fun emptyPayloadRoundTripsViaRawFormat() {
        val raw = ByteArray(0)

        val stored = compressCacheBlob(raw)

        assertEquals(CACHE_BLOB_FORMAT_RAW, stored[0])
        assertEquals(1, stored.size)
        assertContentEquals(raw, decompressCacheBlob(stored))
    }

    @Test
    fun smallPayloadBelowThresholdRoundTripsViaRawFormat() {
        val raw = ByteArray(CACHE_BLOB_COMPRESSION_THRESHOLD - 1) { 'A'.code.toByte() }

        val stored = compressCacheBlob(raw)

        assertEquals(CACHE_BLOB_FORMAT_RAW, stored[0])
        assertEquals(raw.size + 1, stored.size)
        assertContentEquals(raw, decompressCacheBlob(stored))
    }

    @Test
    fun compressibleFourKbPayloadRoundTripsAndCompressesOnNonWebTargets() {
        val raw =
            buildString {
                repeat(128) { index ->
                    append("status-$index hello flare cache compression payload; ")
                }
            }.encodeToByteArray()
        assertTrue(raw.size >= 4096)

        val stored = compressCacheBlob(raw)

        if (isWebPlatform) {
            assertEquals(CACHE_BLOB_FORMAT_RAW, stored[0])
            assertEquals(raw.size + 1, stored.size)
        } else {
            assertEquals(CACHE_BLOB_FORMAT_DEFLATE, stored[0])
            assertTrue(
                stored.size < raw.size / 2,
                "Expected compressed size (${stored.size}) < half of raw size (${raw.size / 2})",
            )
        }
        assertContentEquals(raw, decompressCacheBlob(stored))
    }

    @Test
    fun incompressibleRandomTwoKbPayloadFallsBackToRawFormat() {
        val raw = Random(42).nextBytes(2048)

        val stored = compressCacheBlob(raw)

        assertEquals(CACHE_BLOB_FORMAT_RAW, stored[0])
        assertEquals(raw.size + 1, stored.size)
        assertContentEquals(raw, decompressCacheBlob(stored))
    }

    @Test
    fun largePayloadRoundTripsAcrossMultiChunkBuffers() {
        val pattern =
            "The quick brown fox jumps over the lazy dog 0123456789 flare-cache-entry! ".encodeToByteArray()
        val raw = ByteArray(128 * 1024) { index -> pattern[index % pattern.size] }

        val stored = compressCacheBlob(raw)

        if (!isWebPlatform) {
            assertEquals(CACHE_BLOB_FORMAT_DEFLATE, stored[0])
            assertTrue(stored.size < raw.size / 2)
        }
        assertContentEquals(raw, decompressCacheBlob(stored))
    }

    @Test
    fun largeSemiCompressiblePayloadRoundTripsAcrossBufferGrowth() {
        val random = Random(99)
        val raw = ByteArray(128 * 1024)
        var offset = 0
        while (offset < raw.size) {
            val chunk = minOf(64, raw.size - offset)
            val randomBytes = random.nextBytes(chunk / 2)
            randomBytes.copyInto(raw, destinationOffset = offset)
            randomBytes.copyInto(raw, destinationOffset = offset + randomBytes.size)
            offset += chunk
        }

        val stored = compressCacheBlob(raw)

        assertContentEquals(raw, decompressCacheBlob(stored))
    }

    @Test
    fun truncatedOrUnknownHeaderThrowsIllegalArgumentException() {
        assertFailsWith<IllegalArgumentException> {
            decompressCacheBlob(ByteArray(0))
        }
        assertFailsWith<IllegalArgumentException> {
            decompressCacheBlob(byteArrayOf(0x7f, 0x01, 0x02))
        }
        if (!isWebPlatform) {
            // Deflate header with missing length bytes.
            assertFailsWith<IllegalArgumentException> {
                decompressCacheBlob(byteArrayOf(CACHE_BLOB_FORMAT_DEFLATE, 0x01, 0x02))
            }
            // Deflate header with length but no stream bytes.
            assertFailsWith<IllegalArgumentException> {
                decompressCacheBlob(byteArrayOf(CACHE_BLOB_FORMAT_DEFLATE, 0x10, 0x00, 0x00, 0x00))
            }
            // Truncated valid deflate stream.
            val compressible = ByteArray(4096) { 'Z'.code.toByte() }
            val compressed = compressCacheBlob(compressible)
            assertEquals(CACHE_BLOB_FORMAT_DEFLATE, compressed[0])
            assertFailsWith<IllegalArgumentException> {
                decompressCacheBlob(compressed.copyOf(compressed.size - 2))
            }
            // Mismatched uncompressed length header (claims fewer bytes).
            val shorterHeader = compressed.copyOf()
            shorterHeader[1] = 0x10
            shorterHeader[2] = 0x00
            shorterHeader[3] = 0x00
            shorterHeader[4] = 0x00
            assertFailsWith<IllegalArgumentException> {
                decompressCacheBlob(shorterHeader)
            }
            // Mismatched uncompressed length header (claims more bytes).
            val longerHeader = compressed.copyOf()
            longerHeader[1] = 0x00
            longerHeader[2] = 0x20
            longerHeader[3] = 0x00
            longerHeader[4] = 0x00
            assertFailsWith<IllegalArgumentException> {
                decompressCacheBlob(longerHeader)
            }
            // Negative uncompressed length header.
            val negativeHeader = compressed.copyOf()
            negativeHeader[4] = 0xff.toByte()
            assertFailsWith<IllegalArgumentException> {
                decompressCacheBlob(negativeHeader)
            }
            // Absurdly large uncompressed length header.
            val hugeHeader = byteArrayOf(CACHE_BLOB_FORMAT_DEFLATE, 0x7f, 0x7f, 0x7f, 0x7f, 0x03, 0x00)
            assertFailsWith<IllegalArgumentException> {
                decompressCacheBlob(hugeHeader)
            }
        }
    }

    @Test
    fun fnv1a64MatchesKnownReferenceVectors() {
        assertEquals(-3750763034362895579L, ByteArray(0).fnv1a64())
        assertEquals(-5808556873153909620L, "a".encodeToByteArray().fnv1a64())
        assertEquals(-8821353812377114648L, "foobar".encodeToByteArray().fnv1a64())
    }
}

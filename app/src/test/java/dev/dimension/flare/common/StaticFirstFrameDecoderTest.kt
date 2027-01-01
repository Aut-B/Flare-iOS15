package dev.dimension.flare.common

import coil3.decode.BitmapFactoryDecoder
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.decode.StaticImageDecoder
import coil3.fetch.SourceFetchResult
import coil3.gif.AnimatedImageDecoder
import coil3.request.ImageRequest
import coil3.request.Options
import coil3.svg.SvgDecoder
import com.github.penfeizhou.animation.apng.decode.APNGParser
import com.github.penfeizhou.animation.webp.decode.WebPParser
import dev.dimension.flare.App
import dev.dimension.flare.ui.component.staticFirstFrame
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

@RunWith(RobolectricTestRunner::class)
class StaticFirstFrameDecoderTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    @Config(sdk = [34])
    fun gifWithStaticFirstFrameSelectsStaticImageDecoderBeforeServiceLoader() {
        val decoder = resolveDecoder(writeTempFile("anim.gif", minimalAnimatedGifBytes()), "image/gif", static = true)
        assertTrue(
            "Expected StaticImageDecoder (bypassing AnimatedImageDecoder and GifDecoderServiceLoaderTarget), got ${decoder?.let {
                it::class
                    .qualifiedName
            }}",
            decoder is StaticImageDecoder,
        )
    }

    @Test
    @Config(sdk = [34])
    fun gifWithoutStaticFirstFrameStillSelectsAnimatedImageDecoder() {
        val decoder = resolveDecoder(writeTempFile("anim_keep.gif", minimalAnimatedGifBytes()), "image/gif", static = false)
        assertTrue(
            "Expected AnimatedImageDecoder for normal timeline requests, got ${decoder?.let { it::class.qualifiedName }}",
            decoder is AnimatedImageDecoder,
        )
    }

    @Test
    @Config(sdk = [28])
    fun gifOnApi28WithStaticFirstFrameSelectsBitmapFactoryDecoderBeforeServiceLoader() {
        val decoder = resolveDecoder(writeTempFile("anim28.gif", minimalAnimatedGifBytes()), "image/gif", static = true)
        assertTrue(
            "Expected BitmapFactoryDecoder on API 28, got ${decoder?.let { it::class.qualifiedName }}",
            decoder is BitmapFactoryDecoder,
        )
    }

    @Test
    @Config(sdk = [26])
    fun gifOnApi26WithStaticFirstFrameBypassesGifDecoderIntoBitmapFactoryDecoder() {
        val decoder = resolveDecoder(writeTempFile("anim26.gif", minimalAnimatedGifBytes()), "image/gif", static = true)
        assertTrue(
            "Expected BitmapFactoryDecoder on API 26 (bypassing GifDecoder), got ${decoder?.let { it::class.qualifiedName }}",
            decoder is BitmapFactoryDecoder,
        )
    }

    @Test
    @Config(sdk = [28])
    fun animatedPngOnApi28SelectsBitmapFactoryDecoderWhenStaticFirstFrameEnabled() {
        val file = writeTempFile("anim28.png", minimalAnimatedPngBytes())
        assertTrue("Fixture must be recognized as APNG", APNGParser.isAPNG(file.absolutePath))

        val decoder = resolveDecoder(file, "image/png", static = true)
        assertTrue(
            "Expected BitmapFactoryDecoder for APNG on API 28, got ${decoder?.let { it::class.qualifiedName }}",
            decoder is BitmapFactoryDecoder,
        )
    }

    @Test
    @Config(sdk = [28])
    fun animatedWebPOnApi28KeepsAnimatedWebPDecoderActive() {
        val file = writeTempFile("anim28.webp", minimalAnimatedWebPBytes())
        assertTrue("Fixture must be recognized as Animated WebP", WebPParser.isAWebP(file.absolutePath))

        val decoder = resolveDecoder(file, "image/webp", static = true)
        assertTrue(
            "API 28 must keep AnimatedWebPDecoder active to avoid blank decode, got ${decoder?.let { it::class.qualifiedName }}",
            decoder is AnimatedWebPDecoder,
        )
    }

    @Test
    @Config(sdk = [34])
    fun animatedWebPOnApi29PlusSelectsStaticImageDecoder() {
        val file = writeTempFile("anim34.webp", minimalAnimatedWebPBytes())
        assertTrue("Fixture must be recognized as Animated WebP", WebPParser.isAWebP(file.absolutePath))

        val decoder = resolveDecoder(file, "image/webp", static = true)
        assertTrue(
            "API 29+ must select StaticImageDecoder for Animated WebP when staticFirstFrame=true, got ${decoder?.let {
                it::class
                    .qualifiedName
            }}",
            decoder is StaticImageDecoder,
        )
    }

    @Test
    @Config(sdk = [34])
    fun animatedPngSelectsStaticImageDecoderWhenStaticFirstFrameEnabled() {
        val file = writeTempFile("anim.png", minimalAnimatedPngBytes())
        assertTrue("Fixture must be recognized as APNG", APNGParser.isAPNG(file.absolutePath))

        val decoder = resolveDecoder(file, "image/png", static = true)
        assertTrue(
            "Expected StaticImageDecoder for APNG when staticFirstFrame=true, got ${decoder?.let { it::class.qualifiedName }}",
            decoder is StaticImageDecoder,
        )
    }

    @Test
    @Config(sdk = [34])
    fun svgStillSelectsSvgDecoderWhenStaticFirstFrameEnabled() {
        val svg = """<svg xmlns="http://www.w3.org/2000/svg" width="16" height="16"><rect width="16" height="16"/></svg>"""
        val file = writeTempFile("icon.svg", svg.toByteArray(Charsets.UTF_8))

        val decoder = resolveDecoder(file, "image/svg+xml", static = true)
        assertTrue(
            "SVG emojis must still use SvgDecoder, got ${decoder?.let { it::class.qualifiedName }}",
            decoder is SvgDecoder,
        )
    }

    private fun resolveDecoder(
        file: File,
        mimeType: String,
        static: Boolean,
    ): coil3.decode.Decoder? {
        val context = RuntimeEnvironment.getApplication()
        val imageLoader = App().newImageLoader(context)
        return try {
            val fetchResult =
                SourceFetchResult(
                    source = ImageSource(file = file.toOkioPath(), fileSystem = FileSystem.SYSTEM),
                    mimeType = mimeType,
                    dataSource = DataSource.DISK,
                )
            val request =
                ImageRequest
                    .Builder(context)
                    .data(file)
                    .apply { if (static) staticFirstFrame(true) }
                    .build()
            val options = Options(context = context, extras = request.extras)
            imageLoader.components.newDecoder(fetchResult, options, imageLoader)?.first
        } finally {
            imageLoader.shutdown()
        }
    }

    private fun writeTempFile(
        name: String,
        bytes: ByteArray,
    ): File = tempFolder.newFile(name).apply { writeBytes(bytes) }

    private fun minimalAnimatedGifBytes(): ByteArray =
        hexBytes(
            "474946383961" +
                "01000100800000" +
                "FF00000000FF" +
                "21FF0B4E45545343415045322E300301000000" +
                "21F904040A0000002C0000000001000100000202440100" +
                "21F904040A0000002C00000000010001000002024C0100" +
                "3B",
        )

    private fun hexBytes(hex: String): ByteArray =
        ByteArray(hex.length / 2) { index ->
            hex.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }

    private fun minimalAnimatedWebPBytes(): ByteArray {
        val body =
            ByteBuffer
                .allocate(4 + 8 + 10 + 8 + 6)
                .order(ByteOrder.LITTLE_ENDIAN)
                .apply {
                    put("WEBP".toByteArray(Charsets.US_ASCII))
                    put("VP8X".toByteArray(Charsets.US_ASCII))
                    putInt(10)
                    put(0x02.toByte())
                    put(byteArrayOf(0, 0, 0))
                    put(byteArrayOf(0, 0, 0))
                    put(byteArrayOf(0, 0, 0))
                    put("ANIM".toByteArray(Charsets.US_ASCII))
                    putInt(6)
                    putInt(0)
                    putShort(0)
                }.array()
        return ByteBuffer
            .allocate(8 + body.size)
            .order(ByteOrder.LITTLE_ENDIAN)
            .apply {
                put("RIFF".toByteArray(Charsets.US_ASCII))
                putInt(body.size)
                put(body)
            }.array()
    }

    private fun minimalAnimatedPngBytes(): ByteArray {
        val out = ByteArrayOutputStream()
        val dos = DataOutputStream(out)
        dos.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
        writePngChunk(
            dos,
            "IHDR",
            byteArrayOf(0, 0, 0, 1, 0, 0, 0, 1, 8, 6, 0, 0, 0),
        )
        writePngChunk(
            dos,
            "acTL",
            byteArrayOf(0, 0, 0, 2, 0, 0, 0, 0),
        )
        writePngChunk(dos, "IEND", byteArrayOf())
        return out.toByteArray()
    }

    private fun writePngChunk(
        dos: DataOutputStream,
        type: String,
        data: ByteArray,
    ) {
        val typeBytes = type.toByteArray(Charsets.US_ASCII)
        dos.writeInt(data.size)
        dos.write(typeBytes)
        dos.write(data)
        val crc =
            CRC32().apply {
                update(typeBytes)
                update(data)
            }
        dos.writeInt(crc.value.toInt())
    }
}

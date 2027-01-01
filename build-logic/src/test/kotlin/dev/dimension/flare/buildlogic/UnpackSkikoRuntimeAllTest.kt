package dev.dimension.flare.buildlogic

import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UnpackSkikoRuntimeAllTest {
    @Test
    fun detectSkikoTargetNormalizesOsAndArchitecture() {
        assertEquals(SkikoTarget(SkikoOs.WINDOWS, SkikoArch.X64), detectSkikoTargetOrNull("Windows 11", "amd64"))
        assertEquals(SkikoTarget(SkikoOs.WINDOWS, SkikoArch.ARM64), detectSkikoTargetOrNull("Windows 10", "aarch64"))
        assertEquals(SkikoTarget(SkikoOs.LINUX, SkikoArch.X64), detectSkikoTargetOrNull("Linux", "x86_64"))
        assertEquals(SkikoTarget(SkikoOs.LINUX, SkikoArch.ARM64), detectSkikoTargetOrNull("Linux", "aarch64"))
        assertEquals(SkikoTarget(SkikoOs.MACOS, SkikoArch.ARM64), detectSkikoTargetOrNull("Mac OS X", "aarch64"))
        assertEquals(SkikoTarget(SkikoOs.MACOS, SkikoArch.X64), detectSkikoTargetOrNull("Mac OS X", "x86_64"))
        assertNull(detectSkikoTargetOrNull("FreeBSD", "amd64"))
        assertNull(detectSkikoTargetOrNull("Linux", "riscv64"))
    }

    @Test
    fun windowsSandboxedExtractsOnlyIcuDataFromSkikoAllJar() {
        withTempDir { root ->
            val skikoAll = createFakeSkikoAllJar(root.resolve("skiko-awt-runtime-all-0.156.1.jar"))
            val outputDir = root.resolve("out")

            val extracted =
                extractSkikoRuntimeAllEntries(
                    jars = listOf(skikoAll),
                    target = SkikoTarget(SkikoOs.WINDOWS, SkikoArch.X64),
                    sandboxed = true,
                    outputDir = outputDir,
                )

            assertEquals(listOf("icudtl.dat"), extracted.map(File::getName))
            assertContentEquals("icu-bytes".toByteArray(), outputDir.resolve("icudtl.dat").readBytes())
            assertFalse(outputDir.resolve("skiko-windows-x64.dll").exists())
        }
    }

    @Test
    fun windowsNonSandboxedExtractsDllAndIcuData() {
        withTempDir { root ->
            val skikoAll = createFakeSkikoAllJar(root.resolve("skiko-awt-runtime-all-0.156.1.jar"))
            val outputDir = root.resolve("out")

            val extracted =
                extractSkikoRuntimeAllEntries(
                    jars = listOf(skikoAll),
                    target = SkikoTarget(SkikoOs.WINDOWS, SkikoArch.X64),
                    sandboxed = false,
                    outputDir = outputDir,
                )

            assertEquals(listOf("icudtl.dat", "skiko-windows-x64.dll"), extracted.map(File::getName))
            assertContentEquals("icu-bytes".toByteArray(), outputDir.resolve("icudtl.dat").readBytes())
            assertContentEquals("win-x64-dll".toByteArray(), outputDir.resolve("skiko-windows-x64.dll").readBytes())
            assertFalse(outputDir.resolve("skiko-windows-arm64.dll").exists())
        }
    }

    @Test
    fun linuxAndMacOsNonSandboxedExtractMatchingArchNativeOnly() {
        withTempDir { root ->
            val skikoAll = createFakeSkikoAllJar(root.resolve("skiko-awt-runtime-all-0.156.1.jar"))

            val linuxOut = root.resolve("linux-x64")
            val linuxExtracted =
                extractSkikoRuntimeAllEntries(
                    jars = listOf(skikoAll),
                    target = SkikoTarget(SkikoOs.LINUX, SkikoArch.X64),
                    sandboxed = false,
                    outputDir = linuxOut,
                )
            assertEquals(listOf("libskiko-linux-x64.so"), linuxExtracted.map(File::getName))
            assertContentEquals("linux-x64-so".toByteArray(), linuxOut.resolve("libskiko-linux-x64.so").readBytes())

            val macOut = root.resolve("macos-arm64")
            val macExtracted =
                extractSkikoRuntimeAllEntries(
                    jars = listOf(skikoAll),
                    target = SkikoTarget(SkikoOs.MACOS, SkikoArch.ARM64),
                    sandboxed = false,
                    outputDir = macOut,
                )
            assertEquals(listOf("libskiko-macos-arm64.dylib"), macExtracted.map(File::getName))
            assertContentEquals("macos-arm64-dylib".toByteArray(), macOut.resolve("libskiko-macos-arm64.dylib").readBytes())
        }
    }

    @Test
    fun nonWindowsSandboxedClearsStaleFilesAndExtractsNothing() {
        withTempDir { root ->
            val skikoAll = createFakeSkikoAllJar(root.resolve("skiko-awt-runtime-all-0.156.1.jar"))
            val outputDir = root.resolve("out").apply { mkdirs() }
            val staleFile = outputDir.resolve("stale.dat").apply { writeText("old") }

            val extracted =
                extractSkikoRuntimeAllEntries(
                    jars = listOf(skikoAll),
                    target = SkikoTarget(SkikoOs.MACOS, SkikoArch.ARM64),
                    sandboxed = true,
                    outputDir = outputDir,
                )

            assertTrue(extracted.isEmpty())
            assertFalse(staleFile.exists())
        }
    }

    @Test
    fun skipsOnlyEntriesActuallyPresentInPlatformSpecificSkikoJar() {
        withTempDir { root ->
            val completePlatformJar =
                createZip(
                    root.resolve("skiko-awt-runtime-windows-x64-0.150.2.jar"),
                    mapOf("icudtl.dat" to "icu-bytes", "skiko-windows-x64.dll" to "win-x64-dll"),
                )
            val skikoAll = createFakeSkikoAllJar(root.resolve("skiko-awt-runtime-all-0.156.1.jar"))
            val skippedOut = root.resolve("skipped")

            val skipped =
                extractSkikoRuntimeAllEntries(
                    jars = listOf(completePlatformJar, skikoAll),
                    target = SkikoTarget(SkikoOs.WINDOWS, SkikoArch.X64),
                    sandboxed = true,
                    outputDir = skippedOut,
                )
            assertTrue(skipped.isEmpty())
            assertTrue(skippedOut.listFiles().orEmpty().isEmpty())

            // If a platform-specific JAR exists by name but lacks the required entry (e.g., stripped),
            // still extract the missing entry from skiko-awt-runtime-all.
            val strippedPlatformJar =
                createZip(
                    root.resolve("skiko-awt-runtime-linux-x64-0.156.1.jar"),
                    mapOf("META-INF/MANIFEST.MF" to "Manifest-Version: 1.0\n"),
                )
            val fallbackOut = root.resolve("fallback")

            val extracted =
                extractSkikoRuntimeAllEntries(
                    jars = listOf(strippedPlatformJar, skikoAll),
                    target = SkikoTarget(SkikoOs.LINUX, SkikoArch.X64),
                    sandboxed = false,
                    outputDir = fallbackOut,
                )
            assertEquals(listOf("libskiko-linux-x64.so"), extracted.map(File::getName))
        }
    }

    @Test
    fun failsFastWhenRequiredEntryIsMissingFromSkikoAllJar() {
        withTempDir { root ->
            val incompleteJar =
                createZip(
                    root.resolve("skiko-awt-runtime-all-0.156.1.jar"),
                    mapOf("skiko-windows-x64.dll" to "win-x64-dll"),
                )
            val outputDir = root.resolve("out")

            val error =
                assertFailsWith<IllegalStateException> {
                    extractSkikoRuntimeAllEntries(
                        jars = listOf(incompleteJar),
                        target = SkikoTarget(SkikoOs.WINDOWS, SkikoArch.X64),
                        sandboxed = true,
                        outputDir = outputDir,
                    )
                }

            assertTrue(error.message.orEmpty().contains("icudtl.dat"))
        }
    }

    @Test
    fun verifyPackagedSkikoRuntimeValidatesAllPlatformLayouts() {
        withTempDir { root ->
            val winX64 = SkikoTarget(SkikoOs.WINDOWS, SkikoArch.X64)
            val linuxX64 = SkikoTarget(SkikoOs.LINUX, SkikoArch.X64)
            val macArm64 = SkikoTarget(SkikoOs.MACOS, SkikoArch.ARM64)

            // Windows sandboxed (AppX)
            val winSandboxed = root.resolve("win-sandboxed")
            val winResources = winSandboxed.resolve("Flare/app/resources").apply { mkdirs() }
            winResources.resolve("skiko-windows-x64.dll").writeText("dll")
            val missingIcu =
                assertFailsWith<IllegalStateException> {
                    verifyPackagedSkikoRuntime(winSandboxed, "Flare", winX64, sandboxed = true)
                }
            assertTrue(missingIcu.message.orEmpty().contains("icudtl.dat"))
            winResources.resolve("icudtl.dat").writeText("icu")
            verifyPackagedSkikoRuntime(winSandboxed, "Flare", winX64, sandboxed = true)

            // Windows non-sandboxed
            val winRaw = root.resolve("win-raw")
            val winApp = winRaw.resolve("Flare/app").apply { mkdirs() }
            winApp.resolve("skiko-windows-x64.dll").writeText("dll")
            winApp.resolve("icudtl.dat").writeText("icu")
            verifyPackagedSkikoRuntime(winRaw, "Flare", winX64, sandboxed = false)

            // Linux non-sandboxed (AppImage)
            val linuxRaw = root.resolve("linux-raw")
            val linuxApp = linuxRaw.resolve("Flare/lib/app").apply { mkdirs() }
            linuxApp.resolve("libskiko-linux-x64.so").writeText("so")
            verifyPackagedSkikoRuntime(linuxRaw, "Flare", linuxX64, sandboxed = false)

            // macOS sandboxed & non-sandboxed
            val macSandboxed = root.resolve("mac-sandboxed")
            macSandboxed.resolve("Flare.app/Contents/Frameworks").apply { mkdirs() }
                .resolve("libskiko-macos-arm64.dylib")
                .writeText("dylib")
            verifyPackagedSkikoRuntime(macSandboxed, "Flare", macArm64, sandboxed = true)

            val macRaw = root.resolve("mac-raw")
            macRaw.resolve("Flare.app/Contents/app").apply { mkdirs() }
                .resolve("libskiko-macos-arm64.dylib")
                .writeText("dylib")
            verifyPackagedSkikoRuntime(macRaw, "Flare", macArm64, sandboxed = false)
        }
    }

    private fun createFakeSkikoAllJar(file: File): File =
        createZip(
            file,
            mapOf(
                "META-INF/MANIFEST.MF" to "Manifest-Version: 1.0\n",
                "icudtl.dat" to "icu-bytes",
                "skiko-windows-x64.dll" to "win-x64-dll",
                "skiko-windows-x64.dll.sha256" to "abc",
                "skiko-windows-arm64.dll" to "win-arm64-dll",
                "libskiko-linux-x64.so" to "linux-x64-so",
                "libskiko-linux-arm64.so" to "linux-arm64-so",
                "libskiko-macos-arm64.dylib" to "macos-arm64-dylib",
                "libskiko-macos-x64.dylib" to "macos-x64-dylib",
            ),
        )

    private fun createZip(
        target: File,
        entries: Map<String, String>,
    ): File {
        ZipOutputStream(target.outputStream().buffered()).use { zip ->
            entries.forEach { (name, content) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        return target
    }

    private fun withTempDir(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("skiko-unpack-test").toFile()
        try {
            block(dir)
        } finally {
            dir.deleteRecursively()
        }
    }
}

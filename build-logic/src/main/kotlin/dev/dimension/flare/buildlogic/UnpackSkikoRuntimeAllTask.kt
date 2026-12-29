package dev.dimension.flare.buildlogic

import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import java.io.File
import java.io.Serializable
import java.util.zip.ZipFile

enum class SkikoOs(
    val id: String,
) {
    WINDOWS("windows") {
        override fun expectedLibraryFiles(arch: SkikoArch): Set<String> =
            setOf("skiko-windows-${arch.id}.dll", ICU_DATA_FILE)

        override fun missingSandboxedRuntimeAllEntries(): Set<String> = setOf(ICU_DATA_FILE)

        override fun packagedLibraryDir(
            destinationDir: File,
            packageName: String,
            sandboxed: Boolean,
        ): File {
            val appDir = destinationDir.resolve(packageName).resolve("app")
            return if (sandboxed) appDir.resolve("resources") else appDir
        }
    },
    LINUX("linux") {
        override fun expectedLibraryFiles(arch: SkikoArch): Set<String> =
            setOf("libskiko-linux-${arch.id}.so")

        override fun missingSandboxedRuntimeAllEntries(): Set<String> = emptySet()

        override fun packagedLibraryDir(
            destinationDir: File,
            packageName: String,
            sandboxed: Boolean,
        ): File {
            val appDir = destinationDir.resolve(packageName).resolve("lib/app")
            return if (sandboxed) appDir.resolve("resources") else appDir
        }
    },
    MACOS("macos") {
        override fun expectedLibraryFiles(arch: SkikoArch): Set<String> =
            setOf("libskiko-macos-${arch.id}.dylib")

        override fun missingSandboxedRuntimeAllEntries(): Set<String> = emptySet()

        override fun packagedLibraryDir(
            destinationDir: File,
            packageName: String,
            sandboxed: Boolean,
        ): File {
            val contentsDir = destinationDir.resolve("$packageName.app").resolve("Contents")
            return if (sandboxed) contentsDir.resolve("Frameworks") else contentsDir.resolve("app")
        }
    },
    ;

    internal abstract fun expectedLibraryFiles(arch: SkikoArch): Set<String>

    // Nucleus's AbstractExtractNativeLibsTask already extracts .dll/.so/.dylib for sandboxing,
    // so only Windows's non-native-extension ICU data file is missed.
    internal abstract fun missingSandboxedRuntimeAllEntries(): Set<String>

    internal abstract fun packagedLibraryDir(
        destinationDir: File,
        packageName: String,
        sandboxed: Boolean,
    ): File

    companion object {
        private const val ICU_DATA_FILE = "icudtl.dat"
    }
}

enum class SkikoArch(
    val id: String,
) {
    X64("x64"),
    ARM64("arm64"),
}

data class SkikoTarget(
    val os: SkikoOs,
    val arch: SkikoArch,
) : Serializable {
    val id: String get() = "${os.id}-${arch.id}"

    internal fun expectedLibraryFiles(): Set<String> = os.expectedLibraryFiles(arch)

    internal fun missingNucleusRuntimeAllEntries(sandboxed: Boolean): Set<String> =
        if (sandboxed) os.missingSandboxedRuntimeAllEntries() else expectedLibraryFiles()
}

/**
 * Workaround for Nucleus 1.15.7 + Compose Multiplatform 1.13.0:
 * Compose 1.13.0 switched Skiko packaging from per-platform `skiko-awt-runtime-<os>-<arch>` JARs
 * to the unified `skiko-awt-runtime-all` JAR, which Nucleus 1.15.7's `AbstractJPackageTask` does
 * not recognize. This extracts the missing current-platform Skiko files so `-Dskiko.library.path`
 * resolves them in both sandboxed (AppX) and non-sandboxed (AppImage / RawAppImage) builds.
 */
@CacheableTask
abstract class UnpackSkikoRuntimeAllTask : DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val skikoRuntimeJars: ConfigurableFileCollection

    @get:Input
    abstract val target: Property<SkikoTarget>

    @get:Input
    abstract val sandboxed: Property<Boolean>

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun unpack() {
        val currentTarget = target.get()
        val isSandboxed = sandboxed.get()
        val extracted =
            extractSkikoRuntimeAllEntries(
                jars = skikoRuntimeJars.files,
                target = currentTarget,
                sandboxed = isSandboxed,
                outputDir = outputDirectory.get().asFile,
            )
        if (extracted.isNotEmpty()) {
            logger.lifecycle(
                "Unpacked Skiko runtime file(s) for ${currentTarget.id} " +
                    "(sandboxed=$isSandboxed): ${extracted.joinToString { it.name }}",
            )
        }
    }
}

fun detectSkikoTargetOrNull(
    osName: String = System.getProperty("os.name").orEmpty(),
    osArch: String = System.getProperty("os.arch").orEmpty(),
): SkikoTarget? {
    val os =
        when {
            osName.startsWith("Win", ignoreCase = true) -> SkikoOs.WINDOWS
            osName.startsWith("Linux", ignoreCase = true) -> SkikoOs.LINUX
            osName.equals("Mac OS X", ignoreCase = true) || osName.startsWith("Mac", ignoreCase = true) -> SkikoOs.MACOS
            else -> return null
        }
    val arch =
        when (osArch.lowercase()) {
            "x86_64", "amd64", "x64" -> SkikoArch.X64
            "aarch64", "arm64" -> SkikoArch.ARM64
            else -> return null
        }
    return SkikoTarget(os = os, arch = arch)
}

internal fun extractSkikoRuntimeAllEntries(
    jars: Iterable<File>,
    target: SkikoTarget,
    sandboxed: Boolean,
    outputDir: File,
): List<File> {
    if (outputDir.exists()) {
        outputDir.deleteRecursively()
    }
    outputDir.mkdirs()

    val requiredEntries = target.missingNucleusRuntimeAllEntries(sandboxed = sandboxed)
    if (requiredEntries.isEmpty()) {
        return emptyList()
    }

    val jarFiles = jars.filter { it.isFile && it.name.endsWith(".jar") }
    val platformSpecificToken = "skiko-awt-runtime-${target.id}"
    val platformSpecificJars = jarFiles.filter { it.name.contains(platformSpecificToken) }
    val entriesProvidedByPlatformJars =
        collectPresentEntryFileNames(
            jars = platformSpecificJars,
            wantedFileNames = requiredEntries,
        )
    val missingRequiredEntries = requiredEntries - entriesProvidedByPlatformJars
    if (missingRequiredEntries.isEmpty()) {
        return emptyList()
    }

    val skikoAllJars = jarFiles.filter { it.name.contains("skiko-awt-runtime-all") }
    if (skikoAllJars.isEmpty()) {
        return emptyList()
    }

    val extractedByName = linkedMapOf<String, File>()
    skikoAllJars.forEach { jarFile ->
        ZipFile(jarFile).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory) continue
                val fileName = entry.name.substringAfterLast('/')
                if (fileName !in missingRequiredEntries || fileName in extractedByName) continue
                val destination = outputDir.resolve(fileName)
                zip.getInputStream(entry).use { input ->
                    destination.outputStream().buffered().use { output ->
                        input.copyTo(output)
                    }
                }
                extractedByName[fileName] = destination
            }
        }
    }

    val missing = missingRequiredEntries - extractedByName.keys
    check(missing.isEmpty()) {
        "Missing expected Skiko runtime file(s) ${missing.sorted()} in " +
            "${skikoAllJars.map(File::getName)} for ${target.id} (sandboxed=$sandboxed)"
    }
    return extractedByName.values.sortedBy(File::getName)
}

fun verifyPackagedSkikoRuntime(
    destinationDir: File,
    packageName: String,
    target: SkikoTarget,
    sandboxed: Boolean,
) {
    val libraryDir =
        target.os.packagedLibraryDir(
            destinationDir = destinationDir,
            packageName = packageName,
            sandboxed = sandboxed,
        )
    val expectedFiles = target.expectedLibraryFiles()
    val missingOrEmpty =
        expectedFiles
            .filter { fileName ->
                val file = libraryDir.resolve(fileName)
                !file.isFile || file.length() <= 0L
            }.sorted()
    check(missingOrEmpty.isEmpty()) {
        "Packaged app image is missing Skiko runtime file(s) $missingOrEmpty in " +
            "${libraryDir.absolutePath} (target=${target.id}, sandboxed=$sandboxed)"
    }
}

private fun collectPresentEntryFileNames(
    jars: Iterable<File>,
    wantedFileNames: Set<String>,
): Set<String> {
    if (wantedFileNames.isEmpty()) return emptySet()
    val found = linkedSetOf<String>()
    jars.forEach { jarFile ->
        ZipFile(jarFile).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory) continue
                val fileName = entry.name.substringAfterLast('/')
                if (fileName in wantedFileNames) {
                    found += fileName
                }
            }
        }
    }
    return found
}

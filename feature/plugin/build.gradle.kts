import dev.dimension.flare.buildlogic.FlarePlatform
import dev.dimension.flare.buildlogic.flare
import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.InputFiles
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.jetbrains.compose.compose
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.Base64
import java.util.zip.Deflater

plugins {
    id("dev.dimension.flare.multiplatform-library")
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.koin.compiler)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.composeMultiplatform)
}

abstract class GeneratePluginSdkTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val readmeFile: RegularFileProperty

    @get:InputFiles
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sdkFiles: ConfigurableFileCollection

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val iconFile: RegularFileProperty

    @get:Input
    abstract val sdkDocumentPaths: ListProperty<String>

    @get:Input
    abstract val sdkSourceRelativePaths: ListProperty<String>

    @get:Internal
    abstract val sdkDir: DirectoryProperty

    @get:OutputDirectory
    abstract val commonKotlinDir: DirectoryProperty

    @get:OutputDirectory
    abstract val jvmResourcesDir: DirectoryProperty

    @get:OutputDirectory
    abstract val appleKotlinDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val docPaths = sdkDocumentPaths.get()
        val relPaths = sdkSourceRelativePaths.get()
        require(docPaths.size == relPaths.size) {
            "SDK document path count (${docPaths.size}) does not match source count (${relPaths.size})"
        }
        val baseSdkDir = sdkDir.get()
        val documents = LinkedHashMap<String, String>(docPaths.size + 1)
        documents["README.md"] = transformDocument("README.md", readmeFile.get().asFile.readText())
        docPaths.zip(relPaths).forEach { (path, relPath) ->
            documents[path] = transformDocument(path, baseSdkDir.file(relPath).asFile.readText())
        }

        val uncompressed = packArchive(documents)
        val compressed = deflateRawBest(uncompressed)

        val packageDir = "dev/dimension/flare/feature/plugin/authoring"
        val resourceOutput = jvmResourcesDir.get().file("$packageDir/bundled-plugin-sdk.deflate").asFile
        resourceOutput.parentFile.mkdirs()
        resourceOutput.writeBytes(compressed)

        val iconBase64 = Base64.getEncoder().encodeToString(iconFile.get().asFile.readBytes())
        val commonOutput = commonKotlinDir.get().file("$packageDir/BundledPluginSdkMeta.kt").asFile
        commonOutput.parentFile.mkdirs()
        commonOutput.writeText(
            buildString {
                appendLine("package dev.dimension.flare.feature.plugin.authoring")
                appendLine()
                appendLine("internal const val DEFAULT_PLUGIN_ICON: String = \"${escapeKotlinString(iconBase64)}\"")
                appendLine("internal const val BUNDLED_PLUGIN_SDK_UNCOMPRESSED_SIZE: Int = ${uncompressed.size}")
                appendLine("internal val BUNDLED_PLUGIN_SDK_PATHS: List<String> =")
                appendLine("    listOf(")
                documents.keys.forEach { path ->
                    appendLine("        \"${escapeKotlinString(path)}\",")
                }
                appendLine("    )")
            },
        )

        val chunks = encode15BitBmp(compressed).chunked(APPLE_CHUNK_SIZE)
        val appleOutput = appleKotlinDir.get().file("$packageDir/BundledPluginSdkApple.kt").asFile
        appleOutput.parentFile.mkdirs()
        appleOutput.writeText(
            buildString {
                appendLine("package dev.dimension.flare.feature.plugin.authoring")
                appendLine()
                appendLine("internal const val BUNDLED_PLUGIN_SDK_COMPRESSED_SIZE: Int = ${compressed.size}")
                appendLine("internal val BUNDLED_PLUGIN_SDK_APPLE_CHUNKS: Array<String> =")
                appendLine("    arrayOf(")
                chunks.forEach { chunk ->
                    appendLine("        \"$chunk\",")
                }
                appendLine("    )")
            },
        )
    }

    private fun excerpt(
        text: String,
        start: String,
        end: String,
    ): String {
        val from = text.indexOf(start)
        val until = text.indexOf(end, from + start.length)
        require(from >= 0 && until > from) { "SDK excerpt boundaries are missing: $start / $end" }
        return text.substring(from, until).trimEnd() + "\n"
    }

    private fun transformDocument(
        path: String,
        rawText: String,
    ): String {
        val text = rawText.replace("\r\n", "\n")
        // Keep the external SDK intact; only adapt the in-app reference set.
        return when (path) {
            "ABI.md" -> {
                ("# Flare Plugin API v1/v2\n\n" + excerpt(text, "## Registration\n", "## Lifecycle and trust\n"))
                    .replace(
                        "Installation review explicitly grants\n" +
                            "media requests to any website, including CDNs and federated servers; these URLs\n" +
                            "can transmit the plugin account's data. Adding this permission during an update\nrequires confirmation.",
                        "Local AI plugins automatically approve this permission after validation, including updates.\n" +
                            "Media requests may reach any website, including CDNs and federated servers; these\n" +
                            "URLs can transmit the plugin account's data.",
                    )
            }

            "references/compatibility.md" -> {
                "# Compatibility\n\n## Updates and compatibility\n\n" +
                    excerpt(text, "| Change | Author consequence |", "## Optional local installation\n")
            }

            "references/authentication.md" -> {
                text.replace(
                    "and [Pixelfed](../examples/pixelfed/plugin.js) for complete OAuth.",
                    "and the [OAuth recipe](#oauth) for that login flow.",
                )
            }

            "references/runtime-http.md" -> {
                text.replace(
                    "Installation\nreview discloses this broad media access.",
                    "Local AI plugins automatically approve this permission after validation.",
                )
            }

            "references/recipes.md" -> {
                text.replace("and Pixelfed's complete publish\nimplementation.", "for upload requests.")
            }

            else -> {
                text
            }
        }.replace("publishing.md#updates-and-compatibility", "compatibility.md#updates-and-compatibility")
    }

    private fun packArchive(documents: Map<String, String>): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            out.writeInt(documents.size)
            documents.forEach { (path, content) ->
                val pathBytes = path.toByteArray(Charsets.UTF_8)
                val contentBytes = content.toByteArray(Charsets.UTF_8)
                out.writeInt(pathBytes.size)
                out.write(pathBytes)
                out.writeInt(contentBytes.size)
                out.write(contentBytes)
            }
        }
        return bytes.toByteArray()
    }

    private fun deflateRawBest(input: ByteArray): ByteArray {
        val deflater = Deflater(Deflater.BEST_COMPRESSION, true)
        return try {
            deflater.setInput(input)
            deflater.finish()
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            while (!deflater.finished()) {
                val written = deflater.deflate(buffer)
                out.write(buffer, 0, written)
            }
            out.toByteArray()
        } finally {
            deflater.end()
        }
    }

    private fun encode15BitBmp(bytes: ByteArray): String {
        val out = StringBuilder((bytes.size * 8 + 14) / 15)
        var bitBuffer = 0
        var bitCount = 0
        for (byte in bytes) {
            bitBuffer = bitBuffer or ((byte.toInt() and 0xFF) shl bitCount)
            bitCount += 8
            while (bitCount >= 15) {
                out.append((BMP_CODE_OFFSET + (bitBuffer and BMP_MASK)).toChar())
                bitBuffer = bitBuffer ushr 15
                bitCount -= 15
            }
        }
        if (bitCount > 0) {
            out.append((BMP_CODE_OFFSET + (bitBuffer and BMP_MASK)).toChar())
        }
        return out.toString()
    }

    private fun escapeKotlinString(value: String): String =
        value
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("$", "\\$")
            .replace("\r", "\\r")
            .replace("\n", "\\n")
            .replace("\t", "\\t")

    private companion object {
        const val BMP_CODE_OFFSET = 0x0100
        const val BMP_MASK = 0x7FFF
        const val APPLE_CHUNK_SIZE = 8000
    }
}

val generatePluginSdk by tasks.registering(GeneratePluginSdkTask::class) {
    val sdk = layout.projectDirectory.dir("sdk/skill/flare-plugin")
    val sdkSources =
        linkedMapOf("references/compatibility.md" to "references/publishing.md").apply {
            listOf(
                "ABI.md",
                "flare-plugin.d.ts",
                "manifest.schema.json",
                "references/manifest.md",
                "references/capabilities.md",
                "references/runtime-http.md",
                "references/storage-and-settings.md",
                "references/platform-extensions.md",
                "examples/platform-extension/README.md",
                "examples/platform-extension/manifest.json",
                "examples/platform-extension/plugin.js",
                "settings-sdk.mjs",
                "settings-sdk.d.ts",
                "examples/translation-settings/README.md",
                "examples/translation-settings/manifest.json",
                "examples/translation-settings/plugin.js",
                "examples/translation-settings/settings/index.html",
                "examples/translation-settings/settings/settings.mjs",
                "examples/translation-settings/settings/style.css",
                "examples/translation-settings/settings/sdk.mjs",
                "references/authentication.md",
                "references/wire-data.md",
                "references/recipes.md",
                "references/troubleshooting.md",
                "assets/github-template/manifest.json",
                "assets/github-template/plugin.js",
                "examples/timeline-showcase/README.md",
                "examples/timeline-showcase/manifest.json",
                "examples/timeline-showcase/plugin.js",
            ).forEach { put(it, it) }
        }
    readmeFile.set(layout.projectDirectory.file("agent/README.md"))
    sdkDir.set(sdk)
    sdkDocumentPaths.set(sdkSources.keys.toList())
    sdkSourceRelativePaths.set(sdkSources.values.toList())
    sdkFiles.from(sdk.asFileTree.matching { include(sdkSources.values) })
    iconFile.set(sdk.file("assets/github-template/assets/icon.png"))
    commonKotlinDir.set(layout.buildDirectory.dir("generated/pluginSdkCommon"))
    jvmResourcesDir.set(layout.buildDirectory.dir("generated/pluginSdkResources"))
    appleKotlinDir.set(layout.buildDirectory.dir("generated/pluginSdkApple"))
}

tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    jvmArgs("--enable-native-access=ALL-UNNAMED")
    val livePhase = providers.gradleProperty("flare.plugin.live.phase")
    listOf("phase", "repository", "root").forEach { key ->
        providers.gradleProperty("flare.plugin.live.$key").orNull?.let { systemProperty("flare.plugin.live.$key", it) }
    }
    if (livePhase.isPresent) {
        systemProperty("java.net.useSystemProxies", "true")
        outputs.upToDateWhen { false }
        outputs.doNotCacheIf("Live GitHub verification must perform real requests") { true }
        testLogging.showStandardStreams = true
    }
}

kotlin {
    flare {
        namespace = "dev.dimension.flare.feature.plugin"
        platforms(
            FlarePlatform.ANDROID,
            FlarePlatform.JVM,
            FlarePlatform.IOS,
            FlarePlatform.MACOS,
        )
    }

    android {
        experimentalProperties["android.experimental.kmp.enableAndroidResources"] = true
        withDeviceTest {
            instrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
            execution = "HOST"
        }
    }

    sourceSets {
        val commonMain by getting {
            kotlin.srcDir(generatePluginSdk.flatMap { it.commonKotlinDir })
            dependencies {
                api(projects.shared)
                api(libs.okio)
                implementation(projects.feature.loginApi)
                implementation(libs.kotlinx.coroutines.core)
                implementation(libs.kotlinx.serialization.json)
                implementation(libs.kotlinx.immutable)
                implementation(libs.kotlinx.datetime)
                implementation(libs.ksoup)
                implementation(libs.ktor.client.core)
                implementation(dependencies.platform(libs.koin.bom))
                implementation(libs.koin.core)
                implementation(libs.koin.annotations)
            }
        }
        val androidJvmMain by getting {
            resources.srcDir(generatePluginSdk.flatMap { it.jvmResourcesDir })
            dependencies {
                implementation(libs.re2j)
                implementation(projects.composeUi)
                implementation(dependencies.platform(libs.compose.bom))
                implementation(libs.compose.runtime)
                implementation(libs.ui)
                implementation(libs.material3)
            }
        }
        val appleMain by getting {
            kotlin.srcDir(generatePluginSdk.flatMap { it.appleKotlinDir })
        }
        val androidMain by getting {
            dependencies {
                implementation(libs.androidx.javascriptengine)
            }
        }
        val commonTest by getting {
            dependencies {
                implementation(kotlin("test"))
                implementation(libs.kotlinx.coroutines.test)
            }
        }
        val jvmMain by getting {
            dependencies {
                implementation(libs.quickjs.kt)
                implementation(compose("org.jetbrains.compose.ui:ui"))
            }
        }
        val jvmTest by getting {
            dependencies {
                runtimeOnly(compose.desktop.currentOs)
                implementation(libs.ktor.client.mock)
                implementation(libs.ktor.client.okhttp)
                implementation(libs.datastore.core)
            }
        }
        val androidDeviceTest by getting {
            dependsOn(commonTest)
            dependencies {
                implementation(kotlin("test"))
                implementation(libs.datastore.core)
                implementation(libs.androidx.test.ext.junit)
                implementation(libs.androidx.test.runner)
                implementation(libs.junit)
                implementation(libs.kotlinx.coroutines.test)
            }
        }
    }
}


import com.android.build.api.variant.KotlinMultiplatformAndroidComponentsExtension
import dev.dimension.flare.buildlogic.FlarePlatform
import dev.dimension.flare.buildlogic.flare
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.jetbrains.compose.compose
import org.w3c.dom.Element
import javax.xml.parsers.DocumentBuilderFactory

plugins {
    id("dev.dimension.flare.multiplatform-library")
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.koin.compiler)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.composeMultiplatform)
}

kotlin {
    flare {
        namespace = "dev.dimension.flare.compose.ui"
        platforms(
            FlarePlatform.ANDROID,
            FlarePlatform.JVM,
        )
    }
    android {
        androidResources {
            enable = true
        }
        withDeviceTest {
            instrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
            execution = "HOST"
        }
    }
    sourceSets {
        val commonMain by getting {
            dependencies {
                api(projects.feature.login)
                implementation(projects.shared)
                implementation(projects.social.bluesky)
                implementation(projects.social.mastodon)
                implementation(projects.social.misskey)
                implementation(projects.social.nostr)
                implementation(projects.social.vvo)
                implementation(projects.social.xqt)
                implementation(projects.feature.subscription)
                implementation(compose("org.jetbrains.compose.ui:ui"))
                implementation(compose("org.jetbrains.compose.runtime:runtime"))
                implementation(compose("org.jetbrains.compose.foundation:foundation"))
                implementation(compose("org.jetbrains.compose.ui:ui-util"))
                implementation(compose("org.jetbrains.compose.ui:ui-graphics"))
                implementation(libs.composeIcons.fontAwesome)
                implementation(libs.coil3.compose)
                implementation(libs.coil3.ktor3)
                implementation(libs.coil3.network)
                api(libs.richtext.ui)
                implementation(libs.richtext.commonmark)
                implementation(libs.compose.placeholder)
                api(libs.ksoup)
                implementation(libs.kotlinx.immutable)
                implementation(libs.precompose.molecule)
                implementation(libs.kotlinx.datetime)
                implementation(libs.datastore)
                implementation(libs.kotlinx.serialization.protobuf)
                implementation(project.dependencies.platform(libs.koin.bom))
                implementation(libs.koin.core)
                implementation(libs.koin.compose)
                implementation(libs.koin.annotations)
                implementation(libs.qrose)
            }
        }
        val commonTest by getting {
            dependencies {
                implementation(kotlin("test"))
                implementation(libs.kotlinx.coroutines.test)
                implementation(libs.molecule.runtime)
            }
        }
        val androidMain by getting {
            languageSettings {
                optIn("androidx.compose.material3.ExperimentalMaterial3ExpressiveApi")
            }
            dependencies {
                implementation(project.dependencies.platform(libs.compose.bom))
                implementation(libs.material3.adaptive)
                implementation(libs.material3)
                implementation(libs.bundles.media3)
                implementation(libs.media3.datasource.okhttp)
                implementation(libs.ktor.client.okhttp)
                implementation(project.dependencies.platform(libs.koin.bom))
                implementation(libs.bundles.koin)
            }
        }
        val androidDeviceTest by getting {
            kotlin.srcDir("src/androidJvmTest/kotlin")
            dependencies {
                implementation(libs.androidx.test.ext.junit)
                implementation(libs.ui.test.junit4)
                implementation(libs.ui.test.manifest)
            }
        }
        val jvmMain by getting {
            dependencies {
                implementation(compose("org.jetbrains.compose.components:components-resources"))
                implementation(project.dependencies.platform(libs.koin.bom))
                implementation(libs.fluent.ui)
                implementation(libs.koin.compose)
                implementation(libs.androidx.collection)
                implementation("io.github.kdroidfilter:composemediaplayer:${libs.versions.composemediaplayer.get()}") {
                    // https://github.com/kdroidFilter/ComposeMediaPlayer/blob/13cb1d94382f300d338c6ca3b9098c52b2b61d6a/mediaplayer/build.gradle.kts#L82
                    exclude(group = "org.jetbrains.kotlinx", module = "kotlinx-coroutines-test")
                }
            }
        }
        val jvmTest by getting {
            dependencies {
                implementation(compose("org.jetbrains.compose.ui:ui-test-junit4"))
                runtimeOnly(compose.desktop.currentOs)
            }
        }
    }
}

dependencies {
    coreLibraryDesugaring(libs.desugar.jdk.libs)
}

compose.resources {
    customDirectory(
        sourceSetName = "jvmMain",
        directoryProvider = provider { layout.projectDirectory.dir("src/strings") },
    )
    packageOfResClass = "dev.dimension.flare.compose.ui"
    generateResClass = always
}

abstract class GenerateComposeUiStringsTask : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val stringsXml: RegularFileProperty

    @get:OutputDirectory
    abstract val commonOutputDir: DirectoryProperty

    @get:OutputDirectory
    abstract val androidOutputDir: DirectoryProperty

    @get:OutputDirectory
    abstract val jvmOutputDir: DirectoryProperty

    @TaskAction
    fun generate() {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(stringsXml.get().asFile)
        val nodes = doc.documentElement.getElementsByTagName("string")
        val keys = buildList {
            val seen = LinkedHashSet<String>()
            for (i in 0 until nodes.length) {
                val elem = nodes.item(i) as? Element ?: continue
                val name = elem.getAttribute("name")
                require(name.isNotBlank()) { "Encountered <string> with empty name in ${stringsXml.get().asFile}" }
                require(seen.add(name)) { "Duplicate <string name=\"$name\"> in ${stringsXml.get().asFile}" }
                add(name)
            }
        }
        require(keys.isNotEmpty()) { "No <string> entries found in ${stringsXml.get().asFile}" }

        val pkgPath = "dev/dimension/flare/ui/strings"

        val commonDir = commonOutputDir.get().asFile.apply { deleteRecursively() }.resolve(pkgPath).apply { mkdirs() }
        commonDir.resolve("ComposeUiStringKeys.kt").writeText(
            buildString {
                appendLine("package dev.dimension.flare.ui.strings")
                appendLine()
                appendLine("internal enum class ComposeUiString {")
                keys.forEach { key ->
                    appendLine("    $key,")
                }
                appendLine("}")
            },
        )

        val androidDir = androidOutputDir.get().asFile.apply { deleteRecursively() }.resolve(pkgPath).apply { mkdirs() }
        androidDir.resolve("ComposeUiStringAndroidRes.kt").writeText(
            buildString {
                appendLine("package dev.dimension.flare.ui.strings")
                appendLine()
                appendLine("import dev.dimension.flare.compose.ui.R")
                appendLine()
                appendLine("private val androidStringResIds: IntArray =")
                appendLine("    intArrayOf(")
                keys.forEach { key ->
                    appendLine("        R.string.$key,")
                }
                appendLine("    )")
                appendLine()
                appendLine("internal fun ComposeUiString.toAndroidResId(): Int = androidStringResIds[ordinal]")
            },
        )

        val jvmDir = jvmOutputDir.get().asFile.apply { deleteRecursively() }
        jvmDir.resolve("dev/dimension/flare/compose/ui").apply { mkdirs() }.resolve("Res.kt").writeText(
            buildString {
                appendLine("package dev.dimension.flare.compose.ui")
                appendLine()
                appendLine("internal object Res {")
                appendLine("    internal object string")
                appendLine("}")
            },
        )
        jvmDir.resolve(pkgPath).apply { mkdirs() }.resolve("ComposeUiStringComposeRes.kt").writeText(
            buildString {
                appendLine("package dev.dimension.flare.ui.strings")
                appendLine()
                appendLine("import dev.dimension.flare.compose.ui.Res")
                keys.forEach { key ->
                    appendLine("import dev.dimension.flare.compose.ui.$key")
                }
                appendLine("import org.jetbrains.compose.resources.StringResource")
                appendLine()
                appendLine("internal fun ComposeUiString.toComposeResource(): StringResource =")
                appendLine("    when (this) {")
                keys.forEach { key ->
                    appendLine("        ComposeUiString.$key -> Res.string.$key")
                }
                appendLine("    }")
            },
        )
    }
}

val generateComposeUiStrings = tasks.register<GenerateComposeUiStringsTask>("generateComposeUiStrings") {
    stringsXml.set(layout.projectDirectory.file("src/strings/values/strings.xml"))
    commonOutputDir.set(layout.buildDirectory.dir("generated/composeUiStrings/commonMain/kotlin"))
    androidOutputDir.set(layout.buildDirectory.dir("generated/composeUiStrings/androidMain/kotlin"))
    jvmOutputDir.set(layout.buildDirectory.dir("generated/composeUiStrings/jvmMain/kotlin"))
}

kotlin.sourceSets.named("commonMain") {
    kotlin.srcDir(generateComposeUiStrings.flatMap { it.commonOutputDir })
}
kotlin.sourceSets.named("androidMain") {
    kotlin.srcDir(generateComposeUiStrings.flatMap { it.androidOutputDir })
}
kotlin.sourceSets.named("jvmMain") {
    kotlin.srcDir(generateComposeUiStrings.flatMap { it.jvmOutputDir })
}

tasks.matching {
    it.name in setOf(
        "generateComposeResClass",
        "generateExpectResourceCollectorsForCommonMain",
        "generateActualResourceCollectorsForAndroidMain",
        "generateActualResourceCollectorsForJvmMain",
    )
}.configureEach {
    enabled = false
}

tasks.matching { it.name.startsWith("runKtlint") || it.name.startsWith("compileKotlin") }.configureEach {
    dependsOn(generateComposeUiStrings)
}

extensions.configure<KotlinMultiplatformAndroidComponentsExtension> {
    onVariants { variant ->
        variant.sources.res?.addStaticSourceDirectory("src/strings")
    }
}

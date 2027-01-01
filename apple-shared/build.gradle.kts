import co.touchlab.skie.configuration.DefaultArgumentInterop
import co.touchlab.skie.configuration.EnumInterop
import co.touchlab.skie.configuration.FlowInterop
import co.touchlab.skie.configuration.SealedInterop
import co.touchlab.skie.configuration.SuspendInterop
import dev.dimension.flare.buildlogic.FlarePlatform
import dev.dimension.flare.buildlogic.flare
import org.jetbrains.kotlin.gradle.plugin.mpp.KotlinNativeTarget

plugins {
    id("dev.dimension.flare.multiplatform-library")
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.koin.compiler)
    alias(libs.plugins.skie)
}

kotlin {
    flare {
        namespace = "dev.dimension.flare.apple.shared"
        platforms(
            FlarePlatform.IOS,
            FlarePlatform.MACOS,
        )
    }

    val commonExportedProjects =
        listOf(
            projects.shared,
            projects.social.bluesky,
            projects.social.instagram,
            projects.social.xiaohongshu,
            projects.social.weread,
            projects.social.mastodon,
            projects.social.misskey,
            projects.social.xqt,
            projects.feature.loginApi,
            projects.feature.login,
            projects.feature.subscription,
            projects.feature.tab,
            projects.feature.agent,
            projects.feature.plugin,
        )

    listOf("iosArm64", "iosSimulatorArm64", "macosArm64")
        .map { targetName -> targets.getByName(targetName) as KotlinNativeTarget }
        .forEach { appleTarget ->
            appleTarget.binaries.framework {
                baseName = "KotlinSharedUI"
                isStatic = true
                binaryOption("bundleId", "dev.dimension.flare.KotlinSharedUI")

                if (appleTarget.name.startsWith("macos")) {
                    linkerOpts.add("-lsqlite3")
                }

                commonExportedProjects.forEach { exportedProject ->
                    export(exportedProject)
                }

                if (appleTarget.name.startsWith("ios")) {
                    export(projects.social.nostr)
                }
            }
        }

    sourceSets {
        val commonMain by getting {
            dependencies {
                api(projects.shared)
                api(projects.social.bluesky)
                implementation(projects.social.fanbox)
                api(projects.social.instagram)
                api(projects.social.xiaohongshu)
                api(projects.social.weread)
                api(projects.social.mastodon)
                api(projects.social.misskey)
                implementation(projects.social.pixiv)
                implementation(projects.social.vvo)
                api(projects.social.xqt)
                api(projects.feature.loginApi)
                api(projects.feature.login)
                api(projects.feature.subscription)
                api(projects.feature.tab)
                api(projects.feature.agent)
                api(projects.feature.plugin)
                implementation(libs.compose.runtime)
// START Non-FOSS component
                implementation(libs.crashkios.crashlytics)
// END Non-FOSS component
                implementation(libs.kotlinx.serialization.protobuf)
                implementation(project.dependencies.platform(libs.koin.bom))
                implementation(libs.koin.core)
                implementation(libs.koin.annotations)
                implementation(libs.kotlinx.immutable)
            }
        }
        val iosMain by getting {
            dependencies {
                api(projects.social.nostr)
            }
        }
    }
}

skie {
    if (providers.environmentVariable("CI").orNull == "true") {
        // SKIE's compilers bypass Gradle's worker limit.
        build {
            enableParallelSwiftCompilation.set(false)
            enableConcurrentSkieCompilation.set(false)
            enableParallelSkieCompilation.set(false)
        }
    }
    analytics {
        disableUpload.set(true)
        enabled.set(false)
    }
    features {
        group {
            DefaultArgumentInterop.Enabled(false)
        }
        listOf(
            "kotlinx.serialization",
            "dev.dimension.flare.feature.plugin.abi",
            "dev.dimension.flare.feature.plugin.adapter",
            "dev.dimension.flare.feature.plugin.authoring",
            "dev.dimension.flare.feature.plugin.development",
            "dev.dimension.flare.feature.plugin.github",
            "dev.dimension.flare.feature.plugin.host",
            "dev.dimension.flare.feature.plugin.lifecycle",
            "dev.dimension.flare.feature.plugin.login",
            "dev.dimension.flare.feature.plugin.manifest",
            "dev.dimension.flare.feature.plugin.runtime",
            "dev.dimension.flare.feature.plugin.storage",
            "dev.dimension.flare.feature.plugin.wire",
        ).forEach { packageName ->
            group(packageName) {
                EnumInterop.Enabled(false)
                SealedInterop.Enabled(false)
                SuspendInterop.Enabled(false)
                FlowInterop.Enabled(false)
            }
        }
        enableFlowCombineConvertorPreview = true
    }
}

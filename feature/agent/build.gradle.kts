import dev.dimension.flare.buildlogic.FlarePlatform
import dev.dimension.flare.buildlogic.flare

plugins {
    id("dev.dimension.flare.multiplatform-library")
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.koin.compiler)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.room)
}

kotlin {
    flare {
        namespace = "dev.dimension.flare.feature.agent"
        platforms(
            FlarePlatform.ANDROID,
            FlarePlatform.JVM,
            FlarePlatform.IOS,
            FlarePlatform.WEB,
            FlarePlatform.MACOS,
        )
        ksp(
            libs.room.compiler,
        )
    }

    sourceSets {
        val commonMain by getting {
            dependencies {
                api(projects.shared)
                implementation(projects.feature.subscription)
                implementation(dependencies.platform(libs.compose.bom))
                implementation(libs.compose.runtime)
                val koogExclusions =
                    listOf(
                        "io.ktor" to "ktor-server-sse",
                        "io.ktor" to "ktor-server-cio",
                        "io.ktor" to "ktor-server-core",
                        "org.fusesource.jansi" to "jansi",
                        "moe.tlaster.koog" to "serialization-jackson",
                        "org.jetbrains.kotlinx" to "kotlinx-coroutines-jdk9",
                        "org.jetbrains.kotlinx" to "kotlinx-schema-generator-json",
                        "org.jetbrains.kotlinx" to "kotlinx-schema-generator-core",
                        "org.jetbrains.kotlin" to "kotlin-reflect",
                    )
                val koogDeps =
                    listOf(
                        libs.koog.agents.core,
                        libs.koog.agents.features.event.handler,
                        libs.koog.agents.features.memory,
                        libs.koog.prompt.executor.clients,
                        libs.koog.prompt.executor.model,
                        libs.koog.http.client.ktor,
                    )
                koogDeps.forEach { dep ->
                    val dependency = dep.get()
                    implementation("${dependency.group}:${dependency.name}:${dependency.version}") {
                        koogExclusions.forEach { (group, module) ->
                            exclude(group = group, module = module)
                        }
                    }
                }
                implementation(libs.bundles.kotlinx)
                implementation(libs.okio)
                implementation(libs.room.runtime)
                implementation(libs.sqlite)
                implementation(libs.sqlite.async)
                implementation(dependencies.platform(libs.koin.bom))
                implementation(libs.koin.core)
                implementation(libs.koin.annotations)
            }
        }
        val nonWebMain by getting {
            dependencies {
                implementation(libs.sqlite.bundled)
            }
        }
        val commonTest by getting {
            dependencies {
                implementation(kotlin("test"))
                implementation(libs.kotlinx.coroutines.test)
                implementation(libs.molecule.runtime)
                implementation(libs.ktor.client.mock)
            }
        }
    }
}

room3 {
    schemaDirectory("$projectDir/schemas")
}

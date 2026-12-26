package dev.dimension.flare.feature.plugin.authoring

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BundledPluginSdkCommonTest {
    @Test
    fun pathsContainUniqueExpectedDocumentsWithNonBlankContent() {
        assertEquals(31, BundledPluginSdk.paths.size)
        assertEquals(BundledPluginSdk.paths.size, BundledPluginSdk.paths.toSet().size)
        assertTrue(BundledPluginSdk.paths.all(String::isNotBlank))
        listOf(
            "README.md",
            "ABI.md",
            "assets/github-template/manifest.json",
            "assets/github-template/plugin.js",
        ).forEach { expected ->
            assertTrue(expected in BundledPluginSdk.paths, expected)
        }
        BundledPluginSdk.paths.forEach { path ->
            assertTrue(assertNotNull(BundledPluginSdk.read(path), path).isNotBlank(), path)
        }
    }

    @Test
    fun unknownPathsReturnNullAndDefaultIconIsPresent() {
        listOf("MISSING.md", "../README.md", "/ABI.md", "").forEach { path ->
            assertNull(BundledPluginSdk.read(path), path)
        }
        assertTrue(DEFAULT_PLUGIN_ICON.isNotBlank())
    }
}

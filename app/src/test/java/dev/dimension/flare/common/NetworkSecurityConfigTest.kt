package dev.dimension.flare.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class NetworkSecurityConfigTest {
    @Test
    fun mainManifestReferencesNetworkSecurityConfigWithoutGlobalCleartext() {
        val manifest = parseXml(File("src/main/AndroidManifest.xml"))
        val application = manifest.getElementsByTagName("application").item(0) as Element

        assertEquals(
            "@xml/network_security_config",
            application.getAttributeNS(ANDROID_NS, "networkSecurityConfig"),
        )
        assertEquals("", application.getAttributeNS(ANDROID_NS, "usesCleartextTraffic"))
        assertFalse(File("src/debug/AndroidManifest.xml").exists())
    }

    @Test
    fun releaseNetworkSecurityConfigPermitsOnlyLoopbackAndLocalMdnsCleartext() {
        val config = parseXml(File("src/main/res/xml/network_security_config.xml"))
        val baseConfigs = config.childElements("base-config")
        assertEquals(1, baseConfigs.size)
        assertEquals("false", baseConfigs.single().getAttribute("cleartextTrafficPermitted"))
        assertEquals(0, config.getElementsByTagName("trust-anchors").length)

        val cleartextDomains = cleartextDomainsOf(config)
        assertEquals(
            mapOf(
                "127.0.0.1" to "false",
                "localhost" to "false",
                "::1" to "false",
                "local" to "true",
            ),
            cleartextDomains,
        )
    }

    @Test
    fun debugNetworkSecurityConfigPreservesWebViewFixtureAndReleaseLoopbackRules() {
        val config = parseXml(File("src/debug/res/xml/network_security_config.xml"))
        val baseConfigs = config.childElements("base-config")
        assertEquals(1, baseConfigs.size)
        assertEquals("false", baseConfigs.single().getAttribute("cleartextTrafficPermitted"))

        val cleartextDomains = cleartextDomainsOf(config)
        assertEquals(
            mapOf(
                "127.0.0.1" to "false",
                "localhost" to "false",
                "::1" to "false",
                "local" to "true",
                "webview-proxy.invalid" to "false",
            ),
            cleartextDomains,
        )

        val localhostConfig =
            config
                .childElements("domain-config")
                .single { domainConfig ->
                    domainConfig.childElements("domain").any { it.textContent.trim() == "localhost" }
                }
        val certSrc =
            localhostConfig
                .childElements("trust-anchors")
                .single()
                .childElements("certificates")
                .single()
                .getAttribute("src")
        assertEquals("@raw/webview_test_cert", certSrc)
        assertNull(config.getAttribute("cleartextTrafficPermitted").takeIf { it.isNotEmpty() })
        assertTrue(File("src/debug/res/raw/webview_test_cert.pem").exists())
    }

    private fun parseXml(file: File): Element {
        assertTrue("Expected XML file to exist: ${file.path}", file.exists())
        val factory =
            DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = true
            }
        return factory.newDocumentBuilder().parse(file).documentElement
    }

    private fun cleartextDomainsOf(root: Element): Map<String, String> =
        root
            .childElements("domain-config")
            .filter { it.getAttribute("cleartextTrafficPermitted") == "true" }
            .flatMap { it.childElements("domain") }
            .associate { it.textContent.trim() to it.getAttribute("includeSubdomains") }

    private fun Element.childElements(tagName: String): List<Element> =
        (0 until childNodes.length)
            .mapNotNull { childNodes.item(it) as? Element }
            .filter { it.tagName == tagName }

    private companion object {
        const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
    }
}

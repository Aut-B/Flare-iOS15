package dev.dimension.flare.feature.plugin.manifest

import dev.dimension.flare.feature.plugin.abi.PluginAbiV1
import dev.dimension.flare.feature.plugin.abi.PluginJsonV1
import dev.dimension.flare.feature.plugin.installer.validatePluginCatalogs
import dev.dimension.flare.feature.plugin.manifest.socialPlatform
import dev.dimension.flare.feature.plugin.wire.MediaLayoutV1
import dev.dimension.flare.ui.model.UiText
import dev.dimension.flare.ui.model.UiTextArgument
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PluginManifestV1Test {
    @Test
    fun futureOnlyOperationsDoNotLeaveAnInvalidEmptyCapability() {
        val original = PluginJsonV1.decodeFromString<PluginManifestV1>(VALID_MANIFEST)
        val future =
            original.copy(
                platform =
                    original.socialPlatform.copy(
                        capabilities =
                            original.socialPlatform.capabilities +
                                (
                                    PluginAbiV1.Capabilities.NOTIFICATION to
                                        CapabilityManifestV1(
                                            mapOf("markRead" to CapabilityOperationManifestV1()),
                                        )
                                ),
                    ),
            )
        assertTrue(future.validate(validMethodTable()).isValid)
        val decoded = PluginJsonV1.decodeFromString<PluginManifestV1>(PluginJsonV1.encodeToString(future))
        assertEquals(original, decoded)
        assertTrue(decoded.validate(validMethodTable()).isValid)

        val empty =
            future.copy(
                platform =
                    future.socialPlatform.copy(
                        capabilities =
                            future.socialPlatform.capabilities +
                                (PluginAbiV1.Capabilities.NOTIFICATION to CapabilityManifestV1(emptyMap())),
                    ),
            )
        assertTrue(empty.validate(validMethodTable()).errors.any { it.code == "capability.empty" })
    }

    @Test
    fun futureCapabilityBodiesAndOperationConfigsAreSkippedBeforeDecoding() {
        val payload = PluginJsonV1.parseToJsonElement(VALID_MANIFEST).jsonObject
        val platform = payload.getValue("platform").jsonObject
        val capabilities = platform.getValue("capabilities").jsonObject
        val timeline = capabilities.getValue(PluginAbiV1.Capabilities.TIMELINE).jsonObject
        val operations = timeline.getValue("operations").jsonObject
        val future =
            JsonObject(
                payload +
                    (
                        "platform" to
                            JsonObject(
                                platform +
                                    (
                                        "capabilities" to
                                            JsonObject(
                                                capabilities +
                                                    mapOf(
                                                        "flare.datasource.novel/v1" to JsonPrimitive("future declaration"),
                                                        PluginAbiV1.Capabilities.TIMELINE to
                                                            JsonObject(
                                                                timeline +
                                                                    (
                                                                        "operations" to
                                                                            JsonObject(operations + ("future" to JsonPrimitive(true)))
                                                                    ),
                                                            ),
                                                    ),
                                            )
                                    ),
                            )
                    ),
            )
        val original = PluginJsonV1.decodeFromString<PluginManifestV1>(VALID_MANIFEST)
        val decoded = PluginJsonV1.decodeFromJsonElement<PluginManifestV1>(future)
        assertEquals(original, decoded)
        assertTrue(decoded.validate(validMethodTable()).isValid)
        assertEquals(null, PluginAbiV1.capabilityMethod(PluginAbiV1.Capabilities.TIMELINE, "future"))
    }

    @Test
    fun editorSchemaAndUnknownMetadataDoNotChangeTheManifestContract() {
        val original = PluginJsonV1.decodeFromString<PluginManifestV1>(VALID_MANIFEST)
        val json = PluginJsonV1.parseToJsonElement(VALID_MANIFEST).jsonObject
        val hint = "https://127.0.0.1:1/never-fetch-this.json"
        val manifest =
            PluginJsonV1.decodeFromJsonElement<PluginManifestV1>(
                JsonObject(json + ("\$schema" to JsonPrimitive(hint))),
            )

        assertEquals(hint, manifest.schema)
        assertEquals(manifest, PluginJsonV1.decodeFromString<PluginManifestV1>(PluginJsonV1.encodeToString(manifest)))
        assertEquals(original, manifest.copy(schema = null))
        assertTrue(manifest.validate(validMethodTable()).isValid)
        assertEquals(
            original,
            PluginJsonV1.decodeFromJsonElement<PluginManifestV1>(
                JsonObject(json + ("homepage" to JsonPrimitive("https://example.org"))),
            ),
        )
        assertFailsWith<SerializationException> {
            PluginJsonV1.decodeFromJsonElement<PluginManifestV1>(JsonObject(json + ("apiVersion" to JsonObject(emptyMap()))))
        }
    }

    @Test
    fun duplicateLoginInteractionIsRejected() {
        val base = PluginJsonV1.decodeFromString<PluginManifestV1>(VALID_MANIFEST)
        val manifest =
            base.copy(
                platform =
                    base.socialPlatform.copy(
                        loginMethods =
                            listOf(
                                LoginMethodManifestV1(
                                    id = "token-a",
                                    interaction = LoginInteractionV1.Form,
                                    title = PluginTextV1.Literal("Token A"),
                                    fields =
                                        listOf(
                                            LoginFieldManifestV1(
                                                id = "token",
                                                type = LoginFieldTypeV1.Secret,
                                                label = PluginTextV1.Literal("Token"),
                                            ),
                                        ),
                                ),
                                LoginMethodManifestV1(
                                    id = "token-b",
                                    interaction = LoginInteractionV1.Form,
                                    title = PluginTextV1.Literal("Token B"),
                                    fields =
                                        listOf(
                                            LoginFieldManifestV1(
                                                id = "token",
                                                type = LoginFieldTypeV1.Secret,
                                                label = PluginTextV1.Literal("Token"),
                                            ),
                                        ),
                                ),
                            ),
                    ),
            )

        assertTrue(manifest.validate().errors.any { it.code == "login.interaction.duplicate" })
    }

    @Test
    fun parsesLiteralAndLocalizedManifestText() {
        val manifest = PluginJsonV1.decodeFromString<PluginManifestV1>(VALID_MANIFEST)

        assertEquals(PluginTextV1.Literal("Pixelfed sample"), manifest.name)
        assertEquals(
            PluginTextV1.Localized("platform.name", "Pixelfed"),
            manifest.socialPlatform.name,
        )
        assertTrue(manifest.validate(validMethodTable()).isValid)
    }

    @Test
    fun knownCapabilityMissingMethodIsRejected() {
        val manifest = PluginJsonV1.decodeFromString<PluginManifestV1>(VALID_MANIFEST)
        val result =
            manifest.validate(
                validMethodTable().copy(methods = validMethodTable().methods - "capabilities.compose.publish"),
            )

        assertFalse(result.isValid)
        assertTrue(result.errors.any { it.code == "methods.missing" })
    }

    @Test
    fun composeCapabilityRequiresManifestDefaults() {
        val manifest = PluginJsonV1.decodeFromString<PluginManifestV1>(VALID_MANIFEST)

        val result =
            manifest
                .copy(platform = manifest.socialPlatform.copy(composeDefaults = null))
                .validate(validMethodTable())

        assertFalse(result.isValid)
        assertTrue(result.errors.any { it.code == "compose.defaults" })
    }

    @Test
    fun dynamicOnlyTimelineCatalogIsRejectedWithoutADefaultTab() {
        val manifest = PluginJsonV1.decodeFromString<PluginManifestV1>(VALID_MANIFEST)
        val dynamicOnly =
            manifest.copy(
                platform =
                    manifest.socialPlatform.copy(
                        timelines = emptyList(),
                        capabilities =
                            manifest.socialPlatform.capabilities +
                                (
                                    PluginAbiV1.Capabilities.TAB_CATALOG to
                                        CapabilityManifestV1(
                                            operations = mapOf("page" to CapabilityOperationManifestV1()),
                                        )
                                ),
                    ),
            )

        assertTrue(dynamicOnly.validate().errors.any { it.code == "timeline.missing" })
    }

    @Test
    fun tabCatalogWithoutTimelinePageIsRejected() {
        val manifest = PluginJsonV1.decodeFromString<PluginManifestV1>(VALID_MANIFEST)
        val invalid =
            manifest.copy(
                platform =
                    manifest.socialPlatform.copy(
                        timelines = emptyList(),
                        capabilities =
                            manifest.socialPlatform.capabilities - PluginAbiV1.Capabilities.TIMELINE +
                                (
                                    PluginAbiV1.Capabilities.TAB_CATALOG to
                                        CapabilityManifestV1(
                                            operations = mapOf("page" to CapabilityOperationManifestV1()),
                                        )
                                ),
                    ),
            )

        assertTrue(invalid.validate().errors.any { it.code == "tabCatalog.timeline" })
    }

    @Test
    fun unknownCapabilityIsIgnoredWithoutAWarning() {
        val manifest = PluginJsonV1.decodeFromString<PluginManifestV1>(VALID_MANIFEST)
        val unknown =
            manifest.copy(
                platform =
                    manifest.socialPlatform.copy(
                        capabilities =
                            manifest.socialPlatform.capabilities +
                                (
                                    "example.datasource.future/v9" to
                                        CapabilityManifestV1(
                                            mapOf("read" to CapabilityOperationManifestV1()),
                                        )
                                ),
                    ),
            )

        val result = unknown.validate(validMethodTable())

        assertTrue(result.isValid)
        assertEquals(emptyList(), result.warnings)
    }

    @Test
    fun originGrantsRejectInvalidHostAndPort() {
        val manifest = PluginJsonV1.decodeFromString<PluginManifestV1>(VALID_MANIFEST)

        listOf(
            "https://bad..host",
            "https://example.com:99999",
            "https://example.com/",
            "https://example.com:443",
            "https://example.com:0443",
            "https://EXAMPLE.com",
        ).forEach { origin ->
            listOf(
                PluginPermissionsV1(authOrigins = setOf(origin)),
                PluginPermissionsV1(httpOrigins = setOf(origin)),
            ).forEach { permissions ->
                val result = manifest.copy(permissions = permissions).validate(validMethodTable())
                assertFalse(result.isValid)
                assertTrue(result.errors.any { it.code == "permission.origin" })
            }
        }
    }

    @Test
    fun cookieStartUrlMustUseAnApprovedOrigin() {
        val manifest = PluginJsonV1.decodeFromString<PluginManifestV1>(VALID_MANIFEST)
        val cookieMethod =
            LoginMethodManifestV1(
                id = "cookie",
                interaction = LoginInteractionV1.WebCookie,
                title = PluginTextV1.Literal("Cookie"),
                cookie =
                    WebCookieManifestV1(
                        startUrl = "https://unapproved.example/login",
                        probes =
                            listOf(
                                CookieProbeManifestV1(
                                    url = "${PluginAbiV1.ACCOUNT_ORIGIN}/cookie",
                                    cookies = listOf(CookieRequirementManifestV1("session")),
                                ),
                            ),
                    ),
            )
        val result =
            manifest
                .copy(platform = manifest.socialPlatform.copy(loginMethods = manifest.socialPlatform.loginMethods + cookieMethod))
                .validate(
                    validMethodTable().copy(
                        methods = validMethodTable().methods + setOf("login.cookie.begin", "login.cookie.check"),
                    ),
                )

        assertFalse(result.isValid)
        assertTrue(result.errors.any { it.code == "cookie.startUrl.origin" })
    }

    @Test
    fun timelineDeepLinkMustReferenceDeclaredTimeline() {
        val manifest = PluginJsonV1.decodeFromString<PluginManifestV1>(VALID_MANIFEST)
        val result =
            manifest
                .copy(
                    platform =
                        manifest.socialPlatform.copy(
                            deepLinks =
                                listOf(
                                    DeepLinkManifestV1(
                                        path = listOf(DeepLinkPathSegmentV1.Literal("local")),
                                        target = DeepLinkTargetV1(DeepLinkTargetTypeV1.Timeline, "missing"),
                                    ),
                                ),
                        ),
                ).validate(validMethodTable())

        assertFalse(result.isValid)
        assertTrue(result.errors.any { it.code == "deepLink.timeline" })
    }

    @Test
    fun partialHostInterfacesAndDynamicNotificationFiltersAreRejected() {
        val manifest = PluginJsonV1.decodeFromString<PluginManifestV1>(VALID_MANIFEST)
        val partialProfile =
            manifest.copy(
                platform =
                    manifest.socialPlatform.copy(
                        capabilities =
                            manifest.socialPlatform.capabilities +
                                (
                                    PluginAbiV1.Capabilities.LIST to
                                        CapabilityManifestV1(
                                            operations = mapOf("page" to CapabilityOperationManifestV1()),
                                        )
                                ),
                    ),
            )
        val notificationWithoutStaticFilters =
            manifest.copy(
                platform =
                    manifest.socialPlatform.copy(
                        capabilities =
                            manifest.socialPlatform.capabilities +
                                (
                                    PluginAbiV1.Capabilities.NOTIFICATION to
                                        CapabilityManifestV1(
                                            operations = mapOf("page" to CapabilityOperationManifestV1()),
                                        )
                                ),
                    ),
            )

        assertTrue(partialProfile.validate().errors.any { it.code == "capability.incomplete" })
        assertTrue(notificationWithoutStaticFilters.validate().errors.any { it.code == "notification.filters" })
    }

    @Test
    fun staticNotificationFiltersAndRelationActionsAreAccepted() {
        val manifest = PluginJsonV1.decodeFromString<PluginManifestV1>(VALID_MANIFEST)
        val configured =
            manifest.copy(
                platform =
                    manifest.socialPlatform.copy(
                        capabilities =
                            manifest.socialPlatform.capabilities +
                                mapOf(
                                    PluginAbiV1.Capabilities.NOTIFICATION to
                                        CapabilityManifestV1(
                                            operations = mapOf("page" to CapabilityOperationManifestV1()),
                                            notificationFilters =
                                                setOf(
                                                    NotificationFilterKindV1.All,
                                                    NotificationFilterKindV1.Mention,
                                                ),
                                        ),
                                    PluginAbiV1.Capabilities.RELATION to
                                        CapabilityManifestV1(
                                            operations =
                                                mapOf(
                                                    "state" to CapabilityOperationManifestV1(),
                                                    "mutate" to CapabilityOperationManifestV1(),
                                                ),
                                            relationActions = setOf(RelationActionKindV1.Follow),
                                        ),
                                ),
                    ),
            )

        assertTrue(configured.validate().isValid)
    }

    @Test
    fun catalogUsesBcp47FallbackAndNamedArguments() {
        val bundle =
            PluginCatalogBundleV1(
                pluginId = "dev.dimension.flare.sample.pixelfed",
                defaultLocale = "en",
                catalogs =
                    mapOf(
                        "en" to mapOf("welcome" to "Welcome, {name}: {count}"),
                        "zh-Hans" to mapOf("welcome" to "欢迎，{name}：{count}"),
                    ),
            )
        val text =
            UiText.ExternalRef(
                namespace = bundle.pluginId,
                key = "welcome",
                fallback = "Hello, {name}",
                args =
                    mapOf(
                        "name" to UiTextArgument.StringValue("Flare"),
                        "count" to UiTextArgument.NumberValue(2.0),
                    ),
            )

        assertEquals("欢迎，Flare：2", bundle.resolve(text, "zh-Hans-CN"))
        assertEquals("Welcome, Flare: 2", bundle.resolve(text, "fr-FR"))
        assertIs<UiText.ExternalRef>(PluginTextV1.Localized("welcome", "Hello").toUiText(bundle.pluginId))
    }

    @Test
    fun guestOriginRequiresApiV2AndExactHttpsOrigin() {
        assertFalse(validateManifest(apiVersion = 1, guest = """{"enabled":true,"origin":"https://manga.example"}""").isValid)
        assertFalse(validateManifest(apiVersion = 2, guest = """{"enabled":true,"origin":"https://manga.example/path"}""").isValid)
        assertFalse(validateManifest(apiVersion = 2, guest = """{"enabled":false,"origin":"https://manga.example"}""").isValid)
        assertTrue(validateManifest(apiVersion = 2, guest = """{"enabled":false,"origin":null}""").isValid)
        assertTrue(
            validateManifest(
                apiVersion = 2,
                loginMethods = "[]",
                guest = """{"enabled":true,"origin":"https://manga.example"}""",
            ).isValid,
        )
        assertEquals("https://manga.example", GuestManifestV1(enabled = true, origin = "https://manga.example").origin)
    }

    @Test
    fun postMutateOnlyAllowsForwardCompatibleUnknownOperationsOnApiV2() {
        val base = PluginJsonV1.decodeFromString<PluginManifestV1>(VALID_MANIFEST)
        val postWithFutureOp =
            CapabilityManifestV1(
                operations =
                    mapOf(
                        "mutate" to CapabilityOperationManifestV1(),
                        "futureReactionSummary" to CapabilityOperationManifestV1(),
                    ),
            )
        val v2MutatePlusUnknown =
            base.copy(
                apiVersion = 2,
                platform =
                    base.socialPlatform.copy(
                        capabilities = base.socialPlatform.capabilities + (PluginAbiV1.Capabilities.POST to postWithFutureOp),
                    ),
            )
        assertTrue(v2MutatePlusUnknown.validate().isValid)

        val v1MutatePlusUnknown = v2MutatePlusUnknown.copy(apiVersion = 1)
        assertTrue(v1MutatePlusUnknown.validate().errors.any { it.code == "capability.incomplete" })

        val v2MutatePlusKnownContextWithoutDetail =
            base.copy(
                apiVersion = 2,
                platform =
                    base.socialPlatform.copy(
                        capabilities =
                            base.socialPlatform.capabilities +
                                (
                                    PluginAbiV1.Capabilities.POST to
                                        CapabilityManifestV1(
                                            operations =
                                                mapOf(
                                                    "mutate" to CapabilityOperationManifestV1(),
                                                    "context" to CapabilityOperationManifestV1(),
                                                ),
                                        )
                                ),
                    ),
            )
        assertTrue(v2MutatePlusKnownContextWithoutDetail.validate().errors.any { it.code == "capability.incomplete" })
    }

    @Test
    fun recommendedOriginsAndAllowCustomOriginRequireApiV2AndStrictOriginRules() {
        assertFalse(
            validateManifest(
                apiVersion = 1,
                recommendedOrigins = """[{"origin":"https://exhentai.org"}]""",
            ).isValid,
        )
        assertFalse(
            validateManifest(
                apiVersion = 1,
                allowCustomOrigin = false,
                recommendedOrigins = """[{"origin":"https://exhentai.org"}]""",
            ).isValid,
        )
        assertFalse(
            validateManifest(
                apiVersion = 2,
                allowCustomOrigin = false,
                recommendedOrigins = "[]",
            ).isValid,
        )
        val tooMany = (1..9).joinToString(",") { """{"origin":"https://site$it.example"}""" }
        assertFalse(
            validateManifest(
                apiVersion = 2,
                recommendedOrigins = "[$tooMany]",
            ).isValid,
        )
        assertFalse(
            validateManifest(
                apiVersion = 2,
                recommendedOrigins = """[{"origin":"https://exhentai.org"},{"origin":"https://exhentai.org"}]""",
            ).isValid,
        )
        listOf(
            "http://exhentai.org",
            "https://exhentai.org/",
            "https://exhentai.org/gallery",
            "https://EXHENTAI.ORG",
            "https://exhentai.org:443",
            "https://bad..host",
        ).forEach { invalidOrigin ->
            assertFalse(
                validateManifest(
                    apiVersion = 2,
                    recommendedOrigins = """[{"origin":"$invalidOrigin"}]""",
                ).isValid,
                "Expected invalid origin to fail: $invalidOrigin",
            )
        }
        assertFalse(
            validateManifest(
                apiVersion = 2,
                allowCustomOrigin = false,
                recommendedOrigins = """[{"origin":"https://exhentai.org"}]""",
                guest = """{"enabled":true,"origin":"https://e-hentai.org"}""",
            ).isValid,
        )
        assertFalse(
            validateManifest(
                apiVersion = 2,
                recommendedOrigins = """[{"origin":"https://exhentai.org","name":"   "}]""",
            ).isValid,
        )
        assertFalse(
            validateManifest(
                apiVersion = 2,
                recommendedOrigins = """[{"origin":"https://exhentai.org","description":{"key":"1bad","fallback":"Desc"}}]""",
            ).isValid,
        )
        assertTrue(
            validateManifest(
                apiVersion = 2,
                allowCustomOrigin = false,
                recommendedOrigins =
                    """[
                      {"origin":"https://exhentai.org","name":{"key":"origin.eh.name","fallback":"ExHentai"},"description":{"key":"origin.eh.desc","fallback":"Gallery"}},
                      {"origin":"https://e-hentai.org:8443"}
                    ]""",
                guest = """{"enabled":true,"origin":"https://exhentai.org"}""",
            ).isValid,
        )

        val base = PluginJsonV1.decodeFromString<PluginManifestV1>(VALID_MANIFEST)
        val localizedManifest =
            base.copy(
                apiVersion = 2,
                platform =
                    base.socialPlatform.copy(
                        name = PluginTextV1.Literal("Single Site"),
                        recommendedOrigins =
                            listOf(
                                RecommendedOriginManifestV1(
                                    origin = "https://exhentai.org",
                                    name = PluginTextV1.Localized("origin.eh.name", "ExHentai"),
                                    description = PluginTextV1.Localized("origin.eh.desc", "Gallery"),
                                ),
                            ),
                        allowCustomOrigin = false,
                    ),
            )
        assertFailsWith<IllegalArgumentException> {
            validatePluginCatalogs(
                localizedManifest,
                mapOf("en" to mapOf("origin.eh.name" to "ExHentai")),
            )
        }
        validatePluginCatalogs(
            localizedManifest,
            mapOf("en" to mapOf("origin.eh.name" to "ExHentai", "origin.eh.desc" to "Gallery")),
        )
    }

    @Test
    fun sessionChallengeRequiresApiV2ExclusiveProbesAndAuthOrigins() {
        assertEquals("flare.datasource.session-challenge/v1", PluginAbiV1.Capabilities.SESSION_CHALLENGE)
        assertEquals(
            "capabilities.sessionChallenge.complete",
            PluginAbiV1.capabilityMethod(PluginAbiV1.Capabilities.SESSION_CHALLENGE, "complete"),
        )
        assertFalse(
            PluginAbiV1.isDisplayableCapability(
                PluginAbiV1.Capabilities.SESSION_CHALLENGE,
                setOf("complete"),
            ),
        )

        val base = PluginJsonV1.decodeFromString<PluginManifestV1>(VALID_MANIFEST)
        val validProbes =
            listOf(
                CookieProbeManifestV1(
                    url = "${PluginAbiV1.ACCOUNT_ORIGIN}/gallery",
                    cookies = listOf(CookieRequirementManifestV1("cf_clearance")),
                ),
                CookieProbeManifestV1(
                    url = "https://auth.example/session",
                    cookies =
                        listOf(
                            CookieRequirementManifestV1("igneous", required = true),
                            CookieRequirementManifestV1("hint", required = false),
                        ),
                ),
            )
        val valid =
            base.copy(
                apiVersion = 2,
                permissions = PluginPermissionsV1(authOrigins = setOf("https://auth.example")),
                platform =
                    base.socialPlatform.copy(
                        capabilities =
                            base.socialPlatform.capabilities +
                                (
                                    PluginAbiV1.Capabilities.SESSION_CHALLENGE to
                                        CapabilityManifestV1(
                                            operations = mapOf("complete" to CapabilityOperationManifestV1()),
                                            challengeProbes = validProbes,
                                        )
                                ),
                    ),
            )
        val table =
            validMethodTable().copy(
                apiVersion = 2,
                methods = validMethodTable().methods + "capabilities.sessionChallenge.complete",
            )
        assertTrue(valid.validate(table).isValid)

        assertTrue(
            valid
                .copy(apiVersion = 1)
                .validate()
                .errors
                .any { it.code == "capability.version" },
        )

        val emptyProbes =
            valid.copy(
                platform =
                    valid.socialPlatform.copy(
                        capabilities =
                            valid.socialPlatform.capabilities +
                                (
                                    PluginAbiV1.Capabilities.SESSION_CHALLENGE to
                                        CapabilityManifestV1(
                                            operations = mapOf("complete" to CapabilityOperationManifestV1()),
                                            challengeProbes = emptyList(),
                                        )
                                ),
                    ),
            )
        assertTrue(emptyProbes.validate().errors.any { it.code == "cookie.probes" })

        val tooManyProbes =
            valid.copy(
                platform =
                    valid.socialPlatform.copy(
                        capabilities =
                            valid.socialPlatform.capabilities +
                                (
                                    PluginAbiV1.Capabilities.SESSION_CHALLENGE to
                                        CapabilityManifestV1(
                                            operations = mapOf("complete" to CapabilityOperationManifestV1()),
                                            challengeProbes =
                                                (1..17).map { index ->
                                                    CookieProbeManifestV1(
                                                        url = "${PluginAbiV1.ACCOUNT_ORIGIN}/p$index",
                                                        cookies = listOf(CookieRequirementManifestV1("c$index")),
                                                    )
                                                },
                                        )
                                ),
                    ),
            )
        assertTrue(tooManyProbes.validate().errors.any { it.code == "cookie.probes" })

        val httpOriginOnly =
            valid.copy(
                permissions = PluginPermissionsV1(httpOrigins = setOf("https://auth.example")),
            )
        assertTrue(httpOriginOnly.validate().errors.any { it.code == "cookie.probe.origin" })

        val probesOnTimeline =
            valid.copy(
                platform =
                    valid.socialPlatform.copy(
                        capabilities =
                            valid.socialPlatform.capabilities +
                                (
                                    PluginAbiV1.Capabilities.TIMELINE to
                                        CapabilityManifestV1(
                                            operations = mapOf("page" to CapabilityOperationManifestV1()),
                                            challengeProbes = listOf(validProbes.first()),
                                        )
                                ),
                    ),
            )
        assertTrue(probesOnTimeline.validate().errors.any { it.code == "capability.config" })
    }

    @Test
    fun platformMediaLayoutRequiresApiV2AndAcceptsGridOrCarousel() {
        val carouselManifest = decodeManifest(apiVersion = 2, mediaLayout = "carousel")
        assertEquals(MediaLayoutV1.Carousel, carouselManifest.socialPlatform.mediaLayout)
        assertTrue(carouselManifest.validate().isValid)

        val gridManifest = decodeManifest(apiVersion = 2, mediaLayout = "grid")
        assertEquals(MediaLayoutV1.Grid, gridManifest.socialPlatform.mediaLayout)
        assertTrue(gridManifest.validate().isValid)

        val v1Validation = validateManifest(apiVersion = 1, mediaLayout = "carousel")
        assertFalse(v1Validation.isValid)
        assertTrue(
            v1Validation.errors.any { it.code == "mediaLayout.version" && it.path == "platform.mediaLayout" },
            "Expected mediaLayout.version at platform.mediaLayout, got: ${v1Validation.errors}",
        )
    }

    @Test
    fun platformShowGalleryContentRequiresApiV2AndAcceptsBoolean() {
        val trueManifest = decodeManifest(apiVersion = 2, showGalleryContent = true)
        assertEquals(true, trueManifest.socialPlatform.showGalleryContent)
        assertTrue(trueManifest.validate().isValid)

        val falseManifest = decodeManifest(apiVersion = 2, showGalleryContent = false)
        assertEquals(false, falseManifest.socialPlatform.showGalleryContent)
        assertTrue(falseManifest.validate().isValid)

        val v1TrueValidation = validateManifest(apiVersion = 1, showGalleryContent = true)
        assertFalse(v1TrueValidation.isValid)
        assertTrue(
            v1TrueValidation.errors.any { it.code == "showGalleryContent.version" && it.path == "platform.showGalleryContent" },
            "Expected showGalleryContent.version at platform.showGalleryContent, got: ${v1TrueValidation.errors}",
        )

        val v1FalseValidation = validateManifest(apiVersion = 1, showGalleryContent = false)
        assertFalse(v1FalseValidation.isValid)
        assertTrue(
            v1FalseValidation.errors.any { it.code == "showGalleryContent.version" && it.path == "platform.showGalleryContent" },
            "Expected showGalleryContent.version at platform.showGalleryContent, got: ${v1FalseValidation.errors}",
        )

        val v1OmittedManifest = decodeManifest(apiVersion = 1)
        assertEquals(null, v1OmittedManifest.socialPlatform.showGalleryContent)
        assertTrue(v1OmittedManifest.validate().isValid)
    }

    private fun decodeManifest(
        apiVersion: Int,
        loginMethods: String = """[{"id":"oauth","interaction":"OAuth","title":"OAuth"}]""",
        guest: String? = null,
        recommendedOrigins: String? = null,
        allowCustomOrigin: Boolean? = null,
        mediaLayout: String? = null,
        showGalleryContent: Boolean? = null,
    ): PluginManifestV1 {
        val root = PluginJsonV1.parseToJsonElement(VALID_MANIFEST).jsonObject
        val platform = root.getValue("platform").jsonObject
        val updatedPlatform =
            buildMap {
                putAll(platform)
                put("loginMethods", PluginJsonV1.parseToJsonElement(loginMethods))
                if (guest != null) {
                    put("guest", PluginJsonV1.parseToJsonElement(guest))
                }
                if (recommendedOrigins != null) {
                    put("recommendedOrigins", PluginJsonV1.parseToJsonElement(recommendedOrigins))
                }
                if (allowCustomOrigin != null) {
                    put("allowCustomOrigin", JsonPrimitive(allowCustomOrigin))
                }
                if (mediaLayout != null) {
                    put("mediaLayout", JsonPrimitive(mediaLayout))
                }
                if (showGalleryContent != null) {
                    put("showGalleryContent", JsonPrimitive(showGalleryContent))
                }
            }
        val updatedManifest =
            JsonObject(
                buildMap {
                    putAll(root)
                    put("apiVersion", JsonPrimitive(apiVersion))
                    put("platform", JsonObject(updatedPlatform))
                },
            )
        return PluginJsonV1.decodeFromJsonElement<PluginManifestV1>(updatedManifest)
    }

    private fun validateManifest(
        apiVersion: Int,
        loginMethods: String = """[{"id":"oauth","interaction":"OAuth","title":"OAuth"}]""",
        guest: String? = null,
        recommendedOrigins: String? = null,
        allowCustomOrigin: Boolean? = null,
        mediaLayout: String? = null,
        showGalleryContent: Boolean? = null,
    ): ManifestValidationV1 =
        decodeManifest(
            apiVersion = apiVersion,
            loginMethods = loginMethods,
            guest = guest,
            recommendedOrigins = recommendedOrigins,
            allowCustomOrigin = allowCustomOrigin,
            mediaLayout = mediaLayout,
            showGalleryContent = showGalleryContent,
        ).validate()

    private fun validMethodTable(): PluginMethodTableV1 =
        PluginMethodTableV1(
            apiVersion = 1,
            methods =
                setOf(
                    "detector.detect",
                    "login.oauth.begin",
                    "login.oauth.resume",
                    "capabilities.timeline.page",
                    "capabilities.profile.byId",
                    "capabilities.profile.byHandle",
                    "capabilities.profile.timeline",
                    "capabilities.compose.publish",
                ),
        )

    private companion object {
        val VALID_MANIFEST =
            """
            {
              "schemaVersion": 1,
              "apiVersion": 1,
              "id": "dev.dimension.flare.sample.pixelfed",
              "version": "0.1.0",
              "defaultLocale": "en",
              "name": "Pixelfed sample",
              "platform": {
                "id": "Pixelfed",
                "name": { "key": "platform.name", "fallback": "Pixelfed" },
                "detector": { "priority": 100 },
                "loginMethods": [
                  { "id": "oauth", "interaction": "OAuth", "title": "OAuth" }
                ],
                "capabilities": {
                  "${PluginAbiV1.Capabilities.TIMELINE}": {
                    "operations": { "page": { "directions": ["refresh", "older"] } }
                  },
                  "${PluginAbiV1.Capabilities.PROFILE}": {
                    "operations": {
                      "byId": {},
                      "byHandle": {},
                      "timeline": { "directions": ["refresh", "older"] }
                    }
                  },
                  "${PluginAbiV1.Capabilities.COMPOSE}": {
                    "operations": { "publish": {} }
                  }
                },
                "timelines": [
                  { "id": "home", "title": "Home", "defaultForNewAccount": true }
                ],
                "profileTabs": [
                  { "id": "posts", "title": "Posts" }
                ],
                "deepLinks": [
                  {
                    "path": [{ "type": "capture", "name": "username" }],
                    "target": { "type": "Profile", "value": "{username}" }
                  }
                ],
                "composeDefaults": { "supportedTypes": ["new", "reply", "quote"],
                  "text": { "maxLength": 500 },
                  "media": {
                    "minCountForNew": 1,
                    "maxCount": 4,
                    "maxBytes": 10485760,
                    "supportedMimeTypes": ["image/jpeg", "image/png"]
                  },
                  "visibility": {
                    "allowed": ["public", "unlisted", "followers"],
                    "default": "public"
                  }
                }
              }
            }
            """.trimIndent()
    }
}

package dev.dimension.flare.feature.plugin.wire

import dev.dimension.flare.feature.plugin.abi.PluginJsonV1
import kotlinx.serialization.SerializationException
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class WireAccountEditV1Test {
    @Test
    fun rejectsRemoteImageUrlsWhenMediaNetworkIsDisabled() {
        val url = "https://cdn.example.org/image.png"
        assertFailsWith<IllegalArgumentException> {
            validDraft().copy(avatar = ProfileImageSlotV1(currentUrl = url)).requireValid(allowMediaNetwork = false)
        }
        assertFailsWith<IllegalArgumentException> {
            validDraft().copy(banner = ProfileImageSlotV1(currentUrl = url)).requireValid(allowMediaNetwork = false)
        }
        assertFailsWith<IllegalArgumentException> {
            validDraft().copy(avatar = ProfileImageSlotV1(currentUrl = "")).requireValid(allowMediaNetwork = false)
        }
        validDraft()
            .copy(
                avatar = ProfileImageSlotV1(currentUrl = url),
                banner = ProfileImageSlotV1(currentUrl = url),
            ).requireValid(allowMediaNetwork = true)
        assertFailsWith<IllegalArgumentException> {
            validDraft()
                .copy(avatar = ProfileImageSlotV1(currentUrl = "http://cdn.example.org/avatar.png"))
                .requireValid(allowMediaNetwork = true)
        }
        assertFailsWith<IllegalArgumentException> {
            validDraft()
                .copy(banner = ProfileImageSlotV1(currentUrl = "https://user:pass@cdn.example.org/banner.png"))
                .requireValid(allowMediaNetwork = true)
        }
    }

    @Test
    fun rejectsUrlInputWhenMediaNetworkIsDisabled() {
        assertFailsWith<IllegalArgumentException> {
            validDraft().copy(avatar = ProfileImageSlotV1(supportsUrlInput = true)).requireValid(allowMediaNetwork = false)
        }
        assertFailsWith<IllegalArgumentException> {
            validDraft().copy(banner = ProfileImageSlotV1(supportsUrlInput = true)).requireValid(allowMediaNetwork = false)
        }
        validDraft()
            .copy(
                avatar = ProfileImageSlotV1(supportsUrlInput = true),
                banner = ProfileImageSlotV1(supportsUrlInput = true),
            ).requireValid(allowMediaNetwork = true)
    }

    @Test
    fun validatesLinkUrlsAllowingFragmentsAndRejectingInsecureOrCredentialedUrls() {
        val linkWithFragment =
            AccountEditLinkV1(
                id = "security",
                title = WireTextV1(value = "Security"),
                url = "https://example.org/settings#security",
            )
        AccountEditDraftV1(links = listOf(linkWithFragment)).requireValid(allowMediaNetwork = false)

        listOf(
            "",
            " ",
            "/settings",
            "http://example.org/settings",
            "javascript:alert(1)",
            "data:text/html,settings",
            "https://user:pass@example.org/settings",
            "https://example.org/settings\nfoo",
        ).forEach { invalidUrl ->
            assertFailsWith<IllegalArgumentException>("url=$invalidUrl") {
                AccountEditDraftV1(links = listOf(linkWithFragment.copy(url = invalidUrl)))
                    .requireValid(allowMediaNetwork = false)
            }
        }
    }

    @Test
    fun enforcesStructuralBoundsAndUniqueAsciiIds() {
        val valid = validDraft()
        valid.requireValid(allowMediaNetwork = true)

        assertFailsWith<IllegalArgumentException> {
            valid
                .copy(
                    sections =
                        (1..17).map { index ->
                            AccountEditSectionV1(id = "section_$index")
                        },
                ).requireValid(allowMediaNetwork = true)
        }
        assertFailsWith<IllegalArgumentException> {
            val fields =
                (1..65).map { index ->
                    AccountEditFieldV1.Toggle(id = "field_$index", label = WireTextV1(value = "Field $index"))
                }
            valid
                .copy(
                    sections = listOf(AccountEditSectionV1(id = "s1", fields = fields)),
                ).requireValid(allowMediaNetwork = true)
        }
        listOf(0, 21).forEach { maxItems ->
            assertFailsWith<IllegalArgumentException>("maxItems=$maxItems") {
                valid
                    .copy(
                        sections =
                            listOf(
                                AccountEditSectionV1(
                                    id = "s1",
                                    fields =
                                        listOf(
                                            AccountEditFieldV1.KeyValueList(
                                                id = "kv",
                                                label = WireTextV1(value = "Fields"),
                                                maxItems = maxItems,
                                            ),
                                        ),
                                ),
                            ),
                    ).requireValid(allowMediaNetwork = true)
            }
        }
        listOf(0, 51).forEach { optionCount ->
            assertFailsWith<IllegalArgumentException>("optionCount=$optionCount") {
                valid
                    .copy(
                        sections =
                            listOf(
                                AccountEditSectionV1(
                                    id = "s1",
                                    fields =
                                        listOf(
                                            AccountEditFieldV1.SingleSelect(
                                                id = "sel",
                                                label = WireTextV1(value = "Choice"),
                                                options =
                                                    (1..optionCount).map { idx ->
                                                        AccountEditSelectOptionV1(
                                                            id = "opt_$idx",
                                                            label = WireTextV1(value = "Option $idx"),
                                                        )
                                                    },
                                            ),
                                        ),
                                ),
                            ),
                    ).requireValid(allowMediaNetwork = true)
            }
        }
        assertFailsWith<IllegalArgumentException> {
            valid
                .copy(
                    links =
                        (1..17).map { index ->
                            AccountEditLinkV1(
                                id = "link_$index",
                                title = WireTextV1(value = "Link $index"),
                                url = "https://example.org/$index",
                            )
                        },
                ).requireValid(allowMediaNetwork = true)
        }
        // Duplicate field IDs across sections
        assertFailsWith<IllegalArgumentException> {
            valid
                .copy(
                    sections =
                        listOf(
                            AccountEditSectionV1(
                                id = "s1",
                                fields = listOf(AccountEditFieldV1.Toggle(id = "dup", label = WireTextV1(value = "A"))),
                            ),
                            AccountEditSectionV1(
                                id = "s2",
                                fields = listOf(AccountEditFieldV1.Toggle(id = "dup", label = WireTextV1(value = "B"))),
                            ),
                        ),
                ).requireValid(allowMediaNetwork = true)
        }
        // Duplicate section IDs
        assertFailsWith<IllegalArgumentException> {
            valid
                .copy(
                    sections =
                        listOf(
                            AccountEditSectionV1(id = "dup"),
                            AccountEditSectionV1(id = "dup"),
                        ),
                ).requireValid(allowMediaNetwork = true)
        }
        // Duplicate link IDs
        assertFailsWith<IllegalArgumentException> {
            valid
                .copy(
                    links =
                        listOf(
                            AccountEditLinkV1(id = "dup", title = WireTextV1(value = "A"), url = "https://example.org/a"),
                            AccountEditLinkV1(id = "dup", title = WireTextV1(value = "B"), url = "https://example.org/b"),
                        ),
                ).requireValid(allowMediaNetwork = true)
        }
        // Invalid IDs (non-ASCII, empty, > 64 chars, leading digit/dash, space)
        listOf("", "设置", "a b", "a".repeat(65), "-bad", "1bad").forEach { badId ->
            assertFailsWith<IllegalArgumentException>("sectionId=$badId") {
                valid.copy(sections = listOf(AccountEditSectionV1(id = badId))).requireValid(allowMediaNetwork = true)
            }
            assertFailsWith<IllegalArgumentException>("fieldId=$badId") {
                valid
                    .copy(
                        sections =
                            listOf(
                                AccountEditSectionV1(
                                    id = "s1",
                                    fields = listOf(AccountEditFieldV1.Toggle(id = badId, label = WireTextV1(value = "A"))),
                                ),
                            ),
                    ).requireValid(allowMediaNetwork = true)
            }
            assertFailsWith<IllegalArgumentException>("linkId=$badId") {
                valid
                    .copy(
                        links =
                            listOf(
                                AccountEditLinkV1(
                                    id = badId,
                                    title = WireTextV1(value = "A"),
                                    url = "https://example.org/a",
                                ),
                            ),
                    ).requireValid(allowMediaNetwork = true)
            }
        }
    }

    @Test
    fun linkIconAcceptsSettingsDefaultsWhenOmittedAndRejectsUnknownOrNull() {
        val explicit =
            PluginJsonV1.decodeFromString<AccountEditLinkV1>(
                """{"id":"prefs","title":{"value":"Prefs"},"icon":"Settings","url":"https://example.org/prefs"}""",
            )
        assertEquals(HostIconV1.Settings, explicit.icon)

        val omitted =
            PluginJsonV1.decodeFromString<AccountEditLinkV1>(
                """{"id":"prefs","title":{"value":"Prefs"},"url":"https://example.org/prefs"}""",
            )
        assertEquals(HostIconV1.Settings, omitted.icon)

        val base = PluginJsonV1.encodeToJsonElement(explicit).jsonObject
        listOf(JsonPrimitive("UnknownIcon"), JsonNull, JsonPrimitive(123)).forEach { badIcon ->
            assertFailsWith<SerializationException>("icon=$badIcon") {
                PluginJsonV1.decodeFromJsonElement<AccountEditLinkV1>(JsonObject(base + ("icon" to badIcon)))
            }
        }
    }

    @Test
    fun serializesUpdateRequestWithFullSnapshotAndTaggedValues() {
        val request =
            AccountEditUpdateRequestV1(
                revision = "rev-1",
                displayName = "Alice",
                bio = "Hello",
                avatar = ProfileImageUpdateV1.Upload(ComposeAssetV1(handle = "avatar", fileName = "avatar.png", mimeType = "image/png")),
                banner = ProfileImageUpdateV1.SetUrl("https://cdn.example.org/banner.png"),
                values =
                    mapOf(
                        "location" to AccountEditFieldValueV1.Text("Tokyo"),
                        "locked" to AccountEditFieldValueV1.Toggle(true),
                        "links" to AccountEditFieldValueV1.KeyValueList(listOf(AccountEditKeyValueEntryV1("Site", "https://example.org"))),
                        "privacy" to AccountEditFieldValueV1.SingleSelect("public"),
                    ),
            )
        val encoded = PluginJsonV1.encodeToString(request)
        val json = PluginJsonV1.parseToJsonElement(encoded).jsonObject
        assertEquals("rev-1", json.getValue("revision").jsonPrimitive.content)
        assertEquals("Alice", json.getValue("displayName").jsonPrimitive.content)
        assertEquals("Hello", json.getValue("bio").jsonPrimitive.content)
        assertEquals(
            "upload",
            json
                .getValue("avatar")
                .jsonObject
                .getValue("type")
                .jsonPrimitive.content,
        )
        assertEquals(
            "setUrl",
            json
                .getValue("banner")
                .jsonObject
                .getValue("type")
                .jsonPrimitive.content,
        )

        val values = json.getValue("values").jsonObject
        assertEquals(
            "text",
            values
                .getValue("location")
                .jsonObject
                .getValue("type")
                .jsonPrimitive.content,
        )
        assertEquals(
            "toggle",
            values
                .getValue("locked")
                .jsonObject
                .getValue("type")
                .jsonPrimitive.content,
        )
        assertEquals(
            "keyValueList",
            values
                .getValue("links")
                .jsonObject
                .getValue("type")
                .jsonPrimitive.content,
        )
        assertEquals(
            "singleSelect",
            values
                .getValue("privacy")
                .jsonObject
                .getValue("type")
                .jsonPrimitive.content,
        )

        val decoded = PluginJsonV1.decodeFromString<AccountEditUpdateRequestV1>(encoded)
        assertEquals(request, decoded)

        val removeAndUnchanged =
            AccountEditUpdateRequestV1(
                avatar = ProfileImageUpdateV1.Remove,
                banner = ProfileImageUpdateV1.Unchanged,
                values = mapOf("privacy" to AccountEditFieldValueV1.SingleSelect(null)),
            )
        val decoded2 = PluginJsonV1.decodeFromString<AccountEditUpdateRequestV1>(PluginJsonV1.encodeToString(removeAndUnchanged))
        assertNull(decoded2.displayName)
        assertNull(decoded2.bio)
        assertEquals(ProfileImageUpdateV1.Remove, decoded2.avatar)
        assertEquals(ProfileImageUpdateV1.Unchanged, decoded2.banner)
        assertEquals(AccountEditFieldValueV1.SingleSelect(null), decoded2.values["privacy"])
    }

    @Test
    fun updateResultRejectsProfileMediaWhenMediaNetworkIsDisabled() {
        val baseProfile =
            ProfileV1(
                key = EntityKeyV1("me", "example.org"),
                handle = "me@example.org",
                displayName = "Alice",
            )
        AccountEditUpdateResultV1(profile = null).requireValid(allowMediaNetwork = false)
        AccountEditUpdateResultV1(profile = baseProfile).requireValid(allowMediaNetwork = false)

        val mediaProfiles =
            listOf(
                baseProfile.copy(avatarUrl = "https://cdn.example.org/avatar.png"),
                baseProfile.copy(bannerUrl = "https://cdn.example.org/banner.png"),
                baseProfile.copy(displayNameRichText = RichTextV1(RichTextFormatV1.Html, "<img src=\"https://cdn.example.org/e.png\">")),
                baseProfile.copy(description = RichTextV1(RichTextFormatV1.Html, "<emoji src=\"https://cdn.example.org/e.png\"></emoji>")),
                baseProfile.copy(
                    fields =
                        listOf(
                            ProfileFieldV1(
                                name = "badge",
                                value = RichTextV1(RichTextFormatV1.Html, "<img src=\"https://cdn.example.org/b.png\">"),
                            ),
                        ),
                ),
            )
        mediaProfiles.forEach { profile ->
            val result = AccountEditUpdateResultV1(profile = profile)
            assertFailsWith<IllegalArgumentException>("profile=$profile") {
                result.requireValid(allowMediaNetwork = false)
            }
            result.requireValid(allowMediaNetwork = true)
        }
    }

    private fun validDraft(): AccountEditDraftV1 =
        AccountEditDraftV1(
            avatar =
                ProfileImageSlotV1(
                    currentUrl = "https://cdn.example.org/avatar.png",
                    supportsUpload = true,
                    supportsUrlInput = true,
                    canRemove = true,
                    supportedMimeTypes = setOf("image/png", "image/jpeg"),
                    maxBytes = 1024 * 1024,
                ),
            banner =
                ProfileImageSlotV1(
                    currentUrl = "https://cdn.example.org/banner.png",
                    supportsUpload = true,
                    supportsUrlInput = false,
                    canRemove = false,
                    supportedMimeTypes = setOf("image/png"),
                    maxBytes = 2 * 1024 * 1024,
                ),
            displayName = ProfileTextSlotV1(value = "Alice", maxLength = 30, allowBlank = false),
            bio = ProfileTextSlotV1(value = "Hello", maxLength = 160),
            sections =
                listOf(
                    AccountEditSectionV1(
                        id = "profile",
                        title = WireTextV1(value = "Profile"),
                        fields =
                            listOf(
                                AccountEditFieldV1.Text(
                                    id = "website",
                                    label = WireTextV1(value = "Website"),
                                    inputKind = TextInputKindV1.Url,
                                ),
                                AccountEditFieldV1.Toggle(
                                    id = "locked",
                                    label = WireTextV1(value = "Locked"),
                                    value = false,
                                ),
                                AccountEditFieldV1.KeyValueList(
                                    id = "fields",
                                    label = WireTextV1(value = "Metadata"),
                                    items = listOf(AccountEditKeyValueEntryV1("Role", "Dev")),
                                    maxItems = 4,
                                    maxKeyLength = 64,
                                    maxValueLength = 255,
                                ),
                                AccountEditFieldV1.SingleSelect(
                                    id = "privacy",
                                    label = WireTextV1(value = "Privacy"),
                                    selectedId = "public",
                                    options =
                                        listOf(
                                            AccountEditSelectOptionV1("public", WireTextV1(value = "Public")),
                                            AccountEditSelectOptionV1("private", WireTextV1(value = "Private")),
                                        ),
                                ),
                            ),
                    ),
                ),
            links =
                listOf(
                    AccountEditLinkV1(
                        id = "account",
                        title = WireTextV1(value = "Account settings"),
                        url = "https://example.org/settings#account",
                    ),
                ),
            revision = "rev-1",
        )
}

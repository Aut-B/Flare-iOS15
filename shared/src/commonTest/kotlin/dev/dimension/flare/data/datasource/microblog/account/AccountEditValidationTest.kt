package dev.dimension.flare.data.datasource.microblog.account

import dev.dimension.flare.data.datasource.microblog.MicroblogDataSource
import dev.dimension.flare.data.datasource.microblog.UnavailableMicroblogDataSource
import dev.dimension.flare.data.datasource.microblog.capabilities
import dev.dimension.flare.ui.model.UiStrings
import dev.dimension.flare.ui.model.asText
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.flowOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class AccountEditValidationTest {
    @Test
    fun countsLengthAcrossAllThreeModes() {
        val familyEmoji = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67" // 1 grapheme, 5 code points, 8 UTF-16 chars
        assertEquals(1, familyEmoji.countTextLength(TextLengthMode.Graphemes))
        assertEquals(5, familyEmoji.countTextLength(TextLengthMode.CodePoints))
        assertEquals(8, familyEmoji.countTextLength(TextLengthMode.Utf16Chars))
    }

    @Test
    fun validatesBlankAndMaxLengthOnTextSlots() {
        val required = ProfileTextSlot(value = "Alice", maxLength = 5, allowBlank = false)
        assertEquals(AccountEditValidationError.Required, AccountEditValidation.validateTextSlot(required, "   "))
        assertEquals(AccountEditValidationError.TooLong(5), AccountEditValidation.validateTextSlot(required, "123456"))
        assertNull(AccountEditValidation.validateTextSlot(required, "12345"))
    }

    @Test
    fun validatesDatesAndHttpUrlsAndAllowsBlank() {
        assertTrue(AccountEditValidation.validateDateYyyyMmDd(""))
        assertTrue(AccountEditValidation.validateDateYyyyMmDd("2000-02-29"))
        assertFalse(AccountEditValidation.validateDateYyyyMmDd("2001-02-29"))
        assertFalse(AccountEditValidation.validateDateYyyyMmDd("2000-13-01"))
        assertFalse(AccountEditValidation.validateDateYyyyMmDd("2000/01/01"))

        assertTrue(AccountEditValidation.validateHttpUrl(""))
        assertTrue(AccountEditValidation.validateHttpUrl("https://example.com/a#b"))
        assertTrue(AccountEditValidation.validateHttpUrl("http://example.com"))
        assertFalse(AccountEditValidation.validateHttpUrl("javascript:alert(1)"))
        assertFalse(AccountEditValidation.validateHttpUrl("not a url"))

        assertFalse(AccountEditValidation.validateImageUrl("", requireHttps = false))
        assertFalse(AccountEditValidation.validateImageUrl("   ", requireHttps = true))
        assertTrue(AccountEditValidation.validateImageUrl("http://cdn.example.com/a.png", requireHttps = false))
        assertTrue(AccountEditValidation.validateImageUrl("https://user:pass@cdn.example.com/a.png", requireHttps = false))
        assertTrue(AccountEditValidation.validateImageUrl("https://cdn.example.com/a.png#frag", requireHttps = false))
        assertFalse(AccountEditValidation.validateImageUrl("http://cdn.example.com/a.png", requireHttps = true))
        assertFalse(AccountEditValidation.validateImageUrl("https://user:pass@cdn.example.com/a.png", requireHttps = true))
        assertFalse(AccountEditValidation.validateImageUrl("https://user@cdn.example.com/a.png", requireHttps = true))
        assertFalse(AccountEditValidation.validateImageUrl("https://cdn.example.com/a.png#frag", requireHttps = true))
        assertFalse(AccountEditValidation.validateImageUrl("https://cdn.example.com/${"a".repeat(8_200)}", requireHttps = true))
        assertTrue(AccountEditValidation.validateImageUrl("https://cdn.example.com/a.png", requireHttps = true))
    }

    @Test
    fun validatesKeyValueListItemLimitsAndLengths() {
        val field =
            AccountEditField.KeyValueList(
                id = "fields",
                label = UiStrings.AccountEditFieldCustomFields.asText(),
                items = persistentListOf(),
                maxItems = 2,
                maxKeyLength = 3,
                maxValueLength = 4,
            )
        assertEquals(
            AccountEditValidationError.TooLong(2),
            AccountEditValidation.validateField(
                field,
                AccountEditFieldValue.KeyValueList(
                    listOf(
                        AccountEditField.KeyValueList.Entry("k1", "v1"),
                        AccountEditField.KeyValueList.Entry("k2", "v2"),
                        AccountEditField.KeyValueList.Entry("k3", "v3"),
                    ),
                ),
            ),
        )
        assertEquals(
            AccountEditValidationError.TooLong(3),
            AccountEditValidation.validateField(
                field,
                AccountEditFieldValue.KeyValueList(listOf(AccountEditField.KeyValueList.Entry("1234", "ok"))),
            ),
        )
        assertEquals(
            AccountEditValidationError.TooLong(4),
            AccountEditValidation.validateField(
                field,
                AccountEditFieldValue.KeyValueList(listOf(AccountEditField.KeyValueList.Entry("k1", "12345"))),
            ),
        )
        assertNull(
            AccountEditValidation.validateField(
                field,
                AccountEditFieldValue.KeyValueList(listOf(AccountEditField.KeyValueList.Entry("k1", "v1"))),
            ),
        )
    }

    @Test
    fun validatesTextFieldInputKindsAndSingleSelectRequired() {
        val urlField =
            AccountEditField.Text(
                id = "website",
                label = UiStrings.AccountEditFieldWebsite.asText(),
                value = "",
                inputKind = AccountEditField.Text.InputKind.Url,
            )
        assertEquals(
            AccountEditValidationError.InvalidUrl,
            AccountEditValidation.validateField(urlField, AccountEditFieldValue.Text("ftp://example.com")),
        )
        assertNull(
            AccountEditValidation.validateField(urlField, AccountEditFieldValue.Text("https://example.com")),
        )

        val dateField =
            AccountEditField.Text(
                id = "birthday",
                label = UiStrings.AccountEditFieldBirthday.asText(),
                value = "",
                inputKind = AccountEditField.Text.InputKind.Date,
            )
        assertEquals(
            AccountEditValidationError.InvalidDate,
            AccountEditValidation.validateField(dateField, AccountEditFieldValue.Text("1900-02-29")),
        )
        assertNull(
            AccountEditValidation.validateField(dateField, AccountEditFieldValue.Text("2024-02-29")),
        )

        val selectField =
            AccountEditField.SingleSelect(
                id = "privacy",
                label = UiStrings.AccountEditFieldDefaultPrivacy.asText(),
                selectedId = "public",
                options = persistentListOf(AccountEditField.SingleSelect.Option("public", UiStrings.AccountEditPrivacyPublic.asText())),
                allowNone = false,
            )
        assertEquals(
            AccountEditValidationError.Required,
            AccountEditValidation.validateField(selectField, AccountEditFieldValue.SingleSelect(null)),
        )
        assertNull(
            AccountEditValidation.validateField(selectField, AccountEditFieldValue.SingleSelect("public")),
        )
    }

    @Test
    fun legacyCapabilitySetMapsAccountSettingsDataSource() {
        val capability =
            object : AccountSettingsCapability {
                override val availability =
                    flowOf(AccountSettingsAvailability(canEditProfile = true, hasAccountSettings = true))
            }
        val supported: MicroblogDataSource = FakeAccountSettingsDataSource(capability)
        val unsupported: MicroblogDataSource = UnavailableMicroblogDataSource
        assertSame(capability, supported.capabilities.accountSettings)
        assertNull(unsupported.capabilities.accountSettings)
        assertTrue(AccountSettingsAvailability(canEditProfile = true, hasAccountSettings = false).isAvailable)
        assertTrue(AccountSettingsAvailability(canEditProfile = false, hasAccountSettings = true).isAvailable)
        assertFalse(AccountSettingsAvailability(canEditProfile = false, hasAccountSettings = false).isAvailable)
    }
}

private class FakeAccountSettingsDataSource(
    override val accountSettingsCapability: AccountSettingsCapability,
) : MicroblogDataSource by UnavailableMicroblogDataSource,
    AccountSettingsDataSource

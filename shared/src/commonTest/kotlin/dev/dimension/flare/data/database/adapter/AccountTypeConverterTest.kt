package dev.dimension.flare.data.database.adapter

import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.DbAccountType
import dev.dimension.flare.model.MicroBlogKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class AccountTypeConverterTest {
    private val converter = AccountTypeConverter()

    @Test
    fun roundTripsAllAccountTypeVariantsIncludingDelimitersAndUnicode() {
        val cases: List<Pair<DbAccountType, String>> =
            listOf(
                AccountType.Guest to "g",
                AccountType.GuestHost("example.social") to "gh:example.social",
                AccountType.GuestHost("example.social:8443") to "gh:example.social:8443",
                AccountType.GuestHost("例え.社会") to "gh:例え.社会",
                AccountType.Specific(MicroBlogKey("user:1@a", "host:8080")) to "s:8:user:1@a:host:8080",
                AccountType.Specific(MicroBlogKey("", "")) to "s:0::",
                AccountType.Specific(MicroBlogKey("用户:🔥@x", "例え.社会:443")) to "s:7:用户:🔥@x:例え.社会:443",
                AccountType.GuestPlugin("plug:in_1", "example.com:443") to "gp:9:plug:in_1:example.com:443",
                AccountType.GuestPlugin("插件:✨", "jp.example.social:8080") to "gp:4:插件:✨:jp.example.social:8080",
            )

        for ((accountType, expectedEncoded) in cases) {
            val encoded = converter.fromEnum(accountType)
            assertEquals(expectedEncoded, encoded)
            assertEquals(accountType, converter.fromString(encoded))
        }
    }

    @Test
    fun specificAccountEncodingIsCompact() {
        val accountType = AccountType.Specific(MicroBlogKey("1234567890", "mastodon.social"))

        val encoded = converter.fromEnum(accountType)

        assertTrue(encoded.length < 40, "Expected encoded length < 40, got ${encoded.length}: $encoded")
        assertEquals(accountType, converter.fromString(encoded))
    }

    @Test
    fun invalidEncodingsThrowIllegalArgumentException() {
        val invalidInputs =
            listOf(
                "",
                "g:extra",
                "x:foo",
                "s:",
                "s:3:ab",
                "s:2:abx",
                "s:-1::",
                "s:0:",
                "s:99999999999999999999:a:b",
                "gp:4:abc",
                "gp:abc:d:e",
            )

        for (input in invalidInputs) {
            assertFailsWith<IllegalArgumentException>("Expected failure for '$input'") {
                converter.fromString(input)
            }
        }
    }
}

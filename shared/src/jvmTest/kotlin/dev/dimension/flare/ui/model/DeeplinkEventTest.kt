package dev.dimension.flare.ui.model

import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class DeeplinkEventTest {
    @Test
    fun retryTranslationRoundTrips() {
        val accountKey = MicroBlogKey("account", "example.com")
        val event =
            DeeplinkEvent(
                accountKey = accountKey,
                translationEvent =
                    DeeplinkEvent.TranslationEvent.RetryStatus(
                        accountType = AccountType.Specific(accountKey),
                        statusKey = MicroBlogKey("status", "example.com"),
                    ),
            )

        val parsed = assertNotNull(DeeplinkEvent.parse(event.toUri()))
        assertEquals(event, parsed)
    }
}

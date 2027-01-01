package dev.dimension.flare.ui.model

import dev.dimension.flare.data.datasource.microblog.PostEvent
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import kotlinx.collections.immutable.persistentListOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull

class DeeplinkEventTranslationTest {
    @Test
    fun roundTripsStatusAndProfileTranslationEvents() {
        val accountKey = MicroBlogKey("account", "example.com")
        val statusKey = MicroBlogKey("status", "example.com")
        val userKey = MicroBlogKey("user", "example.com")
        val events =
            listOf(
                DeeplinkEvent(
                    translationEvent =
                        DeeplinkEvent.TranslationEvent.TranslateStatus(
                            accountType = AccountType.Guest,
                            statusKey = statusKey,
                        ),
                ),
                DeeplinkEvent(
                    translationEvent =
                        DeeplinkEvent.TranslationEvent.ShowOriginalStatus(
                            accountType = AccountType.Specific(accountKey),
                            statusKey = statusKey,
                        ),
                ),
                DeeplinkEvent(
                    translationEvent =
                        DeeplinkEvent.TranslationEvent.RetryStatus(
                            accountType = AccountType.GuestHost("example.com"),
                            statusKey = statusKey,
                        ),
                ),
                DeeplinkEvent(
                    translationEvent =
                        DeeplinkEvent.TranslationEvent.TranslateProfile(
                            userKey = userKey,
                        ),
                ),
                DeeplinkEvent(
                    translationEvent =
                        DeeplinkEvent.TranslationEvent.ShowOriginalProfile(
                            userKey = userKey,
                        ),
                ),
                DeeplinkEvent(
                    translationEvent =
                        DeeplinkEvent.TranslationEvent.RetryProfile(
                            userKey = userKey,
                        ),
                ),
            )

        events.forEach { event ->
            val parsed = assertNotNull(DeeplinkEvent.parse(event.toUri()))
            assertEquals(event, parsed)
        }
    }

    @Test
    fun postEventRequiresAccountKey() {
        assertFailsWith<IllegalArgumentException> {
            DeeplinkEvent(
                accountKey = null,
                postEvent =
                    PostEvent.Misskey.Vote(
                        accountKey = MicroBlogKey("account", "example.com"),
                        postKey = MicroBlogKey("post", "example.com"),
                        options = persistentListOf(0),
                    ),
            )
        }
    }
}

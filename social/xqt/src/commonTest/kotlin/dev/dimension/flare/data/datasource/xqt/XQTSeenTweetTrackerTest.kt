package dev.dimension.flare.data.datasource.xqt

import dev.dimension.flare.data.platform.XQT_PLATFORM_ID
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.UiTranslatableText
import dev.dimension.flare.ui.render.toUi
import dev.dimension.flare.ui.render.toUiPlainText
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class XQTSeenTweetTrackerTest {
    private val accountKey = MicroBlogKey("1001", "x.com")
    private val otherAccountKey = MicroBlogKey("2002", "x.com")

    @Test
    fun extractsPostRetweetAndInlineParentIdsWhileIgnoringQuotesNotificationsAndForeignItems() {
        val tracker = XQTSeenTweetTracker(accountKey)

        val directPost = xqtPost("101")
        val retweetWrapper =
            UiTimelineV2.TimelinePostItem(
                post = xqtPost("201"),
                presentation =
                    UiTimelineV2.PostPresentation(
                        repost = xqtPost("202"),
                        quotes = persistentListOf(xqtPost("203")),
                    ),
            )
        val parentRetweet =
            UiTimelineV2.TimelinePostItem(
                post = xqtPost("301"),
                presentation = UiTimelineV2.PostPresentation(repost = xqtPost("302")),
            )
        val conversationChild =
            UiTimelineV2.TimelinePostItem(
                post = xqtPost("303"),
                presentation =
                    UiTimelineV2.PostPresentation(
                        inlineParents = listOf(parentRetweet, UiTimelineV2.TimelinePostItem(xqtPost("304"))).toImmutableList(),
                        quotes = persistentListOf(xqtPost("305")),
                    ),
            )
        val notificationItem =
            UiTimelineV2.TimelinePostItem(
                post = xqtPost("401"),
                presentation =
                    UiTimelineV2.PostPresentation(
                        notificationKey = MicroBlogKey("notif-1", "x.com"),
                    ),
            )
        val gap =
            UiTimelineV2.Gap(
                statusKey = MicroBlogKey("999", "timeline-gap"),
                createdAt = Instant.fromEpochMilliseconds(1).toUi(),
                nextKey = "next",
            )
        val otherAccount = xqtPost("501", accountType = AccountType.Specific(otherAccountKey))
        val mastodonPost = xqtPost("601", platformId = "Mastodon")
        val nonNumeric = xqtPost("tweet-abc")

        tracker.recordAccessed(directPost)
        tracker.recordAccessed(retweetWrapper)
        tracker.recordAccessed(conversationChild)
        tracker.recordAccessed(notificationItem)
        tracker.recordAccessed(gap)
        tracker.recordAccessed(otherAccount)
        tracker.recordAccessed(mastodonPost)
        tracker.recordAccessed(nonNumeric)

        assertEquals(
            listOf("303", "301", "302", "304", "201", "202", "101"),
            tracker.snapshotForRequest(),
        )
    }

    @Test
    fun capsRequestAndStoredSizesAndDeduplicatesNewestFirst() {
        val tracker =
            XQTSeenTweetTracker(
                accountKey = accountKey,
                maxRequestIds = 3,
                maxStoredIds = 4,
            )

        (1..6).forEach { id -> tracker.recordAccessed(xqtPost(id.toString())) }
        // Re-accessing an already pending ID must not duplicate it.
        tracker.recordAccessed(xqtPost("5"))

        assertEquals(listOf("6", "5", "4"), tracker.snapshotForRequest())

        // Acknowledge first 3; the 4th pending ID stays pending and fills the next snapshot first.
        tracker.acknowledgeSent(listOf("6", "5", "4"))
        assertEquals(listOf("3", "6", "5"), tracker.snapshotForRequest())
    }

    @Test
    fun snapshotThenAckRetainsPendingOnFailurePreservesInFlightAndExpiresRecentlySentWithoutRefreshingTtl() {
        var now = 1_000L
        val tracker =
            XQTSeenTweetTracker(
                accountKey = accountKey,
                maxRequestIds = 10,
                maxStoredIds = 10,
                recentlySentTtlMs = 5_000L,
                nowMs = { now },
            )

        tracker.recordAccessed(xqtPost("10"))
        tracker.recordAccessed(xqtPost("20"))

        val firstSnapshot = tracker.snapshotForRequest()
        assertEquals(listOf("20", "10"), firstSnapshot)

        // Simulate failed request: without acknowledgeSent, pending IDs stay intact.
        assertEquals(listOf("20", "10"), tracker.snapshotForRequest())

        // Simulate new item accessed while request is in flight, then ack firstSnapshot.
        tracker.recordAccessed(xqtPost("30"))
        now = 2_000L
        tracker.acknowledgeSent(firstSnapshot)

        // Pending "30" comes first, padded with recentlySent "20", "10" (sentAt = 2_000L).
        val secondSnapshot = tracker.snapshotForRequest()
        assertEquals(listOf("30", "20", "10"), secondSnapshot)

        // Ack secondSnapshot at t = 4_000L; "20" and "10" must keep their original sentAt = 2_000L.
        now = 4_000L
        tracker.acknowledgeSent(secondSnapshot)
        assertEquals(listOf("30", "20", "10"), tracker.snapshotForRequest())

        // At t = 7_000L (2_000 + 5_000), "20" and "10" expire while "30" (sentAt = 4_000L) stays active.
        now = 7_000L
        assertEquals(listOf("30"), tracker.snapshotForRequest())

        // Once expired, an item can be re-recorded into pending if encountered again later.
        tracker.recordAccessed(xqtPost("10"))
        assertEquals(listOf("10", "30"), tracker.snapshotForRequest())
    }

    private fun xqtPost(
        id: String,
        accountType: AccountType = AccountType.Specific(accountKey),
        platformId: String = XQT_PLATFORM_ID,
    ): UiTimelineV2.Post =
        UiTimelineV2.Post(
            platformId = platformId,
            images = persistentListOf(),
            sensitive = false,
            contentWarning = null,
            user = null,
            content = UiTranslatableText("Post $id".toUiPlainText()),
            actions = persistentListOf(),
            poll = null,
            statusKey = MicroBlogKey(id, accountKey.host),
            card = null,
            createdAt = Instant.fromEpochMilliseconds(1).toUi(),
            references = persistentListOf(),
            clickEvent = ClickEvent.Noop,
            accountType = accountType,
        )
}

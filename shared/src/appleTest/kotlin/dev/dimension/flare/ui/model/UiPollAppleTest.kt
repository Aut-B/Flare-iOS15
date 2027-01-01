package dev.dimension.flare.ui.model

import dev.dimension.flare.data.datasource.microblog.PostEvent
import dev.dimension.flare.model.MicroBlogKey
import kotlinx.collections.immutable.persistentListOf
import platform.Foundation.NSArray
import platform.Foundation.arrayWithObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class UiPollAppleTest {
    @Test
    @Suppress("UNCHECKED_CAST")
    fun onVoteAcceptsBridgedObjcNsArrayWithoutClassCastException() {
        val accountKey = MicroBlogKey(id = "account", host = "test.social")
        val postKey = MicroBlogKey(id = "post", host = "test.social")
        val poll =
            UiPoll(
                id = "",
                options =
                    persistentListOf(
                        UiPoll.Option(title = "A", votesCount = 0, percentage = 0f),
                        UiPoll.Option(title = "B", votesCount = 0, percentage = 0f),
                    ),
                multiple = false,
                ownVotes = persistentListOf(),
                voteEvent =
                    PostEvent.Misskey.Vote(
                        accountKey = accountKey,
                        postKey = postKey,
                        options = persistentListOf(),
                    ),
                expiresAt = null,
            )

        // Produces kotlin.native.internal.NSArrayAsKList, matching Swift -> ObjC -> Kotlin bridging.
        val bridgedOptions = NSArray.arrayWithObject(1) as List<Int>
        var launchedUrl: String? = null
        poll.onVote.invoke(
            ClickContext(launcher = { launchedUrl = it }),
            bridgedOptions,
        )

        val deeplink = assertNotNull(launchedUrl)
        val event = assertNotNull(DeeplinkEvent.parse(deeplink))
        val voteEvent = assertNotNull(event.postEvent as? PostEvent.Misskey.Vote)
        assertEquals(listOf(1), voteEvent.options)
    }
}

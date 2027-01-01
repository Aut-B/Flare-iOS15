package dev.dimension.flare.data.network.fanbox

import dev.dimension.flare.common.JSON
import kotlinx.serialization.SerializationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class FanboxCreatorPostResponseTest {
    @Test
    fun creatorPostPagesAreDecodedFromPageUrlsAndRejectBareArray() {
        val response =
            JSON.decodeFromString(
                FanboxCreatorPostPagesResponse.serializer(),
                """{"body":{"pageUrls":["https://api.fanbox.cc/post.listCreator?creatorId=sample"]}}""",
            )

        assertEquals(1, response.body.pageUrls.size)
        assertFailsWith<SerializationException> {
            JSON.decodeFromString(FanboxCreatorPostPagesResponse.serializer(), """{"body":[]}""")
        }
    }

    @Test
    fun creatorPostsAreDecodedFromPostsAndRejectBareArray() {
        val response =
            JSON.decodeFromString(
                FanboxCreatorPostListResponse.serializer(),
                """{"body":{"posts":[{"id":"sample-post","title":"Sample post"}]}}""",
            )

        assertEquals(
            "sample-post",
            response.body.posts
                .single()
                .id,
        )
        assertFailsWith<SerializationException> {
            JSON.decodeFromString(FanboxCreatorPostListResponse.serializer(), """{"body":[]}""")
        }
    }

    @Test
    fun creatorPlansAreDecodedFromPlansAndRejectBareArray() {
        val response =
            JSON.decodeFromString(
                FanboxPlanListResponse.serializer(),
                """{"body":{"plans":[{"id":"plan-1","title":"Supporter","fee":500,"creatorId":"sample"}]}}""",
            )

        assertEquals(
            "plan-1",
            response.body.plans
                .single()
                .id,
        )
        assertFailsWith<SerializationException> {
            JSON.decodeFromString(FanboxPlanListResponse.serializer(), """{"body":[]}""")
        }
    }
}

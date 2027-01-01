package dev.dimension.flare.data.datasource.xqt

import dev.dimension.flare.common.encodeJson
import dev.dimension.flare.data.network.xqt.XQTTimelineQueryIds
import dev.dimension.flare.data.network.xqt.XQT_JSON
import dev.dimension.flare.data.network.xqt.model.HOME_TIMELINE_FEATURES
import dev.dimension.flare.data.network.xqt.model.HomeTimelineGraphqlRequest
import dev.dimension.flare.data.network.xqt.model.HomeTimelineRequest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HomeTimelineRequestTest {
    @Test
    fun rankingAndOptionalFieldsOmitDefaultsUnderBothJsonConfigs() {
        val following = HomeTimelineRequest(count = 20, requestContext = "launch")

        assertEquals(
            """{"count":20,"includePromotedContent":true,"latestControlAvailable":true,"requestContext":"launch","withCommunity":true,"seenTweetIds":[]}""",
            following.encodeJson(),
        )
        assertEquals(following.encodeJson(), XQT_JSON.encodeToString(following))

        val popular = following.copy(enableRanking = true, requestContext = "ptr", cursor = "top-cursor", seenTweetIds = listOf("123"))
        assertEquals(
            """{"count":20,"enableRanking":true,"cursor":"top-cursor","includePromotedContent":true,"latestControlAvailable":true,"requestContext":"ptr","withCommunity":true,"seenTweetIds":["123"]}""",
            popular.encodeJson(),
        )
        assertEquals(popular.encodeJson(), XQT_JSON.encodeToString(popular))

        val append = HomeTimelineRequest(count = 20, cursor = "bottom-cursor", seenTweetIds = listOf("123", "456"))
        assertEquals(
            """{"count":20,"cursor":"bottom-cursor","includePromotedContent":true,"latestControlAvailable":true,"withCommunity":true,"seenTweetIds":["123","456"]}""",
            XQT_JSON.encodeToString(append),
        )
    }

    @Test
    fun graphqlRequestIncludesFeaturesQueryIdAndVariables() {
        val request =
            HomeTimelineGraphqlRequest(
                variables =
                    HomeTimelineRequest(
                        count = 20,
                        requestContext = "ptr",
                        cursor = "top-1",
                        seenTweetIds = listOf("11", "22"),
                    ),
                queryId = XQTTimelineQueryIds.HOME_TIMELINE,
            )
        val root = XQT_JSON.parseToJsonElement(XQT_JSON.encodeToString(request)).jsonObject
        val variables = root.getValue("variables").jsonObject
        val features = root.getValue("features").jsonObject

        assertEquals(XQTTimelineQueryIds.HOME_TIMELINE, root.getValue("queryId").jsonPrimitive.content)
        assertEquals("ptr", variables.getValue("requestContext").jsonPrimitive.content)
        assertEquals("top-1", variables.getValue("cursor").jsonPrimitive.content)
        assertEquals(listOf("11", "22"), variables.getValue("seenTweetIds").jsonArray.map { it.jsonPrimitive.content })
        assertFalse(variables.containsKey("enableRanking"))
        assertEquals(39, HOME_TIMELINE_FEATURES.size)
        assertEquals(39, features.size)
        assertTrue(features.getValue("post_ctas_fetch_enabled").jsonPrimitive.boolean)
        assertFalse(features.getValue("responsive_web_profile_redirect_enabled").jsonPrimitive.boolean)
    }
}

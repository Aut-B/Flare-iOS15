package dev.dimension.flare.data.network.xqt.model

import dev.dimension.flare.common.JSON
import dev.dimension.flare.common.encodeJson
import dev.dimension.flare.data.network.xqt.XQTTimelineQueryIds
import dev.dimension.flare.data.network.xqt.XQT_JSON
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TagTimelineRequestTest {
    @Test
    fun requestMatchesCapturedHomeTimelineShape() {
        assertEquals(
            "9GXlcvTyuEyONW2ua63Zfw",
            XQTTimelineQueryIds.PINNED_TIMELINES_MANAGEMENT_SHEET,
        )
        assertEquals("wp06oo3fRGU4P1sK8rECqQ", XQTTimelineQueryIds.TAG_TIMELINE)

        val request =
            TagTimelineRequest(
                variables =
                    TagTimelineVariables(
                        count = 20,
                        requestContext = "launch",
                        tag = "1925949503837798401",
                    ),
            )
        val root = JSON.parseToJsonElement(XQT_JSON.encodeToString(request)).jsonObject
        val variables = root.getValue("variables").jsonObject
        val features = root.getValue("features").jsonObject

        assertEquals(XQTTimelineQueryIds.TAG_TIMELINE, root.getValue("queryId").jsonPrimitive.content)
        assertEquals(
            setOf(
                "count",
                "includePromotedContent",
                "requestContext",
                "tag",
                "withCommunity",
                "seenTweetIds",
            ),
            variables.keys,
        )
        assertEquals("1925949503837798401", variables.getValue("tag").jsonPrimitive.content)
        assertEquals(38, features.size)
        assertTrue(features.getValue("responsive_web_profile_redirect_enabled").jsonPrimitive.boolean)
        assertFalse(features.getValue("post_ctas_fetch_enabled").jsonPrimitive.boolean)
    }

    @Test
    fun cursorAndRequestContextSerializeExplicitlyAndOmitWhenNull() {
        val ptrVariables =
            TagTimelineVariables(
                count = 20,
                cursor = "top-page",
                requestContext = "ptr",
                tag = "tag-id",
                seenTweetIds = listOf("100", "200"),
            )

        assertEquals(
            """{"count":20,"cursor":"top-page","includePromotedContent":true,"requestContext":"ptr","tag":"tag-id","withCommunity":true,"seenTweetIds":["100","200"]}""",
            XQT_JSON.encodeToString(ptrVariables),
        )

        val appendVariables =
            TagTimelineVariables(
                count = 20,
                cursor = "next-page",
                tag = "tag-id",
                seenTweetIds = listOf("100"),
            )

        assertEquals(
            """{"count":20,"cursor":"next-page","includePromotedContent":true,"tag":"tag-id","withCommunity":true,"seenTweetIds":["100"]}""",
            appendVariables.encodeJson(),
        )
        assertEquals(appendVariables.encodeJson(), XQT_JSON.encodeToString(appendVariables))
    }
}

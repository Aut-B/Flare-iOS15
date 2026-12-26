package dev.dimension.flare.data.datasource.bluesky

import app.bsky.actor.GetPreferencesResponse
import app.bsky.actor.PutPreferencesRequest
import app.bsky.actor.SavedFeed
import app.bsky.actor.SavedFeedType
import app.bsky.actor.SavedFeedsPref
import app.bsky.actor.SavedFeedsPrefV2
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import sh.christian.ozone.BlueskyJson
import sh.christian.ozone.api.AtUri
import kotlin.test.Test
import kotlin.test.assertEquals

class BlueskyFeedLoaderPreferencesTest {
    @Test
    fun updatesSavedFeedsPrefsWhilePreservingOtherPreferencesLosslessly() {
        val raw =
            """
            {
              "preferences": [
                {"${'$'}type":"app.bsky.actor.defs#adultContentPref","enabled":true},
                {
                  "${'$'}type":"app.bsky.actor.defs#savedFeedsPref",
                  "pinned":["at://did:plc:alice/app.bsky.feed.generator/old"],
                  "saved":["at://did:plc:alice/app.bsky.feed.generator/old"]
                },
                {
                  "${'$'}type":"app.bsky.actor.defs#savedFeedsPrefV2",
                  "items":[{"id":"1","type":"feed","value":"at://did:plc:alice/app.bsky.feed.generator/old","pinned":true}]
                },
                {"${'$'}type":"app.bsky.actor.defs#mutedWordsPref","items":[{"value":"mute","targets":["content"]}]}
              ]
            }
            """.trimIndent()

        val decoded = BlueskyJson.decodeFromString<GetPreferencesResponse>(raw)
        val updated = decoded.preferences.toMutableList()

        val v1Index = updated.indexOfFirst { it.preferenceType() == "app.bsky.actor.defs#savedFeedsPref" }
        assertEquals(1, v1Index)
        val v1 = updated[v1Index].decodeSavedFeedsPref()
        val newFeedUri = AtUri("at://did:plc:alice/app.bsky.feed.generator/new")
        updated[v1Index] =
            v1
                .copy(saved = v1.saved + newFeedUri, pinned = v1.pinned + newFeedUri)
                .toPreferenceJsonContent("app.bsky.actor.defs#savedFeedsPref", SavedFeedsPref.serializer())

        val v2Index = updated.indexOfFirst { it.preferenceType() == "app.bsky.actor.defs#savedFeedsPrefV2" }
        assertEquals(2, v2Index)
        val v2 = updated[v2Index].decodeSavedFeedsPrefV2()
        updated[v2Index] =
            v2
                .copy(
                    items =
                        v2.items +
                            SavedFeed(
                                id = "2",
                                type = SavedFeedType.Feed,
                                value = newFeedUri.atUri,
                                pinned = true,
                            ),
                ).toPreferenceJsonContent("app.bsky.actor.defs#savedFeedsPrefV2", SavedFeedsPrefV2.serializer())

        val wireJson =
            BlueskyJson.encodeToString(
                PutPreferencesRequest.serializer(),
                PutPreferencesRequest(updated),
            )
        val encoded =
            BlueskyJson
                .parseToJsonElement(wireJson)
                .jsonObject
                .getValue("preferences")
                .jsonArray

        assertEquals(4, encoded.size)
        assertEquals("app.bsky.actor.defs#adultContentPref", encoded[0].jsonObject.getValue("${'$'}type").jsonPrimitive.content)
        assertEquals("true", encoded[0].jsonObject.getValue("enabled").jsonPrimitive.content)
        assertEquals("app.bsky.actor.defs#savedFeedsPref", encoded[1].jsonObject.getValue("${'$'}type").jsonPrimitive.content)
        assertEquals(2, encoded[1].jsonObject.getValue("saved").jsonArray.size)
        assertEquals("app.bsky.actor.defs#savedFeedsPrefV2", encoded[2].jsonObject.getValue("${'$'}type").jsonPrimitive.content)
        assertEquals(2, encoded[2].jsonObject.getValue("items").jsonArray.size)
        assertEquals("app.bsky.actor.defs#mutedWordsPref", encoded[3].jsonObject.getValue("${'$'}type").jsonPrimitive.content)
    }
}

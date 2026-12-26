package dev.dimension.flare.social.bluesky.api

import app.bsky.actor.GetPreferencesResponse
import app.bsky.actor.PutPreferencesRequest
import app.bsky.embed.RecordView
import app.bsky.embed.RecordViewRecordUnion
import app.bsky.feed.PostEmbedUnion
import app.bsky.notification.ListNotificationsNotificationReason
import app.bsky.notification.ListNotificationsResponse
import app.bsky.unspecced.GetPostThreadV2Response
import app.bsky.unspecced.GetPostThreadV2ThreadItemValueUnion
import chat.bsky.convo.GetLogResponse
import chat.bsky.convo.GetLogResponseLogUnion
import chat.bsky.convo.GetMessagesResponse
import chat.bsky.convo.GetMessagesResponseMessageUnion
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import sh.christian.ozone.BlueskyJson
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class BlueskyJsonTest {
    @Test
    fun preservesUnknownEmbedContent() {
        val embed =
            BlueskyJson.decodeFromString<PostEmbedUnion>(
                """{"${'$'}type":"app.test.futureEmbed","text":"future content"}""",
            )

        val unknown = assertIs<PostEmbedUnion.Unknown>(embed)
        val content = unknown.value.decodeAs<JsonObject>()
        assertEquals("future content", content.getValue("text").jsonPrimitive.content)
        assertEquals("app.test.futureEmbed", content.getValue("${'$'}type").jsonPrimitive.content)
    }

    @Test
    fun preservesUnknownNotificationReasons() {
        // Native cannot discover this generated open enum's serializer through a reified lookup.
        val serializer = ListNotificationsNotificationReason.serializer()
        val reason = BlueskyJson.decodeFromString(serializer, "\"future-reason\"")

        assertEquals(ListNotificationsNotificationReason.Unknown("future-reason"), reason)
        assertEquals("\"future-reason\"", BlueskyJson.encodeToString(serializer, reason))
    }

    @Test
    fun preservesUnknownReasonsInNotificationResponses() {
        val response =
            BlueskyJson.decodeFromString<ListNotificationsResponse>(
                """
                {
                  "notifications": [{
                    "uri": "at://did:plc:test/app.bsky.feed.like/test",
                    "cid": "bafyreihdwdcefgh4dqkjv67uzcmw7ojee6xedzdetojuzjevtenxquvyku",
                    "author": {"did": "did:plc:test", "handle": "test.example.com"},
                    "reason": "future-reason",
                    "record": {},
                    "isRead": false,
                    "indexedAt": "2026-09-17T00:00:00Z"
                  }]
                }
                """.trimIndent(),
            )

        assertEquals(ListNotificationsNotificationReason.Unknown("future-reason"), response.notifications.single().reason)
        val encoded = BlueskyJson.encodeToJsonElement(ListNotificationsResponse.serializer(), response).jsonObject
        val notification =
            encoded
                .getValue("notifications")
                .jsonArray
                .single()
                .jsonObject
        assertEquals("future-reason", notification.getValue("reason").jsonPrimitive.content)
    }

    @Test
    fun decodesPrunedUnionVariantsAsUnknownWithoutFailing() {
        val logResponse =
            BlueskyJson.decodeFromString<GetLogResponse>(
                """
                {
                  "logs": [{
                    "${'$'}type": "chat.bsky.convo.defs#logAddMember",
                    "rev": "rev-1",
                    "convoId": "convo-1",
                    "member": {"did": "did:plc:alice", "handle": "alice.bsky.social"}
                  }]
                }
                """.trimIndent(),
            )
        assertIs<GetLogResponseLogUnion.Unknown>(logResponse.logs.single())

        val messagesResponse =
            BlueskyJson.decodeFromString<GetMessagesResponse>(
                """
                {
                  "messages": [{
                    "${'$'}type": "chat.bsky.convo.defs#systemMessageView",
                    "id": "sys-1",
                    "rev": "rev-1",
                    "sentAt": "2026-09-17T00:00:00Z",
                    "data": {"${'$'}type": "chat.bsky.convo.defs#systemMessageDataAddMember"}
                  }]
                }
                """.trimIndent(),
            )
        assertIs<GetMessagesResponseMessageUnion.Unknown>(messagesResponse.messages.single())

        val recordView =
            BlueskyJson.decodeFromString<RecordView>(
                """
                {
                  "record": {
                    "${'$'}type": "app.bsky.embed.record#viewBlocked",
                    "uri": "at://did:plc:alice/app.bsky.feed.post/1",
                    "blocked": true
                  }
                }
                """.trimIndent(),
            )
        assertIs<RecordViewRecordUnion.Unknown>(recordView.record)

        val threadResponse =
            BlueskyJson.decodeFromString<GetPostThreadV2Response>(
                """
                {
                  "thread": [{
                    "uri": "at://did:plc:alice/app.bsky.feed.post/1",
                    "depth": 0,
                    "value": {
                      "${'$'}type": "app.bsky.unspecced.defs#threadItemNotFound"
                    }
                  }],
                  "hasOtherReplies": false
                }
                """.trimIndent(),
            )
        assertIs<GetPostThreadV2ThreadItemValueUnion.Unknown>(threadResponse.thread.single().value)
    }

    @Test
    fun roundTripsUnknownPreferencesLosslesslyInPutPreferences() {
        val raw =
            """
            {
              "preferences": [
                {"${'$'}type":"app.bsky.actor.defs#adultContentPref","enabled":true},
                {"${'$'}type":"app.bsky.actor.defs#mutedWordsPref","items":[{"value":"spoiler","targets":["content"]}]},
                {"${'$'}type":"app.bsky.actor.defs#futureUnknownPref","flag":42}
              ]
            }
            """.trimIndent()
        val decoded = BlueskyJson.decodeFromString<GetPreferencesResponse>(raw)
        val wireJson =
            BlueskyJson.encodeToString(
                PutPreferencesRequest.serializer(),
                PutPreferencesRequest(preferences = decoded.preferences),
            )
        val reencoded = BlueskyJson.parseToJsonElement(wireJson).jsonObject
        val prefs = reencoded.getValue("preferences").jsonArray
        assertEquals(3, prefs.size)
        assertEquals("app.bsky.actor.defs#adultContentPref", prefs[0].jsonObject.getValue("${'$'}type").jsonPrimitive.content)
        assertEquals("true", prefs[0].jsonObject.getValue("enabled").jsonPrimitive.content)
        assertEquals("app.bsky.actor.defs#mutedWordsPref", prefs[1].jsonObject.getValue("${'$'}type").jsonPrimitive.content)
        assertEquals("app.bsky.actor.defs#futureUnknownPref", prefs[2].jsonObject.getValue("${'$'}type").jsonPrimitive.content)
        assertEquals("42", prefs[2].jsonObject.getValue("flag").jsonPrimitive.content)
    }
}

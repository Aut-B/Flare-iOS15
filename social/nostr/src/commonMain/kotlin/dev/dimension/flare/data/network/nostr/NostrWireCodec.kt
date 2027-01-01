package dev.dimension.flare.data.network.nostr

import com.vitorpamplona.quartz.nip01Core.core.hexToByteArray
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.EventHasher
import com.vitorpamplona.quartz.nip01Core.crypto.Nip01Crypto
import dev.dimension.flare.common.JSON
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

internal class SignedNostrEvent(
    val id: String,
    val pubKey: String,
    val createdAt: Long,
    val kind: Int,
    val tags: Array<Array<String>>,
    val content: String,
    val sig: String,
) {
    fun verify(): Boolean {
        if (!isLowerHex(id, 64) || !isLowerHex(pubKey, 64) || !isLowerHex(sig, 128)) return false
        val idBytes = runCatching { EventHasher.hashIdBytes(pubKey, createdAt, kind, tags, content) }.getOrNull() ?: return false
        if (idBytes.toHexKey() != id) return false
        val pubKeyBytes = runCatching { pubKey.hexToByteArray() }.getOrNull() ?: return false
        val sigBytes = runCatching { sig.hexToByteArray() }.getOrNull() ?: return false
        return runCatching { Nip01Crypto.verify(sigBytes, idBytes, pubKeyBytes) }.getOrDefault(false)
    }
}

private fun isLowerHex(
    value: String,
    length: Int,
): Boolean = value.length == length && value.all { it in '0'..'9' || it in 'a'..'f' }

internal class NostrEventTemplate(
    val createdAt: Long,
    val kind: Int,
    val tags: Array<Array<String>>,
    val content: String,
)

internal fun parseNostrEventJson(raw: String): SignedNostrEvent = parseNostrEventElement(JSON.parseToJsonElement(raw).jsonObject)

internal fun parseNostrEventElement(obj: JsonObject): SignedNostrEvent {
    val id = obj.requireStringField("id")
    val pubKey = obj.requireStringField("pubkey")
    val createdAt = obj.requireLongField("created_at")
    val kind = obj.requireIntField("kind")
    val tagsElement = obj["tags"] as? JsonArray ?: throw IllegalArgumentException("Missing or invalid Nostr event field: tags")
    val tags =
        Array(tagsElement.size) { rowIndex ->
            val row =
                tagsElement[rowIndex] as? JsonArray
                    ?: throw IllegalArgumentException("Invalid Nostr event tag entry at index $rowIndex")
            Array(row.size) { colIndex ->
                val item =
                    row[colIndex] as? JsonPrimitive
                        ?: throw IllegalArgumentException("Invalid Nostr event tag value at [$rowIndex][$colIndex]")
                require(item.isString) { "Invalid Nostr event tag value at [$rowIndex][$colIndex]" }
                item.content
            }
        }
    val content = obj.requireStringField("content")
    val sig = obj.requireStringField("sig")
    return SignedNostrEvent(id, pubKey, createdAt, kind, tags, content, sig)
}

internal fun SignedNostrEvent.toWireJsonObject(): JsonObject =
    buildJsonObject {
        put("id", id)
        put("pubkey", pubKey)
        put("created_at", createdAt)
        put("kind", kind)
        put("tags", tags.toJsonArray())
        put("content", content)
        put("sig", sig)
    }

internal fun SignedNostrEvent.toWireJson(): String = toWireJsonObject().toString()

internal fun NostrEventTemplate.toUnsignedWireJson(pubkeyHex: String): String {
    val id = EventHasher.hashId(pubkeyHex, createdAt, kind, tags, content)
    return buildJsonObject {
        put("id", id)
        put("pubkey", pubkeyHex)
        put("created_at", createdAt)
        put("kind", kind)
        put("tags", tags.toJsonArray())
        put("content", content)
    }.toString()
}

internal fun Filter.toWireJsonObject(): JsonObject =
    buildJsonObject {
        if (ids.isNotEmpty()) put("ids", ids.toJsonStringArray())
        if (authors.isNotEmpty()) put("authors", authors.toJsonStringArray())
        if (kinds.isNotEmpty()) {
            put(
                "kinds",
                buildJsonArray {
                    kinds.forEach { add(JsonPrimitive(it)) }
                },
            )
        }
        tags.forEach { (name, values) ->
            if (values.isNotEmpty()) {
                put("#$name", values.toJsonStringArray())
            }
        }
        since?.let { put("since", it) }
        until?.let { put("until", it) }
        limit?.let { put("limit", it) }
        search?.takeIf { it.isNotBlank() }?.let { put("search", it) }
    }

internal fun Filter.matches(event: SignedNostrEvent): Boolean {
    if (ids.isNotEmpty() && event.id !in ids) return false
    if (authors.isNotEmpty() && event.pubKey !in authors) return false
    if (kinds.isNotEmpty() && event.kind !in kinds) return false
    if (since != null && event.createdAt < since) return false
    if (until != null && event.createdAt > until) return false
    if (tags.isNotEmpty()) {
        for ((name, expectedValues) in tags) {
            if (expectedValues.isEmpty()) continue
            val matched = event.tags.any { tag -> tag.size >= 2 && tag[0] == name && tag[1] in expectedValues }
            if (!matched) return false
        }
    }
    return true
}

internal fun encodeReqMessage(
    subId: String,
    filters: List<Filter>,
): String =
    buildJsonArray {
        add(JsonPrimitive("REQ"))
        add(JsonPrimitive(subId))
        filters.forEach { add(it.toWireJsonObject()) }
    }.toString()

internal fun encodeCloseMessage(subId: String): String =
    buildJsonArray {
        add(JsonPrimitive("CLOSE"))
        add(JsonPrimitive(subId))
    }.toString()

internal fun encodeEventMessage(event: SignedNostrEvent): String =
    buildJsonArray {
        add(JsonPrimitive("EVENT"))
        add(event.toWireJsonObject())
    }.toString()

internal fun encodeAuthMessage(event: SignedNostrEvent): String =
    buildJsonArray {
        add(JsonPrimitive("AUTH"))
        add(event.toWireJsonObject())
    }.toString()

internal sealed interface RelayMessage {
    data class EventMessage(
        val subId: String,
        val event: SignedNostrEvent,
    ) : RelayMessage

    data class EoseMessage(
        val subId: String,
    ) : RelayMessage

    data class ClosedMessage(
        val subId: String,
        val message: String,
    ) : RelayMessage

    data class OkMessage(
        val eventId: String,
        val accepted: Boolean,
        val message: String,
    ) : RelayMessage

    data class AuthMessage(
        val challenge: String,
    ) : RelayMessage

    data class NoticeMessage(
        val message: String,
    ) : RelayMessage
}

internal fun parseRelayMessage(raw: String): RelayMessage? {
    val array =
        runCatching { JSON.parseToJsonElement(raw).jsonArray }.getOrNull()
            ?: return null
    val type = array.stringAtOrNull(0) ?: return null
    return when (type) {
        "EVENT" -> {
            val subId = array.stringAtOrNull(1) ?: return null
            val eventObj = array.getOrNull(2) as? JsonObject ?: return null
            val event = runCatching { parseNostrEventElement(eventObj) }.getOrNull() ?: return null
            RelayMessage.EventMessage(subId = subId, event = event)
        }

        "EOSE" -> {
            val subId = array.stringAtOrNull(1) ?: return null
            RelayMessage.EoseMessage(subId = subId)
        }

        "CLOSED" -> {
            val subId = array.stringAtOrNull(1) ?: return null
            val message = array.stringAtOrNull(2).orEmpty()
            RelayMessage.ClosedMessage(subId = subId, message = message)
        }

        "OK" -> {
            val eventId = array.stringAtOrNull(1) ?: return null
            val acceptedPrimitive = array.getOrNull(2) as? JsonPrimitive ?: return null
            if (acceptedPrimitive.isString) return null
            val accepted = acceptedPrimitive.booleanOrNull ?: return null
            val message = array.stringAtOrNull(3).orEmpty()
            RelayMessage.OkMessage(eventId = eventId, accepted = accepted, message = message)
        }

        "AUTH" -> {
            val challenge = array.stringAtOrNull(1) ?: return null
            RelayMessage.AuthMessage(challenge = challenge)
        }

        "NOTICE" -> {
            val message = array.stringAtOrNull(1).orEmpty()
            RelayMessage.NoticeMessage(message = message)
        }

        else -> {
            null
        }
    }
}

internal enum class NostrMessagePrefix(
    val prefix: String,
) {
    AUTH_REQUIRED("auth-required:"),
    RESTRICTED("restricted:"),
    DUPLICATE("duplicate:"),
    POW("pow:"),
    BLOCKED("blocked:"),
    RATE_LIMITED("rate-limited:"),
    INVALID("invalid:"),
    ERROR("error:"),
    ;

    companion object {
        fun parse(message: String): NostrMessagePrefix? {
            val trimmed = message.trimStart()
            return entries.firstOrNull { trimmed.startsWith(it.prefix, ignoreCase = true) }
        }
    }
}

private fun JsonObject.requireStringField(name: String): String {
    val primitive = this[name] as? JsonPrimitive ?: throw IllegalArgumentException("Missing or invalid Nostr event field: $name")
    require(primitive.isString) { "Invalid Nostr event field: $name" }
    return primitive.content
}

private fun JsonObject.requireLongField(name: String): Long {
    val primitive = this[name] as? JsonPrimitive ?: throw IllegalArgumentException("Missing or invalid Nostr event field: $name")
    require(!primitive.isString) { "Invalid Nostr event field: $name" }
    return primitive.longOrNull ?: throw IllegalArgumentException("Invalid Nostr event field: $name")
}

private fun JsonObject.requireIntField(name: String): Int {
    val primitive = this[name] as? JsonPrimitive ?: throw IllegalArgumentException("Missing or invalid Nostr event field: $name")
    require(!primitive.isString) { "Invalid Nostr event field: $name" }
    return primitive.intOrNull ?: throw IllegalArgumentException("Invalid Nostr event field: $name")
}

private fun JsonArray.stringAtOrNull(index: Int): String? {
    val primitive = getOrNull(index) as? JsonPrimitive ?: return null
    return primitive.content.takeIf { primitive.isString }
}

private fun List<String>.toJsonStringArray(): JsonArray =
    buildJsonArray {
        forEach { add(JsonPrimitive(it)) }
    }

private fun Array<Array<String>>.toJsonArray(): JsonArray =
    buildJsonArray {
        forEach { row ->
            add(
                buildJsonArray {
                    row.forEach { add(JsonPrimitive(it)) }
                },
            )
        }
    }

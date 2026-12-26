package dev.dimension.flare.data.network.nostr

import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import dev.dimension.flare.common.JSON
import dev.dimension.flare.data.datasource.nostr.NostrCache
import dev.dimension.flare.data.platform.NostrCredential
import dev.dimension.flare.data.platform.NostrSignerCredential
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiTimelineV2
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respondOk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.time.Clock
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl as QuartzNormalizedRelayUrl

// Exercises Flare's real relay pool without opening sockets or publishing to public relays.
internal class QuartzTestRelays(
    private val scope: CoroutineScope,
) : AutoCloseable {
    val relays = normalizedNostrRelays((1..4).map { "wss://relay$it.example" })
    val requests = Channel<Unit>(Channel.UNLIMITED)
    val storedEvents = mutableListOf<SignedNostrEvent>()
    val queries = mutableListOf<Pair<QuartzNormalizedRelayUrl, List<JsonObject>>>()
    val published = mutableListOf<SignedNostrEvent>()
    val acceptedPublications = mutableListOf<Pair<QuartzNormalizedRelayUrl, SignedNostrEvent>>()
    var endStoredEvents = true
    var silentRelays = emptySet<QuartzNormalizedRelayUrl>()
    var silentOkRelays = emptySet<QuartzNormalizedRelayUrl>()
    var acceptedRelays = relays
    var requireAuthentication = false
    var acceptAuthentication = true
    val authenticatedRelays = mutableSetOf<QuartzNormalizedRelayUrl>()
    var onPublished: suspend (SignedNostrEvent) -> Unit = {}
    private val sockets = mutableListOf<Socket>()
    val client: FlareNostrClient =
        DefaultFlareNostrClient(
            websocketFactory =
                RelayWebSocketFactory { url, out ->
                    Socket(url, out).also { sockets += it }
                },
            parentScope = scope,
        )

    suspend fun deliver(event: SignedNostrEvent) {
        for (socket in sockets.toList()) {
            for ((id, filters) in socket.subscriptions.toMap()) {
                if (filters.any { filter ->
                        filter["#p"]?.jsonArray?.any { pubkey ->
                            event.tags.any { it.firstOrNull() == "p" && it.getOrNull(1) == pubkey.jsonPrimitive.content }
                        } != false
                    }
                ) {
                    socket.event(id, event)
                }
            }
        }
    }

    override fun close() = client.close()

    private inner class Socket(
        val url: QuartzNormalizedRelayUrl,
        val out: RelayWebSocketListener,
    ) : RelayWebSocket {
        var connected = false
        val subscriptions = mutableMapOf<String, List<JsonObject>>()

        override fun needsReconnect(): Boolean = !connected

        override fun connect() {
            connected = true
            out.onOpen()
            if (requireAuthentication) scope.launch { out.onMessage("[\"AUTH\",\"test-challenge\"]") }
        }

        override fun disconnect() {
            if (!connected) return
            connected = false
            subscriptions.clear()
            authenticatedRelays -= url
            out.onClosed(1000, "client disconnect")
        }

        suspend fun event(
            id: String,
            event: SignedNostrEvent,
        ) {
            out.onMessage(JsonArray(listOf(JsonPrimitive("EVENT"), JsonPrimitive(id), event.toWireJsonObject())).toString())
        }

        override fun send(msg: String): Boolean {
            if (!connected) return false
            scope.launch {
                val frame = JSON.parseToJsonElement(msg).jsonArray
                when (frame[0].jsonPrimitive.content) {
                    "REQ" -> {
                        val id = frame[1].jsonPrimitive.content
                        subscriptions[id] = frame.drop(2).map { it.jsonObject }
                        queries += url to subscriptions.getValue(id)
                        if (url in silentRelays) return@launch
                        if (requireAuthentication && url !in authenticatedRelays) {
                            out.onMessage("[\"CLOSED\",\"$id\",\"auth-required: authenticate first\"]")
                        } else {
                            storedEvents.toList().forEach { event(id, it) }
                            if (endStoredEvents) out.onMessage("[\"EOSE\",\"$id\"]")
                        }
                        requests.trySend(Unit)
                    }

                    "CLOSE" -> {
                        subscriptions.remove(frame[1].jsonPrimitive.content)
                    }

                    "EVENT" -> {
                        val event = parseNostrEventJson(frame[1].toString())
                        published += event
                        val needsAuth = requireAuthentication && url !in authenticatedRelays
                        val accepted = !needsAuth && url in acceptedRelays
                        val message = if (needsAuth) "auth-required: authenticate first" else "test relay"
                        if (accepted) acceptedPublications += url to event
                        if (url !in silentOkRelays) {
                            out.onMessage("[\"OK\",\"${event.id}\",$accepted,\"$message\"]")
                        }
                        if (accepted) onPublished(event)
                    }

                    "AUTH" -> {
                        val auth = parseNostrEventJson(frame[1].toString())
                        check(auth.kind == 22242 && auth.verify())
                        check(auth.tags.any { it.contentEquals(arrayOf("challenge", "test-challenge")) })
                        check(auth.tags.any { it.contentEquals(arrayOf("relay", url.url)) })
                        if (acceptAuthentication) authenticatedRelays += url
                        out.onMessage("[\"OK\",\"${auth.id}\",$acceptAuthentication,\"\"]")
                    }
                }
            }
            return true
        }
    }
}

internal fun nostrTestKeyPair(index: Int = 0): KeyPair =
    KeyPair(
        // The legacy n - 1 vector has the same x-only pubkey as scalar 1; actors must be distinct.
        requireNotNull(
            parseNostrSecret(
                if (index == 2) {
                    "2".repeat(64)
                } else {
                    rustNostrKeyFixtures[index].getValue("nsec").jsonPrimitive.content
                },
            ),
        ),
    )

internal fun nostrTestSigner(index: Int = 0): TestNostrSigner = TestNostrSigner(nostrTestKeyPair(index))

internal class TestNostrSigner(
    val keyPair: KeyPair,
) {
    val pubKey: String =
        keyPair.pubKey.joinToString("") { byte ->
            val v = byte.toInt() and 0xff
            "${HEX_CHARS[v ushr 4]}${HEX_CHARS[v and 0x0f]}"
        }

    fun sign(template: NostrEventTemplate): SignedNostrEvent = signEventWithKeyPair(keyPair, template)

    fun decrypt(
        payload: String,
        senderPubKeyHex: String,
    ): String = decryptNostrPayload(keyPair, senderPubKeyHex, payload)

    fun nip44Encrypt(
        plaintext: String,
        recipientPubKeyHex: String,
    ): String = nip44EncryptFor(keyPair, recipientPubKeyHex, plaintext)

    private companion object {
        const val HEX_CHARS = "0123456789abcdef"
    }
}

internal fun parseUnsignedTemplateJson(raw: String): NostrEventTemplate {
    val obj = JSON.parseToJsonElement(raw).jsonObject
    val tags =
        obj
            .getValue("tags")
            .jsonArray
            .map { row -> row.jsonArray.map { it.jsonPrimitive.content }.toTypedArray() }
            .toTypedArray()
    return NostrEventTemplate(
        createdAt =
            obj
                .getValue("created_at")
                .jsonPrimitive
                .content
                .toLong(),
        kind =
            obj
                .getValue("kind")
                .jsonPrimitive
                .content
                .toInt(),
        tags = tags,
        content = obj.getValue("content").jsonPrimitive.content,
    )
}

internal fun nostrTestEvent(
    content: String = "test note",
    kind: Int = 1,
    time: Long = 1700000000,
    tags: List<List<String>> = emptyList(),
    author: Int = 0,
): SignedNostrEvent =
    nostrTestSigner(author).sign(
        NostrEventTemplate(
            time,
            kind,
            tags.map { it.toTypedArray() }.toTypedArray(),
            content,
        ),
    )

internal fun QuartzTestRelays.service(
    credential: NostrCredential =
        NostrCredential(
            pubkeyHex = nostrTestSigner().pubKey,
            signer =
                NostrSignerCredential.LocalKey(
                    rustNostrKeyFixtures
                        .first()
                        .getValue("nsec")
                        .jsonPrimitive.content,
                ),
        ),
    relayInfoClient: HttpClient = nostrTestRelayInfoClient(),
    publicEventCache: NostrPublicEventCache = NostrPublicEventCache { _, _ -> emptyList() },
    cache: NostrCache =
        object : NostrCache {
            override suspend fun getProfiles(pubKeys: List<String>): Map<String, UiProfile> = emptyMap()

            override suspend fun getPost(
                accountKey: MicroBlogKey,
                statusKey: MicroBlogKey,
            ): UiTimelineV2.Post? = null
        },
): NostrService =
    NostrService(
        cache,
        MicroBlogKey(credential.pubkeyHex, "nostr"),
        credential,
        UnsupportedAmberSignerBridge("Unavailable"),
        relays.map { it.url },
        client,
        relayInfoClient,
        publicEventCache,
    )

internal fun nostrTestRelayInfoClient(): HttpClient =
    HttpClient(MockEngine) {
        engine { addHandler { respondOk("{}") } }
    }

// Rust NIP-46 responses include explicit null fields.
internal fun rustBunkerResponse(
    id: String,
    result: String?,
    recipient: String,
    bunker: TestNostrSigner,
    error: String? = null,
): SignedNostrEvent =
    signEventWithKeyPair(
        keyPair = bunker.keyPair,
        createdAt = Clock.System.now().epochSeconds,
        kind = NOSTR_CONNECT_EVENT_KIND,
        tags = arrayOf(arrayOf("p", recipient)),
        content =
            bunker.nip44Encrypt(
                buildJsonObject {
                    put("id", id)
                    put("result", result?.let(::JsonPrimitive) ?: JsonNull)
                    put("error", error?.let(::JsonPrimitive) ?: JsonNull)
                }.toString(),
                recipient,
            ),
    )

internal fun bunkerResponseEvent(
    id: String,
    result: String?,
    recipient: String,
    bunker: TestNostrSigner,
    error: String? = null,
): SignedNostrEvent =
    signEventWithKeyPair(
        keyPair = bunker.keyPair,
        createdAt = Clock.System.now().epochSeconds,
        kind = NOSTR_CONNECT_EVENT_KIND,
        tags = arrayOf(arrayOf("p", recipient)),
        content =
            bunker.nip44Encrypt(
                buildJsonObject {
                    put("id", id)
                    if (result != null) put("result", result)
                    if (error != null) put("error", error)
                }.toString(),
                recipient,
            ),
    )

package dev.dimension.flare.data.network.nostr

import com.vitorpamplona.quartz.nip01Core.core.hexToByteArray
import com.vitorpamplona.quartz.nip01Core.core.toHexKey
import com.vitorpamplona.quartz.nip01Core.crypto.EventHasher
import com.vitorpamplona.quartz.nip01Core.crypto.KeyPair
import com.vitorpamplona.quartz.nip01Core.crypto.Nip01Crypto
import com.vitorpamplona.quartz.nip01Core.signers.SignerExceptions
import com.vitorpamplona.quartz.nip04Dm.crypto.Nip04
import com.vitorpamplona.quartz.nip19Bech32.bech32.bechToBytes
import com.vitorpamplona.quartz.nip19Bech32.toNsec
import com.vitorpamplona.quartz.nip44Encryption.Nip44
import dev.dimension.flare.common.JSON
import dev.dimension.flare.data.platform.NostrSignerCredential
import io.ktor.http.Url
import io.ktor.http.encodeURLParameter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl as QuartzNormalizedRelayUrl

internal const val NOSTR_CONNECT_EVENT_KIND: Int = 24133

internal fun parseNostrSecret(raw: String): ByteArray? {
    val value = raw.removePrefix("nostr:").trim()
    return when {
        value.startsWith("nsec1", ignoreCase = true) -> {
            value.bechToBytes().also { require(it.size == 32) { "Invalid Nostr private key" } }
        }

        value.length == 64 && value.all { it in '0'..'9' || it.lowercaseChar() in 'a'..'f' } -> {
            value.hexToByteArray()
        }

        else -> {
            null
        }
    }?.also { KeyPair(it) }
}

internal fun signEventWithKeyPair(
    keyPair: KeyPair,
    template: NostrEventTemplate,
): SignedNostrEvent =
    signEventWithKeyPair(
        keyPair = keyPair,
        createdAt = template.createdAt,
        kind = template.kind,
        tags = template.tags,
        content = template.content,
    )

internal fun signEventWithKeyPair(
    keyPair: KeyPair,
    createdAt: Long,
    kind: Int,
    tags: Array<Array<String>>,
    content: String,
): SignedNostrEvent {
    val privKey = requireNotNull(keyPair.privKey) { "Private key is required to sign Nostr events" }
    val pubKeyHex = keyPair.pubKey.toHexKey()
    val idBytes = EventHasher.hashIdBytes(pubKeyHex, createdAt, kind, tags, content)
    val idHex = idBytes.toHexKey()
    val sigHex = Nip01Crypto.sign(idBytes, privKey).toHexKey()
    return SignedNostrEvent(idHex, pubKeyHex, createdAt, kind, tags, content, sigHex)
}

internal fun nip44EncryptFor(
    keyPair: KeyPair,
    recipientPubKeyHex: String,
    plaintext: String,
): String =
    Nip44
        .encrypt(
            plaintext,
            requireNotNull(keyPair.privKey) { "Private key is required to encrypt Nostr payloads" },
            recipientPubKeyHex.hexToByteArray(),
        ).encodePayload()

internal fun decryptNostrPayload(
    keyPair: KeyPair,
    senderPubKeyHex: String,
    payload: String,
): String {
    val privKey = requireNotNull(keyPair.privKey) { "Private key is required to decrypt Nostr payloads" }
    val senderPubKey = senderPubKeyHex.hexToByteArray()
    return if (payload.contains("?iv=")) {
        Nip04.decrypt(payload, privKey, senderPubKey)
    } else {
        Nip44.decrypt(payload, privKey, senderPubKey)
    }
}

internal data class BunkerUri(
    val remoteSignerPubKey: String,
    val relays: Set<QuartzNormalizedRelayUrl>,
    val secret: String?,
)

internal data class NostrConnectOffer(
    val clientPubKey: String,
    val relays: Set<QuartzNormalizedRelayUrl>,
    val secret: String?,
    val name: String?,
)

internal fun parseBunkerUri(raw: String): BunkerUri? {
    val normalized = canonicalScheme(raw)
    if (!normalized.startsWith("bunker://")) return null
    val parsed = runCatching { Url(normalized) }.getOrNull() ?: return null
    val remotePubkey = parsed.host.lowercase().takeIf(::isHexPubKey) ?: return null
    val relays = runCatching { normalizedNostrRelays(parsed.parameters.getAll("relay").orEmpty()) }.getOrNull() ?: return null
    if (relays.isEmpty()) return null
    return BunkerUri(
        remoteSignerPubKey = remotePubkey,
        relays = relays,
        secret = parsed.parameters["secret"]?.takeIf { it.isNotEmpty() },
    )
}

internal fun buildBunkerUri(
    remotePubKey: String,
    relays: Collection<QuartzNormalizedRelayUrl>,
    secret: String?,
): String {
    val params =
        buildList {
            relays.forEach { add("relay=${it.url.encodeURLParameter()}") }
            secret?.takeIf { it.isNotEmpty() }?.let { add("secret=${it.encodeURLParameter()}") }
        }
    return buildString {
        append("bunker://")
        append(remotePubKey.lowercase())
        if (params.isNotEmpty()) {
            append('?')
            append(params.joinToString("&"))
        }
    }
}

internal fun parseNostrConnectUri(raw: String): NostrConnectOffer? {
    val normalized = canonicalScheme(raw)
    if (!normalized.startsWith("nostrconnect://")) return null
    val parsed = runCatching { Url(normalized) }.getOrNull() ?: return null
    val clientPubkey = parsed.host.lowercase().takeIf(::isHexPubKey) ?: return null
    val relays = runCatching { normalizedNostrRelays(parsed.parameters.getAll("relay").orEmpty()) }.getOrNull() ?: return null
    return NostrConnectOffer(
        clientPubKey = clientPubkey,
        relays = relays,
        secret = parsed.parameters["secret"]?.takeIf { it.isNotEmpty() },
        name = parsed.parameters["name"]?.takeIf { it.isNotEmpty() },
    )
}

internal fun buildNostrConnectUri(
    clientPubKey: String,
    relays: Collection<QuartzNormalizedRelayUrl>,
    secret: String?,
    name: String?,
): String {
    val params =
        buildList {
            relays.forEach { add("relay=${it.url.encodeURLParameter()}") }
            secret?.takeIf { it.isNotEmpty() }?.let { add("secret=${it.encodeURLParameter()}") }
            name?.takeIf { it.isNotEmpty() }?.let { add("name=${it.encodeURLParameter()}") }
        }
    return buildString {
        append("nostrconnect://")
        append(clientPubKey.lowercase())
        if (params.isNotEmpty()) {
            append('?')
            append(params.joinToString("&"))
        }
    }
}

private fun canonicalScheme(raw: String): String {
    val trimmed = raw.trim()
    val schemeEnd = trimmed.indexOf("://")
    return if (schemeEnd >= 0) trimmed.take(schemeEnd).lowercase() + trimmed.substring(schemeEnd) else trimmed
}

private fun isHexPubKey(value: String): Boolean = value.length == 64 && value.all { it in '0'..'9' || it.lowercaseChar() in 'a'..'f' }

internal interface NostrEventSigner : AutoCloseable {
    val canSign: Boolean
    val canSignWithoutInteraction: Boolean

    suspend fun sign(template: NostrEventTemplate): SignedNostrEvent

    override fun close() = Unit
}

internal fun nostrEventSigner(
    credential: NostrSignerCredential?,
    pubkeyHex: String,
    amber: AmberSignerBridge,
): NostrEventSigner {
    val localKeys =
        (credential as? NostrSignerCredential.LocalKey)?.let {
            KeyPair(requireNotNull(parseNostrSecret(it.nsec)))
        }
    val bunker = (credential as? NostrSignerCredential.Bunker)?.let { NostrBunkerSession(it, pubkeyHex) }
    return object : NostrEventSigner {
        override val canSignWithoutInteraction: Boolean = credential is NostrSignerCredential.LocalKey

        override val canSign: Boolean
            get() =
                when (credential) {
                    null -> false
                    is NostrSignerCredential.Amber -> amber.isAvailable()
                    else -> true
                }

        override suspend fun sign(template: NostrEventTemplate): SignedNostrEvent {
            check(canSign) { "This Nostr account is read-only. Connect a signer to publish events." }
            val signed =
                when (credential) {
                    is NostrSignerCredential.LocalKey -> {
                        signEventWithKeyPair(requireNotNull(localKeys), template)
                    }

                    is NostrSignerCredential.Bunker -> {
                        requireNotNull(bunker).sign(template)
                    }

                    is NostrSignerCredential.Amber -> {
                        parseNostrEventJson(amber.signEvent(credential, template.toUnsignedWireJson(pubkeyHex)))
                    }

                    null -> {
                        error("No Nostr signer")
                    }
                }
            require(
                signed.pubKey == pubkeyHex && signed.createdAt == template.createdAt &&
                    signed.kind == template.kind && signed.content == template.content &&
                    signed.tags.contentDeepEquals(template.tags) && signed.verify(),
            ) {
                "Signer returned an invalid or different Nostr event"
            }
            return signed
        }

        override fun close() {
            bunker?.close()
        }
    }
}

internal class NostrBunkerSession(
    private val credential: NostrSignerCredential.Bunker,
    private val expectedPubkey: String? = credential.userPubkeyHex,
    suppliedClient: FlareNostrClient? = null,
) : AutoCloseable {
    private data class RemoteSession(
        val remotePubkey: String,
        val relays: Set<QuartzNormalizedRelayUrl>,
        val secret: String?,
        val subId: String,
    )

    private val localKeys = KeyPair(requireNotNull(parseNostrSecret(requireNotNull(credential.secret))))
    private val localPubKey = localKeys.pubKey.toHexKey()
    private val transport = if (suppliedClient == null) NostrRelayClient() else null
    private val client = suppliedClient ?: requireNotNull(transport).client
    private val mutex = Mutex()
    private val remote = MutableStateFlow<RemoteSession?>(null)
    private val pendingResponses = MutableStateFlow<Map<String, CompletableDeferred<JsonObject>>>(emptyMap())
    private val closed = MutableStateFlow(false)

    private suspend fun session(): RemoteSession =
        mutex.withLock {
            check(!closed.value) { "Bunker session closed" }
            remote.value ?: run {
                val uri = canonicalScheme(credential.uri)
                val bunker = parseBunkerUri(uri)
                val relays =
                    bunker?.relays ?: normalizedNostrRelays(
                        Url(uri).parameters.getAll("relay").orEmpty(),
                    )
                require(relays.isNotEmpty()) { "Bunker requires at least one relay" }
                val remotePubkey =
                    bunker?.remoteSignerPubKey ?: run {
                        // Older credentials could persist the client offer instead of the resolved bunker URI.
                        val offer = Url(uri)
                        require(uri.startsWith("nostrconnect://") && offer.host.lowercase() == localPubKey) {
                            "NostrConnect URI does not match the saved client key"
                        }
                        awaitNostrConnectSigner(
                            client = client,
                            keyPair = localKeys,
                            relays = relays,
                            secret = offer.parameters["secret"],
                            expectedPubkey = expectedPubkey,
                        )
                    }
                val subId = Uuid.random().toString()
                val filter =
                    Filter(
                        authors = listOf(remotePubkey),
                        kinds = listOf(NOSTR_CONNECT_EVENT_KIND),
                        tags = mapOf("p" to listOf(localPubKey)),
                    )
                client.subscribe(
                    subId = subId,
                    filtersByRelay = relays.associateWith { listOf(filter) },
                    listener =
                        object : NostrSubscriptionListener {
                            override suspend fun onEvent(
                                event: SignedNostrEvent,
                                relay: QuartzNormalizedRelayUrl,
                            ) {
                                if (!filter.matches(event) || !event.verify()) return
                                try {
                                    val decrypted = decryptNostrPayload(localKeys, event.pubKey, event.content)
                                    val payload = JSON.parseToJsonElement(decrypted).jsonObject
                                    val id = payload["id"]?.jsonPrimitive?.content ?: return
                                    pendingResponses.value[id]?.complete(payload)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    // Unrelated or malformed relay traffic cannot complete a signing request.
                                }
                            }
                        },
                )
                RemoteSession(
                    remotePubkey = remotePubkey,
                    relays = relays,
                    // credential.secret is the persisted CLIENT private key, not the bunker's pairing secret.
                    secret = bunker?.secret,
                    subId = subId,
                ).also {
                    remote.value = it
                    if (closed.value) {
                        client.unsubscribe(it.subId)
                        error("Bunker session closed")
                    }
                }
            }
        }

    suspend fun publicKey(connect: Boolean = false): String =
        withTimeout(10.seconds) {
            val active = session()
            if (connect) {
                val params = listOfNotNull(active.remotePubkey, active.secret)
                sendRpc(active, "connect", params)
            }
            val response = sendRpc(active, "get_public_key", emptyList())
            val result = response.requireResultString()
            result.also { require(expectedPubkey == null || it == expectedPubkey) { "Bunker account identity changed" } }
        }

    suspend fun sign(template: NostrEventTemplate): SignedNostrEvent =
        withTimeout(10.seconds) {
            val active = session()
            val pubkey = expectedPubkey ?: publicKey()
            // Legacy Rust NIP-46 signers require pubkey (and accept id) in the unsigned event.
            val unsigned = template.toUnsignedWireJson(pubkey)
            val response = sendRpc(active, "sign_event", listOf(unsigned))
            parseNostrEventJson(response.requireResultString())
        }

    private suspend fun sendRpc(
        active: RemoteSession,
        method: String,
        params: List<String>,
    ): JsonObject {
        check(!closed.value) { "Bunker session closed" }
        val requestId = Uuid.random().toString()
        val deferred = CompletableDeferred<JsonObject>()
        pendingResponses.update { it + (requestId to deferred) }
        try {
            if (closed.value) {
                deferred.cancel()
                error("Bunker session closed")
            }
            val requestJson =
                buildJsonObject {
                    put("id", requestId)
                    put("method", method)
                    put("params", JsonArray(params.map(::JsonPrimitive)))
                }.toString()
            val encrypted = nip44EncryptFor(localKeys, active.remotePubkey, requestJson)
            val event =
                signEventWithKeyPair(
                    keyPair = localKeys,
                    createdAt = Clock.System.now().epochSeconds,
                    kind = NOSTR_CONNECT_EVENT_KIND,
                    tags = arrayOf(arrayOf("p", active.remotePubkey)),
                    content = encrypted,
                )
            val response =
                coroutineScope {
                    val publishJob =
                        launch {
                            val results = client.publishAndCollect(event, active.relays)
                            if (results.values.none { it.accepted } && !deferred.isCompleted) {
                                val detail = results.entries.joinToString { (relay, result) -> "${relay.url}: ${result.message}" }
                                deferred.completeExceptionally(
                                    IllegalStateException("Failed to publish bunker request to any relay: $detail"),
                                )
                            }
                        }
                    try {
                        deferred.await()
                    } finally {
                        publishJob.cancel()
                    }
                }
            val error = response["error"]
            if (error != null && error != JsonNull && error.jsonPrimitive.content.isNotEmpty()) {
                throw SignerExceptions.ManuallyUnauthorizedException(error.jsonPrimitive.content)
            }
            return response
        } finally {
            pendingResponses.update { it - requestId }
        }
    }

    private fun JsonObject.requireResultString(): String {
        val result = this["result"]
        if (result == null || result == JsonNull) {
            throw SignerExceptions.ManuallyUnauthorizedException("Bunker returned an empty response")
        }
        return result.jsonPrimitive.content
    }

    override fun close() {
        closed.value = true
        remote.value?.let { client.unsubscribe(it.subId) }
        val pending = pendingResponses.getAndUpdate { emptyMap() }.values
        pending.forEach { it.cancel() }
        transport?.close()
    }
}

internal class NostrQrLogin(
    relays: List<String>,
    suppliedClient: FlareNostrClient? = null,
) : NostrService.Companion.PendingQrLogin {
    private val keys = KeyPair()
    private val relayUrls = normalizedNostrRelays(relays)
    private val pairingSecret = Uuid.random().toString()
    private val createdAt = Clock.System.now().epochSeconds
    private val transport = if (suppliedClient == null) NostrRelayClient() else null
    private val client = suppliedClient ?: requireNotNull(transport).client
    private val closed = CompletableDeferred<Unit>()
    override val connectUri: String =
        buildNostrConnectUri(
            clientPubKey = keys.pubKey.toHexKey(),
            relays = relayUrls,
            secret = pairingSecret,
            name = "Flare",
        )

    override suspend fun awaitAccount(): NostrService.ImportedAccount.RemoteSigner =
        coroutineScope {
            val account = async { awaitPairing() }
            try {
                select {
                    closed.onAwait { throw CancellationException("NostrConnect session closed") }
                    account.onAwait { it }
                }
            } finally {
                account.cancel()
            }
        }

    private suspend fun awaitPairing(): NostrService.ImportedAccount.RemoteSigner =
        withTimeout(2.minutes) {
            val remotePubkey = awaitNostrConnectSigner(client, keys, relayUrls, pairingSecret, since = createdAt)
            val credential =
                NostrSignerCredential.Bunker(
                    uri = buildBunkerUri(remotePubkey, relayUrls, secret = null),
                    signerRelay = relayUrls.first().url,
                    secret = requireNotNull(keys.privKey).toNsec(),
                )
            NostrBunkerSession(credential, suppliedClient = client).use { session ->
                val pubkey = session.publicKey()
                NostrService.ImportedAccount.RemoteSigner(pubkey, nostrBech32PublicKey(pubkey), credential.copy(userPubkeyHex = pubkey))
            }
        }

    override fun close() {
        closed.complete(Unit)
        transport?.close()
    }
}

private suspend fun awaitNostrConnectSigner(
    client: FlareNostrClient,
    keyPair: KeyPair,
    relays: Set<QuartzNormalizedRelayUrl>,
    secret: String?,
    since: Long? = null,
    expectedPubkey: String? = null,
): String {
    val pubKey = keyPair.pubKey.toHexKey()
    val incoming = Channel<SignedNostrEvent>(Channel.UNLIMITED)
    val subId = Uuid.random().toString()
    val filter = Filter(kinds = listOf(NOSTR_CONNECT_EVENT_KIND), tags = mapOf("p" to listOf(pubKey)), since = since)
    try {
        client.subscribe(
            subId = subId,
            filtersByRelay = relays.associateWith { listOf(filter) },
            listener =
                object : NostrSubscriptionListener {
                    override suspend fun onEvent(
                        event: SignedNostrEvent,
                        relay: QuartzNormalizedRelayUrl,
                    ) {
                        incoming.trySend(event)
                    }
                },
        )
        for (event in incoming) {
            if (!filter.matches(event) || !event.verify()) continue
            try {
                val response = JSON.parseToJsonElement(decryptNostrPayload(keyPair, event.pubKey, event.content)).jsonObject
                val result = response["result"]?.jsonPrimitive?.content
                val error = response["error"]
                if (error != null && error != JsonNull && error.jsonPrimitive.content.isNotEmpty()) continue
                if ((secret != null && result == secret) || (secret == null && event.pubKey == expectedPubkey && result == "ack")) {
                    return event.pubKey
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Other relay traffic cannot complete this pairing session.
            }
        }
        error("NostrConnect session closed")
    } finally {
        client.unsubscribe(subId)
        incoming.close()
    }
}

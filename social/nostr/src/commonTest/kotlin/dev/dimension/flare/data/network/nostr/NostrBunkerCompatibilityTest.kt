package dev.dimension.flare.data.network.nostr

import dev.dimension.flare.common.JSON
import dev.dimension.flare.data.platform.NostrSignerCredential
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl as QuartzNormalizedRelayUrl

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class NostrBunkerCompatibilityTest {
    @Test
    fun restoredBunkerIncludesThePubkeyRequiredByLegacyRustSigners() =
        runTest {
            QuartzTestRelays(this).use { network ->
                val user = nostrTestSigner()
                val bunker = nostrTestSigner(1)
                var requestedPubkey: String? = null
                network.onPublished = { event ->
                    val request = JSON.parseToJsonElement(bunker.decrypt(event.content, event.pubKey)).jsonObject
                    val unsigned =
                        request
                            .getValue("params")
                            .jsonArray[0]
                            .jsonPrimitive.content
                    requestedPubkey =
                        JSON
                            .parseToJsonElement(unsigned)
                            .jsonObject["pubkey"]
                            ?.jsonPrimitive
                            ?.content
                    network.deliver(
                        rustBunkerResponse(
                            request.getValue("id").jsonPrimitive.content,
                            user.sign(parseUnsignedTemplateJson(unsigned)).toWireJson(),
                            event.pubKey,
                            bunker,
                        ),
                    )
                }
                val credential =
                    NostrSignerCredential.Bunker(
                        buildBunkerUri(bunker.pubKey, network.relays.take(1), null),
                        user.pubKey,
                        secret = "2".repeat(64),
                    )
                withContext(Dispatchers.Default) {
                    NostrBunkerSession(credential, suppliedClient = network.client).use {
                        it.sign(NostrEventTemplate(1700000000, 1, emptyArray(), "migration probe"))
                    }
                }
                assertEquals(user.pubKey, requestedPubkey, "Rust NIP-46 sign_event parser requires pubkey in UnsignedEvent")
            }
        }

    @Test
    fun restoredUppercaseBunkerUriKeepsTheCanonicalRecipient() =
        runTest {
            QuartzTestRelays(this).use { network ->
                val user = nostrTestSigner()
                val bunker = nostrTestSigner(1)
                var requestedRecipient: String? = null
                network.onPublished = { event ->
                    requestedRecipient = event.tags.single { it.first() == "p" }[1]
                    val request = JSON.parseToJsonElement(bunker.decrypt(event.content, event.pubKey)).jsonObject
                    val unsigned =
                        request
                            .getValue("params")
                            .jsonArray[0]
                            .jsonPrimitive.content
                    network.deliver(
                        bunkerResponseEvent(
                            request.getValue("id").jsonPrimitive.content,
                            user.sign(parseUnsignedTemplateJson(unsigned)).toWireJson(),
                            event.pubKey,
                            bunker,
                        ),
                    )
                }
                val credential =
                    NostrSignerCredential.Bunker(
                        "BUNKER://${bunker.pubKey.uppercase()}?relay=WSS%3A%2F%2Frelay1.example",
                        user.pubKey,
                        secret = "2".repeat(64),
                    )
                withContext(Dispatchers.Default) {
                    NostrBunkerSession(credential, suppliedClient = network.client).use {
                        it.sign(NostrEventTemplate(1700000000, 1, emptyArray(), "migration probe"))
                    }
                }
                assertEquals(bunker.pubKey, requestedRecipient, "Legacy Rust URI parsing canonicalized the recipient before publishing")
            }
        }

    @Test
    fun signingTimeoutAndCancellationReleaseTheirResponseSubscriptions() =
        runTest {
            QuartzTestRelays(backgroundScope).use { network ->
                val credential =
                    NostrSignerCredential.Bunker(
                        buildBunkerUri(nostrTestSigner(1).pubKey, network.relays.take(1), null),
                        nostrTestSigner().pubKey,
                        secret = "2".repeat(64),
                    )
                val template = NostrEventTemplate(1700000000, 1, emptyArray(), "no response")
                NostrBunkerSession(credential, suppliedClient = network.client).use { session ->
                    assertFailsWith<TimeoutCancellationException> { session.sign(template) }
                    assertEquals(1, network.client.registrySizes().liveRequests, "Only the reusable signer session remains")
                    val pending = async { session.sign(template) }
                    runCurrent()
                    pending.cancelAndJoin()
                    assertTrue(pending.isCancelled)
                    assertEquals(1, network.client.registrySizes().liveRequests)
                }
                assertEquals(0, network.client.registrySizes().liveRequests)
            }
        }

    @Test
    fun multiRelayBunkerResolvesPromptlyWhenOneRelayNeverSendsOk() =
        runTest {
            QuartzTestRelays(backgroundScope).use { network ->
                val user = nostrTestSigner()
                val bunker = nostrTestSigner(1)
                val twoRelays = network.relays.take(2)
                network.silentOkRelays = setOf(twoRelays.last())
                network.onPublished = { event ->
                    val request = JSON.parseToJsonElement(bunker.decrypt(event.content, event.pubKey)).jsonObject
                    val unsigned =
                        request
                            .getValue("params")
                            .jsonArray[0]
                            .jsonPrimitive.content
                    network.deliver(
                        rustBunkerResponse(
                            request.getValue("id").jsonPrimitive.content,
                            user.sign(parseUnsignedTemplateJson(unsigned)).toWireJson(),
                            event.pubKey,
                            bunker,
                        ),
                    )
                }
                val credential =
                    NostrSignerCredential.Bunker(
                        buildBunkerUri(bunker.pubKey, twoRelays, null),
                        user.pubKey,
                        secret = "2".repeat(64),
                    )
                val start = testScheduler.currentTime
                val signed =
                    NostrBunkerSession(credential, suppliedClient = network.client).use {
                        it.sign(NostrEventTemplate(1700000000, 1, emptyArray(), "multi-relay probe"))
                    }
                val elapsed = testScheduler.currentTime - start
                assertEquals(user.pubKey, signed.pubKey)
                assertTrue(elapsed < 2_000, "Bunker RPC stalled for $elapsed ms waiting for silent relay OK")
                assertEquals(0, network.client.registrySizes().liveRequests)
            }
        }

    @Test
    fun multiRelayBunkerFailsPromptlyWhenAllRelaysRejectPublish() =
        runTest {
            QuartzTestRelays(backgroundScope).use { network ->
                val user = nostrTestSigner()
                val bunker = nostrTestSigner(1)
                val twoRelays = network.relays.take(2)
                network.acceptedRelays = emptySet()
                val credential =
                    NostrSignerCredential.Bunker(
                        buildBunkerUri(bunker.pubKey, twoRelays, null),
                        user.pubKey,
                        secret = "2".repeat(64),
                    )
                val start = testScheduler.currentTime
                val error =
                    NostrBunkerSession(credential, suppliedClient = network.client).use { session ->
                        assertFailsWith<IllegalStateException> {
                            session.sign(NostrEventTemplate(1700000000, 1, emptyArray(), "all rejected"))
                        }
                    }
                val elapsed = testScheduler.currentTime - start
                assertTrue(error.message?.contains("Failed to publish bunker request to any relay") == true)
                assertTrue(elapsed < 2_000, "Rejected bunker publish stalled for $elapsed ms")
                assertEquals(0, network.client.registrySizes().liveRequests)
            }
        }

    @Test
    fun closeCancelsInFlightAndPreventsSubsequentBunkerRpcPromptly() =
        runTest {
            QuartzTestRelays(backgroundScope).use { network ->
                val user = nostrTestSigner()
                val bunker = nostrTestSigner(1)
                network.silentOkRelays = network.relays
                val credential =
                    NostrSignerCredential.Bunker(
                        buildBunkerUri(bunker.pubKey, network.relays.take(1), null),
                        user.pubKey,
                        secret = "2".repeat(64),
                    )
                val session = NostrBunkerSession(credential, suppliedClient = network.client)
                val start = testScheduler.currentTime
                val pending =
                    async {
                        session.sign(NostrEventTemplate(1700000000, 1, emptyArray(), "close race"))
                    }
                runCurrent()
                session.close()
                assertFailsWith<CancellationException> { pending.await() }
                val elapsed = testScheduler.currentTime - start
                assertTrue(elapsed < 2_000, "Bunker close stalled in-flight RPC for $elapsed ms")
                assertFailsWith<IllegalStateException> {
                    session.sign(NostrEventTemplate(1700000000, 1, emptyArray(), "after close"))
                }
                assertEquals(0, network.client.registrySizes().liveRequests)
            }
        }

    @Test
    fun closeRacingWithPublishCancelsBunkerRpcPromptly() =
        runTest {
            QuartzTestRelays(backgroundScope).use { network ->
                val user = nostrTestSigner()
                val bunker = nostrTestSigner(1)
                network.silentOkRelays = network.relays
                lateinit var session: NostrBunkerSession
                val closingClient =
                    object : FlareNostrClient by network.client {
                        override suspend fun publishAndCollect(
                            event: SignedNostrEvent,
                            relays: Set<QuartzNormalizedRelayUrl>,
                            timeout: Duration,
                        ): Map<QuartzNormalizedRelayUrl, RelayPublishResult> {
                            session.close()
                            return emptyMap()
                        }
                    }
                val credential =
                    NostrSignerCredential.Bunker(
                        buildBunkerUri(bunker.pubKey, network.relays.take(1), null),
                        user.pubKey,
                        secret = "2".repeat(64),
                    )
                session = NostrBunkerSession(credential, suppliedClient = closingClient)
                val start = testScheduler.currentTime
                assertFailsWith<CancellationException> {
                    session.sign(NostrEventTemplate(1700000000, 1, emptyArray(), "close during publish"))
                }
                val elapsed = testScheduler.currentTime - start
                assertTrue(elapsed < 2_000, "Bunker close racing publish stalled for $elapsed ms")
                assertEquals(0, network.client.registrySizes().liveRequests)
            }
        }
}

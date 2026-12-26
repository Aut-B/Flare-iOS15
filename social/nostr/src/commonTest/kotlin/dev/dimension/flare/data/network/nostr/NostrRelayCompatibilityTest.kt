package dev.dimension.flare.data.network.nostr

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.plugins.websocket.WebSockets
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl as QuartzNormalizedRelayUrl

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class NostrRelayCompatibilityTest {
    @Test
    fun replaceableListsStillCollectNewerVersionsFromSlowerRelays() =
        runTest {
            QuartzTestRelays(this).use { network ->
                network.silentRelays = setOf(network.relays.last())
                val old = nostrTestEvent(kind = 3, time = 1)
                val newer = nostrTestEvent(kind = 3, time = 2, tags = listOf(listOf("p", nostrTestSigner(1).pubKey)))
                network.storedEvents += old
                backgroundScope.launch {
                    delay(2_500)
                    network.deliver(newer)
                }
                val events = network.client.fetchNostrEvents(network.relays, listOf(Filter(kinds = listOf(3), limit = 1)))
                assertEquals(newer.id, events.first().id)
                assertEquals(0, network.client.registrySizes().liveRequests)
            }
        }

    @Test
    fun silentRelayDoesNotHoldHealthyResultsForAMinute() =
        runTest {
            QuartzTestRelays(this).use { network ->
                network.silentRelays = setOf(network.relays.last())
                val event = nostrTestEvent()
                network.storedEvents += event
                backgroundScope.launch {
                    while (true) {
                        delay(500)
                        network.deliver(event)
                    }
                }
                val start = testScheduler.currentTime
                assertEquals(
                    listOf(event.id),
                    network.client.fetchNostrEvents(network.relays, listOf(Filter(kinds = listOf(1)))).map { it.id },
                )
                assertTrue(
                    testScheduler.currentTime - start < 5_000,
                    "A silent relay held the completed results for ${testScheduler.currentTime - start} ms",
                )
                assertEquals(0, network.client.registrySizes().liveRequests)
            }
        }

    @Test
    fun firstQueryDoesNotCancelAHandshakeStillInProgress() =
        runTest {
            var handshakes = 0
            var cancelled = 0
            val engine =
                MockEngine(
                    MockEngineConfig().apply {
                        dispatcher = StandardTestDispatcher(testScheduler)
                        addHandler {
                            handshakes++
                            try {
                                // A TLS/WebSocket handshake which takes longer than 200 ms.
                                awaitCancellation()
                            } finally {
                                cancelled++
                            }
                        }
                    },
                )
            HttpClient(engine) { install(WebSockets) }.use { http ->
                val client =
                    DefaultFlareNostrClient(
                        websocketFactory =
                            RelayWebSocketFactory { url, out ->
                                NostrWebSocket(url, http, out, backgroundScope)
                            },
                        parentScope = backgroundScope,
                    )
                try {
                    val relay = QuartzNormalizedRelayUrl("wss://relay.example/")
                    client.subscribe(
                        "slow-handshake",
                        mapOf(relay to listOf(Filter(kinds = listOf(1)))),
                        object : NostrSubscriptionListener {
                            override suspend fun onEvent(
                                event: SignedNostrEvent,
                                relay: QuartzNormalizedRelayUrl,
                            ) = Unit
                        },
                    )
                    runCurrent()
                    advanceTimeBy(250)
                    runCurrent()
                    assertEquals(1, handshakes, "A pending handshake must not be restarted by the subscription's reconnect pass")
                    assertEquals(0, cancelled)
                } finally {
                    client.close()
                }
            }
            engine.close()
        }

    @Test
    fun publicationWaitsForNip42AuthenticationAndFinalAcknowledgement() =
        runTest {
            QuartzTestRelays(backgroundScope).use { network ->
                network.requireAuthentication = true
                network.acceptedRelays = network.relays.take(3).toSet()
                val auth = network.client.authenticateNostrRelays(backgroundScope, delayedSigner()) { network.relays }
                try {
                    val event = nostrTestEvent()
                    assertEquals(event.id, network.client.publishNostrEvent(event, network.relays))
                    assertEquals(network.acceptedRelays, network.acceptedPublications.map { it.first }.toSet())
                    assertEquals(setOf(event.id), network.acceptedPublications.map { it.second.id }.toSet())
                } finally {
                    auth.destroy()
                }
            }
        }

    @Test
    fun failedAuthenticationAndInsufficientPostAuthAcknowledgementsStillFail() =
        runTest {
            for (acceptAuth in listOf(false, true)) {
                QuartzTestRelays(backgroundScope).use { network ->
                    network.requireAuthentication = true
                    network.acceptAuthentication = acceptAuth
                    network.acceptedRelays = network.relays.take(2).toSet()
                    val auth = network.client.authenticateNostrRelays(backgroundScope, delayedSigner()) { network.relays }
                    try {
                        assertFailsWith<IllegalStateException> {
                            network.client.publishNostrEvent(nostrTestEvent(), network.relays)
                        }
                        assertEquals(
                            if (acceptAuth) 2 else 0,
                            network.acceptedPublications
                                .map { it.first }
                                .toSet()
                                .size,
                        )
                    } finally {
                        auth.destroy()
                    }
                }
            }
        }

    @Test
    fun publicationStopsWaitingWhenCancelledDuringAuthentication() =
        runTest {
            QuartzTestRelays(backgroundScope).use { network ->
                network.requireAuthentication = true
                val auth = network.client.authenticateNostrRelays(backgroundScope, delayedSigner()) { network.relays }
                try {
                    val event = nostrTestEvent()
                    val pending = async { network.client.publishNostrEvent(event, network.relays) }
                    runCurrent()
                    advanceTimeBy(100)
                    runCurrent()
                    assertFalse(pending.isCompleted)
                    pending.cancelAndJoin()
                    assertTrue(pending.isCancelled)
                } finally {
                    auth.destroy()
                }
            }
        }

    @Test
    fun declinedAuthBeforeClosedReturnsPromptlyWithoutWaitingFifteenSeconds() =
        runTest {
            QuartzTestRelays(backgroundScope).use { network ->
                network.requireAuthentication = true
                val interactiveOnlySigner =
                    object : NostrEventSigner {
                        override val canSign = true
                        override val canSignWithoutInteraction = false

                        override suspend fun sign(template: NostrEventTemplate): SignedNostrEvent = error("Must not prompt")
                    }
                val auth = network.client.authenticateNostrRelays(backgroundScope, interactiveOnlySigner) { network.relays }
                try {
                    val start = testScheduler.currentTime
                    val result = network.client.fetchNostrEventsResult(network.relays, listOf(Filter(kinds = listOf(1))))
                    val elapsed = testScheduler.currentTime - start
                    assertFalse(result.anyRelayServed)
                    assertTrue(result.detail?.contains("auth-required:") == true, "Expected auth-required detail, got ${result.detail}")
                    assertTrue(elapsed < 2_000, "Declined auth stalled fetch for $elapsed ms")
                } finally {
                    auth.destroy()
                }
            }
        }

    @Test
    fun rejectedAuthBeforePublishAuthRequiredFailsPromptly() =
        runTest {
            QuartzTestRelays(backgroundScope).use { network ->
                network.requireAuthentication = true
                network.acceptAuthentication = false
                val immediateSigner =
                    object : NostrEventSigner {
                        override val canSign = true
                        override val canSignWithoutInteraction = true

                        override suspend fun sign(template: NostrEventTemplate): SignedNostrEvent = nostrTestSigner().sign(template)
                    }
                val auth = network.client.authenticateNostrRelays(backgroundScope, immediateSigner) { network.relays }
                try {
                    val start = testScheduler.currentTime
                    assertFailsWith<IllegalStateException> {
                        network.client.publishNostrEvent(nostrTestEvent(), network.relays)
                    }
                    val elapsed = testScheduler.currentTime - start
                    assertTrue(elapsed < 2_000, "Rejected auth stalled publish for $elapsed ms")
                } finally {
                    auth.destroy()
                }
            }
        }

    @Test
    fun declinedAuthOnAlreadyConnectedRelayFailsPromptlyOnSecondPublish() =
        runTest {
            QuartzTestRelays(backgroundScope).use { network ->
                network.requireAuthentication = true
                val interactiveOnlySigner =
                    object : NostrEventSigner {
                        override val canSign = true
                        override val canSignWithoutInteraction = false

                        override suspend fun sign(template: NostrEventTemplate): SignedNostrEvent = error("Must not prompt")
                    }
                val auth = network.client.authenticateNostrRelays(backgroundScope, interactiveOnlySigner) { network.relays }
                try {
                    assertFailsWith<IllegalStateException> {
                        network.client.publishNostrEvent(nostrTestEvent("first"), network.relays)
                    }
                    val start = testScheduler.currentTime
                    assertFailsWith<IllegalStateException> {
                        network.client.publishNostrEvent(nostrTestEvent("second"), network.relays)
                    }
                    val elapsed = testScheduler.currentTime - start
                    assertTrue(elapsed < 2_000, "Second publish after declined auth stalled for $elapsed ms")
                } finally {
                    auth.destroy()
                }
            }
        }

    @Test
    fun publishSingleFallbackImmediatelySendsOnOpenReplacementSocket() =
        runTest {
            val relay = QuartzNormalizedRelayUrl("wss://relay.example/")
            val sockets = mutableListOf<ControlledSocket>()
            lateinit var client: DefaultFlareNostrClient
            val event = nostrTestEvent("fallback-race")
            var s2SentEvent = false
            client =
                DefaultFlareNostrClient(
                    websocketFactory =
                        RelayWebSocketFactory { _, listener ->
                            val index = sockets.size
                            ControlledSocket(
                                listener = listener,
                                onSend = { socket, msg ->
                                    if (msg.startsWith("[\"EVENT\"")) {
                                        if (index == 0) {
                                            // Simulate S1 dying and S2 already opening before S1.send returns false.
                                            socket.needsReconnectFlag = true
                                            client.connect()
                                            false
                                        } else {
                                            s2SentEvent = true
                                            backgroundScope.launch {
                                                listener.onMessage("[\"OK\",\"${event.id}\",true,\"ok\"]")
                                            }
                                            true
                                        }
                                    } else {
                                        true
                                    }
                                },
                            ).also { sockets += it }
                        },
                    parentScope = backgroundScope,
                )
            try {
                client.subscribe(
                    "keep-open",
                    mapOf(relay to listOf(Filter(kinds = listOf(1)))),
                    object : NostrSubscriptionListener {
                        override suspend fun onEvent(
                            event: SignedNostrEvent,
                            relay: QuartzNormalizedRelayUrl,
                        ) = Unit
                    },
                )
                val start = testScheduler.currentTime
                val results = client.publishAndCollect(event, setOf(relay), timeout = 10.seconds)
                val elapsed = testScheduler.currentTime - start
                assertEquals(2, sockets.size)
                assertTrue(s2SentEvent, "Expected publishSingle fallback to send immediately on already-open S2")
                assertEquals(RelayPublishResult(true, "ok"), results[relay])
                assertTrue(elapsed < 2_000, "publishSingle stalled for $elapsed ms instead of retrying on S2")
            } finally {
                client.close()
            }
        }

    @Test
    fun ensureConnectedDoesNotDuplicateWhenReservedAndDisconnectsWhenClosedDuringBuild() =
        runTest {
            val relay = QuartzNormalizedRelayUrl("wss://relay.example/")
            val reservedSockets = mutableListOf<ControlledSocket>()
            lateinit var reservedClient: DefaultFlareNostrClient
            reservedClient =
                DefaultFlareNostrClient(
                    websocketFactory =
                        RelayWebSocketFactory { _, listener ->
                            if (reservedSockets.isEmpty()) {
                                // Re-entrant connect while the generation slot is reserved with socket == null.
                                reservedClient.connect()
                            }
                            ControlledSocket(listener = listener).also { reservedSockets += it }
                        },
                    parentScope = backgroundScope,
                )
            try {
                reservedClient.subscribe(
                    "slot-check",
                    mapOf(relay to listOf(Filter(kinds = listOf(1)))),
                    object : NostrSubscriptionListener {
                        override suspend fun onEvent(
                            event: SignedNostrEvent,
                            relay: QuartzNormalizedRelayUrl,
                        ) = Unit
                    },
                )
                assertEquals(1, reservedSockets.size, "Reserved connecting slot must prevent duplicate socket builds")
                assertEquals(1, reservedSockets.single().connectCount)
                assertEquals(0, reservedSockets.single().disconnectCount)
            } finally {
                reservedClient.close()
            }

            val closedBuildSockets = mutableListOf<ControlledSocket>()
            lateinit var closingClient: DefaultFlareNostrClient
            closingClient =
                DefaultFlareNostrClient(
                    websocketFactory =
                        RelayWebSocketFactory { _, listener ->
                            closingClient.close()
                            ControlledSocket(listener = listener).also { closedBuildSockets += it }
                        },
                    parentScope = backgroundScope,
                )
            closingClient.subscribe(
                "closed-during-build",
                mapOf(relay to listOf(Filter(kinds = listOf(1)))),
                object : NostrSubscriptionListener {
                    override suspend fun onEvent(
                        event: SignedNostrEvent,
                        relay: QuartzNormalizedRelayUrl,
                    ) = Unit
                },
            )
            closingClient.connect()
            assertEquals(1, closedBuildSockets.size)
            assertEquals(0, closedBuildSockets.single().connectCount)
            assertEquals(1, closedBuildSockets.single().disconnectCount)
        }

    @Test
    fun subscriptionRetryAfterAuthSendsCompensatingCloseAndSkipsUnsubscribedRetry() =
        runTest {
            val relay = QuartzNormalizedRelayUrl("wss://relay.example/")
            val authEvent = nostrTestEvent("auth", kind = 22242)
            val frames = mutableListOf<String>()
            var subRaceReqCount = 0
            var subCancelledReqCount = 0
            var subCancelledClosedCallbacks = 0
            var unsubscribedDuringRetry = false
            var listenerRef: RelayWebSocketListener? = null
            lateinit var client: DefaultFlareNostrClient
            client =
                DefaultFlareNostrClient(
                    websocketFactory =
                        RelayWebSocketFactory { _, listener ->
                            listenerRef = listener
                            ControlledSocket(
                                listener = listener,
                                onSend = { _, msg ->
                                    frames += msg
                                    if (msg.startsWith("[\"REQ\",\"sub-race\"")) {
                                        subRaceReqCount++
                                        if (subRaceReqCount == 1) {
                                            backgroundScope.launch {
                                                listener.onMessage("[\"CLOSED\",\"sub-race\",\"auth-required: sign in\"]")
                                            }
                                        } else if (subRaceReqCount == 2) {
                                            // Race unsubscribe right while the retried REQ is being sent.
                                            unsubscribedDuringRetry = true
                                            client.unsubscribe("sub-race")
                                        }
                                    } else if (msg.startsWith("[\"REQ\",\"sub-cancelled\"")) {
                                        subCancelledReqCount++
                                        if (subCancelledReqCount == 1) {
                                            backgroundScope.launch {
                                                listener.onMessage("[\"CLOSED\",\"sub-cancelled\",\"auth-required: sign in\"]")
                                            }
                                        }
                                    } else if (msg.startsWith("[\"AUTH\"")) {
                                        backgroundScope.launch {
                                            listener.onMessage("[\"OK\",\"${authEvent.id}\",true,\"\"]")
                                        }
                                    }
                                    true
                                },
                            )
                        },
                    parentScope = backgroundScope,
                )
            try {
                val authGate = CompletableDeferred<Unit>()
                client.setAuthHandler { _, _, _ ->
                    authGate.await()
                    authEvent
                }
                val listener =
                    object : NostrSubscriptionListener {
                        override suspend fun onEvent(
                            event: SignedNostrEvent,
                            relay: QuartzNormalizedRelayUrl,
                        ) = Unit
                    }
                val cancelledListener =
                    object : NostrSubscriptionListener {
                        override suspend fun onEvent(
                            event: SignedNostrEvent,
                            relay: QuartzNormalizedRelayUrl,
                        ) = Unit

                        override suspend fun onClosed(
                            relay: QuartzNormalizedRelayUrl,
                            message: String,
                        ) {
                            subCancelledClosedCallbacks++
                        }
                    }
                client.subscribe("sub-race", mapOf(relay to listOf(Filter(kinds = listOf(1)))), listener)
                client.subscribe("sub-cancelled", mapOf(relay to listOf(Filter(kinds = listOf(1)))), cancelledListener)
                runCurrent()
                requireNotNull(listenerRef).onMessage("[\"AUTH\",\"challenge-1\"]")
                runCurrent()
                // Unsubscribe sub-cancelled before auth completes; retry must never fire REQ or onClosed.
                client.unsubscribe("sub-cancelled")
                authGate.complete(Unit)
                runCurrent()
                assertEquals(1, subCancelledReqCount, "Unsubscribed subscription must not retry REQ after auth")
                assertEquals(0, subCancelledClosedCallbacks, "Unsubscribed subscription must not invoke onClosed after auth")
                assertTrue(unsubscribedDuringRetry, "Expected retried REQ for sub-race after auth completed")
                assertEquals(2, subRaceReqCount)
                val secondReqIndex = frames.indexOfLast { it.startsWith("[\"REQ\",\"sub-race\"") }
                val closeIndices = frames.indices.filter { frames[it] == "[\"CLOSE\",\"sub-race\"]" }
                assertEquals(
                    2,
                    closeIndices.size,
                    "Expected unsubscribe CLOSE plus compensating CLOSE after raced retried REQ, frames=$frames",
                )
                assertTrue(
                    closeIndices.last() > secondReqIndex,
                    "Expected compensating CLOSE after retried REQ when unsubscribe raced send, frames=$frames",
                )
                assertEquals(0, client.registrySizes().liveRequests)
            } finally {
                client.close()
            }
        }

    private class ControlledSocket(
        private val listener: RelayWebSocketListener,
        private val onSend: (ControlledSocket, String) -> Boolean = { _, _ -> true },
    ) : RelayWebSocket {
        var needsReconnectFlag = false
        var connectCount = 0
        var disconnectCount = 0

        override fun needsReconnect(): Boolean = needsReconnectFlag

        override fun connect() {
            connectCount++
            listener.onOpen()
        }

        override fun disconnect() {
            disconnectCount++
            needsReconnectFlag = true
        }

        override fun send(msg: String): Boolean = onSend(this, msg)
    }

    private fun delayedSigner() =
        object : NostrEventSigner {
            override val canSign = true
            override val canSignWithoutInteraction = true

            override suspend fun sign(template: NostrEventTemplate): SignedNostrEvent {
                delay(1_000)
                return nostrTestSigner().sign(template)
            }
        }
}

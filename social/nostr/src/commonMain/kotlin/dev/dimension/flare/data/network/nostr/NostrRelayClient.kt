package dev.dimension.flare.data.network.nostr

import dev.dimension.flare.data.model.ProxyRef
import dev.dimension.flare.data.network.ktorClient
import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl as QuartzNormalizedRelayUrl

internal class NostrRelayClient(
    signer: NostrEventSigner? = null,
    relays: () -> Set<QuartzNormalizedRelayUrl> = { emptySet() },
) : AutoCloseable {
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    private val httpClient = ktorClient(ProxyRef.System) { install(WebSockets) }
    val client: FlareNostrClient =
        DefaultFlareNostrClient(
            websocketFactory =
                RelayWebSocketFactory { url, out ->
                    NostrWebSocket(url, httpClient, out, scope)
                },
            parentScope = scope,
        )

    init {
        if (signer?.canSign == true) client.authenticateNostrRelays(scope, signer, relays)
    }

    override fun close() {
        client.close()
        scope.cancel()
        httpClient.close()
    }
}

internal class FlareRelayAuthenticator(
    private val client: FlareNostrClient,
    private val signer: NostrEventSigner,
    private val relays: () -> Set<QuartzNormalizedRelayUrl>,
) {
    init {
        client.setAuthHandler(::signAuthEvent)
    }

    suspend fun signAuthEvent(
        relay: QuartzNormalizedRelayUrl,
        challenge: String,
        interactive: Boolean,
    ): SignedNostrEvent? {
        if (relay !in relays() || !signer.canSign || (!interactive && !signer.canSignWithoutInteraction)) {
            return null
        }
        val template =
            NostrEventTemplate(
                createdAt = Clock.System.now().epochSeconds,
                kind = 22242,
                tags =
                    arrayOf(
                        arrayOf("relay", relay.url),
                        arrayOf("challenge", challenge),
                    ),
                content = "",
            )
        return signer.sign(template)
    }

    fun destroy() {
        client.setAuthHandler(null)
    }
}

internal fun FlareNostrClient.authenticateNostrRelays(
    @Suppress("UNUSED_PARAMETER") scope: CoroutineScope,
    signer: NostrEventSigner,
    relays: () -> Set<QuartzNormalizedRelayUrl>,
): FlareRelayAuthenticator = FlareRelayAuthenticator(this, signer, relays)

internal fun normalizedNostrRelays(relays: List<String>): Set<QuartzNormalizedRelayUrl> =
    relays
        .map { raw ->
            val normalized = requireNotNull(RelayUrlNormalizer.normalizeOrNull(raw)) { "Invalid Nostr relay URL: $raw" }
            QuartzNormalizedRelayUrl(normalized)
        }.toSet()

internal data class NostrFetchResult(
    val events: List<SignedNostrEvent>,
    val anyRelayServed: Boolean,
    val detail: String? = null,
)

internal suspend fun FlareNostrClient.fetchNostrEvents(
    relays: Set<QuartzNormalizedRelayUrl>,
    filters: List<Filter>,
    timeout: Duration = 10.seconds,
): List<SignedNostrEvent> = fetchNostrEventsResult(relays, filters, timeout).events

private sealed interface FetchSignal {
    data class EventReceived(
        val relay: QuartzNormalizedRelayUrl,
        val event: SignedNostrEvent,
    ) : FetchSignal

    data class EoseReceived(
        val relay: QuartzNormalizedRelayUrl,
    ) : FetchSignal

    data class ClosedReceived(
        val relay: QuartzNormalizedRelayUrl,
        val message: String,
    ) : FetchSignal

    data object OverallTimeout : FetchSignal

    data class IdleTimeout(
        val token: Long,
    ) : FetchSignal

    data object SettleTimeout : FetchSignal
}

internal suspend fun FlareNostrClient.fetchNostrEventsResult(
    relays: Set<QuartzNormalizedRelayUrl>,
    filters: List<Filter>,
    timeout: Duration = 10.seconds,
): NostrFetchResult {
    if (relays.isEmpty()) {
        return NostrFetchResult(
            events = emptyList(),
            anyRelayServed = false,
            detail = "No relays configured",
        )
    }
    if (filters.isEmpty()) {
        return NostrFetchResult(
            events = emptyList(),
            anyRelayServed = false,
            detail = "No filters specified",
        )
    }
    val events = linkedMapOf<String, SignedNostrEvent>()
    // Replaceable lists can feed account updates, so collect their newer versions until completion.
    val settleAfterFirstEvent =
        filters.all { filter ->
            val hasReplaceableKind = filter.kinds.any { it == 0 || it == 3 || it in 10_000..19_999 || it in 30_000..39_999 }
            filter.ids.isNotEmpty() || (filter.kinds.isNotEmpty() && !hasReplaceableKind)
        }
    val idleTimeout = minOf(timeout.inWholeMilliseconds, 3_000L).milliseconds
    val signals = Channel<FetchSignal>(Channel.UNLIMITED)
    val subId = Uuid.random().toString()
    val pendingRelays = relays.toMutableSet()
    val servedRelays = mutableSetOf<QuartzNormalizedRelayUrl>()
    val doneReasons = linkedMapOf<QuartzNormalizedRelayUrl, String>()
    var overallTimedOut = false

    subscribe(
        subId = subId,
        filtersByRelay = relays.associateWith { filters },
        listener =
            object : NostrSubscriptionListener {
                override suspend fun onEvent(
                    event: SignedNostrEvent,
                    relay: QuartzNormalizedRelayUrl,
                ) {
                    signals.trySend(FetchSignal.EventReceived(relay, event))
                }

                override suspend fun onEose(relay: QuartzNormalizedRelayUrl) {
                    signals.trySend(FetchSignal.EoseReceived(relay))
                }

                override suspend fun onClosed(
                    relay: QuartzNormalizedRelayUrl,
                    message: String,
                ) {
                    signals.trySend(FetchSignal.ClosedReceived(relay, message))
                }
            },
    )
    try {
        coroutineScope {
            val overallJob =
                launch {
                    delay(timeout)
                    signals.trySend(FetchSignal.OverallTimeout)
                }
            var idleToken = 0L
            var idleJob: Job =
                launch {
                    val token = idleToken
                    delay(idleTimeout)
                    signals.trySend(FetchSignal.IdleTimeout(token))
                }
            var settleJob: Job? = null

            fun resetIdle() {
                idleToken++
                val token = idleToken
                idleJob.cancel()
                idleJob =
                    launch {
                        delay(idleTimeout)
                        signals.trySend(FetchSignal.IdleTimeout(token))
                    }
            }

            try {
                while (pendingRelays.isNotEmpty()) {
                    when (val signal = signals.receive()) {
                        is FetchSignal.EventReceived -> {
                            val event = signal.event
                            if (event.id !in events && filters.any { it.matches(event) } && event.verify()) {
                                events[event.id] = event
                                resetIdle()
                                if (settleAfterFirstEvent && settleJob == null) {
                                    settleJob =
                                        launch {
                                            delay(2.seconds)
                                            signals.trySend(FetchSignal.SettleTimeout)
                                        }
                                }
                            }
                        }

                        is FetchSignal.EoseReceived -> {
                            servedRelays += signal.relay
                            pendingRelays -= signal.relay
                            resetIdle()
                        }

                        is FetchSignal.ClosedReceived -> {
                            pendingRelays -= signal.relay
                            doneReasons[signal.relay] = signal.message
                        }

                        FetchSignal.OverallTimeout -> {
                            overallTimedOut = true
                            break
                        }

                        is FetchSignal.IdleTimeout -> {
                            if (signal.token == idleToken) break
                        }

                        FetchSignal.SettleTimeout -> {
                            break
                        }
                    }
                }
            } finally {
                overallJob.cancel()
                idleJob.cancel()
                settleJob?.cancel()
            }
        }
    } finally {
        unsubscribe(subId)
        signals.close()
    }
    val anyRelayServed = servedRelays.isNotEmpty()
    val detail =
        if (anyRelayServed) {
            null
        } else if (overallTimedOut && doneReasons.isEmpty()) {
            "Timed out waiting for relays to respond"
        } else {
            buildString {
                append("No relay completed the request")
                if (doneReasons.isNotEmpty()) {
                    append(": ")
                    append(doneReasons.entries.joinToString { (relay, reason) -> "${relay.url}: $reason" })
                } else if (pendingRelays.isNotEmpty()) {
                    append(" (stalled: ")
                    append(pendingRelays.joinToString { it.url })
                    append(")")
                }
            }
        }
    return NostrFetchResult(
        events = events.values.sortedWith(compareByDescending<SignedNostrEvent> { it.createdAt }.thenBy { it.id }),
        anyRelayServed = anyRelayServed,
        detail = detail,
    )
}

internal suspend fun FlareNostrClient.publishNostrEvent(
    event: SignedNostrEvent,
    relays: Set<QuartzNormalizedRelayUrl>,
): String {
    require(relays.isNotEmpty()) { "No valid relay URLs available for publishing" }
    require(event.verify()) { "Cannot publish an invalid Nostr event" }
    val marks = authMarks(relays)
    val results = publishAndCollect(event, relays).toMutableMap()
    val retryRelays =
        coroutineScope {
            results
                .filterValues { !it.accepted && NostrMessagePrefix.parse(it.message) == NostrMessagePrefix.AUTH_REQUIRED }
                .keys
                .map { relay ->
                    async {
                        relay.takeIf {
                            awaitAuthOutcome(
                                relay = relay,
                                previousMark = marks[relay] ?: AuthMark(),
                                settleTimeout = 15.seconds,
                            ) == RelayAuthOutcome.AUTHENTICATED
                        }
                    }
                }.awaitAll()
                .filterNotNull()
                .toSet()
        }
    // Reuse the signed event ID so automatic outbox retry stays idempotent.
    if (retryRelays.isNotEmpty()) results.putAll(publishAndCollect(event, retryRelays))
    val required = minOf(3, relays.size)
    val accepted = results.values.count { it.accepted }
    check(accepted >= required) {
        "Failed to publish event to enough relays: $accepted/$required succeeded. " +
            results.filterValues { !it.accepted }.entries.joinToString { (relay, result) -> "${relay.url}: ${result.message}" }
    }
    return event.id
}

// Each adapter instance corresponds to one dial and reports at most one terminal event.
internal class NostrWebSocket(
    private val url: QuartzNormalizedRelayUrl,
    private val httpClient: HttpClient,
    private val out: RelayWebSocketListener,
    parentScope: CoroutineScope,
) : RelayWebSocket {
    private val scope = CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]))
    private val started = MutableStateFlow(false)
    private val ended = MutableStateFlow(false)
    private val connected = MutableStateFlow(false)
    private val messages = Channel<String>(Channel.UNLIMITED)

    override fun needsReconnect(): Boolean = !started.value || ended.value

    override fun connect() {
        if (ended.value || !started.compareAndSet(false, true)) return
        scope.launch {
            try {
                httpClient.webSocket(urlString = url.url) {
                    val session = this
                    try {
                        if (ended.value) return@webSocket
                        connected.value = true
                        out.onOpen()
                        coroutineScope {
                            val writer = launch { for (message in messages) session.send(Frame.Text(message)) }
                            try {
                                for (frame in session.incoming) {
                                    if (frame is Frame.Text && !ended.value) out.onMessage(frame.readText())
                                }
                            } finally {
                                writer.cancel()
                            }
                        }
                        val reason = session.closeReason.await()
                        if (ended.compareAndSet(false, true)) out.onClosed(reason?.code?.toInt() ?: 1000, reason?.message.orEmpty())
                    } finally {
                        session.cancel()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (ended.compareAndSet(false, true)) out.onFailure(e)
            } finally {
                connected.value = false
                messages.close()
                if (ended.compareAndSet(false, true)) out.onClosed(1000, "Connection closed")
                scope.cancel()
            }
        }
    }

    override fun disconnect() {
        val notifyClosed = ended.compareAndSet(false, true) && started.value
        connected.value = false
        messages.close()
        scope.cancel()
        if (notifyClosed) out.onClosed(1000, "Client disconnect")
    }

    override fun send(msg: String): Boolean = connected.value && !ended.value && messages.trySend(msg).isSuccess
}

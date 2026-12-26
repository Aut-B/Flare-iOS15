package dev.dimension.flare.data.network.nostr

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import com.vitorpamplona.quartz.nip01Core.relay.normalizer.NormalizedRelayUrl as QuartzNormalizedRelayUrl

internal interface RelayWebSocket {
    fun needsReconnect(): Boolean

    fun connect()

    fun disconnect()

    fun send(msg: String): Boolean
}

internal interface RelayWebSocketListener {
    fun onOpen()

    suspend fun onMessage(text: String)

    fun onClosed(
        code: Int,
        reason: String,
    )

    fun onFailure(error: Throwable)
}

internal fun interface RelayWebSocketFactory {
    fun build(
        url: QuartzNormalizedRelayUrl,
        listener: RelayWebSocketListener,
    ): RelayWebSocket
}

internal interface NostrSubscriptionListener {
    suspend fun onEvent(
        event: SignedNostrEvent,
        relay: QuartzNormalizedRelayUrl,
    )

    suspend fun onEose(relay: QuartzNormalizedRelayUrl) = Unit

    suspend fun onClosed(
        relay: QuartzNormalizedRelayUrl,
        message: String,
    ) = Unit
}

internal data class RelayPublishResult(
    val accepted: Boolean,
    val message: String,
)

internal data class AuthMark(
    val successCount: Int = 0,
    val failureCount: Int = 0,
)

internal enum class RelayAuthOutcome {
    AUTHENTICATED,
    FAILED,
    TIMED_OUT,
}

internal data class ClientRegistrySizes(
    val liveRequests: Int,
)

internal typealias NostrAuthHandler =
    suspend (relay: QuartzNormalizedRelayUrl, challenge: String, interactive: Boolean) -> SignedNostrEvent?

internal interface FlareNostrClient : AutoCloseable {
    fun connect()

    fun subscribe(
        subId: String,
        filtersByRelay: Map<QuartzNormalizedRelayUrl, List<Filter>>,
        listener: NostrSubscriptionListener,
    )

    fun unsubscribe(subId: String)

    fun registrySizes(): ClientRegistrySizes

    suspend fun publishAndCollect(
        event: SignedNostrEvent,
        relays: Set<QuartzNormalizedRelayUrl>,
        timeout: Duration = 10.seconds,
    ): Map<QuartzNormalizedRelayUrl, RelayPublishResult>

    fun authMarks(relays: Set<QuartzNormalizedRelayUrl>): Map<QuartzNormalizedRelayUrl, AuthMark>

    suspend fun awaitAuthOutcome(
        relay: QuartzNormalizedRelayUrl,
        previousMark: AuthMark,
        settleTimeout: Duration = 15.seconds,
    ): RelayAuthOutcome

    fun setAuthHandler(handler: NostrAuthHandler?)

    override fun close()
}

internal class DefaultFlareNostrClient(
    private val websocketFactory: RelayWebSocketFactory,
    private val parentScope: CoroutineScope,
) : FlareNostrClient {
    private data class SubscriptionEntry(
        val subId: String,
        val filtersByRelay: Map<QuartzNormalizedRelayUrl, List<Filter>>,
        val listener: NostrSubscriptionListener,
    )

    private data class RelayState(
        val socket: RelayWebSocket? = null,
        val generation: Long = 0L,
        val isOpen: Boolean = false,
        val isConnecting: Boolean = false,
        val challenge: String? = null,
        val authInFlight: Boolean = false,
        val currentChallengeFailed: Boolean = false,
        val authSuccessCount: Int = 0,
        val authFailureCount: Int = 0,
        val pendingAuthEventIds: Set<String> = emptySet(),
        val sentSubAuthMarks: Map<String, AuthMark> = emptyMap(),
        val pendingPublishes: Map<String, String> = emptyMap(),
    )

    private data class PublishWaiter(
        val relay: QuartzNormalizedRelayUrl,
        val eventId: String,
        val result: CompletableDeferred<RelayPublishResult>,
    )

    private data class AuthWaitSnapshot(
        val successCount: Int = 0,
        val failureCount: Int = 0,
        val inFlight: Boolean = false,
        val currentChallengeFailed: Boolean = false,
    )

    private data class ClientState(
        val closed: Boolean = false,
        val subscriptions: Map<String, SubscriptionEntry> = emptyMap(),
        val relays: Map<QuartzNormalizedRelayUrl, RelayState> = emptyMap(),
        val authHandler: NostrAuthHandler? = null,
        val authSnapshots: Map<QuartzNormalizedRelayUrl, AuthWaitSnapshot> = emptyMap(),
        val publishWaiters: Map<Pair<QuartzNormalizedRelayUrl, String>, List<PublishWaiter>> = emptyMap(),
        val authJobs: Map<QuartzNormalizedRelayUrl, Job> = emptyMap(),
        val retryJobs: Map<Pair<QuartzNormalizedRelayUrl, String>, Job> = emptyMap(),
    )

    private val state = MutableStateFlow(ClientState())

    override fun connect() {
        val current = state.value
        if (current.closed) return
        val targets =
            buildSet {
                addAll(current.relays.keys)
                current.subscriptions.values.forEach { addAll(it.filtersByRelay.keys) }
            }
        targets.forEach(::ensureConnected)
    }

    override fun subscribe(
        subId: String,
        filtersByRelay: Map<QuartzNormalizedRelayUrl, List<Filter>>,
        listener: NostrSubscriptionListener,
    ) {
        if (state.value.closed) return
        val entry = SubscriptionEntry(subId = subId, filtersByRelay = filtersByRelay, listener = listener)
        val openRelays = mutableListOf<Pair<QuartzNormalizedRelayUrl, List<Filter>>>()
        state.update { current ->
            if (current.closed) return@update current
            openRelays.clear()
            val updatedRelays = current.relays.toMutableMap()
            filtersByRelay.forEach { (relay, filters) ->
                val relayState = updatedRelays[relay] ?: RelayState()
                if (relayState.isOpen && relayState.socket != null) {
                    openRelays += relay to filters
                    updatedRelays[relay] =
                        relayState.copy(
                            sentSubAuthMarks =
                                relayState.sentSubAuthMarks + (
                                    subId to AuthMark(relayState.authSuccessCount, relayState.authFailureCount)
                                ),
                        )
                } else if (relay !in updatedRelays) {
                    updatedRelays[relay] = relayState
                }
            }
            current.copy(
                subscriptions = current.subscriptions + (subId to entry),
                relays = updatedRelays,
            )
        }
        filtersByRelay.forEach { (relay, filters) ->
            val sent = openRelays.any { it.first == relay }
            if (sent) {
                val frame = encodeReqMessage(subId, filters)
                if (state.value.relays[relay]
                        ?.socket
                        ?.send(frame) != true
                ) {
                    ensureConnected(relay)
                }
            } else {
                ensureConnected(relay)
            }
        }
    }

    override fun unsubscribe(subId: String) {
        var removed: SubscriptionEntry? = null
        val socketsToClose = mutableListOf<RelayWebSocket>()
        val jobsToCancel = mutableListOf<Job>()
        state.update { current ->
            removed = current.subscriptions[subId]
            if (removed == null) return@update current
            socketsToClose.clear()
            jobsToCancel.clear()
            val updatedRelays = current.relays.toMutableMap()
            removed.filtersByRelay.keys.forEach { relay ->
                val relayState = updatedRelays[relay] ?: return@forEach
                if (relayState.isOpen && relayState.socket != null) {
                    socketsToClose += relayState.socket
                }
                updatedRelays[relay] = relayState.copy(sentSubAuthMarks = relayState.sentSubAuthMarks - subId)
            }
            val remainingRetries = current.retryJobs.toMutableMap()
            removed.filtersByRelay.keys.forEach { relay ->
                remainingRetries.remove(relay to subId)?.let(jobsToCancel::add)
            }
            current.copy(
                subscriptions = current.subscriptions - subId,
                relays = updatedRelays,
                retryJobs = remainingRetries,
            )
        }
        jobsToCancel.forEach { it.cancel() }
        val closeFrame = encodeCloseMessage(subId)
        socketsToClose.forEach { it.send(closeFrame) }
    }

    override fun registrySizes(): ClientRegistrySizes = ClientRegistrySizes(liveRequests = state.value.subscriptions.size)

    override fun authMarks(relays: Set<QuartzNormalizedRelayUrl>): Map<QuartzNormalizedRelayUrl, AuthMark> {
        val relayStates = state.value.relays
        return relays.associateWith { relay ->
            val relayState = relayStates[relay]
            AuthMark(
                successCount = relayState?.authSuccessCount ?: 0,
                failureCount = relayState?.authFailureCount ?: 0,
            )
        }
    }

    override suspend fun awaitAuthOutcome(
        relay: QuartzNormalizedRelayUrl,
        previousMark: AuthMark,
        settleTimeout: Duration,
    ): RelayAuthOutcome {
        val outcome =
            withTimeoutOrNull(settleTimeout) {
                state
                    .first { current ->
                        if (current.closed || current.authHandler == null) return@first true
                        val snapshot = current.authSnapshots[relay] ?: return@first false
                        snapshot.successCount > previousMark.successCount ||
                            (
                                !snapshot.inFlight &&
                                    (snapshot.failureCount > previousMark.failureCount || snapshot.currentChallengeFailed)
                            )
                    }.let { current ->
                        val snapshot = current.authSnapshots[relay]
                        when {
                            snapshot != null && snapshot.successCount > previousMark.successCount -> RelayAuthOutcome.AUTHENTICATED
                            else -> RelayAuthOutcome.FAILED
                        }
                    }
            }
        return outcome ?: RelayAuthOutcome.TIMED_OUT
    }

    override fun setAuthHandler(handler: NostrAuthHandler?) {
        val challengesToAuthenticate = mutableListOf<Pair<QuartzNormalizedRelayUrl, String>>()
        state.update { current ->
            challengesToAuthenticate.clear()
            if (handler != null && !current.closed) {
                current.relays.forEach { (relay, relayState) ->
                    val challenge = relayState.challenge
                    if (relayState.isOpen && challenge != null && !relayState.authInFlight && relayState.authSuccessCount == 0) {
                        challengesToAuthenticate += relay to challenge
                    }
                }
            }
            current.copy(authHandler = handler)
        }
        challengesToAuthenticate.forEach { (relay, challenge) ->
            triggerAuth(relay, challenge)
        }
    }

    override suspend fun publishAndCollect(
        event: SignedNostrEvent,
        relays: Set<QuartzNormalizedRelayUrl>,
        timeout: Duration,
    ): Map<QuartzNormalizedRelayUrl, RelayPublishResult> {
        if (relays.isEmpty()) return emptyMap()
        val wireFrame = encodeEventMessage(event)
        return coroutineScope {
            relays
                .map { relay ->
                    async {
                        relay to publishSingle(relay, event.id, wireFrame, timeout)
                    }
                }.awaitAll()
                .toMap()
        }
    }

    override fun close() {
        val sockets = mutableListOf<RelayWebSocket>()
        val jobs = mutableListOf<Job>()
        val waiters = mutableListOf<PublishWaiter>()
        state.update { current ->
            if (current.closed) return@update current
            sockets.clear()
            jobs.clear()
            waiters.clear()
            current.relays.values.mapNotNullTo(sockets) { it.socket }
            jobs += current.authJobs.values
            jobs += current.retryJobs.values
            current.publishWaiters.values.forEach { waiters += it }
            current.copy(
                closed = true,
                subscriptions = emptyMap(),
                relays = emptyMap(),
                authHandler = null,
                publishWaiters = emptyMap(),
                authJobs = emptyMap(),
                retryJobs = emptyMap(),
            )
        }
        jobs.forEach { it.cancel() }
        waiters.forEach { it.result.complete(RelayPublishResult(false, "Client closed")) }
        sockets.forEach { it.disconnect() }
    }

    private suspend fun publishSingle(
        relay: QuartzNormalizedRelayUrl,
        eventId: String,
        wireFrame: String,
        timeout: Duration,
    ): RelayPublishResult {
        val waiter = PublishWaiter(relay = relay, eventId = eventId, result = CompletableDeferred())
        var sendNow: RelayWebSocket? = null
        var alreadyClosed = false
        state.update { current ->
            sendNow = null
            alreadyClosed = current.closed
            if (current.closed) return@update current
            val key = relay to eventId
            val updatedWaiters = current.publishWaiters + (key to (current.publishWaiters[key].orEmpty() + waiter))
            val relayState = current.relays[relay] ?: RelayState()
            val updatedRelay =
                if (relayState.isOpen && relayState.socket != null) {
                    sendNow = relayState.socket
                    relayState
                } else {
                    relayState.copy(pendingPublishes = relayState.pendingPublishes + (eventId to wireFrame))
                }
            current.copy(
                relays = current.relays + (relay to updatedRelay),
                publishWaiters = updatedWaiters,
            )
        }
        if (alreadyClosed) return RelayPublishResult(false, "Client closed")
        var socket = sendNow
        var needsReconnect = socket == null
        var attempts = 0
        while (socket != null) {
            if (socket.send(wireFrame)) break
            val failedSocket = socket
            var closedDuringRetry = false
            var nextSocket: RelayWebSocket? = null
            var shouldReconnect = false
            state.update { current ->
                nextSocket = null
                shouldReconnect = false
                closedDuringRetry = current.closed
                if (current.closed) return@update current
                val key = relay to eventId
                if (current.publishWaiters[key]?.any { it === waiter } != true) return@update current
                val relayState = current.relays[relay] ?: return@update current
                val replacement = relayState.socket
                if (replacement !== failedSocket && relayState.isOpen && replacement != null && attempts < MAX_PUBLISH_RETRIES) {
                    nextSocket = replacement
                    current
                } else {
                    shouldReconnect = true
                    current.copy(
                        relays =
                            current.relays + (
                                relay to relayState.copy(pendingPublishes = relayState.pendingPublishes + (eventId to wireFrame))
                            ),
                    )
                }
            }
            if (closedDuringRetry) return RelayPublishResult(false, "Client closed")
            needsReconnect = shouldReconnect
            socket = nextSocket
            attempts++
        }
        if (needsReconnect) {
            ensureConnected(relay)
        }
        return try {
            withTimeoutOrNull(timeout) { waiter.result.await() }
                ?: RelayPublishResult(false, "Timed out waiting for relay OK")
        } finally {
            state.update { current ->
                val key = relay to eventId
                val remaining = current.publishWaiters[key].orEmpty().filterNot { it === waiter }
                val nextWaiters =
                    if (remaining.isEmpty()) {
                        current.publishWaiters - key
                    } else {
                        current.publishWaiters + (key to remaining)
                    }
                val relayState = current.relays[relay]
                val nextRelays =
                    if (remaining.isEmpty() && relayState != null && eventId in relayState.pendingPublishes) {
                        current.relays + (relay to relayState.copy(pendingPublishes = relayState.pendingPublishes - eventId))
                    } else {
                        current.relays
                    }
                current.copy(publishWaiters = nextWaiters, relays = nextRelays)
            }
        }
    }

    private fun ensureConnected(relay: QuartzNormalizedRelayUrl) {
        var reservedGeneration: Long? = null
        state.update { current ->
            reservedGeneration = null
            if (current.closed) return@update current
            val existing = current.relays[relay] ?: RelayState()
            if (existing.isConnecting && existing.socket == null) {
                return@update current
            }
            if (existing.socket != null && !existing.socket.needsReconnect()) {
                return@update current
            }
            val nextGeneration = existing.generation + 1L
            reservedGeneration = nextGeneration
            current.copy(
                relays =
                    current.relays + (
                        relay to
                            existing.copy(
                                socket = null,
                                generation = nextGeneration,
                                isOpen = false,
                                isConnecting = true,
                                challenge = null,
                                authInFlight = false,
                                currentChallengeFailed = false,
                                pendingAuthEventIds = emptySet(),
                            )
                    ),
            )
        }
        val generation = reservedGeneration ?: return
        val newSocket =
            try {
                websocketFactory.build(relay, RelayListener(relay, generation))
            } catch (t: Throwable) {
                state.update { current ->
                    val latest = current.relays[relay] ?: return@update current
                    if (latest.generation != generation || latest.socket != null) return@update current
                    current.copy(relays = current.relays + (relay to latest.copy(isConnecting = false)))
                }
                throw t
            }
        var installed = false
        state.update { current ->
            installed = false
            val latest = current.relays[relay] ?: return@update current
            if (current.closed || latest.generation != generation) return@update current
            installed = true
            current.copy(relays = current.relays + (relay to latest.copy(socket = newSocket)))
        }
        if (installed) {
            newSocket.connect()
        } else {
            newSocket.disconnect()
        }
    }

    private fun triggerAuth(
        relay: QuartzNormalizedRelayUrl,
        challenge: String,
    ) {
        var handler: NostrAuthHandler? = null
        var generation = 0L
        var shouldStart = false
        state.update { current ->
            shouldStart = false
            handler = current.authHandler
            val relayState = current.relays[relay]
            if (current.closed || handler == null || relayState == null || !relayState.isOpen) {
                return@update current
            }
            generation = relayState.generation
            shouldStart = true
            val snapshot =
                AuthWaitSnapshot(
                    successCount = relayState.authSuccessCount,
                    failureCount = relayState.authFailureCount,
                    inFlight = true,
                    currentChallengeFailed = false,
                )
            current.copy(
                relays =
                    current.relays + (
                        relay to
                            relayState.copy(
                                challenge = challenge,
                                authInFlight = true,
                                currentChallengeFailed = false,
                            )
                    ),
                authSnapshots = current.authSnapshots + (relay to snapshot),
            )
        }
        if (!shouldStart) return
        val authHandler = requireNotNull(handler)
        val job =
            parentScope.launch {
                val signed =
                    try {
                        authHandler(relay, challenge, false)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        null
                    }
                if (signed == null) {
                    recordAuthFailure(relay, generation)
                    return@launch
                }
                var socketToSend: RelayWebSocket? = null
                state.update { current ->
                    socketToSend = null
                    val relayState = current.relays[relay] ?: return@update current
                    if (current.closed || relayState.generation != generation || !relayState.isOpen) {
                        return@update current
                    }
                    socketToSend = relayState.socket
                    current.copy(
                        relays =
                            current.relays + (
                                relay to relayState.copy(pendingAuthEventIds = relayState.pendingAuthEventIds + signed.id)
                            ),
                    )
                }
                val sent = socketToSend?.send(encodeAuthMessage(signed)) == true
                if (!sent) {
                    recordAuthFailure(relay, generation, removeAuthId = signed.id)
                }
            }
        var oldJob: Job? = null
        state.update { current ->
            oldJob = current.authJobs[relay]
            if (current.closed) {
                current
            } else {
                current.copy(authJobs = current.authJobs + (relay to job))
            }
        }
        oldJob?.cancel()
    }

    private fun recordAuthFailure(
        relay: QuartzNormalizedRelayUrl,
        generation: Long,
        removeAuthId: String? = null,
    ) {
        state.update { current ->
            val relayState = current.relays[relay] ?: return@update current
            if (relayState.generation != generation) return@update current
            val nextFailures = relayState.authFailureCount + 1
            val nextIds = if (removeAuthId != null) relayState.pendingAuthEventIds - removeAuthId else relayState.pendingAuthEventIds
            current.copy(
                relays =
                    current.relays + (
                        relay to
                            relayState.copy(
                                authInFlight = false,
                                currentChallengeFailed = true,
                                authFailureCount = nextFailures,
                                pendingAuthEventIds = nextIds,
                            )
                    ),
                authSnapshots =
                    current.authSnapshots + (
                        relay to
                            AuthWaitSnapshot(
                                successCount = relayState.authSuccessCount,
                                failureCount = nextFailures,
                                inFlight = false,
                                currentChallengeFailed = true,
                            )
                    ),
            )
        }
    }

    private fun scheduleSubscriptionRetryAfterAuth(
        relay: QuartzNormalizedRelayUrl,
        subId: String,
        sentAuthMark: AuthMark,
        closedMessage: String,
    ) {
        val job =
            parentScope.launch(start = CoroutineStart.LAZY) {
                val key = relay to subId
                try {
                    val outcome = awaitAuthOutcome(relay, sentAuthMark, settleTimeout = 15.seconds)
                    val initial = state.value
                    val entry = initial.subscriptions[subId] ?: return@launch
                    val filters = entry.filtersByRelay[relay] ?: return@launch
                    val expectedGeneration = initial.relays[relay]?.generation
                    if (outcome == RelayAuthOutcome.AUTHENTICATED && expectedGeneration != null) {
                        var socketToSend: RelayWebSocket? = null
                        var shouldNotifyClosed = false
                        state.update { latest ->
                            socketToSend = null
                            shouldNotifyClosed = false
                            if (!isActive || latest.closed || latest.retryJobs[key] !== coroutineContext[Job]) {
                                return@update latest
                            }
                            val latestEntry = latest.subscriptions[subId]
                            if (latestEntry !== entry || relay !in latestEntry.filtersByRelay) return@update latest
                            val latestRelay = latest.relays[relay]
                            if (latestRelay == null || !latestRelay.isOpen || latestRelay.socket == null) {
                                shouldNotifyClosed = true
                                return@update latest
                            }
                            if (latestRelay.generation != expectedGeneration) {
                                return@update latest
                            }
                            socketToSend = latestRelay.socket
                            latest.copy(
                                relays =
                                    latest.relays + (
                                        relay to
                                            latestRelay.copy(
                                                sentSubAuthMarks =
                                                    latestRelay.sentSubAuthMarks + (
                                                        subId to AuthMark(latestRelay.authSuccessCount, latestRelay.authFailureCount)
                                                    ),
                                            )
                                    ),
                            )
                        }
                        val socket = socketToSend
                        if (socket != null) {
                            if (
                                socket.send(encodeReqMessage(subId, filters)) &&
                                (subId !in state.value.subscriptions || state.value.closed)
                            ) {
                                socket.send(encodeCloseMessage(subId))
                            }
                        } else if (shouldNotifyClosed) {
                            entry.listener.onClosed(relay, closedMessage)
                        }
                    } else if (isActive && !initial.closed && subId in initial.subscriptions) {
                        entry.listener.onClosed(relay, closedMessage)
                    }
                } finally {
                    val self = coroutineContext[Job]
                    state.update { latest ->
                        if (latest.retryJobs[key] === self) {
                            latest.copy(retryJobs = latest.retryJobs - key)
                        } else {
                            latest
                        }
                    }
                }
            }
        var previous: Job? = null
        var registered = false
        state.update { current ->
            val key = relay to subId
            previous = current.retryJobs[key]
            registered = !current.closed && subId in current.subscriptions
            if (!registered) {
                current
            } else {
                current.copy(retryJobs = current.retryJobs + (key to job))
            }
        }
        previous?.cancel()
        if (registered) {
            job.start()
        } else {
            job.cancel()
        }
    }

    private inner class RelayListener(
        private val relay: QuartzNormalizedRelayUrl,
        private val generation: Long,
    ) : RelayWebSocketListener {
        override fun onOpen() {
            var socket: RelayWebSocket? = null
            val reqFrames = mutableListOf<String>()
            val publishFrames = mutableListOf<String>()
            state.update { current ->
                socket = null
                reqFrames.clear()
                publishFrames.clear()
                val relayState = current.relays[relay] ?: return@update current
                if (current.closed || relayState.generation != generation) return@update current
                socket = relayState.socket
                val updatedMarks = relayState.sentSubAuthMarks.toMutableMap()
                current.subscriptions.values.forEach { entry ->
                    val filters = entry.filtersByRelay[relay] ?: return@forEach
                    updatedMarks[entry.subId] = AuthMark(relayState.authSuccessCount, relayState.authFailureCount)
                    reqFrames += encodeReqMessage(entry.subId, filters)
                }
                publishFrames += relayState.pendingPublishes.values
                current.copy(
                    relays =
                        current.relays + (
                            relay to
                                relayState.copy(
                                    isOpen = true,
                                    isConnecting = false,
                                    sentSubAuthMarks = updatedMarks,
                                    pendingPublishes = emptyMap(),
                                )
                        ),
                )
            }
            val openSocket = socket ?: return
            reqFrames.forEach(openSocket::send)
            publishFrames.forEach(openSocket::send)
        }

        override suspend fun onMessage(text: String) {
            val message = parseRelayMessage(text) ?: return
            val current = state.value
            val relayState = current.relays[relay] ?: return
            if (current.closed || relayState.generation != generation) return
            when (message) {
                is RelayMessage.EventMessage -> {
                    val entry = current.subscriptions[message.subId] ?: return
                    if (relay in entry.filtersByRelay) {
                        entry.listener.onEvent(message.event, relay)
                    }
                }

                is RelayMessage.EoseMessage -> {
                    val entry = current.subscriptions[message.subId] ?: return
                    if (relay in entry.filtersByRelay) {
                        entry.listener.onEose(relay)
                    }
                }

                is RelayMessage.ClosedMessage -> {
                    val entry = current.subscriptions[message.subId] ?: return
                    if (relay !in entry.filtersByRelay) return
                    val sentMark = relayState.sentSubAuthMarks[message.subId] ?: AuthMark()
                    val prefix = NostrMessagePrefix.parse(message.message)
                    val canRetryAuth = prefix == NostrMessagePrefix.AUTH_REQUIRED && current.authHandler != null
                    if (canRetryAuth) {
                        scheduleSubscriptionRetryAfterAuth(relay, message.subId, sentMark, message.message)
                    } else {
                        entry.listener.onClosed(relay, message.message)
                    }
                }

                is RelayMessage.OkMessage -> {
                    handleOkMessage(message)
                }

                is RelayMessage.AuthMessage -> {
                    state.update { latest ->
                        val latestRelay = latest.relays[relay] ?: return@update latest
                        if (latestRelay.generation != generation) return@update latest
                        latest.copy(relays = latest.relays + (relay to latestRelay.copy(challenge = message.challenge)))
                    }
                    triggerAuth(relay, message.challenge)
                }

                is RelayMessage.NoticeMessage -> {
                }
            }
        }

        private fun handleOkMessage(message: RelayMessage.OkMessage) {
            var resolvedWaiters = emptyList<PublishWaiter>()
            state.update { current ->
                resolvedWaiters = emptyList()
                val relayState = current.relays[relay] ?: return@update current
                if (relayState.generation != generation) return@update current
                if (message.eventId in relayState.pendingAuthEventIds) {
                    val nextIds = relayState.pendingAuthEventIds - message.eventId
                    val nextSuccess = if (message.accepted) relayState.authSuccessCount + 1 else relayState.authSuccessCount
                    val nextFailure = if (!message.accepted) relayState.authFailureCount + 1 else relayState.authFailureCount
                    val snapshot =
                        AuthWaitSnapshot(
                            successCount = nextSuccess,
                            failureCount = nextFailure,
                            inFlight = false,
                            currentChallengeFailed = !message.accepted,
                        )
                    return@update current.copy(
                        relays =
                            current.relays + (
                                relay to
                                    relayState.copy(
                                        authInFlight = false,
                                        currentChallengeFailed = !message.accepted,
                                        authSuccessCount = nextSuccess,
                                        authFailureCount = nextFailure,
                                        pendingAuthEventIds = nextIds,
                                    )
                            ),
                        authSnapshots = current.authSnapshots + (relay to snapshot),
                    )
                }
                val key = relay to message.eventId
                resolvedWaiters = current.publishWaiters[key].orEmpty()
                if (resolvedWaiters.isEmpty()) return@update current
                current.copy(publishWaiters = current.publishWaiters - key)
            }
            val publishResult = RelayPublishResult(accepted = message.accepted, message = message.message)
            resolvedWaiters.forEach { it.result.complete(publishResult) }
        }

        override fun onClosed(
            code: Int,
            reason: String,
        ) {
            handleDisconnect(reason.ifBlank { "Connection closed ($code)" })
        }

        override fun onFailure(error: Throwable) {
            handleDisconnect(error.message ?: "Relay connection failed")
        }

        private fun handleDisconnect(reason: String) {
            val failedWaiters = mutableListOf<PublishWaiter>()
            var authJob: Job? = null
            state.update { current ->
                failedWaiters.clear()
                authJob = null
                val relayState = current.relays[relay] ?: return@update current
                if (relayState.generation != generation) return@update current
                authJob = current.authJobs[relay]
                val nextWaiters = current.publishWaiters.toMutableMap()
                val keysToRemove = nextWaiters.keys.filter { it.first == relay }
                keysToRemove.forEach { key ->
                    nextWaiters.remove(key)?.let { failedWaiters += it }
                }
                val nextFailures = if (relayState.authInFlight) relayState.authFailureCount + 1 else relayState.authFailureCount
                current.copy(
                    relays =
                        current.relays + (
                            relay to
                                relayState.copy(
                                    socket = null,
                                    isOpen = false,
                                    isConnecting = false,
                                    challenge = null,
                                    authInFlight = false,
                                    currentChallengeFailed = false,
                                    authFailureCount = nextFailures,
                                    pendingAuthEventIds = emptySet(),
                                    pendingPublishes = emptyMap(),
                                )
                        ),
                    authSnapshots =
                        if (relayState.authInFlight) {
                            current.authSnapshots + (
                                relay to
                                    AuthWaitSnapshot(
                                        successCount = relayState.authSuccessCount,
                                        failureCount = nextFailures,
                                        inFlight = false,
                                        currentChallengeFailed = false,
                                    )
                            )
                        } else {
                            current.authSnapshots
                        },
                    publishWaiters = nextWaiters,
                    authJobs = current.authJobs - relay,
                )
            }
            authJob?.cancel()
            failedWaiters.forEach { it.result.complete(RelayPublishResult(false, reason)) }
        }
    }

    private companion object {
        const val MAX_PUBLISH_RETRIES = 3
    }
}

package dev.dimension.flare.feature.plugin.runtime

import dev.dimension.flare.feature.plugin.abi.PluginJsonV1
import dev.dimension.flare.feature.plugin.host.PluginCallTimeoutV1
import dev.dimension.flare.feature.plugin.host.PluginHostGateway
import dev.dimension.flare.feature.plugin.host.PluginHttpTransport
import dev.dimension.flare.feature.plugin.host.PluginInvocationContextV1
import dev.dimension.flare.feature.plugin.host.PluginInvocationScopeV1
import dev.dimension.flare.feature.plugin.host.PluginUrlPolicy
import dev.dimension.flare.feature.plugin.lifecycle.RunningPluginV1
import dev.dimension.flare.feature.plugin.storage.PluginStorageV1
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonElement
import okio.FileSystem
import kotlin.native.HiddenFromObjC

@HiddenFromObjC
public data class PluginRuntimeKeyV1 private constructor(
    val pluginId: String,
    val packageHash: String,
    val scope: PluginInvocationScopeV1,
    val identity: String,
    val accountEpoch: String? = null,
    val workerLane: String? = null,
    val workerSlot: Int = 0,
) {
    internal fun withWorker(
        lane: String,
        slot: Int,
    ): PluginRuntimeKeyV1 {
        require(lane.isNotBlank() && lane.length <= MAX_WORKER_LANE_LENGTH && lane.none(Char::isISOControl)) {
            "Invalid worker lane"
        }
        require(slot >= 0) { "Invalid worker slot" }
        return copy(workerLane = lane, workerSlot = slot)
    }

    internal fun baseAccountIdentity(): String = if (accountEpoch == null) identity else identity.removeSuffix("\u0000$accountEpoch")

    public companion object {
        public fun extension(
            pluginId: String,
            packageHash: String,
            accountId: String,
        ): PluginRuntimeKeyV1 = create(pluginId, packageHash, PluginInvocationScopeV1.Extension, accountId)

        public fun plugin(
            pluginId: String,
            packageHash: String,
        ): PluginRuntimeKeyV1 = create(pluginId, packageHash, PluginInvocationScopeV1.Plugin, pluginId)

        public fun detector(
            pluginId: String,
            packageHash: String,
            attemptId: String,
        ): PluginRuntimeKeyV1 = create(pluginId, packageHash, PluginInvocationScopeV1.Detector, attemptId)

        public fun login(
            pluginId: String,
            packageHash: String,
            flowId: String,
        ): PluginRuntimeKeyV1 = create(pluginId, packageHash, PluginInvocationScopeV1.Login, flowId)

        public fun account(
            pluginId: String,
            packageHash: String,
            origin: String,
            accountId: String,
            epoch: String? = null,
        ): PluginRuntimeKeyV1 =
            create(pluginId, packageHash, PluginInvocationScopeV1.Account, accountIdentity(origin, accountId, epoch), epoch)

        public fun guest(
            pluginId: String,
            packageHash: String,
            origin: String,
        ): PluginRuntimeKeyV1 = create(pluginId, packageHash, PluginInvocationScopeV1.Guest, origin)

        private fun create(
            pluginId: String,
            packageHash: String,
            scope: PluginInvocationScopeV1,
            identity: String,
            epoch: String? = null,
        ): PluginRuntimeKeyV1 {
            require(pluginId.isNotBlank() && HASH.matches(packageHash) && identity.isNotBlank() && identity.length <= 1_024) {
                "Invalid Runtime key"
            }
            return PluginRuntimeKeyV1(pluginId, packageHash, scope, identity, epoch)
        }
    }
}

public data class PluginRuntimeIssueV1(
    val pluginId: String,
    val code: String,
    val fatalFailures: Int,
    val paused: Boolean,
)

@HiddenFromObjC
public class PluginRuntimePool(
    fileSystem: FileSystem,
    private val transportFactory: () -> PluginHttpTransport,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val nowMillis: () -> Long = monotonicMillis(),
    private val storage: PluginStorageV1? = null,
) {
    private val mutex = Mutex()
    private val loader = PluginPackageScriptLoader(fileSystem, dispatcher)
    private val transport = lazy(transportFactory)
    private val gateway = lazy { PluginHostGateway(transport.value) }
    private val holders = mutableMapOf<PluginRuntimeKeyV1, Holder>()
    private val failures = mutableMapOf<String, MutableList<Long>>()
    private val paused = mutableSetOf<String>()
    private var closed = false
    private val mutableIssues = MutableStateFlow<Map<String, PluginRuntimeIssueV1>>(emptyMap())

    public val issues: StateFlow<Map<String, PluginRuntimeIssueV1>> = mutableIssues.asStateFlow()

    public constructor(
        fileSystem: FileSystem,
        transport: PluginHttpTransport,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
        nowMillis: () -> Long = monotonicMillis(),
    ) : this(fileSystem, { transport }, dispatcher, nowMillis)

    public suspend fun <Request, Response> invoke(
        plugin: RunningPluginV1,
        key: PluginRuntimeKeyV1,
        context: PluginInvocationContextV1,
        method: String,
        request: Request,
        requestSerializer: KSerializer<Request>,
        responseSerializer: KSerializer<Response>,
        timeout: PluginCallTimeoutV1 = PluginCallTimeoutV1.Normal,
        validate: (Response) -> Unit = {},
    ): Response =
        invokeTyped(
            plugin = plugin,
            key = key,
            context = context,
            method = method,
            request = request,
            requestSerializer = requestSerializer,
            responseSerializer = responseSerializer,
            timeout = timeout,
            validate = validate,
        )

    /** Invokes [method] across up to [maxWorkers] isolated worker slots for [lane], reusing the lowest idle slot lazily. */
    public suspend fun <Request, Response> invokeOnWorkerLane(
        plugin: RunningPluginV1,
        key: PluginRuntimeKeyV1,
        context: PluginInvocationContextV1,
        method: String,
        request: Request,
        requestSerializer: KSerializer<Request>,
        responseSerializer: KSerializer<Response>,
        lane: String = DEFAULT_WORKER_LANE,
        maxWorkers: Int = DEFAULT_MAX_WORKERS,
        timeout: PluginCallTimeoutV1 = PluginCallTimeoutV1.Normal,
        validate: (Response) -> Unit = {},
    ): Response =
        invokeTyped(
            plugin = plugin,
            key = key,
            context = context,
            method = method,
            request = request,
            requestSerializer = requestSerializer,
            responseSerializer = responseSerializer,
            lane = lane,
            maxWorkers = maxWorkers,
            timeout = timeout,
            validate = validate,
        )

    private suspend fun <Request, Response> invokeTyped(
        plugin: RunningPluginV1,
        key: PluginRuntimeKeyV1,
        context: PluginInvocationContextV1,
        method: String,
        request: Request,
        requestSerializer: KSerializer<Request>,
        responseSerializer: KSerializer<Response>,
        lane: String? = null,
        maxWorkers: Int = 1,
        timeout: PluginCallTimeoutV1 = PluginCallTimeoutV1.Normal,
        validate: (Response) -> Unit = {},
    ): Response {
        var decoded: Any? = null
        var decodedSet = false
        val value = PluginJsonV1.encodeToJsonElement(requestSerializer, request)
        invokeSession(plugin, key, context, method, value, lane, maxWorkers, timeout) { response ->
            val result = PluginJsonV1.decodeFromJsonElement(responseSerializer, response)
            validate(result)
            decoded = result
            decodedSet = true
        }
        check(decodedSet) { "Plugin response was not decoded" }
        @Suppress("UNCHECKED_CAST")
        return decoded as Response
    }

    public suspend fun invokeJson(
        plugin: RunningPluginV1,
        key: PluginRuntimeKeyV1,
        context: PluginInvocationContextV1,
        method: String,
        request: JsonElement,
        timeout: PluginCallTimeoutV1 = PluginCallTimeoutV1.Normal,
        validate: (JsonElement) -> Unit = {},
    ): JsonElement =
        invokeSession(
            plugin = plugin,
            key = key,
            context = context,
            method = method,
            request = request,
            timeout = timeout,
            validate = validate,
        )

    public suspend fun invokeJsonOnWorkerLane(
        plugin: RunningPluginV1,
        key: PluginRuntimeKeyV1,
        context: PluginInvocationContextV1,
        method: String,
        request: JsonElement,
        lane: String = DEFAULT_WORKER_LANE,
        maxWorkers: Int = DEFAULT_MAX_WORKERS,
        timeout: PluginCallTimeoutV1 = PluginCallTimeoutV1.Normal,
        validate: (JsonElement) -> Unit = {},
    ): JsonElement =
        invokeSession(
            plugin = plugin,
            key = key,
            context = context,
            method = method,
            request = request,
            lane = lane,
            maxWorkers = maxWorkers,
            timeout = timeout,
            validate = validate,
        )

    private suspend fun invokeSession(
        plugin: RunningPluginV1,
        key: PluginRuntimeKeyV1,
        context: PluginInvocationContextV1,
        method: String,
        request: JsonElement,
        lane: String? = null,
        maxWorkers: Int = 1,
        timeout: PluginCallTimeoutV1 = PluginCallTimeoutV1.Normal,
        validate: (JsonElement) -> Unit = {},
    ): JsonElement =
        plugin.session.invoke(method) {
            // Record only method and outcome; arguments, responses and exception text may contain credentials.
            plugin.diagnostic?.invoke(plugin, "$method: started")
            try {
                invokeCurrent(plugin, key, context, method, request, timeout, lane, maxWorkers, validate).also {
                    plugin.diagnostic?.invoke(plugin, "$method: completed")
                }
            } catch (error: Throwable) {
                plugin.diagnostic?.invoke(
                    plugin,
                    "$method: ${if (error is CancellationException) "cancelled" else "failed"}",
                )
                throw error
            }
        }

    private suspend fun invokeCurrent(
        plugin: RunningPluginV1,
        key: PluginRuntimeKeyV1,
        context: PluginInvocationContextV1,
        method: String,
        request: JsonElement,
        timeout: PluginCallTimeoutV1,
        lane: String? = null,
        maxWorkers: Int = 1,
        validate: (JsonElement) -> Unit,
    ): JsonElement {
        validateInvocation(plugin, key, context)
        if (lane != null) {
            require(key.workerLane == null && key.workerSlot == 0) { "Base runtime key must not specify a worker lane" }
            require(lane.isNotBlank() && lane.length <= MAX_WORKER_LANE_LENGTH && lane.none(Char::isISOControl)) {
                "Invalid worker lane"
            }
            require(maxWorkers in 1..MAX_WORKERS_LIMIT) { "Invalid maxWorkers" }
        }
        if (key.scope == PluginInvocationScopeV1.Detector || key.scope == PluginInvocationScopeV1.Extension ||
            method == "capabilities.accountCapabilities.negotiate"
        ) {
            return invokeTemporary(plugin, context, method, request, timeout, validate)
        }
        while (true) {
            currentCoroutineContext().ensureActive()
            val (selectedKey, holder, staleToClose) =
                mutex.withLock {
                    check(!closed) { "Plugin Runtime pool is closed" }
                    plugin.session.ensureActive()
                    if (plugin.installed.pluginId in paused) throw PluginRuntimePausedException(plugin.installed.pluginId)
                    val stale = evictStaleAccountEpochsLocked(key)
                    val targetKey =
                        if (lane != null) {
                            selectWorkerSlotKeyLocked(key, lane, maxWorkers)
                        } else {
                            key
                        }
                    val targetHolder = holders.getOrPut(targetKey) { Holder(createRuntime(plugin)) }.also { it.activeCalls++ }
                    Triple(targetKey, targetHolder, stale)
                }
            try {
                if (staleToClose.isNotEmpty()) {
                    withContext(NonCancellable) {
                        staleToClose.forEach { it.runtime.close() }
                    }
                }
                return holder.runtime.invoke(method, request, context, timeout, validate)
            } catch (error: PluginRuntimeFatalException) {
                withContext(NonCancellable) { handleFatal(plugin.installed.pluginId, selectedKey, holder, error) }
                val cause = error.cause ?: error
                if (cause is CancellationException && !error.countsTowardPause) throw cause
                if (error.retiredByCancellation) {
                    currentCoroutineContext().ensureActive()
                    continue
                }
                throw PluginRuntimeUnavailableException(plugin.installed.pluginId, cause)
            } finally {
                withContext(NonCancellable) { release(holder) }
            }
        }
    }

    internal suspend fun holderKeys(): Set<PluginRuntimeKeyV1> = mutex.withLock { holders.keys.toSet() }

    public suspend fun close(key: PluginRuntimeKeyV1) {
        val holder = mutex.withLock { holders.remove(key) }
        holder?.runtime?.close()
    }

    internal suspend fun retire(
        plugin: RunningPluginV1,
        protectInteractions: Boolean = false,
    ) {
        plugin.session.retire(protectInteractions)
        withContext(NonCancellable) {
            val retired =
                mutex.withLock {
                    holders.entries
                        .filter { it.key.pluginId == plugin.installed.pluginId }
                        .map { it.key to it.value }
                        .also { entries -> entries.forEach { holders.remove(it.first) } }
                }
            retired.forEach { it.second.runtime.close() }
            retry(plugin.installed.pluginId)
        }
    }

    /** Called by platform memory-pressure handlers. Active Runtimes remain alive. */
    public suspend fun closeIdle() {
        val idle =
            mutex.withLock {
                holders.entries
                    .filter { it.value.activeCalls == 0 }
                    .onEach { holders.remove(it.key) }
                    .map(Map.Entry<PluginRuntimeKeyV1, Holder>::value)
            }
        idle.forEach { it.runtime.close() }
    }

    public suspend fun retry(pluginId: String) {
        mutex.withLock {
            failures.remove(pluginId)
            paused.remove(pluginId)
            mutableIssues.value = mutableIssues.value - pluginId
        }
    }

    public suspend fun close() {
        val snapshot =
            mutex.withLock {
                if (closed) return
                closed = true
                holders.values.toList().also { holders.clear() }
            }
        snapshot.forEach { holder -> holder.runtime.close() }
        if (transport.isInitialized()) transport.value.close()
    }

    private suspend fun invokeTemporary(
        plugin: RunningPluginV1,
        context: PluginInvocationContextV1,
        method: String,
        request: JsonElement,
        timeout: PluginCallTimeoutV1,
        validate: (JsonElement) -> Unit,
    ): JsonElement {
        mutex.withLock {
            check(!closed) { "Plugin Runtime pool is closed" }
            if (plugin.installed.pluginId in paused) throw PluginRuntimePausedException(plugin.installed.pluginId)
        }
        val runtime = createRuntime(plugin)
        return try {
            runtime.invoke(method, request, context, timeout, validate)
        } catch (error: PluginRuntimeFatalException) {
            // Optional metadata negotiation must never pause the account's working runtime.
            if (method != "capabilities.accountCapabilities.negotiate") {
                withContext(NonCancellable) { recordFailure(plugin.installed.pluginId, error.countsTowardPause) }
            }
            val cause = error.cause ?: error
            if (cause is CancellationException && !error.countsTowardPause) throw cause
            throw PluginRuntimeUnavailableException(plugin.installed.pluginId, cause)
        } finally {
            withContext(NonCancellable) { runtime.close() }
        }
    }

    private fun createRuntime(plugin: RunningPluginV1): IsolatedPluginRuntime =
        IsolatedPluginRuntime(
            plugin,
            loader,
            gateway.value,
            dispatcher,
            storageAccess =
                storage?.access(plugin.installed.pluginId) {
                    plugin.session.ensureActive()
                },
        )

    private suspend fun handleFatal(
        pluginId: String,
        key: PluginRuntimeKeyV1,
        holder: Holder,
        error: PluginRuntimeFatalException,
    ) {
        mutex.withLock {
            if (holders[key] === holder) holders.remove(key)
        }
        recordFailure(pluginId, error.countsTowardPause)
    }

    private suspend fun recordFailure(
        pluginId: String,
        countsTowardPause: Boolean,
    ) {
        if (!countsTowardPause) return
        mutex.withLock {
            val now = nowMillis()
            val recent = failures.getOrPut(pluginId, ::mutableListOf)
            recent.removeAll { now - it > FAILURE_WINDOW_MILLIS }
            recent += now
            val isPaused = recent.size >= FAILURE_LIMIT
            if (isPaused) paused += pluginId
            mutableIssues.value =
                mutableIssues.value +
                (
                    pluginId to
                        PluginRuntimeIssueV1(
                            pluginId = pluginId,
                            code = if (isPaused) "runtime.paused" else "runtime.fatal",
                            fatalFailures = recent.size,
                            paused = isPaused,
                        )
                )
        }
    }

    private fun selectWorkerSlotKeyLocked(
        baseKey: PluginRuntimeKeyV1,
        lane: String,
        maxWorkers: Int,
    ): PluginRuntimeKeyV1 {
        var bestSlot = 0
        var bestCalls = Int.MAX_VALUE
        for (slot in 0 until maxWorkers) {
            val slotKey = baseKey.withWorker(lane, slot)
            val calls = holders[slotKey]?.activeCalls ?: 0
            if (calls < bestCalls) {
                bestCalls = calls
                bestSlot = slot
                if (calls == 0) break
            }
        }
        return baseKey.withWorker(lane, bestSlot)
    }

    private fun evictStaleAccountEpochsLocked(key: PluginRuntimeKeyV1): List<Holder> {
        if (key.scope != PluginInvocationScopeV1.Account) return emptyList()
        val baseIdentity = key.baseAccountIdentity()
        val staleKeys =
            holders.keys.filter { existing ->
                existing.pluginId == key.pluginId &&
                    existing.scope == PluginInvocationScopeV1.Account &&
                    existing.baseAccountIdentity() == baseIdentity &&
                    existing.accountEpoch != key.accountEpoch
            }
        if (staleKeys.isEmpty()) return emptyList()
        val idleToClose = mutableListOf<Holder>()
        for (staleKey in staleKeys) {
            val staleHolder = holders.remove(staleKey) ?: continue
            if (staleHolder.activeCalls == 0) {
                idleToClose += staleHolder
            } else {
                staleHolder.retired = true
            }
        }
        return idleToClose
    }

    private suspend fun release(holder: Holder) {
        val closeNow =
            mutex.withLock {
                holder.activeCalls--
                holder.retired && holder.activeCalls == 0
            }
        if (closeNow) holder.runtime.close()
    }

    private fun validateInvocation(
        plugin: RunningPluginV1,
        key: PluginRuntimeKeyV1,
        context: PluginInvocationContextV1,
    ) {
        require(key.pluginId == plugin.installed.pluginId && key.packageHash == plugin.installed.packageHash) {
            "Runtime key does not match plugin"
        }
        require(context.metadata.pluginId == key.pluginId && context.metadata.packageHash == key.packageHash) {
            "Invocation context does not match Runtime key"
        }
        require(context.metadata.scope == key.scope) { "Invocation scope does not match Runtime key" }
        require(
            (key.workerLane == null && key.workerSlot == 0) ||
                (
                    key.workerLane != null &&
                        key.workerLane.isNotBlank() &&
                        key.workerLane.length <= MAX_WORKER_LANE_LENGTH &&
                        key.workerLane.none(Char::isISOControl) &&
                        key.workerSlot >= 0
                ),
        ) {
            "Invalid worker lane key"
        }
        when (key.scope) {
            PluginInvocationScopeV1.Extension -> {
                require(key.identity == context.metadata.accountId && context.accountHttp != null) { "Extension Runtime key mismatch" }
            }

            PluginInvocationScopeV1.Account -> {
                require(
                    key.identity == accountIdentity(context.metadata.origin, requireNotNull(context.metadata.accountId), key.accountEpoch),
                ) { "Account Runtime key mismatch" }
            }

            PluginInvocationScopeV1.Guest -> {
                require(key.identity == context.metadata.origin) { "Guest Runtime key mismatch" }
            }

            PluginInvocationScopeV1.Plugin -> {
                require(key.identity == context.metadata.pluginId) { "Plugin Runtime key mismatch" }
            }

            PluginInvocationScopeV1.Detector,
            PluginInvocationScopeV1.Login,
            -> {
                return
            }
        }
    }

    private class Holder(
        val runtime: IsolatedPluginRuntime,
        var activeCalls: Int = 0,
        var retired: Boolean = false,
    )
}

@HiddenFromObjC
public class PluginRuntimePausedException(
    pluginId: String,
) : IllegalStateException("Plugin is paused for this process: $pluginId")

@HiddenFromObjC
public class PluginRuntimeUnavailableException(
    pluginId: String,
    cause: Throwable,
) : IllegalStateException("Plugin Runtime is unavailable: $pluginId", cause)

private fun monotonicMillis(): () -> Long {
    val origin =
        kotlin.time.TimeSource.Monotonic
            .markNow()
    return { origin.elapsedNow().inWholeMilliseconds }
}

private const val FAILURE_LIMIT = 3
private const val FAILURE_WINDOW_MILLIS = 60_000L
private const val DEFAULT_WORKER_LANE = "manga.pageImage"
private const val DEFAULT_MAX_WORKERS = 3
private const val MAX_WORKER_LANE_LENGTH = 128
private const val MAX_WORKERS_LIMIT = 64
private val HASH = Regex("[0-9a-f]{64}")

private fun accountIdentity(
    origin: String,
    accountId: String,
    epoch: String? = null,
): String {
    require(accountId.isNotBlank() && accountId.length <= 512) { "Invalid account ID" }
    return "${PluginUrlPolicy.requireOrigin(origin)}\u0000$accountId" + (epoch?.let { "\u0000$it" } ?: "")
}

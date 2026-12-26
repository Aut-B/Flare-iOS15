package dev.dimension.flare.feature.plugin.runtime

import dev.dimension.flare.feature.plugin.abi.DISABLE_DYNAMIC_CODE_PRELUDE
import dev.dimension.flare.feature.plugin.abi.PLUGIN_REGISTRATION_PRELUDE
import dev.dimension.flare.feature.plugin.abi.PluginJsonV1
import dev.dimension.flare.feature.plugin.host.PluginCallTimeoutV1
import dev.dimension.flare.feature.plugin.host.PluginHostGateway
import dev.dimension.flare.feature.plugin.host.PluginInvocationContextV1
import dev.dimension.flare.feature.plugin.host.PluginInvocationMetadataV1
import dev.dimension.flare.feature.plugin.host.PluginUrlPolicy
import dev.dimension.flare.feature.plugin.host.platformUuid
import dev.dimension.flare.feature.plugin.lifecycle.RunningPluginV1
import dev.dimension.flare.feature.plugin.manifest.PluginCatalogBundleV1
import dev.dimension.flare.feature.plugin.manifest.TIMELINE_PROCESS_BATCH_METHOD
import dev.dimension.flare.feature.plugin.manifest.requiredMethods
import dev.dimension.flare.feature.plugin.manifest.toUiText
import dev.dimension.flare.feature.plugin.storage.PluginStorageAccessV1
import dev.dimension.flare.feature.plugin.wire.PluginErrorCodeV1
import dev.dimension.flare.feature.plugin.wire.PluginErrorV1
import dev.dimension.flare.feature.plugin.wire.requireValid
import dev.dimension.flare.ui.model.UiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.native.HiddenFromObjC

internal class IsolatedPluginRuntime(
    private val plugin: RunningPluginV1,
    private val loader: PluginPackageScriptLoader,
    private val gateway: PluginHostGateway,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val storageAccess: PluginStorageAccessV1? = null,
    private val engineFactory: suspend (PluginHostCall) -> PluginJavaScriptEngine = { createPluginJavaScriptEngine(dispatcher, it) },
) {
    private val mutex = Mutex()
    private var engine: PluginJavaScriptEngine? = null
    private var retirement: Retirement = Retirement.None
    private val activeInvocation = MutableStateFlow<Invocation?>(null)

    suspend fun invoke(
        method: String,
        request: JsonElement,
        context: PluginInvocationContextV1,
        timeout: PluginCallTimeoutV1,
        validate: (JsonElement) -> Unit,
    ): JsonElement =
        withContext(dispatcher) {
            mutex.withLock {
                require(context.metadata.pluginId == plugin.installed.pluginId) { "Invocation plugin mismatch" }
                require(
                    context.metadata.platformId ==
                        plugin.installed.manifest.platform
                            ?.id
                            .orEmpty(),
                ) { "Invocation platform mismatch" }
                require(context.metadata.packageHash == plugin.installed.packageHash) { "Invocation package mismatch" }
                require(METHOD_PATH.matches(method)) { "Invalid plugin method" }
                require(method in plugin.installed.manifest.requiredMethods()) { "Plugin method is not declared" }
                require(
                    !method.startsWith("platformExtension.") ||
                        context.metadata.scope == dev.dimension.flare.feature.plugin.host.PluginInvocationScopeV1.Extension,
                ) {
                    "Platform extensions require an authorized account"
                }
                if (plugin.installed.manifest.apiVersion >= 2) context.accountHttp?.ensureActive()
                val requestJson = request.toString()
                val authentication = method == "capabilities.accountHttp.authenticate"
                require(
                    !(authentication || method == "capabilities.accountCapabilities.negotiate") ||
                        (
                            context.metadata.scope == dev.dimension.flare.feature.plugin.host.PluginInvocationScopeV1.Account &&
                                context.metadata.credentialAvailable
                        ),
                ) { "Account authentication requires an account context" }
                val requestLimit = if (authentication) MAX_AUTHENTICATION_REQUEST_BYTES else MAX_INVOCATION_REQUEST_BYTES
                require(requestJson.encodeToByteArray().size <= requestLimit) {
                    "Plugin request is too large"
                }
                if (retirement != Retirement.None) {
                    throw PluginRuntimeFatalException(
                        cause = IllegalStateException("Runtime generation is retired"),
                        countsTowardPause = false,
                        retiredByCancellation = retirement == Retirement.Cancelled,
                    )
                }
                val invocationJob = currentCoroutineContext()[Job]
                try {
                    val runtime = engine ?: createRuntime().also { engine = it }
                    val contextJson = PluginJsonV1.encodeToString(PluginInvocationMetadataV1.serializer(), context.metadata)
                    val result =
                        withTimeout(timeout.millis) {
                            coroutineScope {
                                val storage =
                                    if (method ==
                                        TIMELINE_PROCESS_BATCH_METHOD
                                    ) {
                                        storageAccess?.forTimelineProcessor()
                                    } else {
                                        storageAccess
                                    }
                                val invocation = Invocation(platformUuid(), context, timeout.millis, this, storage)
                                activeInvocation.value = invocation
                                runtime.evaluate(
                                    "globalThis.__flareInvokeV1(${JsonPrimitive(invocation.id)}," +
                                        "${JsonPrimitive(method)},$requestJson,$contextJson)",
                                    "flare-invocation.js",
                                    awaitResult = true,
                                )
                            }
                        }
                    require(result.encodeToByteArray().size <= MAX_INVOCATION_RESPONSE_BYTES) { "Plugin response is too large" }
                    val value = decodeResult(result, plugin, context)
                    if (plugin.installed.manifest.apiVersion >= 2) context.accountHttp?.ensureActive()
                    validate(value)
                    value
                } catch (error: PluginCallException) {
                    throw error
                } catch (error: PluginRuntimeFatalException) {
                    throw error
                } catch (error: Throwable) {
                    val cancellation =
                        try {
                            invocationJob?.ensureActive()
                            null
                        } catch (cancelled: CancellationException) {
                            cancelled
                        }
                    val benignCancellation =
                        cancellation != null ||
                            (error is CancellationException && error !is TimeoutCancellationException)
                    retirement = if (benignCancellation) Retirement.Cancelled else Retirement.Fatal
                    closeLocked()
                    throw PluginRuntimeFatalException(
                        cause = cancellation ?: error,
                        countsTowardPause =
                            !benignCancellation &&
                                error !is PluginJavaScriptUnavailableException,
                    )
                } finally {
                    activeInvocation.value = null
                }
            }
        }

    suspend fun close() {
        withContext(dispatcher) { mutex.withLock { closeLocked() } }
    }

    private suspend fun createRuntime(): PluginJavaScriptEngine {
        val runtime =
            engineFactory { invocationId, operation, arguments ->
                val invocation = activeInvocation.value
                check(invocation != null && invocation.id == invocationId) { "Host API called outside its invocation" }
                invocation.scope
                    .async {
                        // A catchable Host error must not cancel the invocation's coroutine scope.
                        runCatching {
                            if (invocation.context.accountHttp != null && operation in setOf("http.request", "account.http.request")) {
                                require(invocation.httpCalls.updateAndGet { it + 1 } <= 64) { "Extension HTTP request limit reached" }
                            }
                            gateway.call(
                                operation,
                                arguments,
                                invocation.context,
                                invocation.timeoutMillis,
                                plugin.installed.manifest.apiVersion,
                                invocation.storage,
                            )
                        }
                    }.await()
                    .getOrThrow()
            }
        try {
            val source = loader.load(plugin)
            withTimeout(INITIALIZATION_TIMEOUT_MILLIS) {
                check(
                    runtime.evaluate(
                        RUNTIME_PRELUDE + DISABLE_DYNAMIC_CODE_PRELUDE + source +
                            "\n;String(globalThis.__flareValidateRegistrationV1())",
                        "plugin.js",
                    ) == "true",
                )
            }
            return runtime
        } catch (error: Throwable) {
            runtime.close()
            throw error
        }
    }

    private fun closeLocked() {
        activeInvocation.value = null
        engine?.close()
        engine = null
    }

    private enum class Retirement {
        None,
        Cancelled,
        Fatal,
    }

    private class Invocation(
        val id: String,
        val context: PluginInvocationContextV1,
        val timeoutMillis: Long,
        val scope: CoroutineScope,
        val storage: PluginStorageAccessV1?,
    ) {
        val httpCalls = MutableStateFlow(0)
    }
}

@HiddenFromObjC
public class PluginCallException(
    public val error: PluginErrorV1,
    resolvedMessage: String? = null,
) : IllegalStateException(resolvedMessage ?: error.message.value ?: error.message.fallback ?: error.code.name)

internal class PluginRuntimeFatalException(
    cause: Throwable,
    val countsTowardPause: Boolean,
    val retiredByCancellation: Boolean = false,
) : IllegalStateException("Plugin Runtime failed", cause)

private fun decodeResult(
    value: String,
    plugin: RunningPluginV1,
    context: PluginInvocationContextV1,
): JsonElement {
    val objectValue = PluginJsonV1.parseToJsonElement(value).jsonObject
    return when (objectValue["ok"]?.jsonPrimitive?.booleanOrNull) {
        true -> {
            requireNotNull(objectValue["value"]) { "Plugin returned undefined" }
        }

        false -> {
            objectValue["fatal"]?.jsonPrimitive?.content?.let { throw PluginJavaScriptException(it) }
            val error = PluginJsonV1.decodeFromJsonElement(PluginErrorV1.serializer(), requireNotNull(objectValue["error"]))
            error.requireValid()
            if (error.code == PluginErrorCodeV1.ChallengeRequired) {
                val approvedChallengeOrigins =
                    setOfNotNull(context.metadata.origin.takeIf(String::isNotEmpty)) +
                        plugin.installed.manifest.permissions.authOrigins
                PluginUrlPolicy.requireRequestUrl(requireNotNull(error.challenge).url, approvedChallengeOrigins)
            }
            val message =
                error.message.value
                    ?: PluginCatalogBundleV1(
                        pluginId = plugin.installed.pluginId,
                        defaultLocale = plugin.installed.manifest.defaultLocale,
                        catalogs = plugin.installed.catalogs,
                    ).resolve(
                        error.message.toUiText(plugin.installed.pluginId) as UiText.ExternalRef,
                        context.metadata.locale,
                    )
            throw PluginCallException(error, message)
        }

        null -> {
            error("Invalid plugin result envelope")
        }
    }
}

private const val INITIALIZATION_TIMEOUT_MILLIS = 2_000L
internal const val MAX_INVOCATION_REQUEST_BYTES = 1024 * 1_024
private const val MAX_AUTHENTICATION_REQUEST_BYTES = 5 * 1_024 * 1_024
private const val MAX_INVOCATION_RESPONSE_BYTES = 5 * 1_024 * 1_024
private val METHOD_PATH = Regex("[A-Za-z][A-Za-z0-9_-]*(?:\\.[A-Za-z][A-Za-z0-9_-]*)+")

internal val RUNTIME_PRELUDE =
    PLUGIN_REGISTRATION_PRELUDE +
        """
        (() => {
          const parse = JSON.parse.bind(JSON);
          const stringify = JSON.stringify.bind(JSON);
          const freeze = Object.freeze.bind(Object);
          const keys = Object.keys.bind(Object);
          const isArray = Array.isArray.bind(Array);
          const owns = Function.call.bind(Object.prototype.hasOwnProperty);
          const then = Function.call.bind(Promise.prototype.then);
          const all = Promise.all.bind(Promise);
          const push = Function.call.bind(Array.prototype.push);
          const slice = Function.call.bind(Array.prototype.slice);
          const nativeHostCall = globalThis.__flareHostCallV1;
          const ignore = () => {};
          let invocation;
          const deepFreeze = (value, seen = new Set()) => {
            if (value === null || (typeof value !== "object" && typeof value !== "function") || seen.has(value)) return value;
            seen.add(value);
            for (const key of keys(value)) deepFreeze(value[key], seen);
            return freeze(value);
          };
          const hostCall = (operation, value = {}) => {
            const call = invocation;
            const task = (async () => {
              if (!call || call.closed) throw new Error("Host API called outside an invocation");
              // Register this task before starting native Host work.
              await undefined;
              const envelope = parse(await nativeHostCall(call.id, operation, stringify(value)));
              if (!envelope || envelope.ok !== true) {
                const error = new Error(envelope?.error?.message || "Host operation failed");
                error.code = envelope?.error?.code || "host.unavailable";
                throw error;
              }
              return envelope.value;
            })();
            if (call && !call.closed) push(call.pending, then(task, ignore, ignore));
            return task;
          };
          const facade = {
            http: { request: request => hostCall("http.request", request) },
            account: { http: { request: request => hostCall("account.http.request", request) } },
            storage: { open: namespace => Object.freeze({
              read: keys => hostCall("storage.read", { namespace, keys }),
              write: (changes, options) => {
                stringify(changes.set || {}, (_, value) => {
                  if (value === undefined || ["function", "symbol", "bigint"].includes(typeof value) || (typeof value === "number" && !Number.isFinite(value))) {
                    throw new TypeError("Storage values must be JSON values with finite numbers");
                  }
                  return value;
                });
                return hostCall("storage.write", { namespace, changes, expectedRevision: options?.expectedRevision });
              },
            }) },
            credential: {
              read: options => hostCall("credential.read", options ? { withRevision: options.withRevision } : {}),
              replace: (value, options) => hostCall("credential.replace", { value, expectedRevision: options?.expectedRevision }),
            },
            crypto: {
              randomHex: size => hostCall("crypto.randomHex", { size }),
              uuid: () => hostCall("crypto.uuid"),
              sha256: value => hostCall("crypto.sha256", { value }),
              md5: value => hostCall("crypto.md5", { value }),
            },
            html: {
              extract: request => hostCall("html.extract", request),
              query: request => {
                const payload =
                  request && typeof request === "object" && !isArray(request)
                    ? {
                        html: request.html,
                        baseUrl: request.baseUrl,
                        spec: {
                          items: {
                            selector: request.selector,
                            all: true,
                            limit: request.limit,
                            fields: request.fields,
                          },
                        },
                      }
                    : request;
                return then(hostCall("html.extract", payload), res => res.items);
              },
              decodeEntities: value => hostCall("html.decodeEntities", { value }),
            },
            locale: { current: () => hostCall("locale.current") },
            error: value => {
              const error = new Error(value?.message?.value || value?.message?.fallback || value?.code || "Plugin error");
              Object.defineProperty(error, "__flarePluginErrorV1", { value, enumerable: false });
              return error;
            },
          };
          Object.defineProperty(globalThis, "flare", { configurable: false, writable: false, value: deepFreeze(facade) });
          Object.defineProperty(globalThis, "__flareInvokeV1", {
            configurable: false,
            writable: false,
            async value(invocationId, method, request, context) {
              const call = { id: invocationId, pending: [], closed: false };
              invocation = call;
              try {
                let owner = globalThis.__flareReadRegistrationV1();
                const parts = method.split(".");
                for (let index = 0; index < parts.length - 1; index++) {
                  if (!owns(owner, parts[index])) throw new Error(`Missing plugin method ${'$'}{method}`);
                  owner = owner?.[parts[index]];
                }
                if (!owns(owner, parts[parts.length - 1])) throw new Error(`Missing plugin method ${'$'}{method}`);
                const fn = owner?.[parts[parts.length - 1]];
                if (typeof fn !== "function") throw new Error(`Missing plugin method ${'$'}{method}`);
                const value = await fn.call(owner, deepFreeze(request), deepFreeze(context));
                if (value === undefined) throw new Error(`Plugin method ${'$'}{method} returned undefined`);
                return stringify({ ok: true, value });
              } catch (error) {
                if (error?.__flarePluginErrorV1 !== undefined) {
                  return stringify({ ok: false, error: error.__flarePluginErrorV1 });
                }
                if (typeof error?.code === "string" && error.code.startsWith("storage.")) {
                  return stringify({ ok: false, error: {
                    code: ["storage.invalid", "storage.conflict", "storage.quota"].includes(error.code) ? "Validation" : "Remote",
                    message: { value: error.message || "Storage operation failed" }, remoteCode: error.code,
                  } });
                }
                return stringify({ ok: false, fatal: String(error?.stack || error).slice(0, 4096) });
              } finally {
                try {
                  let completed = 0;
                  while (completed < call.pending.length) {
                    const pending = slice(call.pending, completed);
                    completed = call.pending.length;
                    await all(pending);
                  }
                } finally {
                  call.closed = true;
                  if (invocation === call) invocation = undefined;
                }
              }
            },
          });
        })();
        """.trimIndent() + "\n"

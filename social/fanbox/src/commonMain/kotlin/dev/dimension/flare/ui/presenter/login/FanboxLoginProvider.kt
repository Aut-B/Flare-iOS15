package dev.dimension.flare.ui.presenter.login

import dev.dimension.flare.data.network.fanbox.FANBOX_COOKIE_PROBE_URLS
import dev.dimension.flare.data.network.fanbox.FANBOX_SESSION_COOKIE_NAME
import dev.dimension.flare.data.network.fanbox.FanboxCookieJar
import dev.dimension.flare.data.network.fanbox.FanboxMetaDataEntity
import dev.dimension.flare.data.network.fanbox.FanboxPlatformDetector
import dev.dimension.flare.data.network.fanbox.FanboxService
import dev.dimension.flare.data.network.fanbox.withMetadata
import dev.dimension.flare.data.platform.FANBOX_HOST
import dev.dimension.flare.data.platform.FANBOX_PLATFORM_ID
import dev.dimension.flare.data.platform.FanboxCredential
import dev.dimension.flare.data.platform.FanboxPlatformSpec
import dev.dimension.flare.data.repository.AccountService
import dev.dimension.flare.di.koinInject
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.model.PlatformMetadata
import dev.dimension.flare.model.RecommendedInstance
import dev.dimension.flare.ui.model.UiAccount
import dev.dimension.flare.ui.model.UiInstance
import dev.dimension.flare.ui.model.UiInstanceMetadata
import dev.dimension.flare.ui.model.UiStrings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.native.HiddenFromObjC
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

private const val LOGIN_ACTION = "login"
private const val FANBOX_LOGIN_URL = "https://www.fanbox.cc/login"

@HiddenFromObjC
public data object FanboxLoginProvider : LoginPlatformProvider {
    override val platformId: String = FANBOX_PLATFORM_ID
    override val metadata: PlatformMetadata
        get() = FanboxPlatformSpec.metadata
    override val detector: PlatformDetector = FanboxPlatformDetector
    override val methods: List<LoginMethodSpec> =
        listOf(
            LoginMethodSpec(
                type = LoginMethodType.WebCookie,
                title = UiStrings.WebCookieLogin,
            ),
        )

    override fun agreementUrl(host: String): String? = "https://www.fanbox.cc/terms"

    override suspend fun recommendInstances(): List<RecommendedInstance> =
        listOf(
            RecommendedInstance(
                instance =
                    UiInstance(
                        name = "FANBOX",
                        description = "Creator posts and supporter-only content.",
                        iconUrl = null,
                        domain = FANBOX_HOST,
                        platformId = platformId,
                        bannerUrl = null,
                        usersCount = 0,
                    ),
                priority = 70,
            ),
        )

    override suspend fun instanceMetadata(host: String): UiInstanceMetadata =
        throw UnsupportedOperationException("$platformId metadata is not supported yet")

    override fun createHandler(context: LoginContext): LoginMethodHandler {
        require(context.methodType == LoginMethodType.WebCookie) {
            "Unsupported FANBOX login method: ${context.methodType}"
        }
        return FanboxWebCookieLoginHandler(context)
    }
}

private class FanboxWebCookieLoginHandler(
    private val context: LoginContext,
) : LoginMethodHandler {
    private val accountService: AccountService by koinInject()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow(state())
    private val _effects = MutableSharedFlow<LoginEffect>(extraBufferCapacity = 1)
    private val validatedSessionId = MutableStateFlow<String?>(null)
    private val validatingSessionId = MutableStateFlow<String?>(null)

    override val state: StateFlow<LoginFlowState> = _state
    override val effects: Flow<LoginEffect> = _effects

    override fun updateField(
        id: String,
        value: String,
    ) = Unit

    override suspend fun perform(actionId: String) {
        if (actionId != LOGIN_ACTION) return
        _effects.emit(
            LoginEffect.OpenWebCookieLogin(
                url = FANBOX_LOGIN_URL,
                probes = FANBOX_COOKIE_PROBE_URLS.map { probeUrl -> LoginCookieProbe(url = probeUrl, captureAll = true) },
            ),
        )
    }

    override suspend fun checkCookies(snapshot: LoginCookieSnapshot): Boolean {
        if (_state.value.loading) return false
        val now = Clock.System.now().toEpochMilliseconds()
        val jar = FanboxCookieJar.fromLoginSnapshot(snapshot, now)
        val sessionId = jar.sessionIdFor(now) ?: return false
        val provisional =
            jar.applyToCredential(
                base = FanboxCredential(sessionId = sessionId, userId = ""),
                userAgent = snapshot.userAgent,
                nowEpochMillis = now,
            )

        return FanboxService(
            credentialFlow = flowOf(provisional),
            proxy = context.proxy,
        ).use { service ->
            val metadata =
                try {
                    service.metadata()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    return@use false
                }
            val user = metadata.context?.user
            val userId = user?.userId?.takeIf { it.isNotBlank() } ?: return@use false

            _state.value = state(loading = true)
            runCatching {
                persistAccount(service = service, metadata = metadata, userId = userId, user = user)
                context.onSuccess()
            }.onFailure {
                if (it is CancellationException) throw it
                _state.value = state(error = it.message)
            }
            true
        }
    }

    override suspend fun resume(value: String) {
        _state.value = state(loading = true)
        runCatching {
            val sessionId = FanboxCookieJar.fromRawCookieHeader(value).sessionIdFor()
            require(!sessionId.isNullOrBlank()) { "FANBOX session cookie is missing" }
            val jar = FanboxCookieJar.fromRawCookieHeader(value)
            val initial =
                jar.applyToCredential(
                    base = FanboxCredential(sessionId = sessionId, userId = ""),
                )
            FanboxService(flowOf(initial), proxy = context.proxy).use { service ->
                val metadata = service.metadata()
                val user = metadata.context?.user
                val userId = user?.userId
                require(!userId.isNullOrBlank()) { "FANBOX user id is missing" }
                persistAccount(service = service, metadata = metadata, userId = userId, user = user)
            }
            context.onSuccess()
        }.onFailure {
            if (it is CancellationException) throw it
            _state.value = state(error = it.message)
        }
    }

    private suspend fun persistAccount(
        service: FanboxService,
        metadata: FanboxMetaDataEntity,
        userId: String,
        user: FanboxMetaDataEntity.Context.User,
    ) {
        val accountKey = MicroBlogKey(id = userId, host = FANBOX_HOST)
        context.requireReloginAccount(accountKey)
        val preservedPopKeyJwk =
            if (context.reloginTarget != null) {
                withTimeoutOrNull(1.seconds) {
                    accountService
                        .credentialFlow(accountKey, FanboxCredential.serializer())
                        .firstOrNull()
                        ?.popPrivateKeyJwk
                }
            } else {
                null
            }
        val latest = service.currentCredential()
        val credential =
            latest
                .withMetadata(metadata)
                .copy(
                    userId = userId,
                    popPrivateKeyJwk = preservedPopKeyJwk ?: latest.popPrivateKeyJwk,
                )
        accountService.addAccount(
            account =
                UiAccount(
                    accountKey = accountKey,
                    platformId = FANBOX_PLATFORM_ID,
                ),
            credential = credential,
            serializer = FanboxCredential.serializer(),
        )
    }

    override fun canResume(value: String): Boolean {
        val sessionId = FanboxCookieJar.fromRawCookieHeader(value).sessionIdFor() ?: return false
        if (validatedSessionId.value == sessionId) {
            return true
        }
        if (validatingSessionId.value != sessionId) {
            validatingSessionId.value = sessionId
            scope.launch {
                val isLoggedIn =
                    runCatching {
                        FanboxService(flowOf(FanboxCredential(sessionId = sessionId, userId = "")), proxy = context.proxy).use { service ->
                            val user = service.metadata().context?.user
                            !user?.userId.isNullOrBlank()
                        }
                    }.getOrDefault(false)
                if (isLoggedIn) {
                    validatedSessionId.value = sessionId
                }
                if (validatingSessionId.value == sessionId) {
                    validatingSessionId.value = null
                }
            }
        }
        return false
    }

    override fun clear() {
        _state.value = state()
    }

    override fun close() {
        scope.cancel()
    }

    private fun state(
        loading: Boolean = false,
        error: String? = null,
    ): LoginFlowState =
        LoginFlowState(
            actions =
                listOf(
                    LoginAction(
                        id = LOGIN_ACTION,
                        label = UiStrings.Login,
                        enabled = !loading,
                    ),
                ),
            loading = loading,
            error = error,
        )
}

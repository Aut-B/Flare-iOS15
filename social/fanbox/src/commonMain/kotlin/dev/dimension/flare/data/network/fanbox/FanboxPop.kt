package dev.dimension.flare.data.network.fanbox

import dev.dimension.flare.common.JSON
import dev.whyoleg.cryptography.CryptographyProvider
import dev.whyoleg.cryptography.algorithms.EC
import dev.whyoleg.cryptography.algorithms.ECDSA
import dev.whyoleg.cryptography.algorithms.SHA256
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.concurrent.Volatile
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.io.encoding.Base64
import kotlin.time.ComparableTimeMark
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

internal enum class FanboxPopError {
    KeyRegistrationRequired,
    SignatureRequired,
}

private const val POP_CREATE_CHALLENGE_PATH = "pop.createChallenge"

private enum class FanboxPopSubmitStep(
    val path: String,
) {
    RegisterKey("pop.registerKey"),
    VerifySignature("pop.verifySignature"),
}

internal data class FanboxPopHttpResult(
    val statusCode: Int,
    val body: String?,
) {
    val isAccepted: Boolean
        get() = statusCode in 200..299
}

internal sealed interface FanboxPopResolution {
    data class Performed(
        val accepted: Boolean,
    ) : FanboxPopResolution

    data object Reused : FanboxPopResolution

    data object Skipped : FanboxPopResolution
}

internal interface FanboxPopKey {
    val privateKeyJwk: String
    val publicKeyX: String
    val publicKeyY: String

    suspend fun signRawBase64Url(challenge: String): String
}

internal interface FanboxPopCrypto {
    suspend fun generateKey(): FanboxPopKey

    suspend fun loadKey(privateKeyJwk: String): FanboxPopKey
}

internal object DefaultFanboxPopCrypto : FanboxPopCrypto {
    private val ecdsa by lazy { CryptographyProvider.Default.get(ECDSA) }

    override suspend fun generateKey(): FanboxPopKey {
        val keyPair = ecdsa.keyPairGenerator(EC.Curve.P256).generateKey()
        val privateKeyJwk = keyPair.privateKey.encodeToByteArray(EC.PrivateKey.Format.JWK).decodeToString()
        val publicKeyJwk = keyPair.publicKey.encodeToByteArray(EC.PublicKey.Format.JWK).decodeToString()
        val (x, y) = parseEcP256PublicCoordinates(publicKeyJwk)
        return CryptoPopKey(
            privateKey = keyPair.privateKey,
            privateKeyJwk = privateKeyJwk,
            publicKeyX = x,
            publicKeyY = y,
        )
    }

    override suspend fun loadKey(privateKeyJwk: String): FanboxPopKey {
        val privateKey =
            ecdsa
                .privateKeyDecoder(EC.Curve.P256)
                .decodeFromByteArray(EC.PrivateKey.Format.JWK, privateKeyJwk.encodeToByteArray())
        val publicKeyJwk = privateKey.getPublicKey().encodeToByteArray(EC.PublicKey.Format.JWK).decodeToString()
        val (x, y) = parseEcP256PublicCoordinates(publicKeyJwk)
        return CryptoPopKey(
            privateKey = privateKey,
            privateKeyJwk = privateKeyJwk,
            publicKeyX = x,
            publicKeyY = y,
        )
    }

    private class CryptoPopKey(
        private val privateKey: ECDSA.PrivateKey,
        override val privateKeyJwk: String,
        override val publicKeyX: String,
        override val publicKeyY: String,
    ) : FanboxPopKey {
        override suspend fun signRawBase64Url(challenge: String): String {
            val signature =
                privateKey
                    .signatureGenerator(SHA256, ECDSA.SignatureFormat.RAW)
                    .generateSignature(popSigningMessageOf(challenge))
            require(signature.size == 64) { "Expected 64-byte raw ECDSA P-256 signature, got ${signature.size}" }
            return Base64.UrlSafe
                .withPadding(Base64.PaddingOption.ABSENT)
                .encode(signature)
        }
    }
}

internal fun parseEcP256PublicCoordinates(publicKeyJwk: String): Pair<String, String> {
    val obj =
        JSON.parseToJsonElement(publicKeyJwk) as? JsonObject
            ?: error("PoP public JWK is not a JSON object")
    val kty = (obj["kty"] as? JsonPrimitive)?.takeIf { it.isString }?.content
    val crv = (obj["crv"] as? JsonPrimitive)?.takeIf { it.isString }?.content
    require(kty == "EC" && crv == "P-256") { "Unsupported PoP JWK kty=$kty crv=$crv" }
    val x =
        (obj["x"] as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.content
            ?.takeIf { it.isNotEmpty() }
            ?: error("PoP public JWK is missing 'x'")
    val y =
        (obj["y"] as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.content
            ?.takeIf { it.isNotEmpty() }
            ?: error("PoP public JWK is missing 'y'")
    return x to y
}

internal fun popErrorOf(body: String?): FanboxPopError? =
    when (parseFanboxApiError(body).code) {
        "pop_key_registration_required" -> FanboxPopError.KeyRegistrationRequired
        "pop_signature_required" -> FanboxPopError.SignatureRequired
        else -> null
    }

internal fun popChallengeOf(body: String?): String? {
    val payload = parseJsonObjectOrNull(body)?.get("body") as? JsonObject ?: return null
    return (payload["challenge"] as? JsonPrimitive)
        ?.takeIf { it.isString }
        ?.contentOrNull
        ?.takeIf { it.isNotEmpty() }
}

/**
 * FANBOX's web client constructs challenge bytes with `Uint8Array.from(challenge, c => c.charCodeAt(0))`,
 * taking the low 8 bits of each UTF-16 code unit rather than UTF-8 encoding.
 */
internal fun popSigningMessageOf(challenge: String): ByteArray = ByteArray(challenge.length) { index -> challenge[index].code.toByte() }

internal fun popRegisterKeyRequestBody(
    publicKeyX: String,
    publicKeyY: String,
    signature: String,
    returnTo: String = FANBOX_WEB_URL,
): String =
    buildJsonObject {
        putJsonObject("publicKey") {
            put("crv", "P-256")
            put("ext", true)
            putJsonArray("key_ops") { add("verify") }
            put("kty", "EC")
            put("x", publicKeyX)
            put("y", publicKeyY)
        }
        put("signature", signature)
        put("returnTo", returnTo)
    }.toString()

internal fun popVerifySignatureRequestBody(
    signature: String,
    returnTo: String = FANBOX_WEB_URL,
): String =
    buildJsonObject {
        put("signature", signature)
        put("returnTo", returnTo)
    }.toString()

private fun parseJsonObjectOrNull(body: String?): JsonObject? {
    if (body.isNullOrBlank()) return null
    return try {
        JSON.parseToJsonElement(body) as? JsonObject
    } catch (_: SerializationException) {
        null
    }
}

internal class FanboxPopHandler(
    private val crypto: FanboxPopCrypto = DefaultFanboxPopCrypto,
    private val loadStoredKeyJwk: suspend () -> String?,
    private val saveStoredKeyJwk: suspend (String?) -> Unit,
    private val getCsrfToken: suspend () -> String?,
    private val refreshCsrfToken: suspend () -> String?,
    private val postPopEndpoint: suspend (path: String, jsonBody: String?, csrfToken: String) -> FanboxPopHttpResult,
    private val timeSource: TimeSource.WithComparableMarks = TimeSource.Monotonic,
    private val timeout: Duration = 30.seconds,
    private val cooldown: Duration = 60.seconds,
) {
    private val mutex = Mutex()

    @Volatile
    var generation: Long = 0L
        private set

    @Volatile
    private var isLastAccepted: Boolean = false

    private var cooldownUntil: ComparableTimeMark? = null

    suspend fun isInsideProcedure(): Boolean = currentCoroutineContext()[PopProcedureElement] != null

    suspend fun resolve(
        requiredError: FanboxPopError,
        observedGeneration: Long,
    ): FanboxPopResolution =
        mutex.withLock {
            if (generation != observedGeneration) {
                return@withLock if (isLastAccepted) FanboxPopResolution.Reused else FanboxPopResolution.Skipped
            }
            if (cooldownUntil?.hasNotPassedNow() == true) {
                return@withLock FanboxPopResolution.Skipped
            }

            val accepted =
                withContext(PopProcedureElement()) {
                    withTimeoutOrNull(timeout) {
                        runCatchingNonCancellable { perform(requiredError) }.getOrDefault(false)
                    }
                } ?: false

            generation += 1
            isLastAccepted = accepted
            if (!accepted) {
                cooldownUntil = timeSource.markNow() + cooldown
            }
            FanboxPopResolution.Performed(accepted)
        }

    private suspend fun perform(requiredError: FanboxPopError): Boolean {
        val state = CsrfState(initial = getCsrfToken()?.takeIf { it.isNotBlank() })
        if (state.token == null && !state.refresh(refreshCsrfToken)) {
            return false
        }

        val storedJwk = runCatchingNonCancellable { loadStoredKeyJwk() }.getOrNull()?.takeIf { it.isNotBlank() }
        val storedKey =
            storedJwk?.let { jwk ->
                runCatchingNonCancellable { crypto.loadKey(jwk) }
                    .onFailure { runCatchingNonCancellable { saveStoredKeyJwk(null) } }
                    .getOrNull()
            }

        val prefersVerify = requiredError == FanboxPopError.SignatureRequired && storedKey != null
        if (!prefersVerify) {
            val key =
                storedKey ?: createAndSaveKey() ?: return false
            return register(key = key, isFreshKey = storedKey == null, csrf = state)
        }

        return when (val outcome = submit(FanboxPopSubmitStep.VerifySignature, storedKey, state)) {
            StepOutcome.Accepted -> {
                true
            }

            is StepOutcome.Rejected -> {
                if (!outcome.allowsRegistration) {
                    false
                } else {
                    register(key = storedKey, isFreshKey = false, csrf = state)
                }
            }

            StepOutcome.KeyFailed -> {
                val recreated = createAndSaveKey() ?: return false
                register(key = recreated, isFreshKey = true, csrf = state)
            }

            StepOutcome.Failed -> {
                false
            }
        }
    }

    private suspend fun register(
        key: FanboxPopKey,
        isFreshKey: Boolean,
        csrf: CsrfState,
    ): Boolean =
        when (submit(FanboxPopSubmitStep.RegisterKey, key, csrf)) {
            StepOutcome.Accepted -> {
                true
            }

            is StepOutcome.Rejected, StepOutcome.Failed -> {
                false
            }

            StepOutcome.KeyFailed -> {
                if (isFreshKey) {
                    false
                } else {
                    val recreated = createAndSaveKey() ?: return false
                    submit(FanboxPopSubmitStep.RegisterKey, recreated, csrf) is StepOutcome.Accepted
                }
            }
        }

    private suspend fun createAndSaveKey(): FanboxPopKey? =
        runCatchingNonCancellable {
            val key = crypto.generateKey()
            saveStoredKeyJwk(key.privateKeyJwk)
            key
        }.getOrNull()

    private suspend fun submit(
        step: FanboxPopSubmitStep,
        key: FanboxPopKey,
        csrf: CsrfState,
    ): StepOutcome {
        val challenge = createChallenge(csrf) ?: return StepOutcome.Failed
        val signature =
            runCatchingNonCancellable { key.signRawBase64Url(challenge) }
                .getOrNull()
                ?: return StepOutcome.KeyFailed
        val body =
            when (step) {
                FanboxPopSubmitStep.RegisterKey -> {
                    popRegisterKeyRequestBody(
                        publicKeyX = key.publicKeyX,
                        publicKeyY = key.publicKeyY,
                        signature = signature,
                    )
                }

                FanboxPopSubmitStep.VerifySignature -> {
                    popVerifySignatureRequestBody(signature = signature)
                }
            }
        val token = csrf.token ?: return StepOutcome.Failed
        val result =
            runCatchingNonCancellable { postPopEndpoint(step.path, body, token) }
                .getOrNull()
                ?: return StepOutcome.Failed

        return if (result.isAccepted) {
            StepOutcome.Accepted
        } else {
            StepOutcome.Rejected(allowsRegistration = result.statusCode == 400 || result.statusCode == 403)
        }
    }

    private suspend fun createChallenge(csrf: CsrfState): String? {
        val token = csrf.token ?: return null
        var result =
            runCatchingNonCancellable { postPopEndpoint(POP_CREATE_CHALLENGE_PATH, null, token) }
                .getOrNull()
                ?: return null
        if (!result.isAccepted &&
            (result.statusCode == 400 || result.statusCode == 403) &&
            popErrorOf(result.body) == null &&
            csrf.refresh(refreshCsrfToken)
        ) {
            val refreshedToken = csrf.token ?: return null
            result =
                runCatchingNonCancellable { postPopEndpoint(POP_CREATE_CHALLENGE_PATH, null, refreshedToken) }
                    .getOrNull()
                    ?: return null
        }
        if (!result.isAccepted) return null
        return popChallengeOf(result.body)
    }

    private class CsrfState(
        initial: String?,
    ) {
        var token: String? = initial
            private set
        private var refreshed = false

        suspend fun refresh(refreshCsrfToken: suspend () -> String?): Boolean {
            if (refreshed) return false
            refreshed = true
            val next = runCatchingNonCancellable { refreshCsrfToken() }.getOrNull()?.takeIf { it.isNotBlank() }
            if (next != null) {
                token = next
            }
            return next != null
        }
    }

    private sealed interface StepOutcome {
        data object Accepted : StepOutcome

        data class Rejected(
            val allowsRegistration: Boolean,
        ) : StepOutcome

        data object KeyFailed : StepOutcome

        data object Failed : StepOutcome
    }

    private class PopProcedureElement : AbstractCoroutineContextElement(PopProcedureElement) {
        companion object Key : CoroutineContext.Key<PopProcedureElement>
    }
}

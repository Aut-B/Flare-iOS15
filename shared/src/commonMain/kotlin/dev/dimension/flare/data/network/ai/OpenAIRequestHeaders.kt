package dev.dimension.flare.data.network.ai

import dev.dimension.flare.data.datastore.model.AiRequestHeader
import dev.dimension.flare.data.datastore.model.areValidAiRequestHeaders
import io.ktor.http.HttpHeaders
import kotlinx.serialization.json.JsonPrimitive
import kotlin.native.HiddenFromObjC

@HiddenFromObjC
public fun openAIRequestHeaders(
    apiKey: String,
    customHeaders: List<AiRequestHeader>,
): Map<String, String> {
    require(areValidAiRequestHeaders(customHeaders)) { "Invalid custom AI headers" }
    return buildMap {
        if (apiKey.isNotBlank() && customHeaders.none { it.name.equals(HttpHeaders.Authorization, ignoreCase = true) }) {
            put(HttpHeaders.Authorization, "Bearer $apiKey")
        }
        customHeaders.forEach { (name, value) -> put(name, value) }
    }
}

private const val MIN_RAW_API_KEY_REDACT_LENGTH = 8

@HiddenFromObjC
public fun String.redactAiHeaderValues(headers: List<AiRequestHeader>): String = redactAiSecrets(apiKey = "", headers = headers)

@HiddenFromObjC
public fun String.redactAiSecrets(
    apiKey: String,
    headers: List<AiRequestHeader>,
): String {
    val trimmedKey = apiKey.trim(' ', '\t')
    val keyTokens =
        buildList {
            if (trimmedKey.isNotEmpty()) {
                add("Bearer $trimmedKey")
                if (trimmedKey.length >= MIN_RAW_API_KEY_REDACT_LENGTH) {
                    add(trimmedKey)
                }
            }
        }
    return (headers.map { it.value.trim(' ', '\t') }.filter(String::isNotEmpty) + keyTokens)
        .flatMap { listOf(it, JsonPrimitive(it).toString().removeSurrounding("\"")) }
        .distinct()
        .sortedByDescending(String::length)
        .fold(this) { message, value -> message.replace(value, "[redacted]") }
}

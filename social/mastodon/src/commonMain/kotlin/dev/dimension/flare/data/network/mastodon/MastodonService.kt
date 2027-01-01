package dev.dimension.flare.data.network.mastodon

import dev.dimension.flare.common.UploadMedia
import dev.dimension.flare.data.model.ProxyRef
import dev.dimension.flare.data.network.appendMedia
import dev.dimension.flare.data.network.ktorfit
import dev.dimension.flare.data.network.mastodon.api.AccountResources
import dev.dimension.flare.data.network.mastodon.api.FriendshipResources
import dev.dimension.flare.data.network.mastodon.api.InstanceResources
import dev.dimension.flare.data.network.mastodon.api.ListsResources
import dev.dimension.flare.data.network.mastodon.api.LookupResources
import dev.dimension.flare.data.network.mastodon.api.MastodonResources
import dev.dimension.flare.data.network.mastodon.api.SearchResources
import dev.dimension.flare.data.network.mastodon.api.StatusResources
import dev.dimension.flare.data.network.mastodon.api.TimelineResources
import dev.dimension.flare.data.network.mastodon.api.TrendsResources
import dev.dimension.flare.data.network.mastodon.api.createAccountResources
import dev.dimension.flare.data.network.mastodon.api.createFriendshipResources
import dev.dimension.flare.data.network.mastodon.api.createInstanceResources
import dev.dimension.flare.data.network.mastodon.api.createListsResources
import dev.dimension.flare.data.network.mastodon.api.createLookupResources
import dev.dimension.flare.data.network.mastodon.api.createMastodonResources
import dev.dimension.flare.data.network.mastodon.api.createSearchResources
import dev.dimension.flare.data.network.mastodon.api.createStatusResources
import dev.dimension.flare.data.network.mastodon.api.createTimelineResources
import dev.dimension.flare.data.network.mastodon.api.createTrendsResources
import dev.dimension.flare.data.network.mastodon.api.model.Account
import dev.dimension.flare.data.network.mastodon.api.model.MastodonPagingConverterFactory
import dev.dimension.flare.data.network.mastodon.api.model.MediaAttachments
import dev.dimension.flare.data.network.mastodon.api.model.UploadResponse
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpResponseValidator
import io.ktor.client.plugins.ResponseException
import io.ktor.client.plugins.api.createClientPlugin
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withTimeoutOrNull

private class MastodonHeaderConfig {
    var accessTokenFlow: Flow<String>? = null
}

private val MastodonHeaderPlugin =
    createClientPlugin("MastodonHeaderPlugin", ::MastodonHeaderConfig) {
        val accessTokenFlow = pluginConfig.accessTokenFlow
        onRequest { request, _ ->
            accessTokenFlow?.let { flow ->
                val accessToken = flow.firstOrNull()
                if (accessToken != null) {
                    request.headers.append(
                        HttpHeaders.Authorization,
                        "Bearer $accessToken",
                    )
                }
            }
        }
    }

private fun config(
    baseUrl: String,
    accessTokenFlow: Flow<String>,
    proxy: ProxyRef = ProxyRef.Global,
) = ktorfit(
    baseUrl = baseUrl,
    proxy = proxy,
    extraConverterFactories = listOf(MastodonPagingConverterFactory()),
) {
    expectSuccess = true
    install(MastodonHeaderPlugin) {
        this.accessTokenFlow = accessTokenFlow
    }
    installMastodonErrorHandler()
}

internal fun HttpClientConfig<*>.installMastodonErrorHandler() {
    HttpResponseValidator {
        handleResponseExceptionWithRequest { exception, _ ->
            if (exception is ResponseException) {
                exception.response
                    .bodyAsText()
                    .toMastodonExceptionOrNull(statusCode = exception.response.status.value)
                    ?.let {
                        throw it
                    }
            }
        }
    }
}

internal data class MastodonCredentialsUpdate(
    val displayName: String? = null,
    val note: String? = null,
    val locked: Boolean? = null,
    val bot: Boolean? = null,
    val discoverable: Boolean? = null,
    val privacy: String? = null,
    val sensitive: Boolean? = null,
    val fields: List<Pair<String, String>>? = null,
    val avatar: UploadMedia? = null,
    val header: UploadMedia? = null,
    val clearAvatar: Boolean = false,
    val clearHeader: Boolean = false,
) {
    val hasChanges: Boolean
        get() =
            displayName != null ||
                note != null ||
                locked != null ||
                bot != null ||
                discoverable != null ||
                privacy != null ||
                sensitive != null ||
                fields != null ||
                avatar != null ||
                header != null ||
                clearAvatar ||
                clearHeader
}

internal suspend fun AccountResources.updateCredentialsMultipart(
    update: MastodonCredentialsUpdate,
): Account =
    coroutineScope {
        val multipart =
            MultiPartFormDataContent(
                formData {
                    update.displayName?.let { append("display_name", it) }
                    update.note?.let { append("note", it) }
                    update.locked?.let { append("locked", it.toString()) }
                    update.bot?.let { append("bot", it.toString()) }
                    update.discoverable?.let { append("discoverable", it.toString()) }
                    update.privacy?.let { append("source[privacy]", it) }
                    update.sensitive?.let { append("source[sensitive]", it.toString()) }
                    update.fields?.let { fields ->
                        if (fields.isEmpty()) {
                            append("fields_attributes[0][name]", "")
                            append("fields_attributes[0][value]", "")
                        } else {
                            fields.forEachIndexed { index, (name, value) ->
                                append("fields_attributes[$index][name]", name)
                                append("fields_attributes[$index][value]", value)
                            }
                        }
                    }
                    if (update.avatar != null) {
                        appendMedia("avatar", update.avatar, this@coroutineScope)
                    } else if (update.clearAvatar) {
                        append("avatar", "")
                    }
                    if (update.header != null) {
                        appendMedia("header", update.header, this@coroutineScope)
                    } else if (update.clearHeader) {
                        append("header", "")
                    }
                },
            )
        updateCredentials(multipart)
    }

internal class MastodonService(
    baseUrl: String,
    accessTokenFlow: Flow<String>,
    proxy: ProxyRef = ProxyRef.Global,
) : TimelineResources by config(baseUrl, accessTokenFlow, proxy).createTimelineResources(),
    LookupResources by config(baseUrl, accessTokenFlow, proxy).createLookupResources(),
    FriendshipResources by config(baseUrl, accessTokenFlow, proxy).createFriendshipResources(),
    AccountResources by config(baseUrl, accessTokenFlow, proxy).createAccountResources(),
    SearchResources by config(baseUrl, accessTokenFlow, proxy).createSearchResources(),
    StatusResources by config(baseUrl, accessTokenFlow, proxy).createStatusResources(),
    ListsResources by config(baseUrl, accessTokenFlow, proxy).createListsResources(),
    TrendsResources by config(baseUrl, accessTokenFlow, proxy).createTrendsResources(),
    InstanceResources by config(baseUrl, accessTokenFlow, proxy).createInstanceResources(),
    MastodonResources by config(baseUrl, accessTokenFlow, proxy).createMastodonResources() {
    suspend fun mediaLimits(): MediaAttachments? =
        withTimeoutOrNull(5_000) {
            suspend fun fetch(v2: Boolean): MediaAttachments? =
                try {
                    if (v2) instance().configuration?.mediaAttachments else instanceV1().configuration?.mediaAttachments
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    null // Older Mastodon-compatible servers may not expose media limits.
                }
            fetch(true) ?: fetch(false)
        }

    suspend fun upload(
        data: UploadMedia,
        description: String?,
    ): UploadResponse =
        coroutineScope {
            val multipart =
                MultiPartFormDataContent(
                    formData {
                        appendMedia("file", data, this@coroutineScope)
                        if (description != null) {
                            append("description", description)
                        }
                    },
                )
            upload(multipart)
        }

    suspend fun updateCredentials(
        update: MastodonCredentialsUpdate,
    ): Account = updateCredentialsMultipart(update)
}

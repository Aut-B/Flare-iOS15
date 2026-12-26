package dev.dimension.flare.feature.plugin.marketplace

import dev.dimension.flare.common.Locale
import dev.dimension.flare.data.io.AppFileStore
import dev.dimension.flare.data.model.ProxyRef
import dev.dimension.flare.data.network.proxyHttpClientEngine
import dev.dimension.flare.feature.plugin.github.COMMIT_SHA
import dev.dimension.flare.feature.plugin.github.gitHubPluginLocationOrNull
import dev.dimension.flare.feature.plugin.github.parseRepositoryUrl
import dev.dimension.flare.feature.plugin.installer.FppLimits
import dev.dimension.flare.feature.plugin.installer.pluginIconExtension
import dev.dimension.flare.feature.plugin.installer.validatePluginIconImage
import dev.dimension.flare.feature.plugin.manifest.PLUGIN_SEMVER
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.cancel
import io.ktor.utils.io.readBuffer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.LocalDate
import kotlinx.io.readByteArray
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okio.ByteString.Companion.encodeUtf8
import okio.Path
import kotlin.native.HiddenFromObjC
import kotlin.time.Clock
import kotlin.time.Duration

@Serializable
public data class PluginMarketplaceLocalizationV1(
    val name: String? = null,
    val description: String? = null,
)

@Serializable
public data class PluginMarketplaceEntryV1(
    val id: String,
    val name: String,
    val description: String,
    val repository: String,
    val icon: String,
    val version: String? = null,
    val updatedAt: String? = null,
    val commitSha: String? = null,
    val defaultLocale: String? = null,
    val localizations: Map<String, PluginMarketplaceLocalizationV1> = emptyMap(),
) {
    public fun localizedName(locale: String = Locale.language): String =
        resolveMarketplaceLocalizedText(
            locale = locale,
            defaultLocale = defaultLocale,
            localizations = localizations,
            fallback = name,
            selector = PluginMarketplaceLocalizationV1::name,
        )

    public fun localizedDescription(locale: String = Locale.language): String =
        resolveMarketplaceLocalizedText(
            locale = locale,
            defaultLocale = defaultLocale,
            localizations = localizations,
            fallback = description,
            selector = PluginMarketplaceLocalizationV1::description,
        )

    public val ownerHandle: String
        get() =
            repository
                .gitHubPluginLocationOrNull()
                ?.owner
                ?.let { "@$it" }
                .orEmpty()

    public val repositoryDisplayPath: String
        get() =
            repository.gitHubPluginLocationOrNull()?.let { location ->
                if (location.path.isEmpty()) location.name else "${location.name}/${location.path}"
            } ?: repository.trim()

    public val repositoryFullName: String
        get() = repository.gitHubPluginLocationOrNull()?.fullName ?: repository.trim()

    public val repositoryWebUrl: String
        get() = repository.gitHubPluginLocationOrNull()?.webUrl(commitSha).orEmpty()

    internal val searchableSource: String
        get() = repository.gitHubPluginLocationOrNull()?.let { "@${it.fullName}" } ?: repository.trim()

    public fun matchesQuery(query: String): Boolean {
        val term = query.trim()
        return term.isEmpty() ||
            name.contains(term, ignoreCase = true) ||
            description.contains(term, ignoreCase = true) ||
            id.contains(term, ignoreCase = true) ||
            searchableSource.contains(term, ignoreCase = true) ||
            localizations.values.any { localization ->
                localization.name?.contains(term, ignoreCase = true) == true ||
                    localization.description?.contains(term, ignoreCase = true) == true
            }
    }
}

@HiddenFromObjC
@Serializable
public data class PluginMarketplaceCatalogV1(
    val schemaVersion: Int,
    val plugins: List<PluginMarketplaceEntryV1>,
)

@HiddenFromObjC
public class PluginMarketplace(
    private val appFiles: AppFileStore,
    engine: HttpClientEngine = proxyHttpClientEngine(ProxyRef.Global),
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val client = HttpClient(engine) { followRedirects = false }
    private val json = Json { ignoreUnknownKeys = true }
    private val cacheMutex = Mutex()
    private val refreshMutex = Mutex()
    private val iconMutex = Mutex()
    private val root = appFiles.directory("plugin-marketplace-v1")
    private val cachePath = root / "catalog.json"
    private val mutableCatalogRevision = MutableStateFlow(0L)
    internal val catalogRevision: StateFlow<Long> = mutableCatalogRevision.asStateFlow()
    private var cached: CachedCatalog? = null
    private var cacheRead = false

    public suspend fun cachedCatalog(): PluginMarketplaceCatalogV1? = cacheMutex.withLock { readCache()?.catalog }

    internal suspend fun isStale(minInterval: Duration): Boolean =
        cacheMutex.withLock {
            val previous = readCache()
            previous == null || now() - previous.fetchedAt !in 0 until minInterval.inWholeMilliseconds
        }

    public suspend fun refresh(): PluginMarketplaceCatalogV1 =
        refreshMutex.withLock {
            val previous = cacheMutex.withLock { readCache() }
            // Perform HTTP I/O outside cacheMutex so cache readers and isStale() stay non-blocking.
            when (val response = requestCatalog(previous?.etag, previous?.lastModified)) {
                is CatalogResponse.NotModified -> {
                    cacheMutex.withLock {
                        val current = readCache()
                        val existing = requireNotNull(current) { "Plugin marketplace returned HTTP 304 without cached catalog" }
                        val nextEtag = response.etag ?: existing.etag
                        val nextLastModified = response.lastModified ?: existing.lastModified
                        val updated = existing.copy(fetchedAt = now(), etag = nextEtag, lastModified = nextLastModified)
                        if (nextEtag != existing.etag || nextLastModified != existing.lastModified) {
                            write(cachePath, json.encodeToString(updated).encodeToByteArray())
                        }
                        cached = updated
                        existing.catalog
                    }
                }

                is CatalogResponse.Updated -> {
                    val catalog = decode(response.bytes)
                    cacheMutex.withLock {
                        val current = readCache()
                        val replacement = CachedCatalog(now(), catalog, response.etag, response.lastModified)
                        write(cachePath, json.encodeToString(replacement).encodeToByteArray())
                        cached = replacement
                        if (current == null || catalog != current.catalog) {
                            mutableCatalogRevision.update { it + 1 }
                        }
                        catalog
                    }
                }
            }
        }

    public suspend fun icon(entry: PluginMarketplaceEntryV1): String? =
        try {
            requireValidIconUrl(entry.icon)
            iconMutex.withLock {
                val key =
                    entry.icon
                        .encodeUtf8()
                        .sha256()
                        .hex()
                val directory = root / "icons"
                val existing = ICON_EXTENSIONS.map { directory / "$key.$it" }.firstOrNull(appFiles.fileSystem::exists)
                if (existing != null) {
                    try {
                        val bytes = read(existing, FppLimits.MAX_ICON_BYTES)
                        pluginIconExtension(bytes)
                        validatePluginIconImage(bytes)
                        return@withLock existing.toString()
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        appFiles.fileSystem.delete(existing, mustExist = false)
                    }
                }
                val bytes = request(entry.icon, FppLimits.MAX_ICON_BYTES)
                val extension = pluginIconExtension(bytes)
                validatePluginIconImage(bytes)
                val path = directory / "$key.$extension"
                write(path, bytes)
                path.toString()
            }
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            null
        }

    public fun close() {
        client.close()
    }

    private fun readCache(): CachedCatalog? {
        if (!cacheRead) {
            cacheRead = true
            cached =
                try {
                    json
                        .decodeFromString<CachedCatalog>(
                            read(cachePath, MAX_CATALOG_BYTES + MAX_CACHE_METADATA_BYTES)
                                .decodeToString(throwOnInvalidSequence = true),
                        ).let {
                            it.copy(
                                catalog = validatedCatalog(it.catalog),
                                etag = sanitizeHeader(it.etag),
                                lastModified = sanitizeHeader(it.lastModified),
                            )
                        }
                } catch (_: Exception) {
                    null
                }
        }
        return cached
    }

    private fun decode(bytes: ByteArray): PluginMarketplaceCatalogV1 =
        validatedCatalog(json.decodeFromString<PluginMarketplaceCatalogV1>(bytes.decodeToString(throwOnInvalidSequence = true)))

    private fun validatedCatalog(catalog: PluginMarketplaceCatalogV1): PluginMarketplaceCatalogV1 {
        require(catalog.schemaVersion == 1) { "Unsupported plugin marketplace format" }
        require(catalog.plugins.size <= 500) { "Too many marketplace plugins" }
        require(
            catalog.plugins
                .map { it.id }
                .distinct()
                .size == catalog.plugins.size,
        ) { "Duplicate marketplace plugin ID" }
        val entries =
            catalog.plugins.mapNotNull { entry ->
                require(entry.id.length <= 256 && PLUGIN_ID.matches(entry.id)) { "Invalid marketplace plugin ID" }
                require(
                    entry.name.isNotBlank() && entry.name.length <= 128 && entry.name.none(Char::isISOControl),
                ) { "Invalid plugin name" }
                require(entry.description.isNotBlank() && entry.description.length <= 4096) { "Invalid plugin description" }
                parseRepositoryUrl(entry.repository)
                requireValidIconUrl(entry.icon)
                if (entry.commitSha != null && !COMMIT_SHA.matches(entry.commitSha)) return@mapNotNull null
                entry.copy(
                    version = entry.version?.takeIf { it.length <= 128 && PLUGIN_SEMVER.matches(it) },
                    updatedAt =
                        entry.updatedAt?.takeIf {
                            it.length == 10 && LocalDate.Formats.ISO
                                .parseOrNull(it)
                                ?.toString() == it
                        },
                    defaultLocale = sanitizeMarketplaceLocaleTag(entry.defaultLocale),
                    localizations = sanitizeMarketplaceLocalizations(entry.localizations),
                )
            }
        return catalog.copy(plugins = entries)
    }

    private suspend fun requestCatalog(
        etag: String?,
        lastModified: String?,
    ): CatalogResponse =
        executeRequest(
            url = CATALOG_URL,
            configure = {
                etag?.let { header(HttpHeaders.IfNoneMatch, it) }
                lastModified?.let { header(HttpHeaders.IfModifiedSince, it) }
            },
        ) { response, channel ->
            val nextEtag = sanitizeHeader(response.headers[HttpHeaders.ETag])
            val nextLastModified = sanitizeHeader(response.headers[HttpHeaders.LastModified])
            when (response.status) {
                HttpStatusCode.NotModified -> {
                    CatalogResponse.NotModified(nextEtag, nextLastModified)
                }

                HttpStatusCode.OK -> {
                    CatalogResponse.Updated(
                        readBoundedBody(response, channel, MAX_CATALOG_BYTES),
                        nextEtag,
                        nextLastModified,
                    )
                }

                else -> {
                    error("Plugin marketplace returned HTTP ${response.status.value}")
                }
            }
        }

    private suspend fun request(
        url: String,
        maxBytes: Long,
    ): ByteArray =
        executeRequest(url) { response, channel ->
            require(response.status.value == 200) { "Plugin marketplace returned HTTP ${response.status.value}" }
            readBoundedBody(response, channel, maxBytes)
        }

    private suspend fun <T> executeRequest(
        url: String,
        configure: HttpRequestBuilder.() -> Unit = {},
        block: suspend (HttpResponse, ByteReadChannel) -> T,
    ): T =
        withTimeoutOrNull(20_000) {
            if (url != CATALOG_URL) requireValidIconUrl(url)
            client.prepareGet(url, configure).execute { response ->
                val channel = response.bodyAsChannel()
                try {
                    block(response, channel)
                } finally {
                    channel.cancel()
                }
            }
        } ?: error("Plugin marketplace request timed out")

    private suspend fun readBoundedBody(
        response: HttpResponse,
        channel: ByteReadChannel,
        maxBytes: Long,
    ): ByteArray {
        require(
            (response.headers[HttpHeaders.ContentLength]?.toLongOrNull() ?: 0) <= maxBytes,
        ) { "Marketplace resource is too large" }
        val buffer = channel.readBuffer(maxBytes + 1)
        require(buffer.size <= maxBytes) { "Marketplace resource is too large" }
        return buffer.readByteArray()
    }

    private fun read(
        path: Path,
        maxBytes: Long,
    ): ByteArray {
        val size = requireNotNull(appFiles.fileSystem.metadata(path).size)
        require(size in 0..maxBytes) { "Marketplace cache is too large" }
        return appFiles.fileSystem.read(path) { readByteArray(size) }
    }

    private fun write(
        path: Path,
        bytes: ByteArray,
    ) {
        val fileSystem = appFiles.fileSystem
        fileSystem.createDirectories(requireNotNull(path.parent))
        val temporary = path.parent!! / "${path.name}.tmp"
        try {
            fileSystem.write(temporary) { write(bytes) }
            fileSystem.atomicMove(temporary, path)
        } finally {
            fileSystem.delete(temporary, mustExist = false)
        }
    }

    private sealed interface CatalogResponse {
        data class NotModified(
            val etag: String?,
            val lastModified: String?,
        ) : CatalogResponse

        data class Updated(
            val bytes: ByteArray,
            val etag: String?,
            val lastModified: String?,
        ) : CatalogResponse
    }

    @Serializable
    private data class CachedCatalog(
        val fetchedAt: Long,
        val catalog: PluginMarketplaceCatalogV1,
        val etag: String? = null,
        val lastModified: String? = null,
    )

    private companion object {
        const val CATALOG_URL = "https://flareapp.moe/plugins/index.json"
        const val MAX_CATALOG_BYTES = 1024L * 1024
        const val MAX_CACHE_METADATA_BYTES = 8192L
        const val MAX_HEADER_LENGTH = 512
        val ICON_EXTENSIONS = listOf("png", "jpg", "gif", "webp", "ico")
        val PLUGIN_ID = Regex("[a-z][a-z0-9]*(?:\\.[a-z][a-z0-9-]*)+")

        fun sanitizeHeader(value: String?): String? =
            value?.takeIf { it.isNotBlank() && it.length <= MAX_HEADER_LENGTH && it.none(Char::isISOControl) }

        fun requireValidIconUrl(value: String) {
            require(value.length <= 2048) { "Marketplace URL is too long" }
            val url = Url(value)
            require(
                url.protocol == URLProtocol.HTTPS && url.host == "raw.githubusercontent.com" && url.port == 443 &&
                    url.user == null && url.password == null && url.parameters.isEmpty() && url.fragment.isEmpty(),
            ) { "Use a raw.githubusercontent.com HTTPS URL without credentials" }
        }
    }
}

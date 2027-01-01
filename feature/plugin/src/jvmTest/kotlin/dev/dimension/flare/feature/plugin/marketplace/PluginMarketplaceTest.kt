package dev.dimension.flare.feature.plugin.marketplace

import dev.dimension.flare.data.io.AppFileStore
import dev.dimension.flare.feature.plugin.installer.pluginIconFixtures
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toOkioPath
import okio.Path.Companion.toPath
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class PluginMarketplaceTest {
    private val root = Files.createTempDirectory("plugin-marketplace").toOkioPath()
    private val files =
        object : AppFileStore {
            override val fileSystem = FileSystem.SYSTEM

            override fun directory(name: String): Path = root / name
        }

    @AfterTest
    fun tearDown() {
        FileSystem.SYSTEM.deleteRecursively(root)
    }

    @Test
    fun entryFormatsOwnerHandleAndRepositoryDisplayPathSafely() {
        val rootEntry =
            PluginMarketplaceEntryV1(
                id = "dev.maxlec.zhihu",
                name = "知乎",
                description = "知乎热榜",
                repository = "https://github.com/anamaxlec/flare-zhihu-plugin",
                icon = "",
            )
        val subPathEntry =
            rootEntry.copy(
                id = "dev.alice.zhihu",
                repository = "https://github.com/alice/flare-plugins.git?path=/plugins/My%20Plugin/",
            )
        val malformed = rootEntry.copy(repository = "not-a-github-url")

        assertEquals("@anamaxlec", rootEntry.ownerHandle)
        assertEquals("flare-zhihu-plugin", rootEntry.repositoryDisplayPath)
        assertEquals("@alice", subPathEntry.ownerHandle)
        assertEquals("flare-plugins/plugins/My Plugin", subPathEntry.repositoryDisplayPath)
        assertEquals("alice/flare-plugins/plugins/My Plugin", subPathEntry.repositoryFullName)
        assertEquals("https://github.com/alice/flare-plugins/tree/HEAD/plugins/My%20Plugin", subPathEntry.repositoryWebUrl)
        val sha = "a".repeat(40)
        assertEquals(
            "https://github.com/alice/flare-plugins/tree/$sha/plugins/My%20Plugin",
            subPathEntry.copy(commitSha = sha).repositoryWebUrl,
        )
        assertEquals(rootEntry.repository, rootEntry.repositoryWebUrl)
        assertEquals("", malformed.ownerHandle)
        assertEquals("not-a-github-url", malformed.repositoryDisplayPath)
    }

    @Test
    fun searchMatchesNameDescriptionIdAndSourceWhileExcludingIconUrlAndPreservingOrder() {
        val first =
            PluginMarketplaceEntryV1(
                id = "dev.maxlec.zhihu",
                name = "知乎",
                description = "知乎热榜与推荐",
                repository = "https://github.com/anamaxlec/flare-zhihu-plugin",
                icon =
                    "https://raw.githubusercontent.com/anamaxlec/flare-zhihu-plugin/" +
                        "557b6195db413fecc65468195c6646c668b64d64/assets/icon.png",
            )
        val second =
            PluginMarketplaceEntryV1(
                id = "dev.alice.zhihu.lite",
                name = "知乎",
                description = "轻量只读版",
                repository = "https://github.com/alice/flare-plugins.git?path=/plugins/My%20Plugin/",
                icon =
                    "https://raw.githubusercontent.com/alice/flare-plugins/" +
                        "1111111111111111111111111111111111111111/assets/unique-icon.png",
            )
        val malformed = second.copy(id = "broken.entry", name = "Broken", repository = "not-a-github-url")
        val plugins = listOf(first, second, malformed)

        assertEquals(listOf(first, second), plugins.filter { it.matchesQuery("  知乎  ") })
        assertEquals(listOf(first), plugins.filter { it.matchesQuery("@ANAMAXLEC") })
        assertEquals(listOf(first), plugins.filter { it.matchesQuery("anamaxlec/flare-zhihu-plugin") })
        assertEquals(listOf(first), plugins.filter { it.matchesQuery("@anamaxlec/flare-zhihu-plugin") })
        assertEquals(listOf(second), plugins.filter { it.matchesQuery("alice/flare-plugins/plugins/My Plugin") })
        assertEquals(listOf(second), plugins.filter { it.matchesQuery("my plugin") })
        assertEquals(listOf(second), plugins.filter { it.matchesQuery("dev.alice.zhihu") })
        assertEquals(listOf(malformed), plugins.filter { it.matchesQuery("broken.entry") })
        assertEquals(listOf(malformed), plugins.filter { it.matchesQuery("not-a-github-url") })
        assertEquals(listOf(first, second), plugins.filter { it.matchesQuery("@") })
        assertEquals(plugins, plugins.filter { it.matchesQuery(" \n\t ") })
        assertTrue(plugins.none { it.matchesQuery("githubusercontent") })
        assertTrue(plugins.none { it.matchesQuery("unique-icon.png") })
        assertTrue(plugins.none { it.matchesQuery("unmatched") })

        assertTrue(first.matchesQuery("  知乎  "))
        assertTrue(first.matchesQuery("@ANAMAXLEC"))
        assertTrue(first.matchesQuery("anamaxlec/flare-zhihu-plugin"))
        assertTrue(first.matchesQuery("@anamaxlec/flare-zhihu-plugin"))
        assertFalse(first.matchesQuery("alice/flare-plugins/plugins/My Plugin"))
        assertTrue(second.matchesQuery("my plugin"))
        assertTrue(second.matchesQuery("dev.alice.zhihu"))
        assertTrue(malformed.matchesQuery("broken.entry"))
        assertTrue(malformed.matchesQuery("not-a-github-url"))
        assertTrue(first.matchesQuery("@"))
        assertFalse(malformed.matchesQuery("@"))
        assertTrue(first.matchesQuery(" \n\t "))
        assertFalse(second.matchesQuery("githubusercontent"))
        assertFalse(second.matchesQuery("unique-icon.png"))
        assertFalse(first.matchesQuery("unmatched"))
    }

    @Test
    fun callerCancellationStillPropagatesThroughTheRequestDeadline() =
        runTest {
            val client =
                PluginMarketplace(
                    files,
                    MockEngine(
                        MockEngineConfig().apply {
                            dispatcher = StandardTestDispatcher(testScheduler)
                            addHandler { awaitCancellation() }
                        },
                    ),
                )
            try {
                assertFailsWith<TimeoutCancellationException> {
                    withTimeout(1) { client.refresh() }
                }
                assertNull(client.cachedCatalog())
            } finally {
                client.close()
            }
        }

    @Test
    fun checkedInCatalogUsesTheSameValidationAsDownloadedCatalogs() =
        runBlocking {
            val client = PluginMarketplace(files, MockEngine { respond(File("../../docs/plugins/index.json").readText()) })
            try {
                val plugins = client.refresh().plugins
                assertTrue(plugins.isNotEmpty())
                val byId = plugins.associateBy { it.id }

                val zhihu = assertNotNull(byId["dev.maxlec.zhihu"])
                assertEquals("Zhihu", zhihu.localizedName("en-US"))
                assertEquals("知乎", zhihu.localizedName("zh-CN"))
                assertEquals("知乎", zhihu.localizedName("zh-Hans-CN"))
                assertEquals("Zhihu", zhihu.localizedName("ja-JP"))
                assertEquals(
                    "Zhihu hot list, recommendations, following feed, and answer/article details",
                    zhihu.localizedDescription("en-US"),
                )
                assertEquals("知乎热榜、推荐、关注动态与回答/文章详情", zhihu.localizedDescription("zh-CN"))
                assertEquals("知乎热榜、推荐、关注动态与回答/文章详情", zhihu.localizedDescription("zh-Hans-CN"))
                assertEquals(
                    "Zhihu hot list, recommendations, following feed, and answer/article details",
                    zhihu.localizedDescription("ja-JP"),
                )

                val tieba = assertNotNull(byId["dev.maxlec.tieba"])
                assertEquals("Baidu Tieba", tieba.localizedName("en-US"))
                assertEquals("贴吧", tieba.localizedName("zh-CN"))
                assertEquals("贴吧", tieba.localizedName("zh-Hans-CN"))
                assertEquals("Baidu Tieba", tieba.localizedName("ja-JP"))
                assertEquals(
                    "Read-only Baidu Tieba browsing with guest access, forum/post search, " +
                        "and nested comment replies (requires Flare 1.8.1+)",
                    tieba.localizedDescription("en-US"),
                )
                assertEquals(
                    "百度贴吧只读浏览，支持游客访问、搜吧搜帖与楼中楼阅读（需 Flare 1.8.1+）",
                    tieba.localizedDescription("zh-CN"),
                )
                assertEquals(
                    "百度贴吧只读浏览，支持游客访问、搜吧搜帖与楼中楼阅读（需 Flare 1.8.1+）",
                    tieba.localizedDescription("zh-Hans-CN"),
                )
                assertEquals(
                    "Read-only Baidu Tieba browsing with guest access, forum/post search, " +
                        "and nested comment replies (requires Flare 1.8.1+)",
                    tieba.localizedDescription("ja-JP"),
                )

                val reddit = assertNotNull(byId["dev.maxlec.reddit"])
                assertEquals("Reddit", reddit.localizedName("en-US"))
                assertEquals("Reddit", reddit.localizedName("zh-CN"))
                assertEquals("Reddit", reddit.localizedName("zh-Hans-CN"))
                assertEquals("Reddit", reddit.localizedName("ja-JP"))
                assertEquals(
                    "Read-only Reddit browsing: home, popular, subscribed communities, " +
                        "sorted and nested comments, search, profiles, and notifications",
                    reddit.localizedDescription("en-US"),
                )
                assertEquals(
                    "Reddit 只读浏览：首页、热门、订阅社区、评论排序与楼中楼、搜索、主页与通知",
                    reddit.localizedDescription("zh-CN"),
                )
                assertEquals(
                    "Reddit 只读浏览：首页、热门、订阅社区、评论排序与楼中楼、搜索、主页与通知",
                    reddit.localizedDescription("zh-Hans-CN"),
                )
                assertEquals(
                    "Read-only Reddit browsing: home, popular, subscribed communities, " +
                        "sorted and nested comments, search, profiles, and notifications",
                    reddit.localizedDescription("ja-JP"),
                )
            } finally {
                client.close()
            }
        }

    @Test
    fun refreshSendsConditionalHeadersHandles304AndOnlyBumpsRevisionWhenCatalogChanges() =
        runBlocking {
            data class CapturedRequest(
                val ifNoneMatch: String?,
                val ifModifiedSince: String?,
            )

            val requests = mutableListOf<CapturedRequest>()
            val modifiedCatalog = CATALOG.replace("Example plugin", "Updated plugin")
            val lastModified = "Tue, 10 Nov 2026 00:00:00 GMT"
            var step = 0
            val client =
                PluginMarketplace(
                    files,
                    MockEngine { request ->
                        requests +=
                            CapturedRequest(
                                ifNoneMatch = request.headers[HttpHeaders.IfNoneMatch],
                                ifModifiedSince = request.headers[HttpHeaders.IfModifiedSince],
                            )
                        when (++step) {
                            1 -> {
                                respond(
                                    CATALOG,
                                    HttpStatusCode.OK,
                                    headersOf(
                                        HttpHeaders.ETag to listOf("\"v1\""),
                                        HttpHeaders.LastModified to listOf(lastModified),
                                    ),
                                )
                            }

                            2 -> {
                                respond("", HttpStatusCode.NotModified)
                            }

                            3 -> {
                                respond(
                                    CATALOG,
                                    HttpStatusCode.OK,
                                    headersOf(HttpHeaders.ETag to listOf("\"v1b\"")),
                                )
                            }

                            else -> {
                                respond(
                                    modifiedCatalog,
                                    HttpStatusCode.OK,
                                    headersOf(HttpHeaders.ETag to listOf("\"v2\"")),
                                )
                            }
                        }
                    },
                )
            try {
                assertNull(client.cachedCatalog())
                assertEquals(0L, client.catalogRevision.value)

                val first = client.refresh()
                assertEquals("example.plugin", first.plugins.single().id)
                assertEquals(1L, client.catalogRevision.value)
                assertNull(requests[0].ifNoneMatch)
                assertNull(requests[0].ifModifiedSince)

                val second = client.refresh()
                assertEquals(first, second)
                assertEquals(1L, client.catalogRevision.value)
                assertEquals("\"v1\"", requests[1].ifNoneMatch)
                assertEquals(lastModified, requests[1].ifModifiedSince)

                val restarted = PluginMarketplace(files, MockEngine { error("Should only read cache") })
                try {
                    assertEquals(first, restarted.cachedCatalog())
                } finally {
                    restarted.close()
                }

                val third = client.refresh()
                assertEquals(first, third)
                assertEquals(1L, client.catalogRevision.value)

                val fourth = client.refresh()
                assertEquals("Updated plugin", fourth.plugins.single().description)
                assertEquals(2L, client.catalogRevision.value)
                assertEquals("\"v1b\"", requests[3].ifNoneMatch)
            } finally {
                client.close()
            }
        }

    @Test
    fun refreshOnEmptyCacheRejects304() =
        runBlocking {
            val client = PluginMarketplace(files, MockEngine { respond("", HttpStatusCode.NotModified) })
            try {
                assertFails { client.refresh() }
                assertNull(client.cachedCatalog())
                assertEquals(0L, client.catalogRevision.value)
            } finally {
                client.close()
            }
        }

    @Test
    fun legacyCacheWithoutValidatorsDeserializesAndUpgradesOn200() =
        runBlocking {
            val cacheDir = files.directory("plugin-marketplace-v1")
            FileSystem.SYSTEM.createDirectories(cacheDir)
            val cacheFile = cacheDir / "catalog.json"
            FileSystem.SYSTEM.write(cacheFile) {
                writeUtf8("""{"fetchedAt":1000,"catalog":$CATALOG}""")
            }
            val ifNoneMatchHeaders = mutableListOf<String?>()
            val ifModifiedSinceHeaders = mutableListOf<String?>()
            val client =
                PluginMarketplace(
                    files,
                    MockEngine { request ->
                        ifNoneMatchHeaders += request.headers[HttpHeaders.IfNoneMatch]
                        ifModifiedSinceHeaders += request.headers[HttpHeaders.IfModifiedSince]
                        respond(CATALOG, HttpStatusCode.OK, headersOf(HttpHeaders.ETag, "\"upgraded\""))
                    },
                )
            try {
                assertEquals("example.plugin", assertNotNull(client.cachedCatalog()).plugins.single().id)
                client.refresh()
                assertNull(ifNoneMatchHeaders.single())
                assertNull(ifModifiedSinceHeaders.single())
                val persisted = FileSystem.SYSTEM.read(cacheFile) { readUtf8() }
                assertTrue(persisted.contains("\"etag\":\"\\\"upgraded\\\"\""))
            } finally {
                client.close()
            }
            val restarted =
                PluginMarketplace(
                    files,
                    MockEngine { request ->
                        ifNoneMatchHeaders += request.headers[HttpHeaders.IfNoneMatch]
                        respond("", HttpStatusCode.NotModified)
                    },
                )
            try {
                restarted.refresh()
                assertEquals("\"upgraded\"", ifNoneMatchHeaders.last())
            } finally {
                restarted.close()
            }
        }

    @Test
    fun malformedValidatorHeadersAreDiscarded() =
        runBlocking {
            val invalidValues =
                listOf(
                    "\"v1\"\r\nX-Injected: true",
                    "\"v1\"\r\n",
                    "a".repeat(513),
                )
            for ((index, badEtag) in invalidValues.withIndex()) {
                val isolatedFiles =
                    object : AppFileStore {
                        override val fileSystem = FileSystem.SYSTEM

                        override fun directory(name: String): Path = root / "malformed-$index" / name
                    }
                val echoedEtags = mutableListOf<String?>()
                val echoedLastModified = mutableListOf<String?>()
                val client =
                    PluginMarketplace(
                        isolatedFiles,
                        MockEngine { request ->
                            echoedEtags += request.headers[HttpHeaders.IfNoneMatch]
                            echoedLastModified += request.headers[HttpHeaders.IfModifiedSince]
                            respond(
                                CATALOG,
                                HttpStatusCode.OK,
                                headersOf(
                                    HttpHeaders.ETag to listOf(badEtag),
                                    HttpHeaders.LastModified to listOf("Tue, 10 Nov 2026 00:00:00 GMT\r\n"),
                                ),
                            )
                        },
                    )
                try {
                    client.refresh()
                    client.refresh()
                    assertNull(echoedEtags.last())
                    assertNull(echoedLastModified.last())
                } finally {
                    client.close()
                }
            }
        }

    @Test
    fun isStaleRespectsCooldownAndBackwardClockJump() =
        runBlocking {
            var time = 10_000L
            val client =
                PluginMarketplace(
                    files,
                    MockEngine { respond(CATALOG) },
                    now = { time },
                )
            try {
                assertTrue(client.isStale(30.seconds))
                client.refresh()
                assertFalse(client.isStale(30.seconds))
                time = 39_999L
                assertFalse(client.isStale(30.seconds))
                time = 40_000L
                assertTrue(client.isStale(30.seconds))
                time = 9_000L
                assertTrue(client.isStale(30.seconds))
            } finally {
                client.close()
            }
        }

    @Test
    fun cachedCatalogAndIsStaleDoNotBlockWhileRefreshIsInFlight() =
        runBlocking {
            val requestStarted = CompletableDeferred<Unit>()
            val releaseResponse = CompletableDeferred<Unit>()
            val client =
                PluginMarketplace(
                    files,
                    MockEngine {
                        requestStarted.complete(Unit)
                        releaseResponse.await()
                        respond(CATALOG)
                    },
                    now = { 10_000L },
                )
            try {
                val refreshJob = launch { client.refresh() }
                requestStarted.await()

                withTimeout(1_000) {
                    assertNull(client.cachedCatalog())
                    assertTrue(client.isStale(30.seconds))
                }
                assertTrue(refreshJob.isActive)

                releaseResponse.complete(Unit)
                refreshJob.join()
                assertEquals("example.plugin", assertNotNull(client.cachedCatalog()).plugins.single().id)
            } finally {
                releaseResponse.complete(Unit)
                client.close()
            }
        }

    @Test
    fun malformedOrUnavailableRefreshesKeepTheLastValidCatalogOnDisk() =
        runBlocking {
            var response = CATALOG
            val client = PluginMarketplace(files, MockEngine { respond(response) })
            try {
                val catalog = client.refresh()
                for (invalid in listOf(
                    CATALOG.replace("\"schemaVersion\":1", "\"schemaVersion\":2"),
                    CATALOG.replace("\"plugins\":[", "\"plugins\":[$ENTRY,"),
                    CATALOG.replace("https://github.com/owner/repo", "https://github.com.evil/owner/repo"),
                    CATALOG.replace("raw.githubusercontent.com/", "localhost/"),
                    CATALOG.replace("raw.githubusercontent.com/", "flareapp.moe/"),
                    CATALOG.replace("https://raw.", "http://raw."),
                    CATALOG.replace("raw.githubusercontent.com/", "user:secret@raw.githubusercontent.com/"),
                    CATALOG.replace("\"name\":\"Example\"", "\"name\":\"\""),
                    "{broken",
                )) {
                    response = invalid
                    assertFails { client.refresh() }
                    assertEquals(catalog, client.cachedCatalog())
                }
            } finally {
                client.close()
            }
            val unavailable = PluginMarketplace(files, MockEngine { respond("", HttpStatusCode.NotFound) })
            try {
                assertFails { unavailable.refresh() }
                assertEquals("example.plugin", assertNotNull(unavailable.cachedCatalog()).plugins.single().id)
            } finally {
                unavailable.close()
            }
        }

    @Test
    fun invalidOptionalLabelsDoNotHideOtherEntriesOrTurnABadSnapshotIntoAnUnpinnedInstall() =
        runBlocking {
            val badDate = ENTRY.replace("\"name\":", "\"version\":\"1.2.0\",\"updatedAt\":\"2026-02-30\",\"name\":")
            val healthy = ENTRY.replace("example.plugin", "healthy.plugin")
            val badPin = ENTRY.replace("example.plugin", "bad.pin").replace("\"name\":", "\"commitSha\":\"HEAD\",\"name\":")
            val client = PluginMarketplace(files, MockEngine { respond(CATALOG.replace(ENTRY, "$badDate,$healthy,$badPin")) })
            try {
                val catalog = client.refresh()
                assertEquals(listOf("example.plugin", "healthy.plugin"), catalog.plugins.map { it.id })
                assertEquals("1.2.0", catalog.plugins.first().version)
                assertNull(catalog.plugins.first().updatedAt)
                assertEquals(catalog, client.cachedCatalog())
            } finally {
                client.close()
            }
        }

    @Test
    fun responsesAreBoundedWithAndWithoutAContentLengthAndRedirectsAreRejected() =
        runBlocking {
            for (headers in listOf(headersOf(), headersOf(HttpHeaders.ContentLength, "1048577"))) {
                val client = PluginMarketplace(files, MockEngine { respond(" ".repeat(1_048_577), headers = headers) })
                try {
                    assertFails { client.refresh() }
                    assertNull(client.cachedCatalog())
                } finally {
                    client.close()
                }
            }
            var requests = 0
            val redirected =
                PluginMarketplace(
                    files,
                    MockEngine {
                        requests++
                        respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://example.com/icon.png"))
                    },
                )
            try {
                assertFails { redirected.refresh() }
                assertEquals(1, requests)
            } finally {
                redirected.close()
            }
        }

    @Test
    fun iconsAreValidatedCachedAndFailWithoutAffectingTheCatalog() =
        runBlocking {
            var iconRequests = 0
            var iconBytes = pluginIconFixtures.getValue("png")
            val client =
                PluginMarketplace(
                    files,
                    MockEngine { request ->
                        if (request.url.encodedPath.endsWith("index.json")) {
                            respond(CATALOG)
                        } else {
                            iconRequests++
                            respond(iconBytes)
                        }
                    },
                )
            try {
                val catalog = client.refresh()
                val entry = catalog.plugins.single()
                val path = assertNotNull(client.icon(entry))
                assertEquals(path, client.icon(entry))
                assertEquals(1, iconRequests)
                assertTrue(FileSystem.SYSTEM.exists(path.toPath()))
                iconBytes = "not an image".encodeToByteArray()
                assertNull(client.icon(entry.copy(icon = entry.icon.replace("icon.png", "invalid.png"))))
                assertNull(client.icon(entry.copy(icon = "https://example.com/icon.png")))
                assertNull(client.icon(entry.copy(icon = "https://flareapp.moe/plugins/index.json")))
                assertEquals(2, iconRequests)
                assertEquals(catalog, client.cachedCatalog())
            } finally {
                client.close()
            }
        }

    @Test
    fun localizedNameAndDescriptionResolveBcp47BidirectionalChineseAndFallbacks() {
        val entry =
            PluginMarketplaceEntryV1(
                id = "dev.maxlec.zhihu",
                name = "知乎",
                description = "默认中文",
                repository = "https://github.com/anamaxlec/flare-zhihu-plugin",
                icon = "",
                defaultLocale = "ja",
                localizations =
                    mapOf(
                        "zh-Hans-CN" to PluginMarketplaceLocalizationV1("知乎简中", "简中简介"),
                        "zh-Hant-TW" to PluginMarketplaceLocalizationV1("知乎繁中", "繁中简介"),
                        "en-US" to PluginMarketplaceLocalizationV1("Zhihu", "English desc"),
                        "ja" to PluginMarketplaceLocalizationV1("知乎JA", "日本語説明"),
                        "pt" to PluginMarketplaceLocalizationV1("Zhihu PT", null),
                    ),
            )

        for (locale in listOf("zh-CN", "zh-SG", "zh-Hans", "zh-Hans-CN", "zh-Hans-US", "zh_Hans_CN@calendar=chinese", "zh")) {
            assertEquals("知乎简中", entry.localizedName(locale), "name for $locale")
            assertEquals("简中简介", entry.localizedDescription(locale), "description for $locale")
        }
        for (locale in listOf("zh-TW", "zh-HK", "zh-MO", "zh-Hant", "zh-Hant-TW", "zh-Hant-HK", "zh-Hant-US")) {
            assertEquals("知乎繁中", entry.localizedName(locale), "name for $locale")
            assertEquals("繁中简介", entry.localizedDescription(locale), "description for $locale")
        }

        // Reverse direction: region-only catalog keys matched by script-tagged user locales, preferring zh-CN / zh-TW.
        val regionalZhEntry =
            entry.copy(
                defaultLocale = "en",
                localizations =
                    mapOf(
                        "zh-SG" to PluginMarketplaceLocalizationV1("知乎新加坡"),
                        "zh-CN" to PluginMarketplaceLocalizationV1("知乎大陆"),
                        "zh-HK" to PluginMarketplaceLocalizationV1("知乎香港"),
                        "zh-TW" to PluginMarketplaceLocalizationV1("知乎台灣"),
                        "en" to PluginMarketplaceLocalizationV1("Zhihu"),
                    ),
            )
        assertEquals("知乎大陆", regionalZhEntry.localizedName("zh-Hans-US"))
        assertEquals("知乎大陆", regionalZhEntry.localizedName("zh"))
        assertEquals("知乎台灣", regionalZhEntry.localizedName("zh-Hant-US"))
        assertEquals("知乎大陆", regionalZhEntry.localizedName("zh-Hans-CN"))
        assertEquals("知乎台灣", regionalZhEntry.localizedName("zh-Hant-TW"))

        // Non-hans/hant Chinese tags check exact match first, and singleton subtags (u/x/t) are not misclassified.
        val zhExtendedEntry =
            entry.copy(
                defaultLocale = "en",
                localizations =
                    mapOf(
                        "zh-US" to PluginMarketplaceLocalizationV1("知乎美国"),
                        "zh-Hans" to PluginMarketplaceLocalizationV1("知乎简中"),
                        "zh-Hant" to PluginMarketplaceLocalizationV1("知乎繁中"),
                        "en" to PluginMarketplaceLocalizationV1("Zhihu"),
                    ),
            )
        assertEquals("知乎美国", zhExtendedEntry.localizedName("zh-US"))
        assertEquals("知乎简中", zhExtendedEntry.localizedName("zh-u-rg-twzzzz"))
        assertEquals("知乎简中", zhExtendedEntry.localizedName("zh-x-hant"))

        // Strict no-crossover between zh-Hant and zh-Hans.
        val hansAndEnOnly =
            entry.copy(
                defaultLocale = "zh-Hans",
                localizations =
                    mapOf(
                        "en" to PluginMarketplaceLocalizationV1("Zhihu"),
                        "zh-Hans" to PluginMarketplaceLocalizationV1("知乎简中"),
                    ),
            )
        assertEquals("Zhihu", hansAndEnOnly.localizedName("zh-TW"))

        val hansOnlyDefault =
            entry.copy(
                defaultLocale = "zh-Hans",
                localizations = mapOf("zh-Hans" to PluginMarketplaceLocalizationV1("知乎简中")),
            )
        assertEquals("知乎简中", hansOnlyDefault.localizedName("zh-TW"))

        val bareZhAndEn =
            entry.copy(
                defaultLocale = "en",
                localizations =
                    mapOf(
                        "zh" to PluginMarketplaceLocalizationV1("知乎通用"),
                        "en" to PluginMarketplaceLocalizationV1("Zhihu"),
                    ),
            )
        assertEquals("知乎通用", bareZhAndEn.localizedName("zh-TW"))

        // Mixed script+region Chinese tags must not cross scripts via zh-$region.
        val mixedScriptEntry =
            entry.copy(
                defaultLocale = "en",
                localizations =
                    mapOf(
                        "zh-CN" to PluginMarketplaceLocalizationV1("知乎简中"),
                        "zh-TW" to PluginMarketplaceLocalizationV1("知乎繁中"),
                        "en" to PluginMarketplaceLocalizationV1("Zhihu"),
                    ),
            )
        assertEquals("知乎繁中", mixedScriptEntry.localizedName("zh-Hant-CN"))
        assertEquals("知乎简中", mixedScriptEntry.localizedName("zh-Hans-TW"))
        assertEquals("Zhihu", mixedScriptEntry.copy(localizations = mixedScriptEntry.localizations - "zh-TW").localizedName("zh-Hant-CN"))
        assertEquals("Zhihu", mixedScriptEntry.copy(localizations = mixedScriptEntry.localizations - "zh-CN").localizedName("zh-Hans-TW"))

        // Non-zh matching & independent field fallback.
        assertEquals("Zhihu PT", entry.localizedName("pt-BR"))
        assertEquals("English desc", entry.localizedDescription("pt-BR"))
        for (locale in listOf("en", "en-GB", "en_US_POSIX@rg=cnzzzz")) {
            assertEquals("Zhihu", entry.localizedName(locale), "name for $locale")
            assertEquals("English desc", entry.localizedDescription(locale), "description for $locale")
        }
        for (locale in listOf("fr-FR", "", "C", "POSIX")) {
            assertEquals("Zhihu", entry.localizedName(locale), "name for $locale")
            assertEquals("English desc", entry.localizedDescription(locale), "description for $locale")
        }

        val noEnglishEntry =
            entry.copy(
                defaultLocale = "ja",
                localizations = mapOf("ja" to PluginMarketplaceLocalizationV1("知乎JA", "日本語説明")),
            )
        assertEquals("知乎JA", noEnglishEntry.localizedName("fr-FR"))
        assertEquals("日本語説明", noEnglishEntry.localizedDescription("fr-FR"))

        val emptyLocalizationsEntry = entry.copy(localizations = emptyMap())
        assertEquals("知乎", emptyLocalizationsEntry.localizedName("fr-FR"))
        assertEquals("默认中文", emptyLocalizationsEntry.localizedDescription("fr-FR"))
    }

    @Test
    fun lenientValidationSanitizesBadLocalizationsAndPreservesValidPartialFieldsAndLegacyCache() =
        runBlocking {
            val oversizedDescription = "x".repeat(4097)
            val extraLocales =
                (1..35).joinToString(",") { index ->
                    val suffix = ('a' + (index % 26))
                    val prefix = ('a' + (index / 26))
                    """"x$prefix$suffix":{"name":"Extra $index"}"""
                }
            val rawEntry =
                """
                {
                  "id":"example.plugin",
                  "name":"Example",
                  "description":"Example plugin",
                  "repository":"https://github.com/owner/repo",
                  "icon":"https://raw.githubusercontent.com/owner/repo/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa/icon.png",
                  "defaultLocale":"bad locale!",
                  "localizations":{
                    "not_a valid":{"name":"Bad Key"},
                    "en":{"name":"First EN","description":"First EN desc"},
                    "EN":{"name":"Duplicate EN","description":"Duplicate EN desc"},
                    "fr":{"name":"\u0007Bad","description":"Description française"},
                    "de":{"name":"   ","description":"Deutsch"},
                    "es":{"name":"  ","description":""},
                    "it":{"name":"Italiano","description":"$oversizedDescription"},
                    $extraLocales
                  }
                }
                """.trimIndent()
            val payload = """{"schemaVersion":1,"plugins":[$rawEntry]}"""
            val client = PluginMarketplace(files, MockEngine { respond(payload) })
            try {
                val entry = client.refresh().plugins.single()
                assertNull(entry.defaultLocale)
                assertEquals(32, entry.localizations.size)
                assertEquals(PluginMarketplaceLocalizationV1("First EN", "First EN desc"), entry.localizations["en"])
                assertNull(entry.localizations["EN"])
                assertNull(entry.localizations["not_a valid"])
                assertEquals(PluginMarketplaceLocalizationV1(null, "Description française"), entry.localizations["fr"])
                assertEquals("Description française", entry.localizedDescription("fr"))
                assertEquals("First EN", entry.localizedName("fr"))
                assertEquals(PluginMarketplaceLocalizationV1(null, "Deutsch"), entry.localizations["de"])
                assertNull(entry.localizations["es"])
                assertEquals(PluginMarketplaceLocalizationV1("Italiano", null), entry.localizations["it"])
                assertEquals("Italiano", entry.localizedName("it"))
                assertEquals("First EN desc", entry.localizedDescription("it"))
            } finally {
                client.close()
            }

            // Legacy cache without defaultLocale or localizations must still load cleanly.
            val cacheDir = files.directory("plugin-marketplace-v1")
            FileSystem.SYSTEM.createDirectories(cacheDir)
            FileSystem.SYSTEM.write(cacheDir / "catalog.json") {
                writeUtf8("""{"fetchedAt":1000,"catalog":$CATALOG}""")
            }
            val legacyReader = PluginMarketplace(files, MockEngine { error("Legacy cache read must not hit network") })
            try {
                val cachedEntry = assertNotNull(legacyReader.cachedCatalog()).plugins.single()
                assertNull(cachedEntry.defaultLocale)
                assertEquals(emptyMap(), cachedEntry.localizations)
            } finally {
                legacyReader.close()
            }
        }

    @Test
    fun searchMatchesAllLocalizedNamesAndDescriptionsWithoutMatchingLocaleKeysOrDefaultLocale() {
        val entry =
            PluginMarketplaceEntryV1(
                id = "dev.maxlec.zhihu",
                name = "知乎",
                description = "中文简介",
                repository = "https://github.com/anamaxlec/flare-zhihu-plugin",
                icon = "",
                defaultLocale = "zh-Hans",
                localizations =
                    mapOf(
                        "en" to PluginMarketplaceLocalizationV1("Zhihu", "Trending Q&A"),
                        "ja" to PluginMarketplaceLocalizationV1("知乎日本", "トレンド"),
                        "zz" to PluginMarketplaceLocalizationV1("Q&A Feed", "Forum"),
                    ),
            )
        assertTrue(entry.matchesQuery("Zhihu"))
        assertTrue(entry.matchesQuery("trending q&a"))
        assertTrue(entry.matchesQuery("トレンド"))
        assertTrue(entry.matchesQuery("知乎"))
        assertFalse(entry.matchesQuery("zh-Hans"))
        assertFalse(entry.matchesQuery("zz"))
        assertFalse(entry.matchesQuery("ja"))
    }
}

private val ENTRY =
    """
    {"id":"example.plugin","name":"Example","description":"Example plugin",
    "repository":"https://github.com/owner/repo",
    "icon":"https://raw.githubusercontent.com/owner/repo/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa/icon.png"}
    """.trimIndent()
private val CATALOG = """{"schemaVersion":1,"extra":"ignored","plugins":[$ENTRY]}"""

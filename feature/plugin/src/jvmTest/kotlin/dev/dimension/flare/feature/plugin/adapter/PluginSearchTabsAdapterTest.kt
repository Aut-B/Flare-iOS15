package dev.dimension.flare.feature.plugin.adapter

import dev.dimension.flare.data.datasource.microblog.SearchOperation
import dev.dimension.flare.data.datasource.microblog.SearchTabKind
import dev.dimension.flare.data.datasource.microblog.paging.CacheableRemoteLoader
import dev.dimension.flare.data.datasource.microblog.paging.PagingRequest
import dev.dimension.flare.feature.plugin.host.PluginHttpTransport
import dev.dimension.flare.feature.plugin.host.PluginTransportRequestV1
import dev.dimension.flare.feature.plugin.host.PluginTransportResponseV1
import dev.dimension.flare.feature.plugin.installer.PluginInstaller
import dev.dimension.flare.feature.plugin.installer.TestFppFactory
import dev.dimension.flare.feature.plugin.lifecycle.PluginStateStore
import dev.dimension.flare.feature.plugin.lifecycle.RunningPluginV1
import dev.dimension.flare.feature.plugin.manifest.socialPlatform
import dev.dimension.flare.feature.plugin.runtime.PluginRuntimePool
import dev.dimension.flare.feature.plugin.wire.EntityKeyV1
import dev.dimension.flare.feature.plugin.wire.LoginSuccessV1
import dev.dimension.flare.feature.plugin.wire.PluginAccountCredentialV1
import dev.dimension.flare.feature.plugin.wire.ProfileV1
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.model.PlatformDataSourceContext
import dev.dimension.flare.ui.model.UiTimelineV2
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonObject
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toOkioPath
import okio.SYSTEM
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PluginSearchTabsAdapterTest {
    private val fileSystem = FileSystem.SYSTEM
    private lateinit var root: Path
    private lateinit var runtimePool: PluginRuntimePool
    private lateinit var scope: CoroutineScope

    @BeforeTest
    fun setUp() {
        root = Files.createTempDirectory("plugin-search-tabs-adapter-test").toOkioPath()
        runtimePool =
            PluginRuntimePool(
                fileSystem,
                object : PluginHttpTransport {
                    override suspend fun execute(request: PluginTransportRequestV1): PluginTransportResponseV1 =
                        PluginTransportResponseV1(200, emptyMap(), "{}".encodeToByteArray())
                },
            )
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }

    @AfterTest
    fun tearDown() =
        runBlocking {
            scope.cancel()
            runtimePool.close()
            fileSystem.deleteRecursively(root, mustExist = false)
        }

    @Test
    fun customSearchTabsDispatchSearchPageWithFilterAndParameters() =
        runBlocking {
            val manifest =
                """
                {
                  "schemaVersion": 1,
                  "apiVersion": 2,
                  "id": "$PLUGIN_ID",
                  "version": "1.0.0",
                  "name": "Search Tabs Test",
                  "platform": {
                    "id": "SearchTabsTest",
                    "name": "Search Tabs Test",
                    "capabilities": {
                      "flare.datasource.search/v1": {
                        "operations": {
                          "searchPage": { "directions": ["refresh", "older"] }
                        }
                      }
                    },
                    "searchTabs": [
                      {
                        "id": "timeline_tab",
                        "title": "Top",
                        "kind": "timeline",
                        "filter": {
                          "options": [
                            { "id": "latest", "title": "Latest" },
                            { "id": "popular", "title": "Popular" }
                          ],
                          "defaultOptionId": "popular"
                        },
                        "parameters": { "scope": "all" }
                      },
                      { "id": "gallery_tab", "title": "Media", "kind": "gallery", "parameters": { "media": "image" } },
                      { "id": "users_tab", "title": "Users", "kind": "users" },
                      { "id": "hashtags_tab", "title": "Tags", "kind": "hashtags" }
                    ]
                  }
                }
                """.trimIndent()
            val script =
                """
                const author = { key: { id: "u1", host: "plugin.example" }, handle: "alice@plugin.example", displayName: "Alice" };
                function makePost(id) {
                  return { key: { id, host: "plugin.example" }, author, createdAt: "2026-12-23T00:00:00Z", content: { value: id } };
                }
                defineFlareSocialPlugin({
                  capabilities: {
                    search: {
                      searchPage(request) {
                        const { query, tabId, filterId, page } = request;
                        if (tabId === "timeline_tab") {
                          if (page.parameters.scope !== "all") throw new Error("missing scope param");
                          return { items: [{ type: "post", post: makePost(query + ":" + tabId + ":" + filterId) }], endReached: true };
                        }
                        if (tabId === "gallery_tab") {
                          if ("filterId" in request) throw new Error("unexpected filterId on unfiltered gallery tab");
                          if (page.parameters.media !== "image") throw new Error("missing media param");
                          return { items: [{ type: "post", post: makePost(query + ":" + tabId) }], endReached: true };
                        }
                        if (tabId === "users_tab") {
                          if ("filterId" in request) throw new Error("unexpected filterId on users tab");
                          return { items: [{ key: { id: "u-" + query, host: "plugin.example" }, handle: query + "@plugin.example", displayName: "Found " + query }], endReached: true };
                        }
                        if (tabId === "hashtags_tab") {
                          if ("filterId" in request) throw new Error("unexpected filterId on hashtags tab");
                          return { items: [{ name: "#" + query, url: "https://plugin.example/tags/" + query }], endReached: true };
                        }
                        throw new Error("unknown tab: " + tabId);
                      }
                    }
                  }
                });
                """.trimIndent()
            val source = authenticated(install(manifest, script))
            val search = requireNotNull(source.capabilitySet.search)
            assertTrue(search.canSearch)

            val tabs = search.searchTabs("cats")
            assertEquals(
                listOf("timeline_tab", "gallery_tab", "users_tab", "hashtags_tab"),
                tabs.map { it.id },
            )
            assertEquals(
                listOf(SearchTabKind.Timeline, SearchTabKind.Gallery, SearchTabKind.Users, SearchTabKind.Hashtags),
                tabs.map { it.kind },
            )

            val timelineTab = tabs[0]
            assertEquals("popular", timelineTab.filter?.defaultOptionId)
            assertEquals(listOf("latest", "popular"), timelineTab.filter?.options?.map { it.id })
            val defaultTimelineLoader = assertIs<CacheableRemoteLoader<UiTimelineV2>>(requireNotNull(timelineTab.timelineLoader)(null))
            val latestTimelineLoader = assertIs<CacheableRemoteLoader<UiTimelineV2>>(requireNotNull(timelineTab.timelineLoader)("latest"))
            assertNotEquals(defaultTimelineLoader.pagingKey, latestTimelineLoader.pagingKey)
            assertEquals(
                "cats:timeline_tab:popular",
                defaultTimelineLoader.load(20, PagingRequest.Refresh).data.single().statusKey.id,
            )
            assertEquals(
                "cats:timeline_tab:latest",
                latestTimelineLoader.load(20, PagingRequest.Refresh).data.single().statusKey.id,
            )

            val galleryLoader = requireNotNull(tabs[1].timelineLoader)(null)
            assertEquals(
                "cats:gallery_tab",
                galleryLoader.load(20, PagingRequest.Refresh).data.single().statusKey.id,
            )

            val userLoader = requireNotNull(tabs[2].userLoader)(null)
            assertEquals(
                "u-cats",
                userLoader.load(20, PagingRequest.Refresh).data.single().key.id,
            )

            val hashtagLoader = requireNotNull(tabs[3].hashtagLoader)(null)
            val tag = hashtagLoader.load(20, PagingRequest.Refresh).data.single()
            assertEquals("#cats", tag.hashtag)
            assertEquals("https://plugin.example/tags/cats", tag.description)
        }

    @Test
    fun searchTabsOnlyPluginBridgesLegacySearchStatusAndSearchUser() =
        runBlocking {
            val manifest =
                """
                {
                  "schemaVersion": 1,
                  "apiVersion": 2,
                  "id": "$PLUGIN_ID",
                  "version": "1.0.0",
                  "name": "Search Bridge Test",
                  "platform": {
                    "id": "SearchBridgeTest",
                    "name": "Search Bridge Test",
                    "capabilities": {
                      "flare.datasource.search/v1": {
                        "operations": {
                          "searchPage": { "directions": ["refresh"] }
                        }
                      }
                    },
                    "searchTabs": [
                      {
                        "id": "gallery_first",
                        "title": "Gallery",
                        "kind": "gallery",
                        "filter": {
                          "options": [
                            { "id": "new", "title": "New" },
                            { "id": "hot", "title": "Hot" }
                          ],
                          "defaultOptionId": "hot"
                        }
                      },
                      {
                        "id": "users_first",
                        "title": "Users",
                        "kind": "users",
                        "filter": {
                          "options": [
                            { "id": "verified", "title": "Verified" },
                            { "id": "all", "title": "All" }
                          ],
                          "defaultOptionId": "verified"
                        }
                      }
                    ]
                  }
                }
                """.trimIndent()
            val script =
                """
                const author = { key: { id: "u1", host: "plugin.example" }, handle: "alice@plugin.example", displayName: "Alice" };
                defineFlareSocialPlugin({
                  capabilities: {
                    search: {
                      searchPage(request) {
                        if (request.tabId === "gallery_first") {
                          return {
                            items: [{
                              type: "post",
                              post: {
                                key: { id: request.query + ":" + request.tabId + ":" + request.filterId, host: "plugin.example" },
                                author,
                                createdAt: "2026-12-23T00:00:00Z",
                                content: { value: "art" }
                              }
                            }],
                            endReached: true
                          };
                        }
                        return {
                          items: [{
                            key: { id: request.query + ":" + request.tabId + ":" + request.filterId, host: "plugin.example" },
                            handle: request.query + "@plugin.example",
                            displayName: "User"
                          }],
                          endReached: true
                        };
                      }
                    }
                  }
                });
                """.trimIndent()
            val source = authenticated(install(manifest, script))
            val search = requireNotNull(source.capabilitySet.search)
            assertTrue(search.supports(SearchOperation.Posts))
            assertTrue(search.supports(SearchOperation.Profiles))
            assertFalse(search.supports(SearchOperation.DiscoverPosts))
            assertTrue(search.canSearch)

            val post = search.searchStatus("q").load(20, PagingRequest.Refresh).data.single()
            assertEquals("q:gallery_first:hot", post.statusKey.id)

            val user = search.searchUser("q").load(20, PagingRequest.Refresh).data.single()
            assertEquals("q:users_first:verified", user.key.id)
        }

    @Test
    fun legacyPluginFallsBackToDefaultSearchTabs() =
        runBlocking {
            val manifest =
                """
                {
                  "schemaVersion": 1,
                  "apiVersion": 1,
                  "id": "$PLUGIN_ID",
                  "version": "1.0.0",
                  "name": "Legacy Search Test",
                  "platform": {
                    "id": "LegacySearchTest",
                    "name": "Legacy Search Test",
                    "capabilities": {
                      "flare.datasource.search/v1": {
                        "operations": {
                          "posts": { "directions": ["refresh"] },
                          "profiles": { "directions": ["refresh"] }
                        }
                      }
                    }
                  }
                }
                """.trimIndent()
            val script =
                """
                const author = { key: { id: "u1", host: "plugin.example" }, handle: "alice@plugin.example", displayName: "Alice" };
                defineFlareSocialPlugin({
                  capabilities: {
                    search: {
                      posts(request) {
                        return { items: [{ type: "post", post: { key: { id: "p-" + request.query, host: "plugin.example" }, author, createdAt: "2026-12-23T00:00:00Z", content: { value: "hi" } } }], endReached: true };
                      },
                      profiles(request) {
                        return { items: [{ key: { id: "u-" + request.query, host: "plugin.example" }, handle: request.query + "@plugin.example", displayName: "Legacy" }], endReached: true };
                      }
                    }
                  }
                });
                """.trimIndent()
            val source = authenticated(install(manifest, script))
            val search = requireNotNull(source.capabilitySet.search)
            val tabs = search.searchTabs("flare")
            assertEquals(listOf("posts", "users"), tabs.map { it.id })
            assertEquals(listOf(SearchTabKind.Timeline, SearchTabKind.Users), tabs.map { it.kind })
            assertEquals(
                "p-flare",
                requireNotNull(tabs[0].timelineLoader)(null).load(20, PagingRequest.Refresh).data.single().statusKey.id,
            )
            assertEquals(
                "u-flare",
                requireNotNull(tabs[1].userLoader)(null).load(20, PagingRequest.Refresh).data.single().key.id,
            )
        }

    @Test
    fun suggestOperationReturnsSuggestionsAndSuppressesFallbackOnError() =
        runBlocking {
            val manifest =
                """
                {
                  "schemaVersion": 1,
                  "apiVersion": 2,
                  "id": "$PLUGIN_ID",
                  "version": "1.0.0",
                  "name": "Suggest Test",
                  "platform": {
                    "id": "SuggestTest",
                    "name": "Suggest Test",
                    "capabilities": {
                      "flare.datasource.search/v1": {
                        "operations": {
                          "suggest": {}
                        }
                      }
                    }
                  }
                }
                """.trimIndent()
            val script =
                """
                defineFlareSocialPlugin({
                  capabilities: {
                    search: {
                      suggest(request) {
                        if (request.query === "boom") throw new Error("suggest failed");
                        if (request.limit !== 5) throw new Error("expected limit 5, got " + request.limit);
                        const users = [];
                        const hashtags = [];
                        for (let i = 0; i < 7; i++) {
                          users.push({ key: { id: "u" + i, host: "plugin.example" }, handle: "u" + i + "@plugin.example", displayName: "User " + i });
                          hashtags.push({ name: "#" + request.query + i, url: "https://plugin.example/tags/" + i });
                        }
                        return { users, hashtags };
                      }
                    }
                  }
                });
                """.trimIndent()
            val plugin = install(manifest, script)
            val withSuggest = requireNotNull(authenticated(plugin).capabilitySet.search)

            val blank = assertNotNull(withSuggest.searchSuggestions("   "))
            assertTrue(blank.users.isEmpty())
            assertTrue(blank.hashtags.isEmpty())

            val suggestions = assertNotNull(withSuggest.searchSuggestions("art"))
            assertEquals(5, suggestions.users.size)
            assertEquals(5, suggestions.hashtags.size)
            assertEquals(listOf("u0", "u1", "u2", "u3", "u4"), suggestions.users.map { it.key.id })
            assertEquals(listOf("#art0", "#art1", "#art2", "#art3", "#art4"), suggestions.hashtags.map { it.hashtag })

            val failed = assertNotNull(withSuggest.searchSuggestions("boom"))
            assertTrue(failed.users.isEmpty())
            assertTrue(failed.hashtags.isEmpty())

            val legacyManifest =
                """
                {
                  "schemaVersion": 1,
                  "apiVersion": 1,
                  "id": "$PLUGIN_ID",
                  "version": "1.0.0",
                  "name": "No Suggest Test",
                  "platform": {
                    "id": "NoSuggestTest",
                    "name": "No Suggest Test",
                    "capabilities": {
                      "flare.datasource.search/v1": {
                        "operations": { "posts": {} }
                      }
                    }
                  }
                }
                """.trimIndent()
            val legacyScript =
                """
                defineFlareSocialPlugin({
                  capabilities: {
                    search: {
                      posts() { return { items: [], endReached: true }; }
                    }
                  }
                });
                """.trimIndent()
            val withoutSuggest = requireNotNull(authenticated(install(legacyManifest, legacyScript, storeName = "no-suggest-store")).capabilitySet.search)
            assertNull(withoutSuggest.searchSuggestions("art"))
        }

    private suspend fun install(
        manifest: String,
        script: String,
        storeName: String = "plugin-store",
    ): RunningPluginV1 {
        val input = root / "$storeName.fpp"
        TestFppFactory.write(input, TestFppFactory.validEntries(manifest = manifest, script = script))
        val namespace = root / storeName
        val store = PluginStateStore.open(fileSystem, namespace)
        PluginInstaller(fileSystem, store).let { installer ->
            installer.inspect(input).also { installer.commit(it, true, activate = store::install) }
        }
        return PluginStateStore
            .open(fileSystem, namespace)
            .running.plugins
            .values
            .single()
    }

    private fun authenticated(plugin: RunningPluginV1): PluginDataSourceV1 {
        val accountKey = MicroBlogKey("account-1", "plugin.example")
        val success =
            LoginSuccessV1(
                accountId = accountKey.id,
                origin = ORIGIN,
                credential = JsonObject(emptyMap()),
                profile = ProfileV1(EntityKeyV1(accountKey.id, accountKey.host), "test@plugin.example", "Test"),
                capabilities =
                    plugin.installed.manifest.socialPlatform.capabilities
                        .mapValues { (_, declaration) -> declaration.operations.keys },
            )
        return PluginDataSourceV1.authenticated(
            plugin = plugin,
            runtimePool = runtimePool,
            context = MemorySearchContext(accountKey, plugin.accountCredential(success)),
            timelineSpecs = emptyMap(),
            dynamicTimelineSpec = null,
            coroutineScope = scope,
        )
    }
}

private class MemorySearchContext(
    override val accountKey: MicroBlogKey,
    private var value: PluginAccountCredentialV1,
) : PlatformDataSourceContext {
    private val mutex = Mutex()

    override suspend fun <T : Any> mutateCredential(
        serializer: KSerializer<T>,
        update: (T) -> T?,
    ): T? =
        mutex.withLock {
            update(credential(serializer))?.also { value = it as PluginAccountCredentialV1 }
        }

    @Suppress("UNCHECKED_CAST")
    override fun <T : Any> credential(serializer: KSerializer<T>): T = value as T

    override fun <T : Any> credentialFlow(serializer: KSerializer<T>): Flow<T> = flowOf(credential(serializer))

    override suspend fun <T : Any> updateCredential(
        serializer: KSerializer<T>,
        credential: T,
    ) {
        value = credential as PluginAccountCredentialV1
    }
}

private const val PLUGIN_ID = "dev.dimension.flare.test.search"
private const val ORIGIN = "https://plugin.example"

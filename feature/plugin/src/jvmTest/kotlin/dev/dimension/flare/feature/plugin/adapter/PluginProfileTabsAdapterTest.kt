package dev.dimension.flare.feature.plugin.adapter

import dev.dimension.flare.data.datasource.microblog.paging.PagingRequest
import dev.dimension.flare.feature.plugin.abi.PluginAbiV1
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
import dev.dimension.flare.ui.model.UiText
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
import kotlin.test.assertTrue

class PluginProfileTabsAdapterTest {
    private val fileSystem = FileSystem.SYSTEM
    private lateinit var root: Path
    private lateinit var runtimePool: PluginRuntimePool
    private lateinit var scope: CoroutineScope

    @BeforeTest
    fun setUp() {
        root = Files.createTempDirectory("plugin-profile-tabs-adapter-test").toOkioPath()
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
    fun selfOnlyProfileTabsAreVisibleOnlyOnAuthenticatedOwnProfile() =
        runBlocking {
            val manifest =
                """
                {
                  "schemaVersion": 1,
                  "apiVersion": 2,
                  "id": "$PROFILE_PLUGIN_ID",
                  "version": "1.0.0",
                  "name": "Profile Tabs Test",
                  "platform": {
                    "id": "ProfileTabsTest",
                    "name": "Profile Tabs Test",
                    "guest": { "enabled": true },
                    "capabilities": {
                      "${PluginAbiV1.Capabilities.PROFILE}": {
                        "operations": {
                          "byId": {},
                          "byHandle": {},
                          "timeline": { "directions": ["refresh"] }
                        }
                      }
                    },
                    "profileTabs": [
                      { "id": "bookmarks", "title": "Bookmarks", "display": "List", "selfOnly": true },
                      { "id": "posts", "title": "Posts", "display": "List" },
                      { "id": "media", "title": "Media", "display": "Grid" }
                    ]
                  }
                }
                """.trimIndent()
            val script =
                """
                defineFlareSocialPlugin({
                  capabilities: {
                    profile: {
                      byId() { return { key: { id: "u1", host: "plugin.example" }, handle: "u1", displayName: "U1" }; },
                      byHandle() { return { key: { id: "u1", host: "plugin.example" }, handle: "u1", displayName: "U1" }; },
                      timeline(req) {
                        return {
                          items: [
                            {
                              type: "feed",
                              feed: {
                                url: "https://plugin.example/tab/" + (req.tabId || "none"),
                                createdAt: "2026-01-01T00:00:00Z",
                                source: { name: "Test" },
                                title: req.tabId || "none"
                              }
                            }
                          ],
                          endReached: true
                        };
                      }
                    }
                  }
                });
                """.trimIndent()

            val plugin = install(manifest, script)
            val tabsManifest = plugin.installed.manifest.socialPlatform.profileTabs
            assertTrue(tabsManifest[0].selfOnly)
            assertFalse(tabsManifest[1].selfOnly)
            assertFalse(tabsManifest[2].selfOnly)

            val selfKey = MicroBlogKey("account-1", "plugin.example")
            val otherKey = MicroBlogKey("other-2", "plugin.example")

            val authenticatedSource = authenticated(plugin, selfKey)
            assertEquals(
                listOf(UiText.Raw("Bookmarks"), UiText.Raw("Posts"), UiText.Raw("Media")),
                authenticatedSource.profileTabs(selfKey).map { it.name },
            )
            assertEquals(
                listOf(UiText.Raw("Posts"), UiText.Raw("Media")),
                authenticatedSource.profileTabs(otherKey).map { it.name },
            )

            // userTimeline for another user must skip the selfOnly tab even though it appears first in manifest
            val otherTimeline = authenticatedSource.userTimeline(otherKey, mediaOnly = false).load(20, PagingRequest.Refresh)
            assertEquals("posts", (otherTimeline.data.single() as UiTimelineV2.Feed).title)

            // Guest source has no authenticated account, so selfOnly tabs are always omitted
            val guestSource = PluginDataSourceV1.guest(plugin, runtimePool, PROFILE_ORIGIN, "en", emptyMap(), null)
            assertEquals(
                listOf(UiText.Raw("Posts"), UiText.Raw("Media")),
                guestSource.profileTabs(selfKey).map { it.name },
            )
        }

    private suspend fun install(
        manifest: String,
        script: String,
    ): RunningPluginV1 {
        val input = root / "profile-tabs.fpp"
        TestFppFactory.write(input, TestFppFactory.validEntries(manifest = manifest, script = script))
        val namespace = root / "plugin-store"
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

    private fun authenticated(
        plugin: RunningPluginV1,
        accountKey: MicroBlogKey,
    ): PluginDataSourceV1 {
        val success =
            LoginSuccessV1(
                accountId = accountKey.id,
                origin = PROFILE_ORIGIN,
                credential = JsonObject(emptyMap()),
                profile = ProfileV1(EntityKeyV1(accountKey.id, accountKey.host), "test@plugin.example", "Test"),
                capabilities =
                    plugin.installed.manifest.socialPlatform.capabilities
                        .mapValues { (_, declaration) -> declaration.operations.keys },
            )
        return PluginDataSourceV1.authenticated(
            plugin = plugin,
            runtimePool = runtimePool,
            context = MemoryProfileContext(accountKey, plugin.accountCredential(success)),
            timelineSpecs = emptyMap(),
            dynamicTimelineSpec = null,
            coroutineScope = scope,
        )
    }
}

private class MemoryProfileContext(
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

private const val PROFILE_PLUGIN_ID = "dev.dimension.flare.test.profile.tabs"
private const val PROFILE_ORIGIN = "https://plugin.example"

package dev.dimension.flare.data.datasource.vvo

import dev.dimension.flare.common.TestFormatter
import dev.dimension.flare.data.datasource.microblog.CachedProfileTab
import dev.dimension.flare.data.datasource.microblog.ProfileTab
import dev.dimension.flare.data.datasource.microblog.capabilities
import dev.dimension.flare.data.datasource.microblog.datasource.restoreProfileTabs
import dev.dimension.flare.data.datasource.microblog.paging.PagingRequest
import dev.dimension.flare.data.platform.VVoCredential
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.humanizer.PlatformFormatter
import dev.dimension.flare.ui.model.UiStrings
import dev.dimension.flare.ui.model.asText
import dev.dimension.flare.ui.model.contentPostOrNull
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class VVOProfileTabsTest {
    private val host = "m.weibo.cn"
    private val accountKey = MicroBlogKey("1001", host)
    private val otherKey = MicroBlogKey("2002", host)

    @BeforeTest
    fun setup() {
        stopKoin()
        startKoin {
            modules(
                module {
                    single<PlatformFormatter> { TestFormatter() }
                },
            )
        }
    }

    @AfterTest
    fun tearDown() = stopKoin()

    @Test
    fun profileTabsParseDynamicFilterGroupsAndRestoreFromCache() =
        runTest {
            val profileTabsPayload =
                """
                {
                  "ok": 1,
                  "data": {
                    "tabsInfo": {
                      "tabs": [
                        {
                          "tab_type": "weibo",
                          "containerid": "1076032002",
                          "filter_group": [
                            {"name": "全部", "containerid": "2304132002_-_WEIBO_SECOND_PROFILE_WEIBO"},
                            {"name": "原创", "containerid": "2304132002_-_WEIBO_SECOND_PROFILE_WEIBO_ORI"},
                            {"name": "图片", "containerid": "2304132002_-_WEIBO_SECOND_PROFILE_WEIBO_PIC"},
                            {"name": "视频", "containerid": "2304132002_-_WEIBO_SECOND_PROFILE_WEIBO_VIDEO"},
                            {"name": "文章", "containerid": "2304132002_-_WEIBO_SECOND_PROFILE_WEIBO_ARTICLE"}
                          ]
                        }
                      ]
                    }
                  }
                }
                """.trimIndent()
            val clients = mutableListOf<HttpClient>()
            val engine =
                MockEngine { request ->
                    val body =
                        when (request.url.encodedPath) {
                            "/api/config" -> """{"ok":1,"data":{"login":true,"uid":"1001"}}"""
                            "/api/container/getIndex" -> profileTabsPayload
                            else -> error("Unexpected path: ${request.url.encodedPath}")
                        }
                    respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
                }
            try {
                val source =
                    VVODataSource(
                        accountKey = accountKey,
                        credentialFlow = flowOf(VVoCredential(chocolate = "MLOGIN=1; SUB=test")),
                        httpClientFactory = { config ->
                            HttpClient(engine) { config.invoke(this) }.also { clients += it }
                        },
                    )
                assertNotNull(source.capabilities.profile?.dynamicProfileTabs)

                val otherTabs = source.profileTabs(otherKey)
                assertEquals(
                    listOf(
                        UiStrings.Posts,
                        UiStrings.Original,
                        UiStrings.Media,
                        UiStrings.Videos,
                        UiStrings.Articles,
                    ).map { it.asText() },
                    otherTabs.map { it.name },
                )
                assertEquals(
                    listOf(
                        ProfileTab.DisplayType.Timeline,
                        ProfileTab.DisplayType.Timeline,
                        ProfileTab.DisplayType.Gallery,
                        ProfileTab.DisplayType.Timeline,
                        ProfileTab.DisplayType.Timeline,
                    ),
                    otherTabs.map { it.displayType },
                )
                val otherCached = otherTabs.map { it.toCached() }
                assertEquals(otherCached, source.restoreProfileTabs(otherKey, otherCached)?.map { it.toCached() })
                assertNull(source.restoreProfileTabs(otherKey, otherCached.drop(1)))
                assertNull(source.restoreProfileTabs(otherKey, otherCached + CachedProfileTab("like_$accountKey")))

                val ownTabs = source.profileTabs(accountKey)
                assertEquals(
                    listOf(
                        UiStrings.Posts,
                        UiStrings.Original,
                        UiStrings.Media,
                        UiStrings.Videos,
                        UiStrings.Articles,
                        UiStrings.Liked,
                        UiStrings.Bookmark,
                    ).map { it.asText() },
                    ownTabs.map { it.name },
                )
                assertEquals(ownTabs.size, ownTabs.map { it.id }.distinct().size)
                val ownCached = ownTabs.map { it.toCached() }
                assertEquals(ownCached, source.restoreProfileTabs(accountKey, ownCached)?.map { it.toCached() })
                assertNull(source.restoreProfileTabs(accountKey, ownCached.dropLast(1)))
            } finally {
                clients.forEach(HttpClient::close)
                engine.close()
            }
        }

    @Test
    fun profileTabsFallbackToVideoTabAndHandleMinimalTabsInfo() =
        runTest {
            val minimalPayload =
                """
                {
                  "ok": 1,
                  "data": {
                    "tabsInfo": {
                      "tabs": [
                        {"tab_type": "weibo", "containerid": "1076032002"},
                        {"tab_type": "video", "tabKey": "video", "containerid": "2315672002"}
                      ]
                    }
                  }
                }
                """.trimIndent()
            val clients = mutableListOf<HttpClient>()
            val engine =
                MockEngine { request ->
                    val body =
                        when (request.url.encodedPath) {
                            "/api/config" -> """{"ok":1,"data":{"login":true,"uid":"1001"}}"""
                            "/api/container/getIndex" -> minimalPayload
                            else -> error("Unexpected path: ${request.url.encodedPath}")
                        }
                    respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
                }
            try {
                val source =
                    VVODataSource(
                        accountKey = accountKey,
                        credentialFlow = flowOf(VVoCredential(chocolate = "MLOGIN=1; SUB=test")),
                        httpClientFactory = { config ->
                            HttpClient(engine) { config.invoke(this) }.also { clients += it }
                        },
                    )
                val tabs = source.profileTabs(otherKey)
                assertEquals(
                    listOf(UiStrings.Posts, UiStrings.Videos).map { it.asText() },
                    tabs.map { it.name },
                )
            } finally {
                clients.forEach(HttpClient::close)
                engine.close()
            }
        }

    @Test
    fun userTimelineMediaOnlyUsesPicContainerAndSupportsPageAndSinceIdCursors() =
        runTest {
            val requests = mutableListOf<Triple<String?, String?, String?>>()
            val clients = mutableListOf<HttpClient>()
            val engine =
                MockEngine { request ->
                    val body =
                        when (request.url.encodedPath) {
                            "/api/config" -> {
                                """{"ok":1,"data":{"login":true,"uid":"1001"}}"""
                            }

                            "/api/container/getIndex" -> {
                                val containerId = request.url.parameters["containerid"]
                                val sinceId = request.url.parameters["since_id"]
                                val page = request.url.parameters["page"]
                                requests += Triple(containerId, sinceId, page)
                                when {
                                    containerId == null -> {
                                        """
                                        {
                                          "ok": 1,
                                          "data": {
                                            "tabsInfo": {
                                              "tabs": [
                                                {
                                                  "tab_type": "weibo",
                                                  "containerid": "1076032002",
                                                  "filter_group": [
                                                    {"name": "图片", "containerid": "2304132002_-_WEIBO_SECOND_PROFILE_WEIBO_PIC"}
                                                  ]
                                                }
                                              ]
                                            }
                                          }
                                        }
                                        """.trimIndent()
                                    }

                                    containerId == "2304132002_-_WEIBO_SECOND_PROFILE_WEIBO_PIC" && page == null -> {
                                        """
                                        {
                                          "ok": 1,
                                          "data": {
                                            "cardlistInfo": {"page": 2},
                                            "cards": [
                                              {
                                                "card_group": [
                                                  {
                                                    "mblog": {
                                                      "id": "5001",
                                                      "text": "photo post",
                                                      "created_at": "Wed Jan 01 00:00:00 +0800 2025",
                                                      "user": {"id": 2002, "screen_name": "author"},
                                                      "pics": [{"pid": "p1", "url": "https://img.example/1.jpg"}]
                                                    }
                                                  }
                                                ]
                                              }
                                            ]
                                          }
                                        }
                                        """.trimIndent()
                                    }

                                    containerId == "2304132002_-_WEIBO_SECOND_PROFILE_WEIBO_PIC" && page == "2" -> {
                                        """
                                        {
                                          "ok": 1,
                                          "data": {
                                            "cardlistInfo": {},
                                            "cards": [
                                              {
                                                "mblog": {
                                                  "id": "5000",
                                                  "text": "photo post 2",
                                                  "created_at": "Tue Dec 31 23:00:00 +0800 2024",
                                                  "user": {"id": 2002, "screen_name": "author"},
                                                  "pics": [{"pid": "p2", "url": "https://img.example/2.jpg"}]
                                                }
                                              }
                                            ]
                                          }
                                        }
                                        """.trimIndent()
                                    }

                                    else -> {
                                        """{"ok":1,"data":{"cards":[]}}"""
                                    }
                                }
                            }

                            else -> {
                                error("Unexpected path: ${request.url.encodedPath}")
                            }
                        }
                    respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
                }
            try {
                val source =
                    VVODataSource(
                        accountKey = accountKey,
                        credentialFlow = flowOf(VVoCredential(chocolate = "MLOGIN=1; SUB=test")),
                        httpClientFactory = { config ->
                            HttpClient(engine) { config.invoke(this) }.also { clients += it }
                        },
                    )
                val loader = source.userTimeline(otherKey, mediaOnly = true)
                val first = loader.load(20, PagingRequest.Refresh)
                assertEquals(listOf("5001"), first.data.map { it.contentPostOrNull()?.statusKey?.id })
                val nextKey = assertNotNull(first.nextKey)
                val second = loader.load(20, PagingRequest.Append(nextKey))
                assertEquals(listOf("5000"), second.data.map { it.contentPostOrNull()?.statusKey?.id })
                assertNull(second.nextKey)
                assertEquals(
                    listOf(
                        Triple<String?, String?, String?>(null, null, null),
                        Triple("2304132002_-_WEIBO_SECOND_PROFILE_WEIBO_PIC", null, null),
                        Triple("2304132002_-_WEIBO_SECOND_PROFILE_WEIBO_PIC", null, "2"),
                    ),
                    requests,
                )
            } finally {
                clients.forEach(HttpClient::close)
                engine.close()
            }
        }
}

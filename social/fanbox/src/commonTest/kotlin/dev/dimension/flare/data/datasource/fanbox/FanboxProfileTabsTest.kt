package dev.dimension.flare.data.datasource.fanbox

import dev.dimension.flare.common.JSON
import dev.dimension.flare.data.datasource.microblog.capabilities
import dev.dimension.flare.data.datasource.microblog.datasource.restoreProfileTabs
import dev.dimension.flare.data.datasource.microblog.paging.PagingRequest
import dev.dimension.flare.data.network.fanbox.FanboxService
import dev.dimension.flare.data.network.nullableFallbackJson
import dev.dimension.flare.data.platform.FanboxCredential
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.UiStrings
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.asText
import dev.dimension.flare.ui.route.DeeplinkRoute
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.ServerResponseException
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class FanboxProfileTabsTest {
    private val host = "fanbox.cc"
    private val accountKey = MicroBlogKey("me", host)
    private val otherCreatorKey = MicroBlogKey("creator", host)

    @Test
    fun profileTabsExposeSupportingOnlyForSelfAndDynamicPlansWhenAvailable() =
        runTest {
            var plansStatus = HttpStatusCode.OK
            var plansBody = """{"body":{"plans":[]}}"""
            val requestedCreators = mutableListOf<String?>()

            val engine =
                MockEngine { request ->
                    assertEquals("/plan.listCreator", request.url.encodedPath)
                    requestedCreators += request.url.parameters["creatorId"]
                    respond(
                        content = plansBody,
                        status = plansStatus,
                        headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                    )
                }

            newService(
                engine = engine,
                credential = FanboxCredential(sessionId = "test", userId = "me"),
            ).use { service ->
                val source =
                    FanboxDataSource(
                        accountKey = accountKey,
                        credentialFlow = flowOf(FanboxCredential(sessionId = "test", userId = "me")),
                        suppliedService = service,
                    )
                assertNotNull(source.capabilities.profile?.dynamicProfileTabs)

                // Empty plans omits Plans tab
                val otherTabs = source.profileTabs(otherCreatorKey)
                assertEquals(
                    listOf(UiStrings.Posts).map { it.asText() },
                    otherTabs.map { it.name },
                )

                // Non-creator self skips plan.listCreator and exposes Posts + FanboxSupported
                requestedCreators.clear()
                val ownTabs = source.profileTabs(accountKey)
                assertEquals(emptyList<String?>(), requestedCreators)
                assertEquals(
                    listOf(UiStrings.Posts, UiStrings.FanboxSupported).map { it.asText() },
                    ownTabs.map { it.name },
                )
                assertEquals(ownTabs.size, ownTabs.map { it.id }.distinct().size)

                // Creator with plans dynamically exposes Plans tab
                plansBody = samplePlansJson()
                val tabsWithPlans = source.profileTabs(otherCreatorKey)
                assertEquals(
                    listOf(UiStrings.Posts, UiStrings.Plans).map { it.asText() },
                    tabsWithPlans.map { it.name },
                )
                assertEquals(tabsWithPlans.size, tabsWithPlans.map { it.id }.distinct().size)

                val cachedWithPlans = tabsWithPlans.map { it.toCached() }
                assertEquals(cachedWithPlans, source.restoreProfileTabs(otherCreatorKey, cachedWithPlans)?.map { it.toCached() })
                val cachedWithoutPlans = otherTabs.map { it.toCached() }
                assertEquals(cachedWithoutPlans, source.restoreProfileTabs(otherCreatorKey, cachedWithoutPlans)?.map { it.toCached() })
                assertNull(source.restoreProfileTabs(accountKey, ownTabs.map { it.toCached() }.dropLast(1)))

                // Verify Plans loader renders cards with fee, description, FanboxMediaAuth headers, unique statusKey, and plans link
                val loaded = tabsWithPlans[1].loader.load(20, PagingRequest.Refresh)
                assertEquals(2, loaded.data.size)
                assertNull(loaded.nextKey)
                val firstPlan = assertIs<UiTimelineV2.Feed>(loaded.data[0])
                val secondPlan = assertIs<UiTimelineV2.Feed>(loaded.data[1])
                assertEquals("Supporter · ¥500", firstPlan.title)
                assertEquals("Monthly sketches", firstPlan.description)
                assertEquals("Artist", firstPlan.source.name)
                assertNull(firstPlan.actualCreatedAt)
                assertNotEquals(firstPlan.statusKey, secondPlan.statusKey)
                assertNotNull(firstPlan.media?.customHeaders?.get("Referer"))
                val openRoute =
                    assertIs<DeeplinkRoute.OpenLinkDirectly>(
                        DeeplinkRoute.parse(assertIs<ClickEvent.Deeplink>(firstPlan.clickEvent).url),
                    )
                assertEquals("https://www.fanbox.cc/@creator/plans/plan-500", openRoute.url)
                val secondOpenRoute =
                    assertIs<DeeplinkRoute.OpenLinkDirectly>(
                        DeeplinkRoute.parse(assertIs<ClickEvent.Deeplink>(secondPlan.clickEvent).url),
                    )
                assertEquals("https://www.fanbox.cc/@creator/plans/plan-1000", secondOpenRoute.url)

                // HTTP 404 on plan.listCreator degrades gracefully
                plansStatus = HttpStatusCode.NotFound
                plansBody = """{"error":"not found"}"""
                assertEquals(
                    listOf(UiStrings.Posts).map { it.asText() },
                    source.profileTabs(otherCreatorKey).map { it.name },
                )

                // Transient 5xx propagates instead of silently dropping cached Plans tab
                plansStatus = HttpStatusCode.InternalServerError
                plansBody = """{"error":"server error"}"""
                assertFailsWith<ServerResponseException> { source.profileTabs(otherCreatorKey) }
            }

            // Self account that IS a creator probes plan.listCreator with credential.creatorId
            plansStatus = HttpStatusCode.OK
            plansBody = samplePlansJson()
            requestedCreators.clear()
            val creatorCredential = FanboxCredential(sessionId = "test", userId = "me", creatorId = "mycreator", isCreator = true)
            newService(
                engine = engine,
                credential = creatorCredential,
            ).use { service ->
                val source =
                    FanboxDataSource(
                        accountKey = accountKey,
                        credentialFlow = flowOf(creatorCredential),
                        suppliedService = service,
                    )
                val ownCreatorTabs = source.profileTabs(accountKey)
                assertEquals(listOf<String?>("mycreator"), requestedCreators)
                assertEquals(
                    listOf(UiStrings.Posts, UiStrings.Plans, UiStrings.FanboxSupported).map { it.asText() },
                    ownCreatorTabs.map { it.name },
                )
            }
        }

    private fun newService(
        engine: MockEngine,
        credential: FanboxCredential,
    ): FanboxService =
        FanboxService(
            credentialFlow = flowOf(credential),
            httpClientFactory = { config ->
                HttpClient(engine) {
                    install(ContentNegotiation) {
                        nullableFallbackJson(JSON)
                    }
                    config()
                }
            },
        )

    private fun samplePlansJson(): String =
        """
        {
          "body": {
            "plans": [
              {
                "id": "plan-500",
                "title": "Supporter",
                "fee": 500,
                "description": "Monthly sketches",
                "coverImageUrl": "https://pixiv.pximg.net/c/1200x630/fanbox/public/images/plan/plan-500/cover.jpeg",
                "creatorId": "creator",
                "hasAdultContent": false,
                "user": {
                  "userId": "99",
                  "name": "Artist",
                  "iconUrl": "https://pixiv.pximg.net/icon.png"
                }
              },
              {
                "id": "plan-1000",
                "title": "VIP",
                "fee": 1000,
                "description": "Full PSDs",
                "creatorId": null,
                "hasAdultContent": false,
                "user": {
                  "userId": "99",
                  "name": "Artist"
                }
              }
            ]
          }
        }
        """.trimIndent()
}

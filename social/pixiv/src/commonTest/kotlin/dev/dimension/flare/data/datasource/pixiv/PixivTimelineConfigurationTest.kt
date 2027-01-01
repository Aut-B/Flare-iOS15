package dev.dimension.flare.data.datasource.pixiv

import de.jensklingenberg.ktorfit.converter.ResponseConverterFactory
import de.jensklingenberg.ktorfit.ktorfit
import dev.dimension.flare.data.datasource.microblog.CachedProfileTab
import dev.dimension.flare.data.datasource.microblog.ProfileTab
import dev.dimension.flare.data.datasource.microblog.capabilities
import dev.dimension.flare.data.datasource.microblog.datasource.restoreProfileTabs
import dev.dimension.flare.data.datasource.microblog.paging.PagingRequest
import dev.dimension.flare.data.network.nullableFallbackJson
import dev.dimension.flare.data.network.pixiv.PIXIV_IMAGE_REFERER
import dev.dimension.flare.data.network.pixiv.PixivRankingMode
import dev.dimension.flare.data.network.pixiv.PixivRestrict
import dev.dimension.flare.data.network.pixiv.PixivService
import dev.dimension.flare.data.network.pixiv.api.createPixivAppResources
import dev.dimension.flare.data.network.pixiv.api.createPixivAuthResources
import dev.dimension.flare.data.network.pixiv.model.PixivUser
import dev.dimension.flare.data.network.pixiv.model.PixivUserDetailResponse
import dev.dimension.flare.data.network.pixiv.model.PixivUserProfile
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.UiMedia
import dev.dimension.flare.ui.model.UiStrings
import dev.dimension.flare.ui.model.asText
import dev.dimension.flare.ui.model.contentPostOrNull
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.encodedPath
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PixivTimelineConfigurationTest {
    @Test
    fun additionalRankingsAreOnlyInTheTabPicker() {
        val account = MicroBlogKey("test", "pixiv.net")
        val source = PixivDataSource(account, emptyFlow()) {}
        val builtInIds = source.builtInTimelineTabs.map { it.target.spec.id }
        val newIds =
            listOf(
                "pixiv.ranking.day_ai",
                "pixiv.ranking.day_r18",
                "pixiv.ranking.week_r18",
                "pixiv.ranking.day_r18_ai",
            )

        assertTrue(builtInIds.none { it in newIds })
        assertEquals(builtInIds + newIds, source.addableTimelineTabs.map { it.target.spec.id })
    }

    @Test
    fun followingFeedsCanJoinButRecommendationsCannot() {
        val service = PixivService()
        val account = MicroBlogKey("test", "pixiv.net")
        assertTrue(PixivHomeTimelineLoader(service, account).canJoinTimeline)
        for (restrict in PixivRestrict.entries) {
            assertTrue(PixivFollowingTimelineLoader(service, account, restrict).canJoinTimeline)
        }
        assertFalse(PixivDiscoverTimelineLoader(service, account).canJoinTimeline)
        for (mode in PixivRankingMode.entries) {
            assertFalse(PixivRankingTimelineLoader(service, account, mode).canJoinTimeline)
        }
    }

    @Test
    fun profileBookmarksUseAGalleryTabScopedToAccountAndAuthor() =
        runTest {
            val account = MicroBlogKey("100", "pixiv.net")
            val author = MicroBlogKey("200", "pixiv.net")
            val fullDetail =
                detailOf(
                    id = 200L,
                    illusts = 10,
                    manga = 3,
                    novels = 2,
                    bookmarks = 5,
                )
            val source = PixivDataSource(account, emptyFlow(), {}, service = null) { fullDetail }
            assertNotNull(source.capabilities.profile?.dynamicProfileTabs)

            val tabs = source.profileTabs(author)
            assertEquals(
                listOf(UiStrings.Illustrations, UiStrings.Manga, UiStrings.Novels, UiStrings.Favourite).map { it.asText() },
                tabs.map { it.name },
            )
            assertEquals(
                listOf(
                    ProfileTab.DisplayType.Gallery,
                    ProfileTab.DisplayType.Gallery,
                    ProfileTab.DisplayType.Timeline,
                    ProfileTab.DisplayType.Gallery,
                ),
                tabs.map { it.displayType },
            )
            val bookmarks = tabs.last()
            assertEquals(ProfileTab.DisplayType.Gallery, bookmarks.displayType)
            assertFalse(bookmarks.showAllImagesInGallery)
            assertNotEquals(bookmarks.id, source.profileTabs(MicroBlogKey("300", "pixiv.net")).last().id)

            val anotherAccount = PixivDataSource(MicroBlogKey("400", "pixiv.net"), emptyFlow(), {}, service = null) { fullDetail }
            assertNotEquals(bookmarks.id, anotherAccount.profileTabs(author).last().id)

            val cached = tabs.map { it.toCached() }
            assertEquals(cached, source.restoreProfileTabs(author, cached)?.map { it.toCached() })
            assertNull(source.restoreProfileTabs(author, emptyList()))
            assertNull(
                source.restoreProfileTabs(
                    author,
                    cached +
                        CachedProfileTab(
                            id = "pixiv_bookmark_private_$account",
                            displayType = ProfileTab.DisplayType.Gallery,
                            showAllImagesInGallery = false,
                        ),
                ),
            )
        }

    @Test
    fun profileTabsHideEmptyCategoriesAndFallbackWhenAllCountsAreZero() =
        runTest {
            val account = MicroBlogKey("100", "pixiv.net")
            val author = MicroBlogKey("200", "pixiv.net")

            val novelOnlySource =
                PixivDataSource(account, emptyFlow(), {}, service = null) {
                    detailOf(id = it, illusts = 0, manga = 0, novels = 4, bookmarks = 0)
                }
            assertEquals(
                listOf(UiStrings.Novels).map { it.asText() },
                novelOnlySource.profileTabs(author).map { it.name },
            )

            val emptyOtherSource =
                PixivDataSource(account, emptyFlow(), {}, service = null) {
                    detailOf(id = it, illusts = 0, manga = 0, novels = 0, bookmarks = 0)
                }
            assertEquals(
                listOf(UiStrings.Illustrations).map { it.asText() },
                emptyOtherSource.profileTabs(author).map { it.name },
            )
            assertEquals(
                listOf(UiStrings.PixivPrivateFavourites).map { it.asText() },
                emptyOtherSource.profileTabs(account).map { it.name },
            )
        }

    @Test
    fun ownProfileAddsPrivateFavouritesGalleryTabAndValidatesCache() =
        runTest {
            val account = MicroBlogKey("100", "pixiv.net")
            val source =
                PixivDataSource(account, emptyFlow(), {}, service = null) {
                    detailOf(id = it, illusts = 2, manga = 1, novels = 0, bookmarks = 3)
                }
            val ownTabs = source.profileTabs(account)

            assertEquals(
                listOf(
                    UiStrings.Illustrations,
                    UiStrings.Manga,
                    UiStrings.Favourite,
                    UiStrings.PixivPrivateFavourites,
                ).map { it.asText() },
                ownTabs.map { it.name },
            )
            val privateFavourites = ownTabs.last()
            assertEquals(ProfileTab.DisplayType.Gallery, privateFavourites.displayType)
            assertFalse(privateFavourites.showAllImagesInGallery)
            assertEquals(ownTabs.size, ownTabs.map { it.id }.distinct().size)

            val ownCached = ownTabs.map { it.toCached() }
            assertEquals(ownCached, source.restoreProfileTabs(account, ownCached)?.map { it.toCached() })
            assertNull(source.restoreProfileTabs(account, ownCached.dropLast(1)))
        }

    @Test
    fun userNovelTimelineLoaderDecodesRendersAndPaginatesNovels() =
        runTest {
            val nextUrl = "https://example.com/v1/user/novels?user_id=200&offset=30"
            val engine =
                MockEngine { request ->
                    assertEquals("/v1/user/novels", request.url.encodedPath)
                    assertEquals("200", request.url.parameters["user_id"])
                    val body =
                        if (request.url.parameters["offset"] == "30") {
                            """{"novels":[],"next_url":null}"""
                        } else {
                            """
                            {
                              "novels": [
                                {
                                  "id": 9001,
                                  "title": "Starlight <Chapter 1>",
                                  "caption": "Short synopsis",
                                  "x_restrict": 0,
                                  "image_urls": {
                                    "medium": "https://i.pximg.net/c/240x480/novel-cover.jpg",
                                    "large": "https://i.pximg.net/novel-cover.jpg"
                                  },
                                  "create_date": "2025-01-01T00:00:00+09:00",
                                  "tags": [{"name": "fantasy"}],
                                  "user": {
                                    "id": 200,
                                    "name": "Author",
                                    "account": "author200"
                                  },
                                  "total_view": 120,
                                  "total_bookmarks": 34,
                                  "is_bookmarked": true
                                }
                              ],
                              "next_url": "$nextUrl"
                            }
                            """.trimIndent()
                        }
                    respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
                }
            HttpClient(engine) { install(ContentNegotiation) { nullableFallbackJson() } }.use { client ->
                val api =
                    ktorfit {
                        baseUrl("https://example.com/")
                        httpClient(client)
                        converterFactories(ResponseConverterFactory())
                    }
                val loader =
                    PixivUserNovelTimelineLoader(
                        service = PixivService(api.createPixivAuthResources(), api.createPixivAppResources(), client),
                        accountKey = MicroBlogKey("100", "pixiv.net"),
                        userKey = MicroBlogKey("200", "pixiv.net"),
                    )
                val first = loader.load(30, PagingRequest.Refresh)
                val novelPost = assertNotNull(first.data.single().contentPostOrNull())
                assertEquals("novel:9001", novelPost.statusKey.id)
                assertEquals(
                    "https://www.pixiv.net/novel/show.php?id=9001",
                    assertIs<ClickEvent.Deeplink>(novelPost.clickEvent).url,
                )
                val cover = assertIs<UiMedia.Image>(novelPost.images.single())
                assertEquals("https://i.pximg.net/novel-cover.jpg", cover.url)
                assertEquals(PIXIV_IMAGE_REFERER, cover.customHeaders?.get("Referer"))
                assertEquals(nextUrl, first.nextKey)

                val second = loader.load(30, PagingRequest.Append(assertNotNull(first.nextKey)))
                assertNull(second.nextKey)
            }
        }

    private fun detailOf(
        id: Long,
        illusts: Long,
        manga: Long,
        novels: Long,
        bookmarks: Long,
    ): PixivUserDetailResponse =
        PixivUserDetailResponse(
            user = PixivUser(id = id, name = "User $id", account = "user$id"),
            profile =
                PixivUserProfile(
                    totalIllusts = illusts,
                    totalManga = manga,
                    totalNovels = novels,
                    totalIllustBookmarksPublic = bookmarks,
                ),
        )
}

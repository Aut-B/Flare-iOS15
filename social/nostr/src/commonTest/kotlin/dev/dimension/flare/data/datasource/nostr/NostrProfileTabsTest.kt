package dev.dimension.flare.data.datasource.nostr

import dev.dimension.flare.common.SwitchingServiceManager
import dev.dimension.flare.data.datasource.microblog.ProfileTab
import dev.dimension.flare.data.datasource.microblog.paging.PagingRequest
import dev.dimension.flare.data.network.nostr.QuartzTestRelays
import dev.dimension.flare.data.network.nostr.nostrTestEvent
import dev.dimension.flare.data.network.nostr.nostrTestSigner
import dev.dimension.flare.data.network.nostr.rustNostrKeyFixtures
import dev.dimension.flare.data.network.nostr.service
import dev.dimension.flare.data.network.nostr.toWireJson
import dev.dimension.flare.data.platform.NostrCredential
import dev.dimension.flare.data.platform.NostrSignerCredential
import dev.dimension.flare.di.startKoin
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiMedia
import dev.dimension.flare.ui.model.UiStrings
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.asText
import dev.dimension.flare.ui.model.asTimelinePostItem
import dev.dimension.flare.ui.model.contentPostOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonPrimitive
import org.koin.core.context.stopKoin
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class NostrProfileTabsTest {
    private val account = MicroBlogKey(nostrTestSigner().pubKey, "nostr")
    private val other = MicroBlogKey(nostrTestSigner(1).pubKey, "nostr")
    private val credential =
        NostrCredential(
            pubkeyHex = account.id,
            signer =
                NostrSignerCredential.LocalKey(
                    rustNostrKeyFixtures
                        .first()
                        .getValue("nsec")
                        .jsonPrimitive.content,
                ),
        )

    @AfterTest
    fun tearDown() = stopKoin()

    @Test
    fun profileTabsExposeAllSevenProtocolTabs() =
        runTest {
            withDataSource { source, _ ->
                val tabs = source.profileTabs(other)
                assertEquals(
                    listOf(
                        UiStrings.Posts,
                        UiStrings.PostsWithReplies,
                        UiStrings.Media,
                        UiStrings.Reposts,
                        UiStrings.Articles,
                        UiStrings.Liked,
                        UiStrings.Bookmark,
                    ).map { it.asText() },
                    tabs.map { it.name },
                )
                assertEquals(
                    listOf(
                        ProfileTab.DisplayType.Timeline,
                        ProfileTab.DisplayType.Timeline,
                        ProfileTab.DisplayType.Gallery,
                        ProfileTab.DisplayType.Timeline,
                        ProfileTab.DisplayType.Timeline,
                        ProfileTab.DisplayType.Timeline,
                        ProfileTab.DisplayType.Timeline,
                    ),
                    tabs.map { it.displayType },
                )
                assertEquals(tabs.size, tabs.map { it.id }.distinct().size)
            }
        }

    @Test
    fun postsExcludesRepliesWhilePostsWithRepliesIncludesThemAndAdvancesCursorFromRawEvents() =
        runTest {
            withDataSource { source, network ->
                val root = nostrTestEvent("root note", time = 100, author = 1)
                val target = nostrTestEvent("someone else's note", time = 90, author = 0)
                val reply =
                    nostrTestEvent(
                        content = "reply note",
                        time = 110,
                        author = 1,
                        tags = listOf(listOf("e", target.id, "", "reply")),
                    )
                val repost =
                    nostrTestEvent(
                        kind = 6,
                        content = target.toWireJson(),
                        time = 105,
                        author = 1,
                        tags = listOf(listOf("e", target.id)),
                    )
                network.storedEvents += listOf(root, target, reply, repost)

                val tabs = source.profileTabs(other)
                val postsTab = tabs.first { it.name == UiStrings.Posts.asText() }
                val repliesTab = tabs.first { it.name == UiStrings.PostsWithReplies.asText() }

                val postsPage = postsTab.loader.load(20, PagingRequest.Refresh)
                assertEquals(listOf(repost.id, root.id), postsPage.data.statusIds())
                assertEquals("99", postsPage.nextKey)

                val repliesPage = repliesTab.loader.load(20, PagingRequest.Refresh)
                assertEquals(listOf(reply.id, repost.id, root.id), repliesPage.data.statusIds())
                assertEquals("99", repliesPage.nextKey)
            }
        }

    @Test
    fun mediaTabLoadsKind1WithMediaAndNip68PictureAndNip71VideoEvents() =
        runTest {
            withDataSource { source, network ->
                val textOnly = nostrTestEvent("just text", time = 100, author = 1)
                val noteWithWebUrlTag =
                    nostrTestEvent(
                        content = "reading an article",
                        time = 100,
                        author = 1,
                        tags = listOf(listOf("url", "https://example.com/article")),
                    )
                val noteWithImage =
                    nostrTestEvent(
                        content = "check this out https://cdn.example/pic.jpg",
                        time = 101,
                        author = 1,
                    )
                val nip68Picture =
                    nostrTestEvent(
                        kind = 20,
                        content = "Sunset",
                        time = 102,
                        author = 1,
                        tags =
                            listOf(
                                listOf("title", "Evening"),
                                listOf("imeta", "url https://cdn.example/sunset.webp", "m image/webp", "dim 1200x800"),
                            ),
                    )
                val nip71Video =
                    nostrTestEvent(
                        kind = 21,
                        content = "Short clip",
                        time = 103,
                        author = 1,
                        tags =
                            listOf(
                                listOf(
                                    "imeta",
                                    "url https://cdn.example/clip",
                                    "m video/mp4",
                                    "image https://cdn.example/thumb.jpg",
                                ),
                            ),
                    )
                network.storedEvents += listOf(textOnly, noteWithWebUrlTag, noteWithImage, nip68Picture, nip71Video)

                val mediaTab = source.profileTabs(other).first { it.name == UiStrings.Media.asText() }
                val page = mediaTab.loader.load(20, PagingRequest.Refresh)
                assertEquals(listOf(nip71Video.id, nip68Picture.id, noteWithImage.id), page.data.statusIds())
                val videoMedia = assertIs<UiMedia.Video>(page.data[0].contentPostOrNull()?.images?.single())
                assertEquals("https://cdn.example/clip", videoMedia.url)
                assertEquals("https://cdn.example/thumb.jpg", videoMedia.thumbnailUrl)
                val pictureMedia = assertIs<UiMedia.Image>(page.data[1].contentPostOrNull()?.images?.single())
                assertEquals("https://cdn.example/sunset.webp", pictureMedia.url)
                assertEquals(1200f, pictureMedia.width)
                assertEquals(800f, pictureMedia.height)
            }
        }

    @Test
    fun repostsArticlesLikedAndBookmarksTabsResolveProtocolEvents() =
        runTest {
            withDataSource { source, network ->
                val targetPost = nostrTestEvent("liked post", time = 100, author = 0)
                val secondPost = nostrTestEvent("earlier liked post", time = 90, author = 0)
                val downvotedPost = nostrTestEvent("downvoted post", time = 95, author = 0)
                val repost =
                    nostrTestEvent(
                        kind = 6,
                        content = targetPost.toWireJson(),
                        time = 120,
                        author = 1,
                        tags = listOf(listOf("e", targetPost.id)),
                    )
                val article =
                    nostrTestEvent(
                        kind = 30023,
                        content = "Full article body",
                        time = 130,
                        author = 1,
                        tags =
                            listOf(
                                listOf("d", "hello-nostr"),
                                listOf("title", "Hello Nostr"),
                                listOf("summary", "A quick summary"),
                                listOf("image", "https://cdn.example/cover.png"),
                                listOf("published_at", "125"),
                            ),
                    )
                val likeOlder =
                    nostrTestEvent(
                        kind = 7,
                        content = "+",
                        time = 140,
                        author = 1,
                        tags = listOf(listOf("e", secondPost.id)),
                    )
                val likeNewer =
                    nostrTestEvent(
                        kind = 7,
                        content = "🤙",
                        time = 150,
                        author = 1,
                        tags = listOf(listOf("e", targetPost.id)),
                    )
                val dislike =
                    nostrTestEvent(
                        kind = 7,
                        content = "-",
                        time = 155,
                        author = 1,
                        tags = listOf(listOf("e", downvotedPost.id)),
                    )
                val bookmarks =
                    nostrTestEvent(
                        kind = 10003,
                        content = "",
                        time = 160,
                        author = 1,
                        tags =
                            listOf(
                                listOf("e", secondPost.id),
                                listOf("a", "30023:${other.id}:hello-nostr"),
                            ),
                    )
                network.storedEvents +=
                    listOf(
                        targetPost,
                        secondPost,
                        downvotedPost,
                        repost,
                        article,
                        likeOlder,
                        likeNewer,
                        dislike,
                        bookmarks,
                    )

                val tabs = source.profileTabs(other)

                val repostsPage = tabs.first { it.name == UiStrings.Reposts.asText() }.loader.load(20, PagingRequest.Refresh)
                assertEquals(listOf(repost.id), repostsPage.data.statusIds())

                val articlesPage = tabs.first { it.name == UiStrings.Articles.asText() }.loader.load(20, PagingRequest.Refresh)
                assertEquals(listOf(article.id), articlesPage.data.statusIds())
                val renderedArticle = assertNotNull(articlesPage.data.single().contentPostOrNull())
                assertEquals("https://cdn.example/cover.png", renderedArticle.images.single().url)
                assertEquals(125L, renderedArticle.createdAt.value.epochSeconds)

                val likedPage = tabs.first { it.name == UiStrings.Liked.asText() }.loader.load(20, PagingRequest.Refresh)
                assertEquals(listOf(targetPost.id, secondPost.id), likedPage.data.statusIds())
                assertEquals("139", likedPage.nextKey)

                val bookmarksPage = tabs.first { it.name == UiStrings.Bookmark.asText() }.loader.load(20, PagingRequest.Refresh)
                assertEquals(listOf(article.id, secondPost.id), bookmarksPage.data.statusIds())
                assertNull(bookmarksPage.nextKey)
            }
        }

    private fun List<UiTimelineV2>.statusIds(): List<String?> =
        map { item ->
            item.asTimelinePostItem()?.post?.statusKey?.id
                ?: item.contentPostOrNull()?.statusKey?.id
        }

    private suspend fun TestScope.withDataSource(block: suspend (NostrDataSource, QuartzTestRelays) -> Unit) {
        stopKoin()
        startKoin().koin.declare<CoroutineScope>(backgroundScope)
        QuartzTestRelays(this).use { network ->
            val credentials = MutableStateFlow(credential.copy(relays = network.relays.map { it.url }))
            val manager = SwitchingServiceManager(credentials, backgroundScope) { network.service(it) }
            NostrDataSource(account, credentials, manager).use { block(it, network) }
        }
    }
}

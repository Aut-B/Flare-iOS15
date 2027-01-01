package dev.dimension.flare.data.network.rss

import com.fleeksoft.ksoup.Ksoup
import dev.dimension.flare.data.database.app.model.RssDisplayMode
import dev.dimension.flare.data.network.rss.model.Feed
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.mapper.fromRss
import dev.dimension.flare.ui.model.mapper.render
import dev.dimension.flare.ui.route.DeeplinkRoute
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RssArticleLoadingTest {
    @Test
    fun httpErrorsFallBackButSuccessfulExtractionWins() =
        runTest {
            for (status in listOf(301, 404, 500)) {
                val client = mockClient { respond("<h1>Error page</h1>", HttpStatusCode.fromValue(status)) }
                try {
                    val result =
                        Readability(
                            client,
                            StandardTestDispatcher(testScheduler),
                        ).load("https://example.com/a", title = "Feed title", fallbackHtml = "<p>Feed <b>content</b></p>")
                    assertEquals("Feed title", result.title)
                    assertEquals("Feed content", result.textContent)
                } finally {
                    client.close()
                }
            }
            val client = mockClient { respond(ARTICLE) }
            try {
                val result =
                    Readability(
                        client,
                        StandardTestDispatcher(testScheduler),
                    ).load("https://example.com/a", fallbackHtml = "<p>Feed content</p>")
                assertEquals("Extracted title", result.title)
                assertTrue(result.textContent.contains("Actual article"))
            } finally {
                client.close()
            }
        }

    @Test
    fun descriptionModeDoesNotFetchAndImageOnlyFeedIsUsable() =
        runTest {
            val client = mockClient { error("Description mode must not fetch") }
            try {
                val reader = Readability(client, StandardTestDispatcher(testScheduler))
                assertEquals("Feed content", reader.load("https://example.com", descriptionHtml = "<p>Feed content</p>").textContent)
                assertTrue(
                    reader.load("https://example.com", descriptionHtml = "<img src='https://example.com/a.jpg'>").content.contains("img"),
                )
                assertFailsWith<ArticleExtractionException> { reader.load("https://example.com", descriptionHtml = "<p> </p>") }
            } finally {
                client.close()
            }
        }

    @Test
    fun timeoutFallsBackAndCancellationDoesNot() =
        runTest {
            val slowClient =
                mockClient {
                    delay(20_000)
                    respond(ARTICLE)
                }
            try {
                assertEquals(
                    "Feed",
                    Readability(
                        slowClient,
                        StandardTestDispatcher(testScheduler),
                    ).load("https://example.com", fallbackHtml = "Feed").textContent,
                )
            } finally {
                slowClient.close()
            }
            val cancelledClient = mockClient { throw CancellationException("Leaving article") }
            try {
                assertFailsWith<CancellationException> {
                    Readability(cancelledClient, StandardTestDispatcher(testScheduler)).load("https://example.com", fallbackHtml = "Feed")
                }
            } finally {
                cancelledClient.close()
            }
        }

    @Test
    fun emptyFallbackPreservesOriginalFailure() =
        runTest {
            val failure = IllegalStateException("Network unavailable")
            val client = mockClient { throw failure }
            try {
                val result =
                    runCatching {
                        Readability(
                            client,
                            StandardTestDispatcher(testScheduler),
                        ).load("https://example.com", fallbackHtml = "<script>oops()</script><p> </p>")
                    }
                assertTrue(result.exceptionOrNull() is IllegalStateException)
                assertEquals(failure.message, result.exceptionOrNull()?.message)
            } finally {
                client.close()
            }
        }

    @Test
    fun extractionUsesFinalUrlAfterRedirects() =
        runTest {
            val client =
                mockClient { request ->
                    if (request.url.encodedPath == "/old") {
                        respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://example.com/new/article"))
                    } else {
                        respond(ARTICLE.replace("</p>", "<img src='image.jpg'></p>"))
                    }
                }
            try {
                assertTrue(
                    Readability(
                        client,
                        StandardTestDispatcher(testScheduler),
                    ).extract("https://example.com/old").content.contains("https://example.com/new/image.jpg"),
                )
            } finally {
                client.close()
            }
        }

    @Test
    fun encodedContentAndOriginalProtocolSurviveNavigation() {
        val feed =
            parseFeedText(
                """
                <rss version="2.0" xmlns:content="http://purl.org/rss/1.0/modules/content/">
                  <channel><title>Feed</title><link>http://example.com</link>
                    <item><title>Title</title><link>http://example.com/a</link><description>Summary</description>
                      <content:encoded><![CDATA[<p>Full feed article</p>]]></content:encoded>
                    </item>
                  </channel>
                </rss>
                """.trimIndent(),
            ) as Feed.Rss20
        val item =
            feed.channel.items
                .single()
                .render("Feed", null, RssDisplayMode.FULL_CONTENT) as UiTimelineV2.Feed
        val route = DeeplinkRoute.parse((item.clickEvent as ClickEvent.Deeplink).url) as DeeplinkRoute.Rss.Detail
        assertEquals("http://example.com/a", route.url)
        assertEquals("<p>Full feed article</p>", route.fallbackHtml)
        assertEquals(null, route.descriptionHtml)
        assertEquals(MicroBlogKey.fromRss("https://example.com/a"), item.statusKey)
        assertEquals("http://example.com/feed", "http://example.com/feed".toRssWebUrl())
    }

    @Test
    fun rdfEncodedContentSurvivesNavigationRecommendationAndFailedExtraction() =
        runTest {
            val feed =
                parseFeedText(
                    """
                    <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#"
                             xmlns="http://purl.org/rss/1.0/" xmlns:content="http://purl.org/rss/1.0/modules/content/">
                      <channel rdf:about="http://example.com/feed"><title>Feed</title><link>http://example.com</link></channel>
                      <item rdf:about="http://example.com/a"><title>Title</title><link>http://example.com/a</link>
                        <content:encoded><![CDATA[<p>Full RDF article</p>]]></content:encoded>
                      </item>
                    </rdf:RDF>
                    """.trimIndent(),
                ) as Feed.RDF
            val item = feed.items.single().render("Feed", null, RssDisplayMode.FULL_CONTENT) as UiTimelineV2.Feed
            val route = DeeplinkRoute.parse((item.clickEvent as ClickEvent.Deeplink).url) as DeeplinkRoute.Rss.Detail
            assertEquals("<p>Full RDF article</p>", item.descriptionHtml)
            assertEquals(item.descriptionHtml, route.fallbackHtml)
            assertEquals("http://example.com/a", route.url)

            val client = mockClient { respond("Not found", HttpStatusCode.NotFound) }
            try {
                val reader = Readability(client, StandardTestDispatcher(testScheduler))
                assertEquals(RssDisplayMode.DESCRIPTION_ONLY, recommendRssDisplayMode(feed, reader::extract))
                assertEquals("Full RDF article", reader.load(route.url, fallbackHtml = route.fallbackHtml).textContent)
            } finally {
                client.close()
            }
        }

    @Test
    fun rdfPrefersUsableEncodedContentAndFallsBackToDescription() =
        runTest {
            for ((encoded, expected) in listOf("<p>Full article</p>" to "<p>Full article</p>", "<p> </p>" to "Summary")) {
                val entry = Feed.RDF.Item("Title", "https://example.com/a", description = "Summary", contentEncoded = encoded)
                val feed = Feed.RDF(Feed.RDF.Channel("Feed", "https://example.com"), listOf(entry))
                val item = entry.render("Feed", null, RssDisplayMode.DESCRIPTION_ONLY) as UiTimelineV2.Feed
                val route = DeeplinkRoute.parse((item.clickEvent as ClickEvent.Deeplink).url) as DeeplinkRoute.Rss.Detail
                assertEquals(expected, route.descriptionHtml)
                assertEquals(RssDisplayMode.DESCRIPTION_ONLY, recommendRssDisplayMode(feed) { throw ArticleExtractionException() })
            }
        }

    @Test
    fun atomAndRdfAlsoPreserveOriginalProtocol() {
        val atom =
            parseFeedText(
                """<feed><id>feed</id><title>Feed</title><updated>2025-01-01T00:00:00Z</updated>
          <entry><id>entry</id><title>Title</title><updated>2025-01-01T00:00:00Z</updated>
            <link rel="self" href="https://example.com/api"/><link rel="alternate" href="http://example.com/article"/>
            <content type="html">&lt;p&gt;Article&lt;/p&gt;</content>
          </entry></feed>""",
            ) as Feed.Atom
        val atomItem = atom.entries.single().render("Feed", null, RssDisplayMode.FULL_CONTENT) as UiTimelineV2.Feed
        val rdfItem =
            Feed.RDF
                .Item(
                    "Title",
                    "http://example.com/article",
                    "Content",
                ).render("Feed", null, RssDisplayMode.OPEN_IN_BROWSER) as UiTimelineV2.Feed
        assertEquals("http://example.com/article", atomItem.url)
        assertEquals("http://example.com/article", rdfItem.url)
    }

    @Test
    fun embeddedHtmlUnwrapsNoscriptImagesWithoutDuplicatingOrKeepingWarnings() =
        runTest {
            val client = mockClient { error("Description mode must not fetch") }
            try {
                val reader = Readability(client, StandardTestDispatcher(testScheduler))
                val html =
                    """
                    <p>Lead paragraph</p>
                    <img class="lazyload" alt="Hero" src="data:image/svg+xml;base64,PHN2Zz48L3N2Zz4=" data-src="/img/hero.jpg">
                    <noscript><img src="/img/hero.jpg" loading="lazy"></noscript>
                    <img src="https://cdn.example.com/already.jpg">
                    <noscript><img src="https://cdn.example.com/already.jpg"></noscript>
                    <noscript><img src="https://cdn.example.com/standalone.png" alt="Standalone"></noscript>
                    <noscript><p>Please enable JavaScript</p></noscript>
                    """.trimIndent()
                val doc = reader.load("https://example.com/posts/1", descriptionHtml = html)
                val parsed = Ksoup.parseBodyFragment(doc.content).body()
                val imgs = parsed.select("img")

                assertEquals(0, parsed.select("noscript").size)
                assertFalse(doc.content.contains("Please enable JavaScript"))
                assertEquals(
                    listOf(
                        "https://example.com/img/hero.jpg",
                        "https://cdn.example.com/already.jpg",
                        "https://cdn.example.com/standalone.png",
                    ),
                    imgs.map { it.attr("src") },
                )
                assertEquals("Hero", imgs[0].attr("alt"))
                assertTrue(imgs.none { it.hasAttr("loading") })
            } finally {
                client.close()
            }
        }

    @Test
    fun embeddedHtmlPromotesLazyAttributesResolvesRelativeUrlsAndPreservesStandaloneDataImage() =
        runTest {
            val client = mockClient { error("Description mode must not fetch") }
            try {
                val reader = Readability(client, StandardTestDispatcher(testScheduler))
                val html =
                    """
                    <img data-lazy-src="//cdn.example.com/one.jpg" data-lazy-srcset="//cdn.example.com/w_400,q_auto/one.jpg 1x, /local/two.jpg 2x" loading="lazy">
                    <img src="data:image/gif;base64,R0lGODlhAQABAAAAACw=" data-original="images/three.webp">
                    <img src="data:image/png;base64,iVBORw0KGgo=" alt="Inline">
                    <picture>
                      <source data-srcset="/pic/a.avif 1x, //cdn.example.com/pic/b.avif 2x">
                      <img src="images/fallback.jpg" loading="lazy">
                    </picture>
                    """.trimIndent()
                val doc = reader.load("https://example.com/blog/entry.html", descriptionHtml = html)
                val parsed = Ksoup.parseBodyFragment(doc.content).body()
                val imgs = parsed.select("img")
                val source = parsed.selectFirst("picture > source")

                assertEquals("https://cdn.example.com/one.jpg", imgs[0].attr("src"))
                assertEquals(
                    "https://cdn.example.com/w_400,q_auto/one.jpg 1x, https://example.com/local/two.jpg 2x",
                    imgs[0].attr("srcset"),
                )
                assertEquals("https://example.com/blog/images/three.webp", imgs[1].attr("src"))
                assertEquals("data:image/png;base64,iVBORw0KGgo=", imgs[2].attr("src"))
                assertEquals("https://example.com/blog/images/fallback.jpg", imgs[3].attr("src"))
                assertEquals(
                    "https://example.com/pic/a.avif 1x, https://cdn.example.com/pic/b.avif 2x",
                    source?.attr("srcset"),
                )
                assertTrue(imgs.none { it.hasAttr("loading") })
            } finally {
                client.close()
            }
        }

    @Test
    fun imageOnlyDataSrcHtmlCountsAsUsableRssContent() =
        runTest {
            val client = mockClient { error("Description mode must not fetch") }
            try {
                val reader = Readability(client, StandardTestDispatcher(testScheduler))
                val doc =
                    reader.load(
                        "https://example.com/gallery/1",
                        descriptionHtml = """<img data-src="/photos/1.jpg">""",
                    )
                val img = Ksoup.parseBodyFragment(doc.content).body().selectFirst("img")
                assertEquals("https://example.com/photos/1.jpg", img?.attr("src"))
            } finally {
                client.close()
            }
        }

    @Test
    fun feedThumbnailPrefersRealLazyOrResolvedUrlOverDataPlaceholder() {
        val item =
            Feed.Rss20
                .Item(
                    title = "Photo Post",
                    link = "https://example.com/posts/42",
                    description =
                        """
                        <p>Summary</p>
                        <img src="data:image/svg+xml;base64,PHN2Zz4=" data-src="/media/cover.jpg">
                        """.trimIndent(),
                ).render("Feed", null, RssDisplayMode.DESCRIPTION_ONLY) as UiTimelineV2.Feed
        assertEquals("https://example.com/media/cover.jpg", item.media?.url)
    }

    @Test
    fun noscriptUnwrappingSanitizesActiveContentAndDeduplicatesPictureOrFigure() =
        runTest {
            val client = mockClient { error("Description mode must not fetch") }
            try {
                val reader = Readability(client, StandardTestDispatcher(testScheduler))
                val html =
                    """
                    <img src="https://cdn.example.com/same.jpg">
                    <noscript><picture><source srcset="https://cdn.example.com/same.avif 1x"><img src="https://cdn.example.com/same.jpg"></picture></noscript>
                    <noscript>
                      <figure onclick="alert(1)">
                        <img src="/img/safe.jpg" onerror="alert(2)">
                        <script>evil()</script>
                        <iframe src="https://evil.example/frame"></iframe>
                      </figure>
                    </noscript>
                    <noscript><iframe src="https://evil.example/tracker"></iframe></noscript>
                    """.trimIndent()
                val doc = reader.load("https://example.com/posts/1", descriptionHtml = html)
                val parsed = Ksoup.parseBodyFragment(doc.content).body()

                assertEquals(0, parsed.select("noscript, script, iframe").size)
                assertEquals(
                    listOf("https://cdn.example.com/same.jpg", "https://example.com/img/safe.jpg"),
                    parsed.select("img").map { it.attr("src") },
                )
                assertFalse(parsed.selectFirst("figure")?.hasAttr("onclick") ?: true)
                assertFalse(parsed.select("img")[1].hasAttr("onerror"))
            } finally {
                client.close()
            }
        }

    @Test
    fun warningOnlyNoscriptIsNotUsableContentWhileDataSrcsetIsUsable() =
        runTest {
            val client = mockClient { error("Description mode must not fetch") }
            try {
                val reader = Readability(client, StandardTestDispatcher(testScheduler))
                assertFailsWith<ArticleExtractionException> {
                    reader.load(
                        "https://example.com/posts/empty",
                        descriptionHtml = "<noscript><p>Please enable JavaScript</p></noscript>",
                    )
                }
                val doc =
                    reader.load(
                        "https://example.com/posts/srcset",
                        descriptionHtml = """<img data-srcset="/img/a.jpg, /img/b.jpg 2x">""",
                    )
                assertEquals(
                    "https://example.com/img/a.jpg, https://example.com/img/b.jpg 2x",
                    Ksoup
                        .parseBodyFragment(doc.content)
                        .body()
                        .selectFirst("img")
                        ?.attr("srcset"),
                )
            } finally {
                client.close()
            }
        }

    @Test
    fun feedThumbnailRejectsNonHttpSchemesAndFallsBackToSrcsetOrResolvedMedia() {
        val unsafeItem =
            Feed.Rss20
                .Item(
                    title = "Unsafe",
                    link = "https://example.com/posts/1",
                    description = """<img src="file:///etc/passwd"><img src="javascript:alert(1)">""",
                    mediaContent = listOf(Feed.Rss20.Media(url = "file:///etc/hosts")),
                ).render("Feed", null, RssDisplayMode.DESCRIPTION_ONLY) as UiTimelineV2.Feed
        assertEquals(null, unsafeItem.media)

        val srcsetItem =
            Feed.Rss20
                .Item(
                    title = "Srcset",
                    link = "https://example.com/posts/2",
                    description = """<img data-srcset="/img/thumb.webp 1x, //cdn.example.com/thumb@2x.webp 2x">""",
                ).render("Feed", null, RssDisplayMode.DESCRIPTION_ONLY) as UiTimelineV2.Feed
        assertEquals("https://example.com/img/thumb.webp", srcsetItem.media?.url)

        val fallbackItem =
            Feed.Rss20
                .Item(
                    title = "Media fallback",
                    link = "https://example.com/posts/3",
                    description = "<p>Text only</p>",
                    mediaContent = listOf(Feed.Rss20.Media(url = "/media/card.png")),
                ).render("Feed", null, RssDisplayMode.DESCRIPTION_ONLY) as UiTimelineV2.Feed
        assertEquals("https://example.com/media/card.png", fallbackItem.media?.url)
    }
}

internal val ARTICLE =
    """
    <html><head><title>Extracted title</title></head><body><article><p>
    ${"Actual article with enough readable content. ".repeat(30)}
    </p></article></body></html>
    """.trimIndent()

private fun TestScope.mockClient(handler: MockRequestHandler): HttpClient =
    HttpClient(
        MockEngine(
            MockEngineConfig().apply {
                dispatcher = StandardTestDispatcher(testScheduler)
                addHandler(handler)
            },
        ),
    )

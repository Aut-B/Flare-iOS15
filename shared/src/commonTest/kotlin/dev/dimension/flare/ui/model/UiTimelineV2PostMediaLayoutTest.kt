package dev.dimension.flare.ui.model

import dev.dimension.flare.data.model.PostMediaLayout
import kotlinx.collections.immutable.persistentListOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class UiTimelineV2PostMediaLayoutTest {
    @Test
    fun preferredMediaLayoutDefaultsToGridAndInvalidatesRenderHashes() {
        val gridPost = createSamplePost(id = "post-1")
        assertEquals(PostMediaLayout.Grid, gridPost.preferredMediaLayout)

        val carouselPost = gridPost.copy(preferredMediaLayout = PostMediaLayout.Carousel)
        assertNotEquals(gridPost.renderHash, carouselPost.renderHash)

        val outerBase = createSamplePost(id = "outer-1")
        val itemWithGridQuote =
            UiTimelineV2.TimelinePostItem(
                post = outerBase,
                presentation = UiTimelineV2.PostPresentation(quotes = persistentListOf(gridPost)),
            )
        val itemWithCarouselQuote =
            UiTimelineV2.TimelinePostItem(
                post = outerBase,
                presentation = UiTimelineV2.PostPresentation(quotes = persistentListOf(carouselPost)),
            )
        assertNotEquals(itemWithGridQuote.renderHash, itemWithCarouselQuote.renderHash)
    }
}

package dev.dimension.flare.data.datasource.fanbox

import dev.dimension.flare.data.datasource.microblog.SearchTabKind
import dev.dimension.flare.data.platform.FanboxCredential
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiStrings
import dev.dimension.flare.ui.model.asText
import kotlinx.coroutines.flow.flowOf
import kotlin.test.Test
import kotlin.test.assertEquals

class FanboxSearchTabsTest {
    @Test
    fun searchTabsReturnPostsAndCreators() {
        val source =
            FanboxDataSource(
                accountKey = MicroBlogKey("test", "fanbox.cc"),
                credentialFlow = flowOf(FanboxCredential(sessionId = "test", userId = "test")),
            )

        assertEquals(listOf("posts", "creators"), source.searchTabs("").map { it.id })

        val tabs = source.searchTabs("art")
        assertEquals(listOf("posts", "creators"), tabs.map { it.id })
        assertEquals(listOf(SearchTabKind.Timeline, SearchTabKind.Users), tabs.map { it.kind })
        assertEquals(listOf(UiStrings.Posts, UiStrings.Creators).map { it.asText() }, tabs.map { it.title })
    }
}

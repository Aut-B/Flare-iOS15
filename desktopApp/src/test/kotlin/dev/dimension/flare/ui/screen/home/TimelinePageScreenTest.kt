package dev.dimension.flare.ui.screen.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.dimension.flare.LocalWindowPadding
import dev.dimension.flare.common.PagingState
import dev.dimension.flare.common.collectPagingState
import dev.dimension.flare.data.model.GalleryContentDisplay
import dev.dimension.flare.data.model.TimelineDisplayMode
import dev.dimension.flare.data.model.appearance.GlobalAppearance
import dev.dimension.flare.data.model.appearance.TimelineAppearance
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.component.LocalGlobalAppearance
import dev.dimension.flare.ui.component.LocalNetworkImageAllowHardware
import dev.dimension.flare.ui.component.LocalTimelineAppearance
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.UiText
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.UiTranslatableText
import dev.dimension.flare.ui.presenter.TimelinePagePresenter
import dev.dimension.flare.ui.render.toUi
import dev.dimension.flare.ui.render.toUiPlainText
import dev.dimension.flare.ui.route.DeeplinkRoute
import dev.dimension.flare.ui.route.TimelinePageDisplay
import dev.dimension.flare.ui.theme.FlareTheme
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.math.roundToInt
import kotlin.time.Instant

class TimelinePageScreenTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun gridTimelinePageEnablesGalleryMultiColumnEvenUnderGlobalPlainMode() {
        val posts = samplePosts(4)
        val page = samplePage(TimelinePageDisplay.Grid)

        compose.setContent {
            val pagingState by remember { flowOf(posts) }.collectPagingState()
            val listState = rememberLazyStaggeredGridState()
            FlareTheme(isDarkTheme = false) {
                CompositionLocalProvider(
                    LocalGlobalAppearance provides GlobalAppearance(),
                    LocalWindowPadding provides PaddingValues(0.dp),
                    LocalNetworkImageAllowHardware provides false,
                    LocalDensity provides Density(1f),
                    LocalTimelineAppearance provides
                        TimelineAppearance(
                            timelineDisplayMode = TimelineDisplayMode.Plain,
                            galleryContentDisplay = GalleryContentDisplay.Show,
                        ),
                ) {
                    Box(Modifier.width(600.dp).height(600.dp)) {
                        TimelinePageContent(
                            page = page,
                            state = fakeState(pagingState),
                            list = listState,
                        )
                    }
                }
            }
        }
        compose.waitForIdle()

        val leftPositions =
            posts
                .map { post ->
                    compose
                        .onNodeWithTag("timeline-item:${post.stableItemKey}", useUnmergedTree = true)
                        .fetchSemanticsNode()
                        .boundsInRoot
                        .left
                        .roundToInt()
                }.distinct()

        assertTrue(
            "Expected multiple gallery columns for Grid TimelinePage, got left positions: $leftPositions",
            leftPositions.size > 1,
        )
    }

    @Test
    fun listTimelinePageStaysSingleColumnEvenUnderGlobalGalleryMode() {
        val posts = samplePosts(4)
        val page = samplePage(TimelinePageDisplay.List)

        compose.setContent {
            val pagingState by remember { flowOf(posts) }.collectPagingState()
            val listState = rememberLazyStaggeredGridState()
            FlareTheme(isDarkTheme = false) {
                CompositionLocalProvider(
                    LocalGlobalAppearance provides GlobalAppearance(),
                    LocalWindowPadding provides PaddingValues(0.dp),
                    LocalNetworkImageAllowHardware provides false,
                    LocalDensity provides Density(1f),
                    LocalTimelineAppearance provides
                        TimelineAppearance(
                            timelineDisplayMode = TimelineDisplayMode.Gallery,
                            galleryContentDisplay = GalleryContentDisplay.Show,
                        ),
                ) {
                    Box(Modifier.width(600.dp).height(600.dp)) {
                        TimelinePageContent(
                            page = page,
                            state = fakeState(pagingState),
                            list = listState,
                        )
                    }
                }
            }
        }
        compose.waitForIdle()

        val leftPositions =
            posts
                .map { post ->
                    compose
                        .onNodeWithTag("timeline-item:${post.stableItemKey}", useUnmergedTree = true)
                        .fetchSemanticsNode()
                        .boundsInRoot
                        .left
                        .roundToInt()
                }.distinct()

        assertEquals(
            "Expected single column for List TimelinePage even under global Gallery mode, got: $leftPositions",
            1,
            leftPositions.size,
        )
    }

    private fun samplePage(display: TimelinePageDisplay): DeeplinkRoute.Timeline.Page =
        DeeplinkRoute.Timeline.Page(
            accountType = AccountType.Guest,
            pluginId = "dev.example.manga",
            platformId = "MangaExample",
            packageHash = "hash",
            pageId = "tag-manga",
            title = UiText.Raw("Sci-Fi"),
            parameters = mapOf("tag" to "sci-fi"),
            display = display,
        )

    private fun samplePosts(count: Int): List<UiTimelineV2> =
        (1..count).map { index ->
            UiTimelineV2.Post(
                platformId = "MangaExample",
                images = persistentListOf(),
                sensitive = false,
                contentWarning = null,
                user = null,
                content = UiTranslatableText("Series $index".toUiPlainText()),
                actions = persistentListOf(),
                poll = null,
                statusKey = MicroBlogKey("post-$index", "manga.example"),
                card = null,
                createdAt = Instant.fromEpochMilliseconds(index * 1_000L).toUi(),
                clickEvent = ClickEvent.Noop,
                accountType = AccountType.Guest,
                itemKey = "post-$index",
                preferredShowGalleryContent = true,
            )
        }

    private fun fakeState(pagingState: PagingState<UiTimelineV2>): TimelinePagePresenter.State =
        object : TimelinePagePresenter.State {
            override val listState: PagingState<UiTimelineV2> = pagingState
            override val isRefreshing: Boolean = false

            override fun setActive(active: Boolean) = Unit

            override fun refreshSync() = Unit

            override suspend fun refreshSuspend() = Unit
        }
}

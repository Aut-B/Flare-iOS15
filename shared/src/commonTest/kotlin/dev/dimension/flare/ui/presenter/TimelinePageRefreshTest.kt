package dev.dimension.flare.ui.presenter

import androidx.compose.runtime.mutableStateOf
import app.cash.molecule.RecompositionMode
import app.cash.molecule.moleculeFlow
import dev.dimension.flare.RobolectricTest
import dev.dimension.flare.common.PagingState
import dev.dimension.flare.data.model.GalleryContentDisplay
import dev.dimension.flare.data.model.TimelineDisplayMode
import dev.dimension.flare.data.model.appearance.TimelineAppearance
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.UiText
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.UiTranslatableText
import dev.dimension.flare.ui.presenter.home.TimelineState
import dev.dimension.flare.ui.render.toUi
import dev.dimension.flare.ui.render.toUiPlainText
import dev.dimension.flare.ui.route.DeeplinkRoute
import dev.dimension.flare.ui.route.TimelinePageDisplay
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class TimelinePageRefreshTest : RobolectricTest() {
    @Test
    fun allowsGalleryModeAndAppearanceRespectPageDisplay() {
        val listPage =
            DeeplinkRoute.Timeline.Page(
                accountType = AccountType.Guest,
                pluginId = "example",
                platformId = "example",
                packageHash = "hash",
                pageId = "tag",
                title = UiText.Raw("Sci-Fi"),
            )
        val gridPage = listPage.copy(display = TimelinePageDisplay.Grid)

        assertFalse(TimelinePagePresenter.allowsGalleryMode(listPage))
        assertTrue(TimelinePagePresenter.allowsGalleryMode(gridPage))

        val globalGallery =
            TimelineAppearance(
                timelineDisplayMode = TimelineDisplayMode.Gallery,
                galleryContentDisplay = GalleryContentDisplay.Show,
                showMedia = false,
                expandContentWarning = true,
                lineLimit = 6,
            )
        val listResolved = TimelinePagePresenter.appearance(globalGallery, listPage)
        assertEquals(TimelineDisplayMode.Gallery, listResolved.timelineDisplayMode)
        assertEquals(Int.MAX_VALUE, listResolved.lineLimit)

        val globalPlain =
            TimelineAppearance(
                timelineDisplayMode = TimelineDisplayMode.Plain,
                galleryContentDisplay = GalleryContentDisplay.Show,
                showMedia = false,
                expandContentWarning = true,
                lineLimit = 6,
            )
        val gridResolved = TimelinePagePresenter.appearance(globalPlain, gridPage)
        assertEquals(TimelineDisplayMode.Gallery, gridResolved.timelineDisplayMode)
        assertEquals(Int.MAX_VALUE, gridResolved.lineLimit)
        assertEquals(GalleryContentDisplay.Show, gridResolved.galleryContentDisplay)
        assertEquals(false, gridResolved.showMedia)
        assertEquals(true, gridResolved.expandContentWarning)

        val listUnderPlain = TimelinePagePresenter.appearance(globalPlain, listPage)
        assertEquals(TimelineDisplayMode.Plain, listUnderPlain.timelineDisplayMode)
        assertEquals(Int.MAX_VALUE, listUnderPlain.lineLimit)

        val globalCard = globalPlain.copy(timelineDisplayMode = TimelineDisplayMode.Card)
        val listUnderCard = TimelinePagePresenter.appearance(globalCard, listPage)
        assertEquals(TimelineDisplayMode.Card, listUnderCard.timelineDisplayMode)
        assertEquals(Int.MAX_VALUE, listUnderCard.lineLimit)
    }

    @Test
    fun onlyPreviewsForTheCurrentReplyPageAreClearedFromItsAnchor() {
        val key = MicroBlogKey("comment", "example.org")
        val parent =
            UiTimelineV2.Post(
                platformId = "example",
                images = persistentListOf(),
                sensitive = false,
                contentWarning = null,
                user = null,
                content = UiTranslatableText("Parent".toUiPlainText()),
                actions = persistentListOf(),
                poll = null,
                statusKey = key,
                card = null,
                createdAt = Instant.fromEpochMilliseconds(0).toUi(),
                clickEvent = ClickEvent.Noop,
                accountType = AccountType.Guest,
            )
        val page =
            DeeplinkRoute.Timeline.Page(
                accountType = AccountType.Guest,
                pluginId = "example",
                platformId = "example",
                packageHash = "",
                pageId = "comment_replies",
                title = UiText.Raw("Replies"),
                parameters = mapOf("commentId" to key.id),
                detailStatusKey = key,
            )
        val quote = parent.copy(statusKey = MicroBlogKey("quote", key.host))
        val target = ClickEvent.Deeplink(page.copy(parameters = page.parameters + ("rootStatusId" to "root")))
        val child = parent.copy(statusKey = MicroBlogKey("child", key.host), clickEvent = target)
        val preview = UiTimelineV2.ReplyPreview(persistentListOf(child), target)
        val item =
            UiTimelineV2.TimelinePostItem(
                parent,
                UiTimelineV2.PostPresentation(quotes = persistentListOf(quote), replyPreview = preview),
            )

        val onReplyPage = item.withoutRepliesOnPage(page).presentation
        assertNull(onReplyPage.replyPreview)
        assertEquals(listOf(quote), onReplyPage.quotes)
        assertEquals(item, item.withoutRepliesOnPage(page.copy(pageId = "context")))
        assertEquals(item, item.withoutRepliesOnPage(page.copy(parameters = page.parameters + ("rootStatusId" to "another"))))
        val inlineItem = item.copy(presentation = item.presentation.copy(replyPreview = preview.copy(target = null)))
        assertEquals(inlineItem, inlineItem.withoutRepliesOnPage(page))
        val legacyItem = item.copy(presentation = item.presentation.copy(quotes = persistentListOf(quote, child), replyPreview = null))
        assertEquals(listOf(quote), legacyItem.withoutRepliesOnPage(page).presentation.quotes)
    }

    @Test
    fun invalidationDuringInitialLoadWaitsForTheLatestRefreshableState() =
        runTest {
            val revision = mutableStateOf(0L)
            val list = mutableStateOf<PagingState<UiTimelineV2>>(PagingState.Loading())
            var refreshes = 0
            backgroundScope.launch {
                moleculeFlow(RecompositionMode.Immediate) {
                    TimelinePageRefreshEffect(true, revision.value, state(list.value) { refreshes++ })
                }.collect {}
            }
            runCurrent()
            revision.value = 1
            runCurrent()
            revision.value = 2
            runCurrent()
            assertEquals(0, refreshes)
            list.value = ready()
            runCurrent()
            assertEquals(1, refreshes)
            runCurrent()
            assertEquals(1, refreshes)
        }

    @Test
    fun hiddenPageCoalescesInvalidationsUntilItIsVisibleAndReady() =
        runTest {
            val visible = mutableStateOf(false)
            val revision = mutableStateOf(0L)
            val list = mutableStateOf<PagingState<UiTimelineV2>>(ready())
            var refreshes = 0
            backgroundScope.launch {
                moleculeFlow(RecompositionMode.Immediate) {
                    TimelinePageRefreshEffect(visible.value, revision.value, state(list.value) { refreshes++ })
                }.collect {}
            }
            runCurrent()
            revision.value = 1
            runCurrent()
            revision.value = 2
            runCurrent()
            assertEquals(0, refreshes)
            list.value = PagingState.Loading()
            visible.value = true
            runCurrent()
            assertEquals(0, refreshes)
            list.value = ready()
            runCurrent()
            assertEquals(1, refreshes)
            visible.value = false
            runCurrent()
            visible.value = true
            runCurrent()
            assertEquals(1, refreshes)
        }

    @Test
    fun invalidationDuringRefreshIsRetriedAfterTheInFlightRequestFinishes() =
        runTest {
            val revision = mutableStateOf(0L)
            val list = mutableStateOf<PagingState<UiTimelineV2>>(ready())
            val inFlight = CompletableDeferred<Unit>()
            var refreshes = 0
            backgroundScope.launch {
                moleculeFlow(RecompositionMode.Immediate) {
                    TimelinePageRefreshEffect(
                        true,
                        revision.value,
                        state(list.value) {
                            refreshes++
                            if (refreshes == 1) {
                                list.value = ready(refreshing = true)
                                inFlight.await()
                            }
                        },
                    )
                }.collect {}
            }
            runCurrent()
            revision.value = 1
            runCurrent()
            assertEquals(1, refreshes)
            revision.value = 2
            runCurrent()
            assertEquals(1, refreshes)
            list.value = ready()
            inFlight.complete(Unit)
            runCurrent()
            assertEquals(2, refreshes)
            runCurrent()
            assertEquals(2, refreshes)
        }

    private fun ready(refreshing: Boolean = false): PagingState<UiTimelineV2> =
        PagingState.Success.ImmutableSuccess(persistentListOf(), isRefreshing = refreshing)

    private fun state(
        list: PagingState<UiTimelineV2>,
        onRefresh: suspend () -> Unit,
    ) = object : TimelineState {
        override val listState = list

        override fun refreshAsync() = error("Unexpected asynchronous refresh")

        override suspend fun refresh() {
            // Match TimelinePresenter: loading states have no refresh action.
            if (listState !is PagingState.Loading) onRefresh()
        }
    }
}

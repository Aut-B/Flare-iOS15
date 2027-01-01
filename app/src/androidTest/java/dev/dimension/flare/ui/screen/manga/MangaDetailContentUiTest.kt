package dev.dimension.flare.ui.screen.manga

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.dimension.flare.R
import dev.dimension.flare.common.PagingState
import dev.dimension.flare.common.collectPagingState
import dev.dimension.flare.data.model.appearance.GlobalAppearance
import dev.dimension.flare.data.model.appearance.TimelineAppearance
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.component.LocalGlobalAppearance
import dev.dimension.flare.ui.component.LocalTimelineAppearance
import dev.dimension.flare.ui.component.platform.LocalWindowSizeClass
import dev.dimension.flare.ui.component.platform.WindowSizeClass
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.MangaReadingDirection
import dev.dimension.flare.ui.model.UiMangaChapter
import dev.dimension.flare.ui.model.UiMangaChapterGroup
import dev.dimension.flare.ui.model.UiMangaDetail
import dev.dimension.flare.ui.model.UiMangaStatus
import dev.dimension.flare.ui.model.UiMangaTag
import dev.dimension.flare.ui.model.UiMangaTagGroup
import dev.dimension.flare.ui.model.UiState
import dev.dimension.flare.ui.model.UiText
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.presenter.manga.MangaDetailPresenter
import dev.dimension.flare.ui.presenter.manga.MangaTranslatePresenter
import dev.dimension.flare.ui.presenter.manga.PrimaryReadTarget
import dev.dimension.flare.ui.presenter.manga.UiMangaChapterItem
import dev.dimension.flare.ui.render.toUiPlainText
import dev.dimension.flare.ui.route.Route
import dev.dimension.flare.ui.theme.LocalIsLightTheme
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.flowOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@RunWith(AndroidJUnit4::class)
class MangaDetailContentUiTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun expandedInlineTagsRenderDirectlyWithoutTapping() {
        val openedUris = mutableListOf<String>()
        val detail =
            sampleDetail(
                tagGroups =
                    persistentListOf(
                        UiMangaTagGroup(
                            id = "genre",
                            title = UiText.Raw("Genre"),
                            tags =
                                persistentListOf(
                                    UiMangaTag(
                                        name = "Fantasy",
                                        clickEvent = ClickEvent.Deeplink("flare://tag/fantasy"),
                                    ),
                                    UiMangaTag(name = "Adventure", clickEvent = ClickEvent.Noop),
                                ),
                        ),
                        UiMangaTagGroup(
                            id = "mood",
                            title = UiText.Raw("Mood"),
                            tags = persistentListOf(UiMangaTag(name = "Lyrical", clickEvent = ClickEvent.Noop)),
                        ),
                    ),
            )

        compose.setContent {
            MangaTestHost(
                detail = detail,
                chapters = sampleChapters(count = 4),
                primaryReadTarget = sampleReadTarget(),
                onUriOpen = { openedUris.add(it) },
            )
        }

        compose.onNodeWithText("Genre").assertIsDisplayed()
        compose.onNodeWithTag("manga_tag_genre_Fantasy").assertIsDisplayed()
        compose.onNodeWithTag("manga_tag_genre_Adventure").assertIsDisplayed()
        compose.onNodeWithText("Mood").assertIsDisplayed()
        compose.onNodeWithTag("manga_tag_mood_Lyrical").assertIsDisplayed()

        compose.onNodeWithTag("manga_tag_genre_Fantasy").performClick()
        compose.runOnIdle {
            assertEquals(listOf("flare://tag/fantasy"), openedUris)
        }
    }

    @Test
    fun connectedButtonGroupTabsSwitchBetweenChaptersCommentsAndRecommendations() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        compose.setContent {
            MangaTestHost(
                detail = sampleDetail(),
                chapters = sampleChapters(count = 3),
                primaryReadTarget = sampleReadTarget(),
                supportsComments = true,
                supportsRecommendations = true,
                containerWidth = 360.dp,
            )
        }

        compose.onNodeWithTag("manga_tab_chapters").assertIsDisplayed()
        compose.onNodeWithTag("manga_tab_comments").assertIsDisplayed()
        compose.onNodeWithTag("manga_tab_recommendations").assertIsDisplayed()
        val recsBounds = compose.onNodeWithTag("manga_tab_recommendations").getUnclippedBoundsInRoot()
        assertTrue(
            "3-tab Recommendations button should fit within 360dp compact width (bounds=$recsBounds)",
            recsBounds.right <= 360.dp && recsBounds.width >= 90.dp,
        )

        compose.onNodeWithTag("manga_tab_comments").performClick()
        compose.waitUntil(timeoutMillis = 5_000) {
            compose
                .onAllNodesWithTag("manga_chapter_sort_toggle")
                .fetchSemanticsNodes()
                .isEmpty()
        }
        compose.onNodeWithTag("manga_tab_comments").assertIsOn()

        compose.onNodeWithTag("manga_tab_recommendations").performClick()
        compose.onNodeWithTag("manga_tab_recommendations").assertIsOn()
        compose
            .onNodeWithText(context.getString(R.string.manga_detail_empty_recommendations))
            .assertIsDisplayed()

        compose.onNodeWithTag("manga_tab_chapters").performClick()
        compose.waitUntil(timeoutMillis = 5_000) {
            compose
                .onAllNodesWithTag("manga_chapter_sort_toggle")
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        compose.onNodeWithTag("manga_tab_chapters").assertIsOn()
    }

    @Test
    fun chapterGroupMenuSortToggleReadMenuAndLockedChapterDialog() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val selectedGroups = mutableListOf<String>()
        var sortToggles = 0
        val readChanges = mutableListOf<Pair<String, Boolean>>()
        val chapters =
            persistentListOf(
                UiMangaChapterItem(
                    chapter = UiMangaChapter("ch-1", "Chapter 1: Dawn", "Vol. 1", null, false, null),
                    isRead = false,
                    isCurrent = true,
                    lastPageIndex = 4,
                    pageCount = 20,
                ),
                UiMangaChapterItem(
                    chapter =
                        UiMangaChapter(
                            "ch-locked",
                            "Chapter 2: Locked Bonus",
                            null,
                            null,
                            true,
                            "https://manga.example/ch/locked",
                        ),
                    isRead = false,
                    isCurrent = false,
                    lastPageIndex = 0,
                    pageCount = 0,
                ),
            )
        val detail =
            sampleDetail(
                chapterGroups =
                    persistentListOf(
                        UiMangaChapterGroup("main", UiText.Raw("Main Story"), persistentListOf()),
                        UiMangaChapterGroup("extra", UiText.Raw("Side Stories"), persistentListOf()),
                    ),
            )

        compose.setContent {
            MangaTestHost(
                detail = detail,
                chapters = chapters,
                primaryReadTarget = sampleReadTarget(),
                selectedGroupId = "main",
                onSelectGroup = { selectedGroups.add(it) },
                onToggleSort = { sortToggles++ },
                onSetChapterRead = { id, read -> readChanges.add(id to read) },
            )
        }

        // Scroll slightly so chapter header and rows are fully visible
        compose.onRoot().performTouchInput { swipeUp(startY = bottom * 0.8f, endY = bottom * 0.2f) }
        compose.waitForIdle()

        compose.onNodeWithTag("manga_chapter_group_menu").performClick()
        compose.onNodeWithTag("manga_chapter_group_extra").performClick()
        compose.runOnIdle { assertEquals(listOf("extra"), selectedGroups) }

        compose.onNodeWithTag("manga_chapter_sort_toggle").performClick()
        compose.runOnIdle { assertEquals(1, sortToggles) }

        compose.onNodeWithTag("manga_chapter_menu_ch-1").performClick()
        compose.onNodeWithText(context.getString(R.string.manga_detail_mark_read)).performClick()
        compose.runOnIdle { assertEquals(listOf("ch-1" to true), readChanges) }

        compose.onNodeWithTag("manga_chapter_row_ch-locked").performClick()
        compose.onNodeWithTag("manga_locked_chapter_confirm").assertIsDisplayed()
    }

    @Test
    fun floatingToolbarAppearsAfterHeroCtaScrollsOutEvenWithManyExpandedTags() {
        val routes = mutableListOf<Route>()
        val manyTags =
            persistentListOf(
                UiMangaTagGroup(
                    id = "genre",
                    title = UiText.Raw("Genre"),
                    tags =
                        (1..8)
                            .map { UiMangaTag("TagGenre$it", ClickEvent.Noop) }
                            .toImmutableList(),
                ),
                UiMangaTagGroup(
                    id = "mood",
                    title = UiText.Raw("Mood"),
                    tags =
                        (1..6)
                            .map { UiMangaTag("TagMood$it", ClickEvent.Noop) }
                            .toImmutableList(),
                ),
            )
        val longSynopsis =
            "A long voyage beyond the submerged constellations.\n" +
                "Line two of the chronicle.\n" +
                "Line three describing the tide charts.\n" +
                "Line four describing the lost observatory.\n" +
                "Line five hidden behind the synopsis toggle."

        compose.setContent {
            MangaTestHost(
                detail = sampleDetail(synopsis = longSynopsis, tagGroups = manyTags),
                chapters = sampleChapters(count = 20),
                primaryReadTarget = sampleReadTarget(),
                onNavigate = { routes.add(it) },
            )
        }

        // Hidden while Hero Read CTA is still visible at top
        compose.onNodeWithTag("manga_primary_read_cta").assertIsDisplayed()
        compose.onNodeWithTag("manga_floating_toolbar").assertDoesNotExist()

        // Scroll past Hero Read CTA (even if expanded tags keep total header very tall)
        repeat(2) {
            compose.onRoot().performTouchInput { swipeUp(startY = bottom * 0.85f, endY = bottom * 0.15f) }
            compose.waitForIdle()
        }

        compose.waitUntil(timeoutMillis = 5_000) {
            compose
                .onAllNodesWithTag("manga_floating_toolbar")
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        compose.onNodeWithTag("manga_floating_read_cta").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertTrue(routes.any { it is Route.Manga.Reader })
        }
    }

    @Test
    fun floatingToolbarHiddenWhenPrimaryReadTargetIsNull() {
        compose.setContent {
            MangaTestHost(
                detail = sampleDetail(),
                chapters = sampleChapters(count = 16),
                primaryReadTarget = null,
            )
        }

        repeat(3) {
            compose.onRoot().performTouchInput { swipeUp(startY = bottom * 0.85f, endY = bottom * 0.15f) }
            compose.waitForIdle()
        }
        compose.onNodeWithTag("manga_floating_toolbar").assertDoesNotExist()
    }

    @Test
    fun rendersCleanlyInBothPureColorModeAndExpressiveTintedMode() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        var pureMode by mutableStateOf(true)
        val chapters = sampleChapters(count = 4)

        compose.setContent {
            MangaTestHost(
                detail = sampleDetail(),
                chapters = chapters,
                primaryReadTarget = sampleReadTarget(),
                pureColorMode = pureMode,
            )
        }

        compose.onNodeWithTag("manga_primary_read_cta").assertIsDisplayed()
        compose.onNodeWithTag("manga_synopsis_tags_card").assertIsDisplayed()
        compose.onRoot().performTouchInput { swipeUp(startY = bottom * 0.8f, endY = bottom * 0.2f) }
        compose.waitForIdle()
        compose.onNodeWithTag("manga_chapter_row_ch-2").assertIsDisplayed()
        compose
            .onNodeWithText(context.getString(R.string.manga_detail_page_progress, 6, 24))
            .assertIsDisplayed()

        compose.runOnIdle { pureMode = false }
        compose.waitForIdle()
        compose.onNodeWithTag("manga_chapter_row_ch-2").assertIsDisplayed()
    }

    @Test
    fun floatingToolbarStaysVisibleWhenPrimaryReadTargetChangesWhileScrolled() {
        val routes = mutableListOf<Route>()
        var currentTarget by mutableStateOf(sampleReadTarget())

        compose.setContent {
            MangaTestHost(
                detail = sampleDetail(),
                chapters = sampleChapters(count = 20),
                primaryReadTarget = currentTarget,
                onNavigate = { routes.add(it) },
            )
        }

        repeat(2) {
            compose.onRoot().performTouchInput { swipeUp(startY = bottom * 0.85f, endY = bottom * 0.15f) }
            compose.waitForIdle()
        }
        compose.waitUntil(timeoutMillis = 5_000) {
            compose
                .onAllNodesWithTag("manga_floating_toolbar")
                .fetchSemanticsNodes()
                .isNotEmpty()
        }

        // Simulate marking current chapter read mid-scroll (primaryReadTarget advances to ch-3)
        compose.runOnIdle {
            currentTarget =
                PrimaryReadTarget(
                    chapterId = "ch-3",
                    chapterTitle = "Chapter 3: Starlight Voyage",
                    initialPage = 0,
                    isContinue = false,
                    isSingleChapterWork = false,
                )
        }
        compose.waitForIdle()

        compose.onNodeWithTag("manga_floating_toolbar").assertIsDisplayed()
        compose.onNodeWithTag("manga_floating_read_cta").performClick()
        compose.runOnIdle {
            val readerRoute = routes.lastOrNull() as? Route.Manga.Reader
            assertEquals("ch-3", readerRoute?.chapterId)
        }
    }

    @Test
    fun floatingToolbarOmitsShareWhenUrlIsNullAndStaysHiddenOnWideScreen() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        var wideScreen by mutableStateOf(false)

        compose.setContent {
            MangaTestHost(
                detail = sampleDetail(url = null),
                chapters = sampleChapters(count = 20),
                primaryReadTarget = sampleReadTarget(),
                windowSizeClass = if (wideScreen) WindowSizeClass.Expanded else WindowSizeClass.Compact,
            )
        }

        compose
            .onNodeWithContentDescription(context.getString(R.string.gallery_detail_share_content_description))
            .assertIsNotEnabled()

        repeat(2) {
            compose.onRoot().performTouchInput { swipeUp(startY = bottom * 0.85f, endY = bottom * 0.15f) }
            compose.waitForIdle()
        }
        compose.waitUntil(timeoutMillis = 5_000) {
            compose
                .onAllNodesWithTag("manga_floating_toolbar")
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        compose.onNodeWithTag("manga_floating_read_cta").assertIsDisplayed()
        compose.onNodeWithTag("manga_floating_share").assertDoesNotExist()
        compose.onNodeWithTag("manga_floating_open_browser").assertDoesNotExist()

        compose.runOnIdle { wideScreen = true }
        compose.waitUntil(timeoutMillis = 5_000) {
            compose
                .onAllNodesWithTag("manga_floating_toolbar")
                .fetchSemanticsNodes()
                .isEmpty()
        }
    }

    @Test
    fun floatingToolbarAppearsAfterLoadingTransitionsToSuccessAndScrolling() {
        val routes = mutableListOf<Route>()
        var detailState by mutableStateOf<UiState<UiMangaDetail>>(UiState.Loading())
        var chaptersState by mutableStateOf<ImmutableList<UiMangaChapterItem>>(persistentListOf())
        var readTargetState by mutableStateOf<PrimaryReadTarget?>(null)

        compose.setContent {
            MangaTestHost(
                detailState = detailState,
                chapters = chaptersState,
                primaryReadTarget = readTargetState,
                onNavigate = { routes.add(it) },
            )
        }

        compose.onNodeWithTag("manga_loading_view").assertIsDisplayed()
        compose.onNodeWithTag("manga_floating_toolbar").assertDoesNotExist()

        compose.runOnIdle {
            detailState = UiState.Success(sampleDetail())
            chaptersState = sampleChapters(count = 20)
            readTargetState = sampleReadTarget()
        }
        compose.waitForIdle()
        compose.onNodeWithTag("manga_primary_read_cta").assertIsDisplayed()
        compose.onNodeWithTag("manga_floating_toolbar").assertDoesNotExist()

        repeat(2) {
            compose.onRoot().performTouchInput { swipeUp(startY = bottom * 0.85f, endY = bottom * 0.15f) }
            compose.waitForIdle()
        }
        compose.waitUntil(timeoutMillis = 5_000) {
            compose
                .onAllNodesWithTag("manga_floating_toolbar")
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        compose.onNodeWithTag("manga_floating_read_cta").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertTrue(routes.any { it is Route.Manga.Reader })
        }
    }

    @Composable
    private fun MangaTestHost(
        detail: UiMangaDetail,
        chapters: ImmutableList<UiMangaChapterItem>,
        primaryReadTarget: PrimaryReadTarget?,
        selectedGroupId: String? = "main",
        supportsComments: Boolean = false,
        supportsRecommendations: Boolean = false,
        pureColorMode: Boolean = true,
        windowSizeClass: WindowSizeClass = WindowSizeClass.Compact,
        containerWidth: Dp? = null,
        onNavigate: (Route) -> Unit = {},
        onUriOpen: (String) -> Unit = {},
        onSelectGroup: (String) -> Unit = {},
        onToggleSort: () -> Unit = {},
        onSetChapterRead: (String, Boolean) -> Unit = { _, _ -> },
    ) {
        MangaTestHost(
            detailState = UiState.Success(detail),
            chapters = chapters,
            primaryReadTarget = primaryReadTarget,
            selectedGroupId = selectedGroupId,
            supportsComments = supportsComments,
            supportsRecommendations = supportsRecommendations,
            pureColorMode = pureColorMode,
            windowSizeClass = windowSizeClass,
            containerWidth = containerWidth,
            onNavigate = onNavigate,
            onUriOpen = onUriOpen,
            onSelectGroup = onSelectGroup,
            onToggleSort = onToggleSort,
            onSetChapterRead = onSetChapterRead,
        )
    }

    @Composable
    private fun MangaTestHost(
        detailState: UiState<UiMangaDetail>,
        chapters: ImmutableList<UiMangaChapterItem>,
        primaryReadTarget: PrimaryReadTarget?,
        selectedGroupId: String? = "main",
        supportsComments: Boolean = false,
        supportsRecommendations: Boolean = false,
        pureColorMode: Boolean = true,
        windowSizeClass: WindowSizeClass = WindowSizeClass.Compact,
        containerWidth: Dp? = null,
        onNavigate: (Route) -> Unit = {},
        onUriOpen: (String) -> Unit = {},
        onSelectGroup: (String) -> Unit = {},
        onToggleSort: () -> Unit = {},
        onSetChapterRead: (String, Boolean) -> Unit = { _, _ -> },
    ) {
        val emptyComments by remember { flowOf(emptyList<UiTimelineV2>()) }.collectPagingState()
        val emptyRecommendations by remember { flowOf(emptyList<UiTimelineV2>()) }.collectPagingState()
        val fakeState =
            remember(
                detailState,
                chapters,
                primaryReadTarget,
                selectedGroupId,
                supportsComments,
                supportsRecommendations,
                emptyComments,
                emptyRecommendations,
            ) {
                FakeMangaDetailState(
                    detail = detailState,
                    selectedGroupId = selectedGroupId,
                    chapters = chapters,
                    primaryReadTarget = primaryReadTarget,
                    supportsComments = supportsComments,
                    supportsRecommendations = supportsRecommendations,
                    comments = emptyComments,
                    recommendations = emptyRecommendations,
                    onSelectGroup = onSelectGroup,
                    onToggleSort = onToggleSort,
                    onSetChapterRead = onSetChapterRead,
                )
            }
        val uriHandler =
            remember(onUriOpen) {
                object : UriHandler {
                    override fun openUri(uri: String) {
                        onUriOpen(uri)
                    }
                }
            }
        CompositionLocalProvider(
            LocalGlobalAppearance provides GlobalAppearance.Default.copy(pureColorMode = pureColorMode),
            LocalTimelineAppearance provides TimelineAppearance.Default,
            LocalWindowSizeClass provides windowSizeClass,
            LocalIsLightTheme provides true,
            LocalUriHandler provides uriHandler,
        ) {
            MaterialExpressiveTheme {
                val rootModifier =
                    if (containerWidth != null) {
                        Modifier.width(containerWidth).fillMaxHeight()
                    } else {
                        Modifier
                    }
                Box(modifier = rootModifier) {
                    MangaDetailContent(
                        state = fakeState,
                        navigate = onNavigate,
                        onBack = {},
                    )
                }
            }
        }
    }

    private fun sampleDetail(
        synopsis: String = "A voyage beyond the submerged constellations.",
        url: String? = "https://manga.example/series/1",
        tagGroups: ImmutableList<UiMangaTagGroup> =
            persistentListOf(
                UiMangaTagGroup(
                    id = "genre",
                    title = UiText.Raw("Genre"),
                    tags = persistentListOf(UiMangaTag("Fantasy", ClickEvent.Noop)),
                ),
            ),
        chapterGroups: ImmutableList<UiMangaChapterGroup> =
            persistentListOf(
                UiMangaChapterGroup("main", UiText.Raw("Main Story"), persistentListOf()),
            ),
    ): UiMangaDetail =
        UiMangaDetail(
            pluginId = "dev.example.manga",
            platformId = "manga-plat",
            mangaKey = MicroBlogKey("m-expressive-1", "manga.example"),
            accountType = AccountType.GuestPlugin(platformId = "manga-plat", host = "manga.example"),
            title = "Starlight Horizon",
            altTitles = persistentListOf("星海地平线"),
            cover = null,
            author = null,
            authors = persistentListOf("Haruka Aoki"),
            artists = persistentListOf(),
            status = UiMangaStatus.Ongoing,
            content = synopsis.toUiPlainText(),
            url = url,
            updatedAt = null,
            readingDirection = MangaReadingDirection.Rtl,
            tagGroups = tagGroups,
            chapterGroups = chapterGroups,
            isBookmarked = false,
            bookmarkAction = ClickEvent.Noop,
            actions = persistentListOf(),
            sourceLanguages = persistentListOf("en"),
        )

    private fun sampleChapters(count: Int): ImmutableList<UiMangaChapterItem> =
        (1..count)
            .map { idx ->
                UiMangaChapterItem(
                    chapter =
                        UiMangaChapter(
                            id = "ch-$idx",
                            title = "Chapter $idx: Starlight Voyage",
                            subtitle = "Vol. 1",
                            uploadedAt = null,
                            locked = false,
                            url = null,
                        ),
                    isRead = idx == 1,
                    isCurrent = idx == 2,
                    lastPageIndex = if (idx == 2) 5 else 0,
                    pageCount = 24,
                )
            }.toImmutableList()

    private fun sampleReadTarget(): PrimaryReadTarget =
        PrimaryReadTarget(
            chapterId = "ch-2",
            chapterTitle = "Chapter 2: Starlight Voyage",
            initialPage = 5,
            isContinue = true,
            isSingleChapterWork = false,
        )

    private class FakeMangaDetailState(
        override val detail: UiState<UiMangaDetail>,
        override val selectedGroupId: String?,
        override val chapters: ImmutableList<UiMangaChapterItem>,
        override val primaryReadTarget: PrimaryReadTarget?,
        override val supportsComments: Boolean,
        override val supportsRecommendations: Boolean,
        override val comments: PagingState<UiTimelineV2>,
        override val recommendations: PagingState<UiTimelineV2>,
        private val onSelectGroup: (String) -> Unit,
        private val onToggleSort: () -> Unit,
        private val onSetChapterRead: (String, Boolean) -> Unit,
    ) : MangaDetailPresenter.State {
        override val translation: MangaTranslatePresenter.State? = null
        override val chapterSortDescending: Boolean = true

        override fun selectGroup(groupId: String) = onSelectGroup(groupId)

        override fun toggleChapterSort() = onToggleSort()

        override fun setChapterRead(
            chapterId: String,
            isRead: Boolean,
        ) = onSetChapterRead(chapterId, isRead)
    }
}

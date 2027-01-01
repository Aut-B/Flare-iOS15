package dev.dimension.flare.ui.screen.manga

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamicColorScheme
import com.materialkolor.dynamiccolor.ColorSpec
import dev.dimension.flare.data.datasource.microblog.ActionMenu
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.MangaReadingDirection
import dev.dimension.flare.ui.model.TranslationBarState
import dev.dimension.flare.ui.model.UiIcon
import dev.dimension.flare.ui.model.UiMangaChapter
import dev.dimension.flare.ui.model.UiMangaChapterGroup
import dev.dimension.flare.ui.model.UiMangaDetail
import dev.dimension.flare.ui.model.UiText
import dev.dimension.flare.ui.presenter.manga.UiMangaChapterItem
import dev.dimension.flare.ui.render.RenderContent
import dev.dimension.flare.ui.render.UiRichText
import dev.dimension.flare.ui.render.toUiPlainText
import dev.dimension.flare.ui.render.uiRichTextOf
import dev.dimension.flare.ui.route.Route
import kotlinx.collections.immutable.persistentListOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MangaDetailScreenTest {
    @Test
    fun buildAndroidMangaTabsAndClampSelectionHandlesCapabilityChanges() {
        assertEquals(listOf(AndroidMangaTab.Chapters), buildAndroidMangaTabs(false, false))
        assertEquals(
            listOf(AndroidMangaTab.Chapters, AndroidMangaTab.Comments),
            buildAndroidMangaTabs(true, false),
        )
        assertEquals(
            listOf(AndroidMangaTab.Chapters, AndroidMangaTab.Recommendations),
            buildAndroidMangaTabs(false, true),
        )
        assertEquals(
            listOf(AndroidMangaTab.Chapters, AndroidMangaTab.Comments, AndroidMangaTab.Recommendations),
            buildAndroidMangaTabs(true, true),
        )
        assertEquals(0, resolveActiveAndroidMangaTabIndex(currentPage = 0, tabCount = 0))
        assertEquals(0, resolveActiveAndroidMangaTabIndex(currentPage = -1, tabCount = 3))
        assertEquals(0, resolveActiveAndroidMangaTabIndex(currentPage = 2, tabCount = 1))
        assertEquals(1, resolveActiveAndroidMangaTabIndex(currentPage = 1, tabCount = 2))
        assertEquals(1, resolveActiveAndroidMangaTabIndex(currentPage = 2, tabCount = 2))
    }

    @Test
    fun resolveAndroidMangaTabAfterCapabilityChangeResetsRemovedTabToChaptersAndPreservesSurvivingTab() {
        val chaptersAndRecommendations = buildAndroidMangaTabs(supportsComments = false, supportsRecommendations = true)
        val chaptersAndComments = buildAndroidMangaTabs(supportsComments = true, supportsRecommendations = false)
        val chaptersOnly = buildAndroidMangaTabs(supportsComments = false, supportsRecommendations = false)
        val allThreeTabs = buildAndroidMangaTabs(supportsComments = true, supportsRecommendations = true)

        // 3-to-2 transitions when the removed tab was active -> must clamp back to Chapters (index 0)
        assertEquals(
            0,
            resolveAndroidMangaTabAfterCapabilityChange(
                selectedTab = AndroidMangaTab.Comments,
                availableTabs = chaptersAndRecommendations,
            ),
        )
        assertEquals(
            0,
            resolveAndroidMangaTabAfterCapabilityChange(
                selectedTab = AndroidMangaTab.Recommendations,
                availableTabs = chaptersAndComments,
            ),
        )

        // 3-to-2 transitions when an unaffected tab was active -> must preserve that tab's new index
        assertEquals(
            1,
            resolveAndroidMangaTabAfterCapabilityChange(
                selectedTab = AndroidMangaTab.Recommendations,
                availableTabs = chaptersAndRecommendations,
            ),
        )
        assertEquals(
            1,
            resolveAndroidMangaTabAfterCapabilityChange(
                selectedTab = AndroidMangaTab.Comments,
                availableTabs = chaptersAndComments,
            ),
        )
        assertEquals(
            0,
            resolveAndroidMangaTabAfterCapabilityChange(
                selectedTab = AndroidMangaTab.Chapters,
                availableTabs = chaptersAndRecommendations,
            ),
        )

        // 3-to-1 and 2-to-3 transitions
        assertEquals(
            0,
            resolveAndroidMangaTabAfterCapabilityChange(
                selectedTab = AndroidMangaTab.Comments,
                availableTabs = chaptersOnly,
            ),
        )
        assertEquals(
            2,
            resolveAndroidMangaTabAfterCapabilityChange(
                selectedTab = AndroidMangaTab.Recommendations,
                availableTabs = allThreeTabs,
            ),
        )
    }

    @Test
    fun resolveAndroidPagerActivePageTracksLiveSwipeAndClampsCapabilityTransitions() {
        val allThreeTabs = buildAndroidMangaTabs(supportsComments = true, supportsRecommendations = true)
        val chaptersAndRecommendations = buildAndroidMangaTabs(supportsComments = false, supportsRecommendations = true)

        // When capabilities are unchanged, activePage tracks pagerState.currentPage immediately during swipes
        assertEquals(
            1,
            resolveAndroidPagerActivePage(
                selectedTab = AndroidMangaTab.Chapters,
                availableTabs = allThreeTabs,
                previousTabs = allThreeTabs,
                pagerCurrentPage = 1,
            ),
        )
        assertEquals(
            2,
            resolveAndroidPagerActivePage(
                selectedTab = AndroidMangaTab.Chapters,
                availableTabs = allThreeTabs,
                previousTabs = allThreeTabs,
                pagerCurrentPage = 2,
            ),
        )

        // When capabilities change before pager settles, activePage resolves from selectedTab in new availableTabs
        assertEquals(
            0,
            resolveAndroidPagerActivePage(
                selectedTab = AndroidMangaTab.Comments,
                availableTabs = chaptersAndRecommendations,
                previousTabs = allThreeTabs,
                pagerCurrentPage = 1,
            ),
        )
        assertEquals(
            1,
            resolveAndroidPagerActivePage(
                selectedTab = AndroidMangaTab.Recommendations,
                availableTabs = chaptersAndRecommendations,
                previousTabs = allThreeTabs,
                pagerCurrentPage = 2,
            ),
        )
    }

    @Test
    fun hasRenderableSynopsisRejectsNullEmptyAndWhitespaceOnlyRichText() {
        fun detailWithSynopsis(content: UiRichText?): UiMangaDetail =
            UiMangaDetail(
                pluginId = "plugin.manga",
                platformId = "manga-plat",
                mangaKey = MicroBlogKey("m-1", "manga.example"),
                accountType = AccountType.GuestPlugin(platformId = "manga-plat", host = "manga.example"),
                title = "Sample Manga",
                altTitles = persistentListOf(),
                cover = null,
                author = null,
                authors = persistentListOf(),
                artists = persistentListOf(),
                status = null,
                content = content,
                url = null,
                updatedAt = null,
                readingDirection = MangaReadingDirection.Rtl,
                tagGroups = persistentListOf(),
                chapterGroups = persistentListOf(),
                isBookmarked = false,
                bookmarkAction = ClickEvent.Noop,
                actions = persistentListOf(),
                sourceLanguages = persistentListOf(),
            )

        assertFalse(detailWithSynopsis(null).hasRenderableSynopsis())
        assertFalse(detailWithSynopsis("".toUiPlainText()).hasRenderableSynopsis())
        assertFalse(detailWithSynopsis("   \n\t  ".toUiPlainText()).hasRenderableSynopsis())
        assertTrue(detailWithSynopsis("A hero rises.".toUiPlainText()).hasRenderableSynopsis())
        assertTrue(
            detailWithSynopsis(
                uiRichTextOf(
                    renderRuns = listOf(RenderContent.BlockImage(url = "https://manga.example/banner.png", href = null)),
                ),
            ).hasRenderableSynopsis(),
        )
    }

    @Test
    fun synopsisAndTagsCardShowsForTitleOnlyMangaWhenTranslationBarPresent() {
        val titleOnlyDetail =
            UiMangaDetail(
                pluginId = "plugin.manga",
                platformId = "manga-plat",
                mangaKey = MicroBlogKey("m-title-only", "manga.example"),
                accountType = AccountType.GuestPlugin(platformId = "manga-plat", host = "manga.example"),
                title = "Title Only Manga",
                altTitles = persistentListOf(),
                cover = null,
                author = null,
                authors = persistentListOf(),
                artists = persistentListOf(),
                status = null,
                content = null,
                url = null,
                updatedAt = null,
                readingDirection = MangaReadingDirection.Rtl,
                tagGroups = persistentListOf(),
                chapterGroups = persistentListOf(),
                isBookmarked = false,
                bookmarkAction = ClickEvent.Noop,
                actions = persistentListOf(),
                sourceLanguages = persistentListOf("ja"),
            )
        val idleBar = TranslationBarState(status = TranslationBarState.Status.Idle)

        assertFalse(shouldShowAndroidMangaSynopsisAndTagsCard(detail = titleOnlyDetail, translationBar = null))
        assertTrue(shouldShowAndroidMangaSynopsisAndTagsCard(detail = titleOnlyDetail, translationBar = idleBar))
    }

    @Test
    fun extractCoverSeedColorHandlesEmptyTransparentMonochromeAndSaturatedPixels() {
        assertNull(extractCoverSeedColor(intArrayOf()))
        assertNull(extractCoverSeedColor(intArrayOf(0x00FF0000, 0x0000FF00)))

        val oceanPixels = IntArray(64) { 0xFF1B6B93.toInt() }
        val seed = extractCoverSeedColor(oceanPixels)
        assertNotNull(seed)

        // Monochrome covers must return null so ambient fallback colors are never cached across theme changes
        val monochromePixels = IntArray(64) { 0xFF808080.toInt() }
        assertNull(extractCoverSeedColor(monochromePixels))
    }

    @Test
    fun mangaCoverSeedCacheEvictsLeastRecentlyUsedEntryBeyondCapacity() {
        val cache = MangaCoverSeedCache(maxEntries = 2)
        cache.put("a", Color(0xFF112233))
        cache.put("b", Color(0xFF445566))
        assertEquals(Color(0xFF112233), cache["a"])
        cache.put("c", Color(0xFF778899))
        assertEquals(Color(0xFF112233), cache["a"])
        assertNull(cache["b"])
        assertEquals(Color(0xFF778899), cache["c"])
    }

    @Test
    fun resolveMangaCoverColorSchemePreservesPureSurfacesInPureModeAndTintedHierarchyOtherwise() {
        val ambientLight =
            lightColorScheme(
                background = Color(0xFFF5F5F5),
                surface = Color.White,
                surfaceContainerLow = Color(0xFFF5F5F5),
                surfaceContainerHigh = Color.White,
                primary = Color(0xFF5746A8),
            )
        val coverGeneratedLight =
            dynamicColorScheme(
                seedColor = Color(0xFF006399),
                isDark = false,
                isAmoled = false,
                style = PaletteStyle.Content,
                specVersion = ColorSpec.SpecVersion.SPEC_2025,
            )

        val pureResolved =
            resolveMangaCoverColorScheme(
                generated = coverGeneratedLight,
                ambient = ambientLight,
                isDark = false,
                pureColorMode = true,
            )
        assertEquals(coverGeneratedLight.primary, pureResolved.primary)
        assertEquals(coverGeneratedLight.secondaryContainer, pureResolved.secondaryContainer)
        assertEquals(coverGeneratedLight.tertiaryContainer, pureResolved.tertiaryContainer)
        assertEquals(ambientLight.background, pureResolved.background)
        assertEquals(ambientLight.surface, pureResolved.surface)

        val expressiveResolved =
            resolveMangaCoverColorScheme(
                generated = coverGeneratedLight,
                ambient = ambientLight,
                isDark = false,
                pureColorMode = false,
            )
        assertEquals(coverGeneratedLight.primary, expressiveResolved.primary)
        assertEquals(coverGeneratedLight.surfaceContainer, expressiveResolved.background)
        assertEquals(coverGeneratedLight.surfaceContainerLowest, expressiveResolved.surface)
        assertEquals(coverGeneratedLight.surfaceContainerLowest, expressiveResolved.surfaceContainerHigh)
        assertNotEquals(expressiveResolved.background, expressiveResolved.surfaceContainerLow)
        assertNotEquals(expressiveResolved.background, expressiveResolved.surfaceContainerHigh)
        assertNotEquals(expressiveResolved.surfaceContainerHigh, expressiveResolved.surfaceContainerHighest)

        val ambientDark =
            darkColorScheme(
                background = Color.Black,
                surface = Color(0xFF141414),
                surfaceContainerLow = Color.Black,
                surfaceContainerHigh = Color(0xFF141414),
                surfaceContainerHighest = Color(0xFF141414),
                primary = Color(0xFFC7BFFF),
            )
        val coverGeneratedDark =
            dynamicColorScheme(
                seedColor = Color(0xFF006399),
                isDark = true,
                isAmoled = false,
                style = PaletteStyle.Content,
                specVersion = ColorSpec.SpecVersion.SPEC_2025,
            )
        val pureDark =
            resolveMangaCoverColorScheme(
                generated = coverGeneratedDark,
                ambient = ambientDark,
                isDark = true,
                pureColorMode = true,
            )
        assertEquals(coverGeneratedDark.primary, pureDark.primary)
        assertEquals(coverGeneratedDark.secondaryContainer, pureDark.secondaryContainer)
        assertEquals(ambientDark.background, pureDark.background)
        assertEquals(ambientDark.surface, pureDark.surface)

        val expressiveDark =
            resolveMangaCoverColorScheme(
                generated = coverGeneratedDark,
                ambient = ambientDark,
                isDark = true,
                pureColorMode = false,
            )
        assertEquals(coverGeneratedDark.surfaceContainerLowest, expressiveDark.background)
        assertEquals(coverGeneratedDark.surfaceContainer, expressiveDark.surface)
        assertNotEquals(expressiveDark.background, expressiveDark.surfaceContainerLow)
        assertNotEquals(expressiveDark.background, expressiveDark.surfaceContainerHigh)
    }

    @Test
    fun resolveMangaReadProgressSummarySuppressesEmptyZeroReadAndSingleChapter() {
        fun chapterItem(
            id: String,
            isRead: Boolean,
        ): UiMangaChapterItem =
            UiMangaChapterItem(
                chapter = UiMangaChapter(id, "Ch $id", null, null, false, null),
                isRead = isRead,
                isCurrent = false,
                lastPageIndex = 0,
                pageCount = 0,
            )

        assertFalse(resolveMangaReadProgressSummary(emptyList()).shouldDisplay)
        assertFalse(resolveMangaReadProgressSummary(listOf(chapterItem("1", true))).shouldDisplay)
        assertFalse(
            resolveMangaReadProgressSummary(listOf(chapterItem("1", false), chapterItem("2", false))).shouldDisplay,
        )

        val multi =
            resolveMangaReadProgressSummary(
                listOf(chapterItem("1", true), chapterItem("2", true), chapterItem("3", false)),
            )
        assertEquals(MangaReadProgressSummary(readCount = 2, totalCount = 3), multi)
        assertTrue(multi.shouldDisplay)
    }

    @Test
    fun dividerOnlyActionsFallBackToStandaloneBookmarkButton() {
        val dividerOnly = persistentListOf<ActionMenu>(ActionMenu.Divider)
        assertTrue(visibleNonDividerMangaActions(dividerOnly).isEmpty())

        val detailWithDividerAndBookmark =
            UiMangaDetail(
                pluginId = "plugin.manga",
                platformId = "manga-plat",
                mangaKey = MicroBlogKey("m-div", "manga.example"),
                accountType = AccountType.GuestPlugin(platformId = "manga-plat", host = "manga.example"),
                title = "Divider Actions",
                altTitles = persistentListOf(),
                cover = null,
                author = null,
                authors = persistentListOf(),
                artists = persistentListOf(),
                status = null,
                content = null,
                url = null,
                updatedAt = null,
                readingDirection = MangaReadingDirection.Rtl,
                tagGroups = persistentListOf(),
                chapterGroups = persistentListOf(),
                isBookmarked = true,
                bookmarkAction = ClickEvent.Noop,
                actions = dividerOnly,
                sourceLanguages = persistentListOf(),
            )
        assertTrue(shouldShowMangaBookmarkFallback(detailWithDividerAndBookmark))

        val realAction = ActionMenu.Item(updateKey = "like", icon = UiIcon.Like)
        val detailWithRealAction =
            detailWithDividerAndBookmark.copy(actions = persistentListOf(ActionMenu.Divider, realAction))
        assertEquals(1, visibleNonDividerMangaActions(detailWithRealAction.actions).size)
        assertFalse(shouldShowMangaBookmarkFallback(detailWithRealAction))
    }

    @Test
    fun resolveHeroCreatorNamesTrimsDeduplicatesAndSkipsBlanks() {
        assertEquals(
            "Haruka Aoki · Kenji Sato",
            resolveHeroCreatorNames(
                authors = listOf("  Haruka Aoki ", "", "   "),
                artists = listOf("Haruka Aoki", "Kenji Sato", " "),
            ),
        )
        assertEquals("", resolveHeroCreatorNames(listOf("  "), emptyList()))
    }

    @Test
    fun usesAndroidWideChapterGridSwitchesAt560DpThreshold() {
        assertFalse(usesAndroidWideChapterGrid(559.dp))
        assertTrue(usesAndroidWideChapterGrid(560.dp))
        assertTrue(usesAndroidWideChapterGrid(720.dp))
    }

    @Test
    fun formatChapterProgressFractionHandlesBoundsAndZeroProgress() {
        assertNull(formatChapterProgressFraction(lastPageIndex = 0, pageCount = 0))
        assertNull(formatChapterProgressFraction(lastPageIndex = 0, pageCount = 20))
        assertNull(formatChapterProgressFraction(lastPageIndex = -1, pageCount = 20))
        assertEquals(0.25f, formatChapterProgressFraction(lastPageIndex = 4, pageCount = 20)!!, 0.0001f)
        assertEquals(1f, formatChapterProgressFraction(lastPageIndex = 19, pageCount = 20)!!, 0.0001f)
        assertEquals(1f, formatChapterProgressFraction(lastPageIndex = 25, pageCount = 20)!!, 0.0001f)
    }

    @Test
    fun resolveChapterGroupOptionsFallsBackToGroupIdAndTracksSelection() {
        val groups =
            listOf(
                UiMangaChapterGroup(id = "main", title = UiText.Raw("Main Story"), chapters = persistentListOf()),
                UiMangaChapterGroup(id = "extra", title = UiText.Raw("   "), chapters = persistentListOf()),
                UiMangaChapterGroup(id = "bonus", title = null, chapters = persistentListOf()),
            )
        val options =
            resolveChapterGroupOptions(
                groups = groups,
                selectedGroupId = "extra",
                resolveTitle = { (it.title as? UiText.Raw)?.string },
            )
        assertEquals(
            listOf(
                MangaChapterGroupOption(id = "main", label = "Main Story", isSelected = false),
                MangaChapterGroupOption(id = "extra", label = "extra", isSelected = true),
                MangaChapterGroupOption(id = "bonus", label = "bonus", isSelected = false),
            ),
            options,
        )

        val fallbackSelected =
            resolveChapterGroupOptions(
                groups = groups,
                selectedGroupId = "missing",
                resolveTitle = { (it.title as? UiText.Raw)?.string },
            )
        assertTrue(fallbackSelected[0].isSelected)
        assertFalse(fallbackSelected[1].isSelected)
    }

    @Test
    fun shouldUseEqualWidthMangaTabsOnlyForTwoTabs() {
        assertTrue(shouldUseEqualWidthMangaTabs(2))
        assertFalse(shouldUseEqualWidthMangaTabs(3))
        assertFalse(shouldUseEqualWidthMangaTabs(4))
    }

    @Test
    fun shouldShowAndroidMangaFloatingToolbarFollowsHeroCtaVisibilityAndLayout() {
        assertTrue(
            shouldShowAndroidMangaFloatingToolbar(
                isWideScreen = false,
                hasLoadedDetail = true,
                hasPrimaryReadTarget = true,
                isHeroReadCtaVisible = false,
            ),
        )
        assertFalse(
            shouldShowAndroidMangaFloatingToolbar(
                isWideScreen = false,
                hasLoadedDetail = true,
                hasPrimaryReadTarget = true,
                isHeroReadCtaVisible = true,
            ),
        )
        assertFalse(
            shouldShowAndroidMangaFloatingToolbar(
                isWideScreen = true,
                hasLoadedDetail = true,
                hasPrimaryReadTarget = true,
                isHeroReadCtaVisible = false,
            ),
        )
        assertFalse(
            shouldShowAndroidMangaFloatingToolbar(
                isWideScreen = false,
                hasLoadedDetail = true,
                hasPrimaryReadTarget = false,
                isHeroReadCtaVisible = false,
            ),
        )
        assertFalse(
            shouldShowAndroidMangaFloatingToolbar(
                isWideScreen = false,
                hasLoadedDetail = false,
                hasPrimaryReadTarget = true,
                isHeroReadCtaVisible = false,
            ),
        )
    }

    @Test
    fun computeAndroidMangaTabBottomClearanceReservesRoomForFloatingToolbarOnlyOnCompactWithTarget() {
        assertEquals(
            112.dp,
            computeAndroidMangaTabBottomClearance(
                baseBottomPadding = 16.dp,
                isWideScreen = false,
                hasPrimaryReadTarget = true,
            ),
        )
        assertEquals(
            40.dp,
            computeAndroidMangaTabBottomClearance(
                baseBottomPadding = 16.dp,
                isWideScreen = false,
                hasPrimaryReadTarget = false,
            ),
        )
        assertEquals(
            40.dp,
            computeAndroidMangaTabBottomClearance(
                baseBottomPadding = 16.dp,
                isWideScreen = true,
                hasPrimaryReadTarget = true,
            ),
        )
    }

    @Test
    fun shouldHideGlobalBottomBarForRouteTargetsMangaDetailOnly() {
        val mangaDetailRoute =
            Route.Manga.Detail(
                mangaKey = MicroBlogKey("m-1", "manga.example"),
                accountType = AccountType.GuestPlugin(platformId = "manga-plat", host = "manga.example"),
            )
        assertTrue(shouldHideGlobalBottomBarForRoute(mangaDetailRoute))
        assertFalse(shouldHideGlobalBottomBarForRoute(Route.Home))
        assertFalse(shouldHideGlobalBottomBarForRoute(null))
    }

    @Test
    fun chapterProgressTrackColorRemainsDistinctFromPureModeSurface() {
        val pureLight =
            lightColorScheme(
                surface = Color.White,
                surfaceContainerHigh = Color.White,
                surfaceContainerHighest = Color.White,
                onSurface = Color.Black,
            )
        val pureDark =
            darkColorScheme(
                surface = Color(0xFF141414),
                surfaceContainerHigh = Color(0xFF141414),
                surfaceContainerHighest = Color(0xFF141414),
                onSurface = Color.White,
            )
        assertNotEquals(pureLight.surface, resolveChapterProgressTrackColor(isCurrent = false, colorScheme = pureLight))
        assertNotEquals(pureDark.surface, resolveChapterProgressTrackColor(isCurrent = false, colorScheme = pureDark))
        assertNotEquals(
            pureLight.secondaryContainer,
            resolveChapterProgressTrackColor(isCurrent = true, colorScheme = pureLight),
        )
    }

    @Test
    fun formatChapterDisplayPageClampsOutOfRangePageIndex() {
        assertNull(formatChapterDisplayPage(lastPageIndex = 0, pageCount = 20))
        assertNull(formatChapterDisplayPage(lastPageIndex = 3, pageCount = 0))
        assertEquals(5, formatChapterDisplayPage(lastPageIndex = 4, pageCount = 20))
        assertEquals(20, formatChapterDisplayPage(lastPageIndex = 19, pageCount = 20))
        assertEquals(20, formatChapterDisplayPage(lastPageIndex = 25, pageCount = 20))
    }

    @Test
    fun computePodcastBottomClearanceForRouteAppliesOnlyOnCompactOrMediumMangaDetail() {
        val mangaDetailRoute =
            Route.Manga.Detail(
                mangaKey = MicroBlogKey("m-1", "manga.example"),
                accountType = AccountType.GuestPlugin(platformId = "manga-plat", host = "manga.example"),
            )
        assertEquals(96.dp, computePodcastBottomClearanceForRoute(route = mangaDetailRoute, isBigScreen = false))
        assertEquals(0.dp, computePodcastBottomClearanceForRoute(route = mangaDetailRoute, isBigScreen = true))
        assertEquals(0.dp, computePodcastBottomClearanceForRoute(route = Route.Home, isBigScreen = false))
        assertEquals(0.dp, computePodcastBottomClearanceForRoute(route = null, isBigScreen = false))
    }

    @Test
    fun computeAndroidMangaHeroTopBarAlphaReachesSolidBeforeSynopsisCrossesTopBar() {
        assertEquals(0f, computeAndroidMangaHeroTopBarAlpha(offsetPx = 0f, fadeStartPx = 120f, fadeEndPx = 240f), 0.0001f)
        assertEquals(0f, computeAndroidMangaHeroTopBarAlpha(offsetPx = 50f, fadeStartPx = 120f, fadeEndPx = 240f), 0.0001f)
        assertEquals(0f, computeAndroidMangaHeroTopBarAlpha(offsetPx = Float.NaN, fadeStartPx = 120f, fadeEndPx = 240f), 0.0001f)
        assertEquals(
            0f,
            computeAndroidMangaHeroTopBarAlpha(offsetPx = Float.NEGATIVE_INFINITY, fadeStartPx = 120f, fadeEndPx = 240f),
            0.0001f,
        )
        assertEquals(0f, computeAndroidMangaHeroTopBarAlpha(offsetPx = -100f, fadeStartPx = 120f, fadeEndPx = 240f), 0.0001f)
        assertEquals(0.5f, computeAndroidMangaHeroTopBarAlpha(offsetPx = -180f, fadeStartPx = 120f, fadeEndPx = 240f), 0.0001f)
        assertEquals(1f, computeAndroidMangaHeroTopBarAlpha(offsetPx = -240f, fadeStartPx = 120f, fadeEndPx = 240f), 0.0001f)
        assertEquals(1f, computeAndroidMangaHeroTopBarAlpha(offsetPx = -600f, fadeStartPx = 120f, fadeEndPx = 240f), 0.0001f)
        assertEquals(0f, computeAndroidMangaHeroTopBarAlpha(offsetPx = -200f, fadeStartPx = 240f, fadeEndPx = 240f), 0.0001f)
        assertEquals(0f, computeAndroidMangaHeroTopBarAlpha(offsetPx = -200f, fadeStartPx = 300f, fadeEndPx = 200f), 0.0001f)
    }
}

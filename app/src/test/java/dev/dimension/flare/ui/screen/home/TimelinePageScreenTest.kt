package dev.dimension.flare.ui.screen.home

import dev.dimension.flare.data.model.GalleryContentDisplay
import dev.dimension.flare.data.model.TimelineDisplayMode
import dev.dimension.flare.data.model.appearance.TimelineAppearance
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.ui.model.UiText
import dev.dimension.flare.ui.route.DeeplinkRoute
import dev.dimension.flare.ui.route.TimelinePageDisplay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelinePageScreenTest {
    @Test
    fun resolveAndroidTimelinePageLayoutConfigAppliesGridAndGuardsList() {
        val listPage =
            DeeplinkRoute.Timeline.Page(
                accountType = AccountType.Guest,
                pluginId = "dev.example.manga",
                platformId = "MangaExample",
                packageHash = "hash",
                pageId = "tag-manga",
                title = UiText.Raw("Sci-Fi"),
                display = TimelinePageDisplay.List,
            )
        val gridPage = listPage.copy(display = TimelinePageDisplay.Grid)

        val plainAppearance =
            TimelineAppearance(
                timelineDisplayMode = TimelineDisplayMode.Plain,
                galleryContentDisplay = GalleryContentDisplay.Show,
                showMedia = false,
                expandContentWarning = true,
                lineLimit = 5,
            )
        val gridConfig = resolveAndroidTimelinePageLayoutConfig(gridPage, plainAppearance)
        assertTrue(gridConfig.allowGalleryMode)
        assertEquals(TimelineDisplayMode.Gallery, gridConfig.appearance.timelineDisplayMode)
        assertEquals(Int.MAX_VALUE, gridConfig.appearance.lineLimit)
        assertEquals(GalleryContentDisplay.Show, gridConfig.appearance.galleryContentDisplay)
        assertFalse(gridConfig.appearance.showMedia)
        assertTrue(gridConfig.appearance.expandContentWarning)

        val galleryAppearance =
            TimelineAppearance(
                timelineDisplayMode = TimelineDisplayMode.Gallery,
                galleryContentDisplay = GalleryContentDisplay.Hide,
                lineLimit = 5,
            )
        val listConfig = resolveAndroidTimelinePageLayoutConfig(listPage, galleryAppearance)
        assertFalse(listConfig.allowGalleryMode)
        assertEquals(Int.MAX_VALUE, listConfig.appearance.lineLimit)
    }
}

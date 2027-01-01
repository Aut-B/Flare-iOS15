package dev.dimension.flare.ui.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import androidx.test.platform.app.InstrumentationRegistry
import dev.dimension.flare.R
import dev.dimension.flare.data.model.appearance.GlobalAppearance
import dev.dimension.flare.data.model.appearance.TimelineAppearance
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.ui.model.UiEmoji
import dev.dimension.flare.ui.model.UiState
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableMap
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentMapOf
import kotlinx.collections.immutable.toImmutableList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class EmojiPickerTest {
    @get:Rule
    val compose = createComposeRule()

    private fun emoji(
        code: String,
        category: String,
        keywords: List<String> = listOf(code),
    ) = UiEmoji(
        shortcode = code,
        url = "https://example.test/$code.png",
        category = category,
        searchKeywords = keywords.toImmutableList(),
        insertText = " :$code: ",
    )

    private fun sampleCatalog(): ImmutableMap<String, ImmutableList<UiEmoji>> =
        persistentMapOf(
            "Cats" to persistentListOf(emoji("blobcat", "Cats", listOf("blobcat", "meow"))),
            "Memes" to persistentListOf(emoji("doge_yay", "Memes", listOf("doge_yay", "wow"))),
        )

    @Test
    fun compactShowsAllCategoriesImmediatelyAndFiltersByShapeMorphingChip() {
        compose.setContent {
            TestTheme {
                EmojiPicker(
                    data = sampleCatalog(),
                    onEmojiSelected = {},
                    accountType = AccountType.Guest,
                    isExpandedLayout = false,
                )
            }
        }
        compose.onNodeWithContentDescription("blobcat").assertIsDisplayed()
        compose.onNodeWithContentDescription("doge_yay").assertIsDisplayed()

        compose.onNodeWithTag("emoji_chip_cat_Memes").performClick()

        compose.onNodeWithContentDescription("doge_yay").assertIsDisplayed()
        compose.onNodeWithContentDescription("blobcat").assertDoesNotExist()
    }

    @Test
    fun compactSearchFocusCallsOnRequestExpandAndHidesChips() {
        var expandedRequested = false
        compose.setContent {
            TestTheme {
                EmojiPicker(
                    data = sampleCatalog(),
                    onEmojiSelected = {},
                    accountType = AccountType.Guest,
                    isExpandedLayout = false,
                    onRequestExpand = { expandedRequested = true },
                )
            }
        }
        compose.onNode(hasSetTextAction()).performClick()
        compose.runOnIdle { assertTrue(expandedRequested) }

        compose.onNode(hasSetTextAction()).performTextReplacement("meow")
        compose.onNodeWithContentDescription("blobcat").assertIsDisplayed()
        compose.onNodeWithTag("emoji_chip_cat_Memes").assertDoesNotExist()
    }

    @Test
    fun expandedSinglePaneCapsWidthAt400dpFiltersByChipAndInvokesClose() {
        var closed = false
        compose.setContent {
            TestTheme {
                EmojiPicker(
                    data = sampleCatalog(),
                    onEmojiSelected = {},
                    accountType = AccountType.Guest,
                    dismissAction = EmojiPickerDismissAction.Close { closed = true },
                    isExpandedLayout = true,
                )
            }
        }
        val bounds = compose.onNodeWithTag(EmojiPickerTags.EXPANDED_CONTAINER).getUnclippedBoundsInRoot()
        assertTrue("Expected compact dialog width <= 402.dp, got ${bounds.right - bounds.left}", bounds.right - bounds.left <= 402.dp)
        compose.onNodeWithTag("emoji_sidebar_cat_Memes").assertDoesNotExist()

        compose.onNodeWithTag("emoji_chip_cat_Memes").performClick()
        compose.onNodeWithContentDescription("doge_yay").assertIsDisplayed()
        compose.onNodeWithContentDescription("blobcat").assertDoesNotExist()

        compose.onNode(hasSetTextAction()).performTextReplacement("meow")
        compose.onNodeWithContentDescription("blobcat").assertIsDisplayed()
        compose.onNodeWithTag("emoji_chip_cat_Memes").assertDoesNotExist()

        compose.onNodeWithContentDescription(label(R.string.session_challenge_close)).performClick()
        compose.runOnIdle { assertTrue(closed) }
    }

    @Test
    fun expandedPopoverCapsWidthAt360dpAndHidesChipsWhenSingleSection() {
        compose.setContent {
            TestTheme {
                EmojiPicker(
                    data = persistentMapOf("Only" to persistentListOf(emoji("solo", "Only"))),
                    onEmojiSelected = {},
                    accountType = AccountType.Guest,
                    isExpandedLayout = true,
                    expandedStyle = EmojiPickerExpandedStyle.Popover,
                )
            }
        }
        val bounds = compose.onNodeWithTag(EmojiPickerTags.EXPANDED_CONTAINER).getUnclippedBoundsInRoot()
        assertTrue("Expected popover width <= 362.dp, got ${bounds.right - bounds.left}", bounds.right - bounds.left <= 362.dp)
        compose.onNodeWithTag("emoji_chip_cat_Only").assertDoesNotExist()
        compose.onNodeWithContentDescription("solo").assertIsDisplayed()
    }

    @Test
    fun categoriesNamedAllAndRecentDoNotCrashLazyNavContainers() {
        val trickyCatalog =
            persistentMapOf(
                "all" to persistentListOf(emoji("cat_all", "all")),
                "recent" to persistentListOf(emoji("cat_recent", "recent")),
            )
        var expanded by mutableStateOf(false)
        compose.setContent {
            TestTheme {
                EmojiPicker(
                    data = trickyCatalog,
                    onEmojiSelected = {},
                    accountType = AccountType.Guest,
                    isExpandedLayout = expanded,
                )
            }
        }
        compose.onNodeWithTag("emoji_chip_cat_all").performClick()
        compose.onNodeWithContentDescription("cat_all").assertIsDisplayed()

        compose.runOnIdle { expanded = true }
        compose.onNodeWithTag("emoji_chip_cat_recent").performClick()
        compose.onNodeWithContentDescription("cat_recent").assertIsDisplayed()
    }

    @Test
    fun duplicateShortcodesAndStaleFilterDoNotCrashOrResurrect() {
        val shared = emoji("shared_cat", "Cats")
        val initialData =
            persistentMapOf(
                "Cats" to persistentListOf(shared, emoji("only_cat", "Cats")),
                "Extra" to persistentListOf(shared, emoji("extra_emoji", "Extra")),
            )
        var data by mutableStateOf<ImmutableMap<String, ImmutableList<UiEmoji>>>(initialData)
        compose.setContent {
            TestTheme {
                EmojiPicker(
                    data = data,
                    onEmojiSelected = {},
                    accountType = AccountType.Guest,
                    isExpandedLayout = false,
                )
            }
        }
        compose.onNodeWithTag("emoji_chip_cat_Extra").performClick()
        compose.onNodeWithContentDescription("extra_emoji").assertIsDisplayed()

        compose.runOnIdle {
            data = persistentMapOf("Cats" to persistentListOf(shared, emoji("only_cat", "Cats")))
        }
        compose.onNodeWithContentDescription("only_cat").assertIsDisplayed()

        // Re-adding Extra must NOT resurrect the stale Extra filter; All stays active.
        compose.runOnIdle { data = initialData }
        compose.onNodeWithContentDescription("only_cat").assertIsDisplayed()
        compose.onNodeWithContentDescription("extra_emoji").assertIsDisplayed()
    }

    @Test
    fun composeDoneActionInvokesDismissWithoutDismissingOnEmojiTap() {
        val picked = mutableListOf<String>()
        var doneCount = 0
        compose.setContent {
            TestTheme {
                EmojiPicker(
                    data = sampleCatalog(),
                    onEmojiSelected = { picked += it.shortcode },
                    accountType = AccountType.Guest,
                    dismissAction = EmojiPickerDismissAction.Done { doneCount++ },
                    isExpandedLayout = false,
                )
            }
        }
        compose.onNodeWithContentDescription("blobcat").performClick()
        compose.onNodeWithContentDescription("doge_yay").performClick()
        compose.runOnIdle {
            assertEquals(listOf("blobcat", "doge_yay"), picked)
            assertEquals(0, doneCount)
        }
        compose.onNodeWithText(label(R.string.share_replies_done)).performClick()
        compose.runOnIdle { assertEquals(1, doneCount) }
    }

    @Test
    fun composeAnchoredPopoverPreservesSearchAcrossFoldAndAllowsContinuousInsert() {
        val picked = mutableListOf<String>()
        var expanded by mutableStateOf(true)
        var showPicker by mutableStateOf(true)

        compose.setContent {
            TestTheme {
                val pickerState = rememberEmojiPickerState()
                Box(modifier = Modifier.fillMaxSize()) {
                    if (showPicker && expanded) {
                        Box(modifier = Modifier.align(Alignment.BottomStart)) {
                            Popup(
                                popupPositionProvider = remember { AboveAnchorPopupPositionProvider(8, 12) },
                                onDismissRequest = { showPicker = false },
                                properties =
                                    PopupProperties(
                                        focusable = true,
                                        dismissOnBackPress = true,
                                        dismissOnClickOutside = true,
                                    ),
                            ) {
                                EmojiPicker(
                                    data = sampleCatalog(),
                                    onEmojiSelected = { picked += it.shortcode },
                                    accountType = AccountType.Guest,
                                    pickerState = pickerState,
                                    dismissAction = EmojiPickerDismissAction.Done { showPicker = false },
                                    isExpandedLayout = true,
                                    expandedStyle = EmojiPickerExpandedStyle.Popover,
                                )
                            }
                        }
                    } else if (showPicker) {
                        EmojiPicker(
                            data = sampleCatalog(),
                            onEmojiSelected = { picked += it.shortcode },
                            accountType = AccountType.Guest,
                            pickerState = pickerState,
                            dismissAction = EmojiPickerDismissAction.Done { showPicker = false },
                            isExpandedLayout = false,
                        )
                    }
                }
            }
        }

        // Select Memes category in expanded Popover, then fold -> category survives via hoisted EmojiPickerState
        compose.onNodeWithTag("emoji_chip_cat_Memes").performClick()
        compose.onNodeWithContentDescription("doge_yay").assertIsDisplayed()
        compose.onNodeWithContentDescription("blobcat").assertDoesNotExist()
        compose.runOnIdle { expanded = false }
        compose.onNodeWithContentDescription("doge_yay").assertIsDisplayed()
        compose.onNodeWithContentDescription("blobcat").assertDoesNotExist()

        // Unfold back to Popover, search "meow" and insert continuously
        compose.runOnIdle { expanded = true }
        compose.onNode(hasSetTextAction()).performTextReplacement("meow")
        compose.onNodeWithContentDescription("blobcat").performClick()
        compose.onNodeWithContentDescription("blobcat").performClick()
        compose.runOnIdle {
            assertEquals(listOf("blobcat", "blobcat"), picked)
            assertTrue(showPicker)
        }

        // Fold to Compact -> search query ("meow") also survives via hoisted EmojiPickerState
        compose.runOnIdle { expanded = false }
        compose.onNodeWithContentDescription("blobcat").assertIsDisplayed()
        compose.onNodeWithContentDescription("doge_yay").assertDoesNotExist()

        // Done dismisses picker cleanly
        compose.onNodeWithText(label(R.string.share_replies_done)).performClick()
        compose.runOnIdle { assertTrue(!showPicker) }
    }

    @Test
    fun asyncRecentLoadingDisplaysRecentAtTopWithoutScrollingOnCompactAndExpanded() {
        val largeCatalog =
            persistentMapOf(
                "Cats" to (1..36).map { i -> emoji("cat_$i", "Cats") }.toImmutableList(),
                "Memes" to (1..24).map { i -> emoji("meme_$i", "Memes") }.toImmutableList(),
            )
        val recentEmoji = emoji("recent_star", "Cats")
        var historyState by mutableStateOf<UiState<ImmutableList<UiEmoji>>>(UiState.Loading())
        var isExpanded by mutableStateOf(false)

        compose.setContent {
            TestTheme {
                Box(modifier = Modifier.height(320.dp)) {
                    EmojiPickerContent(
                        data = largeCatalog,
                        historyState = historyState,
                        onEmojiPick = {},
                        isExpandedLayout = isExpanded,
                    )
                }
            }
        }

        // Wait for initial Loading frame to settle before DB history arrives.
        compose.waitForIdle()
        compose.runOnIdle {
            historyState = UiState.Success(persistentListOf(recentEmoji))
        }

        // Compact: Recent section and emoji must be immediately visible at the top without scrolling.
        val recentBoundsCompact = compose.onNodeWithContentDescription("recent_star").assertIsDisplayed().getUnclippedBoundsInRoot()
        val firstCatBoundsCompact = compose.onNodeWithContentDescription("cat_1").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Recent emoji (${recentBoundsCompact.top}) above first category emoji (${firstCatBoundsCompact.top})",
            recentBoundsCompact.top < firstCatBoundsCompact.top,
        )

        // Expanded: repeat Loading -> Success transition and verify Recent is visible at top.
        compose.runOnIdle {
            historyState = UiState.Loading()
            isExpanded = true
        }
        compose.waitForIdle()
        compose.runOnIdle {
            historyState = UiState.Success(persistentListOf(recentEmoji))
        }

        val recentBoundsExpanded = compose.onNodeWithContentDescription("recent_star").assertIsDisplayed().getUnclippedBoundsInRoot()
        val firstCatBoundsExpanded = compose.onNodeWithContentDescription("cat_1").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Recent emoji (${recentBoundsExpanded.top}) above first category emoji (${firstCatBoundsExpanded.top}) on Expanded",
            recentBoundsExpanded.top < firstCatBoundsExpanded.top,
        )
    }

    @Test
    fun searchWorksImmediatelyEvenWhileHistoryIsLoading() {
        compose.setContent {
            TestTheme {
                EmojiPickerContent(
                    data = sampleCatalog(),
                    historyState = UiState.Loading(),
                    onEmojiPick = {},
                    isExpandedLayout = false,
                )
            }
        }

        compose.onNode(hasSetTextAction()).performTextReplacement("meow")
        compose.onNodeWithContentDescription("blobcat").assertIsDisplayed()
    }

    @Composable
    private fun TestTheme(content: @Composable () -> Unit) {
        CompositionLocalProvider(
            LocalGlobalAppearance provides GlobalAppearance(),
            LocalTimelineAppearance provides TimelineAppearance(),
        ) {
            MaterialExpressiveTheme(content = content)
        }
    }

    private fun label(id: Int) = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)
}

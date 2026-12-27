package dev.dimension.flare.ui.component

import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.WideNavigationRailValue
import androidx.compose.material3.adaptive.navigationsuite.ExperimentalMaterial3AdaptiveNavigationSuiteApi
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.material3.rememberWideNavigationRailState
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.window.DialogProperties
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.scene.DialogSceneStrategy
import androidx.test.platform.app.InstrumentationRegistry
import dev.dimension.flare.R
import dev.dimension.flare.data.model.appearance.GlobalAppearance
import dev.dimension.flare.ui.route.AndroidNavDisplay
import dev.dimension.flare.ui.route.Route
import dev.dimension.flare.ui.screen.home.addAccountItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import soup.compose.material.motion.animation.materialSharedAxisZ
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3AdaptiveNavigationSuiteApi::class)
class NavigationSuiteScaffold2Test {
    @get:Rule
    val composeRule = createComposeRule()

    private val isRtl: Boolean
        get() =
            InstrumentationRegistry
                .getInstrumentation()
                .targetContext.resources.configuration.layoutDirection ==
                View.LAYOUT_DIRECTION_RTL

    @Test
    fun addAccountStaysAlignedAndClickableInDrawer() {
        checkAddAccountAction(NavigationSuiteType.NavigationBar)
    }

    @Test
    fun addAccountStaysAlignedAndClickableInExpandedRail() {
        checkAddAccountAction(NavigationSuiteType.NavigationRail)
    }

    private fun checkAddAccountAction(layout: NavigationSuiteType) {
        val addLabel = InstrumentationRegistry.getInstrumentation().targetContext.getString(R.string.quick_menu_add_account)
        val accountName = mutableStateOf<String?>(null)
        var clicks = 0
        composeRule.setContent {
            MaterialTheme {
                androidx.compose.runtime.CompositionLocalProvider(LocalGlobalAppearance provides GlobalAppearance.Default) {
                    NavigationSuiteScaffold2(
                        navigationSuiteItems = {},
                        secondaryItems = {
                            accountName.value?.let { name ->
                                expandableItem(
                                    icon = { Box(Modifier.size(AvatarComponentDefaults.size)) },
                                    label = { Text(name) },
                                ) {
                                    item(selected = false, onClick = {}, icon = {}, label = { Text("Bookmarks") })
                                }
                            }
                            addAccountItem { clicks++ }
                        },
                        wideNavigationRailState = rememberWideNavigationRailState(WideNavigationRailValue.Expanded),
                        layoutType = layout,
                        showFab = false,
                    )
                }
            }
        }

        composeRule.onNodeWithText(addLabel).assertIsDisplayed().performClick()
        composeRule.runOnIdle { accountName.value = "River" }

        fun labelStart(text: String): Float {
            val bounds = composeRule.onNodeWithText(text, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            return if (isRtl) bounds.right else bounds.left
        }

        assertEquals(labelStart("River"), labelStart(addLabel), 1f)
        composeRule.onNodeWithText("River").performClick()
        composeRule.onNodeWithText("Bookmarks").assertIsDisplayed()
        composeRule
            .onNodeWithText(addLabel)
            .assertIsDisplayed()
            .performTouchInput {
                val trailingX = if (isRtl) width * 0.1f else width * 0.9f
                click(Offset(trailingX, height / 2f))
            }
        composeRule.runOnIdle { assertEquals(2, clicks) }

        composeRule.runOnIdle { accountName.value = null }
        composeRule.onNodeWithText("River").assertDoesNotExist()
        composeRule.onNodeWithText(addLabel).assertIsDisplayed()
        composeRule.runOnIdle { accountName.value = "Luna" }
        composeRule.onNodeWithText("Luna").assertIsDisplayed()
        composeRule.onNodeWithText("Bookmarks").assertDoesNotExist()
    }

    @Test
    fun navigationTransitionDoesNotDrawOverNavigationRail() {
        composeRule.mainClock.autoAdvance = false
        val backStack = mutableStateListOf<Route>(Route.Home)

        composeRule.setContent {
            MaterialTheme {
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalGlobalAppearance provides GlobalAppearance.Default,
                ) {
                    NavigationSuiteScaffold2(
                        navigationSuiteItems = {},
                        secondaryItems = {},
                        wideNavigationRailState = rememberWideNavigationRailState(),
                        modifier = Modifier.fillMaxSize(),
                        bottomBarAutoHideEnabled = false,
                        showFab = false,
                        layoutType = NavigationSuiteType.NavigationRail,
                        containerColor = NAVIGATION_RAIL_COLOR,
                    ) {
                        AndroidNavDisplay(
                            cornerShape = null,
                            onBack = { backStack.removeLastOrNull() },
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .testTag(NAV_DISPLAY_TAG),
                            sceneStrategies = emptyList(),
                            transitionSpec = { materialSharedAxisZ(true) },
                            popTransitionSpec = { materialSharedAxisZ(false) },
                            entries =
                                rememberDecoratedNavEntries(
                                    backStack = backStack,
                                    entryDecorators = emptyList(),
                                    entryProvider =
                                        entryProvider {
                                            entry<Route.Home> {
                                                Box(
                                                    Modifier
                                                        .fillMaxSize()
                                                        .background(Color.Red),
                                                )
                                            }
                                            entry<Route.Notification> {
                                                Box(
                                                    Modifier
                                                        .fillMaxSize()
                                                        .background(Color.Blue),
                                                )
                                            }
                                        },
                                ),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val navBounds =
            composeRule
                .onNodeWithTag(NAV_DISPLAY_TAG)
                .fetchSemanticsNode()
                .boundsInRoot
        val sampleX = if (isRtl) navBounds.right.roundToInt() + 2 else navBounds.left.roundToInt() - 2
        val sampleY = navBounds.center.y.roundToInt()
        val railColorBeforeTransition =
            composeRule.onRoot().captureToImage().toPixelMap()[sampleX, sampleY]

        composeRule.runOnIdle {
            backStack += Route.Notification
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.mainClock.advanceTimeBy(50)

        val railColorDuringTransition =
            composeRule.onRoot().captureToImage().toPixelMap()[sampleX, sampleY]

        assertEquals(railColorBeforeTransition.red, railColorDuringTransition.red, COLOR_TOLERANCE)
        assertEquals(railColorBeforeTransition.green, railColorDuringTransition.green, COLOR_TOLERANCE)
        assertEquals(railColorBeforeTransition.blue, railColorDuringTransition.blue, COLOR_TOLERANCE)
    }

    @Test
    fun fullscreenDialogOverlayIsNotClippedToNavigationContent() {
        val backStack = mutableStateListOf<Route>(Route.Home, Route.Notification)

        composeRule.setContent {
            MaterialTheme {
                androidx.compose.runtime.CompositionLocalProvider(
                    LocalGlobalAppearance provides GlobalAppearance.Default,
                ) {
                    NavigationSuiteScaffold2(
                        navigationSuiteItems = {},
                        secondaryItems = {},
                        wideNavigationRailState = rememberWideNavigationRailState(),
                        modifier = Modifier.fillMaxSize(),
                        bottomBarAutoHideEnabled = false,
                        showFab = false,
                        layoutType = NavigationSuiteType.NavigationRail,
                        containerColor = NAVIGATION_RAIL_COLOR,
                    ) {
                        AndroidNavDisplay(
                            cornerShape = null,
                            onBack = { backStack.removeLastOrNull() },
                            modifier =
                                Modifier
                                    .fillMaxSize()
                                    .testTag(NAV_DISPLAY_TAG),
                            sceneStrategies = listOf(DialogSceneStrategy()),
                            transitionSpec = { materialSharedAxisZ(true) },
                            popTransitionSpec = { materialSharedAxisZ(false) },
                            entries =
                                rememberDecoratedNavEntries(
                                    backStack = backStack,
                                    entryDecorators = emptyList(),
                                    entryProvider =
                                        entryProvider {
                                            entry<Route.Home> {
                                                Box(
                                                    Modifier
                                                        .fillMaxSize()
                                                        .background(Color.Red),
                                                )
                                            }
                                            entry<Route.Notification>(
                                                metadata =
                                                    DialogSceneStrategy.dialog(
                                                        DialogProperties(
                                                            usePlatformDefaultWidth = false,
                                                            decorFitsSystemWindows = false,
                                                        ),
                                                    ),
                                            ) {
                                                Box(
                                                    Modifier
                                                        .fillMaxSize()
                                                        .background(MEDIA_OVERLAY_COLOR)
                                                        .testTag(MEDIA_OVERLAY_TAG),
                                                )
                                            }
                                        },
                                ),
                        )
                    }
                }
            }
        }

        composeRule.waitForIdle()
        val navigationContentBounds =
            composeRule
                .onNodeWithTag(NAV_DISPLAY_TAG)
                .fetchSemanticsNode()
                .boundsInWindow
        val overlayBounds =
            composeRule
                .onNodeWithTag(MEDIA_OVERLAY_TAG)
                .fetchSemanticsNode()
                .boundsInWindow

        assertTrue(
            "Expected the fullscreen dialog to extend beyond the navigation content: " +
                "overlay=$overlayBounds, navigationContent=$navigationContentBounds",
            if (isRtl) overlayBounds.right > navigationContentBounds.right else overlayBounds.left < navigationContentBounds.left,
        )
    }

    private companion object {
        const val NAV_DISPLAY_TAG = "nav-display"
        const val MEDIA_OVERLAY_TAG = "media-overlay"
        val NAVIGATION_RAIL_COLOR = Color.Green
        val MEDIA_OVERLAY_COLOR = Color.Magenta
        const val COLOR_TOLERANCE = 0.01f
    }
}

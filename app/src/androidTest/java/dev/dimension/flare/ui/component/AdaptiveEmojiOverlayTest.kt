package dev.dimension.flare.ui.component

import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import dev.dimension.flare.ui.component.platform.LocalWindowSizeClass
import dev.dimension.flare.ui.component.platform.WindowSizeClass
import dev.dimension.flare.ui.route.AndroidNavDisplay
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalMaterial3Api::class)
class AdaptiveEmojiOverlayTest {
    @get:Rule
    val compose = createComposeRule()

    private data object BaseKey : NavKey

    private data object AdaptiveOverlayKey : NavKey

    @Test
    fun adaptiveBottomSheetPreservesStateAcrossFoldUnfoldAndDismissesCleanly() {
        var windowSize by mutableStateOf(WindowSizeClass.Compact)
        val backStack = mutableStateListOf<NavKey>(BaseKey, AdaptiveOverlayKey)
        var capturedExpand: (() -> Unit)? = null

        compose.setContent {
            MaterialExpressiveTheme {
                CompositionLocalProvider(LocalWindowSizeClass provides windowSize) {
                    val provider =
                        remember {
                            { key: NavKey ->
                                when (key) {
                                    BaseKey -> {
                                        NavEntry(key) {
                                            Box(Modifier.fillMaxSize().testTag("base"))
                                        }
                                    }

                                    AdaptiveOverlayKey -> {
                                        NavEntry(
                                            key,
                                            metadata = BottomSheetSceneStrategy.bottomSheet(adaptiveDialog = true),
                                        ) {
                                            capturedExpand = LocalBottomSheetExpandRequest.current
                                            var counter by rememberSaveable { mutableStateOf(0) }
                                            Box(
                                                Modifier
                                                    .size(200.dp)
                                                    .testTag("adaptive_overlay"),
                                            ) {
                                                androidx.compose.material3.TextButton(
                                                    onClick = { counter++ },
                                                ) {
                                                    Text("Count=$counter")
                                                }
                                            }
                                        }
                                    }

                                    else -> {
                                        error("Unexpected key: $key")
                                    }
                                }
                            }
                        }
                    AndroidNavDisplay(
                        entries =
                            rememberDecoratedNavEntries(
                                backStack = backStack,
                                entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator()),
                                entryProvider = provider,
                            ),
                        sceneStrategies = remember { listOf(BottomSheetSceneStrategy()) },
                        cornerShape = null,
                        transitionSpec = { fadeIn() togetherWith fadeOut() },
                        popTransitionSpec = { fadeIn() togetherWith fadeOut() },
                        onBack = { backStack.removeLastOrNull() },
                    )
                }
            }
        }

        compose.onNodeWithText("Count=0").performClick()
        compose.onNodeWithText("Count=1").assertIsDisplayed()
        compose.runOnIdle {
            assertTrue(capturedExpand != null)
            capturedExpand?.invoke()
            windowSize = WindowSizeClass.Expanded
        }
        // State must survive Compact -> Expanded transition.
        compose.onNodeWithText("Count=1").assertIsDisplayed()

        // State must also survive Expanded -> Compact transition before dismissal.
        compose.runOnIdle { windowSize = WindowSizeClass.Compact }
        compose.onNodeWithText("Count=1").assertIsDisplayed()

        compose.runOnIdle { backStack.removeLastOrNull() }
        compose.onNodeWithTag("adaptive_overlay").assertDoesNotExist()
        compose.onNodeWithTag("base").assertIsDisplayed()
    }

    @Test
    fun adaptiveBottomSheetOpenedDirectlyOnExpandedDismissesCleanly() {
        val backStack = mutableStateListOf<NavKey>(BaseKey, AdaptiveOverlayKey)

        compose.setContent {
            MaterialExpressiveTheme {
                CompositionLocalProvider(LocalWindowSizeClass provides WindowSizeClass.Expanded) {
                    val provider =
                        remember {
                            { key: NavKey ->
                                when (key) {
                                    BaseKey -> {
                                        NavEntry(key) {
                                            Box(Modifier.fillMaxSize().testTag("base"))
                                        }
                                    }

                                    AdaptiveOverlayKey -> {
                                        NavEntry(
                                            key,
                                            metadata = BottomSheetSceneStrategy.bottomSheet(adaptiveDialog = true),
                                        ) {
                                            Box(Modifier.size(200.dp).testTag("adaptive_overlay")) {
                                                Text("Expanded Overlay")
                                            }
                                        }
                                    }

                                    else -> {
                                        error("Unexpected key: $key")
                                    }
                                }
                            }
                        }
                    AndroidNavDisplay(
                        entries = rememberDecoratedNavEntries(backStack, emptyList(), provider),
                        sceneStrategies = remember { listOf(BottomSheetSceneStrategy()) },
                        cornerShape = null,
                        transitionSpec = { fadeIn() togetherWith fadeOut() },
                        popTransitionSpec = { fadeIn() togetherWith fadeOut() },
                        onBack = { backStack.removeLastOrNull() },
                    )
                }
            }
        }

        compose.onNodeWithTag("adaptive_overlay").assertIsDisplayed()
        compose.runOnIdle { backStack.removeLastOrNull() }
        compose.onNodeWithTag("adaptive_overlay").assertDoesNotExist()
        compose.onNodeWithTag("base").assertIsDisplayed()
    }
}

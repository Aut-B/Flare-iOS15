package dev.dimension.flare.ui.screen.compose

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.adaptive.navigationsuite.ExperimentalMaterial3AdaptiveNavigationSuiteApi
import androidx.compose.material3.adaptive.navigationsuite.NavigationSuiteType
import androidx.compose.material3.rememberWideNavigationRailState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventDispatcherOwner
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import dev.dimension.flare.data.datasource.microblog.ComposeReplyRestriction
import dev.dimension.flare.data.model.appearance.GlobalAppearance
import dev.dimension.flare.data.model.appearance.TimelineAppearance
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.component.AdaptiveFullScreenDialogScaffold
import dev.dimension.flare.ui.component.AdaptiveFullScreenDialogTags
import dev.dimension.flare.ui.component.COMPOSE_FAB_SHARED_KEY
import dev.dimension.flare.ui.component.ComposeReplyRestrictionMenu
import dev.dimension.flare.ui.component.DisplayCornerRadii
import dev.dimension.flare.ui.component.FullScreenDialogOverlayHost
import dev.dimension.flare.ui.component.FullScreenDialogSceneStrategy
import dev.dimension.flare.ui.component.LocalBottomBarShowing
import dev.dimension.flare.ui.component.LocalDisplayCornerRadii
import dev.dimension.flare.ui.component.LocalFullScreenDialogOverlayHost
import dev.dimension.flare.ui.component.LocalGlobalAppearance
import dev.dimension.flare.ui.component.LocalTimelineAppearance
import dev.dimension.flare.ui.component.NavigationSuiteScaffold2
import dev.dimension.flare.ui.component.composeFabAnchorModifier
import dev.dimension.flare.ui.component.composeFabContainerTransformMetadata
import dev.dimension.flare.ui.component.composeFabVisibilityEnter
import dev.dimension.flare.ui.component.composeFabVisibilityExit
import dev.dimension.flare.ui.component.composeModalDialogMetadata
import dev.dimension.flare.ui.component.platform.LocalWindowSizeClass
import dev.dimension.flare.ui.component.platform.WindowSizeClass
import dev.dimension.flare.ui.component.rememberFullScreenDialogSceneStrategy
import dev.dimension.flare.ui.component.status.StatusVisibilityComponent
import dev.dimension.flare.ui.model.UiHandle
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.createSampleUser
import dev.dimension.flare.ui.render.toUiPlainText
import dev.dimension.flare.ui.route.AndroidNavDisplay
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalMaterial3Api::class)
class AdaptiveComposeDialogTest {
    @get:Rule
    val compose = createComposeRule()

    private data object HomeKey : NavKey

    private data object ComposeKey : NavKey

    private fun sampleProfile(
        id: String,
        rawHandle: String,
        host: String,
        displayOverride: String? = null,
        displayName: String = rawHandle,
    ): UiProfile =
        createSampleUser().copy(
            key = MicroBlogKey(id, host),
            handle = UiHandle(raw = rawHandle, host = host, displayOverride = displayOverride),
            avatar = null,
            banner = null,
            nameInternal = displayName.toUiPlainText(),
        )

    @Test
    fun compactFullScreenPlacesPostButtonInTopHeaderAboveBodyAndHidesDraftButton() {
        val backStack = mutableStateListOf<NavKey>(HomeKey, ComposeKey)

        compose.setContent {
            MaterialExpressiveTheme {
                CompositionLocalProvider(LocalWindowSizeClass provides WindowSizeClass.Compact) {
                    val strategy = remember { FullScreenDialogSceneStrategy<NavKey>() }
                    val provider =
                        remember {
                            { key: NavKey ->
                                when (key) {
                                    HomeKey -> {
                                        NavEntry(key) {
                                            Box(Modifier.fillMaxSize().testTag("home_backdrop"))
                                        }
                                    }

                                    ComposeKey -> {
                                        NavEntry(
                                            key,
                                            metadata = FullScreenDialogSceneStrategy.fullScreenDialog(),
                                        ) {
                                            AdaptiveFullScreenDialogScaffold(
                                                isDialog = false,
                                                title = { Text("Compose") },
                                                onDismiss = { backStack.removeLastOrNull() },
                                                primaryAction = {
                                                    Button(
                                                        onClick = {},
                                                        shape = CircleShape,
                                                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                                                        modifier = Modifier.heightIn(min = 40.dp).testTag("post_btn"),
                                                    ) {
                                                        Text("Post")
                                                    }
                                                },
                                                bottomBarTrailing = {
                                                    ComposeCharacterCounter(remaining = 450, maxLength = 500)
                                                },
                                            ) {
                                                Text("Pure editor body", modifier = Modifier.testTag("editor_body"))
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
                        sceneStrategies = remember(strategy) { listOf(strategy) },
                        cornerShape = null,
                        transitionSpec = { fadeIn() togetherWith fadeOut() },
                        popTransitionSpec = { fadeIn() togetherWith fadeOut() },
                        onBack = { backStack.removeLastOrNull() },
                    )
                }
            }
        }

        compose.onNodeWithText("Post").assertIsDisplayed()
        compose.onNodeWithText("Drafts").assertDoesNotExist()
        val postBounds = compose.onNodeWithTag("post_btn").getUnclippedBoundsInRoot()
        val bodyBounds = compose.onNodeWithTag(AdaptiveFullScreenDialogTags.BODY).getUnclippedBoundsInRoot()
        val bottomBarBounds = compose.onNodeWithTag(AdaptiveFullScreenDialogTags.BOTTOM_BAR).getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Post button (${postBounds.bottom}) to sit above body (${bodyBounds.top}) on Compact",
            postBounds.bottom <= bodyBounds.top + 4.dp,
        )
        assertTrue(
            "Expected DockedToolbar (${bottomBarBounds.top}) to sit below body (${bodyBounds.top})",
            bottomBarBounds.top >= bodyBounds.top,
        )
    }

    @Test
    fun mediumModalDialogCapsWidthAt560dpMovesPostToFooterAndPreservesStateAcrossFoldUnfold() {
        var windowSize by mutableStateOf(WindowSizeClass.Expanded)
        val backStack = mutableStateListOf<NavKey>(HomeKey, ComposeKey)

        compose.setContent {
            MaterialExpressiveTheme {
                CompositionLocalProvider(LocalWindowSizeClass provides windowSize) {
                    val strategy = remember { FullScreenDialogSceneStrategy<NavKey>() }
                    val provider =
                        remember {
                            { key: NavKey ->
                                when (key) {
                                    HomeKey -> {
                                        NavEntry(key) {
                                            Box(Modifier.fillMaxSize().testTag("home_backdrop"))
                                        }
                                    }

                                    ComposeKey -> {
                                        NavEntry(
                                            key,
                                            metadata = FullScreenDialogSceneStrategy.fullScreenDialog(),
                                        ) {
                                            val textFieldState = rememberTextFieldState(initialText = "Draft survives fold")
                                            AdaptiveFullScreenDialogScaffold(
                                                title = { Text("Compose") },
                                                onDismiss = { backStack.removeLastOrNull() },
                                                primaryAction = {
                                                    Button(
                                                        onClick = {},
                                                        shape = CircleShape,
                                                        modifier = Modifier.testTag("post_btn"),
                                                    ) {
                                                        Text("Post")
                                                    }
                                                },
                                                bottomBarTrailing = {
                                                    ComposeCharacterCounter(remaining = 480, maxLength = 500)
                                                },
                                            ) {
                                                TextField(
                                                    state = textFieldState,
                                                    lineLimits = TextFieldLineLimits.MultiLine(minHeightInLines = 4),
                                                    contentPadding = PaddingValues(0.dp),
                                                    modifier = Modifier.fillMaxWidth().testTag("editor_field"),
                                                    colors =
                                                        TextFieldDefaults.colors(
                                                            focusedContainerColor = Color.Transparent,
                                                            unfocusedContainerColor = Color.Transparent,
                                                            focusedIndicatorColor = Color.Transparent,
                                                            unfocusedIndicatorColor = Color.Transparent,
                                                        ),
                                                )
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
                        sceneStrategies = remember(strategy) { listOf(strategy) },
                        cornerShape = null,
                        transitionSpec = { fadeIn() togetherWith fadeOut() },
                        popTransitionSpec = { fadeIn() togetherWith fadeOut() },
                        onBack = { backStack.removeLastOrNull() },
                    )
                }
            }
        }

        // Expanded/Medium modal dialog assertions
        val containerBounds = compose.onNodeWithTag(AdaptiveFullScreenDialogTags.CONTAINER).getUnclippedBoundsInRoot()
        val containerWidth = containerBounds.right - containerBounds.left
        assertTrue("Expected dialog width ($containerWidth) <= 562.dp", containerWidth <= 562.dp)

        val postBoundsExpanded = compose.onNodeWithTag("post_btn").getUnclippedBoundsInRoot()
        val bodyBoundsExpanded = compose.onNodeWithTag(AdaptiveFullScreenDialogTags.BODY).getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Post button (${postBoundsExpanded.top}) in bottom footer below body (${bodyBoundsExpanded.bottom})",
            postBoundsExpanded.top >= bodyBoundsExpanded.bottom - 4.dp,
        )
        compose.onNodeWithText("Draft survives fold").assertIsDisplayed()

        // Fold to Compact -> text persists and Post moves back to top header
        compose.runOnIdle { windowSize = WindowSizeClass.Compact }
        compose.onNodeWithText("Draft survives fold").assertIsDisplayed()
        val postBoundsCompact = compose.onNodeWithTag("post_btn").getUnclippedBoundsInRoot()
        val bodyBoundsCompact = compose.onNodeWithTag(AdaptiveFullScreenDialogTags.BODY).getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Post button (${postBoundsCompact.bottom}) in top header on Compact (${bodyBoundsCompact.top})",
            postBoundsCompact.bottom <= bodyBoundsCompact.top + 4.dp,
        )

        // Unfold back to Expanded -> text still persists
        compose.runOnIdle { windowSize = WindowSizeClass.Expanded }
        compose.onNodeWithText("Draft survives fold").assertIsDisplayed()
    }

    @Test
    fun accountSelectorBarShowsHandleForSingleAccountAllAvatarsForMultiAndOriginalDropdown() {
        val accounts =
            listOf(
                sampleProfile("1", "tlaster", "misskey.io", displayName = "Tlaster"),
                sampleProfile("2", "shinobu_dev", "mastodon.social", displayName = "Shinobu K."),
                sampleProfile(
                    "3",
                    "flareapp.bsky.social",
                    "bsky.social",
                    displayOverride = "@flareapp.bsky.social",
                    displayName = "Flare App",
                ),
                sampleProfile("4", "neko_lens", "mstdn.jp", displayName = "Neko Lens"),
                sampleProfile("5", "kuro_notes", "misskey.design", displayName = "Kuro Notes"),
                sampleProfile("6", "pixel_daily", "pixelfed.social", displayName = "Pixel Daily"),
            )

        compose.setContent {
            MaterialExpressiveTheme {
                CompositionLocalProvider(LocalTimelineAppearance provides TimelineAppearance()) {
                    var selectedKeys by remember { mutableStateOf(setOf(accounts[0].key)) }
                    var expanded by remember { mutableStateOf(false) }
                    val selectedProfiles = accounts.filter { it.key in selectedKeys }
                    val toggleAccount: (MicroBlogKey) -> Unit = { key ->
                        if (key in selectedKeys) {
                            if (selectedKeys.size > 1) selectedKeys = selectedKeys - key
                        } else {
                            selectedKeys = selectedKeys + key
                        }
                    }

                    AdaptiveFullScreenDialogScaffold(
                        isDialog = false,
                        title = {
                            ComposeAccountSelectorBar(
                                accounts = accounts,
                                selectedProfiles = selectedProfiles,
                                expanded = expanded,
                                canSwitchAccounts = true,
                                badgeBackgroundColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                                onExpandedChange = { expanded = it },
                                onToggleAccount = toggleAccount,
                            )
                        },
                        subtitle = null,
                        onDismiss = {},
                        primaryAction = { Button(onClick = {}) { Text("Post") } },
                    ) {
                        Text("Editor")
                    }
                }
            }
        }

        // Single account: exposes single TalkBack label + >=48dp touch target + avatar + add button
        compose.onNodeWithContentDescription("@tlaster@misskey.io", substring = true).assertIsDisplayed()
        val selectorBounds = compose.onNodeWithTag(ComposeAccountPickerTags.SELECTOR_BAR).getUnclippedBoundsInRoot()
        assertTrue(
            "Expected account selector touch target height (${selectorBounds.bottom - selectorBounds.top}) >= 48.dp",
            selectorBounds.bottom - selectorBounds.top >= 48.dp,
        )
        compose.onNodeWithTag(ComposeAccountPickerTags.avatarTag(accounts[0].key), useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag(ComposeAccountPickerTags.ADD_BUTTON, useUnmergedTree = true).assertIsDisplayed()

        // Open original dropdown menu and select multiple accounts without dismissing
        compose.onNodeWithTag(ComposeAccountPickerTags.SELECTOR_BAR).performClick()
        compose.onNodeWithTag(ComposeAccountPickerTags.rowTag(accounts[0].key)).assertIsEnabled().assertIsOn()
        compose.onNodeWithTag(ComposeAccountPickerTags.rowTag(accounts[1].key)).assertIsDisplayed().assertIsOff()
        compose.onNodeWithTag(ComposeAccountPickerTags.rowTag(accounts[1].key)).performClick()
        compose.onNodeWithTag(ComposeAccountPickerTags.rowTag(accounts[1].key)).assertIsOn()
        compose.onNodeWithTag(ComposeAccountPickerTags.rowTag(accounts[2].key)).performClick()

        // Multi-account mode: displays every selected avatar directly without collapsing into +N badge
        compose.onNodeWithTag(ComposeAccountPickerTags.avatarTag(accounts[0].key), useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag(ComposeAccountPickerTags.avatarTag(accounts[1].key), useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag(ComposeAccountPickerTags.avatarTag(accounts[2].key), useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithTag(ComposeAccountPickerTags.rowTag(accounts[0].key)).assertIsEnabled().assertIsOn()
    }

    @Test
    fun visibilityIconButtonUpdatesStateDescriptionAndCloseShowsDiscardDialog() {
        var dismissed = false

        compose.setContent {
            MaterialExpressiveTheme {
                var visibility by remember { mutableStateOf(UiTimelineV2.Post.Visibility.Public) }
                var showConfirm by rememberSaveable { mutableStateOf(false) }

                BackHandler(enabled = true) { showConfirm = true }

                AdaptiveFullScreenDialogScaffold(
                    isDialog = false,
                    title = { Text("Compose") },
                    onDismiss = { showConfirm = true },
                    primaryAction = { Button(onClick = {}) { Text("Post") } },
                    bottomBarLeading = {
                        val visibilityLabel =
                            if (visibility == UiTimelineV2.Post.Visibility.Public) "Public" else "Followers"
                        IconButton(
                            onClick = {
                                visibility =
                                    if (visibility == UiTimelineV2.Post.Visibility.Public) {
                                        UiTimelineV2.Post.Visibility.Followers
                                    } else {
                                        UiTimelineV2.Post.Visibility.Public
                                    }
                            },
                            modifier =
                                Modifier.semantics {
                                    contentDescription = "Change visibility"
                                    stateDescription = visibilityLabel
                                },
                        ) {
                            Box(modifier = Modifier.clearAndSetSemantics {}) {
                                StatusVisibilityComponent(visibility = visibility, iconHeight = 18.dp)
                            }
                        }
                    },
                    bottomBarTrailing = {
                        ComposeCharacterCounter(remaining = 18, maxLength = 500)
                    },
                ) {
                    Text("Unsaved text")
                }

                if (showConfirm) {
                    AlertDialog(
                        onDismissRequest = { showConfirm = false },
                        title = { Text("Save draft?") },
                        text = { Text("You have unsaved changes.") },
                        confirmButton = {
                            Button(onClick = { showConfirm = false }) { Text("Save") }
                        },
                        dismissButton = {
                            TextButton(
                                onClick = {
                                    showConfirm = false
                                    dismissed = true
                                },
                            ) {
                                Text("Discard")
                            }
                        },
                    )
                }
            }
        }

        // Visibility starts Public and updates to Followers when tapped
        compose
            .onNodeWithContentDescription("Change visibility")
            .assert(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, "Public"))
        compose.onNodeWithContentDescription("Change visibility").performClick()
        compose
            .onNodeWithContentDescription("Change visibility")
            .assert(SemanticsMatcher.expectValue(androidx.compose.ui.semantics.SemanticsProperties.StateDescription, "Followers"))

        // Tapping Close shows "Save draft?" with "Save" & "Discard"
        compose.onNodeWithContentDescription("Go back").performClick()
        compose.onNodeWithText("Save draft?").assertIsDisplayed()
        compose.onNodeWithText("Save").assertIsDisplayed()
        compose.onNodeWithText("Discard").assertIsDisplayed()
        compose.onNodeWithText("Discard").performClick()
        compose.runOnIdle { assertTrue(dismissed) }
    }

    @Test
    fun mediumModalDialogBackPressInterceptsUnsavedAndDismissesWhenEmpty() {
        val backStack = mutableStateListOf<NavKey>(HomeKey, ComposeKey)
        var hasUnsaved by mutableStateOf(true)
        var dialogBackDispatcher: androidx.activity.OnBackPressedDispatcher? = null

        compose.setContent {
            MaterialExpressiveTheme {
                CompositionLocalProvider(LocalWindowSizeClass provides WindowSizeClass.Expanded) {
                    val strategy = remember { FullScreenDialogSceneStrategy<NavKey>() }
                    val provider =
                        remember {
                            { key: NavKey ->
                                when (key) {
                                    HomeKey -> {
                                        NavEntry(key) {
                                            Box(Modifier.fillMaxSize().testTag("home_backdrop"))
                                        }
                                    }

                                    ComposeKey -> {
                                        NavEntry(
                                            key,
                                            metadata = FullScreenDialogSceneStrategy.fullScreenDialog(),
                                        ) {
                                            dialogBackDispatcher = LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
                                            var showConfirm by rememberSaveable { mutableStateOf(false) }
                                            BackHandler(enabled = hasUnsaved) { showConfirm = true }
                                            AdaptiveFullScreenDialogScaffold(
                                                isDialog = true,
                                                title = { Text("Compose") },
                                                onDismiss = {
                                                    if (hasUnsaved) showConfirm = true else backStack.removeLastOrNull()
                                                },
                                                primaryAction = { Button(onClick = {}) { Text("Post") } },
                                            ) {
                                                Text("Dialog editor")
                                            }
                                            if (showConfirm) {
                                                AlertDialog(
                                                    onDismissRequest = { showConfirm = false },
                                                    title = { Text("Save draft?") },
                                                    confirmButton = {
                                                        Button(onClick = { showConfirm = false }) { Text("Save") }
                                                    },
                                                    dismissButton = {
                                                        TextButton(
                                                            onClick = {
                                                                showConfirm = false
                                                                backStack.removeLastOrNull()
                                                            },
                                                        ) {
                                                            Text("Discard")
                                                        }
                                                    },
                                                )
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
                        sceneStrategies = remember(strategy) { listOf(strategy) },
                        cornerShape = null,
                        transitionSpec = { fadeIn() togetherWith fadeOut() },
                        popTransitionSpec = { fadeIn() togetherWith fadeOut() },
                        onBack = { backStack.removeLastOrNull() },
                    )
                }
            }
        }

        // Unsaved Back press inside Dialog must trigger child BackHandler -> "Save draft?"
        compose.runOnIdle { dialogBackDispatcher?.onBackPressed() }
        compose.onNodeWithText("Save draft?").assertIsDisplayed()
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithText("Save draft?").assertDoesNotExist()
        compose.onNodeWithText("Dialog editor").assertIsDisplayed()

        // Empty Back press inside Dialog must fall through to FullScreenDialogScene's outer BackHandler -> dismiss
        compose.runOnIdle {
            hasUnsaved = false
        }
        compose.runOnIdle { dialogBackDispatcher?.onBackPressed() }
        compose.onNodeWithText("Dialog editor").assertDoesNotExist()
        compose.onNodeWithTag("home_backdrop").assertIsDisplayed()
    }

    @Test
    fun expandedDialogPlacesAccountSelectorDirectlyInHeaderWhenTitleOmitted() {
        val accounts =
            listOf(
                sampleProfile("1", "tlaster", "misskey.io", displayName = "Tlaster"),
                sampleProfile("2", "shinobu_dev", "mastodon.social", displayName = "Shinobu K."),
            )

        compose.setContent {
            MaterialExpressiveTheme {
                CompositionLocalProvider(LocalTimelineAppearance provides TimelineAppearance()) {
                    var selectedKeys by remember { mutableStateOf(setOf(accounts[0].key)) }
                    var expanded by remember { mutableStateOf(false) }
                    val selectedProfiles = accounts.filter { it.key in selectedKeys }

                    AdaptiveFullScreenDialogScaffold(
                        isDialog = true,
                        title = {
                            ComposeAccountSelectorBar(
                                accounts = accounts,
                                selectedProfiles = selectedProfiles,
                                expanded = expanded,
                                canSwitchAccounts = true,
                                badgeBackgroundColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                                onExpandedChange = { expanded = it },
                                onToggleAccount = { key ->
                                    if (key in selectedKeys) {
                                        if (selectedKeys.size > 1) selectedKeys = selectedKeys - key
                                    } else {
                                        selectedKeys = selectedKeys + key
                                    }
                                },
                            )
                        },
                        subtitle = null,
                        onDismiss = {},
                        primaryAction = { Button(onClick = {}) { Text("Post") } },
                    ) {
                        Text("Body")
                    }
                }
            }
        }

        val selectorBounds = compose.onNodeWithTag(ComposeAccountPickerTags.SELECTOR_BAR).getUnclippedBoundsInRoot()
        val bodyBounds = compose.onNodeWithTag(AdaptiveFullScreenDialogTags.BODY).getUnclippedBoundsInRoot()
        assertTrue(
            "Expected account selector (${selectorBounds.bottom}) directly inside dialog header above body (${bodyBounds.top})",
            selectorBounds.bottom <= bodyBounds.top + 4.dp,
        )
        compose.onNodeWithTag(ComposeAccountPickerTags.SELECTOR_BAR).performClick()
        compose.onNodeWithTag(ComposeAccountPickerTags.rowTag(accounts[1].key)).performClick()
        compose.onNodeWithTag(ComposeAccountPickerTags.avatarTag(accounts[1].key), useUnmergedTree = true).assertIsDisplayed()
    }

    @OptIn(ExperimentalMaterial3AdaptiveNavigationSuiteApi::class)
    @Test
    fun fullScreenDialogOverlayKeepsCompactBottomBarShowingActiveWhileCoveringNavigationSuite() {
        val backStack = mutableStateListOf<NavKey>(HomeKey)

        compose.setContent {
            MaterialExpressiveTheme {
                CompositionLocalProvider(
                    LocalWindowSizeClass provides WindowSizeClass.Compact,
                    LocalGlobalAppearance provides GlobalAppearance(),
                    LocalTimelineAppearance provides TimelineAppearance(),
                ) {
                    val railState = rememberWideNavigationRailState()
                    val overlayHost = remember { FullScreenDialogOverlayHost() }
                    val strategy = rememberFullScreenDialogSceneStrategy<NavKey>()
                    val provider =
                        remember {
                            { key: NavKey ->
                                when (key) {
                                    HomeKey -> {
                                        NavEntry(key) {
                                            Text(
                                                text = "BottomBarShowing=${LocalBottomBarShowing.current}",
                                                modifier = Modifier.testTag("bottom_bar_showing"),
                                            )
                                        }
                                    }

                                    ComposeKey -> {
                                        NavEntry(
                                            key,
                                            metadata = FullScreenDialogSceneStrategy.fullScreenDialog(),
                                        ) {
                                            AdaptiveFullScreenDialogScaffold(
                                                title = { Text("Compose") },
                                                onDismiss = { backStack.removeLastOrNull() },
                                                primaryAction = { Button(onClick = {}) { Text("Post") } },
                                            ) {
                                                Text("Overlay Compose", modifier = Modifier.testTag("overlay_compose_body"))
                                            }
                                        }
                                    }

                                    else -> {
                                        error("Unexpected key: $key")
                                    }
                                }
                            }
                        }

                    CompositionLocalProvider(
                        LocalFullScreenDialogOverlayHost provides overlayHost,
                    ) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            NavigationSuiteScaffold2(
                                wideNavigationRailState = railState,
                                layoutType = NavigationSuiteType.NavigationBar,
                                showFab = false,
                                navigationSuiteItems = {
                                    item(
                                        selected = true,
                                        onClick = {},
                                        icon = { Text("HomeTabIcon") },
                                        label = { Text("HomeTab") },
                                    )
                                },
                                secondaryItems = {},
                            ) {
                                AndroidNavDisplay(
                                    entries =
                                        rememberDecoratedNavEntries(
                                            backStack = backStack,
                                            entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator()),
                                            entryProvider = provider,
                                        ),
                                    sceneStrategies = remember(strategy) { listOf(strategy) },
                                    cornerShape = null,
                                    transitionSpec = { fadeIn() togetherWith fadeOut() },
                                    popTransitionSpec = { fadeIn() togetherWith fadeOut() },
                                    onBack = { backStack.removeLastOrNull() },
                                )
                            }
                            overlayHost.overlayContent?.invoke()
                        }
                    }
                }
            }
        }

        compose.onNodeWithText("BottomBarShowing=true").assertIsDisplayed()
        compose.onNodeWithText("HomeTabIcon").assertIsDisplayed()

        compose.runOnIdle { backStack.add(ComposeKey) }
        compose.onNodeWithTag("overlay_compose_body").assertIsDisplayed()
        // Home keeps LocalBottomBarShowing = true underneath the full-screen overlay so its top-left avatar never disappears.
        compose.onNodeWithText("BottomBarShowing=true").assertExists()
    }

    @Test
    fun pollCardOmitsLimitsHintAndHidesRemoveButtonForFirstTwoOptions() {
        compose.setContent {
            MaterialExpressiveTheme {
                val options =
                    remember {
                        listOf(
                            TextFieldState("First option"),
                            TextFieldState("Second option"),
                            TextFieldState("Third option"),
                        ).toPersistentList()
                    }
                ComposePollCard(
                    visible = true,
                    allowsMultiple = true,
                    pollSingleChoice = true,
                    isSupported = true,
                    canAddPollOption = true,
                    options = options,
                    expiredAt = PollExpiration.Days1,
                    showExpirationMenu = false,
                    keyboardOptions = KeyboardOptions.Default,
                    onSelectSingleChoice = {},
                    onAddOption = {},
                    onRemoveOption = {},
                    onShowExpirationMenu = {},
                    onSelectExpiration = {},
                )
            }
        }

        compose.onNodeWithText("Enter 2 to", substring = true).assertDoesNotExist()
        compose.onNodeWithContentDescription("Remove poll option 1").assertDoesNotExist()
        compose.onNodeWithContentDescription("Remove poll option 2").assertDoesNotExist()
        compose.onNodeWithContentDescription("Remove poll option 3").assertIsDisplayed()
        compose.onNodeWithText("Add poll option").assertIsDisplayed()
        compose.onNodeWithText("1 day").assertIsDisplayed()
    }

    @Test
    fun headerShowsSecondaryDraftsActionOnCompactAndExpandedLayouts() {
        var isDialog by mutableStateOf(false)
        var draftClicks = 0

        compose.setContent {
            MaterialExpressiveTheme {
                AdaptiveFullScreenDialogScaffold(
                    isDialog = isDialog,
                    title = { Text("Compose") },
                    onDismiss = {},
                    secondaryAction = {
                        TextButton(
                            onClick = { draftClicks++ },
                            modifier = Modifier.testTag("drafts_btn"),
                        ) {
                            Text("Drafts")
                        }
                    },
                    primaryAction = {
                        Button(
                            onClick = {},
                            modifier = Modifier.testTag("post_btn"),
                        ) {
                            Text("Post")
                        }
                    },
                ) {
                    Text("Body")
                }
            }
        }

        // Compact: Drafts appears in top header to the left of Post, above body
        val draftsCompact = compose.onNodeWithTag("drafts_btn").getUnclippedBoundsInRoot()
        val postCompact = compose.onNodeWithTag("post_btn").getUnclippedBoundsInRoot()
        val bodyCompact = compose.onNodeWithTag(AdaptiveFullScreenDialogTags.BODY).getUnclippedBoundsInRoot()
        assertTrue("Expected Drafts to the left of Post on Compact", draftsCompact.right <= postCompact.left + 4.dp)
        assertTrue("Expected Drafts above body on Compact", draftsCompact.bottom <= bodyCompact.top + 4.dp)
        compose.onNodeWithTag("drafts_btn").performClick()
        compose.runOnIdle { assertEquals(1, draftClicks) }

        // Expanded dialog: Drafts stays in top header above body while Post is in footer
        compose.runOnIdle { isDialog = true }
        val draftsDialog = compose.onNodeWithTag("drafts_btn").getUnclippedBoundsInRoot()
        val bodyDialog = compose.onNodeWithTag(AdaptiveFullScreenDialogTags.BODY).getUnclippedBoundsInRoot()
        assertTrue("Expected Drafts in top header above body on Dialog", draftsDialog.bottom <= bodyDialog.top + 4.dp)
        compose.onNodeWithTag("drafts_btn").performClick()
        compose.runOnIdle { assertEquals(2, draftClicks) }
    }

    @Test
    fun pollCardAutoFocusesFirstOptionAdvancesOnImeActionAddsOptionAndReturnsToContent() {
        compose.setContent {
            MaterialExpressiveTheme {
                val contentFocusRequester = remember { FocusRequester() }
                val contentState = rememberTextFieldState()
                var pollVisible by remember { mutableStateOf(false) }
                var autoFocusFirst by remember { mutableStateOf(false) }
                var options by remember { mutableStateOf(listOf(TextFieldState(), TextFieldState())) }
                val maxOptions = 3

                androidx.compose.foundation.layout.Column {
                    Button(
                        onClick = {
                            if (pollVisible) {
                                autoFocusFirst = false
                                contentFocusRequester.requestFocus()
                            } else {
                                autoFocusFirst = true
                            }
                            pollVisible = !pollVisible
                        },
                        modifier = Modifier.testTag("toggle_poll_btn"),
                    ) {
                        Text("Toggle Poll")
                    }
                    TextField(
                        state = contentState,
                        modifier = Modifier.focusRequester(contentFocusRequester).testTag("content_field"),
                    )
                    ComposePollCard(
                        visible = pollVisible,
                        allowsMultiple = false,
                        pollSingleChoice = true,
                        isSupported = true,
                        canAddPollOption = options.size < maxOptions,
                        options = options.toPersistentList(),
                        expiredAt = PollExpiration.Days1,
                        showExpirationMenu = false,
                        keyboardOptions = KeyboardOptions.Default,
                        onSelectSingleChoice = {},
                        onAddOption = { options = options + TextFieldState() },
                        onRemoveOption = { idx -> options = options.filterIndexed { i, _ -> i != idx } },
                        onShowExpirationMenu = {},
                        onSelectExpiration = {},
                        autoFocusFirstOption = autoFocusFirst,
                        onDidAutoFocusFirstOption = { autoFocusFirst = false },
                        onReturnToContent = { contentFocusRequester.requestFocus() },
                    )
                }
            }
        }

        // Open poll -> first option auto-focused
        compose.onNodeWithTag("toggle_poll_btn").performClick()
        compose.onNodeWithText("Option 1").assertIsFocused()

        // IME Next on option 1 -> focuses option 2
        compose.onNodeWithText("Option 1").performImeAction()
        compose.onNodeWithText("Option 2").assertIsFocused()

        // IME Next on option 2 (last, canAdd=true) -> adds & focuses option 3
        compose.onNodeWithText("Option 2").performImeAction()
        compose.onNodeWithText("Option 3").assertIsFocused()

        // IME Done on option 3 (maxOptions reached) -> returns focus to content field
        compose.onNodeWithText("Option 3").performImeAction()
        compose.onNodeWithTag("content_field").assertIsFocused()

        // Refocus option 2 and close poll -> returns focus to content field
        compose.onNodeWithText("Option 2").performClick()
        compose.onNodeWithText("Option 2").assertIsFocused()
        compose.onNodeWithTag("toggle_poll_btn").performClick()
        compose.onNodeWithTag("content_field").assertIsFocused()
    }

    @Test
    fun cwCardImeNextMovesFocusToContentField() {
        compose.setContent {
            MaterialExpressiveTheme {
                val cwFocusRequester = remember { FocusRequester() }
                val contentFocusRequester = remember { FocusRequester() }
                val cwState = rememberTextFieldState()
                val contentState = rememberTextFieldState()

                androidx.compose.foundation.layout.Column {
                    ComposeCwCard(
                        visible = true,
                        textFieldState = cwState,
                        keyboardOptions = KeyboardOptions.Default,
                        focusRequester = cwFocusRequester,
                        onReturnToContent = { contentFocusRequester.requestFocus() },
                    )
                    TextField(
                        state = contentState,
                        modifier = Modifier.focusRequester(contentFocusRequester).testTag("content_field"),
                    )
                }
            }
        }

        compose.onNodeWithText("Content warning").performClick()
        compose.onNodeWithText("Content warning").assertIsFocused()
        compose.onNodeWithText("Content warning").performImeAction()
        compose.onNodeWithTag("content_field").assertIsFocused()
    }

    @Test
    fun fabContainerTransformOpensAndDismissesCleanlyOnCompactAndExpanded() {
        var windowSize by mutableStateOf(WindowSizeClass.Compact)
        val backStack = mutableStateListOf<NavKey>(HomeKey)

        compose.setContent {
            MaterialExpressiveTheme {
                CompositionLocalProvider(LocalWindowSizeClass provides windowSize) {
                    val isCompact = windowSize == WindowSizeClass.Compact
                    val strategy = rememberFullScreenDialogSceneStrategy<NavKey>()
                    val overlayHost = remember { FullScreenDialogOverlayHost() }
                    val isCompactFabHidden = isCompact && overlayHost.isSharedBoundsTargetVisible(COMPOSE_FAB_SHARED_KEY)
                    val provider =
                        remember {
                            { key: NavKey ->
                                when (key) {
                                    HomeKey -> {
                                        NavEntry(key) {
                                            Box(Modifier.fillMaxSize().testTag("home_backdrop"))
                                        }
                                    }

                                    ComposeKey -> {
                                        NavEntry(
                                            key,
                                            metadata = composeFabContainerTransformMetadata(),
                                        ) {
                                            AdaptiveFullScreenDialogScaffold(
                                                title = { Text("Compose") },
                                                dismissContentDescription = "Close compose",
                                                onDismiss = { backStack.removeLastOrNull() },
                                                primaryAction = {
                                                    Button(onClick = {}) { Text("Post") }
                                                },
                                            ) {
                                                Text("Transform body", modifier = Modifier.testTag("transform_body"))
                                            }
                                        }
                                    }

                                    else -> {
                                        error("Unexpected key: $key")
                                    }
                                }
                            }
                        }

                    CompositionLocalProvider(
                        LocalFullScreenDialogOverlayHost provides overlayHost,
                    ) {
                        Box(modifier = Modifier.fillMaxSize()) {
                            AndroidNavDisplay(
                                entries =
                                    rememberDecoratedNavEntries(
                                        backStack = backStack,
                                        entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator()),
                                        entryProvider = provider,
                                    ),
                                sceneStrategies = remember(strategy) { listOf(strategy) },
                                cornerShape = null,
                                transitionSpec = { fadeIn() togetherWith fadeOut() },
                                popTransitionSpec = { fadeIn() togetherWith fadeOut() },
                                onBack = { backStack.removeLastOrNull() },
                            )
                            AnimatedVisibility(
                                visible = !isCompactFabHidden,
                                enter = composeFabVisibilityEnter(),
                                exit = composeFabVisibilityExit(),
                            ) {
                                FloatingActionButton(
                                    onClick = { backStack.add(ComposeKey) },
                                    modifier =
                                        Modifier
                                            .testTag("compose_fab")
                                            .then(composeFabAnchorModifier(cornerRadius = 28.dp))
                                            .size(56.dp),
                                ) {
                                    Text("+")
                                }
                            }
                            overlayHost.overlayContent?.invoke()
                        }
                    }
                }
            }
        }

        // Compact: step frames through 1:1 FAB reveal open -> downward slide-out dismiss back to FAB.
        val trace = StringBuilder()
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithTag("compose_fab").assertIsDisplayed().performClick()
            var compactFullSizeUnscaled = false
            for (frame in 1..30) {
                compose.mainClock.advanceTimeByFrame()
                if (frame % 4 == 0) {
                    val nodes = compose.onAllNodesWithTag(AdaptiveFullScreenDialogTags.CONTAINER).fetchSemanticsNodes()
                    val bounds = nodes.firstOrNull()?.boundsInRoot
                    trace.append("C_OPEN f$frame=$bounds; ")
                    if (frame in 4..24 && bounds != null && bounds.width > 300f) {
                        compactFullSizeUnscaled = true
                    }
                }
            }
            compose.mainClock.advanceTimeBy(600L)
            assertTrue("Expected Compact Compose container to stay full-size during unmask, trace=$trace", compactFullSizeUnscaled)
            compose.onNodeWithTag("transform_body").assertIsDisplayed()
            compose.onNodeWithTag("compose_fab").assertDoesNotExist()

            compose.onNodeWithContentDescription("Close compose").performClick()
            var compactSlidDownMidway = false
            for (frame in 1..30) {
                compose.mainClock.advanceTimeByFrame()
                if (frame % 4 == 0) {
                    val nodes = compose.onAllNodesWithTag(AdaptiveFullScreenDialogTags.CONTAINER).fetchSemanticsNodes()
                    val bounds = nodes.firstOrNull()?.boundsInRoot
                    trace.append("C_CLOSE f$frame=$bounds; ")
                    if (frame in 4..20 && bounds != null && bounds.top > 50f) {
                        compactSlidDownMidway = true
                    }
                }
            }
            compose.mainClock.advanceTimeBy(600L)
            assertTrue("Expected Compact Compose container to slide downward on dismiss, trace=$trace", compactSlidDownMidway)
            compose.onNodeWithTag("transform_body").assertDoesNotExist()
            compose.onNodeWithTag("compose_fab").assertIsDisplayed()
        } finally {
            compose.mainClock.autoAdvance = true
        }

        // Expanded: step frames through centered M3 basic dialog enter/exit while Rail FAB remains anchored.
        compose.runOnIdle { windowSize = WindowSizeClass.Expanded }
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithTag("compose_fab").assertIsDisplayed().performClick()
            var expandedDisplayedMidway = false
            for (frame in 1..25) {
                compose.mainClock.advanceTimeByFrame()
                if (frame % 4 == 0) {
                    val nodes = compose.onAllNodesWithTag(AdaptiveFullScreenDialogTags.CONTAINER).fetchSemanticsNodes()
                    val bounds = nodes.firstOrNull()?.boundsInRoot
                    trace.append("E_OPEN f$frame=$bounds; ")
                    if (frame in 4..20 && bounds != null && bounds.width > 300f) {
                        expandedDisplayedMidway = true
                    }
                }
            }
            compose.mainClock.advanceTimeBy(600L)
            assertTrue(
                "Expected Expanded Compose dialog to display full width during vertical unmask, trace=$trace",
                expandedDisplayedMidway,
            )
            compose.onNodeWithTag("transform_body").assertIsDisplayed()

            compose.onNodeWithContentDescription("Close compose").performClick()
            for (frame in 1..25) {
                compose.mainClock.advanceTimeByFrame()
                if (frame % 5 == 0) {
                    val nodes = compose.onAllNodesWithTag(AdaptiveFullScreenDialogTags.CONTAINER).fetchSemanticsNodes()
                    trace.append("E_CLOSE f$frame=${nodes.firstOrNull()?.boundsInRoot}; ")
                }
            }
            compose.mainClock.advanceTimeBy(600L)
            compose.onNodeWithTag("transform_body").assertDoesNotExist()
            compose.onNodeWithTag("compose_fab").assertIsDisplayed()
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    private data object ModalComposeKey : NavKey

    private fun setOverlayNavContent(
        backStack: MutableList<NavKey>,
        windowSize: State<WindowSizeClass>,
        hostSize: Dp? = null,
        hostTag: String? = null,
        displayCornersDp: Dp? = null,
        showFab: Boolean = true,
        navigationEventInput: DirectNavigationEventInput? = null,
        homeContent: @Composable () -> Unit = { Box(Modifier.fillMaxSize()) },
        composeContent: @Composable (FullScreenDialogOverlayHost) -> Unit,
    ): FullScreenDialogOverlayHost {
        lateinit var overlayHost: FullScreenDialogOverlayHost
        compose.setContent {
            val density = LocalDensity.current
            val displayCorners =
                displayCornersDp?.let { cornerDp ->
                    val cornerPx = with(density) { cornerDp.toPx() }
                    DisplayCornerRadii(
                        topLeft = cornerPx,
                        topRight = cornerPx,
                        bottomRight = cornerPx,
                        bottomLeft = cornerPx,
                    )
                }
            val customNavOwner =
                remember(navigationEventInput) {
                    navigationEventInput?.let {
                        object : NavigationEventDispatcherOwner {
                            override val navigationEventDispatcher = NavigationEventDispatcher()
                        }
                    }
                }
            if (customNavOwner != null && navigationEventInput != null) {
                DisposableEffect(customNavOwner, navigationEventInput) {
                    customNavOwner.navigationEventDispatcher.addInput(navigationEventInput)
                    onDispose {
                        customNavOwner.navigationEventDispatcher.removeInput(navigationEventInput)
                        customNavOwner.navigationEventDispatcher.dispose()
                    }
                }
            }
            val activeNavOwner = customNavOwner ?: LocalNavigationEventDispatcherOwner.current
            MaterialExpressiveTheme {
                CompositionLocalProvider(
                    LocalWindowSizeClass provides windowSize.value,
                    LocalDisplayCornerRadii provides displayCorners,
                    *(
                        if (activeNavOwner != null) {
                            arrayOf(LocalNavigationEventDispatcherOwner provides activeNavOwner)
                        } else {
                            emptyArray()
                        }
                    ),
                ) {
                    val isCompact = windowSize.value == WindowSizeClass.Compact
                    val strategy = rememberFullScreenDialogSceneStrategy<NavKey>()
                    val host = remember { FullScreenDialogOverlayHost() }
                    overlayHost = host
                    val isCompactFabHidden = isCompact && host.isSharedBoundsTargetVisible(COMPOSE_FAB_SHARED_KEY)
                    val provider =
                        remember {
                            { key: NavKey ->
                                when (key) {
                                    HomeKey -> {
                                        NavEntry(key) { homeContent() }
                                    }

                                    ComposeKey -> {
                                        NavEntry(key, metadata = composeFabContainerTransformMetadata()) {
                                            composeContent(host)
                                        }
                                    }

                                    ModalComposeKey -> {
                                        NavEntry(key, metadata = composeModalDialogMetadata()) {
                                            composeContent(host)
                                        }
                                    }

                                    else -> {
                                        error("Unexpected key: $key")
                                    }
                                }
                            }
                        }

                    CompositionLocalProvider(LocalFullScreenDialogOverlayHost provides host) {
                        val rootModifier =
                            (if (hostSize != null) Modifier.size(hostSize) else Modifier.fillMaxSize())
                                .let { base -> if (hostTag != null) base.testTag(hostTag) else base }
                        Box(modifier = rootModifier) {
                            AndroidNavDisplay(
                                entries =
                                    rememberDecoratedNavEntries(
                                        backStack = backStack,
                                        entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator()),
                                        entryProvider = provider,
                                    ),
                                sceneStrategies = remember(strategy) { listOf(strategy) },
                                cornerShape = null,
                                transitionSpec = { fadeIn() togetherWith fadeOut() },
                                popTransitionSpec = { fadeIn() togetherWith fadeOut() },
                                onBack = { backStack.removeLastOrNull() },
                            )
                            if (showFab) {
                                AnimatedVisibility(
                                    visible = !isCompactFabHidden,
                                    enter = composeFabVisibilityEnter(),
                                    exit = composeFabVisibilityExit(),
                                ) {
                                    FloatingActionButton(
                                        onClick = { backStack.add(ComposeKey) },
                                        modifier =
                                            Modifier
                                                .testTag("compose_fab")
                                                .then(composeFabAnchorModifier(cornerRadius = 28.dp))
                                                .size(56.dp),
                                    ) {
                                        Text("+")
                                    }
                                }
                            }
                            host.overlayContent?.invoke()
                        }
                    }
                }
            }
        }
        return overlayHost
    }

    private fun advanceUntilOverlayAttached(host: FullScreenDialogOverlayHost) {
        var attached = false
        for (frame in 1..6) {
            compose.mainClock.advanceTimeByFrame()
            if (host.overlayContent != null) {
                attached = true
                break
            }
        }
        assertTrue("Expected overlay to attach within first few frames", attached)
    }

    @Test
    fun inputFocusBecomesReadyDuringEnterTransitionInsteadOfWaitingForSettle() {
        val windowSize = mutableStateOf(WindowSizeClass.Compact)
        val backStack = mutableStateListOf<NavKey>(HomeKey)
        var focusRequests = 0

        val overlayHost =
            setOverlayNavContent(
                backStack = backStack,
                windowSize = windowSize,
            ) { host ->
                val textFieldState = rememberTextFieldState()
                val focusRequester = remember { FocusRequester() }
                val hostedByOverlay = remember(host) { host.overlayContent != null }
                LaunchedEffect(host) {
                    if (hostedByOverlay && !host.isInputFocusReady && !host.isDismissing) {
                        snapshotFlow {
                            host.isInputFocusReady || host.isDismissing || host.overlayContent == null
                        }.first { it }
                    }
                    if (!hostedByOverlay || (!host.isDismissing && host.isInputFocusReady)) {
                        focusRequests++
                        focusRequester.requestFocus()
                    }
                }
                AdaptiveFullScreenDialogScaffold(
                    title = { Text("Compose") },
                    dismissContentDescription = "Close compose",
                    onDismiss = { backStack.removeLastOrNull() },
                    primaryAction = { Button(onClick = {}) { Text("Post") } },
                ) {
                    TextField(
                        state = textFieldState,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .focusRequester(focusRequester)
                                .testTag("early_focus_field"),
                    )
                }
            }

        compose.mainClock.autoAdvance = false
        try {
            // 1) Compact FAB transform (450ms): stays deferred across the 0..70ms takeoff/pen-dissolve
            // window, then unlocks focus well before the 450ms settle.
            compose.onNodeWithTag("compose_fab").assertIsDisplayed().performClick()
            advanceUntilOverlayAttached(overlayHost)
            assertFalse("Expected focus deferred on attach frame", overlayHost.isInputFocusReady)

            compose.mainClock.advanceTimeBy(48L)
            assertFalse("Expected focus still deferred inside 0..70ms pen dissolve", overlayHost.isInputFocusReady)
            assertEquals(0, focusRequests)

            compose.mainClock.advanceTimeBy(120L)
            assertTrue("Expected focus ready during FAB transform before 450ms settle", overlayHost.isInputFocusReady)
            compose.onNodeWithTag("early_focus_field").assertIsFocused()

            compose.onNodeWithContentDescription("Close compose").performClick()
            compose.mainClock.advanceTimeByFrame()
            assertFalse("Expected dismiss to clear inputFocusReady", overlayHost.isInputFocusReady)
            compose.mainClock.advanceTimeBy(600L)

            // 2) Mid-transition cancel before focus unlocks: must never request focus.
            val requestsBeforeCancel = focusRequests
            compose.onNodeWithTag("compose_fab").assertIsDisplayed().performClick()
            advanceUntilOverlayAttached(overlayHost)
            compose.mainClock.advanceTimeBy(32L)
            assertFalse(overlayHost.isInputFocusReady)
            compose.runOnIdle { backStack.removeLastOrNull() }
            compose.mainClock.advanceTimeBy(600L)
            assertEquals("Expected mid-transition cancel not to request focus", requestsBeforeCancel, focusRequests)

            // 3) Compact non-FAB modal (320ms): unlocks focus immediately after takeoff frames (~80ms).
            compose.runOnIdle { backStack.add(ModalComposeKey) }
            advanceUntilOverlayAttached(overlayHost)
            compose.mainClock.advanceTimeBy(80L)
            assertTrue("Expected focus ready early during Compact non-FAB modal", overlayHost.isInputFocusReady)
            compose.onNodeWithTag("early_focus_field").assertIsFocused()
            compose.onNodeWithContentDescription("Close compose").performClick()
            compose.mainClock.advanceTimeBy(600L)
        } finally {
            compose.mainClock.autoAdvance = true
        }

        // 4) Expanded modal dialog (280ms): unlocks focus immediately after takeoff frames (~80ms).
        compose.runOnIdle { windowSize.value = WindowSizeClass.Expanded }
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithTag("compose_fab").assertIsDisplayed().performClick()
            advanceUntilOverlayAttached(overlayHost)
            compose.mainClock.advanceTimeBy(80L)
            assertTrue("Expected focus ready immediately after Expanded dialog takeoff", overlayHost.isInputFocusReady)
            compose.onNodeWithTag("early_focus_field").assertIsFocused()
            compose.onNodeWithContentDescription("Close compose").performClick()
            compose.mainClock.advanceTimeBy(600L)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun compactModalTransitionAlignsToDisplayCornersAndUnclipsWhenIdle() {
        val backStack = mutableStateListOf<NavKey>(HomeKey)
        val windowSize = mutableStateOf(WindowSizeClass.Compact)

        setOverlayNavContent(
            backStack = backStack,
            windowSize = windowSize,
            hostSize = 200.dp,
            hostTag = "corner_align_host",
            displayCornersDp = 44.dp,
            showFab = false,
            homeContent = { Box(Modifier.fillMaxSize().background(Color.Green)) },
        ) {
            Box(Modifier.fillMaxSize().background(Color.Red).testTag("red_compose_surface"))
        }

        fun assertTopEdgeRoundedCornerClipped(stage: String) {
            val hostBounds = compose.onNodeWithTag("corner_align_host").fetchSemanticsNode().boundsInRoot
            val surfaceBounds = compose.onNodeWithTag("red_compose_surface").fetchSemanticsNode().boundsInRoot
            val pixels = compose.onNodeWithTag("corner_align_host").captureToImage().toPixelMap()
            val surfaceTopY = (surfaceBounds.top - hostBounds.top).toInt().coerceIn(0, pixels.height - 6)
            val sampleY = (surfaceTopY + 4).coerceAtMost(pixels.height - 1)
            val midPixel = pixels[pixels.width / 2, sampleY]
            val cornerPixel = pixels[4, sampleY]
            assertTrue(
                "$stage: expected top-edge midpoint inside shifted red sheet at y=$sampleY to be red, got $midPixel",
                midPixel.red > 0.8f,
            )
            assertTrue(
                "$stage: expected top-left corner at same y=$sampleY to be clipped by 44dp display corner, got $cornerPixel",
                cornerPixel.red < 0.8f,
            )
        }

        compose.mainClock.autoAdvance = false
        try {
            compose.runOnIdle { backStack.add(ModalComposeKey) }
            compose.mainClock.advanceTimeBy(180L)
            compose.waitForIdle()
            assertTopEdgeRoundedCornerClipped("open")

            // Once settled (idle), full-screen compose unclips so system screenshots keep clean corners.
            compose.mainClock.advanceTimeBy(500L)
            compose.waitForIdle()
            val idlePixels = compose.onNodeWithTag("corner_align_host").captureToImage().toPixelMap()
            assertTrue(
                "Expected idle top-left corner unclipped (red), got ${idlePixels[2, 2]}",
                idlePixels[2, 2].red > 0.95f && idlePixels[2, 2].green < 0.05f,
            )

            // On dismiss, the top-left corner immediately stays aligned to 44dp display corners while sliding down.
            compose.runOnIdle { backStack.removeLastOrNull() }
            compose.mainClock.advanceTimeBy(48L)
            compose.waitForIdle()
            assertTopEdgeRoundedCornerClipped("dismiss")
            compose.mainClock.advanceTimeBy(500L)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun compactFabExpandKeepsDisplayCornerRoundingNearSettleAndUnclipsWhenIdle() {
        val backStack = mutableStateListOf<NavKey>(HomeKey)
        val windowSize = mutableStateOf(WindowSizeClass.Compact)

        setOverlayNavContent(
            backStack = backStack,
            windowSize = windowSize,
            hostSize = 200.dp,
            hostTag = "fab_corner_align_host",
            displayCornersDp = 44.dp,
            showFab = true,
            homeContent = { Box(Modifier.fillMaxSize().background(Color.Green)) },
        ) {
            Box(Modifier.fillMaxSize().background(Color.Red).testTag("fab_red_surface"))
        }

        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithTag("compose_fab").performClick()
            // Near the end of the 450ms FAB container transform (~380ms, progress ~0.97), corners must
            // still align with the 44dp display corners instead of shrinking to 0dp.
            compose.mainClock.advanceTimeBy(380L)
            compose.waitForIdle()
            val nearEndPixels = compose.onNodeWithTag("fab_corner_align_host").captureToImage().toPixelMap()
            val insetSample = (nearEndPixels.width * 0.03f).toInt().coerceAtLeast(4)
            assertTrue(
                "Expected top-edge midpoint near settle to be red, got ${nearEndPixels[nearEndPixels.width / 2, insetSample]}",
                nearEndPixels[nearEndPixels.width / 2, insetSample].red > 0.8f,
            )
            assertTrue(
                "Expected top-left corner to remain clipped to 44dp display corner near settle, got ${nearEndPixels[insetSample, insetSample]}",
                nearEndPixels[insetSample, insetSample].red < 0.8f,
            )

            // After settle, idle full-screen compose unclips cleanly.
            compose.mainClock.advanceTimeBy(400L)
            compose.waitForIdle()
            val idlePixels = compose.onNodeWithTag("fab_corner_align_host").captureToImage().toPixelMap()
            assertTrue(
                "Expected idle corner unclipped (red), got ${idlePixels[2, 2]}",
                idlePixels[2, 2].red > 0.95f && idlePixels[2, 2].green < 0.05f,
            )
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun composeReplyRestrictionMenuKeepsWindowAndTextFieldFocused() {
        var selectedRestriction by mutableStateOf(ComposeReplyRestriction.Everyone)
        var isWindowFocused = false

        compose.setContent {
            val textFieldState = rememberTextFieldState()
            val focusRequester = remember { FocusRequester() }
            isWindowFocused = LocalWindowInfo.current.isWindowFocused
            LaunchedEffect(Unit) {
                focusRequester.requestFocus()
            }
            MaterialExpressiveTheme {
                AdaptiveFullScreenDialogScaffold(
                    title = { Text("Compose") },
                    dismissContentDescription = "Close compose",
                    onDismiss = {},
                    primaryAction = { Button(onClick = {}) { Text("Post") } },
                    bottomBarLeading = {
                        ComposeReplyRestrictionMenu(
                            restriction = selectedRestriction,
                            onSelect = { selectedRestriction = it },
                            modifier = Modifier.testTag("x_reply_restriction_menu"),
                        )
                    },
                ) {
                    TextField(
                        state = textFieldState,
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .focusRequester(focusRequester)
                                .testTag("x_compose_text_field"),
                    )
                }
            }
        }

        compose.onNodeWithTag("x_compose_text_field").assertIsFocused()
        assertTrue("Expected host window focused initially", isWindowFocused)

        // Opening the X reply restriction menu must NOT steal window focus (which closes IME)
        // or blur the active TextField.
        compose.onNodeWithContentDescription("Who can reply on X").performClick()
        compose.waitForIdle()
        assertTrue("Expected host window to stay focused while X reply restriction menu is open", isWindowFocused)
        compose.onNodeWithTag("x_compose_text_field").assertIsFocused()

        compose.onNodeWithText("Accounts you follow").assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals(ComposeReplyRestriction.Following, selectedRestriction)
        assertTrue("Expected host window focused after selecting X reply restriction", isWindowFocused)
        compose.onNodeWithTag("x_compose_text_field").assertIsFocused()
    }

    @Test
    fun compactPredictiveBackPreviewsDetachedSurfaceSpringsBackOnCancelAndCommitsSeamlessly() {
        val backStack = mutableStateListOf<NavKey>(HomeKey)
        val windowSize = mutableStateOf(WindowSizeClass.Compact)
        val navInput = DirectNavigationEventInput()

        setOverlayNavContent(
            backStack = backStack,
            windowSize = windowSize,
            hostSize = 240.dp,
            hostTag = "pb_compact_host",
            displayCornersDp = 44.dp,
            showFab = false,
            navigationEventInput = navInput,
            homeContent = { Box(Modifier.fillMaxSize().background(Color.Green)) },
        ) {
            Box(Modifier.fillMaxSize().background(Color.Red).testTag("pb_compact_surface"))
        }

        compose.mainClock.autoAdvance = false
        try {
            compose.runOnIdle { backStack.add(ModalComposeKey) }
            compose.mainClock.advanceTimeBy(600L)
            compose.waitForIdle()

            val hostBounds = compose.onNodeWithTag("pb_compact_host").fetchSemanticsNode().boundsInRoot
            val idleBounds = compose.onNodeWithTag("pb_compact_surface").fetchSemanticsNode().boundsInRoot
            assertEquals(hostBounds.width, idleBounds.width, 1f)

            // 1) Left-edge drag previews a detached ~90% surface shifted right and down.
            compose.runOnIdle {
                navInput.backStarted(NavigationEvent(swipeEdge = NavigationEvent.EDGE_LEFT, progress = 0f, touchY = 200f))
                navInput.backProgressed(NavigationEvent(swipeEdge = NavigationEvent.EDGE_LEFT, progress = 0.75f, touchY = 340f))
            }
            compose.mainClock.advanceTimeBy(48L)
            compose.waitForIdle()

            assertEquals(2, backStack.size)
            val leftDragBounds = compose.onNodeWithTag("pb_compact_surface").fetchSemanticsNode().boundsInRoot
            assertTrue(
                "Expected surface to scale down during predictive back, idle=${idleBounds.width}, drag=${leftDragBounds.width}",
                leftDragBounds.width < idleBounds.width * 0.96f,
            )
            assertTrue(
                "Expected left-edge swipe to shift surface right, left=${leftDragBounds.left}, hostLeft=${hostBounds.left}",
                leftDragBounds.left > hostBounds.left + 8f,
            )
            assertTrue(
                "Expected downward drag to shift surface down, top=${leftDragBounds.top}, hostTop=${hostBounds.top}",
                leftDragBounds.top > hostBounds.top + 4f,
            )

            // 2) Cancel springs back to full width and unclips when settled.
            compose.runOnIdle { navInput.backCancelled() }
            compose.mainClock.advanceTimeBy(800L)
            compose.waitForIdle()

            assertEquals(2, backStack.size)
            val reboundedBounds = compose.onNodeWithTag("pb_compact_surface").fetchSemanticsNode().boundsInRoot
            assertEquals(hostBounds.width, reboundedBounds.width, 2f)
            val idlePixels = compose.onNodeWithTag("pb_compact_host").captureToImage().toPixelMap()
            assertTrue("Expected rebounded idle surface unclipped (red), got ${idlePixels[2, 2]}", idlePixels[2, 2].red > 0.95f)

            // 3) Right-edge drag shifts left, and commit continues seamlessly from scaled preview without snapping back.
            compose.runOnIdle {
                navInput.backStarted(NavigationEvent(swipeEdge = NavigationEvent.EDGE_RIGHT, progress = 0f, touchY = 200f))
                navInput.backProgressed(NavigationEvent(swipeEdge = NavigationEvent.EDGE_RIGHT, progress = 0.75f, touchY = 200f))
            }
            compose.mainClock.advanceTimeBy(48L)
            compose.waitForIdle()
            val rightDragBounds = compose.onNodeWithTag("pb_compact_surface").fetchSemanticsNode().boundsInRoot
            assertTrue(
                "Expected right-edge swipe to shift surface left, right=${rightDragBounds.right}, hostRight=${hostBounds.right}",
                rightDragBounds.right < hostBounds.right - 8f,
            )

            compose.runOnIdle { navInput.backCompleted() }
            compose.mainClock.advanceTimeBy(32L)
            compose.waitForIdle()
            val immediateCommitBounds = compose.onNodeWithTag("pb_compact_surface").fetchSemanticsNode().boundsInRoot
            assertTrue(
                "Expected committed exit to continue from scaled preview rather than snapping back to full width",
                immediateCommitBounds.width < idleBounds.width * 0.96f,
            )

            compose.mainClock.advanceTimeBy(110L)
            compose.waitForIdle()
            val midExitBounds = compose.onNodeWithTag("pb_compact_surface").fetchSemanticsNode().boundsInRoot
            assertTrue(
                "Expected committed exit to remain scaled while sliding down",
                midExitBounds.width < idleBounds.width * 0.96f,
            )
            assertTrue(
                "Expected committed exit to slide downward from preview top, midTop=${midExitBounds.top}, previewTop=${rightDragBounds.top}",
                midExitBounds.top > rightDragBounds.top + 8f,
            )

            compose.mainClock.advanceTimeBy(600L)
            compose.waitForIdle()
            assertEquals(1, backStack.size)
            compose.onNodeWithTag("pb_compact_surface").assertDoesNotExist()
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun expandedPredictiveBackScalesDialogOnPreviewAndRestoresOnCancel() {
        val backStack = mutableStateListOf<NavKey>(HomeKey)
        val windowSize = mutableStateOf(WindowSizeClass.Expanded)
        val navInput = DirectNavigationEventInput()

        setOverlayNavContent(
            backStack = backStack,
            windowSize = windowSize,
            showFab = false,
            navigationEventInput = navInput,
        ) {
            AdaptiveFullScreenDialogScaffold(
                title = { Text("Compose") },
                dismissContentDescription = "Close compose",
                onDismiss = { backStack.removeLastOrNull() },
                primaryAction = { Button(onClick = {}) { Text("Post") } },
            ) {
                Text("Expanded predictive back body")
            }
        }

        compose.mainClock.autoAdvance = false
        try {
            compose.runOnIdle { backStack.add(ModalComposeKey) }
            compose.mainClock.advanceTimeBy(600L)
            compose.waitForIdle()

            val idleBounds = compose.onNodeWithTag(AdaptiveFullScreenDialogTags.CONTAINER).fetchSemanticsNode().boundsInRoot
            compose.runOnIdle {
                navInput.backStarted(NavigationEvent(swipeEdge = NavigationEvent.EDGE_LEFT, progress = 0f, touchY = 300f))
                navInput.backProgressed(NavigationEvent(swipeEdge = NavigationEvent.EDGE_LEFT, progress = 0.8f, touchY = 300f))
            }
            compose.mainClock.advanceTimeBy(48L)
            compose.waitForIdle()
            val dragBounds = compose.onNodeWithTag(AdaptiveFullScreenDialogTags.CONTAINER).fetchSemanticsNode().boundsInRoot
            assertTrue(
                "Expected Expanded dialog to scale down during predictive back, idle=${idleBounds.width}, drag=${dragBounds.width}",
                dragBounds.width < idleBounds.width * 0.97f,
            )

            compose.runOnIdle { navInput.backCancelled() }
            compose.mainClock.advanceTimeBy(800L)
            compose.waitForIdle()
            val reboundedBounds = compose.onNodeWithTag(AdaptiveFullScreenDialogTags.CONTAINER).fetchSemanticsNode().boundsInRoot
            assertEquals(idleBounds.width, reboundedBounds.width, 2f)

            // Same-frame fast flick (start + progress + commit in one runOnIdle) must synchronously
            // capture the committed snapshot so Expanded continues scaled out without snapping back
            // to 100% width.
            compose.runOnIdle {
                navInput.backStarted(NavigationEvent(swipeEdge = NavigationEvent.EDGE_LEFT, progress = 0f, touchY = 300f))
                navInput.backProgressed(NavigationEvent(swipeEdge = NavigationEvent.EDGE_LEFT, progress = 0.8f, touchY = 300f))
                navInput.backCompleted()
            }
            compose.mainClock.advanceTimeBy(48L)
            compose.waitForIdle()
            val committedExitBounds =
                compose.onNodeWithTag(AdaptiveFullScreenDialogTags.CONTAINER).fetchSemanticsNode().boundsInRoot
            assertTrue(
                "Expected Expanded committed exit to remain scaled from preview, idle=${idleBounds.width}, exit=${committedExitBounds.width}",
                committedExitBounds.width < idleBounds.width * 0.96f,
            )

            compose.mainClock.advanceTimeBy(600L)
            compose.waitForIdle()
            assertEquals(1, backStack.size)
            compose.onNodeWithTag(AdaptiveFullScreenDialogTags.CONTAINER).assertDoesNotExist()
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun predictiveBackHandlesRedragDuringCancelSpringMidEnterAndRapidReentry() {
        val backStack = mutableStateListOf<NavKey>(HomeKey)
        val windowSize = mutableStateOf(WindowSizeClass.Compact)
        val navInput = DirectNavigationEventInput()

        setOverlayNavContent(
            backStack = backStack,
            windowSize = windowSize,
            hostSize = 240.dp,
            hostTag = "pb_edge_host",
            displayCornersDp = 44.dp,
            showFab = false,
            navigationEventInput = navInput,
            homeContent = { Box(Modifier.fillMaxSize().background(Color.Green)) },
        ) {
            Box(Modifier.fillMaxSize().background(Color.Red).testTag("pb_edge_surface"))
        }

        compose.mainClock.autoAdvance = false
        try {
            // 1) Mid-enter back drag must NOT preview/snap the opening surface, and committing
            // mid-enter still dismisses cleanly without leaking to Home.
            compose.runOnIdle { backStack.add(ModalComposeKey) }
            compose.mainClock.advanceTimeBy(100L)
            compose.waitForIdle()
            val hostBounds = compose.onNodeWithTag("pb_edge_host").fetchSemanticsNode().boundsInRoot
            compose.runOnIdle {
                navInput.backStarted(NavigationEvent(swipeEdge = NavigationEvent.EDGE_LEFT, progress = 0f, touchY = 200f))
                navInput.backProgressed(NavigationEvent(swipeEdge = NavigationEvent.EDGE_LEFT, progress = 0.8f, touchY = 200f))
            }
            // Hold gesture past enter completion: surface must stay full width (no sudden snap).
            compose.mainClock.advanceTimeBy(300L)
            compose.waitForIdle()
            val heldMidEnterBounds = compose.onNodeWithTag("pb_edge_surface").fetchSemanticsNode().boundsInRoot
            assertEquals(hostBounds.width, heldMidEnterBounds.width, 1f)

            compose.runOnIdle { navInput.backCompleted() }
            compose.mainClock.advanceTimeBy(600L)
            compose.waitForIdle()
            assertEquals(1, backStack.size)
            compose.onNodeWithTag("pb_edge_surface").assertDoesNotExist()

            // 2) Starting a new drag while a cancel spring is still rebounding must cancel the
            // old spring cleanly so the new drag stays scaled down.
            compose.runOnIdle { backStack.add(ModalComposeKey) }
            compose.mainClock.advanceTimeBy(600L)
            compose.waitForIdle()
            val idleBounds = compose.onNodeWithTag("pb_edge_surface").fetchSemanticsNode().boundsInRoot

            compose.runOnIdle {
                navInput.backStarted(NavigationEvent(swipeEdge = NavigationEvent.EDGE_LEFT, progress = 0f, touchY = 200f))
                navInput.backProgressed(NavigationEvent(swipeEdge = NavigationEvent.EDGE_LEFT, progress = 0.8f, touchY = 200f))
            }
            compose.mainClock.advanceTimeBy(32L)
            compose.waitForIdle()
            compose.runOnIdle { navInput.backCancelled() }
            // Advance into the cancel spring, then immediately start a second drag.
            compose.mainClock.advanceTimeBy(48L)
            compose.waitForIdle()
            compose.runOnIdle {
                navInput.backStarted(NavigationEvent(swipeEdge = NavigationEvent.EDGE_LEFT, progress = 0f, touchY = 200f))
                navInput.backProgressed(NavigationEvent(swipeEdge = NavigationEvent.EDGE_LEFT, progress = 0.7f, touchY = 200f))
            }
            // Wait long enough for the cancelled spring to have finished if it hadn't been cancelled.
            compose.mainClock.advanceTimeBy(450L)
            compose.waitForIdle()
            val redragBounds = compose.onNodeWithTag("pb_edge_surface").fetchSemanticsNode().boundsInRoot
            assertTrue(
                "Expected new drag during cancel spring to stay scaled down, idle=${idleBounds.width}, redrag=${redragBounds.width}",
                redragBounds.width < idleBounds.width * 0.96f,
            )

            // 3) Rapid re-entry while predictive-back dismiss is still animating must NOT inherit
            // stale committed state from the dismissing scene.
            compose.runOnIdle { navInput.backCompleted() }
            compose.mainClock.advanceTimeBy(48L)
            compose.waitForIdle()
            compose.runOnIdle { backStack.add(ModalComposeKey) }
            compose.mainClock.advanceTimeBy(600L)
            compose.waitForIdle()
            assertEquals(2, backStack.size)
            val reenteredBounds = compose.onNodeWithTag("pb_edge_surface").fetchSemanticsNode().boundsInRoot
            assertEquals(hostBounds.width, reenteredBounds.width, 1f)

            // 4) Direct 3-button / hardware back (no drag progress) uses the normal full-width dismiss.
            compose.runOnIdle { navInput.backCompleted() }
            compose.mainClock.advanceTimeBy(48L)
            compose.waitForIdle()
            val directBackBounds = compose.onNodeWithTag("pb_edge_surface").fetchSemanticsNode().boundsInRoot
            assertEquals(hostBounds.width, directBackBounds.width, 1f)
            compose.mainClock.advanceTimeBy(600L)
            compose.waitForIdle()
            assertEquals(1, backStack.size)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test
    fun unsavedDraftBackHandlerSuppressesPredictiveBackPreview() {
        val backStack = mutableStateListOf<NavKey>(HomeKey)
        val windowSize = mutableStateOf(WindowSizeClass.Compact)
        val navInput = DirectNavigationEventInput()
        var draftConfirmTriggered = false

        setOverlayNavContent(
            backStack = backStack,
            windowSize = windowSize,
            hostSize = 240.dp,
            hostTag = "pb_draft_host",
            showFab = false,
            navigationEventInput = navInput,
        ) {
            BackHandler(enabled = true) {
                draftConfirmTriggered = true
            }
            Box(Modifier.fillMaxSize().background(Color.Red).testTag("pb_draft_surface"))
        }

        compose.mainClock.autoAdvance = false
        try {
            compose.runOnIdle { backStack.add(ModalComposeKey) }
            compose.mainClock.advanceTimeBy(600L)
            compose.waitForIdle()

            val idleBounds = compose.onNodeWithTag("pb_draft_surface").fetchSemanticsNode().boundsInRoot
            compose.runOnIdle {
                navInput.backStarted(NavigationEvent(swipeEdge = NavigationEvent.EDGE_LEFT, progress = 0f, touchY = 200f))
                navInput.backProgressed(NavigationEvent(swipeEdge = NavigationEvent.EDGE_LEFT, progress = 0.8f, touchY = 200f))
            }
            compose.mainClock.advanceTimeBy(48L)
            compose.waitForIdle()

            // Inner draft BackHandler intercepts the gesture, so Compose stays full-size without
            // showing a misleading back-to-home preview.
            val duringDragBounds = compose.onNodeWithTag("pb_draft_surface").fetchSemanticsNode().boundsInRoot
            assertEquals(idleBounds.width, duringDragBounds.width, 1f)

            compose.runOnIdle { navInput.backCompleted() }
            compose.mainClock.advanceTimeBy(64L)
            compose.waitForIdle()
            assertTrue("Expected draft confirmation handler to trigger on back commit", draftConfirmTriggered)
            assertEquals("Expected compose to remain open when draft confirmation intercepts back", 2, backStack.size)
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }
}

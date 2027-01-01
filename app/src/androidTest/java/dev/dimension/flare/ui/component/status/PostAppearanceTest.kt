package dev.dimension.flare.ui.component.status

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ComposeUiFlags
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.test.platform.app.InstrumentationRegistry
import dev.dimension.flare.data.datasource.microblog.ActionMenu
import dev.dimension.flare.data.model.IconType
import dev.dimension.flare.data.model.TimelineDisplayMode
import dev.dimension.flare.data.model.appearance.GlobalAppearance
import dev.dimension.flare.data.model.appearance.PostLineSpacing
import dev.dimension.flare.data.model.appearance.TimelineAppearance
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.component.LocalGlobalAppearance
import dev.dimension.flare.ui.component.LocalPostLineSpacing
import dev.dimension.flare.ui.component.LocalTimelineAppearance
import dev.dimension.flare.ui.component.ProfileHeader
import dev.dimension.flare.ui.component.toImageVector
import dev.dimension.flare.ui.humanizer.PlatformFormatter
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.TranslationDisplayState
import dev.dimension.flare.ui.model.UiHandle
import dev.dimension.flare.ui.model.UiIcon
import dev.dimension.flare.ui.model.UiMedia
import dev.dimension.flare.ui.model.UiNumber
import dev.dimension.flare.ui.model.UiState
import dev.dimension.flare.ui.model.UiText
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.UiTranslatableText
import dev.dimension.flare.ui.model.createSampleStatus
import dev.dimension.flare.ui.model.createSampleUser
import dev.dimension.flare.ui.model.toUiImage
import dev.dimension.flare.ui.presenter.profile.FollowButtonState
import dev.dimension.flare.ui.presenter.profile.ProfileState
import dev.dimension.flare.ui.render.toUi
import dev.dimension.flare.ui.render.toUiPlainText
import dev.dimension.flare.ui.screen.profile.ProfileTabRow
import dev.dimension.flare.ui.theme.FlareTheme
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.toPersistentList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import java.io.File
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import androidx.compose.ui.graphics.Color as ComposeColor

@OptIn(ExperimentalComposeUiApi::class)
class PostAppearanceTest {
    @get:Rule val compose = createComposeRule()

    companion object {
        private var ownsKoin = false
        private var formattingScope: CoroutineScope? = null
        private var mediaQueryEnabled = false

        @JvmStatic @BeforeClass
        fun setUpFormatting() {
            mediaQueryEnabled = ComposeUiFlags.isMediaQueryIntegrationEnabled
            ComposeUiFlags.isMediaQueryIntegrationEnabled = true
            if (GlobalContext.getOrNull() == null) {
                val scope = MainScope()
                formattingScope = scope
                startKoin {
                    modules(
                        module {
                            single<CoroutineScope> { scope }
                            single<PlatformFormatter> {
                                object : PlatformFormatter {
                                    override fun formatNumber(number: Long) = number.toString()

                                    override fun formatRelativeInstant(instant: Instant) = "5m"

                                    override fun formatFullInstant(instant: Instant) = "2026-11-15"

                                    override fun formatAbsoluteInstant(instant: Instant) = "2026-11-15"
                                }
                            }
                        },
                    )
                }
                ownsKoin = true
            }
        }

        @JvmStatic @AfterClass
        fun stopFormatting() {
            ComposeUiFlags.isMediaQueryIntegrationEnabled = mediaQueryEnabled
            if (ownsKoin) stopKoin()
            formattingScope?.cancel()
        }
    }

    @Test
    fun attachmentsAndActionsUseTheIosSpacingGrid() {
        val file = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "post-spacing-media.png")
        val asset = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888)
        asset.eraseColor(Color.rgb(42, 91, 105))
        file.outputStream().use { asset.compress(Bitmap.CompressFormat.PNG, 100, it) }
        asset.recycle()
        val url = file.toURI().toString()
        val body = "友達作るための行動したことないから当然の帰結だけど"
        val quoteBody = "文字と画像の間隔をそろえる。\n引用の内側にも余白を残す。"
        val sample =
            createSampleStatus(
                createSampleUser().copy(
                    nameInternal = "茶わらび".toUiPlainText(),
                    handle = UiHandle(raw = "Sawarabi_2000", host = "x.com", displayOverride = "@Sawarabi_2000"),
                    avatar = null,
                ),
            )
        val post =
            sample.copy(
                platformId = "X",
                platformIcon = IconType.Material(UiIcon.X),
                content = UiTranslatableText(body.toUiPlainText()),
                images = persistentListOf(UiMedia.Image(url, url, "Spacing reference media", 180f, 320f, false)),
                actions =
                    sample.actions
                        .map { action ->
                            if (action is ActionMenu.Item && action.icon == UiIcon.Retweet) {
                                ActionMenu.Group(displayItem = action, actions = persistentListOf(action))
                            } else {
                                action
                            }
                        }.toPersistentList(),
            )
        val quote =
            sample.copy(
                user =
                    sample.user?.copy(
                        nameInternal = "引用ユーザー".toUiPlainText(),
                        handle = UiHandle(raw = "quoted", host = "x.com", displayOverride = "@quoted"),
                    ),
                content = UiTranslatableText(quoteBody.toUiPlainText()),
                actions = persistentListOf(),
            )
        lateinit var density: Density
        lateinit var bodyStyle: TextStyle
        var translation by mutableStateOf(TranslationDisplayState.Translated)
        compose.setContent {
            CompositionLocalProvider(
                LocalGlobalAppearance provides GlobalAppearance(pureColorMode = true),
                LocalTimelineAppearance provides TimelineAppearance(fullWidthPost = false, showPlatformLogo = true),
                LocalStatusBackgroundColor provides ComposeColor.Black,
            ) {
                FlareTheme(darkTheme = true, dynamicColor = false) {
                    density = LocalDensity.current
                    bodyStyle = MaterialTheme.typography.bodyLarge
                    Surface(color = ComposeColor.Black) {
                        Box(Modifier.width(402.dp).testTag("component-spacing")) {
                            CommonStatusComponent(
                                post.copy(translationDisplayState = translation),
                                quotes = persistentListOf(quote),
                                isClickable = false,
                                modifier = Modifier.padding(start = 10.dp, top = 12.dp, end = 10.dp, bottom = 8.dp),
                                actionsModifier = Modifier.testTag("spacing-actions"),
                            )
                        }
                    }
                }
            }
        }
        compose.waitUntil(5_000) {
            compose
                .onAllNodesWithContentDescription("Spacing reference media", substring = true, useUnmergedTree = true)
                .fetchSemanticsNodes()
                .any { it.boundsInRoot.height > 100 }
        }
        val bodyBounds = compose.onNodeWithText(body, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val media =
            compose
                .onAllNodesWithContentDescription("Spacing reference media", substring = true, useUnmergedTree = true)
                .fetchSemanticsNodes()
                .maxBy { it.boundsInRoot.height }
                .boundsInRoot
        val quoteText = compose.onNodeWithText(quoteBody, useUnmergedTree = true).fetchSemanticsNode()
        val quoteFrame =
            generateSequence(quoteText.layoutInfo.coordinates.parentLayoutCoordinates) { it.parentLayoutCoordinates }
                .map { it.boundsInRoot() }
                .first { it.width >= media.width - 0.1f }
        val actions = compose.onNodeWithTag("spacing-actions").fetchSemanticsNode().boundsInRoot
        assertEquals(10f * density.density, media.top - bodyBounds.bottom, 1.1f)
        assertEquals(8f * density.density, quoteFrame.top - media.bottom, 1.1f)
        assertEquals(12f * density.density, quoteText.boundsInRoot.left - quoteFrame.left, 1.1f)
        assertEquals(12f * density.density, quoteFrame.bottom - quoteText.boundsInRoot.bottom, 1.1f)
        assertEquals(8f * density.density, actions.top - quoteFrame.bottom, 1.1f)
        assertEquals(bodyBounds.left - 4f * density.density, actions.left, 1.1f)
        val count = compose.onNodeWithText("10", useUnmergedTree = true)
        val countLayouts = mutableListOf<TextLayoutResult>()
        count.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(countLayouts) }
        val countStyle = countLayouts.single().layoutInput.style
        assertEquals(bodyStyle.fontSize.value - 3, countStyle.fontSize.value, 0.01f)
        assertEquals(16f, countStyle.lineHeight.value, 0.01f)
        assertEquals(bodyStyle.letterSpacing, countStyle.letterSpacing)
        val countInset = with(density) { (4.dp.roundToPx() + 20.dp.roundToPx() + 2.dp.roundToPx()).toFloat() }
        assertEquals(countInset, count.fetchSemanticsNode().boundsInRoot.left - actions.left, 1.1f)
        val reply = compose.onNodeWithContentDescription("Reply, 10").fetchSemanticsNode().boundsInRoot
        val more = compose.onNodeWithContentDescription("More").fetchSemanticsNode().boundsInRoot
        assertEquals(reply.height, more.height, 1.1f)
        assertEquals(reply.center.y, more.center.y, 1.1f)
        for ((label, aspectRatio) in listOf("Reply" to 1f, "Repost" to 1.125f)) {
            val icon = compose.onNodeWithContentDescription(label, useUnmergedTree = true).captureToImage().asAndroidBitmap()
            val glyphColumns = (0 until icon.width).filter { x -> (0 until icon.height).any { y -> icon.getPixel(x, y) != Color.BLACK } }
            val glyphWidth = glyphColumns.last() - glyphColumns.first() + 1
            assertEquals(label, with(density) { (15.dp * aspectRatio).toPx() }, glyphWidth.toFloat(), 1.1f)
        }
        val expectedTopEndIconHeight =
            (bodyStyle.fontSize.value - 2).sp * StatusComponentDefaults.topEndIconCapHeightRatio
        val expectedTopEndIconPx = with(density) { expectedTopEndIconHeight.toPx() }
        for ((state, label) in listOf(
            TranslationDisplayState.Translating to "Translating…",
            TranslationDisplayState.Failed to "Translation failed",
            TranslationDisplayState.Translated to "Translated",
        )) {
            compose.runOnIdle { translation = state }
            val icons = compose.onAllNodesWithContentDescription("Platform: X", useUnmergedTree = true).fetchSemanticsNodes()
            check(icons.isNotEmpty())
            icons.forEach { node ->
                assertEquals(expectedTopEndIconPx, node.boundsInRoot.height, 1.1f)
                assertTrue(node.boundsInRoot.width > expectedTopEndIconPx * 1.05f)
            }
            assertEquals(0, compose.onAllNodesWithContentDescription(label, useUnmergedTree = true).fetchSemanticsNodes().size)
        }
        if (InstrumentationRegistry.getArguments().getString("capturePostAppearance") == "1") {
            val directory = checkNotNull(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir("post-appearance"))
            val bitmap = compose.onNodeWithTag("component-spacing").captureToImage().asAndroidBitmap()
            File(directory, "android-components.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            File(
                directory,
                "android-component-bounds.txt",
            ).writeText("density=${density.density}\nbody=$bodyBounds\nmedia=$media\nquote=$quoteFrame\nactions=$actions")
        }
    }

    @Test
    fun trailingPostActionPreservesIconHeightAndOmitsSpaceForHiddenCounts() {
        val sample = createSampleStatus(createSampleUser())
        val icon = UiIcon.MoreVerticel
        val reply = sample.actions.first()
        var trailingCount by mutableStateOf<UiNumber?>(null)
        var showNumbers by mutableStateOf(true)
        compose.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(1.44f),
                LocalGlobalAppearance provides GlobalAppearance(pureColorMode = true),
                LocalTimelineAppearance provides TimelineAppearance(showNumbers = showNumbers),
                LocalStatusBackgroundColor provides ComposeColor.Black,
            ) {
                FlareTheme(darkTheme = true, dynamicColor = false) {
                    Surface(color = ComposeColor.Black) {
                        Column(Modifier.width(240.dp)) {
                            val more =
                                ActionMenu.Group(
                                    displayItem = ActionMenu.Item(icon = icon, count = trailingCount),
                                    actions = persistentListOf(reply),
                                )
                            CommonStatusComponent(sample.copy(actions = persistentListOf(reply, more)), isClickable = false)
                            Icon(
                                imageVector = icon.toImageVector(),
                                contentDescription = "Reference icon",
                                modifier = Modifier.size(width = 20.dp, height = 15.dp),
                                tint = ComposeColor(0xFF71767B),
                            )
                        }
                    }
                }
            }
        }

        fun glyphHeight(label: String): Int {
            val bitmap = compose.onNodeWithContentDescription(label, useUnmergedTree = true).captureToImage().asAndroidBitmap()
            val rows = (0 until bitmap.height).filter { y -> (0 until bitmap.width).any { x -> bitmap.getPixel(x, y) != Color.BLACK } }
            return rows.last() - rows.first() + 1
        }

        assertEquals(glyphHeight("Reference icon").toFloat(), glyphHeight("More").toFloat(), 1f)

        fun trailingStart(): Float =
            compose
                .onNodeWithContentDescription("More")
                .fetchSemanticsNode()
                .boundsInRoot.left

        val start = trailingStart()
        compose.runOnIdle {
            trailingCount = UiNumber(10)
            showNumbers = false
        }
        assertEquals(start, trailingStart(), 0.1f)
        compose.runOnIdle {
            trailingCount = UiNumber(0)
            showNumbers = true
        }
        assertEquals(start, trailingStart(), 0.1f)
    }

    @Test
    fun inlineConversationsHideReplyPromptsAndStandaloneRepliesKeepThem() {
        val ordinary = post("morgan", "Morgan Lee", "A quiet morning by the river.\nThe path is open again after the rain.")
        val reposterName = "サムライ忍者GREENTEA / 原田くくま🥷🇯🇵"
        val repostMessage =
            UiTimelineV2.Message(
                user =
                    checkNotNull(ordinary.user).copy(
                        nameInternal = reposterName.toUiPlainText(),
                    ),
                statusKey = ordinary.statusKey,
                icon = UiIcon.Retweet,
                type = UiTimelineV2.Message.Type.Localized(UiTimelineV2.Message.Type.Localized.MessageId.Repost),
                createdAt = ordinary.createdAt,
                clickEvent = ClickEvent.Noop,
                accountType = ordinary.accountType,
            )
        val quote = post("avery", "Avery", "The footbridge is a good place to start.").copy(replyToHandle = "@visible-quote")
        val parent = post("jordan", "Jordan", "We will take a walk there this afternoon.").copy(replyToHandle = "@hidden-origin")
        val child = post("riley", "Riley", "See you by the entrance.").copy(replyToHandle = "@hidden-parent")
        val standalone = post("casey", "Casey", "There is also a cafe near the entrance.").copy(replyToHandle = "@visible-standalone")
        compose.setContent {
            CompositionLocalProvider(
                LocalGlobalAppearance provides GlobalAppearance(),
                LocalTimelineAppearance provides TimelineAppearance(fullWidthPost = false, showTranslateButton = false),
            ) {
                FlareTheme(darkTheme = false, dynamicColor = false) {
                    Surface {
                        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                            StatusItem(
                                UiTimelineV2.TimelinePostItem(
                                    post = ordinary,
                                    presentation =
                                        UiTimelineV2.PostPresentation(
                                            message = repostMessage,
                                            quotes = persistentListOf(quote),
                                        ),
                                ),
                            )
                            HorizontalDivider()
                            StatusItem(
                                UiTimelineV2.TimelinePostItem(
                                    post = child,
                                    presentation =
                                        UiTimelineV2.PostPresentation(
                                            inlineParents = persistentListOf(UiTimelineV2.TimelinePostItem(post = parent)),
                                        ),
                                ),
                            )
                            HorizontalDivider()
                            StatusItem(standalone)
                        }
                    }
                }
            }
        }
        compose.onNodeWithText("@hidden-origin", substring = true, useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("@hidden-parent", substring = true, useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("@visible-quote", substring = true, useUnmergedTree = true).assertIsDisplayed()
        val reposter = compose.onNodeWithText(reposterName, useUnmergedTree = true).assertIsDisplayed()
        val repostLabel = compose.onNodeWithText("reposted a post", useUnmergedTree = true).assertIsDisplayed()
        val nameLayouts = mutableListOf<TextLayoutResult>()
        reposter.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(nameLayouts) }
        val repostLayouts = mutableListOf<TextLayoutResult>()
        repostLabel.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(repostLayouts) }
        val nameStyle = nameLayouts.single().layoutInput.style
        val repostLayout = repostLayouts.single()
        assertEquals(repostLayout.layoutInput.style.fontSize, nameStyle.fontSize)
        assertEquals(FontWeight.Bold, nameStyle.fontWeight)
        assertEquals(1, repostLayout.lineCount)
        assertFalse(repostLayout.hasVisualOverflow)
        screenshot("post-appearance-android.png")
        compose
            .onNodeWithText("@visible-standalone", substring = true, useUnmergedTree = true)
            .performScrollTo()
            .assertIsDisplayed()
        screenshot("post-appearance-android-reply.png")
    }

    @Test
    fun darkPostCalibrationUsesThemeTextSpacing() {
        val body =
            "《少女前线2》 × SSSS.GRIDMAN 联动\n" +
                "2027年予定\n" +
                "将2名女主角作为角色实装\n" +
                "漢字漢字漢字漢字漢字\n" +
                "文字间距与行距保持一致。\n" +
                "文字间距与行距保持一致。\n" +
                "English spacing 0123456789\n" +
                "English spacing 0123456789"
        val author = "K12s"
        val reposter = "凪風　27年のお仕事積極募集中"
        val avatarUrl = avatar.toURI().toString()
        val post =
            createSampleStatus(
                createSampleUser().copy(
                    nameInternal = author.toUiPlainText(),
                    handle = UiHandle("kzwolf123", "x.com", displayOverride = "@kzwolf123"),
                    platformId = "X",
                    avatar = avatarUrl.toUiImage(),
                ),
            ).copy(
                content = UiTranslatableText(body.toUiPlainText()),
                images = persistentListOf(UiMedia.Image(avatarUrl, avatarUrl, "Sample media", 180f, 320f, false)),
                createdAt = (Clock.System.now() - 5.minutes).toUi(),
            )
        val timestamp = post.createdAt.relative
        val item =
            UiTimelineV2.TimelinePostItem(
                post = post,
                presentation =
                    UiTimelineV2.PostPresentation(
                        message =
                            UiTimelineV2.Message(
                                user = checkNotNull(post.user).copy(nameInternal = reposter.toUiPlainText()),
                                statusKey = post.statusKey,
                                icon = UiIcon.Retweet,
                                type = UiTimelineV2.Message.Type.Localized(UiTimelineV2.Message.Type.Localized.MessageId.Repost),
                                createdAt = post.createdAt,
                                clickEvent = ClickEvent.Noop,
                                accountType = post.accountType,
                            ),
                    ),
            )
        lateinit var density: Density
        lateinit var themeBody: TextStyle
        var fullWidth by mutableStateOf(false)
        compose.setContent {
            CompositionLocalProvider(
                LocalGlobalAppearance provides GlobalAppearance(pureColorMode = true),
                LocalTimelineAppearance provides
                    TimelineAppearance(
                        fullWidthPost = fullWidth,
                        showPlatformLogo = false,
                        showTranslateButton = false,
                        timelineDisplayMode = TimelineDisplayMode.Plain,
                    ),
            ) {
                FlareTheme(darkTheme = true, dynamicColor = false) {
                    density = LocalDensity.current
                    themeBody = MaterialTheme.typography.bodyLarge
                    Surface(color = ComposeColor.Black) {
                        Box(Modifier.width(402.dp).testTag("post-calibration")) {
                            AdaptiveCard(respectTimelineMode = true, totalCount = 1) {
                                StatusItem(item)
                            }
                        }
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        val texts =
            listOf(
                "body" to body,
                "author" to author,
                "handle" to "@kzwolf123",
                "repost" to reposter,
                "timestamp" to timestamp,
            ).map { (role, text) ->
                val node = compose.onNodeWithText(text, useUnmergedTree = true)
                val result = mutableListOf<TextLayoutResult>()
                node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(result) }
                CalibrationText(role, node.fetchSemanticsNode().boundsInRoot, result.single())
            }
        val container = compose.onNodeWithTag("post-calibration")
        val bounds = container.fetchSemanticsNode().boundsInRoot
        assertEquals(402f * density.density, bounds.width, 1f)
        val postBodyStyle =
            texts
                .first { it.role == "body" }
                .layout.layoutInput.style
        assertEquals(ComposeColor(0xFFD9D9D9), postBodyStyle.color)
        assertEquals(themeBody.lineHeight, postBodyStyle.lineHeight)
        assertEquals(themeBody.letterSpacing, postBodyStyle.letterSpacing)
        assertEquals(
            ComposeColor(0xFF71767B),
            texts
                .first { it.role == "handle" }
                .layout.layoutInput.style.color,
        )
        assertEquals(
            texts
                .first { it.role == "repost" }
                .layout.layoutInput.style.fontSize,
            texts
                .first { it.role == "timestamp" }
                .layout.layoutInput.style.fontSize,
        )
        if (InstrumentationRegistry.getArguments().getString("capturePostAppearance") == "1") {
            val directory = checkNotNull(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir("post-appearance"))
            for ((wide, name) in listOf(false to "android-post-calibration.png", true to "android-post-full-width.png")) {
                compose.runOnIdle { fullWidth = wide }
                val bitmap = container.captureToImage().asAndroidBitmap()
                File(directory, name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            File(directory, "android-post-calibration.json").writeText(postCalibrationJson(density, themeBody, bounds, timestamp, texts))
        }
    }

    @Test
    fun postLineSpacingUpdatesBaselinesAndKeepsTheCollapseBoundary() {
        val lines =
            listOf("雨后散步 🌤️", "街道又安静下来。", "云层间透出一点光。", "路边的树叶还湿着。", "今天想绕远路回家。") +
                List(11) { "沿着街道继续走。" }
        val fifteen = lines.take(15).joinToString("\n")
        val sixteen = lines.joinToString("\n")
        val sample = post("alex", "Alex Chen", fifteen)
        val shortPost =
            sample.copy(
                user = sample.user?.copy(handle = UiHandle(raw = "alex", host = "example.org", displayOverride = "@alex")),
                visibility = null,
                createdAt = (Clock.System.now() - 5.minutes).toUi(),
            )
        val longPost = shortPost.copy(content = UiTranslatableText(sixteen.toUiPlainText()))
        var selected by mutableStateOf(PostLineSpacing.Standard)
        var currentPost by mutableStateOf(shortPost)
        compose.setContent {
            CompositionLocalProvider(
                LocalGlobalAppearance provides GlobalAppearance(fontSizeDiff = 4f, lineHeightDiff = 8f),
                LocalPostLineSpacing provides selected,
                LocalTimelineAppearance provides TimelineAppearance(showPlatformLogo = false, showTranslateButton = false),
            ) {
                FlareTheme(darkTheme = false, dynamicColor = false) {
                    Surface(color = MaterialTheme.colorScheme.background) {
                        Box(Modifier.width(360.dp).testTag("post-line-spacing")) {
                            StatusItem(currentPost)
                        }
                    }
                }
            }
        }
        var previousGap = 0f
        for (spacing in PostLineSpacing.entries) {
            compose.runOnIdle {
                selected = spacing
                currentPost = shortPost
            }
            val expand = compose.onNodeWithText("Show full text")
            expand.assertDoesNotExist()

            compose.runOnIdle { currentPost = longPost }
            val text = compose.onNodeWithText(sixteen, useUnmergedTree = true)
            val layouts = mutableListOf<TextLayoutResult>()
            text.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            val layout = layouts.single()
            assertEquals(16, layout.lineCount)
            val gap = layout.getLineBaseline(1) - layout.getLineBaseline(0)
            assertTrue("$spacing should increase the baseline gap", gap > previousGap)
            previousGap = gap
            val visibleHeight = text.fetchSemanticsNode().boundsInRoot.height
            assertEquals(layout.getLineBottom(4), visibleHeight, 1f)
            expand.assertIsDisplayed()
            screenshot("android-post-line-spacing-${spacing.name.lowercase()}.png", "post-line-spacing")
        }
    }

    @Test
    fun timelineRowsUseTheSameInsetsInPlainAndCardMode() {
        val body = post("alex", "Alex Rivera", "A quiet afternoon at the coast.")
        val mei = checkNotNull(post("mei", "Mei Chen", "").user)

        fun message(
            id: String,
            name: String,
            icon: UiIcon,
            text: String,
        ) = UiTimelineV2.Message(
            user = post(id, name, "").user,
            statusKey = body.statusKey,
            icon = icon,
            type = UiTimelineV2.Message.Type.Raw(text),
            createdAt = body.createdAt,
            clickEvent = ClickEvent.Noop,
            accountType = body.accountType,
        )
        val rows =
            listOf(
                UiTimelineV2.TimelinePostItem(
                    body,
                    UiTimelineV2.PostPresentation(message = message("sam", "Sam Lee", UiIcon.Retweet, "reposted")),
                ),
                UiTimelineV2.User(
                    message("jordan", "Jordan Kim", UiIcon.Follow, "followed you"),
                    mei,
                    body.createdAt,
                    body.statusKey,
                    accountType = body.accountType,
                ),
                message("flare", "Flare Team", UiIcon.Pin, "pinned a post"),
            )
        var mode by mutableStateOf(TimelineDisplayMode.Plain)
        lateinit var density: Density
        compose.setContent {
            CompositionLocalProvider(
                LocalGlobalAppearance provides GlobalAppearance(pureColorMode = true),
                LocalTimelineAppearance provides TimelineAppearance(timelineDisplayMode = mode, showPlatformLogo = false),
            ) {
                FlareTheme(darkTheme = true, dynamicColor = false) {
                    density = LocalDensity.current
                    Surface(color = MaterialTheme.colorScheme.background) {
                        LazyStatusVerticalStaggeredGrid(
                            modifier = Modifier.height(310.dp).testTag("timeline"),
                            columns = StaggeredGridCells.Fixed(1),
                        ) {
                            items(rows.size) { index ->
                                AdaptiveCard(Modifier.testTag("row-$index"), index, rows.size, respectTimelineMode = true) {
                                    StatusItem(rows[index])
                                }
                            }
                        }
                    }
                }
            }
        }
        for ((displayMode, inset) in listOf(TimelineDisplayMode.Plain to 0.dp, TimelineDisplayMode.Card to 8.dp)) {
            compose.runOnIdle { mode = displayMode }
            val bounds = compose.onNodeWithTag("timeline").fetchSemanticsNode().boundsInRoot
            val card = compose.onNodeWithTag("row-1", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val avatar =
                compose
                    .onNodeWithContentDescription("Open profile for ${mei.handle.display}", useUnmergedTree = true)
                    .fetchSemanticsNode()
                    .boundsInRoot
            assertEquals(bounds.left + with(density) { inset.toPx() }, card.left, 1f)
            assertEquals(card.left + with(density) { 10.dp.toPx() }, avatar.left, 1f)
            screenshot("android-${displayMode.name.lowercase()}.png", "timeline")
        }
    }

    @Test
    fun profileHeaderShowsTheLargerBoldDisplayName() {
        val name = "Alex Rivera"
        val profile =
            createSampleUser().copy(
                nameInternal = name.toUiPlainText(),
                handle = UiHandle("alex", "example.org", displayOverride = "@alex"),
                avatar = null,
                banner = null,
            )
        val state =
            object : ProfileState(
                userState = UiState.Success(profile),
                relationState = UiState.Loading(),
                followButtonState = UiState.Success(FollowButtonState.Follow),
                isMe = UiState.Success(true),
                actions = persistentListOf(),
                myAccountKey = UiState.Loading(),
                tabs = UiState.Loading(),
            ) {
                override fun follow(userKey: MicroBlogKey) = Unit

                override fun unfollow(userKey: MicroBlogKey) = Unit

                override fun unblock(userKey: MicroBlogKey) = Unit

                override fun report(userKey: MicroBlogKey) = Unit

                override fun retryTabs() = Unit
            }
        var expectedSize = 0f
        compose.setContent {
            CompositionLocalProvider(
                LocalGlobalAppearance provides GlobalAppearance(pureColorMode = true),
                LocalTimelineAppearance provides TimelineAppearance(),
            ) {
                FlareTheme(darkTheme = false, dynamicColor = false) {
                    expectedSize = MaterialTheme.typography.titleMedium.fontSize.value + 4
                    Surface(color = MaterialTheme.colorScheme.background) {
                        ProfileHeader(
                            state,
                            onAvatarClick = {},
                            onBannerClick = {},
                            menu = {},
                            onFollowListClick = {},
                            onFansListClick = {},
                        )
                    }
                }
            }
        }
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(name, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        val style = layouts.single().layoutInput.style
        assertEquals(expectedSize, style.fontSize.value, 0.01f)
        assertEquals(FontWeight.Bold, style.fontWeight)
    }

    @Test
    fun replyPreviewMatchesMainPostTypographyOnAndroid() {
        val hiddenDate = Instant.fromEpochMilliseconds(Instant.DISTANT_PAST.toEpochMilliseconds()).toUi()
        val rootPost =
            post("main-post", "Main Author", "Main post body").copy(
                createdAt = hiddenDate,
            )
        val reply =
            post("reply-1", "Reply Author", "Reply preview body").copy(
                authorSubtitleInternal = "Reply Subtitle",
                createdAt = (Clock.System.now() - 2.minutes).toUi(),
            )
        val cwReply =
            post("reply-2", "CW Author", "Hidden reply content").copy(
                contentWarning = UiTranslatableText("Reply CW".toUiPlainText()),
                createdAt = hiddenDate,
            )
        val item =
            UiTimelineV2.TimelinePostItem(
                post = rootPost,
                presentation =
                    UiTimelineV2.PostPresentation(
                        replyPreview =
                            UiTimelineV2.ReplyPreview(
                                items = persistentListOf(reply, cwReply),
                                target = ClickEvent.Deeplink("https://example.org/replies"),
                                totalCount = 5,
                            ),
                    ),
            )
        lateinit var expectedBodyStyle: TextStyle
        compose.setContent {
            CompositionLocalProvider(
                LocalGlobalAppearance provides GlobalAppearance(fontSizeDiff = 2f, lineHeightDiff = 4f),
                LocalTimelineAppearance provides TimelineAppearance(showPlatformLogo = false, expandContentWarning = false),
            ) {
                FlareTheme(darkTheme = false, dynamicColor = false) {
                    expectedBodyStyle = MaterialTheme.typography.bodyLarge
                    Surface(color = MaterialTheme.colorScheme.background) {
                        Box(Modifier.width(360.dp)) {
                            StatusItem(item)
                        }
                    }
                }
            }
        }

        fun layoutOf(text: String): TextLayoutResult {
            val layouts = mutableListOf<TextLayoutResult>()
            compose
                .onNodeWithText(text, useUnmergedTree = true)
                .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
            return layouts.single()
        }

        fun fontSizeOf(text: String): Float =
            layoutOf(text)
                .layoutInput.style.fontSize.value

        val expectedBodySize = expectedBodyStyle.fontSize.value
        val expectedSecondarySize = expectedBodySize - 2f
        assertEquals(expectedBodySize, fontSizeOf("Main post body"), 0.01f)
        val replyAuthorLayout = layoutOf("Reply Author")
        assertEquals(expectedBodySize, replyAuthorLayout.layoutInput.style.fontSize.value, 0.01f)
        assertEquals(
            FontWeight.SemiBold,
            replyAuthorLayout.layoutInput.text.spanStyles
                .first()
                .item.fontWeight,
        )
        val replyBodyLayout = layoutOf("Reply preview body")
        assertEquals(expectedBodySize, replyBodyLayout.layoutInput.style.fontSize.value, 0.01f)
        assertEquals(expectedBodyStyle.lineHeight, replyBodyLayout.layoutInput.style.lineHeight)
        assertEquals(expectedBodySize, fontSizeOf("Reply CW"), 0.01f)
        assertEquals(expectedBodySize, fontSizeOf("Show more"), 0.01f)
        assertEquals(expectedSecondarySize, fontSizeOf("Reply Subtitle"), 0.01f)
        assertEquals(expectedSecondarySize, fontSizeOf(reply.createdAt.relative), 0.01f)
        assertEquals(expectedSecondarySize, fontSizeOf("View all replies (5)"), 0.01f)
    }

    @Test
    fun profileTabsStaySelectedWhenTheLastPageIsRemoved() {
        var titles by mutableStateOf(listOf(UiText.Raw("Posts"), UiText.Raw("Articles"), UiText.Raw("Likes")))
        compose.setContent {
            MaterialTheme {
                ProfileTabRow(
                    titles = titles,
                    currentPage = 2,
                    plainProfile = true,
                    tabHeight = 48.dp,
                    headerBackground = MaterialTheme.colorScheme.surface,
                    onTabSelected = {},
                )
            }
        }
        compose.onNodeWithText("Likes").assertIsSelected()
        compose.runOnIdle { titles = titles.dropLast(1) }
        compose.onNodeWithText("Articles").assertIsDisplayed().assertIsSelected()
        compose.onNodeWithText("Likes").assertDoesNotExist()
    }

    private val avatar by lazy {
        File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "post-appearance-avatar.png").apply {
            val bitmap = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.rgb(91, 128, 165))
            outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }

    private fun post(
        id: String,
        name: String,
        text: String,
    ): UiTimelineV2.Post =
        createSampleStatus(
            createSampleUser().copy(
                nameInternal = name.toUiPlainText(),
                handle = UiHandle(raw = id, host = "example.org"),
                avatar = avatar.toURI().toString().toUiImage(),
                banner = null,
            ),
        ).copy(
            statusKey = MicroBlogKey(id, "example.org"),
            content = UiTranslatableText(text.toUiPlainText()),
            visibility = UiTimelineV2.Post.Visibility.Public,
        )

    private fun screenshot(
        name: String,
        tag: String? = null,
    ) {
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        if (InstrumentationRegistry.getArguments().getString("capturePostAppearance") != "1") return
        val directory = checkNotNull(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir("post-appearance"))
        val node = if (tag == null) compose.onRoot() else compose.onNodeWithTag(tag)
        val bitmap = node.captureToImage().asAndroidBitmap()
        File(directory, name).outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

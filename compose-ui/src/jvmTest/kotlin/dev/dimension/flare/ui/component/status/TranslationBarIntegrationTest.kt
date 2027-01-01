package dev.dimension.flare.ui.component.status

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.dimension.flare.data.model.appearance.TimelineAppearance
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.component.LocalTimelineAppearance
import dev.dimension.flare.ui.component.ProfileHeader
import dev.dimension.flare.ui.component.platform.PlatformTextStyle
import dev.dimension.flare.ui.component.profile.ProfileShareContent
import dev.dimension.flare.ui.humanizer.PlatformFormatter
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.TranslationBarState
import dev.dimension.flare.ui.model.TranslationDisplayState
import dev.dimension.flare.ui.model.UiHandle
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiState
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.UiTranslatableText
import dev.dimension.flare.ui.model.createSampleStatus
import dev.dimension.flare.ui.model.createSampleUser
import dev.dimension.flare.ui.presenter.profile.FollowButtonState
import dev.dimension.flare.ui.presenter.profile.ProfileState
import dev.dimension.flare.ui.render.toUiPlainText
import dev.dimension.flare.ui.theme.PlatformTheme
import io.github.composefluent.FluentTheme
import kotlinx.collections.immutable.persistentListOf
import org.junit.AfterClass
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

class TranslationBarIntegrationTest {
    @get:Rule
    val compose = createComposeRule()

    companion object {
        private var ownsKoin = false

        @JvmStatic
        @BeforeClass
        fun setUpFormatting() {
            if (GlobalContext.getOrNull() == null) {
                startKoin {
                    modules(
                        module {
                            single<PlatformFormatter> {
                                object : PlatformFormatter {
                                    override fun formatNumber(number: Long) = number.toString()

                                    override fun formatRelativeInstant(instant: Instant) = "5m"

                                    override fun formatFullInstant(instant: Instant) = "5m"

                                    override fun formatAbsoluteInstant(instant: Instant) = "5m"
                                }
                            }
                        },
                    )
                }
                ownsKoin = true
            }
        }

        @JvmStatic
        @AfterClass
        fun stopFormatting() {
            if (ownsKoin) stopKoin()
        }
    }

    @Test
    fun commonStatusComponentPlacesTranslationBarAboveCwOrBodyAndRemovesLegacyUi() {
        val bar =
            TranslationBarState(
                status = TranslationBarState.Status.Translated,
                sourceLanguageCode = "ja",
                sourceLanguageDisplayName = "Japanese",
                clickEvent = ClickEvent.Deeplink("flare://translate/post"),
            )
        val longBody = "Long text ".repeat(60).trim()
        val sampleUser = createSampleUser().copy(nameInternal = "Alice".toUiPlainText(), avatar = null)
        var isDetail by mutableStateOf(false)
        var isQuote by mutableStateOf(false)
        var withWarning by mutableStateOf(true)
        var showTranslateButton by mutableStateOf(true)
        var tldrEnabled by mutableStateOf(true)
        var bodyText by mutableStateOf(longBody)

        compose.setContent {
            FluentTheme {
                CompositionLocalProvider(
                    LocalTimelineAppearance provides
                        TimelineAppearance(
                            showTranslateButton = showTranslateButton,
                            expandContentWarning = true,
                            aiConfig = TimelineAppearance.AiConfig(tldr = tldrEnabled),
                        ),
                    LocalDensity provides Density(1f),
                ) {
                    Box(Modifier.width(400.dp)) {
                        CommonStatusComponent(
                            item =
                                createSampleStatus(sampleUser).copy(
                                    replyToHandle = "@origin",
                                    contentWarning = if (withWarning) UiTranslatableText("Spoiler notice".toUiPlainText()) else null,
                                    content = UiTranslatableText(bodyText.toUiPlainText()),
                                    translationDisplayState = TranslationDisplayState.Translated,
                                    translationBar = bar,
                                    actions = persistentListOf(),
                                ),
                            isDetail = isDetail,
                            isQuote = isQuote,
                        )
                    }
                }
            }
        }

        fun assertPosition(expectWarning: Boolean) {
            val replyBounds = compose.onNodeWithText("@origin", substring = true, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val barBounds = compose.onNodeWithText("Translated from Japanese · Show original", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val bodyBounds = compose.onNodeWithText(longBody, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertTrue(barBounds.top >= replyBounds.bottom - 0.1f, "TranslationBar should sit below replyToHandle")
            if (expectWarning) {
                val cwBounds = compose.onNodeWithText("Spoiler notice", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
                assertTrue(barBounds.bottom <= cwBounds.top + 0.1f, "TranslationBar should sit above CW")
                assertTrue(cwBounds.bottom <= bodyBounds.top + 0.1f, "CW should sit above body")
            } else {
                assertTrue(barBounds.bottom <= bodyBounds.top + 0.1f, "TranslationBar should sit above body")
            }
            compose.onNodeWithContentDescription("Translated", useUnmergedTree = true).assertDoesNotExist()
            compose.onNodeWithText("Translate", useUnmergedTree = true).assertDoesNotExist()
        }

        // Timeline mode with CW
        assertPosition(expectWarning = true)
        compose.onNodeWithText("Summarize", useUnmergedTree = true).assertDoesNotExist()

        // Timeline mode without CW
        compose.runOnIdle { withWarning = false }
        assertPosition(expectWarning = false)

        // Quote mode
        compose.runOnIdle {
            isQuote = true
            withWarning = true
        }
        assertPosition(expectWarning = true)
        compose.onNodeWithText("Summarize", useUnmergedTree = true).assertDoesNotExist()

        // Detail mode: keeps Summarize (TLDR) for long text when aiConfig.tldr = true, drops Translate button
        compose.runOnIdle {
            isQuote = false
            isDetail = true
            withWarning = false
        }
        assertPosition(expectWarning = false)
        compose.onNodeWithText("Summarize", useUnmergedTree = true).assertIsDisplayed()

        // Detail mode with showTranslateButton = false hides TranslationBar but keeps Summarize (TLDR)
        compose.runOnIdle { showTranslateButton = false }
        compose.onNodeWithText("Translated from Japanese · Show original", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("Summarize", useUnmergedTree = true).assertIsDisplayed()

        // Detail mode with aiConfig.tldr = false hides Summarize (TLDR)
        compose.runOnIdle { tldrEnabled = false }
        compose.onNodeWithText("Summarize", useUnmergedTree = true).assertDoesNotExist()

        // Detail mode with short text and aiConfig.tldr = true hides Summarize (TLDR)
        compose.runOnIdle {
            tldrEnabled = true
            bodyText = "Short post"
        }
        compose.onNodeWithText("Summarize", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun tappingTranslationBarInsideClickableContainersDispatchesOnlyTranslationUri() {
        val opened = mutableListOf<String>()
        val uriHandler =
            object : UriHandler {
                override fun openUri(uri: String) {
                    opened += uri
                }
            }
        val user = createSampleUser().copy(nameInternal = "Alice".toUiPlainText(), avatar = null)
        val post =
            createSampleStatus(user).copy(
                content = UiTranslatableText("Original post".toUiPlainText()),
                clickEvent = ClickEvent.Deeplink("flare://post/1"),
                translationBar =
                    TranslationBarState(
                        status = TranslationBarState.Status.Idle,
                        clickEvent = ClickEvent.Deeplink("flare://translate/post/1"),
                    ),
                actions = persistentListOf(),
            )
        val reply =
            createSampleStatus(user).copy(
                statusKey = MicroBlogKey("reply-1", "example.org"),
                content = UiTranslatableText("Reply text".toUiPlainText()),
                clickEvent = ClickEvent.Deeplink("flare://reply/1"),
                translationBar =
                    TranslationBarState(
                        status = TranslationBarState.Status.Idle,
                        clickEvent = ClickEvent.Deeplink("flare://translate/reply/1"),
                    ),
            )
        val feed =
            UiTimelineV2.Feed(
                title = "Feed title",
                description = "Feed description",
                translatedTitle = "Translated title",
                translatedDescription = "Translated description",
                url = "https://example.org/feed/1",
                translationDisplayState = TranslationDisplayState.Translated,
                translationBar =
                    TranslationBarState(
                        status = TranslationBarState.Status.Translated,
                        sourceLanguageDisplayName = "Japanese",
                        clickEvent = ClickEvent.Deeplink("flare://translate/feed/1"),
                    ),
                createdAt = post.createdAt,
                source = UiTimelineV2.Feed.Source(name = "Example Feed", icon = null),
                clickEvent = ClickEvent.Deeplink("flare://feed/1"),
                accountType = post.accountType,
            )

        var section by mutableStateOf("post")
        compose.setContent {
            FluentTheme {
                CompositionLocalProvider(
                    LocalTimelineAppearance provides
                        TimelineAppearance(
                            showTranslateButton = true,
                            aiConfig = TimelineAppearance.AiConfig(showOriginalWithTranslation = true),
                        ),
                    LocalUriHandler provides uriHandler,
                    LocalDensity provides Density(1f),
                ) {
                    Box(Modifier.width(400.dp)) {
                        when (section) {
                            "post" -> CommonStatusComponent(item = post, isClickable = true)
                            "reply" -> ReplyPreviewComponent(UiTimelineV2.ReplyPreview(persistentListOf(reply)), showMedia = false)
                            "feed" -> FeedComponent(data = feed)
                        }
                    }
                }
            }
        }

        // CommonStatusComponent
        compose.onNodeWithText("Show translation", useUnmergedTree = true).performClick()
        compose.runOnIdle {
            assertEquals(listOf("flare://translate/post/1"), opened)
            opened.clear()
            section = "reply"
        }

        // ReplyPreviewComponent: TranslationBar below author row and above body
        val authorBounds = compose.onNodeWithText("Alice", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val replyBarNode = compose.onNodeWithText("Show translation", useUnmergedTree = true)
        val replyBarBounds = replyBarNode.fetchSemanticsNode().boundsInRoot
        val replyBodyBounds = compose.onNodeWithText("Reply text", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue(replyBarBounds.top >= authorBounds.bottom - 0.1f, "Reply TranslationBar should sit below author")
        assertTrue(replyBarBounds.bottom <= replyBodyBounds.top + 0.1f, "Reply TranslationBar should sit above body")
        replyBarNode.performClick()
        compose.runOnIdle {
            assertEquals(listOf("flare://translate/reply/1"), opened)
            opened.clear()
            section = "feed"
        }

        // FeedComponent: no header badge, TranslationBar below source row and above bilingual title/description
        compose.onNodeWithContentDescription("Translated", useUnmergedTree = true).assertDoesNotExist()
        val sourceBounds = compose.onNodeWithText("Example Feed", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val feedBarNode = compose.onNodeWithText("Translated from Japanese · Show original", useUnmergedTree = true)
        val feedBarBounds = feedBarNode.fetchSemanticsNode().boundsInRoot
        val originalTitleBounds = compose.onNodeWithText("Feed title", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val translatedTitleBounds = compose.onNodeWithText("Translated title", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        compose.onNodeWithText("Feed description", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Translated description", useUnmergedTree = true).assertIsDisplayed()
        assertTrue(feedBarBounds.top >= sourceBounds.bottom - 0.1f, "Feed TranslationBar should sit below source header")
        assertTrue(feedBarBounds.bottom <= originalTitleBounds.top + 0.1f, "Feed TranslationBar should sit above title")
        assertTrue(originalTitleBounds.bottom <= translatedTitleBounds.top + 0.1f, "Original title should precede translation")
        feedBarNode.performClick()
        compose.runOnIdle {
            assertEquals(listOf("flare://translate/feed/1"), opened)
        }
    }

    @Test
    fun tappingTranslatingBarInsideClickableContainersDoesNotFallThrough() {
        val opened = mutableListOf<String>()
        val uriHandler =
            object : UriHandler {
                override fun openUri(uri: String) {
                    opened += uri
                }
            }
        val user = createSampleUser().copy(nameInternal = "Alice".toUiPlainText(), avatar = null)
        val translatingBar =
            TranslationBarState(
                status = TranslationBarState.Status.Translating,
                clickEvent = ClickEvent.Deeplink("flare://translate/post/1"),
            )
        val post =
            createSampleStatus(user).copy(
                content = UiTranslatableText("Original post".toUiPlainText()),
                clickEvent = ClickEvent.Deeplink("flare://post/1"),
                translationBar = translatingBar,
                actions = persistentListOf(),
            )
        val reply =
            createSampleStatus(user).copy(
                statusKey = MicroBlogKey("reply-1", "example.org"),
                content = UiTranslatableText("Reply text".toUiPlainText()),
                clickEvent = ClickEvent.Deeplink("flare://reply/1"),
                translationBar = translatingBar,
            )
        val feed =
            UiTimelineV2.Feed(
                title = "Feed title",
                description = "Feed description",
                url = "https://example.org/feed/1",
                translationDisplayState = TranslationDisplayState.Translating,
                translationBar = translatingBar,
                createdAt = post.createdAt,
                source = UiTimelineV2.Feed.Source(name = "Example Feed", icon = null),
                clickEvent = ClickEvent.Deeplink("flare://feed/1"),
                accountType = post.accountType,
            )

        var section by mutableStateOf("post")
        compose.setContent {
            FluentTheme {
                CompositionLocalProvider(
                    LocalTimelineAppearance provides TimelineAppearance(showTranslateButton = true),
                    LocalUriHandler provides uriHandler,
                    LocalDensity provides Density(1f),
                ) {
                    Box(Modifier.width(400.dp)) {
                        when (section) {
                            "post" -> CommonStatusComponent(item = post, isClickable = true)
                            "reply" -> ReplyPreviewComponent(UiTimelineV2.ReplyPreview(persistentListOf(reply)), showMedia = false)
                            "feed" -> FeedComponent(data = feed)
                        }
                    }
                }
            }
        }

        for (target in listOf("post", "reply", "feed")) {
            compose.runOnIdle { section = target }
            compose.onNodeWithText("Translating…", useUnmergedTree = true).performClick()
            compose.runOnIdle {
                assertEquals(emptyList(), opened, "Tapping Translating… in $target must not fall through")
            }
        }
    }

    @Test
    fun shareAndGallerySurfacesSuppressTranslationBar() {
        val bar =
            TranslationBarState(
                status = TranslationBarState.Status.Idle,
                clickEvent = ClickEvent.Deeplink("flare://translate/hidden"),
            )
        val user =
            createSampleUser().copy(
                nameInternal = "Alice".toUiPlainText(),
                avatar = null,
                banner = null,
                description = "Original bio".toUiPlainText(),
                translationDisplayState = TranslationDisplayState.Translated,
                translationBar = bar,
            )
        val post =
            createSampleStatus(user).copy(
                content = UiTranslatableText("Post body".toUiPlainText()),
                translationBar = bar,
            )
        val feed =
            UiTimelineV2.Feed(
                title = "Feed title",
                description = "Feed description",
                url = "https://example.org/feed",
                createdAt = post.createdAt,
                source = UiTimelineV2.Feed.Source(name = "Example Feed", icon = null),
                accountType = post.accountType,
                translationBar = bar,
            )
        val userList =
            UiTimelineV2.UserList(
                message = null,
                users = persistentListOf(user),
                createdAt = post.createdAt,
                statusKey = post.statusKey,
                post = post,
                accountType = post.accountType,
            )
        var surface by mutableStateOf("status-share")
        compose.setContent {
            FluentTheme {
                CompositionLocalProvider(
                    LocalTimelineAppearance provides TimelineAppearance(showTranslateButton = true),
                    LocalDensity provides Density(1f),
                ) {
                    Box(Modifier.width(400.dp)) {
                        when (surface) {
                            "status-share" -> StatusShareContent(status = post, statusKey = post.statusKey, replies = emptyList())
                            "profile-share" -> ProfileShareContent(profile = user)
                            "gallery-post" -> GalleryTimelineItem(item = post)
                            "gallery-feed" -> GalleryTimelineItem(item = feed)
                            "gallery-fallback" -> GalleryTimelineItem(item = userList)
                        }
                    }
                }
            }
        }

        for (target in listOf("status-share", "profile-share", "gallery-post", "gallery-feed", "gallery-fallback")) {
            compose.runOnIdle { surface = target }
            compose.onNodeWithText("Show translation", useUnmergedTree = true).assertDoesNotExist()
            compose.onNodeWithContentDescription("Translated", useUnmergedTree = true).assertDoesNotExist()
        }
    }

    @Test
    fun profileHeaderShowsTranslationBarAboveBilingualDescriptionsWithoutHandleBadge() {
        val opened = mutableListOf<String>()
        val uriHandler =
            object : UriHandler {
                override fun openUri(uri: String) {
                    opened += uri
                }
            }
        val profile =
            createSampleUser().copy(
                nameInternal = "Kenji".toUiPlainText(),
                handle = UiHandle("kenji", "example.jp", displayOverride = "@kenji"),
                banner = null,
                avatar = null,
                description = "日本語の自己紹介".toUiPlainText(),
                descriptionTranslation = "Japanese bio translation".toUiPlainText(),
                translationDisplayState = TranslationDisplayState.Translated,
                translationBar =
                    TranslationBarState(
                        status = TranslationBarState.Status.Translated,
                        sourceLanguageCode = "ja",
                        sourceLanguageDisplayName = "Japanese",
                        clickEvent = ClickEvent.Deeplink("flare://translate/profile"),
                    ),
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
        var showOriginal by mutableStateOf(true)
        var showTranslateButton by mutableStateOf(true)
        compose.setContent {
            FluentTheme {
                CompositionLocalProvider(
                    LocalTimelineAppearance provides
                        TimelineAppearance(
                            aiConfig = TimelineAppearance.AiConfig(showOriginalWithTranslation = showOriginal),
                        ),
                    PlatformTextStyle provides PlatformTheme.typography.body,
                    LocalUriHandler provides uriHandler,
                    LocalDensity provides Density(1f),
                ) {
                    Box(Modifier.width(400.dp)) {
                        ProfileHeader(
                            state = state,
                            onAvatarClick = {},
                            onBannerClick = {},
                            menu = {},
                            onFollowListClick = {},
                            onFansListClick = {},
                            showTranslateButton = showTranslateButton,
                        )
                    }
                }
            }
        }

        // No handle-row badge
        compose.onNodeWithContentDescription("Translated", useUnmergedTree = true).assertDoesNotExist()
        val handleBounds = compose.onNodeWithText("@kenji", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val barNode = compose.onNodeWithText("Translated from Japanese · Show original", useUnmergedTree = true)
        val barBounds = barNode.fetchSemanticsNode().boundsInRoot
        val originalBounds = compose.onNodeWithText("日本語の自己紹介", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val translatedBounds = compose.onNodeWithText("Japanese bio translation", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue(barBounds.top >= handleBounds.bottom - 0.1f, "TranslationBar should sit below handle row")
        assertTrue(barBounds.bottom <= originalBounds.top + 0.1f, "TranslationBar should sit above bio")
        assertTrue(originalBounds.bottom <= translatedBounds.top + 0.1f, "Original bio should precede translation")

        barNode.performClick()
        compose.runOnIdle {
            assertEquals(listOf("flare://translate/profile"), opened)
            showOriginal = false
        }
        compose.onNodeWithText("日本語の自己紹介", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("Japanese bio translation", useUnmergedTree = true).assertIsDisplayed()

        compose.runOnIdle { showTranslateButton = false }
        compose.onNodeWithText("Translated from Japanese · Show original", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun bilingualStatusStepsDownOriginalAndBindsBarCloserToBody() {
        val user = createSampleUser().copy(nameInternal = "Alice".toUiPlainText(), avatar = null)
        val post =
            createSampleStatus(user).copy(
                content =
                    UiTranslatableText(
                        original = "元の日本語テキスト".toUiPlainText(),
                        translation = "Translated English text".toUiPlainText(),
                    ),
                translationDisplayState = TranslationDisplayState.Translated,
                translationBar =
                    TranslationBarState(
                        status = TranslationBarState.Status.Translated,
                        sourceLanguageCode = "ja",
                        sourceLanguageDisplayName = "Japanese",
                    ),
                actions = persistentListOf(),
            )
        compose.setContent {
            FluentTheme {
                CompositionLocalProvider(
                    LocalTimelineAppearance provides
                        TimelineAppearance(
                            showTranslateButton = true,
                            aiConfig = TimelineAppearance.AiConfig(showOriginalWithTranslation = true),
                        ),
                    LocalDensity provides Density(1f),
                ) {
                    Box(Modifier.width(400.dp)) {
                        CommonStatusComponent(item = post)
                    }
                }
            }
        }

        val authorBounds = compose.onNodeWithText("Alice", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val barBounds = compose.onNodeWithText("Translated from Japanese · Show original", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val originalNode = compose.onNodeWithText("元の日本語テキスト", useUnmergedTree = true)
        val translatedNode = compose.onNodeWithText("Translated English text", useUnmergedTree = true)
        val originalBounds = originalNode.fetchSemanticsNode().boundsInRoot
        val translatedBounds = translatedNode.fetchSemanticsNode().boundsInRoot

        val gapAboveBar = barBounds.top - authorBounds.bottom
        val gapBelowBar = originalBounds.top - barBounds.bottom
        assertTrue(
            gapAboveBar > gapBelowBar,
            "Expected TranslationBar closer to body (below=$gapBelowBar) than author header (above=$gapAboveBar)",
        )
        assertTrue(
            translatedBounds.top - originalBounds.bottom >= 12f,
            "Expected bilingual divider + spacing between original and translation",
        )
    }
}

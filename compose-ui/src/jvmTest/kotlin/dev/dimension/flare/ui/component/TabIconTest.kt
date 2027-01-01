package dev.dimension.flare.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import coil3.ColorImage
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.decode.DataSource
import coil3.intercept.Interceptor
import coil3.request.ErrorResult
import coil3.request.SuccessResult
import dev.dimension.flare.common.decodeJson
import dev.dimension.flare.data.model.IconType
import dev.dimension.flare.ui.model.PluginMediaPermissions
import dev.dimension.flare.ui.model.UiIcon
import dev.dimension.flare.ui.model.asType
import io.github.composefluent.FluentTheme
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(coil3.annotation.DelicateCoilApi::class)
class TabIconTest {
    @get:Rule
    val composeRule = createComposeRule()
    private val requests = CopyOnWriteArrayList<String>()
    private val forumIcon = "https://cdn.example/pinned-forum.png"

    @Before
    fun setUp() {
        SingletonImageLoader.setUnsafe { context ->
            ImageLoader
                .Builder(context)
                .components {
                    add(
                        Interceptor { chain ->
                            requests += chain.request.data.toString()
                            if (chain.request.data == forumIcon) {
                                SuccessResult(ColorImage(0xffff0000.toInt(), 24, 24), chain.request, DataSource.MEMORY)
                            } else {
                                ErrorResult(null, chain.request, IOException("Missing icon"))
                            }
                        },
                    )
                }.build()
        }
    }

    @After
    fun tearDown() {
        SingletonImageLoader.reset()
    }

    @Test
    fun restoredPluginIconFollowsItsCurrentMediaGrant() {
        val owner = "test.pinned-forum"
        val icon = """{"url":"$forumIcon","fallback":"List","pluginId":"$owner"}""".decodeJson<IconType.Url>()
        PluginMediaPermissions.register(owner, false)
        try {
            composeRule.setContent {
                FluentTheme {
                    CompositionLocalProvider(LocalNetworkImageAllowHardware provides false) {
                        Column {
                            TabIcon(icon, modifier = Modifier.testTag("forum"))
                            TabIcon(IconType.Url("file:///control.png"))
                        }
                    }
                }
            }
            composeRule.waitUntil { "file:///control.png" in requests }
            composeRule.waitForIdle()
            assertEquals(0, requests.count { it == forumIcon })

            fun centerColor(): Color {
                val pixels = composeRule.onNodeWithTag("forum").captureToImage().toPixelMap()
                return pixels[pixels.width / 2, pixels.height / 2]
            }
            val fallbackColor = centerColor()
            PluginMediaPermissions.register(owner, true)
            composeRule.waitUntil { centerColor() == Color.Red }
            PluginMediaPermissions.register(owner, false)
            composeRule.waitUntil { centerColor() == fallbackColor }
            assertEquals(1, requests.count { it == forumIcon })
        } finally {
            PluginMediaPermissions.register(owner, false)
        }
    }

    @Test
    fun materialIconsStayOnTheSynchronousPathAndKeepTheirSizeAndLabel() {
        composeRule.setContent {
            FluentTheme { TabIcon(UiIcon.Mastodon.asType(), "Mastodon", size = 14.dp) }
        }
        composeRule.onNodeWithContentDescription("Mastodon").assertWidthIsEqualTo(14.dp).assertHeightIsEqualTo(14.dp)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun recompositionKeepsTheRequestAndChangedIconsLoadTheNewSource() {
        var icon by mutableStateOf<IconType>(IconType.Url("file:///plugins/first.png"))
        var label by mutableStateOf("First")
        composeRule.setContent {
            FluentTheme { TabIcon(icon, label, size = 24.dp) }
        }
        composeRule.waitUntil { requests.size == 1 }
        composeRule.runOnIdle { label = "Renamed" }
        composeRule.onNodeWithContentDescription("Renamed").assertWidthIsEqualTo(24.dp)
        assertEquals(1, requests.size)
        composeRule.runOnIdle { icon = IconType.Url("file:///plugins/second.png") }
        composeRule.waitUntil { requests.size == 2 }
        assertEquals(listOf("file:///plugins/first.png", "file:///plugins/second.png"), requests.toList())
    }

    @Test
    fun missingImagesKeepTheirSizeWithoutAWorldFallback() {
        composeRule.setContent {
            FluentTheme {
                Column(Modifier.background(Color.White)) {
                    TabIcon(IconType.Url("file:///plugins/missing.png"), modifier = Modifier.testTag("image"), size = 24.dp)
                    Box(Modifier.size(24.dp).testTag("empty"))
                }
            }
        }
        composeRule.waitUntil { requests.size == 1 }
        composeRule.waitForIdle()
        val actual = composeRule.onNodeWithTag("image").captureToImage().toPixelMap()
        val expected = composeRule.onNodeWithTag("empty").captureToImage().toPixelMap()
        assertEquals(expected.width, actual.width)
        assertEquals(expected.height, actual.height)
        for (y in 0 until actual.height) {
            for (x in 0 until actual.width) assertEquals(expected[x, y], actual[x, y], "pixel $x,$y")
        }
    }

    @Test
    fun missingImagesWithExplicitFallbackRenderTheFallbackMaterialIcon() {
        composeRule.setContent {
            FluentTheme {
                Column(Modifier.background(Color.White)) {
                    TabIcon(
                        IconType.Url("file:///plugins/missing.png", fallback = UiIcon.List),
                        "Forum",
                        modifier = Modifier.testTag("actual"),
                        size = 24.dp,
                    )
                    TabIcon(
                        UiIcon.List.asType(),
                        "Forum",
                        modifier = Modifier.testTag("expected"),
                        size = 24.dp,
                    )
                }
            }
        }
        composeRule.waitUntil { requests.size == 1 }
        composeRule.waitForIdle()
        val actual = composeRule.onNodeWithTag("actual").captureToImage().toPixelMap()
        val expected = composeRule.onNodeWithTag("expected").captureToImage().toPixelMap()
        assertEquals(expected.width, actual.width)
        assertEquals(expected.height, actual.height)
        for (y in 0 until actual.height) {
            for (x in 0 until actual.width) assertEquals(expected[x, y], actual[x, y], "pixel $x,$y")
        }
    }

    @Test
    fun remoteImagesWithExplicitFallbackWaitForProxySnapshotBeforeFailing() {
        val url = "https://cdn.example/forum.png"
        composeRule.setContent {
            FluentTheme {
                Column(Modifier.background(Color.White)) {
                    TabIcon(
                        IconType.Url(url, fallback = UiIcon.List),
                        "Forum",
                        modifier = Modifier.testTag("actual"),
                        size = 24.dp,
                    )
                    TabIcon(
                        UiIcon.List.asType(),
                        "Forum",
                        modifier = Modifier.testTag("expected"),
                        size = 24.dp,
                    )
                }
            }
        }
        composeRule.waitUntil { url in requests }
        composeRule.waitForIdle()
        val actual = composeRule.onNodeWithTag("actual").captureToImage().toPixelMap()
        val expected = composeRule.onNodeWithTag("expected").captureToImage().toPixelMap()
        assertEquals(expected.width, actual.width)
        assertEquals(expected.height, actual.height)
        for (y in 0 until actual.height) {
            for (x in 0 until actual.width) assertEquals(expected[x, y], actual[x, y], "pixel $x,$y")
        }
    }
}

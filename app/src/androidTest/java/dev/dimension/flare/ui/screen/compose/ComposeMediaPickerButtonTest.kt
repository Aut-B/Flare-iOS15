package dev.dimension.flare.ui.screen.compose

import androidx.activity.result.PickVisualMediaRequest
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.dimension.flare.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ComposeMediaPickerButtonTest {
    @get:Rule val compose = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private var enabled by mutableStateOf(true)
    private var remainingCount by mutableIntStateOf(4)
    private val singleRequests = mutableListOf<PickVisualMediaRequest>()
    private val multipleRequests = mutableListOf<PickVisualMediaRequest>()
    private val documentRequests = mutableListOf<List<String>>()

    @Test
    fun clickingOpensMenuDispatchesSelectedPickerAndDismissesPopup() {
        show(isPhotoPickerAvailable = true)

        mediaButton().assertIsEnabled().performClick()
        popupItem(R.string.compose_media_picker_photos_and_videos).assertIsDisplayed()
        popupItem(R.string.compose_media_picker_files).assertIsDisplayed()

        popupItem(R.string.compose_media_picker_photos_and_videos).performClick()
        compose.onNode(isPopup()).assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(1, multipleRequests.size)
            assertEquals(4, multipleRequests.single().maxItems)
            assertTrue(singleRequests.isEmpty())
            assertTrue(documentRequests.isEmpty())
            remainingCount = 1
        }

        mediaButton().performClick()
        popupItem(R.string.compose_media_picker_photos_and_videos).performClick()
        compose.onNode(isPopup()).assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(1, singleRequests.size)
        }

        mediaButton().performClick()
        popupItem(R.string.compose_media_picker_files).performClick()
        compose.onNode(isPopup()).assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(listOf(listOf("image/*", "video/*")), documentRequests)
        }
    }

    @Test
    fun clickingSkipsMenuAndLaunchesFilePickerWhenPhotoPickerIsUnavailable() {
        show(isPhotoPickerAvailable = false)

        mediaButton().assertIsEnabled().performClick()
        compose.onNode(isPopup()).assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(listOf(listOf("image/*", "video/*")), documentRequests)
            assertTrue(singleRequests.isEmpty())
            assertTrue(multipleRequests.isEmpty())
        }
    }

    @Test
    fun disablingOrExhaustingSlotsClosesMenuAndKeepsItClosedWhenReEnabled() {
        show(isPhotoPickerAvailable = true)

        mediaButton().performClick()
        popupItem(R.string.compose_media_picker_photos_and_videos).assertIsDisplayed()

        compose.runOnIdle { enabled = false }
        mediaButton().assertIsNotEnabled()
        compose.onNode(isPopup()).assertDoesNotExist()

        compose.runOnIdle { enabled = true }
        mediaButton().assertIsEnabled()
        compose.onNode(isPopup()).assertDoesNotExist()

        mediaButton().performClick()
        popupItem(R.string.compose_media_picker_files).assertIsDisplayed()

        compose.runOnIdle { remainingCount = 0 }
        mediaButton().assertIsNotEnabled()
        compose.onNode(isPopup()).assertDoesNotExist()

        compose.runOnIdle { remainingCount = 2 }
        mediaButton().assertIsEnabled()
        compose.onNode(isPopup()).assertDoesNotExist()
    }

    private fun show(isPhotoPickerAvailable: Boolean) {
        val controller =
            ComposeMediaPickerController(
                isPhotoPickerAvailable = isPhotoPickerAvailable,
                launchSinglePhotoPicker = { singleRequests += it },
                launchMultiplePhotoPicker = { multipleRequests += it },
                launchDocumentsPicker = { documentRequests += it.toList() },
            )
        compose.setContent {
            MaterialTheme {
                ComposeMediaPickerButton(
                    enabled = enabled,
                    remainingCount = remainingCount,
                    controller = controller,
                )
            }
        }
    }

    private fun mediaButton() = compose.onNodeWithContentDescription(context.getString(R.string.compose_add_media))

    private fun popupItem(label: Int) = compose.onNode(hasText(context.getString(label)) and hasAnyAncestor(isPopup()))
}

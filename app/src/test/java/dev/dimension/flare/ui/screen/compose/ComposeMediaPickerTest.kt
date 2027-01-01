package dev.dimension.flare.ui.screen.compose

import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.MediaStore
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
class ComposeMediaPickerTest {
    @Test
    fun photoPickerUsesSingleContractWhenOneSlotRemainsAndCreatesValidIntent() {
        val singleRequests = mutableListOf<PickVisualMediaRequest>()
        val multipleRequests = mutableListOf<PickVisualMediaRequest>()
        val controller =
            ComposeMediaPickerController(
                isPhotoPickerAvailable = true,
                launchSinglePhotoPicker = { singleRequests += it },
                launchMultiplePhotoPicker = { multipleRequests += it },
                launchDocumentsPicker = {},
            )

        controller.launchPhotoPicker(remainingCount = 1)

        assertEquals(1, singleRequests.size)
        assertTrue(multipleRequests.isEmpty())
        val request = singleRequests.single()
        assertEquals(ActivityResultContracts.PickVisualMedia.ImageAndVideo, request.mediaType)

        val intent =
            ActivityResultContracts.PickVisualMedia().createIntent(
                RuntimeEnvironment.getApplication(),
                request,
            )
        assertEquals(MediaStore.ACTION_PICK_IMAGES, intent.action)
        assertNull(intent.type)
    }

    @Test
    fun photoPickerUsesMultipleOrderedContractWhenTwoOrMoreSlotsRemain() {
        val singleRequests = mutableListOf<PickVisualMediaRequest>()
        val multipleRequests = mutableListOf<PickVisualMediaRequest>()
        val controller =
            ComposeMediaPickerController(
                isPhotoPickerAvailable = true,
                launchSinglePhotoPicker = { singleRequests += it },
                launchMultiplePhotoPicker = { multipleRequests += it },
                launchDocumentsPicker = {},
            )

        controller.launchPhotoPicker(remainingCount = 4)

        assertTrue(singleRequests.isEmpty())
        assertEquals(1, multipleRequests.size)
        val request = multipleRequests.single()
        assertEquals(ActivityResultContracts.PickVisualMedia.ImageAndVideo, request.mediaType)
        assertEquals(4, request.maxItems)
        assertTrue(request.isOrderedSelection)

        val intent =
            ActivityResultContracts.PickMultipleVisualMedia().createIntent(
                RuntimeEnvironment.getApplication(),
                request,
            )
        assertEquals(MediaStore.ACTION_PICK_IMAGES, intent.action)
        assertNull(intent.type)
        assertEquals(4, intent.getIntExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, -1))
        assertTrue(intent.getBooleanExtra(MediaStore.EXTRA_PICK_IMAGES_IN_ORDER, false))
    }

    @Test
    fun photoPickerDoesNotLaunchWhenNoSlotsRemain() {
        var launched = false
        val controller =
            ComposeMediaPickerController(
                isPhotoPickerAvailable = true,
                launchSinglePhotoPicker = { launched = true },
                launchMultiplePhotoPicker = { launched = true },
                launchDocumentsPicker = { launched = true },
            )

        controller.launchPhotoPicker(remainingCount = 0)
        controller.launchPhotoPicker(remainingCount = -2)

        assertFalse(launched)
    }

    @Test
    fun buttonClickOpensMenuWhenPhotoPickerAvailableAndFallsBackToFilePickerWhenUnavailable() {
        var menuOpens = 0
        val documentMimeRequests = mutableListOf<List<String>>()
        val availableController =
            ComposeMediaPickerController(
                isPhotoPickerAvailable = true,
                launchSinglePhotoPicker = {},
                launchMultiplePhotoPicker = {},
                launchDocumentsPicker = { documentMimeRequests += it.toList() },
            )
        val unavailableController =
            ComposeMediaPickerController(
                isPhotoPickerAvailable = false,
                launchSinglePhotoPicker = {},
                launchMultiplePhotoPicker = {},
                launchDocumentsPicker = { documentMimeRequests += it.toList() },
            )

        availableController.handleButtonClick(canMedia = true, remainingCount = 4) { menuOpens++ }
        assertEquals(1, menuOpens)
        assertTrue(documentMimeRequests.isEmpty())

        unavailableController.handleButtonClick(canMedia = true, remainingCount = 4) { menuOpens++ }
        assertEquals(1, menuOpens)
        assertEquals(listOf(listOf("image/*", "video/*")), documentMimeRequests)

        availableController.handleButtonClick(canMedia = false, remainingCount = 4) { menuOpens++ }
        unavailableController.handleButtonClick(canMedia = false, remainingCount = 4) { menuOpens++ }
        unavailableController.handleButtonClick(canMedia = true, remainingCount = 0) { menuOpens++ }
        assertEquals(1, menuOpens)
        assertEquals(1, documentMimeRequests.size)
    }

    @Test
    fun filePickerLaunchesOpenMultipleDocumentsWithImageAndVideoMimeTypesWhenSlotsRemain() {
        val documentMimeRequests = mutableListOf<Array<String>>()
        val controller =
            ComposeMediaPickerController(
                isPhotoPickerAvailable = true,
                launchSinglePhotoPicker = {},
                launchMultiplePhotoPicker = {},
                launchDocumentsPicker = { documentMimeRequests += it },
            )

        controller.launchFilePicker(remainingCount = 0)
        assertTrue(documentMimeRequests.isEmpty())

        controller.launchFilePicker(remainingCount = 1)
        assertEquals(1, documentMimeRequests.size)
        val mimeTypes = documentMimeRequests.single()
        assertArrayEquals(arrayOf("image/*", "video/*"), mimeTypes)

        val intent =
            ActivityResultContracts.OpenMultipleDocuments().createIntent(
                RuntimeEnvironment.getApplication(),
                mimeTypes,
            )
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, intent.action)
        assertTrue(intent.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
        assertArrayEquals(arrayOf("image/*", "video/*"), intent.getStringArrayExtra(Intent.EXTRA_MIME_TYPES))
    }

    @Test
    fun photoPickerClampsLargeRemainingCountToSystemMaxLimitWithoutThrowing() {
        val multipleRequests = mutableListOf<PickVisualMediaRequest>()
        val controller =
            ComposeMediaPickerController(
                isPhotoPickerAvailable = true,
                launchSinglePhotoPicker = {},
                launchMultiplePhotoPicker = { multipleRequests += it },
                launchDocumentsPicker = {},
            )

        controller.launchPhotoPicker(remainingCount = 200)

        val request = multipleRequests.single()
        val intent =
            ActivityResultContracts.PickMultipleVisualMedia().createIntent(
                RuntimeEnvironment.getApplication(),
                request,
            )
        assertEquals(MediaStore.ACTION_PICK_IMAGES, intent.action)
        assertEquals(
            MediaStore.getPickImagesMaxLimit(),
            intent.getIntExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, -1),
        )
    }

    @Test
    fun photoPickerFallsBackToFilePickerWhenPhotoPickerActivityIsMissingAndReportsFilePickerError() {
        val documentMimeRequests = mutableListOf<List<String>>()
        val errors = mutableListOf<Throwable>()
        val fallbackController =
            ComposeMediaPickerController(
                isPhotoPickerAvailable = true,
                launchSinglePhotoPicker = { throw ActivityNotFoundException("No photo picker") },
                launchMultiplePhotoPicker = { throw ActivityNotFoundException("No photo picker") },
                launchDocumentsPicker = { documentMimeRequests += it.toList() },
                onError = { errors += it },
            )

        fallbackController.launchPhotoPicker(remainingCount = 1)
        fallbackController.launchPhotoPicker(remainingCount = 3)

        assertEquals(
            listOf(listOf("image/*", "video/*"), listOf("image/*", "video/*")),
            documentMimeRequests,
        )
        assertTrue(errors.isEmpty())

        val missingBothController =
            ComposeMediaPickerController(
                isPhotoPickerAvailable = true,
                launchSinglePhotoPicker = { throw ActivityNotFoundException("No photo picker") },
                launchMultiplePhotoPicker = { throw ActivityNotFoundException("No photo picker") },
                launchDocumentsPicker = { throw ActivityNotFoundException("No documents UI") },
                onError = { errors += it },
            )

        missingBothController.launchPhotoPicker(remainingCount = 2)

        assertEquals(1, errors.size)
        assertTrue(errors.single() is ActivityNotFoundException)
    }
}

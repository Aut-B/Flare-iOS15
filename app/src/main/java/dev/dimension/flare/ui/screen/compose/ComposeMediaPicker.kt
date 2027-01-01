package dev.dimension.flare.ui.screen.compose

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.PopupProperties
import compose.icons.FontAwesomeIcons
import compose.icons.fontawesomeicons.Solid
import compose.icons.fontawesomeicons.solid.FolderOpen
import compose.icons.fontawesomeicons.solid.Image
import compose.icons.fontawesomeicons.solid.Images
import dev.dimension.flare.R
import dev.dimension.flare.ui.component.FAIcon
import dev.dimension.flare.ui.component.FlareDropdownMenu

private val COMPOSE_MEDIA_MIME_TYPES =
    arrayOf(
        "image/*",
        "video/*",
    )

internal sealed interface ComposePhotoPickerLaunch {
    data object None : ComposePhotoPickerLaunch

    data class Single(
        val request: PickVisualMediaRequest,
    ) : ComposePhotoPickerLaunch

    data class Multiple(
        val request: PickVisualMediaRequest,
    ) : ComposePhotoPickerLaunch
}

internal fun createComposePhotoPickerLaunch(remainingCount: Int): ComposePhotoPickerLaunch =
    when {
        remainingCount <= 0 -> {
            ComposePhotoPickerLaunch.None
        }

        remainingCount == 1 -> {
            ComposePhotoPickerLaunch.Single(
                PickVisualMediaRequest
                    .Builder()
                    .setMediaType(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                    .build(),
            )
        }

        else -> {
            ComposePhotoPickerLaunch.Multiple(
                PickVisualMediaRequest
                    .Builder()
                    .setMediaType(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
                    .setMaxItems(remainingCount)
                    .setOrderedSelection(true)
                    .build(),
            )
        }
    }

@Stable
internal class ComposeMediaPickerController(
    val isPhotoPickerAvailable: Boolean,
    private val launchSinglePhotoPicker: (PickVisualMediaRequest) -> Unit,
    private val launchMultiplePhotoPicker: (PickVisualMediaRequest) -> Unit,
    private val launchDocumentsPicker: (Array<String>) -> Unit,
    private val onError: (Throwable) -> Unit = {},
) {
    fun handleButtonClick(
        canMedia: Boolean,
        remainingCount: Int,
        onOpenMenu: () -> Unit,
    ) {
        if (!canMedia || remainingCount <= 0) return
        if (isPhotoPickerAvailable) {
            onOpenMenu()
        } else {
            launchFilePicker(remainingCount)
        }
    }

    fun launchPhotoPicker(remainingCount: Int) {
        try {
            when (val launch = createComposePhotoPickerLaunch(remainingCount)) {
                ComposePhotoPickerLaunch.None -> Unit
                is ComposePhotoPickerLaunch.Single -> launchSinglePhotoPicker(launch.request)
                is ComposePhotoPickerLaunch.Multiple -> launchMultiplePhotoPicker(launch.request)
            }
        } catch (_: ActivityNotFoundException) {
            launchFilePicker(remainingCount)
        }
    }

    fun launchFilePicker(remainingCount: Int) {
        if (remainingCount <= 0) return
        try {
            launchDocumentsPicker(COMPOSE_MEDIA_MIME_TYPES.copyOf())
        } catch (error: ActivityNotFoundException) {
            onError(error)
        }
    }
}

@Composable
internal fun rememberComposeMediaPickerController(
    onAddMedia: (List<Uri>) -> Unit,
    onError: (Throwable) -> Unit = {},
): ComposeMediaPickerController {
    val context = LocalContext.current
    val currentOnAddMedia by rememberUpdatedState(onAddMedia)
    val currentOnError by rememberUpdatedState(onError)
    val isPhotoPickerAvailable =
        remember(context) {
            ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(context)
        }
    val singlePhotoPickerContract = remember { ActivityResultContracts.PickVisualMedia() }
    val multiPhotoPickerContract = remember { ActivityResultContracts.PickMultipleVisualMedia() }
    val filePickerContract = remember { ActivityResultContracts.OpenMultipleDocuments() }
    val singlePhotoPickerLauncher =
        rememberLauncherForActivityResult(
            contract = singlePhotoPickerContract,
            onResult = { uri ->
                if (uri != null) {
                    currentOnAddMedia(listOf(uri))
                }
            },
        )
    val multiPhotoPickerLauncher =
        rememberLauncherForActivityResult(
            contract = multiPhotoPickerContract,
            onResult = { uris ->
                if (uris.isNotEmpty()) {
                    currentOnAddMedia(uris)
                }
            },
        )
    val filePickerLauncher =
        rememberLauncherForActivityResult(
            contract = filePickerContract,
            onResult = { uris ->
                if (uris.isNotEmpty()) {
                    currentOnAddMedia(uris)
                }
            },
        )
    return remember(
        isPhotoPickerAvailable,
        singlePhotoPickerLauncher,
        multiPhotoPickerLauncher,
        filePickerLauncher,
    ) {
        ComposeMediaPickerController(
            isPhotoPickerAvailable = isPhotoPickerAvailable,
            launchSinglePhotoPicker = singlePhotoPickerLauncher::launch,
            launchMultiplePhotoPicker = multiPhotoPickerLauncher::launch,
            launchDocumentsPicker = filePickerLauncher::launch,
            onError = { currentOnError(it) },
        )
    }
}

@Composable
internal fun ComposeMediaPickerButton(
    enabled: Boolean,
    remainingCount: Int,
    controller: ComposeMediaPickerController,
    modifier: Modifier = Modifier,
) {
    val canPickMedia = enabled && remainingCount > 0
    var showMediaMenu by remember { mutableStateOf(false) }
    LaunchedEffect(canPickMedia) {
        if (!canPickMedia) {
            showMediaMenu = false
        }
    }
    BackHandler(enabled = showMediaMenu && canPickMedia) {
        showMediaMenu = false
    }
    Box(modifier = modifier) {
        IconButton(
            onClick = {
                controller.handleButtonClick(
                    canMedia = canPickMedia,
                    remainingCount = remainingCount,
                    onOpenMenu = { showMediaMenu = true },
                )
            },
            enabled = canPickMedia,
        ) {
            FAIcon(
                imageVector = FontAwesomeIcons.Solid.Image,
                contentDescription = stringResource(id = R.string.compose_add_media),
            )
        }
        if (controller.isPhotoPickerAvailable) {
            FlareDropdownMenu(
                expanded = showMediaMenu && canPickMedia,
                onDismissRequest = {
                    showMediaMenu = false
                },
                properties = PopupProperties(focusable = false),
            ) {
                DropdownMenuItem(
                    onClick = {
                        showMediaMenu = false
                        controller.launchPhotoPicker(remainingCount)
                    },
                    text = {
                        Text(text = stringResource(id = R.string.compose_media_picker_photos_and_videos))
                    },
                    leadingIcon = {
                        FAIcon(
                            imageVector = FontAwesomeIcons.Solid.Images,
                            contentDescription = null,
                        )
                    },
                )
                DropdownMenuItem(
                    onClick = {
                        showMediaMenu = false
                        controller.launchFilePicker(remainingCount)
                    },
                    text = {
                        Text(text = stringResource(id = R.string.compose_media_picker_files))
                    },
                    leadingIcon = {
                        FAIcon(
                            imageVector = FontAwesomeIcons.Solid.FolderOpen,
                            contentDescription = null,
                        )
                    },
                )
            }
        }
    }
}

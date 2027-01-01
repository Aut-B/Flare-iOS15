package dev.dimension.flare.ui.component

import androidx.compose.runtime.Composable
import dev.dimension.flare.ui.model.UiMedia
import dev.dimension.flare.ui.strings.ComposeUiString
import dev.dimension.flare.ui.strings.composeString

@Composable
public fun UiMedia.accessibleDescription(): String =
    description?.takeIf { it.isNotBlank() }
        ?: when (this) {
            is UiMedia.Image,
            is UiMedia.Gif,
            is UiMedia.Ugoira,
            -> composeString(ComposeUiString.media_image_no_alt)

            is UiMedia.Video -> composeString(ComposeUiString.media_video_no_alt)

            is UiMedia.Audio -> composeString(ComposeUiString.media_audio_no_description)
        }

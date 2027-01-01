package dev.dimension.flare.ui.component

import androidx.compose.ui.geometry.Size
import dev.dimension.flare.ui.model.UiMedia
import kotlin.math.abs

private const val FALLBACK_VIDEO_SIZE_BASE = 1000f
private const val SURFACE_ASPECT_RATIO_TOLERANCE = 0.02f

internal class VideoSizeSessionTracker {
    private var currentSessionId: Long = 0L
    private var readySessionId: Long = 0L

    var resolvedSize: Size? = null
        private set

    val isAwaitingBarrier: Boolean
        get() = currentSessionId != readySessionId

    fun isCurrentSession(sessionId: Long): Boolean = sessionId == currentSessionId

    fun beginSession(): Long {
        currentSessionId += 1L
        resolvedSize = null
        return currentSessionId
    }

    fun onSessionBarrierReached(
        sessionId: Long,
        currentPlayerVideoSize: Size?,
    ): Size? {
        if (sessionId != currentSessionId) return resolvedSize
        readySessionId = sessionId
        resolvedSize = currentPlayerVideoSize
        return resolvedSize
    }

    fun onSameSourceAttached(currentPlayerVideoSize: Size?): Size? {
        if (!isAwaitingBarrier && resolvedSize == null && currentPlayerVideoSize != null) {
            resolvedSize = currentPlayerVideoSize
        }
        return resolvedSize
    }

    fun onVideoSizeChanged(videoSize: Size?): Size? {
        if (!isAwaitingBarrier) {
            resolvedSize = videoSize
        }
        return resolvedSize
    }

    fun invalidate() {
        currentSessionId += 1L
        resolvedSize = null
    }
}

internal fun Size.aspectRatioOrNull(): Float? = aspectRatioOf(width, height)

internal fun videoSizeToDp(
    width: Int,
    height: Int,
    pixelWidthHeightRatio: Float,
): Size? {
    if (width <= 0 || height <= 0) return null
    val ratio = pixelWidthHeightRatio.takeIf { it.isFinite() && it > 0f } ?: 1f
    return when {
        ratio < 1f -> Size(width = width * ratio, height = height.toFloat())
        ratio > 1f -> Size(width = width.toFloat(), height = height / ratio)
        else -> Size(width = width.toFloat(), height = height.toFloat())
    }
}

internal fun fallbackVideoSizeDp(
    media: UiMedia,
    explicitAspectRatio: Float?,
): Size? {
    val ratio =
        explicitAspectRatio?.takeIf { it.isFinite() && it > 0f }
            ?: when (media) {
                is UiMedia.Video -> aspectRatioOf(media.width, media.height)
                is UiMedia.Image -> aspectRatioOf(media.width, media.height)
                is UiMedia.Gif -> aspectRatioOf(media.width, media.height)
                is UiMedia.Ugoira -> aspectRatioOf(media.width, media.height)
                is UiMedia.Audio -> null
            }
    return ratio?.let { Size(width = it * FALLBACK_VIDEO_SIZE_BASE, height = FALLBACK_VIDEO_SIZE_BASE) }
}

internal fun shouldRecreateSurfaceForAspectRatio(
    currentAspectRatio: Float?,
    resolvedAspectRatio: Float?,
): Boolean {
    if (resolvedAspectRatio == null || !resolvedAspectRatio.isFinite() || resolvedAspectRatio <= 0f) {
        return false
    }
    if (currentAspectRatio == null || !currentAspectRatio.isFinite() || currentAspectRatio <= 0f) {
        return true
    }
    return abs(resolvedAspectRatio - currentAspectRatio) / currentAspectRatio > SURFACE_ASPECT_RATIO_TOLERANCE
}

private fun aspectRatioOf(
    width: Float,
    height: Float,
): Float? {
    if (!width.isFinite() || !height.isFinite() || width <= 0f || height <= 0f) return null
    return (width / height).takeIf { it.isFinite() && it > 0f }
}

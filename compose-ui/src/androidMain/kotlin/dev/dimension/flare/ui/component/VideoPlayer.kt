@file:kotlin.OptIn(ExperimentalFoundationApi::class)

package dev.dimension.flare.ui.component

import android.app.Activity
import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.view.SurfaceControl
import android.view.SurfaceView
import android.window.SurfaceSyncGroup
import androidx.annotation.OptIn
import androidx.annotation.RequiresApi
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.ui.compose.modifiers.resizeWithContentScale
import androidx.media3.ui.compose.state.rememberPresentationState
import compose.icons.FontAwesomeIcons
import compose.icons.fontawesomeicons.Solid
import compose.icons.fontawesomeicons.solid.CirclePlay
import dev.dimension.flare.ui.model.UiMedia
import dev.dimension.flare.ui.strings.ComposeUiString
import dev.dimension.flare.ui.strings.composeString
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import org.koin.core.annotation.Provided
import org.koin.core.annotation.Single
import java.util.Collections
import java.util.WeakHashMap

private val audioAttributes by lazy {
    AudioAttributes
        .Builder()
        .setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
        .build()
}

@OptIn(UnstableApi::class, ExperimentalFoundationApi::class)
@Composable
public fun VideoPlayer(
    media: UiMedia,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    muted: Boolean = false,
    showControls: Boolean = false,
    keepScreenOn: Boolean = false,
    aspectRatio: Float? = null,
    contentScale: ContentScale = ContentScale.Crop,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    autoPlay: Boolean = true,
    playbackSpeed: Float = 1f,
    remainingTimeContent: @Composable (BoxScope.(Long) -> Unit)? = null,
    loadingPlaceholder: @Composable BoxScope.() -> Unit = {
        if (media.preview != null) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                NetworkImage(
                    model = media.preview,
                    contentScale = contentScale,
                    contentDescription = contentDescription,
                    modifier =
                        Modifier
                            .let {
                                if (aspectRatio != null) {
                                    it.aspectRatio(
                                        aspectRatio,
                                        matchHeightConstraintsFirst = aspectRatio > 1f,
                                    )
                                } else {
                                    it
                                }
                            }.fillMaxSize(),
                )
            }
            LinearProgressIndicator(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter),
            )
        }
    },
    idlePlaceholder: @Composable BoxScope.() -> Unit = {
        if (media.preview != null) {
            Box(
                modifier =
                    Modifier
                        .fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                NetworkImage(
                    model = media.preview,
                    contentScale = contentScale,
                    contentDescription = contentDescription,
                    modifier =
                        Modifier
                            .let {
                                if (aspectRatio != null) {
                                    it.aspectRatio(
                                        aspectRatio,
                                        matchHeightConstraintsFirst = aspectRatio > 1f,
                                    )
                                } else {
                                    it
                                }
                            }.fillMaxSize(),
                )
                MediaVideoBadge(modifier = Modifier.align(Alignment.BottomStart)) {
                    FAIcon(
                        FontAwesomeIcons.Solid.CirclePlay,
                        contentDescription = composeString(ComposeUiString.media_play_video),
                        modifier =
                            Modifier
                                .size(16.dp),
                        tint = Color.White,
                    )
                }
            }
        }
    },
) {
    val uri = media.url
    var started by remember { mutableStateOf(false) }
    var resumed by remember { mutableStateOf(false) }
    val route = rememberMediaProxySnapshot(media)
    val playback = rememberTimelinePlayback()
    val request =
        remember(media, route) {
            VideoRequest(media = media, routeKey = route?.getOrNull()?.key.orEmpty())
        }
    val resolvedBinding = rememberSurfaceBinding(request, playback, muted, playbackSpeed)
    val player = resolvedBinding.player
    val binding = resolvedBinding.binding

    LifecycleResumeEffect(binding) {
        resumed = true
        onPauseOrDispose {
            resumed = false
            binding.surfaceReady(visible = false)
        }
    }
    LifecycleStartEffect(binding) {
        started = true
        onStopOrDispose {
            started = false
            binding.setActive(false)
        }
    }
    Box(
        modifier = modifier.timelineVideoAutoplay(playback, binding, autoPlay && started, request.uri),
    ) {
        if (player == null) {
            idlePlaceholder()
        } else {
            val fallbackSizeDp = remember(media, aspectRatio) { fallbackVideoSizeDp(media, aspectRatio) }
            val fallbackAspectRatio = fallbackSizeDp?.aspectRatioOrNull()
            // Mount the surface while covered: STATE_READY only means the media
            // is prepared, not that this new surface has received its first frame.
            key(binding, player) {
                val resolvedVideoSizeDp = resolvedBinding.resolvedVideoSizeDp()
                val effectiveVideoSizeDp = resolvedVideoSizeDp ?: fallbackSizeDp
                val resolvedAspectRatio = resolvedVideoSizeDp?.aspectRatioOrNull()
                var surfaceGeneration by remember { mutableIntStateOf(0) }
                var surfaceAspectRatio by remember { mutableStateOf(resolvedAspectRatio ?: fallbackAspectRatio) }
                val needsSurfaceRecreation =
                    resolvedAspectRatio != null &&
                        player.playWhenReady &&
                        shouldRecreateSurfaceForAspectRatio(surfaceAspectRatio, resolvedAspectRatio)
                SideEffect {
                    if (needsSurfaceRecreation) {
                        surfaceAspectRatio = resolvedAspectRatio
                        surfaceGeneration++
                    }
                }
                key(surfaceGeneration) {
                    val presentation = rememberPresentationState(player)
                    val coverSurface = presentation.coverSurface || needsSurfaceRecreation
                    LaunchedEffect(coverSurface, resumed) {
                        if (!coverSurface) binding.surfaceReady(visible = resumed)
                    }
                    val playerModifier =
                        Modifier
                            .clipToBounds()
                            .semantics { contentDescription?.let { this.contentDescription = it } }
                            .resizeWithContentScale(contentScale = contentScale, sourceSizeDp = effectiveVideoSizeDp)
                            .let { if (onClick != null) it.combinedClickable(onClick = onClick, onLongClick = onLongClick) else it }
                            .let { if (keepScreenOn) it.keepScreenOn() else it }
                            .let { if (aspectRatio != null && effectiveVideoSizeDp == null) it.aspectRatio(aspectRatio) else it }
                    VideoSurfaceView(player = player, modifier = playerModifier)
                    if (coverSurface) {
                        Box(Modifier.fillMaxSize()) { loadingPlaceholder() }
                    } else if (remainingTimeContent != null) {
                        VideoCountdown(player, remainingTimeContent)
                    }
                }
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun VideoSurfaceView(
    player: Player,
    modifier: Modifier = Modifier,
) {
    var surfaceView by remember { mutableStateOf<SyncSurfaceView?>(null) }
    AndroidView(
        factory = { SyncSurfaceView(it) },
        modifier = modifier,
        update = { surfaceView = it },
    )
    surfaceView?.let { view ->
        DisposableEffect(player, view) {
            val listener =
                object : Player.Listener {
                    override fun onSurfaceSizeChanged(
                        width: Int,
                        height: Int,
                    ) {
                        if (width > 0 && height > 0) {
                            view.scheduleSurfaceSync()
                        }
                    }
                }
            player.addListener(listener)
            if (player.isCommandAvailable(Player.COMMAND_SET_VIDEO_SURFACE)) {
                player.setVideoSurfaceView(view)
            }
            onDispose {
                player.removeListener(listener)
                if (player.isCommandAvailable(Player.COMMAND_SET_VIDEO_SURFACE)) {
                    player.clearVideoSurfaceView(view)
                }
            }
        }
    }
}

private class SyncSurfaceView(
    context: Context,
) : SurfaceView(context) {
    private val syncHelper =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            SurfaceSyncHelper()
        } else {
            null
        }
    private var syncScheduled = false
    private val syncRunnable =
        Runnable {
            syncScheduled = false
            if (isAttachedToWindow && isShown && width > 0 && height > 0 && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                syncHelper?.sync(this)
            }
        }

    fun scheduleSurfaceSync() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE || !isAttachedToWindow || syncScheduled) return
        syncScheduled = true
        post(syncRunnable)
    }

    override fun onSizeChanged(
        w: Int,
        h: Int,
        oldw: Int,
        oldh: Int,
    ) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (oldw > 0 && oldh > 0 && w > 0 && h > 0 && (w != oldw || h != oldh)) {
            scheduleSurfaceSync()
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            syncHelper?.markReady()
        }
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (!isVisible && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            removeCallbacks(syncRunnable)
            syncScheduled = false
            syncHelper?.markReady()
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(syncRunnable)
        syncScheduled = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            syncHelper?.markReady()
        }
        super.onDetachedFromWindow()
    }
}

@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
private class SurfaceSyncHelper {
    private var syncGroup: SurfaceSyncGroup? = null

    fun sync(surfaceView: SurfaceView) {
        if (Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) return
        val rootSurfaceControl = surfaceView.rootSurfaceControl ?: return
        markReady()
        val newGroup = SurfaceSyncGroup("flare-video-surface-sync")
        if (newGroup.add(rootSurfaceControl) {}) {
            syncGroup = newGroup
            surfaceView.invalidate()
            rootSurfaceControl.applyTransactionOnDraw(SurfaceControl.Transaction())
        } else {
            newGroup.markSyncReady()
        }
    }

    fun markReady() {
        syncGroup?.markSyncReady()
        syncGroup = null
    }
}

private fun VideoSize.toSizeDpOrNull(): Size? =
    takeUnless { it == VideoSize.UNKNOWN }
        ?.let { videoSizeToDp(it.width, it.height, it.pixelWidthHeightRatio) }

private data class SurfaceBinding(
    val player: ExoPlayer?,
    val binding: SurfaceBindingManager.Binding,
    val resolvedVideoSizeDp: () -> Size?,
)

@Composable
private fun rememberSurfaceBinding(
    request: VideoRequest,
    playback: TimelinePlaybackCoordinator,
    muted: Boolean,
    playbackSpeed: Float,
): SurfaceBinding {
    val manager: SurfaceBindingManager = koinInject()
    var player by remember(request, manager, playback, muted) { mutableStateOf<ExoPlayer?>(null) }
    val binding =
        remember(request, manager, playback, muted) {
            manager.register(request, playback, muted) { player = it }.apply { setPlaybackSpeed(playbackSpeed) }
        }
    SideEffect { binding.setPlaybackSpeed(playbackSpeed) }
    DisposableEffect(binding, playback) {
        playback.register(binding, binding::setActive)
        onDispose {
            playback.remove(binding)
            binding.dispose()
        }
    }
    return SurfaceBinding(
        player = player,
        binding = binding,
        resolvedVideoSizeDp = { manager.videoSizeDpFor(request) },
    )
}

internal data class VideoRequest(
    val media: UiMedia,
    val routeKey: String,
) {
    val uri: String get() = media.url
}

@Stable
@Single
public class SurfaceBindingManager(
    @Provided private val context: Context,
    private val media3VideoCacheManager: Media3VideoCacheManager,
) {
    private val videoSizeTracker = VideoSizeSessionTracker()
    private var activeVideoSizeDp: Size? by mutableStateOf(null)
    private val playerDelegate =
        lazy {
            ExoPlayer
                .Builder(context.applicationContext)
                .build()
                .apply {
                    repeatMode = Player.REPEAT_MODE_ALL
                    volume = 0f
                    addListener(
                        object : Player.Listener {
                            override fun onVideoSizeChanged(videoSize: VideoSize) {
                                activeVideoSizeDp = videoSizeTracker.onVideoSizeChanged(videoSize.toSizeDpOrNull())
                            }
                        },
                    )
                }
        }
    public val player: ExoPlayer by playerDelegate
    private var activeBinding: Binding? by mutableStateOf(null)
    private var activeRequest: VideoRequest? by mutableStateOf(null)
    private var requestOwner: TimelinePlaybackCoordinator? = null
    private val scope = MainScope()
    private var retentionJob: Job? = null
    private var handoffJob: Job? = null
    private var transferring = false
    private var foreground = true
    private val suspendedPlaybacks = Collections.newSetFromMap(WeakHashMap<TimelinePlaybackCoordinator, Boolean>())
    private val startedActivities = Collections.newSetFromMap(WeakHashMap<Activity, Boolean>())

    public fun playerFor(media: UiMedia): ExoPlayer? = if (activeBinding != null && activeRequest?.media == media) player else null

    internal fun videoSizeDpFor(request: VideoRequest): Size? = if (activeRequest == request) activeVideoSizeDp else null

    public interface Binding {
        public fun setPlaybackSpeed(speed: Float)

        public fun setActive(active: Boolean)

        public fun dispose()

        public fun surfaceReady(visible: Boolean)
    }

    internal fun register(
        request: VideoRequest,
        playback: TimelinePlaybackCoordinator,
        muted: Boolean,
        callback: (ExoPlayer?) -> Unit,
    ): Binding {
        playback.onClose(this) { release(playback) }
        return object : Binding {
            private var playbackSpeed = 1f

            override fun setPlaybackSpeed(speed: Float) {
                playbackSpeed = speed
                if (activeBinding === this) applyPlaybackSpeed()
            }

            private fun applyPlaybackSpeed() {
                // shortcut: disable audio above Media3's speed limit until its sink supports higher rates.
                val disableAudio = playbackSpeed > DefaultAudioSink.MAX_PLAYBACK_SPEED
                if (player.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_AUDIO) != disableAudio) {
                    player.trackSelectionParameters =
                        player.trackSelectionParameters
                            .buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, disableAudio)
                            .build()
                }
                player.setPlaybackSpeed(playbackSpeed)
            }

            override fun setActive(active: Boolean) {
                if (active) {
                    if (!foreground) {
                        suspendedPlaybacks.add(playback)
                        playback.setSuspended(true)
                        return
                    }
                    if (activeBinding === this) return
                    transferring = activeRequest == request
                    activeBinding?.setActive(false)
                    transferring = false
                    retentionJob?.cancel()
                    handoffJob?.cancel()
                    activeBinding = this
                    requestOwner = playback
                    if (activeRequest != request || player.playerError != null) {
                        player.clearVideoSurface()
                        val sessionId = videoSizeTracker.beginSession()
                        activeVideoSizeDp = null
                        val source =
                            media3VideoCacheManager
                                .mediaSourceFactory(request.media)
                                .createMediaSource(MediaItem.fromUri(request.uri))
                        player.setMediaSource(source)
                        dispatchSessionBarrier(player, sessionId)
                        player.seekTo((playback.position(request.uri) * 1000).toLong())
                        player.prepare()
                        activeRequest = request
                    } else {
                        activeVideoSizeDp = videoSizeTracker.onSameSourceAttached(player.videoSize.toSizeDpOrNull())
                    }
                    applyPlaybackSpeed()
                    player.volume = 0f
                    player.setAudioAttributes(audioAttributes, false)
                    player.play()
                    callback(player)
                } else if (activeBinding === this) {
                    if (player.playbackState != Player.STATE_IDLE && player.playerError == null) {
                        playback.savePosition(request.uri, player.currentPosition / 1000.0)
                    }
                    player.volume = 0f
                    if (!transferring && playback.handoffUri != request.uri) {
                        player.pause()
                    } else {
                        handoffJob?.cancel()
                        handoffJob =
                            scope.launch {
                                delay(500)
                                if (activeBinding == null) player.pause()
                            }
                    }
                    activeBinding = null
                    callback(null)
                    retentionJob?.cancel()
                    retentionJob =
                        scope.launch {
                            delay(5000)
                            clearIdleBuffer()
                        }
                }
            }

            override fun surfaceReady(visible: Boolean) {
                if (activeBinding !== this) return
                player.volume = if (muted || !visible) 0f else 1f
                player.setAudioAttributes(audioAttributes, !muted && visible)
            }

            override fun dispose() = setActive(false)
        }
    }

    private val memoryCallbacks =
        object : ComponentCallbacks2 {
            override fun onConfigurationChanged(newConfig: Configuration) = Unit

            @Suppress("OVERRIDE_DEPRECATION")
            override fun onLowMemory() = clearIdleBuffer()

            override fun onTrimMemory(level: Int) {
                if (level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) setForeground(false) else clearIdleBuffer()
            }
        }
    private val activityCallbacks =
        object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStopped(activity: Activity) {
                startedActivities.remove(activity)
                if (startedActivities.isEmpty() && !activity.isChangingConfigurations) setForeground(false)
            }

            override fun onActivityCreated(
                activity: Activity,
                savedInstanceState: Bundle?,
            ) = Unit

            override fun onActivityStarted(activity: Activity) {
                startedActivities.add(activity)
            }

            override fun onActivityResumed(activity: Activity) {
                startedActivities.add(activity)
                setForeground(true)
            }

            override fun onActivityPaused(activity: Activity) = Unit

            override fun onActivitySaveInstanceState(
                activity: Activity,
                outState: Bundle,
            ) = Unit

            override fun onActivityDestroyed(activity: Activity) = Unit
        }

    init {
        context.applicationContext.registerComponentCallbacks(memoryCallbacks)
        (context.applicationContext as? Application)?.registerActivityLifecycleCallbacks(activityCallbacks)
    }

    private fun setForeground(value: Boolean) {
        if (foreground == value) return
        foreground = value
        if (value) {
            // Weak keys can disappear after toList() reads size == 1.
            val playbacks = suspendedPlaybacks.toMutableList()
            suspendedPlaybacks.clear()
            playbacks.forEach { it.setSuspended(false) }
        } else {
            requestOwner?.let {
                suspendedPlaybacks.add(it)
                it.setSuspended(true)
            }
            activeBinding?.setActive(false)
            clearIdleBuffer()
        }
    }

    @OptIn(UnstableApi::class)
    private fun dispatchSessionBarrier(
        player: ExoPlayer,
        sessionId: Long,
    ) {
        val handler = Handler(player.applicationLooper)
        player
            .createMessage { _, _ ->
                handler.post {
                    if (videoSizeTracker.isCurrentSession(sessionId)) {
                        activeVideoSizeDp =
                            videoSizeTracker.onSessionBarrierReached(
                                sessionId = sessionId,
                                currentPlayerVideoSize = player.videoSize.toSizeDpOrNull(),
                            )
                    }
                }
            }.setLooper(player.playbackLooper)
            .send()
    }

    internal fun close() {
        retentionJob?.cancel()
        handoffJob?.cancel()
        videoSizeTracker.invalidate()
        activeVideoSizeDp = null
        context.applicationContext.unregisterComponentCallbacks(memoryCallbacks)
        (context.applicationContext as? Application)?.unregisterActivityLifecycleCallbacks(activityCallbacks)
        if (playerDelegate.isInitialized()) player.release()
    }

    internal fun release(playback: TimelinePlaybackCoordinator) {
        if (requestOwner !== playback) return
        activeBinding?.setActive(false)
        handoffJob?.cancel()
        handoffJob = null
        if (activeBinding == null && playerDelegate.isInitialized()) player.pause()
    }

    private fun clearIdleBuffer() {
        if (activeBinding != null) return
        retentionJob?.cancel()
        retentionJob = null
        handoffJob?.cancel()
        handoffJob = null
        activeRequest = null
        requestOwner = null
        videoSizeTracker.invalidate()
        activeVideoSizeDp = null
        if (playerDelegate.isInitialized()) {
            player.stop()
            player.clearMediaItems()
        }
    }
}

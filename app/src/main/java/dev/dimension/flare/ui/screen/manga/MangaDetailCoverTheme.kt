package dev.dimension.flare.ui.screen.manga

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import coil3.SingletonImageLoader
import coil3.request.CachePolicy
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.size.Size
import coil3.toBitmap
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import com.materialkolor.quantize.QuantizerCelebi
import com.materialkolor.rememberDynamicColorScheme
import com.materialkolor.score.Score
import dev.dimension.flare.ui.component.LocalGlobalAppearance
import dev.dimension.flare.ui.component.rememberMediaImageRequest
import dev.dimension.flare.ui.model.UiMedia
import dev.dimension.flare.ui.theme.isLight
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val COVER_QUANTIZE_SIZE_PX = 64
private const val COVER_QUANTIZE_MAX_COLORS = 128
private const val COVER_THEME_ANIMATION_MS = 360
private const val COVER_OPAQUE_ALPHA_THRESHOLD = 0x80
private const val COVER_NO_CHROMATIC_SEED_SENTINEL = 0

private val ProcessCoverSeedCache = MangaCoverSeedCache(maxEntries = 32)

internal class MangaCoverSeedCache(
    private val maxEntries: Int = 32,
) {
    private val lock = Any()
    private val entries =
        object : LinkedHashMap<String, Color>(maxEntries + 1, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Color>?): Boolean = size > maxEntries
        }

    operator fun get(key: String): Color? =
        synchronized(lock) {
            entries[key]
        }

    fun put(
        key: String,
        color: Color,
    ) {
        synchronized(lock) {
            entries[key] = color
        }
    }
}

internal fun extractCoverSeedColor(pixels: IntArray): Color? {
    if (pixels.isEmpty()) return null
    val opaquePixels =
        IntArray(pixels.size).let { buffer ->
            var count = 0
            for (pixel in pixels) {
                if ((pixel ushr 24) >= COVER_OPAQUE_ALPHA_THRESHOLD) {
                    buffer[count++] = pixel
                }
            }
            if (count == 0) return null
            if (count == pixels.size) buffer else buffer.copyOf(count)
        }
    val quantized = QuantizerCelebi.quantize(opaquePixels, COVER_QUANTIZE_MAX_COLORS)
    if (quantized.isEmpty()) return null
    val scored = Score.score(quantized, 1, COVER_NO_CHROMATIC_SEED_SENTINEL, true)
    return scored.firstOrNull()?.takeIf { it != COVER_NO_CHROMATIC_SEED_SENTINEL }?.let { Color(it) }
}

internal fun resolveMangaCoverColorScheme(
    generated: ColorScheme,
    ambient: ColorScheme,
    isDark: Boolean,
    pureColorMode: Boolean,
): ColorScheme =
    if (pureColorMode) {
        ambient.copy(
            primary = generated.primary,
            onPrimary = generated.onPrimary,
            primaryContainer = generated.primaryContainer,
            onPrimaryContainer = generated.onPrimaryContainer,
            inversePrimary = generated.inversePrimary,
            secondary = generated.secondary,
            onSecondary = generated.onSecondary,
            secondaryContainer = generated.secondaryContainer,
            onSecondaryContainer = generated.onSecondaryContainer,
            tertiary = generated.tertiary,
            onTertiary = generated.onTertiary,
            tertiaryContainer = generated.tertiaryContainer,
            onTertiaryContainer = generated.onTertiaryContainer,
        )
    } else if (isDark) {
        generated.copy(
            background = generated.surfaceContainerLowest,
            surface = generated.surfaceContainer,
        )
    } else {
        generated.copy(
            background = generated.surfaceContainer,
            surface = generated.surfaceContainerLowest,
            surfaceContainerHigh = generated.surfaceContainerLowest,
            surfaceContainerHighest = generated.surfaceContainerHigh,
        )
    }

@Composable
internal fun MangaDetailCoverTheme(
    cover: UiMedia?,
    content: @Composable () -> Unit,
) {
    val ambient = MaterialTheme.colorScheme
    val isDark = !ambient.isLight()
    val pureColorMode = LocalGlobalAppearance.current.pureColorMode
    val context = LocalContext.current
    val baseRequest = rememberMediaImageRequest(cover, crossfade = false)
    val coverKey = cover?.url?.takeIf { it.isNotBlank() }

    var cachedSeed by remember(coverKey) {
        mutableStateOf(coverKey?.let { ProcessCoverSeedCache[it] })
    }

    LaunchedEffect(coverKey, baseRequest) {
        if (cover == null || coverKey == null) {
            cachedSeed = null
            return@LaunchedEffect
        }
        val cached = ProcessCoverSeedCache[coverKey]
        if (cached != null) {
            cachedSeed = cached
            return@LaunchedEffect
        }
        val extracted =
            try {
                val request =
                    baseRequest
                        .newBuilder()
                        .size(Size(COVER_QUANTIZE_SIZE_PX, COVER_QUANTIZE_SIZE_PX))
                        .allowHardware(false)
                        .memoryCachePolicy(CachePolicy.DISABLED)
                        .build()
                val result = SingletonImageLoader.get(context).execute(request)
                if (result is SuccessResult) {
                    withContext(Dispatchers.Default) {
                        val bitmap = result.image.toBitmap()
                        val width = bitmap.width
                        val height = bitmap.height
                        if (width <= 0 || height <= 0) {
                            null
                        } else {
                            val pixels = IntArray(width * height)
                            bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
                            extractCoverSeedColor(pixels = pixels) ?: Color.Unspecified
                        }
                    }
                } else {
                    null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                null
            }
        if (extracted != null) {
            ProcessCoverSeedCache.put(coverKey, extracted)
            cachedSeed = extracted
        }
    }

    val activeSeedColor = cachedSeed?.takeIf { it != Color.Unspecified }
    val targetColorScheme =
        if (activeSeedColor != null) {
            val generated =
                rememberDynamicColorScheme(
                    seedColor = activeSeedColor,
                    isDark = isDark,
                    isAmoled = pureColorMode,
                    style = PaletteStyle.Content,
                    specVersion = ColorSpec.SpecVersion.SPEC_2025,
                )
            remember(generated, ambient, isDark, pureColorMode) {
                resolveMangaCoverColorScheme(
                    generated = generated,
                    ambient = ambient,
                    isDark = isDark,
                    pureColorMode = pureColorMode,
                )
            }
        } else {
            ambient
        }

    val animatedColorScheme = animateMangaColorScheme(target = targetColorScheme)
    MaterialExpressiveTheme(
        colorScheme = animatedColorScheme,
        typography = MaterialTheme.typography,
        content = content,
    )
}

@Composable
private fun animateMangaColorScheme(target: ColorScheme): ColorScheme {
    val spec = remember { tween<Color>(durationMillis = COVER_THEME_ANIMATION_MS) }
    val primary by animateColorAsState(target.primary, spec, label = "manga_primary")
    val onPrimary by animateColorAsState(target.onPrimary, spec, label = "manga_onPrimary")
    val primaryContainer by animateColorAsState(target.primaryContainer, spec, label = "manga_primaryContainer")
    val onPrimaryContainer by animateColorAsState(target.onPrimaryContainer, spec, label = "manga_onPrimaryContainer")
    val inversePrimary by animateColorAsState(target.inversePrimary, spec, label = "manga_inversePrimary")
    val secondary by animateColorAsState(target.secondary, spec, label = "manga_secondary")
    val onSecondary by animateColorAsState(target.onSecondary, spec, label = "manga_onSecondary")
    val secondaryContainer by animateColorAsState(target.secondaryContainer, spec, label = "manga_secondaryContainer")
    val onSecondaryContainer by animateColorAsState(
        target.onSecondaryContainer,
        spec,
        label = "manga_onSecondaryContainer",
    )
    val tertiary by animateColorAsState(target.tertiary, spec, label = "manga_tertiary")
    val onTertiary by animateColorAsState(target.onTertiary, spec, label = "manga_onTertiary")
    val tertiaryContainer by animateColorAsState(target.tertiaryContainer, spec, label = "manga_tertiaryContainer")
    val onTertiaryContainer by animateColorAsState(
        target.onTertiaryContainer,
        spec,
        label = "manga_onTertiaryContainer",
    )
    val background by animateColorAsState(target.background, spec, label = "manga_background")
    val onBackground by animateColorAsState(target.onBackground, spec, label = "manga_onBackground")
    val surface by animateColorAsState(target.surface, spec, label = "manga_surface")
    val onSurface by animateColorAsState(target.onSurface, spec, label = "manga_onSurface")
    val surfaceVariant by animateColorAsState(target.surfaceVariant, spec, label = "manga_surfaceVariant")
    val onSurfaceVariant by animateColorAsState(target.onSurfaceVariant, spec, label = "manga_onSurfaceVariant")
    val outline by animateColorAsState(target.outline, spec, label = "manga_outline")
    val outlineVariant by animateColorAsState(target.outlineVariant, spec, label = "manga_outlineVariant")
    val surfaceContainerLowest by animateColorAsState(
        target.surfaceContainerLowest,
        spec,
        label = "manga_surfaceContainerLowest",
    )
    val surfaceContainerLow by animateColorAsState(
        target.surfaceContainerLow,
        spec,
        label = "manga_surfaceContainerLow",
    )
    val surfaceContainer by animateColorAsState(target.surfaceContainer, spec, label = "manga_surfaceContainer")
    val surfaceContainerHigh by animateColorAsState(
        target.surfaceContainerHigh,
        spec,
        label = "manga_surfaceContainerHigh",
    )
    val surfaceContainerHighest by animateColorAsState(
        target.surfaceContainerHighest,
        spec,
        label = "manga_surfaceContainerHighest",
    )
    return target.copy(
        primary = primary,
        onPrimary = onPrimary,
        primaryContainer = primaryContainer,
        onPrimaryContainer = onPrimaryContainer,
        inversePrimary = inversePrimary,
        secondary = secondary,
        onSecondary = onSecondary,
        secondaryContainer = secondaryContainer,
        onSecondaryContainer = onSecondaryContainer,
        tertiary = tertiary,
        onTertiary = onTertiary,
        tertiaryContainer = tertiaryContainer,
        onTertiaryContainer = onTertiaryContainer,
        background = background,
        onBackground = onBackground,
        surface = surface,
        onSurface = onSurface,
        surfaceVariant = surfaceVariant,
        onSurfaceVariant = onSurfaceVariant,
        outline = outline,
        outlineVariant = outlineVariant,
        surfaceContainerLowest = surfaceContainerLowest,
        surfaceContainerLow = surfaceContainerLow,
        surfaceContainer = surfaceContainer,
        surfaceContainerHigh = surfaceContainerHigh,
        surfaceContainerHighest = surfaceContainerHighest,
    )
}

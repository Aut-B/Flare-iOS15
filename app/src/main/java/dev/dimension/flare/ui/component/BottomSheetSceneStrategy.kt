package dev.dimension.flare.ui.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.scene.OverlayScene
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SceneStrategy
import androidx.navigation3.scene.SceneStrategyScope
import dev.dimension.flare.ui.component.platform.LocalWindowSizeClass
import dev.dimension.flare.ui.component.platform.WindowSizeClass
import kotlinx.coroutines.launch

internal val LocalBottomSheetExpandRequest: ProvidableCompositionLocal<() -> Unit> =
    compositionLocalOf { {} }

@OptIn(ExperimentalMaterial3Api::class)
private class BottomSheetScene<T : Any>(
    override val key: Any,
    override val previousEntries: List<NavEntry<T>>,
    override val overlaidEntries: List<NavEntry<T>>,
    private val properties: BottomSheetProperties,
    private val entry: NavEntry<T>,
    private val onBack: () -> Unit,
) : OverlayScene<T> {
    override val entries: List<NavEntry<T>> = listOf(entry)
    private var activeSheetState: SheetState? = null

    override val content: @Composable (() -> Unit) = {
        val useDialog =
            properties.adaptiveDialog && LocalWindowSizeClass.current != WindowSizeClass.Compact
        if (useDialog) {
            Dialog(
                onDismissRequest = { onBack() },
                properties = properties.dialogProperties,
            ) {
                Box(modifier = Modifier.padding(24.dp).imePadding()) {
                    entry.Content()
                }
            }
        } else {
            val scope = rememberCoroutineScope()
            val sheetState =
                rememberBottomSheetState(
                    initialValue = SheetValue.Hidden,
                    enabledValues =
                        if (properties.expandFully) {
                            setOf(SheetValue.Hidden, SheetValue.Expanded)
                        } else {
                            setOf(SheetValue.Hidden, SheetValue.PartiallyExpanded, SheetValue.Expanded)
                        },
                )
            DisposableEffect(sheetState) {
                activeSheetState = sheetState
                onDispose {
                    if (activeSheetState === sheetState) {
                        activeSheetState = null
                    }
                }
            }
            ModalBottomSheet(
                onDismissRequest = { onBack() },
                properties = properties.properties,
                sheetState = sheetState,
                contentWindowInsets = {
                    if (properties.adaptiveDialog) {
                        BottomSheetDefaults.modalWindowInsets.only(WindowInsetsSides.Top)
                    } else {
                        BottomSheetDefaults.modalWindowInsets
                    }
                },
            ) {
                CompositionLocalProvider(
                    LocalBottomSheetExpandRequest provides {
                        scope.launch { sheetState.expand() }
                    },
                ) {
                    entry.Content()
                }
            }
        }
    }

    override suspend fun onRemove() {
        activeSheetState?.hide()
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || this::class != other::class) return false

        other as BottomSheetScene<*>

        // Compare by contentKey values rather than NavEntry object identity (content ===).
        // NavEntry wrappers are recreated with new closure instances on every recomposition
        // (the lambda is passed to a constructor, not a @Composable function, so it is never
        // a stable ComposableLambda). Using object identity would cause false inequality,
        // causing LaunchedEffect(overlayScenes) to add a new scene on every recomposition
        // while the old one is still animating → duplicate ModalBottomSheet dialogs sharing
        // the same SaveableStateProvider key → crash.
        return key == other.key &&
            previousEntries.map { it.contentKey } == other.previousEntries.map { it.contentKey } &&
            overlaidEntries.map { it.contentKey } == other.overlaidEntries.map { it.contentKey } &&
            entry.contentKey == other.entry.contentKey
    }

    override fun hashCode(): Int =
        key.hashCode() * 31 +
            previousEntries.map { it.contentKey }.hashCode() * 31 +
            overlaidEntries.map { it.contentKey }.hashCode() * 31 +
            entry.contentKey.hashCode()
}

@OptIn(ExperimentalMaterial3Api::class)
internal class BottomSheetSceneStrategy<T : Any> : SceneStrategy<T> {
    override fun SceneStrategyScope<T>.calculateScene(entries: List<NavEntry<T>>): Scene<T>? {
        val lastEntry = entries.lastOrNull()
        val properties = lastEntry?.metadata?.get(BOTTOMSHEET_KEY) as? BottomSheetProperties
        return properties?.let { properties ->
            BottomSheetScene(
                key = lastEntry.contentKey,
                previousEntries = entries.dropLast(1),
                overlaidEntries = entries.dropLast(1),
                entry = lastEntry,
                properties = properties,
                onBack = onBack,
            )
        }
    }

    companion object {
        private const val BOTTOMSHEET_KEY = "bottom_sheet"

        internal fun isBottomSheetEntry(entry: NavEntry<*>): Boolean = entry.metadata[BOTTOMSHEET_KEY] is BottomSheetProperties

        fun bottomSheet(
            properties: ModalBottomSheetProperties = ModalBottomSheetProperties(),
            expandFully: Boolean = false,
            adaptiveDialog: Boolean = false,
            dialogProperties: DialogProperties = DialogProperties(usePlatformDefaultWidth = false),
        ): Map<String, Any> =
            mapOf(
                BOTTOMSHEET_KEY to
                    BottomSheetProperties(
                        properties = properties,
                        expandFully = expandFully,
                        adaptiveDialog = adaptiveDialog,
                        dialogProperties = dialogProperties,
                    ),
            )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
private data class BottomSheetProperties(
    val properties: ModalBottomSheetProperties,
    val expandFully: Boolean,
    val adaptiveDialog: Boolean,
    val dialogProperties: DialogProperties,
)

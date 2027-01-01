package dev.dimension.flare.ui.presenter

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import dev.dimension.flare.data.model.tab.SYSTEM_HOME_MIXED_TIMELINE_ID
import dev.dimension.flare.data.model.tab.TimelineResolver
import dev.dimension.flare.data.model.tab.UiTimelineTabItem
import dev.dimension.flare.data.repository.SettingsRepository
import dev.dimension.flare.data.repository.hasActiveSystemHomeMixedTimeline
import dev.dimension.flare.data.repository.normalizeSystemHomeMixedTimeline
import dev.dimension.flare.di.koinInject
import dev.dimension.flare.ui.model.UiState
import dev.dimension.flare.ui.model.collectAsUiState
import dev.dimension.flare.ui.model.map
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

public class PinTabs<T> internal constructor(
    private val pinnedIds: Set<String>,
    private val itemId: (T) -> String,
) {
    public fun contains(item: T): Boolean = itemId(item) in pinnedIds
}

public abstract class PinTabsPresenter<T> : PresenterBase<PinTabsPresenter.State<T>>() {
    private val settingsRepository by koinInject<SettingsRepository>()
    private val timelineResolver by koinInject<TimelineResolver>()
    private val appScope: CoroutineScope by koinInject()

    public interface State<T> {
        public val pins: UiState<PinTabs<T>>

        public fun pinTab(item: T)

        public fun pinTabs(items: List<T>)

        public fun unpinTab(item: T)

        public fun updatePins(
            pin: List<T>,
            unpin: List<T>,
        )

        public fun timelineTabItem(item: T): UiTimelineTabItem
    }

    @Composable
    override fun body(): State<T> {
        val tabSettings by settingsRepository.tabSettingsV2.collectAsUiState()
        val pins =
            tabSettings.map {
                PinTabs(
                    pinnedIds = it.homeSlots.mapTo(mutableSetOf()) { slot -> slot.id },
                    itemId = ::getTimelineTabItemId,
                )
            }

        return object : State<T> {
            override val pins = pins

            override fun pinTab(item: T) {
                updatePins(pin = listOf(item), unpin = emptyList())
            }

            override fun pinTabs(items: List<T>) {
                updatePins(pin = items, unpin = emptyList())
            }

            override fun unpinTab(item: T) {
                updatePins(pin = emptyList(), unpin = listOf(item))
            }

            override fun updatePins(
                pin: List<T>,
                unpin: List<T>,
            ) {
                if (pin.isEmpty() && unpin.isEmpty()) return
                appScope.launch {
                    settingsRepository.updateTabSettingsV2 {
                        val hadActiveSystemHome = homeSlots.hasActiveSystemHomeMixedTimeline()
                        val pinItems = pin.map { getTimelineTabItem(it) }.distinctBy { it.id }
                        val pinIds = pinItems.mapTo(mutableSetOf()) { it.id }
                        val unpinIds = unpin.mapTo(mutableSetOf()) { getTimelineTabItemId(it) } - pinIds

                        val remainingWithoutUnpinned = homeSlots.filterNot { it.id in unpinIds }
                        val removedAny = remainingWithoutUnpinned.size != homeSlots.size
                        val remainingIds = remainingWithoutUnpinned.mapTo(mutableSetOf()) { it.id }
                        val newSlots =
                            pinItems
                                .filter { it.id !in remainingIds }
                                .map { timelineResolver.toSlot(it) }

                        if (!removedAny && newSlots.isEmpty()) {
                            return@updateTabSettingsV2 this
                        }

                        val updatedRawSlots =
                            if (unpinIds.size == 1 && newSlots.size == 1) {
                                val replacedId = unpinIds.single()
                                val replacement = newSlots.single()
                                if (homeSlots.any { it.id == replacedId }) {
                                    homeSlots.map { slot ->
                                        if (slot.id == replacedId) replacement else slot
                                    }
                                } else {
                                    remainingWithoutUnpinned + newSlots
                                }
                            } else {
                                remainingWithoutUnpinned + newSlots
                            }

                        val updatedSlots =
                            updatedRawSlots.normalizeSystemHomeMixedTimeline(
                                enabled = hadActiveSystemHome && SYSTEM_HOME_MIXED_TIMELINE_ID !in unpinIds,
                            )
                        if (updatedSlots == homeSlots) {
                            return@updateTabSettingsV2 this
                        }
                        copy(homeSlots = updatedSlots)
                    }
                }
            }

            override fun timelineTabItem(item: T): UiTimelineTabItem = getTimelineTabItem(item)
        }
    }

    protected abstract fun getTimelineTabItem(item: T): UiTimelineTabItem

    protected open fun getTimelineTabItemId(item: T): String = getTimelineTabItem(item).id
}

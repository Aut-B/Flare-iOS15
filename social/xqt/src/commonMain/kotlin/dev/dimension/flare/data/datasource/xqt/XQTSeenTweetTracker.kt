@file:OptIn(kotlin.concurrent.atomics.ExperimentalAtomicApi::class)

package dev.dimension.flare.data.datasource.xqt

import dev.dimension.flare.data.platform.XQT_PLATFORM_ID
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.asTimelinePostItem
import kotlin.concurrent.atomics.AtomicReference
import kotlin.time.Clock

internal class XQTSeenTweetTracker(
    accountKey: MicroBlogKey,
    private val maxRequestIds: Int = DEFAULT_MAX_REQUEST_IDS,
    private val maxStoredIds: Int = DEFAULT_MAX_STORED_IDS,
    private val recentlySentTtlMs: Long = DEFAULT_RECENTLY_SENT_TTL_MS,
    private val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val expectedAccountType = AccountType.Specific(accountKey)
    private val state = AtomicReference(State())

    private data class State(
        val pending: List<String> = emptyList(),
        val recentlySent: Map<String, Long> = emptyMap(),
    )

    fun recordAccessed(item: UiTimelineV2) {
        val postItem = item.asTimelinePostItem() ?: return
        if (postItem.presentation.notificationKey != null) return
        if (postItem.accountType != expectedAccountType || postItem.post.platformId != XQT_PLATFORM_ID) return
        val ids = extractSeenTweetIds(postItem)
        if (ids.isEmpty()) return

        while (true) {
            val current = state.load()
            val now = nowMs()
            val pendingSet = current.pending.toHashSet()
            val newIds =
                ids.filter { id ->
                    id !in pendingSet && current.recentlySent[id]?.let { isActive(it, now) } != true
                }
            if (newIds.isEmpty()) return

            val activeRecentlySent = pruneExpired(current.recentlySent, now)
            val nextPending = (newIds + current.pending).take(maxStoredIds)
            val next = State(pending = nextPending, recentlySent = activeRecentlySent)
            if (state.compareAndSet(current, next)) return
        }
    }

    fun snapshotForRequest(): List<String> {
        if (maxRequestIds <= 0) return emptyList()
        val current = state.load()
        val now = nowMs()
        val result = ArrayList<String>(minOf(maxRequestIds, current.pending.size + current.recentlySent.size))
        val seen = HashSet<String>()
        for (id in current.pending) {
            if (result.size >= maxRequestIds) return result
            if (seen.add(id)) {
                result.add(id)
            }
        }
        for ((id, sentAt) in current.recentlySent) {
            if (result.size >= maxRequestIds) break
            if (isActive(sentAt, now) && seen.add(id)) {
                result.add(id)
            }
        }
        return result
    }

    fun acknowledgeSent(sentIds: List<String>) {
        if (sentIds.isEmpty()) return
        val sentSet = sentIds.toHashSet()
        while (true) {
            val current = state.load()
            val now = nowMs()
            val currentPendingSet = current.pending.toHashSet()
            val newlyAcknowledged = sentIds.filter { it in currentPendingSet }
            val nextPending = current.pending.filterNot { it in sentSet }
            val nextRecentlySent = LinkedHashMap<String, Long>()
            for (id in newlyAcknowledged) {
                if (nextRecentlySent.size >= maxStoredIds) break
                nextRecentlySent[id] = now
            }
            for ((id, sentAt) in current.recentlySent) {
                if (nextRecentlySent.size >= maxStoredIds) break
                if (isActive(sentAt, now) && id !in nextRecentlySent) {
                    nextRecentlySent[id] = sentAt
                }
            }
            val next = State(pending = nextPending, recentlySent = nextRecentlySent)
            if (state.compareAndSet(current, next)) return
        }
    }

    private fun isActive(
        sentAt: Long,
        now: Long,
    ): Boolean = now - sentAt < recentlySentTtlMs

    private fun pruneExpired(
        recentlySent: Map<String, Long>,
        now: Long,
    ): Map<String, Long> {
        if (recentlySent.isEmpty()) return emptyMap()
        if (recentlySent.values.all { isActive(it, now) }) return recentlySent
        val active = LinkedHashMap<String, Long>(recentlySent.size)
        for ((id, sentAt) in recentlySent) {
            if (isActive(sentAt, now)) {
                active[id] = sentAt
            }
        }
        return active
    }

    private fun extractSeenTweetIds(postItem: UiTimelineV2.TimelinePostItem): List<String> {
        val result = ArrayList<String>(4)
        val seen = HashSet<String>(4)

        fun addIfNumeric(id: String?) {
            if (!id.isNullOrEmpty() && id.all { it in '0'..'9' } && seen.add(id)) {
                result.add(id)
            }
        }

        addIfNumeric(postItem.post.statusKey.id)
        addIfNumeric(
            postItem.presentation.repost
                ?.statusKey
                ?.id,
        )
        for (parent in postItem.presentation.inlineParents) {
            addIfNumeric(parent.post.statusKey.id)
            addIfNumeric(
                parent.presentation.repost
                    ?.statusKey
                    ?.id,
            )
        }
        return result
    }

    companion object {
        const val DEFAULT_MAX_REQUEST_IDS = 150
        const val DEFAULT_MAX_STORED_IDS = 300
        const val DEFAULT_RECENTLY_SENT_TTL_MS = 5 * 60_000L
    }
}

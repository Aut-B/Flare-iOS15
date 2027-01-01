package dev.dimension.flare.ui.model

import androidx.compose.runtime.Immutable
import dev.dimension.flare.common.SerializableImmutableList
import dev.dimension.flare.data.datasource.microblog.PostEvent
import dev.dimension.flare.ui.humanizer.humanizePercentage
import dev.dimension.flare.ui.render.UiDateTime
import dev.dimension.flare.ui.render.toUi
import kotlinx.collections.immutable.toImmutableList
import kotlinx.serialization.Serializable
import kotlin.native.HiddenFromObjC
import kotlin.time.Clock
import kotlin.time.Instant

@Serializable
@Immutable
public data class UiPoll public constructor(
    val id: String,
    val options: SerializableImmutableList<Option>,
    val multiple: Boolean,
    val ownVotes: SerializableImmutableList<Int>,
    private val voteEvent: PostEvent.PollEvent?,
    // null indicates no expiration
    private val expiresAt: Instant?,
    private val enabled: Boolean = true,
    // When set (e.g. Mastodon multi-choice polls), percentages use votersCount instead of sum of option votes.
    private val votersCount: Long? = null,
) {
    public fun isExpiredAt(now: Instant = Clock.System.now()): Boolean = expiresAt != null && expiresAt < now

    public fun canVoteAt(now: Instant = Clock.System.now()): Boolean = !isExpiredAt(now) && !voted && enabled

    val expired: Boolean
        get() = isExpiredAt()
    val voted: Boolean by lazy { ownVotes.isNotEmpty() }
    val expiredAt: UiDateTime? by lazy { expiresAt?.toUi() }
    val onVote: ClickContext.(
        selectedOptionIndexes: List<Int>,
    ) -> Unit by lazy {
        { selectedOptionIndexes ->
            handleVote(
                clickContext = this,
                selectedOptionIndexes = selectedOptionIndexes,
            )
        }
    }

    val canVote: Boolean
        get() = canVoteAt()

    public fun withVotesApplied(selectedOptionIndexes: List<Int>): UiPoll? {
        val validSelections =
            selectedOptionIndexes
                .distinct()
                .filter { it in options.indices }
        if (validSelections.isEmpty()) {
            return null
        }
        val newlyVoted = validSelections.filterNot { it in ownVotes }
        if (newlyVoted.isEmpty()) {
            return this
        }
        val mergedOwnVotes = (ownVotes + newlyVoted).distinct().toImmutableList()
        val updatedCounts =
            options.mapIndexed { index, option ->
                if (index in newlyVoted) {
                    option.votesCount + 1
                } else {
                    option.votesCount
                }
            }
        val updatedVotersCount =
            votersCount?.let { count ->
                if (ownVotes.isEmpty()) count + 1L else count
            }
        return withUpdatedOptions(
            ownVotes = mergedOwnVotes,
            counts = updatedCounts,
            votersCount = updatedVotersCount,
        )
    }

    public fun withOwnVotesMerged(votedOptionIndexes: List<Int>): UiPoll {
        val validVoted =
            votedOptionIndexes
                .distinct()
                .filter { it in options.indices }
        val missingOwnVotes = validVoted.filterNot { it in ownVotes }
        if (missingOwnVotes.isEmpty()) {
            return this
        }
        val mergedOwnVotes = (ownVotes + missingOwnVotes).distinct().toImmutableList()
        val needsZeroCountFloor = missingOwnVotes.any { options[it].votesCount == 0L }
        if (!needsZeroCountFloor) {
            return copy(ownVotes = mergedOwnVotes)
        }
        val updatedCounts =
            options.mapIndexed { index, option ->
                if (index in missingOwnVotes && option.votesCount == 0L) {
                    1L
                } else {
                    option.votesCount
                }
            }
        val updatedVotersCount = votersCount?.let { maxOf(it, 1L) }
        return withUpdatedOptions(
            ownVotes = mergedOwnVotes,
            counts = updatedCounts,
            votersCount = updatedVotersCount,
        )
    }

    public fun withoutVotesApplied(revertedOptionIndexes: List<Int>): UiPoll {
        val toRevert =
            revertedOptionIndexes
                .distinct()
                .filter { it in options.indices && it in ownVotes }
        if (toRevert.isEmpty()) {
            return this
        }
        val remainingOwnVotes = ownVotes.filterNot { it in toRevert }.toImmutableList()
        val updatedCounts =
            options.mapIndexed { index, option ->
                if (index in toRevert) {
                    (option.votesCount - 1L).coerceAtLeast(0L)
                } else {
                    option.votesCount
                }
            }
        val updatedVotersCount =
            votersCount?.let { count ->
                if (remainingOwnVotes.isEmpty()) {
                    (count - 1L).coerceAtLeast(0L)
                } else {
                    count
                }
            }
        return withUpdatedOptions(
            ownVotes = remainingOwnVotes,
            counts = updatedCounts,
            votersCount = updatedVotersCount,
        )
    }

    private fun withUpdatedOptions(
        ownVotes: SerializableImmutableList<Int>,
        counts: List<Long>,
        votersCount: Long?,
    ): UiPoll {
        val denominator = votersCount ?: counts.sum()
        return copy(
            ownVotes = ownVotes,
            votersCount = votersCount,
            options =
                options
                    .mapIndexed { index, option ->
                        val votesCount = counts[index]
                        option.copy(
                            votesCount = votesCount,
                            percentage = pollOptionPercentage(votesCount, denominator),
                        )
                    }.toImmutableList(),
        )
    }

    @Serializable
    @Immutable
    public data class Option public constructor(
        val title: String,
        val votesCount: Long,
        val percentage: Float,
    ) {
        val humanizedPercentage: String by lazy { percentage.humanizePercentage() }
    }

    private fun handleVote(
        clickContext: ClickContext,
        selectedOptionIndexes: List<Int>,
    ) {
        if (voteEvent != null && selectedOptionIndexes.isNotEmpty()) {
            ClickEvent
                .event(
                    accountKey = voteEvent.accountKey,
                    postEvent = voteEvent.copyWithOptions(options = selectedOptionIndexes),
                ).onClicked
                .invoke(clickContext)
        }
    }
}

@HiddenFromObjC
public fun pollOptionPercentage(
    votesCount: Long,
    totalVotes: Long,
): Float =
    if (totalVotes > 0L) {
        (votesCount.toFloat() / totalVotes.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

package dev.dimension.flare.data.datasource.microblog.handler

import dev.dimension.flare.data.database.cache.CacheDatabase
import dev.dimension.flare.data.database.cache.connect
import dev.dimension.flare.data.database.cache.model.DbStatus
import dev.dimension.flare.data.datasource.microblog.ActionMenu
import dev.dimension.flare.data.datasource.microblog.DatabaseUpdater
import dev.dimension.flare.data.datasource.microblog.PostEvent
import dev.dimension.flare.data.datasource.microblog.UpdatePostActionMenuEvent
import dev.dimension.flare.data.repository.SessionChallengeException
import dev.dimension.flare.data.repository.SessionChallengePromptBus
import dev.dimension.flare.data.repository.tryRun
import dev.dimension.flare.di.koinInject
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.DbAccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiTimelineV2
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.native.HiddenFromObjC

@HiddenFromObjC
public class PostEventHandler(
    private val accountType: AccountType,
    private val handler: Handler,
) : DatabaseUpdater {
    private val coroutineScope: CoroutineScope by koinInject()
    private val database: CacheDatabase by koinInject()
    private val dbAccountType = accountType as DbAccountType

    public interface Handler {
        public suspend fun handle(
            event: PostEvent,
            updater: DatabaseUpdater,
        )
    }

    public fun handleEvent(event: PostEvent) {
        if (event is PostEvent.PollEvent && event.options.isEmpty()) {
            return
        }
        coroutineScope.launch {
            val originalData =
                database
                    .statusDao()
                    .getSync(
                        statusKey = event.postKey,
                        accountType = dbAccountType,
                    )?.content
            if (event is UpdatePostActionMenuEvent && originalData is UiTimelineV2.Post) {
                val updatedData =
                    originalData.copy(
                        actions =
                            findAndReplaceActionMenu(
                                actions = originalData.actions,
                                newActionMenu = event.nextActionMenu(),
                            ),
                    )
                database.statusDao().update(
                    statusKey = event.postKey,
                    accountType = dbAccountType,
                    content = updatedData,
                    renderHash = updatedData.renderHash,
                    text = updatedData.searchText,
                )
            }
            var effectiveEvent: PostEvent = event
            if (event is PostEvent.PollEvent && originalData is UiTimelineV2.Post) {
                val originalPoll = originalData.poll
                if (originalPoll != null) {
                    val newlySelected =
                        event.options
                            .distinct()
                            .filter { it in originalPoll.options.indices && it !in originalPoll.ownVotes }
                    if (newlySelected.isEmpty()) {
                        return@launch
                    }
                    val updatedPoll = originalPoll.withVotesApplied(newlySelected) ?: return@launch
                    effectiveEvent = event.copyWithOptions(newlySelected)
                    val updatedData = originalData.copy(poll = updatedPoll)
                    database.statusDao().update(
                        statusKey = event.postKey,
                        accountType = dbAccountType,
                        content = updatedData,
                        renderHash = updatedData.renderHash,
                        text = updatedData.searchText,
                    )
                }
            }
            tryRun {
                handler.handle(
                    event = effectiveEvent,
                    updater = this@PostEventHandler,
                )
            }.onFailure { error ->
                // revert cache to original data if handling fails
                if (originalData != null) {
                    database.statusDao().update(
                        statusKey = event.postKey,
                        accountType = dbAccountType,
                        content = originalData,
                        renderHash = originalData.renderHash,
                        text = originalData.searchText,
                    )
                }
                if (error is SessionChallengeException) {
                    SessionChallengePromptBus.emit(
                        exception = error,
                        onCompleted = { handleEvent(effectiveEvent) },
                    )
                }
            }
        }
    }

    public override suspend fun deleteFromCache(postKey: MicroBlogKey) {
        database.connect {
            database.statusDao().delete(
                statusKey = postKey,
                accountType = dbAccountType,
            )
            database.pagingTimelineDao().deleteStatus(
                accountType = dbAccountType,
                statusId = DbStatus.createId(dbAccountType, postKey),
            )
        }
    }

    public override suspend fun updateCache(
        postKey: MicroBlogKey,
        update: suspend (UiTimelineV2) -> UiTimelineV2,
    ) {
        database.connect {
            val currentData =
                database
                    .statusDao()
                    .getSync(
                        statusKey = postKey,
                        accountType = dbAccountType,
                    )?.content
            if (currentData != null) {
                val updatedData = update(currentData)
                database.statusDao().update(
                    statusKey = postKey,
                    accountType = dbAccountType,
                    content = updatedData,
                    renderHash = updatedData.renderHash,
                    text = updatedData.searchText,
                )
            }
        }
    }

    public override suspend fun updateActionMenu(
        postKey: MicroBlogKey,
        newActionMenu: ActionMenu.Item,
    ) {
        database.connect {
            val currentData =
                database
                    .statusDao()
                    .getSync(
                        statusKey = postKey,
                        accountType = dbAccountType,
                    )?.content
            if (currentData != null && currentData is UiTimelineV2.Post) {
                val updatedData =
                    currentData.copy(
                        actions =
                            findAndReplaceActionMenu(
                                actions = currentData.actions,
                                newActionMenu = newActionMenu,
                            ),
                    )
                database.statusDao().update(
                    statusKey = postKey,
                    accountType = dbAccountType,
                    content = updatedData,
                    renderHash = updatedData.renderHash,
                    text = updatedData.searchText,
                )
            }
        }
    }

    private fun findAndReplaceActionMenu(
        actions: ImmutableList<ActionMenu>,
        newActionMenu: ActionMenu.Item,
    ): ImmutableList<ActionMenu> =
        actions
            .map {
                if (it is ActionMenu.Item && it.updateKey.isNotEmpty() && it.updateKey == newActionMenu.updateKey) {
                    newActionMenu
                } else if (it is ActionMenu.Group) {
                    val updatedDisplayItem =
                        if (it.displayItem.updateKey.isNotEmpty() && it.displayItem.updateKey == newActionMenu.updateKey) {
                            newActionMenu
                        } else {
                            it.displayItem
                        }
                    it.copy(
                        displayItem = updatedDisplayItem,
                        actions = findAndReplaceActionMenu(it.actions, newActionMenu),
                    )
                } else {
                    it
                }
            }.toImmutableList()
}

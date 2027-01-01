package dev.dimension.flare.ui.presenter.settings

import dev.dimension.flare.common.InAppNotification
import dev.dimension.flare.common.Message
import dev.dimension.flare.data.database.cache.CacheDatabase
import dev.dimension.flare.data.database.cache.model.DbUser
import dev.dimension.flare.data.datasource.microblog.account.AccountEditField
import dev.dimension.flare.data.datasource.microblog.account.AccountEditFieldValue
import dev.dimension.flare.data.datasource.microblog.account.AccountProfileDraft
import dev.dimension.flare.data.datasource.microblog.account.AccountProfileEditor
import dev.dimension.flare.data.datasource.microblog.account.AccountProfileSubmission
import dev.dimension.flare.data.datasource.microblog.account.ProfileImageChange
import dev.dimension.flare.data.model.ProxyRef
import dev.dimension.flare.data.repository.DebugRepository
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.toUiImage
import dev.dimension.flare.ui.render.toUiPlainText
import kotlinx.collections.immutable.toPersistentList
import kotlinx.collections.immutable.toPersistentMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class AccountProfileSaveUseCase(
    private val scope: CoroutineScope,
    private val inAppNotification: InAppNotification,
    private val cacheDatabase: CacheDatabase,
    private val notificationDispatcher: CoroutineDispatcher = Dispatchers.Main,
) {
    private data class SaveRequest(
        val accountKey: MicroBlogKey,
        val editor: AccountProfileEditor,
        val initialDraft: AccountProfileDraft,
        val submission: AccountProfileSubmission,
    )

    private val dispatchChannel = Channel<SaveRequest>(Channel.UNLIMITED)

    init {
        scope.launch {
            val inFlightByAccount = mutableMapOf<MicroBlogKey, Job>()
            for (request in dispatchChannel) {
                inFlightByAccount.entries.removeAll { !it.value.isActive }
                val previous = inFlightByAccount[request.accountKey]
                val job =
                    scope.launch(start = CoroutineStart.LAZY) {
                        previous?.join()
                        executeSave(request)
                    }
                inFlightByAccount[request.accountKey] = job
                job.start()
            }
        }
    }

    operator fun invoke(
        accountKey: MicroBlogKey,
        editor: AccountProfileEditor,
        initialDraft: AccountProfileDraft,
        submission: AccountProfileSubmission,
    ): Boolean {
        if (!scope.isActive) return false
        return dispatchChannel
            .trySend(
                SaveRequest(
                    accountKey = accountKey,
                    editor = editor,
                    initialDraft = initialDraft,
                    submission = submission,
                ),
            ).isSuccess
    }

    private suspend fun executeSave(request: SaveRequest) {
        var previousDbUser: DbUser? = null
        var optimisticDbUser: DbUser? = null
        try {
            notifySafely { inAppNotification.onProgress(Message.AccountEdit, 0, 1) }
            val existing = readCachedUserSafely(request.accountKey)
            if (existing != null) {
                val optimistic = existing.applyOptimisticSubmission(request.initialDraft, request.submission)
                if (optimistic != existing && writeCachedUserSafely(optimistic)) {
                    previousDbUser = existing
                    optimisticDbUser = optimistic
                }
            }
            request.editor.saveProfile(request.initialDraft, request.submission)
            notifySafely { inAppNotification.onSuccess(Message.AccountEdit) }
        } catch (timeout: TimeoutCancellationException) {
            rollbackOptimisticUpdate(request.accountKey, previousDbUser, optimisticDbUser)
            DebugRepository.error(timeout)
            notifySafely { inAppNotification.onError(Message.AccountEdit, timeout) }
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) {
                rollbackOptimisticUpdate(request.accountKey, previousDbUser, optimisticDbUser)
            }
            throw cancelled
        } catch (error: Throwable) {
            rollbackOptimisticUpdate(request.accountKey, previousDbUser, optimisticDbUser)
            DebugRepository.error(error)
            notifySafely { inAppNotification.onError(Message.AccountEdit, error) }
        }
    }

    private suspend fun readCachedUserSafely(accountKey: MicroBlogKey): DbUser? =
        try {
            cacheDatabase.userDao().getByKey(accountKey)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            DebugRepository.error(error)
            null
        }

    private suspend fun writeCachedUserSafely(user: DbUser): Boolean =
        try {
            cacheDatabase.userDao().insert(user)
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            DebugRepository.error(error)
            false
        }

    private suspend fun rollbackOptimisticUpdate(
        accountKey: MicroBlogKey,
        previousDbUser: DbUser?,
        optimisticDbUser: DbUser?,
    ) {
        if (previousDbUser == null || optimisticDbUser == null) return
        try {
            if (cacheDatabase.userDao().getByKey(accountKey) == optimisticDbUser) {
                cacheDatabase.userDao().insert(previousDbUser)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (rollbackError: Throwable) {
            DebugRepository.error(rollbackError)
        }
    }

    private suspend fun notifySafely(block: () -> Unit) {
        try {
            withContext(notificationDispatcher) {
                block()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Throwable) {
            DebugRepository.error(error)
        }
    }
}

internal fun DbUser.applyOptimisticSubmission(
    draft: AccountProfileDraft,
    submission: AccountProfileSubmission,
): DbUser {
    val profile = content
    val updatedNameInternal =
        if (submission.displayName != null && submission.displayName != draft.displayName?.value) {
            submission.displayName.toUiPlainText(profile.sourceLanguages)
        } else {
            profile.nameInternal
        }
    val updatedDescription =
        if (submission.bio != null && submission.bio != draft.bio?.value) {
            submission.bio.takeIf { it.isNotEmpty() }?.toUiPlainText(profile.sourceLanguages)
        } else {
            profile.description
        }
    val updatedAvatar =
        when (val change = submission.avatar) {
            ProfileImageChange.Remove -> null
            is ProfileImageChange.SetUrl -> change.url.trim().takeIf { it.isNotEmpty() }?.toUiImage(proxy = ProxyRef.Unbound)
            ProfileImageChange.Unchanged, is ProfileImageChange.Upload -> profile.avatar
        }
    val updatedBanner =
        when (val change = submission.banner) {
            ProfileImageChange.Remove -> null
            is ProfileImageChange.SetUrl -> change.url.trim().takeIf { it.isNotEmpty() }?.toUiImage(proxy = ProxyRef.Unbound)
            ProfileImageChange.Unchanged, is ProfileImageChange.Upload -> profile.banner
        }
    val (updatedMarks, updatedClearedMarks) = profile.applyOptimisticMarks(draft, submission)
    val updatedBottomContent = profile.applyOptimisticBottomContent(draft, submission)

    val updatedProfile =
        profile.copy(
            avatar = updatedAvatar,
            nameInternal = updatedNameInternal,
            banner = updatedBanner,
            description = updatedDescription,
            mark = updatedMarks.toPersistentList(),
            clearedMarks = updatedClearedMarks.toPersistentList(),
            bottomContent = updatedBottomContent,
        )
    if (updatedProfile == profile) return this
    return DbUser(
        userKey = userKey,
        name = updatedProfile.name.raw,
        canonicalHandle = canonicalHandle,
        host = host,
        content = updatedProfile,
    )
}

private fun UiProfile.applyOptimisticMarks(
    draft: AccountProfileDraft,
    submission: AccountProfileSubmission,
): Pair<List<UiProfile.Mark>, List<UiProfile.Mark>> {
    val marks = mark.toMutableList()
    val cleared = clearedMarks.toMutableList()
    for (section in draft.sections) {
        for (field in section.fields) {
            if (field !is AccountEditField.Toggle) continue
            val targetMark =
                when (field.id) {
                    "locked", "is_locked", "protected" -> UiProfile.Mark.Locked
                    "bot", "is_bot" -> UiProfile.Mark.Bot
                    "is_cat" -> UiProfile.Mark.Cat
                    else -> null
                } ?: continue
            val submitted = (submission.fieldValues[field.id] as? AccountEditFieldValue.Toggle)?.value ?: continue
            if (submitted == field.value) continue
            if (submitted) {
                if (targetMark !in marks) marks += targetMark
                cleared.remove(targetMark)
            } else {
                marks.remove(targetMark)
                if (targetMark !in cleared) cleared += targetMark
            }
        }
    }
    return marks to cleared
}

private fun UiProfile.applyOptimisticBottomContent(
    draft: AccountProfileDraft,
    submission: AccountProfileSubmission,
): UiProfile.BottomContent? {
    var result = bottomContent
    val fieldsField = draft.findField("fields") as? AccountEditField.KeyValueList
    if (fieldsField != null) {
        val submitted = (submission.fieldValues[fieldsField.id] as? AccountEditFieldValue.KeyValueList)?.items
        if (submitted != null && submitted != fieldsField.items && (result == null || result is UiProfile.BottomContent.Fields)) {
            val entries =
                submitted
                    .filter { it.key.isNotBlank() || it.value.isNotBlank() }
                    .associate { it.key to it.value.toUiPlainText(sourceLanguages) }
            result =
                entries.takeIf { it.isNotEmpty() }?.let {
                    UiProfile.BottomContent.Fields(it.toPersistentMap())
                }
        }
    }

    if (result == null || result is UiProfile.BottomContent.Iconify) {
        val items = result?.items?.toMutableMap() ?: linkedMapOf()
        var iconifyChanged = false
        for ((fieldId, icon) in ICONIFY_FIELD_MAPPINGS) {
            val textField = draft.findField(fieldId) as? AccountEditField.Text ?: continue
            val submitted = (submission.fieldValues[fieldId] as? AccountEditFieldValue.Text)?.value ?: continue
            if (submitted == textField.value) continue
            val trimmed = submitted.trim()
            if (trimmed.isEmpty()) {
                items.remove(icon)
            } else {
                items[icon] = trimmed.toUiPlainText(sourceLanguages)
            }
            iconifyChanged = true
        }
        if (iconifyChanged) {
            result =
                items.takeIf { it.isNotEmpty() }?.let {
                    UiProfile.BottomContent.Iconify(it.toPersistentMap())
                }
        }
    }
    return result
}

private fun AccountProfileDraft.findField(fieldId: String): AccountEditField? {
    for (section in sections) {
        for (field in section.fields) {
            if (field.id == fieldId) return field
        }
    }
    return null
}

private val ICONIFY_FIELD_MAPPINGS =
    listOf(
        "location" to UiProfile.BottomContent.Iconify.Icon.Location,
        "url" to UiProfile.BottomContent.Iconify.Icon.Url,
        "website" to UiProfile.BottomContent.Iconify.Icon.Url,
    )

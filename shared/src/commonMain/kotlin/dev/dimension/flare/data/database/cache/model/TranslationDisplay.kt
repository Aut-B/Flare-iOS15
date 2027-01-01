package dev.dimension.flare.data.database.cache.model

import dev.dimension.flare.common.Locale
import dev.dimension.flare.common.encodeJson
import dev.dimension.flare.data.datasource.microblog.ActionMenu
import dev.dimension.flare.data.datasource.microblog.PostActionFamily
import dev.dimension.flare.data.translation.PreTranslationContentRules
import dev.dimension.flare.data.translation.PreTranslationStoreSupport
import dev.dimension.flare.data.translation.TranslationBarPolicy
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.DeeplinkEvent
import dev.dimension.flare.ui.model.TranslationDisplayState
import dev.dimension.flare.ui.model.UiIcon
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.render.toUiPlainText
import kotlinx.collections.immutable.toPersistentList

internal data class TranslationDisplayOptions(
    val translationEnabled: Boolean,
    val autoDisplayEnabled: Boolean,
    val providerCacheKey: String,
    val preferPlatformTranslation: Boolean = false,
    val targetLanguage: String = Locale.language,
    val showOriginalWithTranslation: Boolean = false,
)

internal fun UiTimelineV2.applyTranslation(
    options: TranslationDisplayOptions,
    translations: List<DbTranslation>,
): UiTimelineV2 {
    if (!options.translationEnabled) {
        return this
    }
    if (this is UiTimelineV2.TimelinePostItem) {
        val translatedPost = post.applyTranslation(options, translations) as UiTimelineV2.Post
        val translatedParents =
            presentation.inlineParents.mapTranslationIfChanged {
                it.applyTranslation(options, translations) as UiTimelineV2.TimelinePostItem
            }
        val translatedQuotes =
            presentation.quotes.mapTranslationIfChanged {
                it.applyTranslation(
                    options,
                    translations,
                ) as UiTimelineV2.Post
            }
        val translatedRepost = presentation.repost?.applyTranslation(options, translations) as? UiTimelineV2.Post
        val translatedPreview =
            presentation.replyPreview?.translateItems {
                it.applyTranslation(options, translations) as UiTimelineV2.Post
            }
        if (
            translatedPost === post &&
            translatedParents === presentation.inlineParents &&
            translatedQuotes === presentation.quotes &&
            translatedRepost === presentation.repost &&
            translatedPreview === presentation.replyPreview
        ) {
            return this
        }
        return copy(
            post = translatedPost,
            presentation =
                presentation.copy(
                    inlineParents = translatedParents,
                    quotes = translatedQuotes,
                    repost = translatedRepost,
                    replyPreview = translatedPreview,
                ),
        )
    }
    val payload = translationPayload() ?: return this
    val cacheKey =
        effectiveTranslationCacheKey(
            providerCacheKey = options.providerCacheKey,
            preferPlatformTranslation = options.preferPlatformTranslation,
        )
    val translation =
        translations.firstOrNull {
            it.targetLanguage == options.targetLanguage &&
                (
                    it.sourceHash == payload.sourceHash(options.providerCacheKey) ||
                        (options.preferPlatformTranslation && it.matchesPlatformTranslation(payload, cacheKey))
                )
        }

    return when (this) {
        is UiTimelineV2.Feed -> {
            val resolved = resolveTranslationState(translation, options.autoDisplayEnabled)
            val resolvedTranslatedTitle = resolved.translatedPayload?.title?.raw
            val resolvedTranslatedDescription = resolved.translatedPayload?.description?.raw
            val sampleText = payload.sampleText()
            val hasTranslatableContent = sampleText.isNotBlank() && !PreTranslationContentRules.isNonTranslatableOnly(payload)
            val translationBarState =
                TranslationBarPolicy.resolve(
                    sourceLanguages = sourceLanguages,
                    sampleText = sampleText,
                    hasTranslatableContent = hasTranslatableContent,
                    displayState = resolved.displayState,
                    detectedSourceLanguage = resolved.translatedPayload?.detectedSourceLanguage,
                    targetLanguage = options.targetLanguage,
                    canTriggerTranslation = resolved.canTriggerTranslation,
                    suppressedAsUnchangedOrSameLanguage = resolved.suppressedAsUnchangedOrSameLanguage,
                    translateClickEvent =
                        statusTranslationClickEvent(
                            accountType = accountType,
                            event = DeeplinkEvent.TranslationEvent.TranslateStatus(accountType, statusKey),
                        ),
                    showOriginalClickEvent =
                        statusTranslationClickEvent(
                            accountType = accountType,
                            event = DeeplinkEvent.TranslationEvent.ShowOriginalStatus(accountType, statusKey),
                        ),
                    retryClickEvent =
                        statusTranslationClickEvent(
                            accountType = accountType,
                            event = DeeplinkEvent.TranslationEvent.RetryStatus(accountType, statusKey),
                        ),
                )
            if (
                resolved.displayState == translationDisplayState &&
                translationBarState == translationBar &&
                resolvedTranslatedTitle == translatedTitle &&
                resolvedTranslatedDescription == translatedDescription
            ) {
                this
            } else {
                copy(
                    translationDisplayState = resolved.displayState,
                    translationBar = translationBarState,
                    translatedTitle = resolvedTranslatedTitle,
                    translatedDescription = resolvedTranslatedDescription,
                )
            }
        }

        is UiTimelineV2.Post -> {
            run {
                val resolved = resolveTranslationState(translation, options.autoDisplayEnabled)
                val translatedPayload = resolved.translatedPayload
                val displayState = resolved.displayState
                val menuAction =
                    when {
                        translation?.status == TranslationStatus.Failed -> {
                            TranslationMenuAction.Retry
                        }

                        resolved.shouldShowTranslated -> {
                            TranslationMenuAction.ShowOriginal
                        }

                        translation?.status == TranslationStatus.Pending || translation?.status == TranslationStatus.Translating -> {
                            TranslationMenuAction.TranslateNoop
                        }

                        PreTranslationStoreSupport.canRetrySkippedManually(translation) -> {
                            TranslationMenuAction.Translate
                        }

                        translation?.status == TranslationStatus.Skipped -> {
                            null
                        }

                        else -> {
                            TranslationMenuAction.Translate
                        }
                    }
                val translatedContent =
                    translatedPayload
                        ?.let { translated ->
                            if (content.translation == translated.content) {
                                content
                            } else {
                                content.copy(translation = translated.content)
                            }
                        } ?: content
                val translatedWarning =
                    translatedPayload
                        ?.let { translated ->
                            if (contentWarning?.translation == translated.contentWarning) {
                                contentWarning
                            } else {
                                contentWarning?.copy(translation = translated.contentWarning)
                            }
                        } ?: contentWarning
                val resolvedDetectedSourceLanguage = translatedPayload?.detectedSourceLanguage
                val sampleText = payload.sampleText()
                val hasTranslatableContent = sampleText.isNotBlank() && !PreTranslationContentRules.isNonTranslatableOnly(payload)
                val translationBarState =
                    TranslationBarPolicy.resolve(
                        sourceLanguages = sourceLanguages,
                        sampleText = sampleText,
                        hasTranslatableContent = hasTranslatableContent,
                        displayState = displayState,
                        detectedSourceLanguage = resolvedDetectedSourceLanguage,
                        targetLanguage = options.targetLanguage,
                        canTriggerTranslation = resolved.canTriggerTranslation,
                        suppressedAsUnchangedOrSameLanguage = resolved.suppressedAsUnchangedOrSameLanguage,
                        translateClickEvent =
                            statusTranslationClickEvent(
                                accountType = accountType,
                                event = DeeplinkEvent.TranslationEvent.TranslateStatus(accountType, statusKey),
                            ),
                        showOriginalClickEvent =
                            statusTranslationClickEvent(
                                accountType = accountType,
                                event = DeeplinkEvent.TranslationEvent.ShowOriginalStatus(accountType, statusKey),
                            ),
                        retryClickEvent =
                            statusTranslationClickEvent(
                                accountType = accountType,
                                event = DeeplinkEvent.TranslationEvent.RetryStatus(accountType, statusKey),
                            ),
                    )
                val translatedActions = actions.withTranslationMenuAction(menuAction, accountType, statusKey)
                if (
                    translatedContent === content &&
                    translatedWarning === contentWarning &&
                    displayState == translationDisplayState &&
                    translationBarState == translationBar &&
                    resolvedDetectedSourceLanguage == detectedSourceLanguage &&
                    resolved.suppressedAsUnchangedOrSameLanguage == translationSuppressed &&
                    resolved.canTriggerTranslation == canTriggerTranslation &&
                    translatedActions === actions
                ) {
                    this
                } else {
                    copy(
                        content = translatedContent,
                        contentWarning = translatedWarning,
                        translationDisplayState = displayState,
                        actions = translatedActions,
                        translationBar = translationBarState,
                        detectedSourceLanguage = resolvedDetectedSourceLanguage,
                        translationSuppressed = resolved.suppressedAsUnchangedOrSameLanguage,
                        canTriggerTranslation = resolved.canTriggerTranslation,
                    )
                }
            }
        }

        is UiTimelineV2.Gap, is UiTimelineV2.Message -> {
            this
        }

        is UiTimelineV2.User -> {
            this
        }

        is UiTimelineV2.UserList -> {
            this
        }
    }
}

/** Applies each status's own translation while preserving unchanged subtrees by reference. */
internal fun UiTimelineV2.applyTranslation(
    options: TranslationDisplayOptions,
    translationsFor: (
        accountType: dev.dimension.flare.model.AccountType,
        statusKey: dev.dimension.flare.model.MicroBlogKey,
    ) -> List<DbTranslation>,
): UiTimelineV2 {
    if (!options.translationEnabled) {
        return this
    }
    return when (this) {
        is UiTimelineV2.TimelinePostItem -> {
            val translatedPost = post.applyTranslation(options, translationsFor(post.accountType, post.statusKey)) as UiTimelineV2.Post
            val translatedParents =
                presentation.inlineParents.mapTranslationIfChanged {
                    it.applyTranslation(options, translationsFor) as UiTimelineV2.TimelinePostItem
                }
            val translatedQuotes =
                presentation.quotes.mapTranslationIfChanged {
                    it.applyTranslation(options, translationsFor(it.accountType, it.statusKey)) as UiTimelineV2.Post
                }
            val translatedRepost =
                presentation.repost?.let {
                    it.applyTranslation(options, translationsFor(it.accountType, it.statusKey)) as UiTimelineV2.Post
                }
            val translatedPreview =
                presentation.replyPreview?.translateItems {
                    it.applyTranslation(options, translationsFor(it.accountType, it.statusKey)) as UiTimelineV2.Post
                }
            if (
                translatedPost === post &&
                translatedParents === presentation.inlineParents &&
                translatedQuotes === presentation.quotes &&
                translatedRepost === presentation.repost &&
                translatedPreview === presentation.replyPreview
            ) {
                this
            } else {
                copy(
                    post = translatedPost,
                    presentation =
                        presentation.copy(
                            inlineParents = translatedParents,
                            quotes = translatedQuotes,
                            repost = translatedRepost,
                            replyPreview = translatedPreview,
                        ),
                )
            }
        }

        is UiTimelineV2.UserList -> {
            val translatedPost =
                post?.let {
                    it.applyTranslation(options, translationsFor(it.accountType, it.statusKey)) as UiTimelineV2.Post
                }
            if (translatedPost === post) this else copy(post = translatedPost)
        }

        else -> {
            applyTranslation(options, translationsFor(accountType, statusKey))
        }
    }
}

private fun UiTimelineV2.ReplyPreview.translateItems(transform: (UiTimelineV2.Post) -> UiTimelineV2.Post): UiTimelineV2.ReplyPreview {
    val translated = items.mapTranslationIfChanged(transform)
    return if (translated === items) this else copy(items = translated)
}

internal fun UiProfile.applyTranslation(
    options: TranslationDisplayOptions,
    translation: DbTranslation?,
): UiProfile {
    if (!options.translationEnabled) {
        return this
    }
    val payload = translationPayload()
    val matchedTranslation =
        translation?.takeIf {
            it.targetLanguage == options.targetLanguage &&
                it.sourceHash == payload.sourceHash(options.providerCacheKey)
        }
    val resolved = resolveTranslationState(matchedTranslation, options.autoDisplayEnabled)
    val resolvedDescriptionTranslation = resolved.translatedPayload?.description
    val sampleText = payload.sampleText()
    val hasTranslatableContent = sampleText.isNotBlank() && !PreTranslationContentRules.isNonTranslatableOnly(payload)
    val translationBarState =
        TranslationBarPolicy.resolve(
            sourceLanguages = sourceLanguages,
            sampleText = sampleText,
            hasTranslatableContent = hasTranslatableContent,
            displayState = resolved.displayState,
            detectedSourceLanguage = resolved.translatedPayload?.detectedSourceLanguage,
            targetLanguage = options.targetLanguage,
            canTriggerTranslation = resolved.canTriggerTranslation,
            suppressedAsUnchangedOrSameLanguage = resolved.suppressedAsUnchangedOrSameLanguage,
            translateClickEvent = profileTranslationClickEvent(DeeplinkEvent.TranslationEvent.TranslateProfile(key)),
            showOriginalClickEvent = profileTranslationClickEvent(DeeplinkEvent.TranslationEvent.ShowOriginalProfile(key)),
            retryClickEvent = profileTranslationClickEvent(DeeplinkEvent.TranslationEvent.RetryProfile(key)),
        )
    return if (
        resolvedDescriptionTranslation == descriptionTranslation &&
        resolved.displayState == translationDisplayState &&
        translationBarState == translationBar
    ) {
        this
    } else {
        copy(
            descriptionTranslation = resolvedDescriptionTranslation,
            translationDisplayState = resolved.displayState,
            translationBar = translationBarState,
        )
    }
}

private inline fun <T> kotlinx.collections.immutable.ImmutableList<T>.mapTranslationIfChanged(
    transform: (T) -> T,
): kotlinx.collections.immutable.ImmutableList<T> {
    var result: MutableList<T>? = null
    forEachIndexed { index, post ->
        val translated = transform(post)
        if (result != null) {
            result.add(translated)
        } else if (translated !== post) {
            result =
                ArrayList<T>(size).also { copy ->
                    repeat(index) { copy += this[it] }
                    copy += translated
                }
        }
    }
    return result?.toPersistentList() ?: this
}

internal fun UiTimelineV2.translationPayload(): TranslationPayload? =
    when (this) {
        is UiTimelineV2.Feed -> {
            TranslationPayload(
                title = title?.toUiPlainText(sourceLanguages),
                description = description?.toUiPlainText(sourceLanguages),
            )
        }

        is UiTimelineV2.Post -> {
            TranslationPayload(
                content = content.original,
                contentWarning = contentWarning?.original,
            )
        }

        is UiTimelineV2.TimelinePostItem -> {
            displayPost.translationPayload()
        }

        is UiTimelineV2.Gap, is UiTimelineV2.Message -> {
            null
        }

        is UiTimelineV2.User -> {
            null
        }

        is UiTimelineV2.UserList -> {
            null
        }
    }

internal fun UiProfile.translationPayload(): TranslationPayload =
    TranslationPayload(
        description = description,
    )

internal fun TranslationPayload.sourceHash(providerCacheKey: String): String =
    buildString {
        append(providerCacheKey)
        append('\u0000')
        append(encodeJson(TranslationPayload.serializer()))
    }.stableTranslationHash()

private fun UiTimelineV2.platformPostOrNull(): UiTimelineV2.Post? =
    when (this) {
        is UiTimelineV2.Post -> this
        is UiTimelineV2.TimelinePostItem -> displayPost
        else -> null
    }

private fun UiTimelineV2.Post.platformTranslationPayloadOrNull(): TranslationPayload? =
    TranslationPayload(
        content = content.translation,
        contentWarning = contentWarning?.translation,
    ).takeIf { it.content != null || it.contentWarning != null }

internal fun UiTimelineV2.platformTranslationPayload(): TranslationPayload? = platformPostOrNull()?.platformTranslationPayloadOrNull()

internal fun UiTimelineV2.effectiveTranslationCacheKey(
    providerCacheKey: String,
    preferPlatformTranslation: Boolean,
): String {
    if (!preferPlatformTranslation) {
        return providerCacheKey
    }
    val post = platformPostOrNull() ?: return providerCacheKey
    return "platform:${post.platformId}"
}

internal fun DbTranslation.matchesPlatformTranslation(
    source: TranslationPayload,
    platformCacheKey: String,
): Boolean {
    if (sourceHash == source.sourceHash(platformCacheKey)) {
        return true
    }
    // Legacy keys included the translated payload; validate them against the current original.
    val translated = payload ?: return false
    val payloadHash = translated.encodeJson(TranslationPayload.serializer()).stableTranslationHash()
    return sourceHash == source.sourceHash("$platformCacheKey:$payloadHash")
}

private fun DbTranslation?.toDisplayState(): TranslationDisplayState =
    when (this?.status) {
        TranslationStatus.Pending,
        TranslationStatus.Translating,
        -> TranslationDisplayState.Translating

        TranslationStatus.Completed -> TranslationDisplayState.Translated

        TranslationStatus.Failed -> TranslationDisplayState.Failed

        TranslationStatus.Skipped,
        null,
        -> TranslationDisplayState.Hidden
    }

private data class ResolvedTranslationState(
    val translatedPayload: TranslationPayload?,
    val shouldShowTranslated: Boolean,
    val displayState: TranslationDisplayState,
    val canTriggerTranslation: Boolean,
    val suppressedAsUnchangedOrSameLanguage: Boolean,
)

private fun resolveTranslationState(
    translation: DbTranslation?,
    autoDisplayEnabled: Boolean,
): ResolvedTranslationState {
    val displayMode = translation?.displayMode ?: TranslationDisplayMode.Auto
    val translatedPayload = translation?.takeIf { it.status == TranslationStatus.Completed }?.payload
    val shouldShowTranslated =
        translatedPayload != null &&
            when (displayMode) {
                TranslationDisplayMode.Translated -> true
                TranslationDisplayMode.Original -> false
                TranslationDisplayMode.Auto -> autoDisplayEnabled
            }
    val displayState =
        when {
            displayMode == TranslationDisplayMode.Original -> TranslationDisplayState.Hidden
            translation?.status == TranslationStatus.Completed && shouldShowTranslated -> TranslationDisplayState.Translated
            translation?.status == TranslationStatus.Completed -> TranslationDisplayState.Hidden
            else -> translation.toDisplayState()
        }
    val canTriggerTranslation =
        translation?.status != TranslationStatus.Skipped || PreTranslationStoreSupport.canRetrySkippedManually(translation)
    val suppressedAsUnchangedOrSameLanguage =
        translation?.status == TranslationStatus.Skipped &&
            (
                translation.statusReason == PreTranslationStoreSupport.SKIPPED_UNCHANGED_REASON ||
                    translation.statusReason == PreTranslationStoreSupport.SKIPPED_AI_SAME_LANGUAGE_REASON
            )
    return ResolvedTranslationState(
        translatedPayload = translatedPayload,
        shouldShowTranslated = shouldShowTranslated,
        displayState = displayState,
        canTriggerTranslation = canTriggerTranslation,
        suppressedAsUnchangedOrSameLanguage = suppressedAsUnchangedOrSameLanguage,
    )
}

private fun TranslationPayload.sampleText(): String =
    listOfNotNull(contentWarning?.innerText, content?.innerText, title?.innerText, description?.innerText)
        .filter { it.isNotBlank() }
        .joinToString(separator = "\n")

private fun statusTranslationClickEvent(
    accountType: AccountType,
    event: DeeplinkEvent.TranslationEvent,
): ClickEvent =
    ClickEvent.Deeplink(
        DeeplinkEvent(
            accountKey = (accountType as? AccountType.Specific)?.accountKey,
            translationEvent = event,
        ),
    )

private fun profileTranslationClickEvent(event: DeeplinkEvent.TranslationEvent): ClickEvent =
    ClickEvent.Deeplink(
        DeeplinkEvent(
            accountKey = null,
            translationEvent = event,
        ),
    )

private fun kotlinx.collections.immutable.ImmutableList<ActionMenu>.withTranslationMenuAction(
    action: TranslationMenuAction?,
    accountType: AccountType,
    statusKey: MicroBlogKey,
) = if (action == null) {
    this
} else {
    var changed = false
    val mapped =
        map { menu ->
            menu
                .prependTranslationAction(
                    accountType = accountType,
                    statusKey = statusKey,
                    translationAction = action,
                ).also { changed = changed || it !== menu }
        }
    if (!changed) this else mapped.toPersistentList()
}

private fun ActionMenu.prependTranslationAction(
    accountType: AccountType,
    statusKey: MicroBlogKey,
    translationAction: TranslationMenuAction,
): ActionMenu =
    when (this) {
        is ActionMenu.Group -> {
            if (displayItem.text.isMoreMenuText()) {
                val localAction =
                    ActionMenu.Item(
                        text =
                            ActionMenu.Item.Text.Localized(
                                when (translationAction) {
                                    TranslationMenuAction.Retry -> ActionMenu.Item.Text.Localized.Type.RetryTranslation

                                    TranslationMenuAction.Translate,
                                    TranslationMenuAction.TranslateNoop,
                                    -> ActionMenu.Item.Text.Localized.Type.Translate

                                    TranslationMenuAction.ShowOriginal -> ActionMenu.Item.Text.Localized.Type.ShowOriginal
                                },
                            ),
                        clickEvent =
                            when (translationAction) {
                                TranslationMenuAction.TranslateNoop -> {
                                    ClickEvent.Noop
                                }

                                else -> {
                                    statusTranslationClickEvent(
                                        accountType = accountType,
                                        event =
                                            when (translationAction) {
                                                TranslationMenuAction.Retry -> {
                                                    DeeplinkEvent.TranslationEvent.RetryStatus(
                                                        accountType = accountType,
                                                        statusKey = statusKey,
                                                    )
                                                }

                                                TranslationMenuAction.Translate -> {
                                                    DeeplinkEvent.TranslationEvent.TranslateStatus(
                                                        accountType = accountType,
                                                        statusKey = statusKey,
                                                    )
                                                }

                                                TranslationMenuAction.ShowOriginal -> {
                                                    DeeplinkEvent.TranslationEvent.ShowOriginalStatus(
                                                        accountType = accountType,
                                                        statusKey = statusKey,
                                                    )
                                                }

                                                TranslationMenuAction.TranslateNoop -> {
                                                    error("TranslateNoop should use ClickEvent.Noop")
                                                }
                                            },
                                    )
                                }
                            },
                        icon = UiIcon.Translate,
                        actionFamily = PostActionFamily.Translate,
                    )
                if (
                    actions.firstOrNull() == localAction &&
                    actions.drop(1).none { it.isTranslationAction() }
                ) {
                    return this
                }
                copy(
                    actions =
                        (
                            listOf(localAction) +
                                actions.filterNot { it.isTranslationAction() }
                        ).toPersistentList(),
                )
            } else {
                this
            }
        }

        is ActionMenu.Item,
        ActionMenu.Divider,
        -> {
            this
        }
    }

private fun ActionMenu.isTranslationAction(): Boolean {
    val localized = (this as? ActionMenu.Item)?.text as? ActionMenu.Item.Text.Localized
    return localized?.type == ActionMenu.Item.Text.Localized.Type.RetryTranslation ||
        localized?.type == ActionMenu.Item.Text.Localized.Type.Translate ||
        localized?.type == ActionMenu.Item.Text.Localized.Type.ShowOriginal
}

private fun ActionMenu.Item.Text?.isMoreMenuText(): Boolean =
    (this as? ActionMenu.Item.Text.Localized)?.type == ActionMenu.Item.Text.Localized.Type.More

private enum class TranslationMenuAction {
    Retry,
    Translate,
    TranslateNoop,
    ShowOriginal,
}

private fun String.stableTranslationHash(): String {
    var hash = -0x340d631b8c4674c3L
    encodeToByteArray().forEach { byte ->
        hash = hash xor (byte.toLong() and 0xffL)
        hash *= 0x100000001b3L
    }
    return hash.toULong().toString(16)
}

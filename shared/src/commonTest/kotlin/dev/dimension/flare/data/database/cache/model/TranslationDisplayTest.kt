package dev.dimension.flare.data.database.cache.model

import dev.dimension.flare.common.Locale
import dev.dimension.flare.common.decodeJson
import dev.dimension.flare.common.encodeJson
import dev.dimension.flare.data.datasource.microblog.ActionMenu
import dev.dimension.flare.data.datasource.microblog.PostActionFamily
import dev.dimension.flare.data.datasource.microblog.PostActionLayoutConfig
import dev.dimension.flare.data.datasource.microblog.applyPostActionLayout
import dev.dimension.flare.data.translation.PreTranslationStoreSupport
import dev.dimension.flare.data.translation.legacyPlatformSourceHash
import dev.dimension.flare.model.AccountType
import dev.dimension.flare.model.MicroBlogKey
import dev.dimension.flare.ui.model.ClickEvent
import dev.dimension.flare.ui.model.DeeplinkEvent
import dev.dimension.flare.ui.model.TranslationBarState
import dev.dimension.flare.ui.model.TranslationDisplayState
import dev.dimension.flare.ui.model.UiIcon
import dev.dimension.flare.ui.model.UiProfile
import dev.dimension.flare.ui.model.UiTimelineV2
import dev.dimension.flare.ui.model.UiTranslatableText
import dev.dimension.flare.ui.model.createSampleStatus
import dev.dimension.flare.ui.model.createSampleUser
import dev.dimension.flare.ui.render.toUi
import dev.dimension.flare.ui.render.toUiPlainText
import kotlinx.collections.immutable.persistentListOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class TranslationDisplayTest {
    @Test
    fun legacyPlatformCacheRemainsUsableOnlyForItsOriginalLanguageAndPreference() {
        val post =
            createSampleStatus(createSampleUser()).copy(
                platformId = "xQt",
                content = UiTranslatableText("original".toUiPlainText()),
            )
        val source = requireNotNull(post.translationPayload())
        val translated = TranslationPayload(content = "legacy translation".toUiPlainText())
        val translation =
            DbTranslation(
                entityType = TranslationEntityType.Status,
                entityKey = "post",
                targetLanguage = Locale.language,
                sourceHash = source.legacyPlatformSourceHash("xQt", translated),
                status = TranslationStatus.Completed,
                payload = translated,
                updatedAt = 1,
            )
        val options = TranslationDisplayOptions(true, true, "ai", preferPlatformTranslation = true)
        assertNotEquals(source.sourceHash(post.effectiveTranslationCacheKey("ai", true)), translation.sourceHash)
        for (mode in listOf(TranslationDisplayMode.Auto, TranslationDisplayMode.Original)) {
            val expected =
                if (mode ==
                    TranslationDisplayMode.Original
                ) {
                    TranslationDisplayState.Hidden
                } else {
                    TranslationDisplayState.Translated
                }
            for (snapshot in listOf(post, post.copy(content = post.content.copy(translation = "new platform result".toUiPlainText())))) {
                val displayed = snapshot.applyTranslation(options, listOf(translation.copy(displayMode = mode))) as UiTimelineV2.Post
                assertEquals(expected, displayed.translationDisplayState)
                assertEquals("legacy translation", displayed.content.translation?.raw)
            }
        }
        val invalidated =
            listOf(
                post.copy(content = UiTranslatableText("edited original".toUiPlainText())).applyTranslation(options, listOf(translation)),
                post
                    .copy(
                        contentWarning = UiTranslatableText("new warning".toUiPlainText()),
                    ).applyTranslation(options, listOf(translation)),
                post.applyTranslation(options, listOf(translation.copy(targetLanguage = "different-language"))),
                post.applyTranslation(options.copy(preferPlatformTranslation = false), listOf(translation)),
            )
        invalidated.forEach {
            assertEquals(TranslationDisplayState.Hidden, (it as UiTimelineV2.Post).translationDisplayState)
        }
    }

    @Test
    fun stablePlatformCacheRejectsChangedOriginalAndTargetLanguage() {
        val post =
            createSampleStatus(createSampleUser()).copy(
                platformId = "xQt",
                content = UiTranslatableText("original".toUiPlainText()),
            )
        val translation =
            DbTranslation(
                entityType = TranslationEntityType.Status,
                entityKey = "post",
                targetLanguage = Locale.language,
                sourceHash = requireNotNull(post.translationPayload()).sourceHash("platform:xQt"),
                status = TranslationStatus.Completed,
                payload = TranslationPayload(content = "translation".toUiPlainText()),
                updatedAt = 1,
            )
        val options = TranslationDisplayOptions(true, true, "ai", preferPlatformTranslation = true)
        assertEquals(
            TranslationDisplayState.Translated,
            (post.applyTranslation(options, listOf(translation)) as UiTimelineV2.Post).translationDisplayState,
        )
        for (changed in listOf(
            post.copy(content = UiTranslatableText("edited".toUiPlainText())),
            post.copy(platformId = "another-platform"),
        )) {
            assertEquals(
                TranslationDisplayState.Hidden,
                (changed.applyTranslation(options, listOf(translation)) as UiTimelineV2.Post).translationDisplayState,
            )
        }
        assertEquals(
            TranslationDisplayState.Hidden,
            (
                post.applyTranslation(
                    options,
                    listOf(translation.copy(targetLanguage = "different-language")),
                ) as UiTimelineV2.Post
            ).translationDisplayState,
        )
    }

    @Test
    fun changedProviderDoesNotReuseThePreviousProvidersTranslation() {
        val post = createSampleStatus(createSampleUser()).copy(content = UiTranslatableText("original".toUiPlainText()))
        val translation =
            DbTranslation(
                entityType = TranslationEntityType.Status,
                entityKey = "post",
                targetLanguage = Locale.language,
                sourceHash = requireNotNull(post.translationPayload()).sourceHash("ai"),
                status = TranslationStatus.Completed,
                payload = TranslationPayload(content = "old provider".toUiPlainText()),
                updatedAt = 1,
            )
        for (preferPlatform in listOf(false, true)) {
            val displayed =
                post.applyTranslation(
                    TranslationDisplayOptions(true, true, "google-web", preferPlatformTranslation = preferPlatform),
                    listOf(translation),
                ) as UiTimelineV2.Post
            assertEquals(TranslationDisplayState.Hidden, displayed.translationDisplayState)
        }
    }

    @Test
    fun cachedPlatformTranslationSurvivesMissingAndChangedPlatformPayload() {
        val post =
            createSampleStatus(createSampleUser()).copy(
                platformId = "xQt",
                content = UiTranslatableText("original".toUiPlainText(), "platform A".toUiPlainText()),
            )
        val translation =
            DbTranslation(
                entityType = TranslationEntityType.Status,
                entityKey = "post",
                targetLanguage = Locale.language,
                sourceHash = requireNotNull(post.translationPayload()).sourceHash(post.effectiveTranslationCacheKey("ai", true)),
                status = TranslationStatus.Completed,
                payload = TranslationPayload(content = post.content.translation),
                updatedAt = 1,
            )
        val options = TranslationDisplayOptions(true, true, "ai", preferPlatformTranslation = true)
        val snapshots =
            listOf(
                post,
                post.copy(content = post.content.copy(translation = null)),
                post.copy(content = post.content.copy(translation = "platform B".toUiPlainText())),
            )

        snapshots.forEach { snapshot ->
            val displayed = snapshot.applyTranslation(options, listOf(translation)) as UiTimelineV2.Post
            assertEquals(TranslationDisplayState.Translated, displayed.translationDisplayState)
            assertEquals("platform A", displayed.content.translation?.raw)
        }
    }

    @Test
    fun completedProviderTranslationStaysVisibleWhilePlatformTranslationIsImported() {
        val post =
            createSampleStatus(createSampleUser()).copy(
                platformId = "xQt",
                content = UiTranslatableText("original".toUiPlainText(), "platform".toUiPlainText()),
            )
        val translation =
            DbTranslation(
                entityType = TranslationEntityType.Status,
                entityKey = "post",
                targetLanguage = Locale.language,
                sourceHash = requireNotNull(post.translationPayload()).sourceHash("ai"),
                status = TranslationStatus.Completed,
                payload = TranslationPayload(content = "provider".toUiPlainText()),
                updatedAt = 1,
            )

        val displayed =
            post.applyTranslation(
                TranslationDisplayOptions(true, true, "ai", preferPlatformTranslation = true),
                listOf(translation),
            ) as UiTimelineV2.Post

        assertEquals(TranslationDisplayState.Translated, displayed.translationDisplayState)
        assertEquals("provider", displayed.content.translation?.raw)
    }

    @Test
    fun skippedEmptyPostOmitsUnavailableTranslateAction() {
        val post =
            createSampleStatus(createSampleUser()).copy(
                content = UiTranslatableText("".toUiPlainText()),
                actions =
                    persistentListOf(
                        ActionMenu.Group(
                            displayItem =
                                ActionMenu.Item(
                                    icon = UiIcon.More,
                                    text = ActionMenu.Item.Text.Localized(ActionMenu.Item.Text.Localized.Type.More),
                                ),
                            actions = persistentListOf(ActionMenu.Item(icon = UiIcon.Share, actionFamily = PostActionFamily.Share)),
                        ),
                    ),
            )
        val translation =
            DbTranslation(
                entityType = TranslationEntityType.Status,
                entityKey = "post",
                targetLanguage = Locale.language,
                sourceHash = requireNotNull(post.translationPayload()).sourceHash("ai"),
                status = TranslationStatus.Skipped,
                statusReason = PreTranslationStoreSupport.SKIPPED_EMPTY_REASON,
                updatedAt = 1,
            )
        val displayed =
            post.applyTranslation(
                TranslationDisplayOptions(
                    translationEnabled = true,
                    autoDisplayEnabled = true,
                    providerCacheKey = "ai",
                ),
                listOf(translation),
            ) as UiTimelineV2.Post

        val actions =
            displayed.actions.applyPostActionLayout(
                PostActionLayoutConfig(
                    enabled = true,
                    primary = persistentListOf(PostActionFamily.Translate),
                ),
            )

        assertEquals(post.actions, actions)
        assertEquals(post.actions, displayed.actions)
    }

    @Test
    fun selectedTranslationPopulatesWrapperWithoutChangingOriginal() {
        val post =
            createSampleStatus(createSampleUser()).copy(
                platformId = "xQt",
                content =
                    UiTranslatableText(
                        original = "original".toUiPlainText(),
                        translation = "platform translation".toUiPlainText(listOf(Locale.language)),
                    ),
                contentWarning = UiTranslatableText("original cw".toUiPlainText()),
            )
        val sourcePayload = requireNotNull(post.translationPayload())
        val cacheKey = post.effectiveTranslationCacheKey("ai", preferPlatformTranslation = true)
        val translation =
            DbTranslation(
                entityType = TranslationEntityType.Status,
                entityKey = "post",
                targetLanguage = Locale.language,
                sourceHash = sourcePayload.sourceHash(cacheKey),
                status = TranslationStatus.Completed,
                payload = TranslationPayload(content = post.content.translation),
                updatedAt = 1,
            )

        val displayed =
            post.applyTranslation(
                options =
                    TranslationDisplayOptions(
                        translationEnabled = true,
                        autoDisplayEnabled = true,
                        providerCacheKey = "ai",
                        preferPlatformTranslation = true,
                    ),
                translations = listOf(translation),
            ) as dev.dimension.flare.ui.model.UiTimelineV2.Post

        assertEquals("original", displayed.content.original.raw)
        assertEquals("platform translation", displayed.content.translation?.raw)
        assertEquals("original cw", displayed.contentWarning?.original?.raw)
        assertNull(displayed.contentWarning?.translation)
        assertEquals(TranslationDisplayState.Translated, displayed.translationDisplayState)
    }

    @Test
    fun originalModeKeepsTranslationAvailableButDoesNotDisplayIt() {
        val post =
            createSampleStatus(createSampleUser()).copy(
                content = UiTranslatableText("original".toUiPlainText()),
            )
        val payload = requireNotNull(post.translationPayload())
        val translation =
            DbTranslation(
                entityType = TranslationEntityType.Status,
                entityKey = "post",
                targetLanguage = Locale.language,
                sourceHash = payload.sourceHash("ai"),
                status = TranslationStatus.Completed,
                displayMode = TranslationDisplayMode.Original,
                payload = TranslationPayload(content = "translated".toUiPlainText()),
                updatedAt = 1,
            )

        val displayed =
            post.applyTranslation(
                TranslationDisplayOptions(
                    translationEnabled = true,
                    autoDisplayEnabled = true,
                    providerCacheKey = "ai",
                ),
                listOf(translation),
            ) as dev.dimension.flare.ui.model.UiTimelineV2.Post

        assertEquals("original", displayed.content.original.raw)
        assertEquals("translated", displayed.content.translation?.raw)
        assertEquals(TranslationDisplayState.Hidden, displayed.translationDisplayState)
    }

    @Test
    fun originalChoiceHidesInFlightTranslationAndCanBeReenabled() {
        val post = createSampleStatus(createSampleUser()).copy(content = UiTranslatableText("original".toUiPlainText()))
        val payload = requireNotNull(post.translationPayload())
        val options = TranslationDisplayOptions(true, true, "ai")
        for (status in listOf(TranslationStatus.Pending, TranslationStatus.Translating)) {
            val translation =
                DbTranslation(
                    entityType = TranslationEntityType.Status,
                    entityKey = "post",
                    targetLanguage = Locale.language,
                    sourceHash = payload.sourceHash("ai"),
                    status = status,
                    displayMode = TranslationDisplayMode.Original,
                    updatedAt = 1,
                )
            val original = post.applyTranslation(options, listOf(translation)) as UiTimelineV2.Post
            assertEquals("original", original.content.original.raw)
            assertEquals(TranslationDisplayState.Hidden, original.translationDisplayState)
            val enabled =
                post.applyTranslation(
                    options,
                    listOf(translation.copy(displayMode = TranslationDisplayMode.Translated)),
                ) as UiTimelineV2.Post
            assertEquals(TranslationDisplayState.Translating, enabled.translationDisplayState)
        }
    }

    @Test
    fun postApplyTranslationPopulatesTranslationBarAndRenderHashForAllStates() {
        val targetLanguage = "en"
        val options =
            TranslationDisplayOptions(
                translationEnabled = true,
                autoDisplayEnabled = true,
                providerCacheKey = "ai",
                targetLanguage = targetLanguage,
            )
        val user = createSampleUser()
        val accountType = AccountType.Specific(user.key)
        val moreMenu =
            ActionMenu.Group(
                displayItem =
                    ActionMenu.Item(
                        icon = UiIcon.More,
                        text = ActionMenu.Item.Text.Localized(ActionMenu.Item.Text.Localized.Type.More),
                    ),
                actions = persistentListOf(ActionMenu.Item(icon = UiIcon.Share, actionFamily = PostActionFamily.Share)),
            )

        val foreignPost =
            createSampleStatus(user).copy(
                accountType = accountType,
                sourceLanguages = persistentListOf("ja"),
                content = UiTranslatableText("こんにちは世界".toUiPlainText(listOf("ja"))),
                actions = persistentListOf(moreMenu),
            )
        val sameLanguagePost =
            createSampleStatus(user).copy(
                accountType = accountType,
                sourceLanguages = persistentListOf("en"),
                content = UiTranslatableText("Hello world".toUiPlainText(listOf("en"))),
            )
        val guestForeignPost =
            foreignPost.copy(
                accountType = AccountType.Guest,
                actions = persistentListOf(moreMenu),
            )

        val idle = foreignPost.applyTranslation(options, emptyList()) as UiTimelineV2.Post
        assertEquals(TranslationBarState.Status.Idle, idle.translationBar?.status)
        assertEquals("ja", idle.translationBar?.sourceLanguageCode)
        assertEquals(
            DeeplinkEvent.TranslationEvent.TranslateStatus(accountType, foreignPost.statusKey),
            parseTranslationEvent(idle.translationBar?.clickEvent),
        )
        assertNotEquals(foreignPost.renderHash, idle.renderHash)

        val guestIdle = guestForeignPost.applyTranslation(options, emptyList()) as UiTimelineV2.Post
        assertEquals(
            DeeplinkEvent.TranslationEvent.TranslateStatus(AccountType.Guest, guestForeignPost.statusKey),
            parseTranslationEvent(guestIdle.translationBar?.clickEvent),
        )
        val guestMore = assertIs<ActionMenu.Group>(guestIdle.actions.single())
        val guestTranslateAction = assertIs<ActionMenu.Item>(guestMore.actions.first())
        assertEquals(PostActionFamily.Translate, guestTranslateAction.actionFamily)
        assertEquals(
            DeeplinkEvent.TranslationEvent.TranslateStatus(AccountType.Guest, guestForeignPost.statusKey),
            parseTranslationEvent(guestTranslateAction.clickEvent),
        )

        val sameLang = sameLanguagePost.applyTranslation(options, emptyList()) as UiTimelineV2.Post
        assertNull(sameLang.translationBar)

        val payloadHash = requireNotNull(foreignPost.translationPayload()).sourceHash("ai")
        val translating =
            foreignPost.applyTranslation(
                options,
                listOf(
                    DbTranslation(
                        entityType = TranslationEntityType.Status,
                        entityKey = "post",
                        targetLanguage = targetLanguage,
                        sourceHash = payloadHash,
                        status = TranslationStatus.Translating,
                        updatedAt = 1,
                    ),
                ),
            ) as UiTimelineV2.Post
        assertEquals(TranslationBarState.Status.Translating, translating.translationBar?.status)
        assertEquals(ClickEvent.Noop, translating.translationBar?.clickEvent)
        assertNotEquals(idle.renderHash, translating.renderHash)

        val translatedFromPlatform =
            foreignPost.applyTranslation(
                options,
                listOf(
                    DbTranslation(
                        entityType = TranslationEntityType.Status,
                        entityKey = "post",
                        targetLanguage = targetLanguage,
                        sourceHash = payloadHash,
                        status = TranslationStatus.Completed,
                        payload =
                            TranslationPayload(
                                content = "Hello world".toUiPlainText(listOf(targetLanguage)),
                                detectedSourceLanguage = "fr",
                            ),
                        updatedAt = 2,
                    ),
                ),
            ) as UiTimelineV2.Post
        assertEquals(TranslationBarState.Status.Translated, translatedFromPlatform.translationBar?.status)
        assertEquals("ja", translatedFromPlatform.translationBar?.sourceLanguageCode)
        assertEquals(Locale.displayLanguageName("ja"), translatedFromPlatform.translationBar?.sourceLanguageDisplayName)
        assertEquals("fr", translatedFromPlatform.detectedSourceLanguage)
        assertEquals(
            DeeplinkEvent.TranslationEvent.ShowOriginalStatus(accountType, foreignPost.statusKey),
            parseTranslationEvent(translatedFromPlatform.translationBar?.clickEvent),
        )
        assertNotEquals(translating.renderHash, translatedFromPlatform.renderHash)

        val noPlatformLangPost = foreignPost.copy(sourceLanguages = persistentListOf())
        val noPlatformHash = requireNotNull(noPlatformLangPost.translationPayload()).sourceHash("ai")
        val translatedFromProvider =
            noPlatformLangPost.applyTranslation(
                options,
                listOf(
                    DbTranslation(
                        entityType = TranslationEntityType.Status,
                        entityKey = "post",
                        targetLanguage = targetLanguage,
                        sourceHash = noPlatformHash,
                        status = TranslationStatus.Completed,
                        payload =
                            TranslationPayload(
                                content = "Hello world".toUiPlainText(listOf(targetLanguage)),
                                detectedSourceLanguage = "fr",
                            ),
                        updatedAt = 2,
                    ),
                ),
            ) as UiTimelineV2.Post
        assertEquals("fr", translatedFromProvider.detectedSourceLanguage)
        assertEquals("fr", translatedFromProvider.translationBar?.sourceLanguageCode)
        assertEquals(Locale.displayLanguageName("fr"), translatedFromProvider.translationBar?.sourceLanguageDisplayName)

        val translatedFromDetector =
            noPlatformLangPost.applyTranslation(
                options,
                listOf(
                    DbTranslation(
                        entityType = TranslationEntityType.Status,
                        entityKey = "post",
                        targetLanguage = targetLanguage,
                        sourceHash = noPlatformHash,
                        status = TranslationStatus.Completed,
                        payload =
                            TranslationPayload(
                                content = "Hello world".toUiPlainText(listOf(targetLanguage)),
                                detectedSourceLanguage = null,
                            ),
                        updatedAt = 2,
                    ),
                ),
            ) as UiTimelineV2.Post
        assertNull(translatedFromDetector.detectedSourceLanguage)
        assertEquals("ja", translatedFromDetector.translationBar?.sourceLanguageCode)
        assertEquals(Locale.displayLanguageName("ja"), translatedFromDetector.translationBar?.sourceLanguageDisplayName)

        val failed =
            foreignPost.applyTranslation(
                options,
                listOf(
                    DbTranslation(
                        entityType = TranslationEntityType.Status,
                        entityKey = "post",
                        targetLanguage = targetLanguage,
                        sourceHash = payloadHash,
                        status = TranslationStatus.Failed,
                        updatedAt = 3,
                    ),
                ),
            ) as UiTimelineV2.Post
        assertEquals(TranslationBarState.Status.Failed, failed.translationBar?.status)
        assertEquals(
            DeeplinkEvent.TranslationEvent.RetryStatus(accountType, foreignPost.statusKey),
            parseTranslationEvent(failed.translationBar?.clickEvent),
        )

        for (reason in listOf(
            PreTranslationStoreSupport.SKIPPED_UNCHANGED_REASON,
            PreTranslationStoreSupport.SKIPPED_AI_SAME_LANGUAGE_REASON,
        )) {
            val suppressed =
                foreignPost.applyTranslation(
                    options,
                    listOf(
                        DbTranslation(
                            entityType = TranslationEntityType.Status,
                            entityKey = "post",
                            targetLanguage = targetLanguage,
                            sourceHash = payloadHash,
                            status = TranslationStatus.Skipped,
                            statusReason = reason,
                            updatedAt = 4,
                        ),
                    ),
                ) as UiTimelineV2.Post
            assertNull(suppressed.translationBar)
            assertTrue(suppressed.translationSuppressed)
            assertFalse(suppressed.canTriggerTranslation)
        }

        val excludedSkipped =
            foreignPost.applyTranslation(
                options,
                listOf(
                    DbTranslation(
                        entityType = TranslationEntityType.Status,
                        entityKey = "post",
                        targetLanguage = targetLanguage,
                        sourceHash = payloadHash,
                        status = TranslationStatus.Skipped,
                        statusReason = PreTranslationStoreSupport.SKIPPED_EXCLUDED_LANGUAGE_REASON,
                        updatedAt = 5,
                    ),
                ),
            ) as UiTimelineV2.Post
        assertEquals(TranslationBarState.Status.Idle, excludedSkipped.translationBar?.status)

        val untaggedSameLangPost =
            createSampleStatus(user).copy(
                accountType = accountType,
                sourceLanguages = persistentListOf(),
                content = UiTranslatableText("This is an English post that might be misdetected".toUiPlainText()),
                actions = persistentListOf(moreMenu),
            )
        val untaggedSameLangHash = requireNotNull(untaggedSameLangPost.translationPayload()).sourceHash("ai")
        val taggedSameLangPost = sameLanguagePost.copy(actions = persistentListOf(moreMenu))
        val taggedSameLangHash = requireNotNull(taggedSameLangPost.translationPayload()).sourceHash("ai")
        for ((post, hash) in listOf(taggedSameLangPost to taggedSameLangHash, untaggedSameLangPost to untaggedSameLangHash)) {
            val sameLangSkipped =
                post.applyTranslation(
                    options,
                    listOf(
                        DbTranslation(
                            entityType = TranslationEntityType.Status,
                            entityKey = "post",
                            targetLanguage = targetLanguage,
                            sourceHash = hash,
                            status = TranslationStatus.Skipped,
                            statusReason = PreTranslationStoreSupport.SKIPPED_SAME_LANGUAGE_REASON,
                            updatedAt = 6,
                        ),
                    ),
                ) as UiTimelineV2.Post
            assertNull(sameLangSkipped.translationBar)
            val moreGroup = assertIs<ActionMenu.Group>(sameLangSkipped.actions.single())
            val menuAction = assertIs<ActionMenu.Item>(moreGroup.actions.first())
            assertEquals(PostActionFamily.Translate, menuAction.actionFamily)
            assertEquals(
                DeeplinkEvent.TranslationEvent.TranslateStatus(accountType, post.statusKey),
                parseTranslationEvent(menuAction.clickEvent),
            )
        }

        for (reason in listOf(
            PreTranslationStoreSupport.SKIPPED_UNCHANGED_REASON,
            PreTranslationStoreSupport.SKIPPED_NON_TRANSLATABLE_ONLY_REASON,
        )) {
            val nonRetryableSkipped =
                foreignPost.applyTranslation(
                    options,
                    listOf(
                        DbTranslation(
                            entityType = TranslationEntityType.Status,
                            entityKey = "post",
                            targetLanguage = targetLanguage,
                            sourceHash = payloadHash,
                            status = TranslationStatus.Skipped,
                            statusReason = reason,
                            updatedAt = 7,
                        ),
                    ),
                ) as UiTimelineV2.Post
            assertNull(nonRetryableSkipped.translationBar)
            assertEquals(foreignPost.actions, nonRetryableSkipped.actions)
        }
    }

    @Test
    fun postApplyTranslationPropagatesTranslationBarIntoQuotesAndReplyPreview() {
        val user = createSampleUser()
        val accountType = AccountType.Specific(user.key)
        val rootPost =
            createSampleStatus(user).copy(
                accountType = accountType,
                statusKey = MicroBlogKey("root", "example.com"),
                sourceLanguages = persistentListOf("ja"),
                content = UiTranslatableText("元の投稿".toUiPlainText(listOf("ja"))),
            )
        val quotePost =
            createSampleStatus(user).copy(
                accountType = accountType,
                statusKey = MicroBlogKey("quote", "example.com"),
                sourceLanguages = persistentListOf("fr"),
                content = UiTranslatableText("Bonjour le monde".toUiPlainText(listOf("fr"))),
            )
        val replyPost =
            createSampleStatus(user).copy(
                accountType = accountType,
                statusKey = MicroBlogKey("reply", "example.com"),
                sourceLanguages = persistentListOf("de"),
                content = UiTranslatableText("Hallo Welt".toUiPlainText(listOf("de"))),
            )
        val item =
            UiTimelineV2.TimelinePostItem(
                post = rootPost,
                presentation =
                    UiTimelineV2.PostPresentation(
                        quotes = persistentListOf(quotePost),
                        replyPreview = UiTimelineV2.ReplyPreview(persistentListOf(replyPost)),
                    ),
            )
        val options =
            TranslationDisplayOptions(
                translationEnabled = true,
                autoDisplayEnabled = true,
                providerCacheKey = "ai",
                targetLanguage = "en",
            )
        val quoteTranslation =
            DbTranslation(
                entityType = TranslationEntityType.Status,
                entityKey = "quote",
                targetLanguage = "en",
                sourceHash = requireNotNull(quotePost.translationPayload()).sourceHash("ai"),
                status = TranslationStatus.Completed,
                payload =
                    TranslationPayload(
                        content = "Hello world".toUiPlainText(listOf("en")),
                        detectedSourceLanguage = "fr",
                    ),
                updatedAt = 1,
            )

        val updated =
            item.applyTranslation(options) { _, statusKey ->
                if (statusKey == quotePost.statusKey) listOf(quoteTranslation) else emptyList()
            } as UiTimelineV2.TimelinePostItem

        assertEquals(TranslationBarState.Status.Idle, updated.post.translationBar?.status)
        assertEquals(TranslationBarState.Status.Translated, updated.presentation.quotes.single().translationBar?.status)
        assertEquals("fr", updated.presentation.quotes.single().translationBar?.sourceLanguageCode)
        assertEquals(
            TranslationBarState.Status.Idle,
            updated.presentation.replyPreview
                ?.items
                ?.single()
                ?.translationBar
                ?.status,
        )
        assertEquals(
            "de",
            updated.presentation.replyPreview
                ?.items
                ?.single()
                ?.translationBar
                ?.sourceLanguageCode,
        )
        assertNotEquals(item.renderHash, updated.renderHash)
    }

    @Test
    fun postApplyTranslationDisabledLeavesTranslationBarNull() {
        val user = createSampleUser()
        val foreignPost =
            createSampleStatus(user).copy(
                sourceLanguages = persistentListOf("ja"),
                content = UiTranslatableText("こんにちは世界".toUiPlainText(listOf("ja"))),
            )

        val displayed =
            foreignPost.applyTranslation(
                TranslationDisplayOptions(
                    translationEnabled = false,
                    autoDisplayEnabled = true,
                    providerCacheKey = "ai",
                    targetLanguage = "en",
                ),
                emptyList(),
            ) as UiTimelineV2.Post

        assertNull(displayed.translationBar)
        assertEquals(TranslationDisplayState.Hidden, displayed.translationDisplayState)
    }

    @Test
    fun feedApplyTranslationRespectsDisplayModesPreservesOriginalsAndUpdatesRenderHash() {
        val accountKey = MicroBlogKey("acct", "example.com")
        val specificAccount = AccountType.Specific(accountKey)
        val guestFeed =
            UiTimelineV2.Feed(
                title = "こんにちは世界",
                description = "日本語の説明文です",
                url = "https://example.com/rss/1",
                sourceLanguages = persistentListOf("ja"),
                createdAt = Instant.fromEpochMilliseconds(1_000L).toUi(),
                source = UiTimelineV2.Feed.Source(name = "RSS", icon = null),
                accountType = AccountType.Guest,
            )
        val specificFeed = guestFeed.copy(accountType = specificAccount)
        val payloadHash = requireNotNull(guestFeed.translationPayload()).sourceHash("ai")
        val completed =
            DbTranslation(
                entityType = TranslationEntityType.Status,
                entityKey = "feed",
                targetLanguage = "en",
                sourceHash = payloadHash,
                status = TranslationStatus.Completed,
                displayMode = TranslationDisplayMode.Auto,
                payload =
                    TranslationPayload(
                        title = "Hello world".toUiPlainText(listOf("en")),
                        description = "Japanese description".toUiPlainText(listOf("en")),
                        detectedSourceLanguage = "ja",
                    ),
                updatedAt = 1,
            )

        val autoHiddenOptions =
            TranslationDisplayOptions(
                translationEnabled = true,
                autoDisplayEnabled = false,
                providerCacheKey = "ai",
                targetLanguage = "en",
            )
        val autoShownOptions = autoHiddenOptions.copy(autoDisplayEnabled = true)

        val autoHidden = guestFeed.applyTranslation(autoHiddenOptions, listOf(completed)) as UiTimelineV2.Feed
        assertEquals(TranslationDisplayState.Hidden, autoHidden.translationDisplayState)
        assertEquals(TranslationBarState.Status.Idle, autoHidden.translationBar?.status)
        assertEquals(
            DeeplinkEvent.TranslationEvent.TranslateStatus(AccountType.Guest, guestFeed.statusKey),
            parseTranslationEvent(autoHidden.translationBar?.clickEvent),
        )
        assertEquals("こんにちは世界", autoHidden.title)
        assertEquals("日本語の説明文です", autoHidden.description)
        assertEquals("こんにちは世界", autoHidden.visibleTitle(showOriginal = false))
        assertEquals("日本語の説明文です", autoHidden.visibleDescription(showOriginal = false))
        assertNotEquals(guestFeed.renderHash, autoHidden.renderHash)

        val manualTranslated =
            specificFeed.applyTranslation(
                autoHiddenOptions,
                listOf(completed.copy(displayMode = TranslationDisplayMode.Translated)),
            ) as UiTimelineV2.Feed
        assertEquals(TranslationDisplayState.Translated, manualTranslated.translationDisplayState)
        assertEquals(TranslationBarState.Status.Translated, manualTranslated.translationBar?.status)
        assertEquals(
            DeeplinkEvent.TranslationEvent.ShowOriginalStatus(specificAccount, specificFeed.statusKey),
            parseTranslationEvent(manualTranslated.translationBar?.clickEvent),
        )
        assertEquals("こんにちは世界", manualTranslated.title)
        assertEquals("日本語の説明文です", manualTranslated.description)
        assertEquals("Hello world", manualTranslated.translatedTitle)
        assertEquals("Japanese description", manualTranslated.translatedDescription)
        assertEquals("Hello world", manualTranslated.visibleTitle(showOriginal = false))
        assertEquals("こんにちは世界\nHello world", manualTranslated.visibleTitle(showOriginal = true))
        assertEquals(listOf("Hello world"), manualTranslated.visibleTitleParts(showOriginal = false))
        assertEquals(listOf("こんにちは世界", "Hello world"), manualTranslated.visibleTitleParts(showOriginal = true))
        assertEquals("Japanese description", manualTranslated.visibleDescription(showOriginal = false))
        assertEquals("日本語の説明文です\nJapanese description", manualTranslated.visibleDescription(showOriginal = true))
        assertEquals(listOf("Japanese description"), manualTranslated.visibleDescriptionParts(showOriginal = false))
        assertEquals(listOf("日本語の説明文です", "Japanese description"), manualTranslated.visibleDescriptionParts(showOriginal = true))
        val blankTranslated = manualTranslated.copy(translatedTitle = "", translatedDescription = "   ")
        assertEquals(listOf("こんにちは世界"), blankTranslated.visibleTitleParts(showOriginal = true))
        assertEquals(listOf("日本語の説明文です"), blankTranslated.visibleDescriptionParts(showOriginal = true))
        assertNotEquals(autoHidden.renderHash, manualTranslated.renderHash)

        val originalMode =
            guestFeed.applyTranslation(
                autoShownOptions,
                listOf(completed.copy(displayMode = TranslationDisplayMode.Original)),
            ) as UiTimelineV2.Feed
        assertEquals(TranslationDisplayState.Hidden, originalMode.translationDisplayState)
        assertEquals(TranslationBarState.Status.Idle, originalMode.translationBar?.status)
        assertEquals("こんにちは世界", originalMode.visibleTitle(showOriginal = true))
        assertEquals("日本語の説明文です", originalMode.visibleDescription(showOriginal = true))

        val autoShown = guestFeed.applyTranslation(autoShownOptions, listOf(completed)) as UiTimelineV2.Feed
        assertEquals(TranslationDisplayState.Translated, autoShown.translationDisplayState)
        assertEquals("Hello world", autoShown.visibleTitle(showOriginal = false))
    }

    @Test
    fun profileApplyTranslationSupportsManualModePreservesOriginalAndPopulatesTranslationBar() {
        val profile =
            createSampleUser().copy(
                sourceLanguages = persistentListOf("ja"),
                description = "こんにちは世界".toUiPlainText(listOf("ja")),
            )
        val payloadHash = profile.translationPayload().sourceHash("ai")
        val options =
            TranslationDisplayOptions(
                translationEnabled = true,
                autoDisplayEnabled = false,
                providerCacheKey = "ai",
                targetLanguage = "en",
            )

        val idle = profile.applyTranslation(options, null)
        assertEquals(TranslationDisplayState.Hidden, idle.translationDisplayState)
        assertEquals(TranslationBarState.Status.Idle, idle.translationBar?.status)
        assertEquals("ja", idle.translationBar?.sourceLanguageCode)
        assertEquals(
            DeeplinkEvent.TranslationEvent.TranslateProfile(profile.key),
            parseTranslationEvent(idle.translationBar?.clickEvent),
        )

        val completed =
            DbTranslation(
                entityType = TranslationEntityType.Profile,
                entityKey = profile.translationEntityKey(),
                targetLanguage = "en",
                sourceHash = payloadHash,
                status = TranslationStatus.Completed,
                displayMode = TranslationDisplayMode.Translated,
                payload =
                    TranslationPayload(
                        description = "Hello world".toUiPlainText(listOf("en")),
                        detectedSourceLanguage = "ja",
                    ),
                updatedAt = 1,
            )
        val translated = profile.applyTranslation(options, completed)
        assertEquals(TranslationDisplayState.Translated, translated.translationDisplayState)
        assertEquals("こんにちは世界", translated.description?.raw)
        assertEquals("Hello world", translated.descriptionTranslation?.raw)
        assertEquals(listOf("Hello world"), translated.visibleDescriptions(showOriginal = false).map { it.raw })
        assertEquals(listOf("こんにちは世界", "Hello world"), translated.visibleDescriptions(showOriginal = true).map { it.raw })
        assertEquals(TranslationBarState.Status.Translated, translated.translationBar?.status)
        assertEquals(Locale.displayLanguageName("ja"), translated.translationBar?.sourceLanguageDisplayName)
        assertEquals(
            DeeplinkEvent.TranslationEvent.ShowOriginalProfile(profile.key),
            parseTranslationEvent(translated.translationBar?.clickEvent),
        )

        val failed =
            profile.applyTranslation(
                options,
                completed.copy(status = TranslationStatus.Failed, payload = null),
            )
        assertEquals(TranslationBarState.Status.Failed, failed.translationBar?.status)
        assertEquals(
            DeeplinkEvent.TranslationEvent.RetryProfile(profile.key),
            parseTranslationEvent(failed.translationBar?.clickEvent),
        )
    }

    @Test
    fun legacyJsonWithoutTransientTranslationFieldsDecodesWithNullDefaults() {
        val profile = createSampleUser().copy(description = "Original bio".toUiPlainText())
        val post = createSampleStatus(profile)
        val feed =
            UiTimelineV2.Feed(
                title = "Feed title",
                description = "Feed description",
                url = "https://example.com/feed",
                createdAt = Instant.fromEpochMilliseconds(1_000L).toUi(),
                source = UiTimelineV2.Feed.Source(name = "RSS", icon = null),
                accountType = AccountType.Guest,
            )

        val postJson = post.encodeJson(UiTimelineV2.Post.serializer())
        val feedJson = feed.encodeJson(UiTimelineV2.Feed.serializer())
        val profileJson = profile.encodeJson(UiProfile.serializer())

        assertFalse(postJson.contains("translationBar"))
        assertFalse(postJson.contains("detectedSourceLanguage"))
        assertFalse(feedJson.contains("translationBar"))
        assertFalse(feedJson.contains("translatedTitle"))
        assertFalse(feedJson.contains("translatedDescription"))
        assertFalse(profileJson.contains("translationBar"))
        assertFalse(profileJson.contains("descriptionTranslation"))

        val decodedPost = postJson.decodeJson(UiTimelineV2.Post.serializer())
        val decodedFeed = feedJson.decodeJson(UiTimelineV2.Feed.serializer())
        val decodedProfile = profileJson.decodeJson(UiProfile.serializer())

        assertNull(decodedPost.translationBar)
        assertNull(decodedPost.detectedSourceLanguage)
        assertNull(decodedFeed.translationBar)
        assertNull(decodedFeed.translatedTitle)
        assertNull(decodedFeed.translatedDescription)
        assertNull(decodedProfile.translationBar)
        assertNull(decodedProfile.descriptionTranslation)
        assertTrue(decodedPost.content.original.raw.isNotEmpty())
        assertEquals("Original bio", decodedProfile.description?.raw)
    }

    private fun parseTranslationEvent(clickEvent: ClickEvent?): DeeplinkEvent.TranslationEvent? {
        val deeplink = assertIs<ClickEvent.Deeplink>(clickEvent)
        return assertNotNull(DeeplinkEvent.parse(deeplink.url)?.translationEvent)
    }
}

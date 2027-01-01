package dev.dimension.flare.ui.presenter.gallery

import dev.dimension.flare.data.database.cache.model.TranslationPayload
import dev.dimension.flare.data.datasource.microblog.datasource.GalleryDetail
import dev.dimension.flare.data.datastore.AppDataStore
import dev.dimension.flare.data.model.ProxyRef
import dev.dimension.flare.data.network.ai.AiCompletionService
import dev.dimension.flare.data.translation.AiPlaceholderTranslationSupport
import dev.dimension.flare.data.translation.PreTranslationContentRules
import dev.dimension.flare.data.translation.TranslationPromptFormatter
import dev.dimension.flare.data.translation.TranslationProvider
import dev.dimension.flare.data.translation.TranslationResponseSanitizer
import dev.dimension.flare.ui.model.TranslationDisplayState
import dev.dimension.flare.ui.model.withProxy
import dev.dimension.flare.ui.render.RenderContent
import dev.dimension.flare.ui.render.RenderRun
import dev.dimension.flare.ui.render.UiRichText
import dev.dimension.flare.ui.render.applyTranslationDocument
import dev.dimension.flare.ui.render.decodeTranslationDocument
import dev.dimension.flare.ui.render.plainText
import dev.dimension.flare.ui.render.toTranslationDocument
import dev.dimension.flare.ui.render.toTranslationJson
import dev.dimension.flare.ui.render.toUiPlainText
import dev.dimension.flare.ui.render.uiRichTextOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.coroutines.flow.first

internal data class TranslatedGalleryResult(
    val detail: GalleryDetail,
    val detectedSourceLanguage: String?,
)

internal suspend fun translateGalleryDetail(
    detail: GalleryDetail,
    targetLanguage: String,
    appDataStore: AppDataStore,
    aiCompletionService: AiCompletionService,
): TranslatedGalleryResult {
    val settings = appDataStore.appSettingsStore.data.first()
    val fields =
        buildList {
            add(detail.title.toGalleryRenderText())
            detail.content?.renderRuns?.let(::addAll)
        }
    val combined = uiRichTextOf(fields)
    val document = combined.toTranslationDocument(targetLanguage)
    if (document.blocks.isEmpty()) {
        return TranslatedGalleryResult(detail = detail, detectedSourceLanguage = null)
    }
    val promptTemplate = AiPlaceholderTranslationSupport.buildPromptTemplate(document)
    val response =
        TranslationProvider.translateDocumentJson(
            settings = settings,
            aiCompletionService = aiCompletionService,
            sourceTemplate = promptTemplate,
            sourceJson = combined.toTranslationJson(targetLanguage),
            targetLanguage = targetLanguage,
            prompt = TranslationPromptFormatter.buildTranslatePrompt(settings, targetLanguage, promptTemplate),
        )
    val cleaned = TranslationResponseSanitizer.clean(requireNotNull(response) { "Translation returned empty response" })
    val translatedDocument = decodeTranslationDocument(cleaned)
    val translatedRuns = combined.applyTranslationDocument(translatedDocument).renderRuns
    val translatedTitle = (translatedRuns.first() as RenderContent.Text).plainText()
    val proxy = ProxyRef.forAccountType(detail.accountType)
    val translatedContent =
        detail.content?.let {
            uiRichTextOf(
                renderRuns = translatedRuns.drop(1),
                sourceLanguages = listOf(targetLanguage),
            ).withProxy(proxy)
        }
    return TranslatedGalleryResult(
        detail =
            detail.copy(
                translation =
                    GalleryDetail.Translation(
                        title = translatedTitle,
                        content = translatedContent,
                        state = TranslationDisplayState.Translated,
                        detectedSourceLanguage = translatedDocument.detectedSourceLanguage,
                    ),
            ),
        detectedSourceLanguage = translatedDocument.detectedSourceLanguage,
    )
}

internal fun GalleryDetail.translationSampleText(): String =
    buildList {
        if (title.isNotBlank()) add(title)
        content?.innerText?.takeIf { it.isNotBlank() }?.let(::add)
    }.joinToString(separator = "\n")

internal fun GalleryDetail.hasTranslatableContent(): Boolean {
    val fields =
        buildList {
            if (title.isNotBlank()) add(title.toGalleryRenderText())
            content?.renderRuns?.let(::addAll)
        }
    return fields.isNotEmpty() && !PreTranslationContentRules.isNonTranslatableOnly(TranslationPayload(content = uiRichTextOf(fields)))
}

private fun String.toGalleryRenderText(): RenderContent.Text = toUiPlainText().renderRuns.single() as RenderContent.Text

internal fun GalleryDetail.withTranslation(showOriginal: Boolean): GalleryDetail {
    val translated = translation?.takeIf { it.state == TranslationDisplayState.Translated } ?: return this
    return copy(
        title =
            translated.title?.let {
                if (showOriginal && title.isNotBlank() && title != it) "$title\n$it" else it
            } ?: title,
        content =
            translated.content?.withOriginalTagLabels(content)?.let {
                val original = content
                if (showOriginal && original != null && !original.isEmpty && original != it) {
                    uiRichTextOf(
                        renderRuns = original.renderRuns + it.renderRuns,
                        raw = "${original.raw}\n\n${it.raw}",
                        innerText = "${original.innerText}\n\n${it.innerText}",
                    )
                } else {
                    it
                }
            } ?: content,
    )
}

private fun UiRichText.withOriginalTagLabels(original: UiRichText?): UiRichText {
    val tags =
        original
            ?.renderRuns
            ?.filterIsInstance<RenderContent.Text>()
            ?.flatMap { it.runs }
            ?.filterIsInstance<RenderRun.Text>()
            ?.filter { it.text.startsWith('#') && !it.style.link.isNullOrBlank() }
            ?.associate { it.style.link to it.text }
            .orEmpty()
    if (tags.isEmpty()) return this
    // Existing post caches can contain partially translated tag names.
    val contents =
        renderRuns.map { block ->
            if (block is RenderContent.Text) {
                block.copy(
                    runs =
                        block.runs
                            .map { run ->
                                if (run is RenderRun.Text) tags[run.style.link]?.let { run.copy(text = it) } ?: run else run
                            }.toImmutableList(),
                )
            } else {
                block
            }
        }
    return if (contents == renderRuns) this else uiRichTextOf(contents)
}

package dev.dimension.flare.data.network.rss

import androidx.compose.runtime.Immutable
import com.fleeksoft.ksoup.Ksoup
import com.fleeksoft.ksoup.nodes.Element
import dev.dimension.flare.data.network.ktorClient
import dev.dimension.flare.data.repository.tryRun
import dev.dimension.flare.ui.render.UiDateTime
import dev.dimension.flare.ui.render.parseHtml
import dev.dimension.flare.ui.render.toUi
import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import moe.tlaster.readability.Readability
import kotlin.experimental.ExperimentalObjCRefinement
import kotlin.native.HiddenFromObjC
import kotlin.time.Instant

internal class Readability(
    private val client: HttpClient = ktorClient(),
    private val parserDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    suspend fun extract(url: String): DocumentData =
        withTimeoutOrNull(15_000) {
            val response = client.get(url) { expectSuccess = true }
            val html = response.bodyAsText()
            withContext(parserDispatcher) {
                val article =
                    Readability(
                        html,
                        response.call.request.url
                            .toString(),
                    ).parse()
                        ?: throw ArticleExtractionException()
                if (!article.content.hasRssContent()) throw ArticleExtractionException()
                DocumentData(
                    title = article.title,
                    content = article.content,
                    textContent = article.textContent,
                    length = article.length,
                    excerpt = article.excerpt,
                    byline = article.byline,
                    dir = article.dir,
                    siteName = article.siteName,
                    lang = article.lang,
                    publishedTime = article.publishedTime,
                )
            }
        } ?: throw ArticleTimeoutException()

    suspend fun load(
        url: String,
        descriptionHtml: String? = null,
        title: String? = null,
        fallbackHtml: String? = null,
    ): DocumentData {
        if (descriptionHtml != null) {
            return withContext(parserDispatcher) { embeddedDocument(descriptionHtml, title, url) } ?: throw ArticleExtractionException()
        }
        return try {
            extract(url)
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: Exception) {
            withContext(parserDispatcher) { embeddedDocument(fallbackHtml, title, url) } ?: throw exception
        }
    }
}

internal class ArticleExtractionException : Exception("Unable to extract article content")

internal class ArticleTimeoutException : Exception("Article request timed out")

internal fun String?.hasRssContent(): Boolean {
    if (isNullOrBlank()) return false
    val body = Ksoup.parse(this).body()
    body.select("script, style, template").remove()
    val hasMedia =
        body
            .select(
                "img[src], img[data-src], img[data-lazy-src], img[data-original], img[data-actualsrc], " +
                    "img[srcset], img[data-srcset], img[data-lazy-srcset], " +
                    "video[src], audio[src], source[src], source[srcset], source[data-srcset], source[data-lazy-srcset]",
            ).isNotEmpty()
    if (hasMedia) return true
    body.select("noscript").remove()
    return body.text().isNotBlank()
}

private val LAZY_SRC_ATTRIBUTES = listOf("data-src", "data-lazy-src", "data-original", "data-actualsrc")
private val LAZY_SRCSET_ATTRIBUTES = listOf("data-srcset", "data-lazy-srcset")
private val UNSAFE_NOSCRIPT_ELEMENTS = "script, iframe, object, embed, style, link, meta, base, form"

internal fun resolveHttpMediaUrl(
    raw: String?,
    baseUrl: String,
): String? {
    val trimmed = raw?.trim().orEmpty()
    if (trimmed.isEmpty() || trimmed.isDataUri()) return null
    val resolved = resolveUrlAgainstBase(trimmed, baseUrl)
    return resolved.takeIf { it.isHttpUrl() }
}

internal fun extractRssThumbnailUrl(
    body: Element?,
    baseUrl: String,
): String? {
    if (body == null) return null
    for (img in body.select("img")) {
        val candidate = resolvePreferredImageSrc(img, baseUrl)
        if (candidate != null && candidate.isHttpUrl()) {
            return candidate
        }
        val srcsetCandidate = firstHttpSrcsetUrl(img, baseUrl)
        if (srcsetCandidate != null) {
            return srcsetCandidate
        }
    }
    for (source in body.select("picture > source")) {
        val srcsetCandidate = firstHttpSrcsetUrl(source, baseUrl)
        if (srcsetCandidate != null) {
            return srcsetCandidate
        }
        val srcCandidate = resolvePreferredImageSrc(source, baseUrl)
        if (srcCandidate != null && srcCandidate.isHttpUrl()) {
            return srcCandidate
        }
    }
    return null
}

private fun embeddedDocument(
    html: String?,
    title: String?,
    baseUrl: String,
): DocumentData? =
    html?.takeIf { it.hasRssContent() }?.let { raw ->
        val normalized = normalizeEmbeddedRssHtml(raw, baseUrl)
        DocumentData(
            title = title.orEmpty(),
            content = normalized.html,
            textContent = normalized.text,
            length = null,
            excerpt = null,
            byline = null,
            dir = null,
            siteName = null,
            lang = null,
            publishedTime = null,
        )
    }

private data class NormalizedEmbeddedHtml(
    val html: String,
    val text: String,
)

private fun normalizeEmbeddedRssHtml(
    html: String,
    baseUrl: String,
): NormalizedEmbeddedHtml {
    val doc = Ksoup.parse(html, baseUrl)
    val body = doc.body()
    normalizeMediaElements(body, baseUrl)
    unwrapNoscriptMedia(body, baseUrl)

    val normalizedHtml = body.html()
    val textDoc = Ksoup.parse(normalizedHtml, baseUrl)
    textDoc.select("script, style, template, noscript").remove()
    return NormalizedEmbeddedHtml(
        html = normalizedHtml,
        text = textDoc.text(),
    )
}

private fun normalizeMediaElements(
    root: Element,
    baseUrl: String,
) {
    for (img in root.select("img")) {
        val resolvedSrc = resolvePreferredImageSrc(img, baseUrl)
        if (!resolvedSrc.isNullOrBlank()) {
            img.attr("src", resolvedSrc)
        }
        promoteAndResolveSrcset(img, baseUrl)
        img.removeAttr("loading")
    }
    for (source in root.select("source")) {
        val resolvedSrc = resolvePreferredImageSrc(source, baseUrl)
        if (!resolvedSrc.isNullOrBlank()) {
            source.attr("src", resolvedSrc)
        }
        promoteAndResolveSrcset(source, baseUrl)
    }
    for (media in root.select("video, audio")) {
        resolveAttributeUrl(media, "src", baseUrl)
        resolveAttributeUrl(media, "poster", baseUrl)
    }
}

private fun unwrapNoscriptMedia(
    body: Element,
    baseUrl: String,
) {
    for (noscript in body.select("noscript").toList()) {
        val fragment = Ksoup.parseBodyFragment(noscript.html(), baseUrl).body()
        sanitizeNoscriptFragment(fragment)
        normalizeMediaElements(fragment, baseUrl)

        val mediaElements =
            fragment
                .select("picture, figure, img, video, audio")
                .filter { element ->
                    element.parents().none { parent ->
                        parent !== fragment && parent.tagName().lowercase() in setOf("picture", "figure")
                    }
                }.filter { element ->
                    !element.tagName().equals("figure", ignoreCase = true) ||
                        element.select("img, picture, video, audio").isNotEmpty()
                }
        if (mediaElements.isEmpty()) {
            noscript.remove()
            continue
        }

        val singleNewElement = mediaElements.singleOrNull()
        val singleNewImg = singleNewElement?.singleContainedImg()
        val prevElement = noscript.previousElementSibling()
        val prevImg = prevElement?.singleContainedImg()
        if (singleNewElement != null && singleNewImg != null && prevImg != null) {
            val prevSrc = prevImg.attr("src").trim()
            val newSrc = singleNewImg.attr("src").trim()
            when {
                newSrc.isEmpty() || newSrc.isDataUri() -> {
                    // Ignore placeholder inside noscript.
                }

                prevSrc == newSrc -> {
                    copyMissingImageMetadata(from = singleNewImg, to = prevImg)
                }

                prevSrc.isEmpty() || prevSrc.isDataUri() -> {
                    copyMissingImageMetadata(from = prevImg, to = singleNewImg)
                    if (singleNewElement.tagName().equals("img", ignoreCase = true)) {
                        prevImg.replaceWith(singleNewElement)
                    } else {
                        prevElement.replaceWith(singleNewElement)
                    }
                }

                else -> {
                    noscript.before(singleNewElement)
                }
            }
            noscript.remove()
            continue
        }

        for (media in mediaElements) {
            noscript.before(media)
        }
        noscript.remove()
    }
}

private fun sanitizeNoscriptFragment(fragment: Element) {
    fragment.select(UNSAFE_NOSCRIPT_ELEMENTS).remove()
    for (element in fragment.select("*")) {
        val unsafeAttrs =
            element
                .attributes()
                .map { it.key }
                .filter { key ->
                    val lower = key.lowercase()
                    lower.startsWith("on") ||
                        (
                            lower in setOf("href", "src", "action", "formaction") &&
                                element.attr(key).trim().let { value ->
                                    value.startsWith("javascript:", ignoreCase = true) ||
                                        value.startsWith("vbscript:", ignoreCase = true)
                                }
                        )
                }
        for (attr in unsafeAttrs) {
            element.removeAttr(attr)
        }
    }
}

private fun Element.singleContainedImg(): Element? {
    if (tagName().equals("img", ignoreCase = true)) return this
    val imgs = select("img")
    return if (imgs.size == 1 && text().isBlank()) imgs.first() else null
}

private fun copyMissingImageMetadata(
    from: Element,
    to: Element,
) {
    for (attr in listOf("alt", "title", "width", "height", "srcset", "sizes")) {
        val value = from.attr(attr).trim()
        if (value.isNotEmpty() && to.attr(attr).trim().isEmpty()) {
            to.attr(attr, value)
        }
    }
}

private fun resolvePreferredImageSrc(
    element: Element,
    baseUrl: String,
): String? {
    val currentSrc = element.attr("src").trim()
    val lazySrc =
        LAZY_SRC_ATTRIBUTES
            .firstNotNullOfOrNull { attr ->
                element.attr(attr).trim().takeIf { it.isNotEmpty() && !it.isDataUri() }
            }
    val chosen =
        when {
            currentSrc.isEmpty() -> lazySrc
            currentSrc.isDataUri() && lazySrc != null -> lazySrc
            else -> currentSrc
        } ?: return null
    return resolveUrlAgainstBase(chosen, baseUrl)
}

private fun preferredSrcsetValue(element: Element): String? {
    val currentSrcset = element.attr("srcset").trim()
    val lazySrcset =
        LAZY_SRCSET_ATTRIBUTES
            .firstNotNullOfOrNull { attr ->
                element.attr(attr).trim().takeIf { it.isNotEmpty() && !it.isDataUri() }
            }
    return when {
        currentSrcset.isEmpty() -> lazySrcset
        currentSrcset.isDataUri() && lazySrcset != null -> lazySrcset
        else -> currentSrcset
    }
}

private fun firstHttpSrcsetUrl(
    element: Element,
    baseUrl: String,
): String? {
    val srcset = preferredSrcsetValue(element) ?: return null
    for (candidate in parseSrcsetCandidates(srcset)) {
        val resolved = resolveHttpMediaUrl(candidate.url, baseUrl)
        if (resolved != null) return resolved
    }
    return null
}

private fun promoteAndResolveSrcset(
    element: Element,
    baseUrl: String,
) {
    val chosen = preferredSrcsetValue(element) ?: return
    val candidates = parseSrcsetCandidates(chosen)
    if (candidates.isEmpty()) return
    val resolved =
        candidates.joinToString(", ") { candidate ->
            val url = resolveUrlAgainstBase(candidate.url, baseUrl)
            if (candidate.descriptor.isEmpty()) url else "$url ${candidate.descriptor}"
        }
    element.attr("srcset", resolved)
}

private data class SrcsetCandidate(
    val url: String,
    val descriptor: String,
)

private fun parseSrcsetCandidates(srcset: String): List<SrcsetCandidate> {
    val candidates = mutableListOf<SrcsetCandidate>()
    var i = 0
    val n = srcset.length
    while (i < n) {
        while (i < n && (srcset[i].isWhitespace() || srcset[i] == ',')) i++
        if (i >= n) break
        val urlStart = i
        while (i < n && !srcset[i].isWhitespace()) i++
        var rawUrl = srcset.substring(urlStart, i)
        if (rawUrl.endsWith(",")) {
            rawUrl = rawUrl.trimEnd(',')
            if (rawUrl.isNotEmpty()) {
                candidates.add(SrcsetCandidate(rawUrl, ""))
            }
            continue
        }
        while (i < n && srcset[i].isWhitespace()) i++
        val descStart = i
        var parenDepth = 0
        while (i < n) {
            val ch = srcset[i]
            if (ch == '(') {
                parenDepth++
            } else if (ch == ')') {
                if (parenDepth > 0) parenDepth--
            } else if (ch == ',' && parenDepth == 0) {
                break
            }
            i++
        }
        val descriptor = srcset.substring(descStart, i).trim()
        if (rawUrl.isNotEmpty()) {
            candidates.add(SrcsetCandidate(rawUrl, descriptor))
        }
        if (i < n && srcset[i] == ',') i++
    }
    return candidates
}

private fun resolveAttributeUrl(
    element: Element,
    attr: String,
    baseUrl: String,
) {
    val raw = element.attr(attr).trim()
    if (raw.isEmpty()) return
    element.attr(attr, resolveUrlAgainstBase(raw, baseUrl))
}

private fun resolveUrlAgainstBase(
    raw: String,
    baseUrl: String,
): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty() || trimmed.isDataUri() || trimmed.isHttpUrl()) {
        return trimmed
    }
    if (trimmed.startsWith("//")) {
        val scheme = if (baseUrl.startsWith("http://", ignoreCase = true)) "http:" else "https:"
        return "$scheme$trimmed"
    }
    val anchor = Element("a").also { it.setBaseUri(baseUrl) }
    anchor.attr("href", trimmed)
    return anchor.absUrl("href").ifBlank { trimmed }
}

private fun String.isDataUri(): Boolean = startsWith("data:", ignoreCase = true)

private fun String.isHttpUrl(): Boolean = startsWith("http://", ignoreCase = true) || startsWith("https://", ignoreCase = true)

@Immutable
@Serializable
public data class DocumentData(
    val title: String,
    val content: String,
    val textContent: String,
    val length: Int?,
    val excerpt: String?,
    val byline: String?,
    val dir: String?,
    val siteName: String?,
    val lang: String?,
    val publishedTime: String?,
) {
    val publishDateTime: UiDateTime? by lazy {
        publishedTime?.let {
            tryRun {
                Instant.parse(it)
            }.getOrNull()?.toUi()
        }
    }

    @OptIn(ExperimentalObjCRefinement::class)
    @HiddenFromObjC
    val element: Element by lazy {
        parseHtml(content)
    }
}

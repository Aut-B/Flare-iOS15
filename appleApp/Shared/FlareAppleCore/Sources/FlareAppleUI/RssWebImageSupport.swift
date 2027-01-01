import FlareAppleCore
import Foundation
@preconcurrency import KotlinSharedUI
import WebKit

public enum RssWebImageSupport {
    public nonisolated static let mediaScheme = "flare-rss-media"
    public nonisolated static let imageUserAgent =
        "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private nonisolated static let lazySrcAttributes = ["data-src", "data-lazy-src", "data-original", "data-actualsrc"]
    private nonisolated static let lazySrcsetAttributes = ["data-srcset", "data-lazy-srcset"]
    private nonisolated static let rawTextSkipTags: Set<String> = ["script", "style", "textarea"]
    private nonisolated static let codeContainerTags: Set<String> = ["pre", "code"]
    private nonisolated static let queryValueAllowed: CharacterSet = {
        var allowed = CharacterSet.urlQueryAllowed
        allowed.remove(charactersIn: "+&=?#%")
        return allowed
    }()

    public nonisolated static func imageRequestHeaders(articleURL: URL?) -> [String: String] {
        var headers: [String: String] = ["User-Agent": imageUserAgent]
        if let referer = refererHeader(for: articleURL) {
            headers["Referer"] = referer
        }
        return headers
    }

    public nonisolated static func refererHeader(for articleURL: URL?) -> String? {
        guard let articleURL,
              isSupportedRemoteURL(articleURL),
              let scheme = articleURL.scheme?.lowercased(),
              let host = articleURL.host() else {
            return nil
        }
        let portSuffix = articleURL.port.map { ":\($0)" } ?? ""
        return "\(scheme)://\(host)\(portSuffix)/"
    }

    public nonisolated static func proxiedURL(for remoteURL: URL) -> URL? {
        guard isSupportedRemoteURL(remoteURL),
              let encoded = remoteURL.absoluteString.addingPercentEncoding(withAllowedCharacters: queryValueAllowed) else {
            return nil
        }
        var components = URLComponents()
        components.scheme = mediaScheme
        components.host = "fetch"
        components.percentEncodedQuery = "url=\(encoded)"
        return components.url
    }

    public nonisolated static func originalURL(from url: URL) -> URL? {
        guard url.scheme?.lowercased() == mediaScheme,
              url.host()?.lowercased() == "fetch",
              let components = URLComponents(url: url, resolvingAgainstBaseURL: false),
              let raw = components.queryItems?.first(where: { $0.name == "url" })?.value,
              let decoded = URL(string: raw),
              isSupportedRemoteURL(decoded) else {
            return nil
        }
        return decoded
    }

    public nonisolated static func unwrapOriginalImageURL(_ raw: String) -> URL? {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let url = URL(string: trimmed) else { return nil }
        if let original = originalURL(from: url) {
            return original
        }
        return isSupportedRemoteURL(url) ? url : nil
    }

    public nonisolated static func mediaImageDeeplinkURL(
        fromClickURL rawImageURL: String,
        articleURL: URL?,
        includeReferer: Bool = true
    ) -> URL? {
        guard let imageURL = unwrapOriginalImageURL(rawImageURL) else { return nil }
        let headers = imageRequestHeaders(articleURL: includeReferer ? articleURL : nil)
        let uri = DeeplinkRoute.Media.MediaImage(
            uri: imageURL.absoluteString,
            previewUrl: nil,
            customHeaders: headers,
            proxy: ProxyRef.Global.shared
        ).toUri()
        return URL(string: uri)
    }

    public nonisolated static func resolveMediaURL(_ raw: String, relativeTo baseURL: URL?) -> URL? {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return nil }
        let lower = trimmed.lowercased()
        if lower.hasPrefix("data:") || lower.hasPrefix("blob:") || lower.hasPrefix("javascript:") ||
            lower.hasPrefix("about:") || lower.hasPrefix("\(mediaScheme):") {
            return nil
        }
        let candidate: String
        if trimmed.hasPrefix("//") {
            let scheme = baseURL?.scheme?.lowercased() == "http" ? "http:" : "https:"
            candidate = scheme + trimmed
        } else {
            candidate = trimmed
        }
        guard let resolved = URL(string: candidate, relativeTo: baseURL)?.absoluteURL,
              isSupportedRemoteURL(resolved) else {
            return nil
        }
        return resolved
    }

    public nonisolated static func shouldAllowMainFrameNavigation(
        targetURL: URL,
        navigationType: WKNavigationType,
        baseURL: URL?
    ) -> Bool {
        if navigationType == .other && targetURL.absoluteString.lowercased() == "about:blank" {
            return true
        }
        if let baseURL,
           targetURL.host()?.lowercased() == baseURL.host()?.lowercased(),
           targetURL.scheme?.lowercased() == baseURL.scheme?.lowercased() {
            return true
        }
        return false
    }

    public nonisolated static func rewriteHTMLImages(_ html: String, baseURL: URL?) -> String {
        guard !html.isEmpty else { return html }
        var output = ""
        output.reserveCapacity(html.count + 256)
        var index = html.startIndex
        var codeDepth = 0
        var pictureDepth = 0

        while index < html.endIndex {
            guard let lt = html[index...].firstIndex(of: "<") else {
                output.append(contentsOf: html[index...])
                break
            }
            if lt > index {
                output.append(contentsOf: html[index..<lt])
            }

            // HTML comment: <!-- ... -->
            if html[lt...].hasPrefix("<!--") {
                let searchStart = html.index(lt, offsetBy: 4, limitedBy: html.endIndex) ?? html.endIndex
                if let endRange = html[searchStart...].range(of: "-->") {
                    output.append(contentsOf: html[lt..<endRange.upperBound])
                    index = endRange.upperBound
                } else {
                    output.append(contentsOf: html[lt...])
                    break
                }
                continue
            }

            // Doctype / declaration / processing instruction
            if html[lt...].hasPrefix("<!") || html[lt...].hasPrefix("<?") {
                if let gt = html[lt...].firstIndex(of: ">") {
                    let next = html.index(after: gt)
                    output.append(contentsOf: html[lt..<next])
                    index = next
                } else {
                    output.append(contentsOf: html[lt...])
                    break
                }
                continue
            }

            guard let parsed = parseTag(in: html, from: lt) else {
                output.append("<")
                index = html.index(after: lt)
                continue
            }

            let tagName = parsed.name.lowercased()

            if parsed.isClosing {
                if codeContainerTags.contains(tagName) {
                    codeDepth = max(0, codeDepth - 1)
                } else if codeDepth == 0 && tagName == "picture" {
                    pictureDepth = max(0, pictureDepth - 1)
                }
                output.append(contentsOf: html[lt..<parsed.endIndex])
                index = parsed.endIndex
                continue
            }

            if rawTextSkipTags.contains(tagName) && !parsed.isSelfClosing {
                if let closingEnd = findClosingTagEnd(for: tagName, in: html, from: parsed.endIndex) {
                    output.append(contentsOf: html[lt..<closingEnd])
                    index = closingEnd
                } else {
                    output.append(contentsOf: html[lt...])
                    break
                }
                continue
            }

            if codeContainerTags.contains(tagName) {
                if !parsed.isSelfClosing {
                    codeDepth += 1
                }
                output.append(contentsOf: html[lt..<parsed.endIndex])
                index = parsed.endIndex
                continue
            }

            if codeDepth > 0 {
                output.append(contentsOf: html[lt..<parsed.endIndex])
                index = parsed.endIndex
                continue
            }

            if tagName == "picture" {
                if !parsed.isSelfClosing {
                    pictureDepth += 1
                }
                output.append(contentsOf: html[lt..<parsed.endIndex])
                index = parsed.endIndex
                continue
            }

            switch tagName {
            case "img":
                output.append(rewriteImageTag(parsed, baseURL: baseURL))
            case "source" where pictureDepth > 0:
                output.append(rewritePictureSourceTag(parsed, baseURL: baseURL))
            case "video":
                output.append(rewriteVideoPosterTag(parsed, baseURL: baseURL))
            default:
                output.append(contentsOf: html[lt..<parsed.endIndex])
            }
            index = parsed.endIndex
        }

        return output
    }

    public nonisolated static func imageEnhancementScript(onLayoutChange: String?) -> String {
        let notify = onLayoutChange.map { "\($0);" } ?? ""
        return """
        function unwrapFlareMediaUrl(url) {
          if (!url) { return ''; }
          if (url.indexOf('\(mediaScheme)://') === 0) {
            try {
              const parsed = new URL(url);
              return parsed.searchParams.get('url') || url;
            } catch (_) {
              return url;
            }
          }
          return url;
        }

        function fallbackFlareImageSrcset(img) {
          if (img.dataset.flareSrcsetFallback === 'true') {
            return false;
          }
          const fallbackSrc = img.getAttribute('src');
          if (!fallbackSrc) {
            return false;
          }
          const picture = img.closest('picture');
          const hasSources = picture && picture.querySelectorAll('source').length > 0;
          if (!img.hasAttribute('srcset') && !hasSources) {
            return false;
          }
          img.dataset.flareSrcsetFallback = 'true';
          if (picture) {
            picture.querySelectorAll('source').forEach((source) => source.remove());
          }
          img.removeAttribute('srcset');
          img.removeAttribute('sizes');
          img.removeAttribute('src');
          img.setAttribute('src', fallbackSrc);
          return true;
        }

        function bindFlareImageClicks() {
          const images = document.querySelectorAll('.markdown-body img');
          images.forEach((img) => {
            img.removeAttribute('loading');
            img.loading = 'eager';
            if (img.dataset.flareListenersBound !== 'true') {
              img.dataset.flareListenersBound = 'true';
              img.addEventListener('load', function() {
                \(notify)
              }, { once: false });
              img.addEventListener('error', function() {
                if (fallbackFlareImageSrcset(img)) {
                  return;
                }
                \(notify)
              }, { once: false });
            }
            if (img.complete && img.naturalWidth === 0) {
              fallbackFlareImageSrcset(img);
            }
            if (img.dataset.flareClickable === 'true') {
              return;
            }
            img.dataset.flareClickable = 'true';
            img.addEventListener('click', function(event) {
              event.preventDefault();
              event.stopPropagation();
              const src = unwrapFlareMediaUrl(img.currentSrc) || img.dataset.flareOriginalSrc || unwrapFlareMediaUrl(img.src);
              if (!src) {
                return;
              }
              window.location.href = 'flare-media-image://open?url=' + encodeURIComponent(src);
            });
          });
          \(notify)
        }
        """
    }

    public nonisolated static func contentHeightJavaScriptExpression() -> String {
        """
        (function() {
          const article = document.querySelector('.markdown-body');
          if (article) {
            const rect = article.getBoundingClientRect();
            const bodyStyle = window.getComputedStyle(document.body);
            const marginBottom = parseFloat(bodyStyle.marginBottom) || 0;
            const bottom = Math.ceil(rect.bottom + marginBottom);
            if (bottom > 0) {
              return bottom;
            }
          }
          return Math.max(
            document.body ? document.body.scrollHeight : 0,
            document.body ? document.body.offsetHeight : 0,
            document.documentElement ? document.documentElement.scrollHeight : 0,
            document.documentElement ? document.documentElement.offsetHeight : 0
          );
        })()
        """
    }

    // MARK: - HTML Tag Parsing & Rewriting

    private struct ParsedAttribute {
        let name: String
        let lowerName: String
        let value: String?
        let rawSegment: String
    }

    private struct ParsedTag {
        let name: String
        let isClosing: Bool
        let isSelfClosing: Bool
        let attributes: [ParsedAttribute]
        let rawTag: String
        let endIndex: String.Index
    }

    private nonisolated static func parseTag(in html: String, from lt: String.Index) -> ParsedTag? {
        var cursor = html.index(after: lt)
        guard cursor < html.endIndex else { return nil }

        var isClosing = false
        if html[cursor] == "/" {
            isClosing = true
            cursor = html.index(after: cursor)
            guard cursor < html.endIndex else { return nil }
        }

        let nameStart = cursor
        guard html[nameStart].isASCII && html[nameStart].isLetter else { return nil }
        while cursor < html.endIndex {
            let ch = html[cursor]
            if ch.isASCII && (ch.isLetter || ch.isNumber || ch == "-" || ch == ":") {
                cursor = html.index(after: cursor)
            } else {
                break
            }
        }
        let name = String(html[nameStart..<cursor])

        var attributes: [ParsedAttribute] = []
        var isSelfClosing = false

        while cursor < html.endIndex {
            skipWhitespace(in: html, cursor: &cursor)
            guard cursor < html.endIndex else { return nil }

            let ch = html[cursor]
            if ch == ">" {
                let end = html.index(after: cursor)
                return ParsedTag(
                    name: name,
                    isClosing: isClosing,
                    isSelfClosing: isSelfClosing,
                    attributes: attributes,
                    rawTag: String(html[lt..<end]),
                    endIndex: end
                )
            }
            if ch == "/" {
                let next = html.index(after: cursor)
                if next < html.endIndex && html[next] == ">" {
                    isSelfClosing = true
                    let end = html.index(after: next)
                    return ParsedTag(
                        name: name,
                        isClosing: isClosing,
                        isSelfClosing: true,
                        attributes: attributes,
                        rawTag: String(html[lt..<end]),
                        endIndex: end
                    )
                }
                cursor = next
                continue
            }

            let attrStart = cursor
            while cursor < html.endIndex {
                let c = html[cursor]
                if c.isWhitespace || c == "=" || c == ">" || c == "/" { break }
                cursor = html.index(after: cursor)
            }
            let attrName = String(html[attrStart..<cursor])
            guard !attrName.isEmpty else {
                cursor = html.index(after: cursor)
                continue
            }

            skipWhitespace(in: html, cursor: &cursor)
            var attrValue: String?
            if cursor < html.endIndex && html[cursor] == "=" {
                cursor = html.index(after: cursor)
                skipWhitespace(in: html, cursor: &cursor)
                if cursor < html.endIndex {
                    let quote = html[cursor]
                    if quote == "\"" || quote == "'" {
                        cursor = html.index(after: cursor)
                        let valStart = cursor
                        while cursor < html.endIndex && html[cursor] != quote {
                            cursor = html.index(after: cursor)
                        }
                        attrValue = String(html[valStart..<cursor])
                        if cursor < html.endIndex {
                            cursor = html.index(after: cursor)
                        }
                    } else {
                        let valStart = cursor
                        while cursor < html.endIndex {
                            let c = html[cursor]
                            if c.isWhitespace || c == ">" { break }
                            cursor = html.index(after: cursor)
                        }
                        attrValue = String(html[valStart..<cursor])
                    }
                } else {
                    attrValue = ""
                }
            }

            let rawSegment = String(html[attrStart..<cursor])
            attributes.append(
                ParsedAttribute(
                    name: attrName,
                    lowerName: attrName.lowercased(),
                    value: attrValue,
                    rawSegment: rawSegment
                )
            )
        }

        return nil
    }

    private nonisolated static func skipWhitespace(in text: String, cursor: inout String.Index) {
        while cursor < text.endIndex && text[cursor].isWhitespace {
            cursor = text.index(after: cursor)
        }
    }

    private nonisolated static func findClosingTagEnd(
        for tagName: String,
        in html: String,
        from start: String.Index
    ) -> String.Index? {
        var search = start
        let needle = "</\(tagName)"
        while let range = html[search...].range(of: needle, options: .caseInsensitive) {
            var after = range.upperBound
            skipWhitespace(in: html, cursor: &after)
            if after < html.endIndex && html[after] == ">" {
                return html.index(after: after)
            }
            search = range.upperBound
        }
        return nil
    }

    private nonisolated static func preferredSrcValue(in attributes: [ParsedAttribute]) -> (current: String, chosen: String?) {
        let currentSrc = decodedAttrValue(in: attributes, name: "src")?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let lazySrc = lazySrcAttributes.compactMap { name -> String? in
            guard let val = decodedAttrValue(in: attributes, name: name)?.trimmingCharacters(in: .whitespacesAndNewlines),
                  !val.isEmpty, !isDataURI(val) else { return nil }
            return val
        }.first
        let chosen: String? = {
            if currentSrc.isEmpty { return lazySrc }
            if isDataURI(currentSrc), let lazySrc { return lazySrc }
            return currentSrc
        }()
        return (currentSrc, chosen)
    }

    private nonisolated static func preferredSrcsetValue(in attributes: [ParsedAttribute]) -> String? {
        let currentSrcset = decodedAttrValue(in: attributes, name: "srcset")?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        let lazySrcset = lazySrcsetAttributes.compactMap { name -> String? in
            guard let val = decodedAttrValue(in: attributes, name: name)?.trimmingCharacters(in: .whitespacesAndNewlines),
                  !val.isEmpty, !isDataURI(val) else { return nil }
            return val
        }.first
        if currentSrcset.isEmpty { return lazySrcset }
        if isDataURI(currentSrcset), let lazySrcset { return lazySrcset }
        return currentSrcset
    }

    private nonisolated static func rewriteImageTag(_ tag: ParsedTag, baseURL: URL?) -> String {
        let (currentSrc, preferredSrc) = preferredSrcValue(in: tag.attributes)

        var rewrittenSrc: String?
        var originalRemoteSrc: String?
        if let preferredSrc, let resolved = resolveMediaURL(preferredSrc, relativeTo: baseURL),
           let proxied = proxiedURL(for: resolved) {
            rewrittenSrc = proxied.absoluteString
            originalRemoteSrc = resolved.absoluteString
        } else if let preferredSrc, !preferredSrc.isEmpty, preferredSrc != currentSrc {
            rewrittenSrc = preferredSrc
        }

        let rewrittenSrcset = preferredSrcsetValue(in: tag.attributes).map { rewriteSrcset($0, baseURL: baseURL) }

        var parts: [String] = []
        var emittedSrc = false
        var emittedSrcset = false

        for attr in tag.attributes {
            switch attr.lowerName {
            case "loading", "data-flare-original-src", "crossorigin":
                continue
            case "src":
                emittedSrc = true
                if let rewrittenSrc {
                    parts.append("src=\"\(escapeHTMLAttribute(rewrittenSrc))\"")
                } else {
                    parts.append(attr.rawSegment)
                }
            case "srcset":
                emittedSrcset = true
                if let rewrittenSrcset {
                    parts.append("srcset=\"\(escapeHTMLAttribute(rewrittenSrcset))\"")
                } else {
                    parts.append(attr.rawSegment)
                }
            default:
                parts.append(attr.rawSegment)
            }
        }

        if !emittedSrc, let rewrittenSrc {
            parts.append("src=\"\(escapeHTMLAttribute(rewrittenSrc))\"")
        }
        if !emittedSrcset, let rewrittenSrcset {
            parts.append("srcset=\"\(escapeHTMLAttribute(rewrittenSrcset))\"")
        }
        parts.append("loading=\"eager\"")
        if let originalRemoteSrc {
            parts.append("data-flare-original-src=\"\(escapeHTMLAttribute(originalRemoteSrc))\"")
        }

        return rebuildTag(name: tag.name, parts: parts, isSelfClosing: tag.isSelfClosing)
    }

    private nonisolated static func rewritePictureSourceTag(_ tag: ParsedTag, baseURL: URL?) -> String {
        let rewrittenSrcset = preferredSrcsetValue(in: tag.attributes).map { rewriteSrcset($0, baseURL: baseURL) }
        let (currentSrc, preferredSrc) = preferredSrcValue(in: tag.attributes)
        let rewrittenSrc: String? = {
            guard let preferredSrc, !preferredSrc.isEmpty else { return nil }
            if let resolved = resolveMediaURL(preferredSrc, relativeTo: baseURL),
               let proxied = proxiedURL(for: resolved) {
                return proxied.absoluteString
            }
            return preferredSrc != currentSrc ? preferredSrc : nil
        }()

        guard rewrittenSrcset != nil || rewrittenSrc != nil else { return tag.rawTag }

        var parts: [String] = []
        var emittedSrcset = false
        var emittedSrc = false
        for attr in tag.attributes {
            switch attr.lowerName {
            case "srcset":
                emittedSrcset = true
                if let rewrittenSrcset {
                    parts.append("srcset=\"\(escapeHTMLAttribute(rewrittenSrcset))\"")
                } else {
                    parts.append(attr.rawSegment)
                }
            case "src":
                emittedSrc = true
                if let rewrittenSrc {
                    parts.append("src=\"\(escapeHTMLAttribute(rewrittenSrc))\"")
                } else {
                    parts.append(attr.rawSegment)
                }
            default:
                parts.append(attr.rawSegment)
            }
        }
        if !emittedSrcset, let rewrittenSrcset {
            parts.append("srcset=\"\(escapeHTMLAttribute(rewrittenSrcset))\"")
        }
        if !emittedSrc, let rewrittenSrc {
            parts.append("src=\"\(escapeHTMLAttribute(rewrittenSrc))\"")
        }
        return rebuildTag(name: tag.name, parts: parts, isSelfClosing: tag.isSelfClosing)
    }

    private nonisolated static func rewriteVideoPosterTag(_ tag: ParsedTag, baseURL: URL?) -> String {
        guard let currentPoster = decodedAttrValue(in: tag.attributes, name: "poster")?.trimmingCharacters(in: .whitespacesAndNewlines),
              !currentPoster.isEmpty,
              let resolved = resolveMediaURL(currentPoster, relativeTo: baseURL),
              let proxied = proxiedURL(for: resolved) else {
            return tag.rawTag
        }
        let parts = tag.attributes.compactMap { attr -> String? in
            if attr.lowerName == "crossorigin" {
                return nil
            }
            if attr.lowerName == "poster" {
                return "poster=\"\(escapeHTMLAttribute(proxied.absoluteString))\""
            }
            return attr.rawSegment
        }
        return rebuildTag(name: tag.name, parts: parts, isSelfClosing: tag.isSelfClosing)
    }

    private nonisolated static func rebuildTag(name: String, parts: [String], isSelfClosing: Bool) -> String {
        let joined = parts.isEmpty ? "" : " " + parts.joined(separator: " ")
        return isSelfClosing ? "<\(name)\(joined) />" : "<\(name)\(joined)>"
    }

    private nonisolated static func decodedAttrValue(in attributes: [ParsedAttribute], name: String) -> String? {
        guard let raw = attributes.first(where: { $0.lowerName == name })?.value else { return nil }
        return decodeHTMLEntities(raw)
    }

    private nonisolated static func rewriteSrcset(_ srcset: String, baseURL: URL?) -> String {
        var candidates: [String] = []
        var cursor = srcset.startIndex

        while cursor < srcset.endIndex {
            while cursor < srcset.endIndex && (srcset[cursor].isWhitespace || srcset[cursor] == ",") {
                cursor = srcset.index(after: cursor)
            }
            guard cursor < srcset.endIndex else { break }

            let urlStart = cursor
            while cursor < srcset.endIndex && !srcset[cursor].isWhitespace {
                cursor = srcset.index(after: cursor)
            }
            var rawURL = String(srcset[urlStart..<cursor])
            if rawURL.hasSuffix(",") {
                while rawURL.hasSuffix(",") {
                    rawURL.removeLast()
                }
                if !rawURL.isEmpty {
                    candidates.append(rewriteSrcsetURL(rawURL, baseURL: baseURL))
                }
                continue
            }

            skipWhitespace(in: srcset, cursor: &cursor)
            let descStart = cursor
            var parenDepth = 0
            while cursor < srcset.endIndex {
                let ch = srcset[cursor]
                if ch == "(" {
                    parenDepth += 1
                } else if ch == ")" {
                    if parenDepth > 0 { parenDepth -= 1 }
                } else if ch == "," && parenDepth == 0 {
                    break
                }
                cursor = srcset.index(after: cursor)
            }
            let descriptor = srcset[descStart..<cursor].trimmingCharacters(in: .whitespacesAndNewlines)
            if !rawURL.isEmpty {
                let rewrittenURL = rewriteSrcsetURL(rawURL, baseURL: baseURL)
                candidates.append(descriptor.isEmpty ? rewrittenURL : "\(rewrittenURL) \(descriptor)")
            }
            if cursor < srcset.endIndex && srcset[cursor] == "," {
                cursor = srcset.index(after: cursor)
            }
        }

        return candidates.isEmpty ? srcset : candidates.joined(separator: ", ")
    }

    private nonisolated static func rewriteSrcsetURL(_ rawURL: String, baseURL: URL?) -> String {
        if let resolved = resolveMediaURL(rawURL, relativeTo: baseURL),
           let proxied = proxiedURL(for: resolved) {
            return proxied.absoluteString
        }
        return rawURL
    }

    private nonisolated static func decodeHTMLEntities(_ text: String) -> String {
        guard text.contains("&") else { return text }
        var result = ""
        result.reserveCapacity(text.count)
        var index = text.startIndex
        while index < text.endIndex {
            if text[index] == "&",
               let semi = text[index...].firstIndex(of: ";") {
                let entity = String(text[text.index(after: index)..<semi])
                if let decoded = decodeSingleHTMLEntity(entity) {
                    result.append(decoded)
                    index = text.index(after: semi)
                    continue
                }
            }
            result.append(text[index])
            index = text.index(after: index)
        }
        return result
    }

    private nonisolated static func decodeSingleHTMLEntity(_ entity: String) -> String? {
        switch entity {
        case "amp": return "&"
        case "quot": return "\""
        case "apos": return "'"
        case "lt": return "<"
        case "gt": return ">"
        default:
            if entity.hasPrefix("#x") || entity.hasPrefix("#X"),
               let scalarVal = UInt32(entity.dropFirst(2), radix: 16),
               let scalar = UnicodeScalar(scalarVal) {
                return String(scalar)
            }
            if entity.hasPrefix("#"),
               let scalarVal = UInt32(entity.dropFirst(1), radix: 10),
               let scalar = UnicodeScalar(scalarVal) {
                return String(scalar)
            }
            return nil
        }
    }

    private nonisolated static func escapeHTMLAttribute(_ value: String) -> String {
        value
            .replacingOccurrences(of: "&", with: "&amp;")
            .replacingOccurrences(of: "\"", with: "&quot;")
            .replacingOccurrences(of: "<", with: "&lt;")
            .replacingOccurrences(of: ">", with: "&gt;")
    }

    private nonisolated static func isSupportedRemoteURL(_ url: URL) -> Bool {
        guard let scheme = url.scheme?.lowercased(),
              scheme == "https" || scheme == "http",
              let host = url.host(), !host.isEmpty else {
            return false
        }
        return true
    }

    private nonisolated static func isDataURI(_ value: String) -> Bool {
        value.lowercased().hasPrefix("data:")
    }
}

@MainActor
public final class RssWebImageSchemeHandler: NSObject, WKURLSchemeHandler {
    private static let maxImageBytes: Int64 = 50 * 1024 * 1024

    public var baseURL: URL? {
        didSet {
            if baseURL != oldValue {
                noRefererURLs.removeAll()
            }
        }
    }

    private let isRouteValid: () -> Bool
    private var activeTasks: [ObjectIdentifier: (task: Task<Void, Never>, schemeTask: any WKURLSchemeTask)] = [:]
    private var noRefererURLs: Set<String> = []
    private let sessionBox = SchemeSessionBox()
    private var closed = false

    public init(
        baseURL: URL? = nil,
        isRouteValid: @escaping () -> Bool = { true }
    ) {
        self.baseURL = baseURL
        self.isRouteValid = isRouteValid
        super.init()
    }

    deinit {
        sessionBox.invalidateAll()
    }

    public func close() {
        guard !closed else { return }
        closed = true
        // Cancel tasks before invalidating URLSession; invalidating first can raise NSException on new tasks.
        let entries = Array(activeTasks.values)
        activeTasks.removeAll()
        noRefererURLs.removeAll()
        entries.forEach { $0.task.cancel() }
        sessionBox.invalidateAll()
    }

    public func mediaImageDeeplinkURL(fromClickURL rawImageURL: String) -> URL? {
        guard let imageURL = RssWebImageSupport.unwrapOriginalImageURL(rawImageURL) else { return nil }
        let includeReferer = !noRefererURLs.contains(imageURL.absoluteString)
        return RssWebImageSupport.mediaImageDeeplinkURL(
            fromClickURL: imageURL.absoluteString,
            articleURL: baseURL,
            includeReferer: includeReferer
        )
    }

    public func webView(_ webView: WKWebView, start urlSchemeTask: any WKURLSchemeTask) {
        guard !closed, isRouteValid(),
              let requestURL = urlSchemeTask.request.url,
              let targetURL = RssWebImageSupport.originalURL(from: requestURL) else {
            urlSchemeTask.didFailWithError(URLError(.unsupportedURL))
            return
        }

        let taskID = ObjectIdentifier(urlSchemeTask)
        let articleURL = baseURL
        let task = Task { @MainActor [weak self] in
            guard let self else { return }
            do {
                let (data, mimeType) = try await self.fetchImageData(for: targetURL, articleURL: articleURL)
                guard !Task.isCancelled, !self.closed, self.activeTasks.removeValue(forKey: taskID) != nil else {
                    return
                }
                var headerFields = [
                    "Content-Type": mimeType,
                    "Content-Length": "\(data.count)",
                    "Cross-Origin-Resource-Policy": "cross-origin",
                    "X-Content-Type-Options": "nosniff",
                    "Cache-Control": "private, max-age=300",
                ]
                if mimeType == "image/svg+xml" {
                    headerFields["Content-Security-Policy"] = "sandbox"
                }
                guard let response = HTTPURLResponse(
                    url: requestURL,
                    statusCode: 200,
                    httpVersion: "HTTP/1.1",
                    headerFields: headerFields
                ) else {
                    urlSchemeTask.didFailWithError(URLError(.cannotDecodeContentData))
                    return
                }
                urlSchemeTask.didReceive(response)
                urlSchemeTask.didReceive(data)
                urlSchemeTask.didFinish()
            } catch {
                guard !Task.isCancelled, !self.closed, self.activeTasks.removeValue(forKey: taskID) != nil else {
                    return
                }
                urlSchemeTask.didFailWithError(error)
            }
        }
        activeTasks[taskID] = (task, urlSchemeTask)
    }

    public func webView(_ webView: WKWebView, stop urlSchemeTask: any WKURLSchemeTask) {
        let taskID = ObjectIdentifier(urlSchemeTask)
        activeTasks.removeValue(forKey: taskID)?.task.cancel()
    }

    private func fetchImageData(for targetURL: URL, articleURL: URL?) async throws -> (Data, String) {
        let key = targetURL.absoluteString
        let includeReferer = !noRefererURLs.contains(key)
        var headers = RssWebImageSupport.imageRequestHeaders(articleURL: includeReferer ? articleURL : nil)
        headers["Accept"] = "image/avif,image/webp,image/apng,image/svg+xml,image/*,*/*;q=0.8"

        let session = try await resolvedSession()
        let first = try await performFetch(session: session, url: targetURL, headers: headers)
        if case .forbidden = first, headers["Referer"] != nil {
            try Task.checkCancellation()
            guard !closed, isRouteValid() else { throw CancellationError() }
            var retryHeaders = headers
            retryHeaders.removeValue(forKey: "Referer")
            let retrySession = try await resolvedSession()
            let retry = try await performFetch(session: retrySession, url: targetURL, headers: retryHeaders)
            guard case .success(let data, let mimeType) = retry else {
                throw URLError(.badServerResponse)
            }
            if articleURL == baseURL, noRefererURLs.count < 512 {
                noRefererURLs.insert(key)
            }
            return (data, mimeType)
        }

        guard case .success(let data, let mimeType) = first else {
            throw URLError(.badServerResponse)
        }
        if headers["Referer"] != nil {
            noRefererURLs.remove(key)
        }
        return (data, mimeType)
    }

    private enum FetchOutcome {
        case success(Data, String)
        case forbidden
    }

    private func performFetch(
        session: URLSession,
        url: URL,
        headers: [String: String]
    ) async throws -> FetchOutcome {
        var request = URLRequest(url: url)
        request.timeoutInterval = 30
        headers.forEach { request.setValue($0.value, forHTTPHeaderField: $0.key) }
        let delegate = RssImageTransferDelegate(
            origin: url,
            headerNames: Array(headers.keys),
            maxBytes: Self.maxImageBytes
        )
        let (tempFileURL, response) = try await session.download(for: request, delegate: delegate)
        defer { try? FileManager.default.removeItem(at: tempFileURL) }

        guard let http = response as? HTTPURLResponse else {
            throw URLError(.badServerResponse)
        }
        if http.statusCode == 403 {
            return .forbidden
        }
        guard (200..<300).contains(http.statusCode) else {
            throw URLError(.badServerResponse)
        }

        let fileSize = try tempFileURL.resourceValues(forKeys: [.fileSizeKey]).fileSize ?? 0
        guard fileSize > 0, Int64(fileSize) <= Self.maxImageBytes else {
            throw URLError(.dataLengthExceedsMaximum)
        }
        let data = try Data(contentsOf: tempFileURL)
        guard let mimeType = Self.detectImageMIMEType(data: data, response: http) else {
            throw URLError(.cannotDecodeContentData)
        }
        return .success(data, mimeType)
    }

    private func resolvedSession() async throws -> URLSession {
        let snapshot = try await ProxyNetwork.shared.snapshot(ref: ProxyRef.Global.shared)
        try Task.checkCancellation()
        guard !closed, isRouteValid(), snapshot.isValid else { throw CancellationError() }

        if let existing = sessionBox.session(forKey: snapshot.key) {
            return existing
        }

        let configuration = URLSessionConfiguration.ephemeral
        configuration.urlCredentialStorage = nil
        configuration.urlCache = nil
        configuration.httpCookieStorage = nil
        ProxySessionConfigurator().configure(configuration: configuration, connection: snapshot.connection)
        let session = URLSession(configuration: configuration)
        let cancel = snapshot.onInvalidated { @Sendable [weak self] in
            Task { @MainActor [weak self] in
                self?.retireSession(matching: snapshot.key)
            }
        }
        sessionBox.replace(snapshotKey: snapshot.key, session: session, unsubscribe: { cancel() })

        guard !closed, isRouteValid(), snapshot.isValid else {
            retireSession(matching: snapshot.key)
            throw CancellationError()
        }
        return session
    }

    private func retireSession(matching snapshotKey: String) {
        guard sessionBox.matches(snapshotKey: snapshotKey) else { return }
        // Cancel active tasks before invalidating the session.
        let entries = Array(activeTasks.values)
        activeTasks.removeAll()
        for entry in entries {
            entry.task.cancel()
            entry.schemeTask.didFailWithError(URLError(.cancelled))
        }
        sessionBox.invalidate(matching: snapshotKey)
    }

    private nonisolated static func detectImageMIMEType(
        data: Data,
        response: HTTPURLResponse
    ) -> String? {
        guard !data.isEmpty else { return nil }
        if let sniffed = sniffImageMIMEType(from: data) {
            return sniffed
        }
        if let rawContentType = response.value(forHTTPHeaderField: "Content-Type") {
            let mediaType = rawContentType.split(separator: ";").first?
                .trimmingCharacters(in: .whitespacesAndNewlines)
                .lowercased() ?? ""
            if mediaType.hasPrefix("image/"), !looksLikeNonImageDocument(data) {
                return mediaType
            }
        }
        return nil
    }

    private nonisolated static func looksLikeNonImageDocument(_ data: Data) -> Bool {
        guard let prefix = String(data: data.prefix(256), encoding: .utf8)?
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .lowercased() else {
            return false
        }
        return prefix.hasPrefix("<!doctype html") ||
            prefix.hasPrefix("<html") ||
            prefix.hasPrefix("{") ||
            prefix.hasPrefix("[")
    }

    private nonisolated static func sniffImageMIMEType(from data: Data) -> String? {
        let bytes = [UInt8](data.prefix(16))
        if bytes.count >= 8,
           bytes[0] == 0x89, bytes[1] == 0x50, bytes[2] == 0x4E, bytes[3] == 0x47,
           bytes[4] == 0x0D, bytes[5] == 0x0A, bytes[6] == 0x1A, bytes[7] == 0x0A {
            return "image/png"
        }
        if bytes.count >= 3, bytes[0] == 0xFF, bytes[1] == 0xD8, bytes[2] == 0xFF {
            return "image/jpeg"
        }
        if bytes.count >= 6,
           let header = String(bytes: bytes[0..<6], encoding: .ascii),
           header == "GIF87a" || header == "GIF89a" {
            return "image/gif"
        }
        if bytes.count >= 12,
           String(bytes: bytes[0..<4], encoding: .ascii) == "RIFF",
           String(bytes: bytes[8..<12], encoding: .ascii) == "WEBP" {
            return "image/webp"
        }
        if bytes.count >= 12,
           String(bytes: bytes[4..<8], encoding: .ascii) == "ftyp",
           let brand = String(bytes: bytes[8..<12], encoding: .ascii) {
            if brand == "avif" || brand == "avis" { return "image/avif" }
            if brand == "heic" || brand == "heix" || brand == "mif1" { return "image/heic" }
        }
        if bytes.count >= 2, bytes[0] == 0x42, bytes[1] == 0x4D {
            return "image/bmp"
        }
        if bytes.count >= 4, bytes[0] == 0x00, bytes[1] == 0x00, bytes[2] == 0x01, bytes[3] == 0x00 {
            return "image/x-icon"
        }
        if let prefix = String(data: data.prefix(512), encoding: .utf8)?
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .lowercased(),
           prefix.contains("<svg"),
           !prefix.hasPrefix("<!doctype html"),
           !prefix.hasPrefix("<html") {
            return "image/svg+xml"
        }
        return nil
    }
}

nonisolated private final class SchemeSessionBox: @unchecked Sendable {
    private let lock = NSLock()
    private var snapshotKey: String?
    private var session: URLSession?
    private var unsubscribe: (() -> Void)?

    init() {}

    func session(forKey key: String) -> URLSession? {
        lock.withLock {
            snapshotKey == key ? session : nil
        }
    }

    func matches(snapshotKey key: String) -> Bool {
        lock.withLock {
            snapshotKey == key
        }
    }

    func replace(snapshotKey key: String, session newSession: URLSession, unsubscribe newUnsubscribe: @escaping () -> Void) {
        let previous: (URLSession?, (() -> Void)?) = lock.withLock {
            let old = (self.session, self.unsubscribe)
            self.snapshotKey = key
            self.session = newSession
            self.unsubscribe = newUnsubscribe
            return old
        }
        previous.1?()
        previous.0?.invalidateAndCancel()
    }

    func invalidate(matching key: String) {
        let previous: (URLSession?, (() -> Void)?) = lock.withLock {
            guard self.snapshotKey == key else { return (nil, nil) }
            let old = (self.session, self.unsubscribe)
            self.snapshotKey = nil
            self.session = nil
            self.unsubscribe = nil
            return old
        }
        previous.1?()
        previous.0?.invalidateAndCancel()
    }

    func invalidateAll() {
        let previous: (URLSession?, (() -> Void)?) = lock.withLock {
            let old = (self.session, self.unsubscribe)
            self.snapshotKey = nil
            self.session = nil
            self.unsubscribe = nil
            return old
        }
        previous.1?()
        previous.0?.invalidateAndCancel()
    }
}

nonisolated private final class RssImageTransferDelegate: NSObject, URLSessionDownloadDelegate, Sendable {
    let origin: URL
    let headerNames: [String]
    let maxBytes: Int64

    init(origin: URL, headerNames: [String], maxBytes: Int64) {
        self.origin = origin
        self.headerNames = headerNames
        self.maxBytes = maxBytes
    }

    func urlSession(
        _ session: URLSession,
        task: URLSessionTask,
        willPerformHTTPRedirection response: HTTPURLResponse,
        newRequest request: URLRequest,
        completionHandler: @escaping (URLRequest?) -> Void
    ) {
        completionHandler(MediaTransfer.redirectedRequest(request, origin: origin, headerNames: headerNames))
    }

    func urlSession(
        _ session: URLSession,
        downloadTask: URLSessionDownloadTask,
        didWriteData bytesWritten: Int64,
        totalBytesWritten: Int64,
        totalBytesExpectedToWrite: Int64
    ) {
        if totalBytesWritten > maxBytes ||
            (totalBytesExpectedToWrite != NSURLSessionTransferSizeUnknown && totalBytesExpectedToWrite > maxBytes) {
            downloadTask.cancel()
        }
    }

    func urlSession(
        _ session: URLSession,
        downloadTask: URLSessionDownloadTask,
        didFinishDownloadingTo location: URL
    ) {}
}

import Foundation
import KotlinSharedUI

public enum MacRssTranslationBarHTML {
    public static let scheme = "flare-translate"
    public static let toggleHost = "toggle"
    public static let retryHost = "retry"

    private static let translateIconSVG =
        #"<svg class="flare-translation-icon" width="13" height="13" viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.45" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M2 3.5h7"/><path d="M5.5 2v1.5"/><path d="M7.5 3.5c-.5 2.4-2 4.6-4.5 6"/><path d="M3.5 5.5c.8 1.5 2 2.9 3.5 3.8"/><path d="M8.5 14l2.75-7 2.75 7"/><path d="M9.4 11.75h3.7"/></svg>"#

    private static let errorIconSVG =
        #"<svg class="flare-translation-icon" width="13" height="13" viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="1.45" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M7.14 2.5a1 1 0 0 1 1.72 0l5.4 9.25A1 1 0 0 1 13.4 13.25H2.6a1 1 0 0 1-.86-1.5Z"/><path d="M8 6v3"/><circle cx="8" cy="11.2" r="0.65" fill="currentColor" stroke="none"/></svg>"#

    public static func render(state: TranslationBarState?) -> String {
        guard let state else { return "" }
        let parts = TranslationBarFormatting.displayParts(for: state)
        let escapedPrefix = escapeHTML(parts.prefix)

        let inner: String
        switch state.status {
        case .idle:
            inner = """
            <a href="\(scheme)://\(toggleHost)" class="flare-translation-bar flare-translation-bar--action">\(translateIconSVG)<span>\(escapedPrefix)</span></a>
            """
        case .translated:
            let escapedCue = escapeHTML(parts.actionCue ?? TranslationBarFormatting.showOriginalLabel)
            let escapedA11y = escapeHTML(parts.accessibilityLabel)
            inner = """
            <a href="\(scheme)://\(toggleHost)" class="flare-translation-bar flare-translation-bar--translated" aria-label="\(escapedA11y)">\(translateIconSVG)<span class="flare-translation-meta">\(escapedPrefix)</span> <span class="flare-translation-sep" aria-hidden="true">·</span> <span class="flare-translation-action">\(escapedCue)</span></a>
            """
        case .translating:
            inner = """
            <span class="flare-translation-bar flare-translation-bar--translating" aria-busy="true"><span class="flare-translation-spinner" aria-hidden="true"></span><span>\(escapedPrefix)</span></span>
            """
        case .failed:
            inner = """
            <a href="\(scheme)://\(retryHost)" class="flare-translation-bar flare-translation-bar--error">\(errorIconSVG)<span>\(escapedPrefix)</span></a>
            """
        }
        return "<div class=\"flare-translation-bar-container\">\(inner)</div>"
    }

    public static func styles(isDark: Bool) -> String {
        let accent = isDark ? "rgba(88, 166, 255, 0.88)" : "rgba(9, 105, 218, 0.86)"
        let accentHover = isDark ? "#58a6ff" : "#0969da"
        let secondary = isDark ? "#8b949e" : "#57606a"
        let separator = isDark ? "rgba(139, 148, 158, 0.50)" : "rgba(87, 96, 106, 0.50)"
        let error = isDark ? "rgba(255, 69, 58, 0.90)" : "rgba(255, 59, 48, 0.90)"
        let errorHover = isDark ? "#ff453a" : "#ff3b30"
        let hoverBg = isDark ? "rgba(255, 255, 255, 0.06)" : "rgba(0, 0, 0, 0.05)"
        let spinnerTrack = isDark ? "rgba(139, 148, 158, 0.30)" : "rgba(87, 96, 106, 0.25)"

        return """
          .flare-translation-bar-container {
            margin: 6px 0 4px 0;
          }
          .markdown-body .flare-translation-bar {
            display: inline-flex;
            align-items: center;
            gap: 5px;
            padding: 2px 6px;
            margin-left: -6px;
            border-radius: 6px;
            font-size: 12px;
            line-height: 1.4;
            text-decoration: none;
            transition: background-color 140ms ease, color 140ms ease;
          }
          .markdown-body a.flare-translation-bar.flare-translation-bar--action {
            color: \(accent);
            cursor: pointer;
          }
          .markdown-body a.flare-translation-bar.flare-translation-bar--action:hover {
            color: \(accentHover);
            background-color: \(hoverBg);
            text-decoration: none;
          }
          .markdown-body a.flare-translation-bar.flare-translation-bar--translated {
            color: \(secondary);
            cursor: pointer;
          }
          .markdown-body a.flare-translation-bar.flare-translation-bar--translated .flare-translation-sep {
            color: \(separator);
          }
          .markdown-body a.flare-translation-bar.flare-translation-bar--translated .flare-translation-action {
            color: \(accent);
          }
          .markdown-body a.flare-translation-bar.flare-translation-bar--translated:hover {
            background-color: \(hoverBg);
            text-decoration: none;
          }
          .markdown-body a.flare-translation-bar.flare-translation-bar--translated:hover .flare-translation-action {
            color: \(accentHover);
          }
          .markdown-body a.flare-translation-bar.flare-translation-bar--error {
            color: \(error);
            cursor: pointer;
          }
          .markdown-body a.flare-translation-bar.flare-translation-bar--error:hover {
            color: \(errorHover);
            background-color: \(hoverBg);
            text-decoration: none;
          }
          .markdown-body .flare-translation-bar--translating {
            color: \(secondary);
            cursor: default;
            user-select: none;
            padding-left: 0;
            margin-left: 0;
          }
          .flare-translation-icon {
            flex-shrink: 0;
          }
          .flare-translation-spinner {
            display: inline-block;
            width: 11px;
            height: 11px;
            border: 1.5px solid \(spinnerTrack);
            border-top-color: \(secondary);
            border-radius: 50%;
            box-sizing: border-box;
            flex-shrink: 0;
            animation: flare-translate-spin 0.8s linear infinite;
          }
          @keyframes flare-translate-spin {
            to { transform: rotate(360deg); }
          }
        """
    }

    private static func escapeHTML(_ value: String) -> String {
        value
            .replacingOccurrences(of: "&", with: "&amp;")
            .replacingOccurrences(of: "<", with: "&lt;")
            .replacingOccurrences(of: ">", with: "&gt;")
            .replacingOccurrences(of: "\"", with: "&quot;")
            .replacingOccurrences(of: "'", with: "&#39;")
    }
}

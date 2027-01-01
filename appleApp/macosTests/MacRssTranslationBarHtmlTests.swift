import FlareAppleCore
import Foundation
import KotlinSharedUI
import XCTest
@testable import FlareAppleUI

@MainActor
final class MacRssTranslationBarHtmlTests: XCTestCase {
    func testNilStateReturnsEmptyString() {
        XCTAssertEqual(MacRssTranslationBarHTML.render(state: nil), "")
    }

    func testIdleStateEmitsToggleLinkWithLocalizedLabel() {
        let state = TranslationBarState(
            status: .idle,
            sourceLanguageCode: "ja",
            sourceLanguageDisplayName: "Japanese",
            clickEvent: ClickEventNoop.shared
        )
        let html = MacRssTranslationBarHTML.render(state: state)
        let expectedLabel = TranslationBarFormatting.label(for: state)
        XCTAssertTrue(html.contains(#"<a href="flare-translate://toggle""#), html)
        XCTAssertTrue(html.contains(expectedLabel), html)
        XCTAssertFalse(html.contains("flare-translate://retry"), html)
    }

    func testTranslatingStateEmitsNonClickableSpinnerElement() {
        let state = TranslationBarState(
            status: .translating,
            sourceLanguageCode: nil,
            sourceLanguageDisplayName: nil,
            clickEvent: ClickEventNoop.shared
        )
        let html = MacRssTranslationBarHTML.render(state: state)
        let expectedLabel = TranslationBarFormatting.label(for: state)
        XCTAssertFalse(html.contains("<a "), html)
        XCTAssertFalse(html.contains("href="), html)
        XCTAssertTrue(html.contains("flare-translation-spinner"), html)
        XCTAssertTrue(html.contains(expectedLabel), html)
    }

    func testTranslatedStateEmitsToggleLinkWithFormattedLabel() {
        let named = TranslationBarState(
            status: .translated,
            sourceLanguageCode: "ja",
            sourceLanguageDisplayName: "Japanese",
            clickEvent: ClickEventNoop.shared
        )
        let namedHTML = MacRssTranslationBarHTML.render(state: named)
        XCTAssertTrue(namedHTML.contains(#"<a href="flare-translate://toggle""#), namedHTML)
        XCTAssertTrue(namedHTML.contains(TranslationBarFormatting.label(for: named)), namedHTML)
        XCTAssertTrue(namedHTML.contains(TranslationBarFormatting.showOriginalLabel), namedHTML)
        XCTAssertTrue(namedHTML.contains("flare-translation-bar--translated"), namedHTML)
        XCTAssertTrue(
            namedHTML.contains(#"aria-label="Translated from Japanese · Show original""#),
            namedHTML
        )

        let unnamed = TranslationBarState(
            status: .translated,
            sourceLanguageCode: nil,
            sourceLanguageDisplayName: nil,
            clickEvent: ClickEventNoop.shared
        )
        let unnamedHTML = MacRssTranslationBarHTML.render(state: unnamed)
        XCTAssertTrue(unnamedHTML.contains(#"<a href="flare-translate://toggle""#), unnamedHTML)
        XCTAssertTrue(unnamedHTML.contains(TranslationBarFormatting.label(for: unnamed)), unnamedHTML)
    }

    func testFailedStateEmitsRetryLinkWithErrorStyling() {
        let state = TranslationBarState(
            status: .failed,
            sourceLanguageCode: "ja",
            sourceLanguageDisplayName: "Japanese",
            clickEvent: ClickEventNoop.shared
        )
        let html = MacRssTranslationBarHTML.render(state: state)
        let expectedLabel = TranslationBarFormatting.label(for: state)
        XCTAssertTrue(html.contains(#"<a href="flare-translate://retry""#), html)
        XCTAssertTrue(html.contains(expectedLabel), html)
        XCTAssertTrue(html.contains("flare-translation-bar--error"), html)
    }

    func testHTMLEscapesSpecialCharactersInLanguageDisplayName() {
        let state = TranslationBarState(
            status: .translated,
            sourceLanguageCode: "xx",
            sourceLanguageDisplayName: #"<script>alert("x" & 'y')</script>"#,
            clickEvent: ClickEventNoop.shared
        )
        let html = MacRssTranslationBarHTML.render(state: state)
        XCTAssertFalse(html.contains("<script>"), html)
        XCTAssertTrue(
            html.contains(#"&lt;script&gt;alert(&quot;x&quot; &amp; &#39;y&#39;)&lt;/script&gt;"#),
            html
        )
    }

    func testStylesIncludeSpinnerAnimationAndModeAwareColors() {
        let lightCSS = MacRssTranslationBarHTML.styles(isDark: false)
        let darkCSS = MacRssTranslationBarHTML.styles(isDark: true)
        XCTAssertTrue(lightCSS.contains("@keyframes flare-translate-spin"), lightCSS)
        XCTAssertTrue(lightCSS.contains(".flare-translation-bar--error:hover"), lightCSS)
        XCTAssertTrue(lightCSS.contains("color: #ff3b30;"), lightCSS)
        XCTAssertTrue(darkCSS.contains("color: #ff453a;"), darkCSS)
        XCTAssertTrue(lightCSS.contains("margin: 6px 0 4px 0;"), lightCSS)
        XCTAssertNotEqual(lightCSS, darkCSS)
    }
}

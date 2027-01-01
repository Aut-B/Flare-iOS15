import AppKit
import FlareAppleCore
import Foundation
import KotlinSharedUI
import SwiftUI
import XCTest
@testable import FlareAppleUI

@MainActor
final class TranslationBarViewTests: XCTestCase {
    func testTranslationBarFormattingAllStates() {
        let idle = TranslationBarState(
            status: .idle,
            sourceLanguageCode: "ja",
            sourceLanguageDisplayName: "Japanese",
            clickEvent: ClickEventNoop.shared
        )
        XCTAssertEqual(TranslationBarFormatting.label(for: idle), "Show translation")

        let translating = TranslationBarState(
            status: .translating,
            sourceLanguageCode: nil,
            sourceLanguageDisplayName: nil,
            clickEvent: ClickEventNoop.shared
        )
        XCTAssertEqual(TranslationBarFormatting.label(for: translating), "Translating…")

        let translatedNamed = TranslationBarState(
            status: .translated,
            sourceLanguageCode: "ja",
            sourceLanguageDisplayName: "Japanese",
            clickEvent: ClickEventNoop.shared
        )
        XCTAssertEqual(TranslationBarFormatting.label(for: translatedNamed), "Translated from Japanese")
        XCTAssertEqual(
            TranslationBarFormatting.accessibilityLabel(for: translatedNamed),
            "Translated from Japanese · Show original"
        )
        XCTAssertEqual(
            TranslationBarFormatting.displayParts(for: translatedNamed),
            TranslationBarFormatting.DisplayParts(
                prefix: "Translated from Japanese",
                actionCue: "Show original",
                accessibilityLabel: "Translated from Japanese · Show original"
            )
        )
        XCTAssertEqual(
            TranslationBarFormatting.displayParts(for: idle),
            TranslationBarFormatting.DisplayParts(
                prefix: "Show translation",
                actionCue: nil,
                accessibilityLabel: "Show translation"
            )
        )

        let translatedTrimmed = TranslationBarState(
            status: .translated,
            sourceLanguageCode: "fr",
            sourceLanguageDisplayName: "  French  ",
            clickEvent: ClickEventNoop.shared
        )
        XCTAssertEqual(TranslationBarFormatting.label(for: translatedTrimmed), "Translated from French")

        let translatedNilName = TranslationBarState(
            status: .translated,
            sourceLanguageCode: "ja",
            sourceLanguageDisplayName: nil,
            clickEvent: ClickEventNoop.shared
        )
        XCTAssertEqual(TranslationBarFormatting.label(for: translatedNilName), "Translated")

        let translatedBlankName = TranslationBarState(
            status: .translated,
            sourceLanguageCode: "ja",
            sourceLanguageDisplayName: "   \t\n ",
            clickEvent: ClickEventNoop.shared
        )
        XCTAssertEqual(TranslationBarFormatting.label(for: translatedBlankName), "Translated")

        let failed = TranslationBarState(
            status: .failed,
            sourceLanguageCode: "ja",
            sourceLanguageDisplayName: "Japanese",
            clickEvent: ClickEventNoop.shared
        )
        XCTAssertEqual(TranslationBarFormatting.label(for: failed), "Translation failed, tap to retry")
    }

    func testTranslationBarViewTranslatingAbsorbsTapsAndInteractiveStatesTriggerCallbacks() async throws {
        try XCTSkipUnless(
            ProcessInfo.processInfo.environment["CFFIXED_USER_HOME"]?.hasSuffix("/MacTimelineTestsHome") == true
                && NSHomeDirectory().hasSuffix("/MacTimelineTestsHome"),
            "Run the MacTimelineTests scheme to isolate application data"
        )
        _ = MacStatusActionAnimationTests.servicesReady
        _ = NSApplication.shared

        var outerTaps = 0
        var barTaps = 0
        let translatingState = TranslationBarState(
            status: .translating,
            sourceLanguageCode: nil,
            sourceLanguageDisplayName: nil,
            clickEvent: ClickEventDeeplink(url: "flare://translate")
        )
        try await clickCenter(
            of: TranslationBarView(state: translatingState) {
                barTaps += 1
            }
            .contentShape(Rectangle())
            .onTapGesture {
                outerTaps += 1
            }
        )
        XCTAssertEqual(barTaps, 0, "Translating bar must not trigger bar callback")
        XCTAssertEqual(outerTaps, 0, "Translating bar must absorb taps inside clickable containers")

        let translatingHost = NSHostingView(rootView: TranslationBarView(state: translatingState))
        translatingHost.frame = CGRect(x: 0, y: 0, width: 200, height: 32)
        translatingHost.layoutSubtreeIfNeeded()
        XCTAssertEqual(countButtons(in: translatingHost), 0, "Translating bar must not expose a button")

        var openedURLs: [URL] = []
        let expectedURL = try XCTUnwrap(URL(string: "flare://translate-action"))
        for status in [TranslationBarState.Status.idle, .translated, .failed] {
            barTaps = 0
            outerTaps = 0
            let state = TranslationBarState(
                status: status,
                sourceLanguageCode: "ja",
                sourceLanguageDisplayName: "Japanese",
                clickEvent: ClickEventDeeplink(url: expectedURL.absoluteString)
            )
            try await clickCenter(
                of: TranslationBarView(state: state) {
                    barTaps += 1
                }
                .contentShape(Rectangle())
                .onTapGesture {
                    outerTaps += 1
                }
            )
            XCTAssertEqual(barTaps, 1, "Expected \(status) to invoke onTap")
            XCTAssertEqual(outerTaps, 0, "Expected \(status) not to fall through to outer tap gesture")

            openedURLs.removeAll()
            try await clickCenter(
                of: TranslationBarView(state: state)
                    .environment(\.openURL, OpenURLAction { url in
                        openedURLs.append(url)
                        return .handled
                    })
            )
            XCTAssertEqual(openedURLs, [expectedURL], "Expected \(status) without onTap to invoke clickEvent")
        }
    }

    private func clickCenter<V: View>(of view: V) async throws {
        let host = NSHostingView(rootView: view.padding(4))
        let size = host.fittingSize
        let window = NSWindow(
            contentRect: CGRect(origin: .zero, size: size),
            styleMask: [.borderless],
            backing: .buffered,
            defer: false
        )
        window.isReleasedWhenClosed = false
        window.contentView = host
        window.makeKeyAndOrderFront(nil)
        defer { window.close() }
        host.layoutSubtreeIfNeeded()
        try await Task.sleep(for: .milliseconds(50))

        let point = CGPoint(x: size.width / 2, y: size.height / 2)
        for type in [NSEvent.EventType.leftMouseDown, .leftMouseUp] {
            let event = try XCTUnwrap(NSEvent.mouseEvent(
                with: type,
                location: point,
                modifierFlags: [],
                timestamp: ProcessInfo.processInfo.systemUptime,
                windowNumber: window.windowNumber,
                context: nil,
                eventNumber: 1,
                clickCount: 1,
                pressure: type == .leftMouseDown ? 1 : 0
            ))
            window.sendEvent(event)
        }
        try await Task.sleep(for: .milliseconds(50))
    }

    private func countButtons(in view: NSView) -> Int {
        var count = view is NSButton ? 1 : 0
        for subview in view.subviews {
            count += countButtons(in: subview)
        }
        return count
    }
}

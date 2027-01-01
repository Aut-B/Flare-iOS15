import Foundation
import XCTest
import FlareAppleUI

@MainActor
final class LocalizationFallbackTests: XCTestCase {
    func testEveryLocalizationTableCoversAllEnglishKeys() throws {
        let bundle = FlareAppleUILocalization.bundle
        let enURL = try XCTUnwrap(
            bundle.url(forResource: "Localizable", withExtension: "strings", subdirectory: "en.lproj"),
            "Expected en.lproj/Localizable.strings in main app bundle"
        )
        let enStrings = try loadStringsDictionary(at: enURL)
        XCTAssertGreaterThan(enStrings.count, 1000)

        let resourceURL = try XCTUnwrap(bundle.resourceURL)
        let lprojs = try FileManager.default.contentsOfDirectory(
            at: resourceURL,
            includingPropertiesForKeys: [.isDirectoryKey],
            options: [.skipsHiddenFiles]
        ).filter { url in
            let isDirectory = (try? url.resourceValues(forKeys: [.isDirectoryKey]).isDirectory) == true
            return isDirectory && url.pathExtension == "lproj"
        }

        var checkedLanguages = 0
        for lproj in lprojs {
            let lang = lproj.deletingPathExtension().lastPathComponent
            if lang == "en" || lang == "Base" { continue }

            let stringsURL = lproj.appendingPathComponent("Localizable.strings")
            guard FileManager.default.fileExists(atPath: stringsURL.path) else { continue }

            let localizedStrings = try loadStringsDictionary(at: stringsURL)
            let missingKeys = Set(enStrings.keys).subtracting(localizedStrings.keys)
            XCTAssertTrue(
                missingKeys.isEmpty,
                "\(lproj.lastPathComponent) is missing \(missingKeys.count) English fallback keys (sample: \(missingKeys.sorted().prefix(5)))"
            )
            checkedLanguages += 1
        }

        XCTAssertGreaterThan(checkedLanguages, 0)
    }

    func testTraditionalChineseFallsBackToEnglishInsteadOfRawKey() throws {
        let bundle = FlareAppleUILocalization.bundle
        let zhHantURL = try XCTUnwrap(
            bundle.url(forResource: "zh-Hant", withExtension: "lproj"),
            "Expected zh-Hant.lproj in main app bundle"
        )
        let zhHantBundle = try XCTUnwrap(Bundle(url: zhHantURL))

        // Existing zh-Hant translations must remain intact.
        let theme = zhHantBundle.localizedString(forKey: "appearance_theme", value: nil, table: nil)
        XCTAssertEqual(theme, "主題")

        // Keys without a zh-Hant translation must resolve to English instead of the raw key.
        let spacingKey = "appearance_post_line_spacing"
        let spacingViaBundle = zhHantBundle.localizedString(forKey: spacingKey, value: nil, table: nil)
        XCTAssertNotEqual(spacingViaBundle, spacingKey)
        XCTAssertFalse(spacingViaBundle.isEmpty)

        let spacingViaLocalizedString = String(
            localized: String.LocalizationValue(spacingKey),
            bundle: zhHantBundle
        )
        XCTAssertNotEqual(spacingViaLocalizedString, spacingKey)
        XCTAssertEqual(spacingViaLocalizedString, spacingViaBundle)
    }

    private func loadStringsDictionary(at url: URL) throws -> [String: String] {
        let data = try Data(contentsOf: url)
        let plist = try PropertyListSerialization.propertyList(from: data, options: [], format: nil)
        return try XCTUnwrap(plist as? [String: String], "Expected [String: String] plist at \(url.path)")
    }
}

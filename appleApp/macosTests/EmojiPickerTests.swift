import CoreGraphics
import Foundation
@preconcurrency import KotlinSharedUI
import XCTest
@testable import FlareAppleUI

@MainActor
final class EmojiPickerTests: XCTestCase {
    private func makeEmoji(
        _ shortcode: String,
        category: String = "",
        keywords: [String] = []
    ) -> UiEmoji {
        UiEmoji(
            shortcode: shortcode,
            url: "https://example.invalid/\(shortcode).png",
            category: category,
            searchKeywords: keywords,
            insertText: " \(shortcode) ",
            proxy: ProxyRef.Unbound.shared
        )
    }

    func testSectionOrderingPlacesRecentFirstNamedNaturallyAndUncategorizedLast() {
        let categories: [String: [UiEmoji]] = [
            "": [makeEmoji(":plain:", category: "")],
            "Pack 10": [makeEmoji(":p10:", category: "Pack 10")],
            "Pack 2": [makeEmoji(":p2:", category: "Pack 2")],
            "Empty": [],
            "Alpha": [makeEmoji(":a:", category: "Alpha")],
        ]
        let recent = [makeEmoji(":p2:", category: "Pack 2"), makeEmoji(":a:", category: "Alpha")]
        let snapshot = EmojiPickerCatalog.build(
            categories: categories,
            recent: recent,
            query: "",
            historyLoaded: true,
            uncategorizedTitle: "Other",
            recentTitle: "Recently used"
        )

        XCTAssertEqual(snapshot.sections.map(\.id), [
            .recent,
            .category("Alpha"),
            .category("Pack 2"),
            .category("Pack 10"),
            .category(""),
        ])
        XCTAssertEqual(snapshot.sections.first?.displayTitle, "Recently used")
        XCTAssertEqual(snapshot.sections.last?.displayTitle, "Other")
        XCTAssertTrue(snapshot.sections.allSatisfy(\.showsHeader))
        XCTAssertTrue(snapshot.showsCategoryDock)
        XCTAssertTrue(snapshot.showsDirectoryMenu)
        XCTAssertFalse(snapshot.showsEmptyState)
    }

    func testRecentHistoryCapsAt24AndDeduplicatesPreservingRecency() {
        let history = [makeEmoji(":e0:")] + (0..<30).map { makeEmoji(":e\($0):") }
        let snapshot = EmojiPickerCatalog.build(
            categories: ["All": history],
            recent: history,
            query: "",
            historyLoaded: true,
            uncategorizedTitle: "Other",
            recentTitle: "Recently used"
        )
        let recentItems = snapshot.sections.first(where: { $0.id == .recent })?.items ?? []
        XCTAssertEqual(recentItems.count, 24)
        XCTAssertEqual(recentItems.first?.shortcode, ":e0:")
        XCTAssertEqual(recentItems.last?.shortcode, ":e23:")
        XCTAssertEqual(Set(recentItems.map(\.shortcode)).count, 24)
    }

    func testSingleUncategorizedSectionWithoutRecentSuppressesHeaderAndDock() {
        let snapshot = EmojiPickerCatalog.build(
            categories: ["   ": [makeEmoji(":only:")]],
            recent: [],
            query: "",
            historyLoaded: true,
            uncategorizedTitle: "Other",
            recentTitle: "Recently used"
        )
        XCTAssertEqual(snapshot.sections.count, 1)
        XCTAssertEqual(snapshot.sections[0].displayTitle, "Other")
        XCTAssertFalse(snapshot.sections[0].showsHeader)
        XCTAssertFalse(snapshot.showsCategoryDock)
        XCTAssertFalse(snapshot.showsDirectoryMenu)
    }

    func testSearchFiltersIndividualEmojisDeduplicatesAndHidesDock() {
        let cat1 = makeEmoji(":blobcat_happy:", category: "Cats", keywords: ["smile", "meow"])
        let cat2 = makeEmoji(":blobcat_sob:", category: "Cats", keywords: ["cry"])
        let dupCat1 = makeEmoji(":blobcat_happy:", category: "Favorites", keywords: ["smile"])
        let dog = makeEmoji("[doge]", category: "Weibo", keywords: ["doge", "狗头"])

        let byKeyword = EmojiPickerCatalog.build(
            categories: ["Cats": [cat1, cat2], "Favorites": [dupCat1], "Weibo": [dog]],
            recent: [dog],
            query: "  MEOW  ",
            historyLoaded: true,
            uncategorizedTitle: "Other",
            recentTitle: "Recently used"
        )
        XCTAssertTrue(byKeyword.isSearching)
        XCTAssertEqual(byKeyword.searchResults.map(\.emoji.shortcode), [":blobcat_happy:"])
        XCTAssertEqual(byKeyword.searchResults.map(\.categoryTitle), ["Cats"])
        XCTAssertFalse(byKeyword.showsCategoryDock)
        XCTAssertFalse(byKeyword.showsDirectoryMenu)
        XCTAssertFalse(byKeyword.showsEmptyState)

        let deduplicated = EmojiPickerCatalog.build(
            categories: ["Cats": [cat1, cat2], "Favorites": [dupCat1], "Weibo": [dog]],
            recent: [dog],
            query: "smile",
            historyLoaded: true,
            uncategorizedTitle: "Other",
            recentTitle: "Recently used"
        )
        XCTAssertEqual(deduplicated.searchResults.map(\.emoji.shortcode), [":blobcat_happy:"])
        XCTAssertEqual(deduplicated.searchResults.map(\.categoryTitle), ["Cats"])

        let byCategory = EmojiPickerCatalog.build(
            categories: ["Cats": [cat1, cat2], "Weibo": [dog]],
            recent: [],
            query: "weibo",
            historyLoaded: true,
            uncategorizedTitle: "Other",
            recentTitle: "Recently used"
        )
        XCTAssertEqual(byCategory.searchResults.map(\.emoji.shortcode), ["[doge]"])
        XCTAssertEqual(byCategory.searchResults.map(\.categoryTitle), ["Weibo"])
    }

    func testEmptyStatesForLoadingEmptyServerAndUnmatchedSearchWithHistory() {
        let unmatchedSearch = EmojiPickerCatalog.build(
            categories: ["Cats": [makeEmoji(":cat:", category: "Cats")]],
            recent: [makeEmoji(":cat:", category: "Cats")],
            query: "zzzz",
            historyLoaded: true,
            uncategorizedTitle: "Other",
            recentTitle: "Recently used"
        )
        XCTAssertTrue(unmatchedSearch.showsEmptyState)
        XCTAssertEqual(unmatchedSearch.emptyStateKey, "emoji_search_empty")

        let loadingEmpty = EmojiPickerCatalog.build(
            categories: [:],
            recent: [],
            query: "",
            historyLoaded: false,
            uncategorizedTitle: "Other",
            recentTitle: "Recently used"
        )
        XCTAssertFalse(loadingEmpty.showsEmptyState)

        let loadedEmpty = EmojiPickerCatalog.build(
            categories: [:],
            recent: [],
            query: "",
            historyLoaded: true,
            uncategorizedTitle: "Other",
            recentTitle: "Recently used"
        )
        XCTAssertTrue(loadedEmpty.showsEmptyState)
        XCTAssertEqual(loadedEmpty.emptyStateKey, "emoji_empty")
    }

    func testTileIdentityDistinguishesSameShortcodeAcrossSectionsAndIndices() {
        let recentID = EmojiPickerCatalog.tileIdentity(sectionID: .recent, index: 0, shortcode: ":cat:")
        let catID = EmojiPickerCatalog.tileIdentity(sectionID: .category("Cats"), index: 0, shortcode: ":cat:")
        let dupIndexID = EmojiPickerCatalog.tileIdentity(sectionID: .category("Cats"), index: 1, shortcode: ":cat:")
        XCTAssertEqual(Set([recentID, catID, dupIndexID]).count, 3)
    }

    func testScrollSpyResolvesTopmostPassedSectionAndFallsBackToFirst() {
        let ids: [EmojiPickerSectionID] = [.recent, .category("A"), .category("B")]
        XCTAssertEqual(
            EmojiPickerScrollSpy.activeSection(orderedIDs: ids, headerMinYByID: [.recent: 40, .category("A"): 180]),
            .recent
        )
        XCTAssertEqual(
            EmojiPickerScrollSpy.activeSection(orderedIDs: ids, headerMinYByID: [.recent: -120, .category("A"): 12, .category("B"): 210]),
            .category("A")
        )
        XCTAssertEqual(
            EmojiPickerScrollSpy.activeSection(orderedIDs: ids, headerMinYByID: [.recent: -400, .category("A"): -120, .category("B"): -10]),
            .category("B")
        )
        XCTAssertNil(EmojiPickerScrollSpy.activeSection(orderedIDs: [], headerMinYByID: [:]))
    }

    func testReactionDismissPolicyRequiresCloseButtonOnRegularWidthAndMacOS() {
        XCTAssertFalse(StatusReactionDismissPolicy.prefersExplicitClose(isCompactWidth: true, isMacOS: false))
        XCTAssertTrue(StatusReactionDismissPolicy.prefersExplicitClose(isCompactWidth: false, isMacOS: false))
        XCTAssertTrue(StatusReactionDismissPolicy.prefersExplicitClose(isCompactWidth: true, isMacOS: true))
        XCTAssertTrue(StatusReactionDismissPolicy.prefersExplicitClose(isCompactWidth: false, isMacOS: true))
    }

    func testDispatchSelectionAlwaysInvokesCallbackAndRecordsHistory() {
        let emoji = makeEmoji(":solo:", category: "")
        var events: [String] = []
        EmojiPopup.dispatchSelection(
            emoji,
            onItemClicked: { events.append("click:\($0.shortcode)") },
            recordHistory: { events.append("record:\($0.shortcode)") }
        )
        XCTAssertEqual(events, ["record::solo:", "click::solo:"])
    }

    func testNewEmojiLocalizationKeysExistInStringCatalog() throws {
        let catalogURL = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .appendingPathComponent("Shared/FlareAppleResource/Resources/Localizable.xcstrings")
        let data = try Data(contentsOf: catalogURL)
        let json = try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
        let strings = try XCTUnwrap(json["strings"] as? [String: [String: Any]])
        for key in ["emoji_category_other", "emoji_categories", "emoji_insert_action"] {
            let localizations = try XCTUnwrap(strings[key]?["localizations"] as? [String: Any], "Missing \(key)")
            XCTAssertNotNil(localizations["en"], "Missing en for \(key)")
            XCTAssertNotNil(localizations["zh-Hans"], "Missing zh-Hans for \(key)")
            XCTAssertNotNil(localizations["zh-Hant"], "Missing zh-Hant for \(key)")
        }
    }

    func testComposeViewModelAddEmojiKeepsPickerOpenForContinuousInsertion() {
        let viewModel = ComposeContentViewModel(showEmoji: true)
        viewModel.addEmoji(emoji: makeEmoji(":blobcat_happy:", category: "Cats"))
        XCTAssertTrue(viewModel.showEmoji)
    }

    func testScrollTrackerOnlyEmitsWhenActiveSectionChangesAndRespectsLock() {
        let tracker = EmojiPickerScrollTracker()
        let ids: [EmojiPickerSectionID] = [.recent, .category("A"), .category("B")]
        let t0 = Date(timeIntervalSince1970: 1_000)

        XCTAssertEqual(
            tracker.record(minY: 28, for: .recent, orderedIDs: ids, threshold: 44, now: t0),
            .recent
        )
        // Subsequent per-pixel updates within the same section emit nil (no state thrashing).
        XCTAssertNil(tracker.record(minY: 180, for: .category("A"), orderedIDs: ids, threshold: 44, now: t0))
        XCTAssertNil(tracker.record(minY: 10, for: .recent, orderedIDs: ids, threshold: 44, now: t0))
        XCTAssertNil(tracker.record(minY: -20, for: .recent, orderedIDs: ids, threshold: 44, now: t0))

        // Crossing threshold into category A emits once, then stays silent while still in A.
        XCTAssertEqual(
            tracker.record(minY: 36, for: .category("A"), orderedIDs: ids, threshold: 44, now: t0),
            .category("A")
        )
        XCTAssertNil(tracker.record(minY: 12, for: .category("A"), orderedIDs: ids, threshold: 44, now: t0))

        // Programmatic jump lock suppresses intermediate scroll-spy updates until unlock.
        tracker.lock(activeSection: .category("B"), until: t0.addingTimeInterval(0.35))
        XCTAssertNil(
            tracker.record(minY: 10, for: .category("A"), orderedIDs: ids, threshold: 44, now: t0.addingTimeInterval(0.1))
        )

        // Removing recycled off-screen section prevents stale offsets after jumping back up.
        tracker.remove(sectionID: .category("B"))
        XCTAssertEqual(
            tracker.record(minY: 20, for: .recent, orderedIDs: ids, threshold: 44, now: t0.addingTimeInterval(0.5)),
            .category("A")
        )
        tracker.remove(sectionID: .category("A"))
        XCTAssertEqual(
            tracker.record(minY: 20, for: .recent, orderedIDs: ids, threshold: 44, now: t0.addingTimeInterval(0.6)),
            .recent
        )
    }

    func testSearchClearButtonUsesDistinctClearAccessibilityKey() throws {
        XCTAssertEqual(EmojiSearchHeader.clearButtonAccessibilityKey, "Clear")
        XCTAssertEqual(EmojiDismissCloseButton.accessibilityKey, "Cancel")
        XCTAssertNotEqual(
            EmojiSearchHeader.clearButtonAccessibilityKey,
            EmojiDismissCloseButton.accessibilityKey
        )

        let catalogURL = URL(fileURLWithPath: #filePath)
            .deletingLastPathComponent()
            .deletingLastPathComponent()
            .appendingPathComponent("Shared/FlareAppleResource/Resources/Localizable.xcstrings")
        let data = try Data(contentsOf: catalogURL)
        let json = try XCTUnwrap(JSONSerialization.jsonObject(with: data) as? [String: Any])
        let strings = try XCTUnwrap(json["strings"] as? [String: [String: Any]])
        let localizations = try XCTUnwrap(strings["Clear"]?["localizations"] as? [String: Any])
        XCTAssertNotNil(localizations["en"])
        XCTAssertNotNil(localizations["zh-Hans"])
        XCTAssertNotNil(localizations["zh-Hant"])
    }
}

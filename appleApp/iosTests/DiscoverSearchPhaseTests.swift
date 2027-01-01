import XCTest

@MainActor
final class DiscoverSearchPhaseTests: XCTestCase {
    func testHashtagTapEntersResultsAndCancelReturnsToDiscover() {
        var machine = DiscoverSearchPhaseMachine()
        XCTAssertEqual(machine.phase, .discover)

        machine.selectHashtag("#SwiftUI")
        XCTAssertEqual(machine.phase, .results("#SwiftUI"))
        XCTAssertEqual(machine.committedQuery, "#SwiftUI")
        XCTAssertEqual(machine.searchText, "#SwiftUI")

        machine.cancelSearch()
        XCTAssertEqual(machine.phase, .discover)
        XCTAssertEqual(machine.committedQuery, "")
        XCTAssertEqual(machine.searchText, "")
    }

    func testRefocusingFromResultsShowsSuggestionsWithoutLosingCommittedQueryUntilCleared() {
        var machine = DiscoverSearchPhaseMachine()

        machine.commitSearch("mika")
        XCTAssertEqual(machine.phase, .results("mika"))

        machine.beginEditing()
        XCTAssertEqual(machine.phase, .suggestions)
        XCTAssertEqual(machine.committedQuery, "mika")

        machine.updateDraftText("mi")
        XCTAssertEqual(machine.searchText, "mi")
        XCTAssertEqual(machine.committedQuery, "mika")

        machine.clearSearch()
        XCTAssertEqual(machine.phase, .discover)
        XCTAssertEqual(machine.committedQuery, "")
        XCTAssertEqual(machine.searchText, "")
    }

    func testEmptyAndWhitespaceSearchSubmissionDoesNotEnterResults() {
        var machine = DiscoverSearchPhaseMachine()
        machine.beginEditing()

        XCTAssertFalse(machine.commitSearch(""))
        XCTAssertEqual(machine.phase, .suggestions)
        XCTAssertEqual(machine.committedQuery, "")

        XCTAssertFalse(machine.commitSearch("   \n\t  "))
        XCTAssertEqual(machine.phase, .suggestions)
        XCTAssertEqual(machine.committedQuery, "")

        XCTAssertFalse(machine.selectHashtag("   "))
        XCTAssertEqual(machine.phase, .suggestions)
    }

    func testCommitAndSelectHashtagTrimWhitespace() {
        var machine = DiscoverSearchPhaseMachine()

        XCTAssertTrue(machine.commitSearch("  flare app  "))
        XCTAssertEqual(machine.phase, .results("flare app"))
        XCTAssertEqual(machine.committedQuery, "flare app")
        XCTAssertEqual(machine.searchText, "flare app")

        XCTAssertTrue(machine.selectHashtag("  #iOS  "))
        XCTAssertEqual(machine.phase, .results("#iOS"))
        XCTAssertEqual(machine.committedQuery, "#iOS")
        XCTAssertEqual(machine.searchText, "#iOS")
    }

    func testClearSearchResetsFromSuggestionsAndResults() {
        var machine = DiscoverSearchPhaseMachine()
        machine.beginEditing()
        machine.updateDraftText("draft")
        machine.clearSearch()
        XCTAssertEqual(machine.phase, .discover)
        XCTAssertEqual(machine.committedQuery, "")
        XCTAssertEqual(machine.searchText, "")

        machine.commitSearch("swift")
        machine.beginEditing()
        machine.updateDraftText("")
        machine.clearSearch()
        XCTAssertEqual(machine.phase, .discover)
        XCTAssertEqual(machine.committedQuery, "")
        XCTAssertEqual(machine.searchText, "")
    }

    func testInitWithInitialQueryAndEmptySuggestionsFlag() {
        let withQuery = DiscoverSearchPhaseMachine(initialQuery: "  #Flare  ", startsInSuggestionsWhenEmpty: true)
        XCTAssertEqual(withQuery.phase, .results("#Flare"))
        XCTAssertEqual(withQuery.committedQuery, "#Flare")
        XCTAssertEqual(withQuery.searchText, "#Flare")
        XCTAssertTrue(withQuery.isShowingResults)

        let emptySearch = DiscoverSearchPhaseMachine(initialQuery: "   ", startsInSuggestionsWhenEmpty: true)
        XCTAssertEqual(emptySearch.phase, .suggestions)
        XCTAssertEqual(emptySearch.committedQuery, "")
        XCTAssertEqual(emptySearch.searchText, "")
        XCTAssertFalse(emptySearch.isShowingResults)

        let emptyDiscover = DiscoverSearchPhaseMachine()
        XCTAssertEqual(emptyDiscover.phase, .discover)
        XCTAssertFalse(emptyDiscover.isShowingResults)
    }

    func testEmptyDraftUpdateInResultsDoesNotClobberSearchText() {
        var machine = DiscoverSearchPhaseMachine()
        machine.commitSearch("mika")

        // Simulates UIKit delivering "" while .results is active (even before isSearchPresented flips false).
        machine.updateDraftText("")
        XCTAssertEqual(machine.phase, .results("mika"))
        XCTAssertEqual(machine.committedQuery, "mika")
        XCTAssertEqual(machine.searchText, "mika")

        // Clearing inside .suggestions remains allowed and does not drop committedQuery.
        machine.beginEditing()
        machine.updateDraftText("")
        XCTAssertEqual(machine.phase, .suggestions)
        XCTAssertEqual(machine.searchText, "")
        XCTAssertEqual(machine.committedQuery, "mika")
    }

    func testApplySearchTextChangePreservesResultsDuringCommitSettleAndClearsOnExplicitClear() {
        var machine = DiscoverSearchPhaseMachine()
        machine.commitSearch("mika")

        // Post-commit UIKit empty write while settling keeps results intact and asks to restore search bar text.
        let settleAction = machine.applySearchTextChange("", isSettlingCommit: true)
        XCTAssertEqual(settleAction, .restoreCommittedQuery("mika"))
        XCTAssertEqual(machine.phase, .results("mika"))
        XCTAssertEqual(machine.committedQuery, "mika")
        XCTAssertEqual(machine.searchText, "mika")

        // Re-applying the restored committed query while in results is a no-op.
        XCTAssertEqual(machine.applySearchTextChange("mika", isSettlingCommit: true), .none)
        XCTAssertEqual(machine.phase, .results("mika"))

        // Explicit user clear once settled clears results and enters suggestions.
        let clearAction = machine.applySearchTextChange("", isSettlingCommit: false)
        XCTAssertEqual(clearAction, .clearedResultsToSuggestions)
        XCTAssertEqual(machine.phase, .suggestions)
        XCTAssertEqual(machine.committedQuery, "")
        XCTAssertEqual(machine.searchText, "")

        // Typing a non-empty edit from results enters suggestions even if settle has not finished yet.
        machine.commitSearch("mika")
        let editAction = machine.applySearchTextChange("mik", isSettlingCommit: true)
        XCTAssertEqual(editAction, .beganEditing("mik"))
        XCTAssertEqual(machine.phase, .suggestions)
        XCTAssertEqual(machine.searchText, "mik")
        XCTAssertEqual(machine.committedQuery, "mika")
    }
}

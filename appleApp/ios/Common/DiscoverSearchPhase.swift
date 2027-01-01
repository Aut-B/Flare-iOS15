import Foundation

enum DiscoverSearchPhase: Equatable {
    case discover
    case suggestions
    case results(String)
}

enum SearchTextChangeAction: Equatable {
    case none
    case beganEditing(String)
    case clearedResultsToSuggestions
    case restoreCommittedQuery(String)
}

struct DiscoverSearchPhaseMachine: Equatable {
    private(set) var phase: DiscoverSearchPhase
    private(set) var searchText: String
    private(set) var committedQuery: String

    init(initialQuery: String = "", startsInSuggestionsWhenEmpty: Bool = false) {
        let trimmed = initialQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.isEmpty {
            self.phase = startsInSuggestionsWhenEmpty ? .suggestions : .discover
            self.searchText = ""
            self.committedQuery = ""
        } else {
            self.phase = .results(trimmed)
            self.searchText = trimmed
            self.committedQuery = trimmed
        }
    }

    var isShowingResults: Bool {
        if case .results = phase {
            return true
        }
        return false
    }

    mutating func beginEditing() {
        phase = .suggestions
    }

    mutating func updateDraftText(_ text: String) {
        // Ignore empty writes delivered while .results is active (e.g. post-commit UIKit dismissal).
        guard !(text.isEmpty && isShowingResults) else { return }
        searchText = text
    }

    mutating func applySearchTextChange(
        _ newValue: String,
        isSettlingCommit: Bool
    ) -> SearchTextChangeAction {
        if newValue.isEmpty && isShowingResults {
            if isSettlingCommit {
                // Preserve results when UIKit delivers an empty write while settling a committed search.
                updateDraftText("")
                return .restoreCommittedQuery(committedQuery)
            }
            clearSearch()
            beginEditing()
            return .clearedResultsToSuggestions
        }
        if isShowingResults && newValue != committedQuery {
            beginEditing()
        }
        updateDraftText(newValue)
        if !isShowingResults {
            return .beganEditing(newValue)
        }
        return .none
    }

    @discardableResult
    mutating func commitSearch(_ rawQuery: String) -> Bool {
        let trimmed = rawQuery.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return false }
        committedQuery = trimmed
        searchText = trimmed
        phase = .results(trimmed)
        return true
    }

    @discardableResult
    mutating func selectHashtag(_ hashtag: String) -> Bool {
        commitSearch(hashtag)
    }

    mutating func cancelSearch() {
        clearSearch()
    }

    mutating func clearSearch() {
        committedQuery = ""
        searchText = ""
        phase = .discover
    }
}

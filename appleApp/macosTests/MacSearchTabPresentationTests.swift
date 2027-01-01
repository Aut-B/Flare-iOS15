import XCTest
@testable import FlareAppleUI

final class MacSearchTabPresentationTests: XCTestCase {
    func testTabBarHiddenWhenAtMostOneTabAndNoFilters() {
        XCTAssertFalse(SearchTabBarLayout.shouldShowBar(tabCount: 0, filterCount: 0))
        XCTAssertFalse(SearchTabBarLayout.shouldShowBar(tabCount: 1, filterCount: 0))
        XCTAssertFalse(SearchTabBarLayout.shouldShowBar(tabCount: 0, filterCount: 1))
        XCTAssertFalse(SearchTabBarLayout.shouldShowBar(tabCount: 1, filterCount: 1))
        XCTAssertFalse(SearchTabBarLayout.shouldShowTabStrip(tabCount: 0))
        XCTAssertFalse(SearchTabBarLayout.shouldShowTabStrip(tabCount: 1))
        XCTAssertFalse(SearchTabBarLayout.shouldShowFilterPicker(filterCount: 0))
        XCTAssertFalse(SearchTabBarLayout.shouldShowFilterPicker(filterCount: 1))
    }

    func testTabBarShownWhenMultipleTabsWithoutFilters() {
        XCTAssertTrue(SearchTabBarLayout.shouldShowBar(tabCount: 2, filterCount: 0))
        XCTAssertTrue(SearchTabBarLayout.shouldShowTabStrip(tabCount: 2))
        XCTAssertFalse(SearchTabBarLayout.shouldShowFilterPicker(filterCount: 0))
        XCTAssertFalse(SearchTabBarLayout.shouldShowFilterPicker(filterCount: 1))
    }

    func testTabBarShownWhenSingleTabHasFilters() {
        XCTAssertTrue(SearchTabBarLayout.shouldShowBar(tabCount: 1, filterCount: 2))
        XCTAssertFalse(SearchTabBarLayout.shouldShowTabStrip(tabCount: 1))
        XCTAssertTrue(SearchTabBarLayout.shouldShowFilterPicker(filterCount: 2))
    }

    func testTabBarShownWhenMultipleTabsAndFiltersPresent() {
        XCTAssertTrue(SearchTabBarLayout.shouldShowBar(tabCount: 3, filterCount: 2))
        XCTAssertTrue(SearchTabBarLayout.shouldShowTabStrip(tabCount: 3))
        XCTAssertTrue(SearchTabBarLayout.shouldShowFilterPicker(filterCount: 2))
    }

    func testEmptyDraftShowsRecentSectionsOnly() {
        let sections = SearchSuggestionSections.resolve(
            draftQuery: "   \n ",
            recentProfileCount: 2,
            recentKeywordCount: 3,
            suggestedHashtagCount: 4,
            suggestedUserCount: 5,
            isLoadingSuggestions: true
        )

        XCTAssertTrue(sections.showsRecentProfiles)
        XCTAssertTrue(sections.showsRecentKeywords)
        XCTAssertTrue(sections.showsClearRecentProfiles)
        XCTAssertTrue(sections.showsClearRecentKeywords)
        XCTAssertFalse(sections.showsSuggestedHashtags)
        XCTAssertFalse(sections.showsSuggestedUsers)
        XCTAssertFalse(sections.showsLoadingSuggestions)
        XCTAssertTrue(sections.hasAnyContent)
    }

    func testEmptyDraftWithNoRecentsHasNoContent() {
        let sections = SearchSuggestionSections.resolve(
            draftQuery: "",
            recentProfileCount: 0,
            recentKeywordCount: 0,
            suggestedHashtagCount: 2,
            suggestedUserCount: 2,
            isLoadingSuggestions: true
        )

        XCTAssertFalse(sections.showsRecentProfiles)
        XCTAssertFalse(sections.showsRecentKeywords)
        XCTAssertFalse(sections.showsClearRecentProfiles)
        XCTAssertFalse(sections.showsClearRecentKeywords)
        XCTAssertFalse(sections.showsSuggestedHashtags)
        XCTAssertFalse(sections.showsSuggestedUsers)
        XCTAssertFalse(sections.showsLoadingSuggestions)
        XCTAssertFalse(sections.hasAnyContent)
    }

    func testNonEmptyDraftHidesRecentSectionsWhenLiveSuggestionsPresent() {
        let sections = SearchSuggestionSections.resolve(
            draftQuery: "flare",
            recentProfileCount: 1,
            recentKeywordCount: 2,
            suggestedHashtagCount: 3,
            suggestedUserCount: 4,
            isLoadingSuggestions: false
        )

        XCTAssertFalse(sections.showsRecentProfiles)
        XCTAssertFalse(sections.showsRecentKeywords)
        XCTAssertFalse(sections.showsClearRecentProfiles)
        XCTAssertFalse(sections.showsClearRecentKeywords)
        XCTAssertTrue(sections.showsSuggestedHashtags)
        XCTAssertTrue(sections.showsSuggestedUsers)
        XCTAssertFalse(sections.showsLoadingSuggestions)
        XCTAssertTrue(sections.hasAnyContent)
    }

    func testNonEmptyDraftShowsMatchedRecentsWhenNoLiveSuggestions() {
        let sections = SearchSuggestionSections.resolve(
            draftQuery: "flare",
            recentProfileCount: 1,
            recentKeywordCount: 2,
            suggestedHashtagCount: 0,
            suggestedUserCount: 0,
            isLoadingSuggestions: false
        )

        XCTAssertTrue(sections.showsRecentProfiles)
        XCTAssertTrue(sections.showsRecentKeywords)
        XCTAssertFalse(sections.showsClearRecentProfiles)
        XCTAssertFalse(sections.showsClearRecentKeywords)
        XCTAssertFalse(sections.showsSuggestedHashtags)
        XCTAssertFalse(sections.showsSuggestedUsers)
        XCTAssertFalse(sections.showsLoadingSuggestions)
        XCTAssertTrue(sections.hasAnyContent)
    }

    func testNonEmptyDraftShowsLoadingWhenDebouncedFetchInFlight() {
        let sections = SearchSuggestionSections.resolve(
            draftQuery: "art",
            recentProfileCount: 0,
            recentKeywordCount: 0,
            suggestedHashtagCount: 0,
            suggestedUserCount: 0,
            isLoadingSuggestions: true
        )

        XCTAssertFalse(sections.showsRecentProfiles)
        XCTAssertFalse(sections.showsRecentKeywords)
        XCTAssertFalse(sections.showsSuggestedHashtags)
        XCTAssertFalse(sections.showsSuggestedUsers)
        XCTAssertTrue(sections.showsLoadingSuggestions)
        XCTAssertTrue(sections.hasAnyContent)
    }

    func testDistinctHashtagDescriptionOmitsBlankAndDuplicateVariants() {
        XCTAssertNil(distinctHashtagDescription(hashtag: "#Art", description: nil, searchContent: "#Art"))
        XCTAssertNil(distinctHashtagDescription(hashtag: "#Art", description: "   ", searchContent: "#Art"))
        XCTAssertNil(distinctHashtagDescription(hashtag: "#Art", description: "#art", searchContent: "art"))
        XCTAssertNil(distinctHashtagDescription(hashtag: "#Art", description: "ART", searchContent: "#Art"))
        XCTAssertNil(distinctHashtagDescription(hashtag: "Art", description: "#ART", searchContent: "#art"))
        XCTAssertEqual(
            distinctHashtagDescription(hashtag: "#Art", description: "  艺术  ", searchContent: "#Art"),
            "艺术"
        )
    }
}

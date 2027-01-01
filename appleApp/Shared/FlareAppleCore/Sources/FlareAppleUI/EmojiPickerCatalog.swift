import CoreGraphics
import Foundation
@preconcurrency import KotlinSharedUI

public enum EmojiPickerSectionID: Hashable, Sendable {
    case recent
    case category(String)

    public var storageKey: String {
        switch self {
        case .recent:
            "recent"
        case .category(let key):
            "category:\(key)"
        }
    }
}

public struct EmojiPickerSection: Identifiable {
    public let id: EmojiPickerSectionID
    public let rawCategory: String?
    public let displayTitle: String
    public let items: [UiEmoji]
    public let showsHeader: Bool

    public var dockIconEmoji: UiEmoji? {
        items.first
    }

    public init(
        id: EmojiPickerSectionID,
        rawCategory: String?,
        displayTitle: String,
        items: [UiEmoji],
        showsHeader: Bool
    ) {
        self.id = id
        self.rawCategory = rawCategory
        self.displayTitle = displayTitle
        self.items = items
        self.showsHeader = showsHeader
    }
}

public enum EmojiPopupDismissAction {
    case none
    case done(() -> Void)
    case close(() -> Void)
}

public struct EmojiPickerSearchMatch {
    public let emoji: UiEmoji
    public let categoryTitle: String

    public init(emoji: UiEmoji, categoryTitle: String) {
        self.emoji = emoji
        self.categoryTitle = categoryTitle
    }
}

public struct EmojiPickerSnapshot {
    public let sections: [EmojiPickerSection]
    public let searchResults: [EmojiPickerSearchMatch]
    public let isSearching: Bool
    public let showsCategoryDock: Bool
    public let showsDirectoryMenu: Bool
    public let showsEmptyState: Bool
    public let emptyStateKey: String

    public var navigableSectionIDs: [EmojiPickerSectionID] {
        sections.map(\.id)
    }

    public var categorySections: [EmojiPickerSection] {
        sections.filter { $0.id != .recent }
    }
}

public enum EmojiPickerCatalog {
    public static let defaultRecentLimit = 24

    public static func build(
        categories: [String: [UiEmoji]],
        recent: [UiEmoji],
        query: String,
        historyLoaded: Bool,
        uncategorizedTitle: String,
        recentTitle: String,
        recentLimit: Int = defaultRecentLimit
    ) -> EmojiPickerSnapshot {
        let trimmedQuery = query.trimmingCharacters(in: .whitespacesAndNewlines)
        let isSearching = !trimmedQuery.isEmpty

        let orderedCategories = orderedCategoryBuckets(
            from: categories,
            uncategorizedTitle: uncategorizedTitle
        )

        if isSearching {
            var seenShortcodes = Set<String>()
            var matches: [EmojiPickerSearchMatch] = []

            for bucket in orderedCategories {
                let categoryMatches =
                    (!bucket.rawKey.isEmpty && bucket.rawKey.localizedCaseInsensitiveContains(trimmedQuery)) ||
                    bucket.displayTitle.localizedCaseInsensitiveContains(trimmedQuery)

                for emoji in bucket.items {
                    guard !seenShortcodes.contains(emoji.shortcode) else { continue }
                    let emojiMatches =
                        categoryMatches ||
                        emoji.shortcode.localizedCaseInsensitiveContains(trimmedQuery) ||
                        emoji.searchKeywords.contains { keyword in
                            keyword.localizedCaseInsensitiveContains(trimmedQuery)
                        }
                    if emojiMatches {
                        seenShortcodes.insert(emoji.shortcode)
                        matches.append(
                            EmojiPickerSearchMatch(
                                emoji: emoji,
                                categoryTitle: bucket.displayTitle
                            )
                        )
                    }
                }
            }

            return EmojiPickerSnapshot(
                sections: [],
                searchResults: matches,
                isSearching: true,
                showsCategoryDock: false,
                showsDirectoryMenu: false,
                showsEmptyState: matches.isEmpty,
                emptyStateKey: "emoji_search_empty"
            )
        }

        let deduplicatedRecent = deduplicatedRecentItems(recent, limit: recentLimit)
        let totalSectionCount = (deduplicatedRecent.isEmpty ? 0 : 1) + orderedCategories.count
        let suppressesSingleUncategorizedHeader =
            totalSectionCount == 1 &&
            deduplicatedRecent.isEmpty &&
            orderedCategories.first?.isUncategorized == true

        var sections: [EmojiPickerSection] = []
        sections.reserveCapacity(totalSectionCount)

        if !deduplicatedRecent.isEmpty {
            sections.append(
                EmojiPickerSection(
                    id: .recent,
                    rawCategory: nil,
                    displayTitle: recentTitle,
                    items: deduplicatedRecent,
                    showsHeader: true
                )
            )
        }

        for bucket in orderedCategories {
            sections.append(
                EmojiPickerSection(
                    id: .category(bucket.rawKey),
                    rawCategory: bucket.rawKey,
                    displayTitle: bucket.displayTitle,
                    items: bucket.items,
                    showsHeader: !suppressesSingleUncategorizedHeader
                )
            )
        }

        return EmojiPickerSnapshot(
            sections: sections,
            searchResults: [],
            isSearching: false,
            showsCategoryDock: sections.count >= 2,
            showsDirectoryMenu: orderedCategories.count >= 2,
            showsEmptyState: sections.isEmpty && historyLoaded,
            emptyStateKey: "emoji_empty"
        )
    }

    public static func tileIdentity(
        sectionID: EmojiPickerSectionID,
        index: Int,
        shortcode: String
    ) -> String {
        "\(sectionID.storageKey)|\(index)|\(shortcode)"
    }

    private struct CategoryBucket {
        let rawKey: String
        let displayTitle: String
        let items: [UiEmoji]
        let isUncategorized: Bool
    }

    private static func orderedCategoryBuckets(
        from categories: [String: [UiEmoji]],
        uncategorizedTitle: String
    ) -> [CategoryBucket] {
        var named: [(key: String, items: [UiEmoji])] = []
        var uncategorizedEntries: [(key: String, items: [UiEmoji])] = []

        for (key, items) in categories where !items.isEmpty {
            if key.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                uncategorizedEntries.append((key, items))
            } else {
                named.append((key, items))
            }
        }

        named.sort { lhs, rhs in
            let order = lhs.key.localizedStandardCompare(rhs.key)
            if order == .orderedSame {
                return lhs.key < rhs.key
            }
            return order == .orderedAscending
        }

        var buckets = named.map { entry in
            CategoryBucket(
                rawKey: entry.key,
                displayTitle: entry.key,
                items: entry.items,
                isUncategorized: false
            )
        }

        if !uncategorizedEntries.isEmpty {
            uncategorizedEntries.sort { $0.key < $1.key }
            let mergedItems = uncategorizedEntries.flatMap(\.items)
            buckets.append(
                CategoryBucket(
                    rawKey: "",
                    displayTitle: uncategorizedTitle,
                    items: mergedItems,
                    isUncategorized: true
                )
            )
        }

        return buckets
    }

    private static func deduplicatedRecentItems(
        _ recent: [UiEmoji],
        limit: Int
    ) -> [UiEmoji] {
        guard limit > 0, !recent.isEmpty else { return [] }
        var seen = Set<String>()
        var result: [UiEmoji] = []
        result.reserveCapacity(min(recent.count, limit))

        for item in recent {
            guard seen.insert(item.shortcode).inserted else { continue }
            result.append(item)
            if result.count == limit {
                break
            }
        }
        return result
    }
}

public enum EmojiPickerScrollSpy {
    public static func activeSection(
        orderedIDs: [EmojiPickerSectionID],
        headerMinYByID: [EmojiPickerSectionID: CGFloat],
        threshold: CGFloat = 24
    ) -> EmojiPickerSectionID? {
        guard let first = orderedIDs.first else { return nil }
        var current: EmojiPickerSectionID?
        for id in orderedIDs {
            if let minY = headerMinYByID[id], minY <= threshold {
                current = id
            }
        }
        return current ?? first
    }
}

public final class EmojiPickerScrollTracker {
    private var minYByID: [EmojiPickerSectionID: CGFloat] = [:]
    private var activeSectionID: EmojiPickerSectionID?
    private var unlockDate: Date = .distantPast

    public init() {}

    public func record(
        minY: CGFloat,
        for sectionID: EmojiPickerSectionID,
        orderedIDs: [EmojiPickerSectionID],
        threshold: CGFloat = 44,
        now: Date = Date()
    ) -> EmojiPickerSectionID? {
        minYByID[sectionID] = minY
        guard now >= unlockDate else { return nil }
        guard let resolved = EmojiPickerScrollSpy.activeSection(
            orderedIDs: orderedIDs,
            headerMinYByID: minYByID,
            threshold: threshold
        ), resolved != activeSectionID else {
            return nil
        }
        activeSectionID = resolved
        return resolved
    }

    public func lock(activeSection: EmojiPickerSectionID, until date: Date) {
        activeSectionID = activeSection
        unlockDate = date
    }

    public func remove(sectionID: EmojiPickerSectionID) {
        minYByID.removeValue(forKey: sectionID)
    }

    public func prune(keeping orderedIDs: [EmojiPickerSectionID]) -> EmojiPickerSectionID? {
        let validIDs = Set(orderedIDs)
        minYByID = minYByID.filter { validIDs.contains($0.key) }
        if let active = activeSectionID, !validIDs.contains(active) {
            activeSectionID = orderedIDs.first
            return activeSectionID
        }
        if activeSectionID == nil {
            activeSectionID = orderedIDs.first
            return activeSectionID
        }
        return nil
    }
}

public enum StatusReactionDismissPolicy {
    public static func prefersExplicitClose(
        isCompactWidth: Bool,
        isMacOS: Bool
    ) -> Bool {
        isMacOS || !isCompactWidth
    }
}

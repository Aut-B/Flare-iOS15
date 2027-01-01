import CoreGraphics
import Foundation
import KotlinSharedUI

public let galleryMediaTextEstimatedHeight: CGFloat = 46

public enum GalleryPlaceholderMetrics {
    public static let loadingCount = 12
    public static let aspectRatios: [CGFloat] = [0.78, 1.15, 0.95, 1.30, 0.85, 1.05, 0.72, 1.20]
    public static let authorWidthFractions: [CGFloat] = [0.55, 0.45, 0.65, 0.50, 0.60, 0.48, 0.62, 0.52]
    public static let mediaCaptionLineCounts: [Int] = [2, 1, 2, 2, 1, 2, 1, 2]

    private static func normalizedIndex(_ variant: Int, count: Int) -> Int {
        ((variant % count) + count) % count
    }

    public static func aspectRatio(for variant: Int) -> CGFloat {
        aspectRatios[normalizedIndex(variant, count: aspectRatios.count)]
    }

    public static func authorWidthFraction(for variant: Int) -> CGFloat {
        authorWidthFractions[normalizedIndex(variant, count: authorWidthFractions.count)]
    }

    public static func showsCaptionPlaceholder(
        showMedia: Bool,
        galleryContentDisplay: GalleryContentDisplay
    ) -> Bool {
        !showMedia || galleryContentDisplay == .show
    }

    public static func captionLineCount(for variant: Int, showMedia: Bool) -> Int {
        showMedia
            ? mediaCaptionLineCounts[normalizedIndex(variant, count: mediaCaptionLineCounts.count)]
            : 3
    }
}

public func resolveGalleryPostTextContent(
    post: UiTimelineV2.Post,
    showOriginalWithTranslation: Bool,
    expandContentWarning: Bool
) -> [UiRichText] {
    let isTranslated = post.translationDisplayState == .translated
    let bodyTexts = post.content
        .visiblePostText(translated: isTranslated, showOriginal: showOriginalWithTranslation)
        .filter { !$0.isEmpty }
    let cwTexts = post.contentWarning?
        .visiblePostText(translated: isTranslated, showOriginal: showOriginalWithTranslation)
        .filter { !$0.isEmpty } ?? []
    if !cwTexts.isEmpty && (!expandContentWarning || bodyTexts.isEmpty) {
        return cwTexts
    }
    return bodyTexts
}

public func resolveGalleryFeedMediaText(
    feed: UiTimelineV2.Feed,
    showOriginalWithTranslation: Bool
) -> (text: String, isTitle: Bool)? {
    if let title = feed.visibleTitle(showOriginal: showOriginalWithTranslation),
       !title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
        return (text: title, isTitle: true)
    }
    if let description = feed.visibleDescription(showOriginal: showOriginalWithTranslation),
       !description.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
        return (text: description, isTitle: false)
    }
    return nil
}

public func galleryEstimatedMediaTextHeight(
    post: UiTimelineV2.Post,
    galleryContentDisplay: GalleryContentDisplay,
    showOriginalWithTranslation: Bool,
    expandContentWarning: Bool
) -> CGFloat {
    guard galleryContentDisplay.resolve(preferred: post.preferredShowGalleryContent) else {
        return 0
    }
    let contents = resolveGalleryPostTextContent(
        post: post,
        showOriginalWithTranslation: showOriginalWithTranslation,
        expandContentWarning: expandContentWarning
    )
    return contents.isEmpty ? 0 : galleryMediaTextEstimatedHeight
}

public func galleryEstimatedMediaTextHeight(
    feed: UiTimelineV2.Feed,
    galleryContentDisplay: GalleryContentDisplay,
    showOriginalWithTranslation: Bool
) -> CGFloat {
    guard galleryContentDisplay.resolve(preferred: feed.preferredShowGalleryContent) else {
        return 0
    }
    return resolveGalleryFeedMediaText(
        feed: feed,
        showOriginalWithTranslation: showOriginalWithTranslation
    ) == nil ? 0 : galleryMediaTextEstimatedHeight
}

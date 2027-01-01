import FlareAppleCore
import FlareAppleUI
import Foundation
@preconcurrency import KotlinSharedUI
import SwiftUI
import SwiftUIBackports

enum IOSMangaHeroMetadataSegment: Identifiable {
    case status(String)
    case updatedAt(UiDateTime, Date)
    case readProgress(String)

    var id: String {
        switch self {
        case .status:
            return "status"
        case .updatedAt:
            return "updatedAt"
        case .readProgress:
            return "readProgress"
        }
    }
}

struct IOSMangaExpandedTagFramesPreferenceKey: PreferenceKey {
    static let defaultValue: [String: CGRect] = [:]

    static func reduce(value: inout [String: CGRect], nextValue: () -> [String: CGRect]) {
        value.merge(nextValue(), uniquingKeysWith: { _, new in new })
    }
}

struct IOSMangaHeroHeaderView: View {
    @Environment(\.openURL) private var openURL
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.timelineAppearance.absoluteTimestamp) private var absoluteTimestamp

    let detail: UiMangaDetail
    let primaryReadTarget: PrimaryReadTarget?
    let readChapterCount: Int
    let totalChapterCount: Int
    let coverSize: CGSize
    let onOpenCover: (UiMediaImage) -> Void
    let onOpenProfile: (AccountType, MicroBlogKey) -> Void
    let onOpenReader: (String, Int) -> Void

    init(
        detail: UiMangaDetail,
        primaryReadTarget: PrimaryReadTarget?,
        readChapterCount: Int,
        totalChapterCount: Int,
        coverSize: CGSize = CGSize(width: 152, height: 228),
        onOpenCover: @escaping (UiMediaImage) -> Void,
        onOpenProfile: @escaping (AccountType, MicroBlogKey) -> Void,
        onOpenReader: @escaping (String, Int) -> Void
    ) {
        self.detail = detail
        self.primaryReadTarget = primaryReadTarget
        self.readChapterCount = readChapterCount
        self.totalChapterCount = totalChapterCount
        self.coverSize = coverSize
        self.onOpenCover = onOpenCover
        self.onOpenProfile = onOpenProfile
        self.onOpenReader = onOpenReader
    }

    static func metadataSegments(
        status: UiMangaStatus?,
        updatedAt: UiDateTime?,
        readCount: Int,
        totalCount: Int
    ) -> [IOSMangaHeroMetadataSegment] {
        var segments: [IOSMangaHeroMetadataSegment] = []
        if let status {
            segments.append(.status(status.localizedLabel))
        }
        if let updatedAt, let displayDate = updatedAt.displayDate {
            segments.append(.updatedAt(updatedAt, displayDate))
        }
        if let progress = MangaDetailFormatting.readProgressSummary(
            readCount: readCount,
            totalCount: totalCount
        ) {
            segments.append(.readProgress(progress))
        }
        return segments
    }

    private var firstAltTitle: String? {
        detail.altTitles
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .first(where: { !$0.isEmpty })
    }

    private var combinedCreatorNames: String {
        var seen = Set<String>()
        var names: [String] = []
        for raw in detail.authors + detail.artists {
            let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            if !trimmed.isEmpty, seen.insert(trimmed).inserted {
                names.append(trimmed)
            }
        }
        return names.joined(separator: " · ")
    }

    private var visibleHeroActions: [ActionMenu] {
        StatusActionsView.visibleNonDividerActions(from: detail.actions)
    }

    private var showsBookmarkFallback: Bool {
        visibleHeroActions.isEmpty && (!(detail.bookmarkAction is ClickEventNoop) || detail.isBookmarked)
    }

    private var effectiveCoverSize: CGSize {
        if dynamicTypeSize.isAccessibilitySize {
            return CGSize(width: round(coverSize.width * 0.8), height: round(coverSize.height * 0.8))
        }
        return coverSize
    }

    private var metadataSegments: [IOSMangaHeroMetadataSegment] {
        Self.metadataSegments(
            status: detail.status,
            updatedAt: detail.updatedAt,
            readCount: readChapterCount,
            totalCount: totalChapterCount
        )
    }

    private var composedMetadataText: Text? {
        let segments = metadataSegments
        guard !segments.isEmpty else { return nil }
        var combined: Text?
        for segment in segments {
            let piece: Text?
            switch segment {
            case .status(let label):
                piece = Text(verbatim: label)
            case .updatedAt(let updatedAt, let date):
                if updatedAt.shouldShowFull {
                    piece = Text(date, style: .date)
                } else if absoluteTimestamp {
                    piece = Text(verbatim: updatedAt.absolute)
                } else {
                    piece = Text(date, style: .relative)
                }
            case .readProgress(let summary):
                piece = Text(verbatim: summary)
            }
            guard let piece else { continue }
            if let existing = combined {
                combined = Text("\(existing) · \(piece)")
            } else {
                combined = piece
            }
        }
        return combined
    }

    var body: some View {
        VStack(alignment: .center, spacing: 14) {
            if let cover = detail.cover {
                let size = effectiveCoverSize
                Button {
                    onOpenCover(cover)
                } label: {
                    NetworkImage(data: cover, placeholder: cover.preview, contentMode: .fill)
                        .frame(width: size.width, height: size.height)
                        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                        .overlay {
                            RoundedRectangle(cornerRadius: 14, style: .continuous)
                                .strokeBorder(
                                    colorScheme == .dark
                                        ? Color.white.opacity(0.22)
                                        : Color.primary.opacity(0.08),
                                    lineWidth: 0.5
                                )
                        }
                        .shadow(color: .black.opacity(colorScheme == .dark ? 0.42 : 0.24), radius: 16, x: 0, y: 8)
                        .shadow(color: .black.opacity(colorScheme == .dark ? 0.24 : 0.10), radius: 4, x: 0, y: 2)
                        .contentShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("manga_cover_button")
                .accessibilityLabel(Text(verbatim: detail.title))
            }

            VStack(alignment: .center, spacing: 6) {
                Text(verbatim: detail.title)
                    .flarePrimaryText()
                    .font(.title2.bold())
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)

                if let altTitle = firstAltTitle {
                    Text(verbatim: altTitle)
                        .font(.subheadline)
                        .flareSecondaryText()
                        .multilineTextAlignment(.center)
                        .lineLimit(2)
                }

                if let author = detail.author {
                    let avatarSize = AvatarScaleRole.inlineMedium.scaledSize(for: dynamicTypeSize)
                    Button {
                        onOpenProfile(detail.accountType, author.key)
                    } label: {
                        HStack(spacing: 6) {
                            AvatarView(data: author.avatar)
                                .frame(width: avatarSize, height: avatarSize)
                            RichText(text: author.name)
                                .font(.subheadline.weight(.medium))
                                .foregroundStyle(Color.accentColor)
                                .lineLimit(1)
                            Image(systemName: "chevron.right")
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(Color.accentColor.opacity(0.75))
                        }
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("manga_author_button")
                } else if !combinedCreatorNames.isEmpty {
                    Text(verbatim: combinedCreatorNames)
                        .font(.subheadline.weight(.medium))
                        .flareSecondaryText()
                        .multilineTextAlignment(.center)
                        .lineLimit(2)
                }

                if let composedMetadataText {
                    composedMetadataText
                        .font(.footnote)
                        .flareSecondaryText()
                        .multilineTextAlignment(.center)
                        .lineLimit(2)
                }
            }
            .frame(maxWidth: .infinity)

            if primaryReadTarget != nil || showsBookmarkFallback {
                HStack(spacing: 10) {
                    if let target = primaryReadTarget {
                        Button {
                            onOpenReader(target.chapterId, Int(target.initialPage))
                        } label: {
                            HStack(spacing: 6) {
                                Image(systemName: "book.fill")
                                Text(verbatim: MangaDetailFormatting.primaryReadButtonTitle(for: target))
                                    .fontWeight(.semibold)
                                    .lineLimit(1)
                            }
                            .frame(maxWidth: .infinity)
                        }
                        .buttonStyle(.borderedProminent)
                        .controlSize(.large)
                        .buttonBorderShape(.capsule)
                        .accessibilityIdentifier("manga_primary_read_cta")
                    }

                    if showsBookmarkFallback {
                        let isBookmarkDisabled = detail.bookmarkAction is ClickEventNoop
                        Button {
                            detail.onBookmark(ClickContext(launcher: AppleUriLauncher(openUrl: openURL)))
                        } label: {
                            Image(systemName: detail.isBookmarked ? "heart.fill" : "heart")
                                .font(.body.weight(.semibold))
                                .frame(width: 44, height: 44)
                                .contentShape(Circle())
                        }
                        .buttonStyle(.plain)
                        .backport
                        .glassEffect(.regularInteractive, in: .circle, fallbackBackground: .regularMaterial)
                        .disabled(isBookmarkDisabled)
                        .opacity(isBookmarkDisabled ? 0.45 : 1.0)
                        .foregroundStyle(detail.isBookmarked ? Color.red : Color.flareSecondaryLabel)
                        .accessibilityIdentifier("manga_cta_bookmark_fallback")
                        .accessibilityLabel(
                            Text(
                                verbatim: detail.isBookmarked
                                    ? FlareAppleUILocalization.string("bookmark_remove", fallback: "Remove bookmark")
                                    : FlareAppleUILocalization.string("bookmark_add", fallback: "Add bookmark")
                            )
                        )
                    }
                }
            }

            if !visibleHeroActions.isEmpty {
                StatusActionsView(
                    data: visibleHeroActions,
                    useText: false,
                    applyPostActionLayout: false,
                    isDetail: true,
                    postKey: detail.mangaKey.description(),
                    rowStyle: .centeredPill(spacing: 20)
                )
                .padding(.horizontal, 20)
                .padding(.vertical, 8)
                .backport
                .glassEffect(.regularInteractive, in: .capsule, fallbackBackground: .regularMaterial)
            }
        }
        .padding(.horizontal, 16)
        .padding(.top, 12)
        .padding(.bottom, 16)
        .frame(maxWidth: .infinity)
        .flareTextBackground(.flareSystemGroupedBackground)
        .background {
            GeometryReader { proxy in
                Color.clear.preference(
                    key: MangaDetailPaneFramesPreferenceKey.self,
                    value: MangaDetailPaneFrames(heroCard: proxy.frame(in: .global))
                )
            }
        }
    }
}

struct IOSMangaEditorialSynopsisAndTagsView: View {
    @Environment(\.openURL) private var openURL
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    let detail: UiMangaDetail
    let translation: (any MangaTranslatePresenterState)?

    init(
        detail: UiMangaDetail,
        translation: (any MangaTranslatePresenterState)? = nil
    ) {
        self.detail = detail
        self.translation = translation
    }

    private var hasSynopsis: Bool {
        detail.content?.innerText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false
    }

    private var nonEmptyTagGroups: [UiMangaTagGroup] {
        detail.tagGroups.filter { !$0.tags.isEmpty }
    }

    var body: some View {
        let translationBar = translation?.translationBar
        if hasSynopsis || !nonEmptyTagGroups.isEmpty || translationBar != nil {
            VStack(alignment: .leading, spacing: 14) {
                if translationBar != nil || hasSynopsis {
                    VStack(alignment: .leading, spacing: 4) {
                        if let translation, let bar = translationBar {
                            TranslationBarView(state: bar) {
                                translation.onTranslationBarClick()
                            }
                        }

                        if let content = detail.content, hasSynopsis {
                            MangaSynopsisContentView(content: content)
                        }
                    }
                }

                if !nonEmptyTagGroups.isEmpty {
                    VStack(alignment: .leading, spacing: 8) {
                        ForEach(nonEmptyTagGroups, id: \.id) { group in
                            let groupTitle = group.title?.text.trimmingCharacters(in: .whitespacesAndNewlines)
                            if let groupTitle, !groupTitle.isEmpty {
                                if dynamicTypeSize.isAccessibilitySize {
                                    VStack(alignment: .leading, spacing: 6) {
                                        Text(verbatim: groupTitle)
                                            .font(.caption.weight(.medium))
                                            .flareSecondaryText()
                                        tagChips(for: group)
                                            .frame(maxWidth: .infinity, alignment: .leading)
                                    }
                                } else {
                                    HStack(alignment: .top, spacing: 8) {
                                        Text(verbatim: groupTitle)
                                            .font(.caption.weight(.medium))
                                            .flareSecondaryText()
                                            .frame(minWidth: 48, alignment: .leading)
                                            .padding(.top, 5)
                                        tagChips(for: group)
                                            .frame(maxWidth: .infinity, alignment: .leading)
                                    }
                                }
                            } else {
                                tagChips(for: group)
                                    .frame(maxWidth: .infinity, alignment: .leading)
                            }
                        }
                    }
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .flareTextBackground(.flareSystemGroupedBackground)
        }
    }

    @ViewBuilder
    private func tagChips(for group: UiMangaTagGroup) -> some View {
        MangaFlowLayout(horizontalSpacing: 6, verticalSpacing: 6) {
            ForEach(Array(group.tags.enumerated()), id: \.offset) { _, tag in
                let tagKey = "\(group.id):\(tag.name)"
                let isClickable = !(tag.clickEvent is ClickEventNoop)
                if isClickable {
                    Button {
                        tag.onClicked(ClickContext(launcher: AppleUriLauncher(openUrl: openURL)))
                    } label: {
                        neutralTagChip(tag.name, tagKey: tagKey)
                    }
                    .buttonStyle(.plain)
                    .accessibilityIdentifier("manga_tag_\(group.id)_\(tag.name)")
                } else {
                    neutralTagChip(tag.name, tagKey: tagKey)
                        .accessibilityIdentifier("manga_tag_\(group.id)_\(tag.name)")
                }
            }
        }
    }

    private func neutralTagChip(_ name: String, tagKey: String) -> some View {
        Text(verbatim: name)
            .font(.caption)
            .flarePrimaryText()
            .padding(.horizontal, 10)
            .padding(.vertical, 5)
            .background(Color.flareSecondarySystemGroupedBackground, in: Capsule())
            .overlay {
                Capsule()
                    .strokeBorder(Color.flareSeparator.opacity(0.45), lineWidth: 0.5)
            }
            .background {
                GeometryReader { proxy in
                    Color.clear.preference(
                        key: IOSMangaExpandedTagFramesPreferenceKey.self,
                        value: [tagKey: proxy.frame(in: .global)]
                    )
                }
            }
    }
}

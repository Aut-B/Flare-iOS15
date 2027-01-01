import FlareAppleCore
import FlareAppleUI
import Foundation
@preconcurrency import KotlinSharedUI
import SwiftUI
import UIKit

nonisolated enum IOSMangaChapterGridLayout {
    static let minColumnWidth: CGFloat = 240
    static let maxColumnWidth: CGFloat = 420
    static let columnSpacing: CGFloat = 10
    static let horizontalPadding: CGFloat = 16

    static func innerWidth(forPaneWidth paneWidth: CGFloat) -> CGFloat {
        max(paneWidth - horizontalPadding * 2, 0)
    }

    static func usesMultiColumnGrid(forPaneWidth paneWidth: CGFloat) -> Bool {
        innerWidth(forPaneWidth: paneWidth) >= minColumnWidth * 2 + columnSpacing
    }

    @MainActor
    static var columns: [GridItem] {
        [GridItem(.adaptive(minimum: minColumnWidth, maximum: maxColumnWidth), spacing: columnSpacing)]
    }
}

struct IOSMangaChaptersHeaderView: View {
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    let chapterGroups: [UiMangaChapterGroup]
    let selectedGroupId: String?
    let chapterSortDescending: Bool
    let chapterCount: Int
    let onSelectGroup: (String) -> Void
    let onToggleSort: () -> Void

    struct GroupMenuOption: Equatable {
        let id: String
        let label: String
        let isSelected: Bool
    }

    var groupMenuOptions: [GroupMenuOption] {
        chapterGroups.map { group in
            GroupMenuOption(
                id: group.id,
                label: groupLabel(for: group),
                isSelected: group.id == selectedGroupId
            )
        }
    }

    func selectGroup(_ groupId: String) {
        onSelectGroup(groupId)
    }

    private var selectedGroupLabel: String {
        guard let active = chapterGroups.first(where: { $0.id == selectedGroupId }) ?? chapterGroups.first else {
            return ""
        }
        return groupLabel(for: active)
    }

    private var singleGroupLabel: String? {
        guard chapterGroups.count == 1 else { return nil }
        let trimmed = chapterGroups[0].title?.text.trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed?.isEmpty == false ? trimmed : nil
    }

    var body: some View {
        Group {
            if dynamicTypeSize.isAccessibilitySize {
                VStack(alignment: .leading, spacing: 8) {
                    titleRow
                    controlsRow
                }
            } else {
                HStack(alignment: .center, spacing: 8) {
                    titleRow
                    Spacer(minLength: 8)
                    controlsRow
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .background {
            GeometryReader { proxy in
                Color.clear.preference(
                    key: MangaDetailPaneFramesPreferenceKey.self,
                    value: MangaDetailPaneFrames(chaptersSection: proxy.frame(in: .global))
                )
            }
        }
    }

    private var titleRow: some View {
        HStack(alignment: .firstTextBaseline, spacing: 6) {
            Text(
                verbatim: FlareAppleUILocalization.string(
                    "manga_detail_chapters_title",
                    fallback: "Chapters"
                )
            )
            .flarePrimaryText()
            .font(.headline.weight(.semibold))

            Text(verbatim: "\(chapterCount)")
                .font(.subheadline)
                .flareSecondaryText()
        }
    }

    private var controlsRow: some View {
        HStack(spacing: 8) {
            if chapterGroups.count > 1 {
                Menu {
                    ForEach(groupMenuOptions, id: \.id) { option in
                        Button {
                            selectGroup(option.id)
                        } label: {
                            if option.isSelected {
                                Label(option.label, systemImage: "checkmark")
                            } else {
                                Text(verbatim: option.label)
                            }
                        }
                        .accessibilityIdentifier("manga_chapter_group_\(option.id)")
                    }
                } label: {
                    HStack(spacing: 4) {
                        Text(verbatim: selectedGroupLabel)
                            .lineLimit(1)
                        Image(systemName: "chevron.up.chevron.down")
                            .font(.caption2.weight(.semibold))
                    }
                    .font(.caption.weight(.medium))
                    .foregroundStyle(Color.flareLabel)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 6)
                    .background(Color(.tertiarySystemFill), in: Capsule())
                }
                .buttonStyle(.plain)
                .accessibilityIdentifier("manga_chapter_group_menu")
            } else if let singleGroupLabel {
                Text(verbatim: singleGroupLabel)
                    .font(.caption.weight(.medium))
                    .flareSecondaryText()
                    .lineLimit(1)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 6)
                    .background(Color(.tertiarySystemFill), in: Capsule())
            }

            Button(action: onToggleSort) {
                HStack(spacing: 4) {
                    Image(systemName: "arrow.up.arrow.down")
                        .font(.caption2.weight(.semibold))
                    Text(
                        verbatim: chapterSortDescending
                            ? FlareAppleUILocalization.string("manga_detail_sort_descending", fallback: "Descending")
                            : FlareAppleUILocalization.string("manga_detail_sort_ascending", fallback: "Ascending")
                    )
                    .lineLimit(1)
                }
                .font(.caption.weight(.medium))
                .foregroundStyle(Color.accentColor)
                .padding(.horizontal, 10)
                .padding(.vertical, 6)
                .background(Color(.tertiarySystemFill), in: Capsule())
                .contentShape(Capsule())
            }
            .buttonStyle(.plain)
            .sensoryFeedback(.selection, trigger: chapterSortDescending)
            .accessibilityIdentifier("manga_chapter_sort_toggle")
        }
    }

    private func groupLabel(for group: UiMangaChapterGroup) -> String {
        let trimmed = group.title?.text.trimmingCharacters(in: .whitespacesAndNewlines)
        if let trimmed, !trimmed.isEmpty {
            return trimmed
        }
        return group.id
    }
}

struct IOSMangaChapterRowView: View {
    let item: UiMangaChapterItem
    let index: Int
    let totalCount: Int
    let onClick: () -> Void

    private var cornerRadii: RectangleCornerRadii {
        let top: CGFloat = index == 0 ? 18 : 0
        let bottom: CGFloat = index == totalCount - 1 ? 18 : 0
        return RectangleCornerRadii(
            topLeading: top,
            bottomLeading: bottom,
            bottomTrailing: bottom,
            topTrailing: top
        )
    }

    var body: some View {
        Button(action: onClick) {
            IOSMangaChapterItemContent(item: item, showsChevron: true)
                .padding(.horizontal, 16)
                .padding(.vertical, 12)
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .flareTextBackground(.flareSecondarySystemGroupedBackground)
        .background {
            UnevenRoundedRectangle(cornerRadii: cornerRadii, style: .continuous)
                .fill(Color.flareSecondarySystemGroupedBackground)
        }
        .overlay(alignment: .bottom) {
            if index < totalCount - 1 {
                Rectangle()
                    .fill(Color.flareSeparator.opacity(0.45))
                    .frame(height: 0.5)
                    .padding(.leading, 44)
                    .allowsHitTesting(false)
            }
        }
        .background {
            GeometryReader { proxy in
                Color.clear.preference(
                    key: MangaChapterFramesPreferenceKey.self,
                    value: [item.chapter.id: proxy.frame(in: .global)]
                )
            }
        }
        .accessibilityIdentifier("manga_chapter_row_\(item.chapter.id)")
    }
}

enum IOSMangaChapterFormatting {
    static func markToggleLabel(isRead: Bool) -> String {
        isRead
            ? FlareAppleUILocalization.string("manga_detail_mark_unread", fallback: "Mark as unread")
            : FlareAppleUILocalization.string("manga_detail_mark_read", fallback: "Mark as read")
    }
}

struct IOSMangaChapterContextMenuItems: View {
    let item: UiMangaChapterItem
    let detailURL: String?
    let onSetRead: (Bool) -> Void
    let onOpenExternal: (String) -> Void

    var body: some View {
        Button {
            onSetRead(!item.isRead)
        } label: {
            Label(
                IOSMangaChapterFormatting.markToggleLabel(isRead: item.isRead),
                systemImage: item.isRead ? "circle" : "checkmark.circle"
            )
        }

        if let openUrl = MangaDetailFormatting.resolveLockedChapterURL(
            chapter: item.chapter,
            detailURL: detailURL
        ) {
            Button {
                onOpenExternal(openUrl)
            } label: {
                Label(
                    FlareAppleUILocalization.string(
                        "manga_open_in_browser",
                        fallback: "Open in browser"
                    ),
                    systemImage: "safari"
                )
            }
        }
    }
}

struct IOSMangaChapterGridCardView: View {
    let item: UiMangaChapterItem
    let detailURL: String?
    let onClick: () -> Void
    let onSetRead: (Bool) -> Void
    let onOpenExternal: (String) -> Void

    private var markToggleLabel: String {
        IOSMangaChapterFormatting.markToggleLabel(isRead: item.isRead)
    }

    var body: some View {
        Button(action: onClick) {
            IOSMangaChapterItemContent(item: item, showsChevron: false)
                .padding(.horizontal, 14)
                .padding(.vertical, 12)
                .frame(maxWidth: .infinity, alignment: .leading)
                .contentShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        }
        .buttonStyle(.plain)
        .flareTextBackground(.flareSecondarySystemGroupedBackground)
        .background(
            Color.flareSecondarySystemGroupedBackground,
            in: RoundedRectangle(cornerRadius: 16, style: .continuous)
        )
        .overlay {
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .strokeBorder(
                    item.isCurrent ? Color.accentColor.opacity(0.75) : Color.flareSeparator.opacity(0.45),
                    lineWidth: item.isCurrent ? 1 : 0.5
                )
        }
        .contextMenu {
            IOSMangaChapterContextMenuItems(
                item: item,
                detailURL: detailURL,
                onSetRead: onSetRead,
                onOpenExternal: onOpenExternal
            )
        }
        .accessibilityAction(named: Text(verbatim: markToggleLabel)) {
            onSetRead(!item.isRead)
        }
        .background {
            GeometryReader { proxy in
                Color.clear.preference(
                    key: MangaChapterFramesPreferenceKey.self,
                    value: [item.chapter.id: proxy.frame(in: .global)]
                )
            }
        }
        .accessibilityIdentifier("manga_chapter_row_\(item.chapter.id)")
    }
}

private enum IOSChapterMetaSegment: Identifiable {
    case subtitle(String)
    case pageProgress(String)
    case uploadedAt(UiDateTime)

    var id: String {
        switch self {
        case .subtitle: return "subtitle"
        case .pageProgress: return "pageProgress"
        case .uploadedAt: return "uploadedAt"
        }
    }
}

private struct IOSMangaChapterItemContent: View {
    let item: UiMangaChapterItem
    let showsChevron: Bool

    private var emphasis: MangaChapterTitleEmphasis {
        MangaDetailFormatting.chapterTitleEmphasis(for: item)
    }

    private var titleColor: Color {
        switch emphasis {
        case .current:
            return .accentColor
        case .muted:
            return .flareSecondaryLabel
        case .unread:
            return .flareLabel
        }
    }

    private var hasInlineProgress: Bool {
        !item.isRead && item.lastPageIndex > 0 && item.pageCount > 0
    }

    private var progressFraction: Double {
        guard item.pageCount > 0 else { return 0 }
        return min(max(Double(item.lastPageIndex + 1) / Double(item.pageCount), 0.05), 1.0)
    }

    private var metadataSegments: [IOSChapterMetaSegment] {
        var segments: [IOSChapterMetaSegment] = []
        if let raw = item.chapter.subtitle?.trimmingCharacters(in: .whitespacesAndNewlines), !raw.isEmpty {
            segments.append(.subtitle(raw))
        }
        if hasInlineProgress {
            let progressLabel = FlareAppleUILocalization.string(
                "manga_detail_page_progress",
                fallback: "Page %1$lld / %2$lld",
                arguments: [Int64(item.lastPageIndex + 1), Int64(item.pageCount)]
            )
            segments.append(.pageProgress(progressLabel))
        }
        if let uploadedAt = item.chapter.uploadedAt, uploadedAt.displayDate != nil {
            segments.append(.uploadedAt(uploadedAt))
        }
        return segments
    }

    var body: some View {
        HStack(spacing: 10) {
            ZStack {
                if item.isCurrent {
                    Circle()
                        .fill(Color.accentColor)
                        .frame(width: 8, height: 8)
                        .accessibilityHidden(true)
                } else if item.chapter.locked {
                    Image(systemName: "lock.fill")
                        .font(.caption)
                        .foregroundStyle(Color.flareSecondaryLabel)
                        .accessibilityIdentifier("manga_chapter_locked_icon_\(item.chapter.id)")
                        .accessibilityLabel(
                            Text(
                                verbatim: FlareAppleUILocalization.string(
                                    "manga_locked_chapter_title",
                                    fallback: "Locked chapter"
                                )
                            )
                        )
                } else if item.isRead {
                    Image(systemName: "checkmark.circle.fill")
                        .font(.subheadline)
                        .foregroundStyle(Color.flareSecondaryLabel)
                        .accessibilityIdentifier("manga_chapter_read_icon_\(item.chapter.id)")
                }
            }
            .frame(width: 18, height: 18)

            VStack(alignment: .leading, spacing: 3) {
                Text(verbatim: item.chapter.title)
                    .font(.body.weight(emphasis == .current ? .semibold : .regular))
                    .foregroundStyle(titleColor)
                    .lineLimit(2)
                    .multilineTextAlignment(.leading)

                if !metadataSegments.isEmpty {
                    HStack(spacing: 4) {
                        ForEach(Array(metadataSegments.enumerated()), id: \.element.id) { index, segment in
                            if index > 0 {
                                Text(verbatim: "·")
                                    .flareSecondaryText()
                            }
                            switch segment {
                            case .subtitle(let subtitle):
                                Text(verbatim: subtitle)
                                    .flareSecondaryText()
                                    .lineLimit(1)
                            case .pageProgress(let label):
                                Text(verbatim: label)
                                    .foregroundStyle(Color.accentColor)
                                    .fontWeight(.medium)
                                    .lineLimit(1)
                                    .layoutPriority(1)
                            case .uploadedAt(let uploadedAt):
                                DateTimeText(data: uploadedAt)
                                    .flareSecondaryText()
                                    .lineLimit(1)
                            }
                        }
                    }
                    .font(.caption)
                }

                if hasInlineProgress {
                    GeometryReader { barProxy in
                        ZStack(alignment: .leading) {
                            Capsule()
                                .fill(Color(.tertiarySystemFill))
                            Capsule()
                                .fill(Color.accentColor)
                                .frame(width: max(barProxy.size.width * progressFraction, 4))
                        }
                    }
                    .frame(maxWidth: 120, minHeight: 3, maxHeight: 3)
                    .padding(.top, 2)
                    .accessibilityHidden(true)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)

            if showsChevron {
                Image(systemName: "chevron.right")
                    .font(.caption2.weight(.semibold))
                    .foregroundStyle(Color(.tertiaryLabel))
                    .accessibilityHidden(true)
            }
        }
    }
}

struct IOSMangaDetailLoadingView: View {
    let isRegularWidth: Bool

    var body: some View {
        if isRegularWidth {
            HStack(spacing: 0) {
                ScrollView {
                    VStack(spacing: 16) {
                        heroPlaceholder(coverSize: CGSize(width: 136, height: 204))
                        Divider()
                        synopsisAndTagsPlaceholder
                    }
                    .padding(16)
                }
                .frame(width: 340)
                .frame(maxHeight: .infinity)

                Divider()

                ScrollView {
                    VStack(alignment: .leading, spacing: 14) {
                        RoundedRectangle(cornerRadius: 8, style: .continuous)
                            .fill(.placeholder)
                            .frame(width: 240, height: 30)

                        LazyVGrid(
                            columns: IOSMangaChapterGridLayout.columns,
                            spacing: IOSMangaChapterGridLayout.columnSpacing
                        ) {
                            ForEach(0..<8, id: \.self) { _ in
                                RoundedRectangle(cornerRadius: 16, style: .continuous)
                                    .fill(Color.flareSecondarySystemGroupedBackground)
                                    .frame(height: 62)
                            }
                        }
                    }
                    .padding(16)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
            .redacted(reason: .placeholder)
        } else {
            ScrollView {
                VStack(spacing: 16) {
                    heroPlaceholder(coverSize: CGSize(width: 152, height: 228))
                    synopsisAndTagsPlaceholder
                    VStack(spacing: 0) {
                        ForEach(0..<4, id: \.self) { idx in
                            HStack(spacing: 10) {
                                Circle()
                                    .fill(.placeholder)
                                    .frame(width: 14, height: 14)
                                VStack(alignment: .leading, spacing: 6) {
                                    RoundedRectangle(cornerRadius: 4)
                                        .fill(.placeholder)
                                        .frame(width: 180, height: 14)
                                    RoundedRectangle(cornerRadius: 4)
                                        .fill(.placeholder)
                                        .frame(width: 100, height: 10)
                                }
                                Spacer()
                            }
                            .padding(.horizontal, 16)
                            .padding(.vertical, 12)
                            .overlay(alignment: .bottom) {
                                if idx < 3 {
                                    Rectangle()
                                        .fill(Color.flareSeparator.opacity(0.45))
                                        .frame(height: 0.5)
                                        .padding(.leading, 44)
                                }
                            }
                        }
                    }
                    .background(
                        Color.flareSecondarySystemGroupedBackground,
                        in: RoundedRectangle(cornerRadius: 18, style: .continuous)
                    )
                }
                .padding(16)
            }
            .redacted(reason: .placeholder)
        }
    }

    private func heroPlaceholder(coverSize: CGSize) -> some View {
        VStack(spacing: 12) {
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .fill(.placeholder)
                .frame(width: coverSize.width, height: coverSize.height)

            RoundedRectangle(cornerRadius: 6)
                .fill(.placeholder)
                .frame(width: 210, height: 22)

            RoundedRectangle(cornerRadius: 5)
                .fill(.placeholder)
                .frame(width: 140, height: 14)

            Capsule()
                .fill(.placeholder)
                .frame(height: 44)
                .padding(.top, 4)
        }
        .frame(maxWidth: .infinity)
    }

    private var synopsisAndTagsPlaceholder: some View {
        VStack(alignment: .leading, spacing: 10) {
            VStack(alignment: .leading, spacing: 6) {
                RoundedRectangle(cornerRadius: 4)
                    .fill(.placeholder)
                    .frame(height: 12)
                RoundedRectangle(cornerRadius: 4)
                    .fill(.placeholder)
                    .frame(height: 12)
                RoundedRectangle(cornerRadius: 4)
                    .fill(.placeholder)
                    .frame(width: 200, height: 12)
            }

            HStack(spacing: 6) {
                ForEach(0..<4, id: \.self) { _ in
                    Capsule()
                        .fill(Color.flareSecondarySystemGroupedBackground)
                        .frame(width: 64, height: 24)
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

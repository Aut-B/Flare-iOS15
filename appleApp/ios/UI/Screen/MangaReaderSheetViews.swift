import FlareAppleCore
import FlareAppleUI
import Foundation
@preconcurrency import KotlinSharedUI
import SwiftUI
import UIKit

struct IOSMangaReaderSettingsSheet: View {
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    static let minDetentHeight: CGFloat = 200
    static let maxDetentHeight: CGFloat = 480
    static let navigationBarAllowance: CGFloat = 56
    private static let narrowFallbackHeight: CGFloat = 230
    private static let wideFallbackHeight: CGFloat = 340

    let state: any MangaReaderPresenterState
    let isWideViewport: Bool
    let showsCloseButton: Bool
    let onDismiss: () -> Void
    let onMeasuredHeightChange: ((CGFloat) -> Void)?

    init(
        state: any MangaReaderPresenterState,
        isWideViewport: Bool,
        showsCloseButton: Bool,
        onDismiss: @escaping () -> Void,
        onMeasuredHeightChange: ((CGFloat) -> Void)? = nil
    ) {
        self.state = state
        self.isWideViewport = isWideViewport
        self.showsCloseButton = showsCloseButton
        self.onDismiss = onDismiss
        self.onMeasuredHeightChange = onMeasuredHeightChange
    }

    static func clampedDetentHeight(measured: CGFloat, isWideViewport: Bool) -> CGFloat {
        guard measured.isFinite, measured > 0 else {
            return isWideViewport ? wideFallbackHeight : narrowFallbackHeight
        }
        return min(max(measured + navigationBarAllowance, minDetentHeight), maxDetentHeight)
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                settingsContent
                    .onGeometryChange(for: CGFloat.self) { proxy in
                        proxy.size.height
                    } action: { height in
                        if height > 0 {
                            onMeasuredHeightChange?(height)
                        }
                    }
            }
            .background(Color(.systemGroupedBackground))
            .navigationTitle(
                Text(
                    verbatim: FlareAppleUILocalization.string(
                        "manga_reader_settings",
                        fallback: "Reader settings"
                    )
                )
            )
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                if showsCloseButton {
                    ToolbarItem(placement: .topBarTrailing) {
                        Button(action: onDismiss) {
                            Image(systemName: "xmark")
                                .font(.body.weight(.semibold))
                        }
                        .accessibilityLabel(
                            Text(verbatim: FlareAppleUILocalization.string("Close", fallback: "Close"))
                        )
                        .accessibilityIdentifier("manga_reader_settings_close")
                    }
                }
            }
        }
    }

    var settingsContent: some View {
        VStack(alignment: .leading, spacing: 16) {
            VStack(alignment: .leading, spacing: 10) {
                Text(
                    verbatim: FlareAppleUILocalization.string(
                        "manga_reader_direction",
                        fallback: "Reading direction"
                    )
                )
                .font(.subheadline.weight(.medium))
                .foregroundStyle(Color.flareSecondaryLabel)

                Group {
                    let directions: [MangaReadingDirection] = [.rtl, .ltr, .webtoon]
                    if dynamicTypeSize.isAccessibilitySize {
                        VStack(spacing: 8) {
                            ForEach(directions, id: \.name) { direction in
                                directionCard(for: direction)
                            }
                        }
                    } else {
                        HStack(spacing: 10) {
                            ForEach(directions, id: \.name) { direction in
                                directionCard(for: direction)
                            }
                        }
                        .fixedSize(horizontal: false, vertical: true)
                    }
                }
                .sensoryFeedback(.selection, trigger: state.direction)
            }

            if isWideViewport {
                wideViewportToggleCard
            }
        }
        .padding(.horizontal, 16)
        .padding(.top, 12)
        .padding(.bottom, 16)
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func directionCard(for direction: MangaReadingDirection) -> some View {
        let isSelected = state.direction == direction
        return Button {
            state.setDirection(direction: direction)
        } label: {
            VStack(spacing: 8) {
                Image(systemName: directionSymbol(for: direction))
                    .font(.title3.weight(.medium))
                    .foregroundStyle(isSelected ? Color.accentColor : Color.flareSecondaryLabel)
                    .accessibilityHidden(true)

                Text(verbatim: direction.localizedLabel)
                    .font(.caption.weight(isSelected ? .semibold : .medium))
                    .foregroundStyle(isSelected ? Color.accentColor : Color.flareLabel)
                    .lineLimit(2)
                    .minimumScaleFactor(0.75)
                    .multilineTextAlignment(.center)
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .padding(.horizontal, 8)
            .padding(.vertical, 14)
            .flareTextBackground(.flareSecondarySystemGroupedBackground)
            .background {
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .fill(isSelected ? Color.accentColor.opacity(0.14) : Color(.secondarySystemGroupedBackground))
            }
            .overlay {
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .strokeBorder(
                        isSelected ? Color.accentColor : Color.flareSeparator.opacity(0.45),
                        lineWidth: isSelected ? 1.5 : 0.5
                    )
            }
            .contentShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("manga_reader_direction_\(direction.name.lowercased())")
        .accessibilityAddTraits(isSelected ? .isSelected : [])
    }

    private func directionSymbol(for direction: MangaReadingDirection) -> String {
        switch direction {
        case .rtl:
            return "arrow.left.to.line"
        case .ltr:
            return "arrow.right.to.line"
        case .webtoon:
            return "arrow.up.and.down"
        }
    }

    private var wideViewportToggleCard: some View {
        VStack(spacing: 0) {
            if state.direction != .webtoon {
                Toggle(
                    isOn: Binding(
                        get: { state.doublePageSpread },
                        set: { state.setDoublePageSpread(enabled: $0) }
                    )
                ) {
                    Text(
                        verbatim: FlareAppleUILocalization.string(
                            "manga_reader_double_page_spread",
                            fallback: "Double-page spread"
                        )
                    )
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 10)
                .accessibilityIdentifier("manga_reader_double_spread_toggle")

                if state.doublePageSpread {
                    Rectangle()
                        .fill(Color.flareSeparator.opacity(0.45))
                        .frame(height: 0.5)
                        .padding(.leading, 16)
                        .allowsHitTesting(false)

                    Toggle(
                        isOn: Binding(
                            get: { state.spreadCoverSinglePage },
                            set: { state.setSpreadCoverSinglePage(enabled: $0) }
                        )
                    ) {
                        Text(
                            verbatim: FlareAppleUILocalization.string(
                                "manga_reader_spread_cover_single",
                                fallback: "Single cover page"
                            )
                        )
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 10)
                    .accessibilityIdentifier("manga_reader_single_cover_toggle")
                }
            } else {
                Toggle(
                    isOn: Binding(
                        get: { state.webtoonConstrainWidthOnWideScreen },
                        set: { state.setWebtoonConstrainWidthOnWideScreen(enabled: $0) }
                    )
                ) {
                    Text(
                        verbatim: FlareAppleUILocalization.string(
                            "manga_reader_constrain_webtoon_width",
                            fallback: "Constrain webtoon width"
                        )
                    )
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 10)
                .accessibilityIdentifier("manga_reader_webtoon_constrain_width_toggle")
            }
        }
        .flareTextBackground(.flareSecondarySystemGroupedBackground)
        .background(
            Color(.secondarySystemGroupedBackground),
            in: RoundedRectangle(cornerRadius: 16, style: .continuous)
        )
        .overlay {
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .strokeBorder(Color.flareSeparator.opacity(0.35), lineWidth: 0.5)
        }
    }
}

struct IOSMangaReaderChapterListSheet: View {
    @Environment(\.openURL) private var openURL

    let state: any MangaReaderPresenterState
    let showsCloseButton: Bool
    let onDismiss: () -> Void
    let onOpenExternalURL: ((String) -> Void)?

    @State private var pendingLockedChapter: UiMangaChapter?

    init(
        state: any MangaReaderPresenterState,
        showsCloseButton: Bool,
        onDismiss: @escaping () -> Void,
        onOpenExternalURL: ((String) -> Void)? = nil
    ) {
        self.state = state
        self.showsCloseButton = showsCloseButton
        self.onDismiss = onDismiss
        self.onOpenExternalURL = onOpenExternalURL
    }

    static func handleToggleSort(state: any MangaReaderPresenterState) {
        state.toggleChapterSort()
    }

    @discardableResult
    static func handleChapterTap(
        _ item: ReaderChapterItem,
        state: any MangaReaderPresenterState,
        onDismiss: (() -> Void)?
    ) -> UiMangaChapter? {
        if item.chapter.locked {
            return item.chapter
        }
        state.selectChapter(chapterId: item.chapter.id)
        onDismiss?()
        return nil
    }

    static func chapterRowAccessibilityStatus(item: ReaderChapterItem, isCurrent: Bool) -> String? {
        var parts: [String] = []
        if isCurrent {
            parts.append(
                FlareAppleUILocalization.string(
                    "manga_reader_chapter_status_current",
                    fallback: "Current"
                )
            )
        }
        if item.chapter.locked {
            parts.append(
                FlareAppleUILocalization.string(
                    "manga_locked_chapter_title",
                    fallback: "Locked chapter"
                )
            )
        } else if item.isRead {
            parts.append(
                FlareAppleUILocalization.string(
                    "manga_reader_chapter_status_read",
                    fallback: "Read"
                )
            )
        }
        return parts.isEmpty ? nil : parts.joined(separator: ", ")
    }

    private var navigationTitleText: String {
        let chaptersTitle = FlareAppleUILocalization.string(
            "manga_reader_chapters",
            fallback: "Chapters"
        )
        return "\(chaptersTitle) (\(state.chapterItems.count))"
    }

    private var selectedGroupLabel: String {
        guard let active = state.chapterGroups.first(where: { $0.id == state.selectedChapterGroupId })
            ?? state.chapterGroups.first
        else {
            return ""
        }
        return groupLabel(for: active)
    }

    private var singleGroupLabel: String? {
        guard state.chapterGroups.count == 1 else { return nil }
        return state.chapterGroups[0].title?.text.trimmedNonBlank
    }

    var body: some View {
        NavigationStack {
            Group {
                if state.chapterItems.isEmpty {
                    VStack(spacing: 12) {
                        if let singleGroupLabel {
                            singleGroupHeader(singleGroupLabel)
                                .padding(.horizontal, 16)
                                .padding(.top, 12)
                                .frame(maxWidth: .infinity, alignment: .leading)
                        }
                        Text(
                            verbatim: FlareAppleUILocalization.string(
                                "manga_detail_empty_chapters",
                                fallback: "No chapters available"
                            )
                        )
                        .font(.subheadline)
                        .foregroundStyle(Color.flareSecondaryLabel)
                        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .center)
                        .padding(24)
                    }
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .background(Color(.systemGroupedBackground))
                } else {
                    ScrollViewReader { scrollProxy in
                        ScrollView {
                            VStack(alignment: .leading, spacing: 12) {
                                if let singleGroupLabel {
                                    singleGroupHeader(singleGroupLabel)
                                }

                                if state.chapterItems.count > 80 {
                                    LazyVStack(spacing: 0) {
                                        chapterRows
                                    }
                                } else {
                                    VStack(spacing: 0) {
                                        chapterRows
                                    }
                                }
                            }
                            .padding(.horizontal, 16)
                            .padding(.vertical, 12)
                        }
                        .background(Color(.systemGroupedBackground))
                        .onAppear {
                            scrollToActiveChapter(scrollProxy)
                        }
                        .onChange(of: state.activeChapterId) { _, _ in
                            scrollToActiveChapter(scrollProxy)
                        }
                        .onChange(of: state.selectedChapterGroupId) { _, _ in
                            scrollToActiveChapter(scrollProxy)
                        }
                    }
                }
            }
            .navigationTitle(Text(verbatim: navigationTitleText))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                if state.chapterGroups.count > 1 {
                    ToolbarItem(placement: .topBarLeading) {
                        groupMenu
                    }
                }

                ToolbarItemGroup(placement: .topBarTrailing) {
                    Button {
                        Self.handleToggleSort(state: state)
                    } label: {
                        Image(systemName: "arrow.up.arrow.down")
                            .font(.body.weight(.medium))
                    }
                    .tint(.accentColor)
                    .sensoryFeedback(.selection, trigger: state.chapterSortDescending)
                    .accessibilityIdentifier("manga_reader_chapter_sort_toggle")
                    .accessibilityLabel(
                        Text(
                            verbatim: state.chapterSortDescending
                                ? FlareAppleUILocalization.string("manga_detail_sort_descending", fallback: "Descending")
                                : FlareAppleUILocalization.string("manga_detail_sort_ascending", fallback: "Ascending")
                        )
                    )

                    if showsCloseButton {
                        Button(action: onDismiss) {
                            Image(systemName: "xmark")
                                .font(.body.weight(.semibold))
                        }
                        .accessibilityLabel(
                            Text(verbatim: FlareAppleUILocalization.string("Close", fallback: "Close"))
                        )
                        .accessibilityIdentifier("manga_reader_chapter_list_close")
                    }
                }
            }
        }
        .alert(
            FlareAppleUILocalization.string("manga_locked_chapter_title", fallback: "Locked chapter"),
            isPresented: Binding(
                get: { pendingLockedChapter != nil },
                set: { if !$0 { pendingLockedChapter = nil } }
            ),
            presenting: pendingLockedChapter
        ) { chapter in
            Button(FlareAppleUILocalization.string("Cancel", fallback: "Cancel"), role: .cancel) {
                pendingLockedChapter = nil
            }
            if let resolvedURL = resolveLockedURL(for: chapter) {
                Button(FlareAppleUILocalization.string("manga_open_in_browser", fallback: "Open in browser")) {
                    pendingLockedChapter = nil
                    launchExternalURL(resolvedURL)
                    onDismiss()
                }
            }
        } message: { chapter in
            Text(
                verbatim: FlareAppleUILocalization.string(
                    "manga_locked_chapter_message",
                    fallback: "%@ is locked. Open in browser to view on the original site?",
                    arguments: [chapter.title]
                )
            )
        }
    }

    private var groupMenu: some View {
        Menu {
            ForEach(state.chapterGroups, id: \.id) { group in
                let label = groupLabel(for: group)
                let isSelected = group.id == state.selectedChapterGroupId
                Button {
                    state.selectChapterGroup(groupId: group.id)
                } label: {
                    if isSelected {
                        Label(label, systemImage: "checkmark")
                    } else {
                        Text(verbatim: label)
                    }
                }
                .accessibilityIdentifier("manga_reader_chapter_group_\(group.id)")
            }
        } label: {
            HStack(spacing: 4) {
                Text(verbatim: selectedGroupLabel)
                    .lineLimit(1)
                    .truncationMode(.tail)
                Image(systemName: "chevron.up.chevron.down")
                    .font(.caption2.weight(.semibold))
                    .accessibilityHidden(true)
            }
            .font(.subheadline.weight(.medium))
            .frame(maxWidth: 112, alignment: .leading)
        }
        .accessibilityIdentifier("manga_reader_chapter_group_menu")
        .accessibilityLabel(
            Text(
                verbatim: FlareAppleUILocalization.string(
                    "manga_reader_chapter_group_selector",
                    fallback: "Chapter group"
                )
            )
        )
        .accessibilityValue(Text(verbatim: selectedGroupLabel))
    }

    private func singleGroupHeader(_ label: String) -> some View {
        Text(verbatim: label)
            .font(.caption.weight(.medium))
            .foregroundStyle(Color.flareSecondaryLabel)
            .lineLimit(1)
            .padding(.horizontal, 10)
            .padding(.vertical, 6)
            .background(Color(.tertiarySystemFill), in: Capsule())
    }

    @ViewBuilder
    var chapterRows: some View {
        let items = state.chapterItems
        ForEach(Array(items.enumerated()), id: \.element.chapter.id) { index, item in
            let isCurrent = item.isCurrent || item.chapter.id == state.activeChapterId
            IOSMangaReaderChapterRowView(
                item: item,
                isCurrent: isCurrent,
                index: index,
                totalCount: items.count,
                onTap: {
                    pendingLockedChapter = Self.handleChapterTap(item, state: state, onDismiss: onDismiss)
                }
            )
            .id(item.chapter.id)
        }
    }

    private func groupLabel(for group: UiMangaChapterGroup) -> String {
        group.title?.text.trimmedNonBlank ?? group.id
    }

    private func scrollToActiveChapter(_ proxy: ScrollViewProxy) {
        let activeId = state.activeChapterId
        guard !activeId.isEmpty, state.chapterItems.contains(where: { $0.chapter.id == activeId }) else {
            return
        }
        proxy.scrollTo(activeId, anchor: .center)
    }

    private func resolveLockedURL(for chapter: UiMangaChapter) -> String? {
        if let resolved = state.resolveChapterOpenUrl(chapter: chapter)?.trimmedNonBlank {
            return resolved
        }
        return chapter.openUrl(mangaUrl: state.chapterUrl)?.trimmedNonBlank
    }

    private func launchExternalURL(_ rawURL: String) {
        if let onOpenExternalURL {
            onOpenExternalURL(rawURL)
            return
        }
        let uri = DeeplinkRoute.OpenLinkDirectly(url: rawURL).toUri()
        if let url = URL(string: uri) {
            openURL(url)
        } else if let direct = URL(string: rawURL) {
            openURL(direct)
        }
    }
}

private enum IOSReaderChapterMetaSegment: Identifiable {
    case subtitle(String)
    case resumePage(String)
    case uploadedAt(UiDateTime)

    var id: String {
        switch self {
        case .subtitle: return "subtitle"
        case .resumePage: return "resumePage"
        case .uploadedAt: return "uploadedAt"
        }
    }
}

private struct IOSMangaReaderChapterRowView: View {
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    let item: ReaderChapterItem
    let isCurrent: Bool
    let index: Int
    let totalCount: Int
    let onTap: () -> Void

    private var isLocked: Bool {
        item.chapter.locked
    }

    private var titleColor: Color {
        if isCurrent {
            return .accentColor
        }
        if item.isRead || isLocked {
            return .flareSecondaryLabel
        }
        return .flareLabel
    }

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

    private var metadataSegments: [IOSReaderChapterMetaSegment] {
        var segments: [IOSReaderChapterMetaSegment] = []
        if let subtitle = item.chapter.subtitle?.trimmedNonBlank {
            segments.append(.subtitle(subtitle))
        }
        if !item.isRead && item.lastPageIndex > 0 {
            let resumeLabel = FlareAppleUILocalization.string(
                "manga_reader_page_number",
                fallback: "Page %lld",
                arguments: [Int64(item.lastPageIndex) + 1]
            )
            segments.append(.resumePage(resumeLabel))
        }
        if let uploadedAt = item.chapter.uploadedAt, uploadedAt.displayDate != nil {
            segments.append(.uploadedAt(uploadedAt))
        }
        return segments
    }

    var body: some View {
        Button(action: onTap) {
            HStack(spacing: 10) {
                ZStack {
                    if isCurrent {
                        Circle()
                            .fill(Color.accentColor)
                            .frame(width: 8, height: 8)
                            .accessibilityHidden(true)
                    } else if isLocked {
                        Image(systemName: "lock.fill")
                            .font(.caption)
                            .foregroundStyle(Color.flareSecondaryLabel)
                            .accessibilityHidden(true)
                    } else if item.isRead {
                        Image(systemName: "checkmark.circle.fill")
                            .font(.subheadline)
                            .foregroundStyle(Color.flareSecondaryLabel)
                            .accessibilityHidden(true)
                    }
                }
                .frame(width: 18, height: 18)

                VStack(alignment: .leading, spacing: 3) {
                    Text(verbatim: item.chapter.title)
                        .font(.body.weight(isCurrent ? .semibold : .regular))
                        .foregroundStyle(titleColor)
                        .lineLimit(2)
                        .multilineTextAlignment(.leading)

                    if !metadataSegments.isEmpty {
                        if dynamicTypeSize.isAccessibilitySize {
                            VStack(alignment: .leading, spacing: 2) {
                                ForEach(metadataSegments, id: \.id) { segment in
                                    metadataSegmentView(segment, wrapsLines: true)
                                }
                            }
                            .font(.caption)
                            .multilineTextAlignment(.leading)
                        } else {
                            HStack(spacing: 4) {
                                ForEach(Array(metadataSegments.enumerated()), id: \.element.id) { segIdx, segment in
                                    if segIdx > 0 {
                                        Text(verbatim: "·")
                                            .foregroundStyle(Color.flareSecondaryLabel)
                                            .accessibilityHidden(true)
                                    }
                                    metadataSegmentView(segment, wrapsLines: false)
                                }
                            }
                            .font(.caption)
                        }
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)

                if !isLocked {
                    Image(systemName: "chevron.right")
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(Color(.tertiaryLabel))
                        .accessibilityHidden(true)
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .flareTextBackground(.flareSecondarySystemGroupedBackground)
        .background {
            UnevenRoundedRectangle(cornerRadii: cornerRadii, style: .continuous)
                .fill(Color(.secondarySystemGroupedBackground))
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
        .accessibilityIdentifier("manga_reader_chapter_row_\(item.chapter.id)")
        .accessibilityAddTraits(isCurrent ? .isSelected : [])
        .accessibilityValue(
            Text(verbatim: IOSMangaReaderChapterListSheet.chapterRowAccessibilityStatus(item: item, isCurrent: isCurrent) ?? "")
        )
    }

    @ViewBuilder
    private func metadataSegmentView(_ segment: IOSReaderChapterMetaSegment, wrapsLines: Bool) -> some View {
        switch segment {
        case .subtitle(let subtitle):
            Text(verbatim: subtitle)
                .foregroundStyle(Color.flareSecondaryLabel)
                .lineLimit(wrapsLines ? nil : 1)
        case .resumePage(let label):
            Text(verbatim: label)
                .foregroundStyle(Color.accentColor)
                .fontWeight(.medium)
                .lineLimit(wrapsLines ? nil : 1)
                .layoutPriority(wrapsLines ? 0 : 1)
        case .uploadedAt(let uploadedAt):
            DateTimeText(data: uploadedAt)
                .foregroundStyle(Color.flareSecondaryLabel)
                .lineLimit(wrapsLines ? nil : 1)
        }
    }
}

private extension String {
    var trimmedNonBlank: String? {
        let trimmed = trimmingCharacters(in: .whitespacesAndNewlines)
        return trimmed.isEmpty ? nil : trimmed
    }
}

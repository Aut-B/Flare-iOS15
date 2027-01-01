import SwiftUI
import KotlinSharedUI
import FlareAppleCore

#if os(macOS)
import AppKit
#endif

public struct ReplyPreviewView: View {
    @Environment(\.openURL) private var openURL
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    #if os(macOS)
    @ScaledMetric(relativeTo: .body) private var bodyFontSize = NSFont.preferredFont(forTextStyle: .body).pointSize
    #else
    @Environment(\.globalAppearance.postLineSpacing) private var postLineSpacing
    @Environment(\.lineSpacing) private var defaultLineSpacing
    @ScaledMetric(relativeTo: .body) private var bodyFontSize: CGFloat = 17
    #endif
    @State private var expanded = false
    @State private var revealedWarnings: [String: StatusReadingContent] = [:]

    private let preview: UiTimelineV2.ReplyPreview
    private let showMedia: Bool
    private let showSensitiveContent: Bool
    private let expandContentWarning: Bool
    private let showOriginalWithTranslation: Bool
    private let showTranslate: Bool
    private let absoluteTimestampOverride: Bool?
    private let postLineSpacingOverride: PostLineSpacing?
    private let avatarShapeOverride: AvatarShape?

    public init(
        preview: UiTimelineV2.ReplyPreview,
        showMedia: Bool,
        showSensitiveContent: Bool,
        expandContentWarning: Bool,
        showOriginalWithTranslation: Bool,
        showTranslate: Bool = true,
        absoluteTimestamp: Bool? = nil,
        postLineSpacing: PostLineSpacing? = nil,
        avatarShape: AvatarShape? = nil
    ) {
        self.preview = preview
        self.showMedia = showMedia
        self.showSensitiveContent = showSensitiveContent
        self.expandContentWarning = expandContentWarning
        self.showOriginalWithTranslation = showOriginalWithTranslation
        self.showTranslate = showTranslate
        self.absoluteTimestampOverride = absoluteTimestamp
        self.postLineSpacingOverride = postLineSpacing
        self.avatarShapeOverride = avatarShape
    }

    public var body: some View {
        let target = preview.target as? ClickEventDeeplink
        let isExpanded = expanded && preview.canExpandInline
        let items = isExpanded ? Array(preview.items) : Array(preview.items.prefix(Int(preview.collapsedItemCount)))
        VStack(alignment: .leading, spacing: 6) {
            ForEach(items, id: \.stableItemKey) { reply in
                replyRow(reply, limitText: target != nil)
            }

            if target != nil || preview.canExpandInline {
                Button {
                    if let target, let url = URL(string: target.url) {
                        openURL(url)
                    } else if preview.canExpandInline {
                        expanded.toggle()
                    }
                } label: {
                    actionLabel(isExpanded: isExpanded, hasTarget: target != nil)
                        .font(.system(size: secondaryFontSize, weight: .medium))
                        .foregroundStyle(Color.accentColor)
                        .padding(.vertical, 4)
                }
                .buttonStyle(.plain)
            }
        }
        .padding(.leading, 12)
        .padding(.vertical, 2)
        .frame(maxWidth: .infinity, alignment: .leading)
        .overlay(alignment: .leading) {
            if !items.isEmpty {
                Rectangle()
                    .fill(Color.flareSeparator)
                    .frame(width: 1)
                    .allowsHitTesting(false)
                    .accessibilityHidden(true)
            }
        }
    }

    private var secondaryFontSize: CGFloat {
        max(bodyFontSize - 2, 1)
    }

    @ViewBuilder
    private func actionLabel(isExpanded: Bool, hasTarget: Bool) -> some View {
        let bundle = FlareAppleUILocalization.bundle
        if isExpanded {
            Text("mastodon_item_show_less", bundle: bundle)
        } else if let count = preview.actionCount {
            Text("reply_preview_view_all_count \(count.int64Value)", bundle: bundle)
        } else if hasTarget {
            Text("reply_preview_view_all", bundle: bundle)
        } else {
            Text("reply_preview_show_more", bundle: bundle)
        }
    }

    private func replyRow(_ reply: UiTimelineV2.Post, limitText: Bool) -> some View {
        let translated = reply.translationDisplayState == .translated
        let warnings = reply.contentWarning?.visiblePostText(
            translated: translated, showOriginal: showOriginalWithTranslation
        ).filter { !$0.isEmpty } ?? []
        let canRevealWarning = !expandContentWarning && !warnings.isEmpty
        let readingContent = StatusReadingContent(reply)
        let warningRevealed = revealedWarnings[reply.stableItemKey] == readingContent
        let bodyVisible = !canRevealWarning || warningRevealed
        let contents = bodyVisible
            ? reply.content.visiblePostText(translated: translated, showOriginal: showOriginalWithTranslation)
            : warnings
        let thumbnail = bodyVisible && showMedia && (showSensitiveContent || !reply.sensitive)
            ? reply.images.compactMap { $0 as? UiMediaImage }
                .first { showSensitiveContent || !$0.sensitive }
            : nil

        return HStack(alignment: .top, spacing: 8) {
            VStack(alignment: .leading, spacing: 2) {
                if let user = reply.user {
                    let subtitle = reply.authorSubtitle
                    let avatarSize = AvatarScaleRole.inline.scaledSize(for: dynamicTypeSize)
                    HStack(spacing: 6) {
                        AvatarView(data: user.avatar, avatarShape: avatarShapeOverride)
                            .frame(width: avatarSize, height: avatarSize)
                            .accessibilityHidden(true)
                        HStack(alignment: .firstTextBaseline, spacing: 4) {
                            RichText(text: user.name, usesDisplayNameFont: true)
                                .fontWeight(.semibold)
                            if !subtitle.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                                Text(subtitle)
                                    .font(.system(size: secondaryFontSize))
                                    .flareSecondaryText()
                            }
                        }
                        .lineLimit(1)
                    }
                }
                if showTranslate, let bar = reply.translationBar {
                    TranslationBarView(state: bar)
                        .padding(.top, 4)
                }
                let nonEmptyContents = contents.filter { !$0.isEmpty }
                let isBilingual = nonEmptyContents.count > 1
                ForEach(Array(nonEmptyContents.enumerated()), id: \.offset) { index, text in
                    let isOriginalInBilingual = isBilingual && index == 0
                    RichText(text: text)
                        .if(isOriginalInBilingual) { view in
                            view.bilingualOriginalStyle()
                        }
                        #if os(iOS)
                        .lineSpacing((postLineSpacingOverride ?? postLineSpacing).richTextLineSpacing(
                            fontSize: bodyFontSize, defaultSpacing: defaultLineSpacing
                        ))
                        #endif
                        .lineLimit(limitText ? 3 : nil)
                    if isOriginalInBilingual {
                        BilingualDividerView()
                            .padding(.vertical, 3)
                    }
                }
                if canRevealWarning {
                    Button {
                        revealedWarnings[reply.stableItemKey] = warningRevealed ? nil : readingContent
                    } label: {
                        Text(
                            warningRevealed ? LocalizedStringKey("mastodon_item_show_less") : LocalizedStringKey("mastodon_item_show_more"),
                            bundle: FlareAppleUILocalization.bundle
                        )
                        .fontWeight(.semibold)
                        .foregroundStyle(Color.accentColor)
                        .padding(.vertical, 4)
                    }
                    .buttonStyle(.plain)
                }
                let date = reply.createdAt
                Group {
                    if let absoluteTimestampOverride {
                        if date.displayDate != nil {
                            Text(absoluteTimestampOverride && !date.shouldShowFull ? date.absolute : date.relative)
                        }
                    } else {
                        DateTimeText(data: date)
                    }
                }
                .font(.system(size: secondaryFontSize))
                .flareSecondaryText()
            }
            .font(.body)
            .frame(maxWidth: .infinity, alignment: .leading)

            if let thumbnail {
                let altText = thumbnail.description_?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
                NetworkImage(data: thumbnail.preview)
                    .frame(width: 42, height: 42)
                    .clipShape(RoundedRectangle(cornerRadius: 6))
                    .accessibilityHidden(altText.isEmpty)
                    .accessibilityLabel(Text(altText))
            }
        }
        .if(reply.clickEvent is ClickEventDeeplink) { row in
            row
                .contentShape(Rectangle())
                .onTapGesture {
                    reply.onClicked(ClickContext(launcher: AppleUriLauncher(openUrl: openURL)))
                }
                .accessibilityAddTraits(.isButton)
        }
    }
}

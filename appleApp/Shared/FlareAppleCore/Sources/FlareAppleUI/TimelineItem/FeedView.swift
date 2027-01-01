import SwiftUI
import KotlinSharedUI
import FlareAppleCore

struct FeedView: View {
    @Environment(\.openURL) private var openURL
    @Environment(\.translateConfig) private var translateConfig
    let data: UiTimelineV2.Feed
    let showTranslate: Bool

    init(data: UiTimelineV2.Feed, showTranslate: Bool = true) {
        self.data = data
        self.showTranslate = showTranslate
    }

    var body: some View {
        let showOriginal = translateConfig.showOriginalWithTranslation
        let titleParts = data.visibleTitleParts(showOriginal: showOriginal)
        let descParts = data.visibleDescriptionParts(showOriginal: showOriginal)
        VStack(
            alignment: .leading,
            spacing: 4
        ) {
            HStack(spacing: 8) {
                if let sourceIcon = data.source.media {
                    NetworkImage(data: sourceIcon)
                        .frame(width: 20, height: 20)
                }
                Text(data.source.name)
                    .flarePrimaryText()
                    .font(.footnote)
                    .fixedSize(horizontal: false, vertical: true)
                Spacer()
                if let date = data.actualCreatedAt {
                    DateTimeText(data: date)
                        .font(.footnote)
                        .flareSecondaryText()
                }
            }
            if showTranslate, let bar = data.translationBar {
                TranslationBarView(state: bar)
                    .padding(.top, 2)
            }
            if titleParts.count > 1 {
                VStack(alignment: .leading, spacing: BilingualStyleMetrics.spacing) {
                    Text(titleParts[0])
                        .bilingualOriginalStyle()
                    BilingualDividerView()
                    Text(titleParts[1])
                        .flarePrimaryText()
                }
            } else if let title = titleParts.first {
                Text(title)
                    .flarePrimaryText()
            }
            if !descParts.isEmpty || data.media != nil {
                HStack(alignment: .top, spacing: 8) {
                    if descParts.count > 1 {
                        VStack(alignment: .leading, spacing: 4) {
                            Text(descParts[0])
                                .font(.caption2)
                                .flareSecondaryText()
                                .opacity(0.85)
                                .lineLimit(3)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .fixedSize(horizontal: false, vertical: true)
                            BilingualDividerView()
                            Text(descParts[1])
                                .font(.caption)
                                .flareSecondaryText()
                                .lineLimit(4)
                                .frame(maxWidth: .infinity, alignment: .leading)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                    } else if let desc = descParts.first {
                        Text(desc)
                            .font(.caption)
                            .flareSecondaryText()
                            .lineLimit(5)
                            .frame(maxWidth: .infinity, alignment: .leading)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                    if let image = data.media {
                        if !descParts.isEmpty {
                            NetworkImage(data: image)
                                .frame(width: 80, height: 80)
                                .clipShape(RoundedRectangle(cornerRadius: 8))
                                .accessibilityLabel(Text(verbatim: image.accessibleDescription))
                        } else {
                            Color.clear
                                .aspectRatio(16.0 / 9.0, contentMode: .fit)
                                .frame(maxWidth: .infinity)
                                .overlay {
                                    NetworkImage(data: image)
                                        .allowsHitTesting(false)
                                }
                                .clipShape(RoundedRectangle(cornerRadius: 8))
                                .accessibilityLabel(Text(verbatim: image.accessibleDescription))
                        }
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .contentShape(Rectangle())
        .onTapGesture {
            data.onClicked(ClickContext(launcher: AppleUriLauncher(openUrl: openURL)))
        }
    }
}

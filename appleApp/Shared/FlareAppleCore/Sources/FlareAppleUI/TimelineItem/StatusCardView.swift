import SwiftUI
import KotlinSharedUI
import FlareAppleCore

struct StatusCardView: View {
    @Environment(\.openURL) private var openURL
    let data: UiCard
    let shape: RoundedRectangle

    var body: some View {
        VStack(
            alignment: .leading,
            spacing: 0
        ) {
            if let media = data.media {
                AdaptiveGridCompat(singleFollowsImageAspect: false) {
                    Color.clear
                        .overlay {
                            MediaView(data: media)
                                .clipped()
                        }
                        .clipped()
                }
                .clipped()
            }
            VStack(
                alignment: .leading,
                spacing: 0
            ) {
                Text(data.title)
                    .flarePrimaryText()
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .lineLimit(2)
                if let desc = data.description_, !desc.isEmpty {
                    Text(desc)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .flareSecondaryText()
                        .lineLimit(2)
                } else {
                    Text(data.url)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .flareSecondaryText()
                        .lineLimit(2)
                }
            }
            .padding(8)
        }
        .clipShape(shape)
        .overlay(
            shape
                .stroke(Color.flareSeparator, lineWidth: 1)
        )
        .onTapGesture {
            if let url = URL(string: data.url) {
                openURL.callAsFunction(url)
            }
        }
    }
}

struct StatusCompatCardView: View {
    @Environment(\.openURL) private var openURL
    let data: UiCard
    let shape: RoundedRectangle

    var body: some View {
        HStack(
            spacing: 0
        ) {
            if let media = data.media {
                Color.clear
                    .overlay {
                        MediaView(data: media)
                            .clipped()
                    }
                    .clipped()
                    .frame(width: 72, height: 72)
            }
            VStack(
                alignment: .leading,
                spacing: 0
            ) {
                Text(data.title)
                    .flarePrimaryText()
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .lineLimit(1)
                if let desc = data.description_, !desc.isEmpty {
                    Text(desc)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .flareSecondaryText()
                        .lineLimit(1)
                } else {
                    Text(data.url)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .flareSecondaryText()
                        .lineLimit(1)
                }
            }
            .padding(8)
        }
        .clipShape(shape)
        .overlay(
            shape
                .stroke(Color.flareSeparator, lineWidth: 1)
        )
        .onTapGesture {
            if let url = URL(string: data.url) {
                openURL.callAsFunction(url)
            }
        }
    }
}

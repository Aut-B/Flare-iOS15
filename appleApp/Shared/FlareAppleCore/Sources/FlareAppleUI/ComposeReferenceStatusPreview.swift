@preconcurrency import KotlinSharedUI
import SwiftUI

public struct ComposeReferenceStatusPreview: View {
    private let data: UiTimelineV2.Post

    public init(data: UiTimelineV2.Post) {
        self.data = data
    }

    public var body: some View {
        StatusView(
            data: data,
            isQuote: true,
            isClickable: false,
            showMedia: false,
            forceHideActions: true
        )
        .padding(14)
        .background(
            Color.flareSecondarySystemBackground.opacity(0.72),
            in: RoundedRectangle(cornerRadius: 16, style: .continuous)
        )
        .overlay(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .strokeBorder(Color.flareSeparator.opacity(0.32), lineWidth: 0.5)
        )
    }
}

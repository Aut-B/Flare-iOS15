import SwiftUI

public enum ListCardMetrics {
    /// Corner radius shared by timeline cards and card-styled surfaces.
    public static let cornerRadius: CGFloat = 32
}

public struct ListCardView<Content: View>: View {
    @Environment(\.isMultipleColumn) private var isMultipleColumn
    private let index: Int
    private let totalCount: Int
    @ViewBuilder
    private let content: () -> Content
    private let cornerRadius: CGFloat = ListCardMetrics.cornerRadius

    public init(
        index: Int,
        totalCount: Int,
        @ViewBuilder content: @escaping () -> Content
    ) {
        self.index = index
        self.totalCount = totalCount
        self.content = content
    }

    public var body: some View {
        content()
            .flareTextBackground(.flareSecondarySystemGroupedBackground)
            .background {
                FlareUnevenRoundedRectangle(
                    cornerRadii: cornerRadii,
                    style: .continuous
                )
                .fill(Color.flareSecondarySystemGroupedBackground)
            }
    }

    private var cornerRadii: FlareRectangleCornerRadii {
        if isMultipleColumn {
            FlareRectangleCornerRadii(
                topLeading: cornerRadius,
                bottomLeading: cornerRadius,
                bottomTrailing: cornerRadius,
                topTrailing: cornerRadius
            )
        } else {
            FlareRectangleCornerRadii(
                topLeading: index == 0 ? cornerRadius : 4,
                bottomLeading: index == totalCount - 1 ? cornerRadius : 4,
                bottomTrailing: index == totalCount - 1 ? cornerRadius : 4,
                topTrailing: index == 0 ? cornerRadius : 4
            )
        }
    }
}

public extension ListCardView {
    init(
        @ViewBuilder content: @escaping () -> Content
    ) {
        self.init(index: 0, totalCount: 1, content: content)
    }
}

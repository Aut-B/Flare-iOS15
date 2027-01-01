import FlareAppleCore
import FlareAppleUI
import Flow
@preconcurrency import KotlinSharedUI
import SwiftUI

struct DiscoverHashtagFlowView: View {
    let state: PagingState<UiHashtag>
    let canSearch: Bool
    let onSelect: (String) -> Void

    private static let placeholderWidths: [CGFloat] = [72, 96, 80, 114, 88, 66, 102, 78]

    var body: some View {
        switch onEnum(of: state) {
        case .empty:
            EmptyView()
        case .loading:
            VStack(alignment: .leading, spacing: 10) {
                sectionHeader
                HFlow(spacing: 8) {
                    ForEach(Array(Self.placeholderWidths.enumerated()), id: \.offset) { _, width in
                        DiscoverHashtagPlaceholderChip(width: width)
                    }
                }
                .padding(.horizontal, 16)
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.vertical, 6)
        case .error(let error):
            VStack(alignment: .leading, spacing: 10) {
                sectionHeader
                ListErrorView(error: error.error) {
                    _ = error.onRetry()
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 12)
                .padding(.horizontal, 16)
            }
            .padding(.vertical, 6)
        case .success(let success):
            VStack(alignment: .leading, spacing: 10) {
                sectionHeader
                HFlow(alignment: .top, spacing: 8) {
                    ForEach(0..<Int(success.itemCount), id: \.self) { index in
                        if let item = success.peek(index: Int32(index)) {
                            Button {
                                onSelect(item.searchContent)
                            } label: {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(item.hashtag)
                                        .font(.subheadline.weight(.medium))
                                        .flarePrimaryText()
                                        .lineLimit(1)
                                    if let description = distinctHashtagDescription(item) {
                                        Text(description)
                                            .font(.caption2)
                                            .flareSecondaryText()
                                            .lineLimit(1)
                                    }
                                }
                                .padding(.horizontal, 12)
                                .padding(.vertical, 8)
                                .contentShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                            }
                            .buttonStyle(.plain)
                            .disabled(!canSearch)
                            .modifier(SearchCardSurface(cornerRadius: 12))
                            .onAppear {
                                _ = success.get(index: Int32(index))
                            }
                        } else {
                            DiscoverHashtagPlaceholderChip(
                                width: Self.placeholderWidths[index % Self.placeholderWidths.count]
                            )
                            .onAppear {
                                _ = success.get(index: Int32(index))
                            }
                        }
                    }

                    switch onEnum(of: success.appendState) {
                    case .loading:
                        ProgressView()
                            .controlSize(.small)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 10)
                    case .error:
                        Button {
                            success.retry()
                        } label: {
                            Image(systemName: "arrow.clockwise")
                                .font(.caption.weight(.medium))
                                .padding(.horizontal, 12)
                                .padding(.vertical, 10)
                        }
                        .buttonStyle(.plain)
                        .modifier(SearchCardSurface(cornerRadius: 12))
                        .accessibilityLabel(Text("action_retry", bundle: FlareAppleUILocalization.bundle))
                    case .notLoading:
                        EmptyView()
                    }
                }
                .padding(.horizontal, 16)
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.vertical, 6)
        }
    }

    private var sectionHeader: some View {
        Text("discover_tags", bundle: FlareAppleUILocalization.bundle)
            .font(.subheadline.weight(.semibold))
            .flareSecondaryText()
            .padding(.horizontal, 16)
    }
}

private struct DiscoverHashtagPlaceholderChip: View {
    let width: CGFloat

    var body: some View {
        RoundedRectangle(cornerRadius: 12, style: .continuous)
            .fill(.quaternary)
            .frame(width: width, height: 34)
            .modifier(SearchCardSurface(cornerRadius: 12))
            .redacted(reason: .placeholder)
    }
}

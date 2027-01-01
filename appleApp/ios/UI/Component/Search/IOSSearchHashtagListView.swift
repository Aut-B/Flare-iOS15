import FlareAppleCore
import FlareAppleUI
@preconcurrency import KotlinSharedUI
import SwiftUI

struct IOSSearchHashtagListView: View {
    private static let topAnchorID = "ios_search_hashtags_top"

    @Environment(\.timelineAppearance.timelineDisplayMode) private var timelineDisplayMode
    @Environment(\.tabBarNotificationCenter) private var tabBarNotificationCenter

    let data: PagingState<UiHashtag>
    let onSelect: (String) -> Void

    var body: some View {
        GeometryReader { proxy in
            let isMultipleColumn = TimelineColumnPolicy.adaptive.columnCount(for: proxy.size.width) > 1
            let isPlainMode = !isMultipleColumn && timelineDisplayMode == .plain

            ScrollViewReader { scrollProxy in
                ScrollView {
                    VStack(spacing: 0) {
                        Color.clear
                            .frame(height: 0)
                            .id(Self.topAnchorID)

                        Group {
                            switch onEnum(of: data) {
                            case .empty:
                                ListEmptyView("search_empty_title", icon: .magnifyingGlass)
                                    .frame(maxWidth: .infinity, minHeight: 280)
                                    .padding(.horizontal, 16)
                            case .loading:
                                loadingList(isPlainMode: isPlainMode)
                            case .error(let error):
                                ListErrorView(error: error.error) {
                                    _ = error.onRetry()
                                }
                                .frame(maxWidth: .infinity, minHeight: 240)
                                .padding(.horizontal, 16)
                                .padding(.vertical, 24)
                            case .success(let success):
                                VStack(spacing: isPlainMode ? 0 : 12) {
                                    hashtagRows(success: success, isPlainMode: isPlainMode)

                                    switch onEnum(of: success.appendState) {
                                    case .loading:
                                        ProgressView()
                                            .padding(.vertical, 12)
                                    case .error(let error):
                                        ListErrorView(error: error.error) {
                                            success.retry()
                                        }
                                        .padding(.vertical, 12)
                                    case .notLoading:
                                        EmptyView()
                                    }
                                }
                                .padding(isPlainMode ? 0 : 16)
                            }
                        }
                        .frame(maxWidth: isMultipleColumn ? 680 : .infinity)
                        .frame(maxWidth: .infinity)
                    }
                }
                .scrollDismissesKeyboard(.interactively)
                .environment(\.searchUsesPlainStyle, isPlainMode)
                .onReceive((tabBarNotificationCenter ?? .default).publisher(for: .tabTapped)) { _ in
                    guard tabBarNotificationCenter != nil else { return }
                    withAnimation {
                        scrollProxy.scrollTo(Self.topAnchorID, anchor: .top)
                    }
                }
            }
        }
        .modifier(TimelineListBackground(columnPolicy: .adaptive))
    }

    @ViewBuilder
    private func loadingList(isPlainMode: Bool) -> some View {
        let rows = VStack(spacing: 0) {
            ForEach(0..<6, id: \.self) { index in
                if index > 0 {
                    Divider()
                        .padding(.leading, 50)
                }
                SearchHashtagLoadingRow()
            }
        }
        if isPlainMode {
            rows
        } else {
            rows
                .modifier(SearchCardSurface(cornerRadius: 18))
                .padding(16)
        }
    }

    @ViewBuilder
    private func hashtagRows(success: PagingStateSuccess<UiHashtag>, isPlainMode: Bool) -> some View {
        let list = LazyVStack(spacing: 0) {
            ForEach(0..<Int(success.itemCount), id: \.self) { index in
                if index > 0 {
                    Divider()
                        .padding(.leading, 50)
                }
                if let item = success.peek(index: Int32(index)) {
                    Button {
                        onSelect(item.searchContent)
                    } label: {
                        HStack(spacing: 12) {
                            Image(systemName: "number")
                                .font(.subheadline.weight(.medium))
                                .foregroundStyle(.secondary)
                                .frame(width: 22)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(item.hashtag)
                                    .font(.body.weight(.medium))
                                    .flarePrimaryText()
                                    .lineLimit(1)
                                if let description = distinctHashtagDescription(item) {
                                    Text(description)
                                        .font(.caption)
                                        .flareSecondaryText()
                                        .lineLimit(2)
                                }
                            }
                            Spacer(minLength: 0)
                            Image(systemName: "chevron.right")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.tertiary)
                        }
                        .padding(.horizontal, 16)
                        .padding(.vertical, 12)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .onAppear {
                        _ = success.get(index: Int32(index))
                    }
                } else {
                    SearchHashtagLoadingRow()
                        .onAppear {
                            _ = success.get(index: Int32(index))
                        }
                }
            }
        }

        if isPlainMode {
            VStack(spacing: 0) {
                list
                Divider()
            }
        } else {
            list.modifier(SearchCardSurface(cornerRadius: 18))
        }
    }
}

private struct SearchHashtagLoadingRow: View {
    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: "number")
                .font(.subheadline.weight(.medium))
                .foregroundStyle(.secondary)
                .frame(width: 22)
            VStack(alignment: .leading, spacing: 4) {
                RoundedRectangle(cornerRadius: 4, style: .continuous)
                    .fill(.quaternary)
                    .frame(width: 140, height: 14)
                RoundedRectangle(cornerRadius: 4, style: .continuous)
                    .fill(.quaternary)
                    .frame(width: 90, height: 11)
            }
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
        .redacted(reason: .placeholder)
    }
}

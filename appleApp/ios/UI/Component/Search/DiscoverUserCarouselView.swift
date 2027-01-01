import FlareAppleCore
import FlareAppleUI
@preconcurrency import KotlinSharedUI
import SwiftUI

struct DiscoverUserCarouselView: View {
    let titleKey: String
    let state: PagingState<UiProfile>

    var body: some View {
        switch onEnum(of: state) {
        case .empty:
            EmptyView()
        case .loading:
            VStack(alignment: .leading, spacing: 10) {
                sectionHeader
                ScrollView(.horizontal) {
                    LazyHStack(alignment: .top, spacing: 10) {
                        ForEach(0..<3, id: \.self) { _ in
                            DiscoverUserCardPlaceholder()
                                .frame(width: 250)
                        }
                    }
                    .padding(.horizontal, 16)
                }
                .scrollIndicators(.hidden)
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
                ScrollView(.horizontal) {
                    LazyHStack(alignment: .top, spacing: 10) {
                        ForEach(0..<Int(success.itemCount), id: \.self) { index in
                            if let user = success.peek(index: Int32(index)) {
                                DiscoverUserCard(user: user)
                                    .frame(width: 250)
                                    .onAppear {
                                        _ = success.get(index: Int32(index))
                                    }
                            } else {
                                DiscoverUserCardPlaceholder()
                                    .frame(width: 250)
                                    .onAppear {
                                        _ = success.get(index: Int32(index))
                                    }
                            }
                        }

                        switch onEnum(of: success.appendState) {
                        case .loading:
                            ProgressView()
                                .frame(width: 44, height: 100)
                        case .error(let error):
                            Button {
                                success.retry()
                            } label: {
                                Label {
                                    Text("action_retry", bundle: FlareAppleUILocalization.bundle)
                                } icon: {
                                    Image(systemName: "arrow.clockwise")
                                }
                                .font(.caption.weight(.medium))
                                .padding(.horizontal, 14)
                                .frame(height: 100)
                            }
                            .buttonStyle(.plain)
                            .modifier(SearchCardSurface(cornerRadius: 18))
                            .accessibilityLabel(Text(verbatim: error.error.message ?? ""))
                        case .notLoading:
                            EmptyView()
                        }
                    }
                    .padding(.horizontal, 16)
                }
                .scrollIndicators(.hidden)
            }
            .padding(.vertical, 6)
        }
    }

    private var sectionHeader: some View {
        Text(FlareAppleUILocalization.string(titleKey))
            .font(.subheadline.weight(.semibold))
            .flareSecondaryText()
            .padding(.horizontal, 16)
    }
}

private struct DiscoverUserCard: View {
    @Environment(\.openURL) private var openURL
    let user: UiProfile

    var body: some View {
        Button {
            user.onClicked(ClickContext(launcher: AppleUriLauncher(openUrl: openURL)))
        } label: {
            VStack(alignment: .leading, spacing: 8) {
                UserCompatView(data: user)
                    .allowsHitTesting(false)

                if let description = user.description_, hasVisibleProfileBio(description) {
                    RichText(text: description)
                        .font(.caption)
                        .flareSecondaryText()
                        .lineLimit(2)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .allowsHitTesting(false)
                }
            }
            .padding(14)
            .frame(maxWidth: .infinity, minHeight: 100, alignment: .topLeading)
            .contentShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
        }
        .buttonStyle(.plain)
        .modifier(SearchCardSurface(cornerRadius: 18))
    }
}

private struct DiscoverUserCardPlaceholder: View {
    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .center, spacing: 10) {
                Circle()
                    .fill(.quaternary)
                    .frame(width: 40, height: 40)
                VStack(alignment: .leading, spacing: 4) {
                    RoundedRectangle(cornerRadius: 4, style: .continuous)
                        .fill(.quaternary)
                        .frame(width: 110, height: 14)
                    RoundedRectangle(cornerRadius: 4, style: .continuous)
                        .fill(.quaternary)
                        .frame(width: 80, height: 11)
                }
                Spacer(minLength: 0)
            }
            RoundedRectangle(cornerRadius: 4, style: .continuous)
                .fill(.quaternary)
                .frame(height: 11)
            RoundedRectangle(cornerRadius: 4, style: .continuous)
                .fill(.quaternary)
                .frame(width: 150, height: 11)
        }
        .padding(14)
        .frame(maxWidth: .infinity, minHeight: 100, alignment: .topLeading)
        .modifier(SearchCardSurface(cornerRadius: 18))
        .redacted(reason: .placeholder)
    }
}

extension EnvironmentValues {
    @Entry var searchUsesPlainStyle: Bool? = nil
}

struct SearchCardSurface: ViewModifier {
    @Environment(\.timelineAppearance.timelineDisplayMode) private var timelineDisplayMode
    @Environment(\.searchUsesPlainStyle) private var searchUsesPlainStyleOverride
    let cornerRadius: CGFloat

    private var isPlainStyle: Bool {
        searchUsesPlainStyleOverride ?? (timelineDisplayMode == .plain)
    }

    func body(content: Content) -> some View {
        let shape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
        let fillColor: Color = isPlainStyle
            ? Color(.secondarySystemBackground)
            : Color.flareSecondarySystemGroupedBackground
        content
            .background(fillColor, in: shape)
            .overlay {
                if isPlainStyle {
                    shape.strokeBorder(Color.flareSeparator.opacity(0.35), lineWidth: 0.5)
                }
            }
    }
}

func hasVisibleProfileBio(_ description: UiRichText) -> Bool {
    guard !description.isEmpty else { return false }
    if !description.innerText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
        return true
    }
    return !description.imageUrls.isEmpty
}

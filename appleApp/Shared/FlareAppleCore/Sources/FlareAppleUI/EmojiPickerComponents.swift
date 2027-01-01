import FlareAppleCore
@preconcurrency import KotlinSharedUI
import SwiftUI
import SwiftUIBackports

struct EmojiSearchHeader: View {
    static let clearButtonAccessibilityKey = "Clear"

    @Binding var text: String
    let dismissAction: EmojiPopupDismissAction

    var body: some View {
        HStack(spacing: 8) {
            HStack(spacing: 6) {
                Image(systemName: "magnifyingglass")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)

                TextField(
                    FlareAppleUILocalization.string(
                        "emoji_search_placeholder",
                        fallback: "Search for Emoji"
                    ),
                    text: $text
                )
                .textFieldStyle(.plain)
                .font(.subheadline)
                .autocorrectionDisabled()
                #if os(iOS)
                .textInputAutocapitalization(.never)
                .submitLabel(.search)
                #endif

                if !text.isEmpty {
                    Button {
                        withAnimation(.easeInOut(duration: 0.15)) {
                            text = ""
                        }
                    } label: {
                        Image(systemName: "xmark.circle.fill")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    }
                    .buttonStyle(.plain)
                    .transition(.opacity.combined(with: .scale(scale: 0.8)))
                    .accessibilityLabel(
                        Text(
                            LocalizedStringKey(Self.clearButtonAccessibilityKey),
                            bundle: FlareAppleUILocalization.bundle
                        )
                    )
                }
            }
            .padding(.horizontal, 12)
            .padding(.vertical, searchFieldVerticalPadding)
            .modifier(EmojiSearchBarCapsuleModifier())

            trailingDismissControl
        }
        .padding(.horizontal, 12)
        .padding(.top, headerTopPadding)
        .padding(.bottom, 8)
    }

    @ViewBuilder
    private var trailingDismissControl: some View {
        switch dismissAction {
        case .none:
            EmptyView()
        case .done(let action):
            Button(action: action) {
                Text("done", bundle: FlareAppleUILocalization.bundle)
                    .font(.subheadline.weight(.semibold))
            }
            .buttonStyle(.plain)
            .foregroundStyle(Color.accentColor)
            .padding(.horizontal, 4)
            .contentShape(Rectangle())
        case .close(let action):
            EmojiDismissCloseButton(action: action)
        }
    }

    private var searchFieldVerticalPadding: CGFloat {
        #if os(iOS)
        9
        #else
        6
        #endif
    }

    private var headerTopPadding: CGFloat {
        #if os(iOS)
        14
        #else
        10
        #endif
    }
}

struct EmojiDismissCloseButton: View {
    static let accessibilityKey = "Cancel"

    let action: () -> Void

    var body: some View {
        Button(role: .cancel, action: action) {
            Image(systemName: "xmark")
                .font(.caption.weight(.bold))
                .foregroundStyle(.secondary)
                .frame(width: 28, height: 28)
                .background(Color.secondary.opacity(0.14), in: Circle())
        }
        .buttonStyle(.plain)
        .keyboardShortcut(.cancelAction)
        .accessibilityLabel(
            Text(
                LocalizedStringKey(Self.accessibilityKey),
                bundle: FlareAppleUILocalization.bundle
            )
        )
    }
}

struct EmojiStickySectionHeader: View {
    let title: String
    let count: Int

    var body: some View {
        HStack(spacing: 8) {
            Text(title)
                .font(.footnote.weight(.semibold))
                .foregroundStyle(.secondary)
                .lineLimit(1)
            Spacer(minLength: 8)
            Text("\(count)")
                .font(.caption2.monospacedDigit())
                .foregroundStyle(.tertiary)
        }
        .padding(.horizontal, 16)
        .padding(.top, 10)
        .padding(.bottom, 4)
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

struct EmojiTileButtonStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .background(
                RoundedRectangle(cornerRadius: 10, style: .continuous)
                    .fill(configuration.isPressed ? Color.secondary.opacity(0.18) : Color.clear)
            )
            .scaleEffect(configuration.isPressed ? 0.86 : 1.0)
            .animation(.easeOut(duration: 0.12), value: configuration.isPressed)
    }
}

struct EmojiTileButton: View {
    let item: UiEmoji
    let categoryTitle: String
    let onSelect: () -> Void

    var body: some View {
        Button(action: onSelect) {
            EmojiThumbnailView(media: item.media, displaySize: imageSize)
                .frame(width: tileSize, height: tileSize)
                .contentShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
        }
        .buttonStyle(EmojiTileButtonStyle())
        .accessibilityLabel(Text(verbatim: item.shortcode))
        #if os(iOS)
        .contextMenu {
            Button(action: onSelect) {
                Label {
                    Text("emoji_insert_action", bundle: FlareAppleUILocalization.bundle)
                } icon: {
                    Image(systemName: "plus.circle")
                }
            }
        } preview: {
            EmojiPreviewCard(item: item, categoryTitle: categoryTitle)
        }
        #else
        .help(item.shortcode)
        #endif
    }

    private var imageSize: CGFloat {
        #if os(iOS)
        32
        #else
        28
        #endif
    }

    private var tileSize: CGFloat {
        #if os(iOS)
        44
        #else
        36
        #endif
    }
}

#if os(iOS)
struct EmojiPreviewCard: View {
    let item: UiEmoji
    let categoryTitle: String

    var body: some View {
        VStack(spacing: 10) {
            NetworkImage(data: item.media, contentMode: .fit)
                .frame(width: 64, height: 64)

            VStack(spacing: 2) {
                Text(verbatim: item.shortcode)
                    .font(.caption.monospaced().weight(.medium))
                    .foregroundStyle(.primary)
                    .lineLimit(2)
                    .multilineTextAlignment(.center)

                if !categoryTitle.isEmpty {
                    Text(categoryTitle)
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
            }
        }
        .padding(.horizontal, 20)
        .padding(.vertical, 16)
        .frame(minWidth: 150)
    }
}
#endif

struct EmojiCategoryDock: View {
    let sections: [EmojiPickerSection]
    let activeSectionID: EmojiPickerSectionID?
    let showsDirectoryMenu: Bool
    let onSelectSection: (EmojiPickerSectionID) -> Void

    private var categorySections: [EmojiPickerSection] {
        sections.filter { $0.id != .recent }
    }

    private var usesHorizontalScroll: Bool {
        sections.count > (showsDirectoryMenu ? 6 : 7)
    }

    var body: some View {
        HStack(spacing: 4) {
            if usesHorizontalScroll {
                ScrollViewReader { proxy in
                    ScrollView(.horizontal, showsIndicators: false) {
                        LazyHStack(spacing: 2) {
                            dockIcons
                        }
                        .frame(height: 38)
                    }
                    .frame(height: 38)
                    .clipShape(Capsule())
                    .onChange(of: activeSectionID) { _, newValue in
                        guard let newValue else { return }
                        withAnimation(.easeInOut(duration: 0.2)) {
                            proxy.scrollTo(newValue, anchor: .center)
                        }
                    }
                }
            } else {
                HStack(spacing: 2) {
                    dockIcons
                }
                .frame(height: 38)
                .fixedSize(horizontal: true, vertical: false)
            }

            if showsDirectoryMenu {
                dockDivider
                directoryMenu
            }
        }
        .fixedSize(horizontal: false, vertical: true)
        .padding(.horizontal, 6)
        .padding(.vertical, 4)
        .modifier(EmojiDockCapsuleModifier())
        .padding(.horizontal, 12)
        .padding(.bottom, 8)
    }

    @ViewBuilder
    private var dockIcons: some View {
        if let recentSection = sections.first, recentSection.id == .recent {
            dockButton(id: .recent, label: recentSection.displayTitle) {
                Image(systemName: "clock")
                    .font(.subheadline.weight(.medium))
                    .foregroundStyle(
                        activeSectionID == .recent ? Color.accentColor : Color.secondary
                    )
            }
            .id(EmojiPickerSectionID.recent)

            if !categorySections.isEmpty {
                dockDivider
            }
        }

        ForEach(categorySections) { section in
            dockButton(id: section.id, label: section.displayTitle) {
                if let iconEmoji = section.dockIconEmoji {
                    EmojiThumbnailView(media: iconEmoji.media, displaySize: 22)
                        .opacity(activeSectionID == section.id ? 1.0 : 0.72)
                } else {
                    Text(String(section.displayTitle.prefix(1)))
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.secondary)
                }
            }
            .id(section.id)
        }
    }

    private var dockDivider: some View {
        Rectangle()
            .fill(Color.secondary.opacity(0.22))
            .frame(width: 0.75, height: 16)
            .padding(.horizontal, 2)
    }

    private func dockButton<Icon: View>(
        id: EmojiPickerSectionID,
        label: String,
        @ViewBuilder icon: () -> Icon
    ) -> some View {
        let isActive = activeSectionID == id
        return Button {
            onSelectSection(id)
        } label: {
            icon()
                .frame(width: 34, height: 34)
                .background(
                    Circle()
                        .fill(isActive ? Color.accentColor.opacity(0.18) : Color.clear)
                )
                .scaleEffect(isActive ? 1.06 : 1.0)
                .animation(.easeOut(duration: 0.16), value: isActive)
                .contentShape(Circle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel(Text(label))
        #if os(macOS)
        .help(label)
        #endif
    }

    private var directoryMenu: some View {
        Menu {
            ForEach(sections) { section in
                Button {
                    onSelectSection(section.id)
                } label: {
                    HStack {
                        Text(verbatim: "\(section.displayTitle) (\(section.items.count))")
                        if activeSectionID == section.id {
                            Image(systemName: "checkmark")
                        }
                    }
                }
            }
        } label: {
            Image(systemName: "list.bullet")
                .font(.subheadline.weight(.medium))
                .foregroundStyle(.secondary)
                .frame(width: 34, height: 34)
                .contentShape(Circle())
        }
        #if os(macOS)
        .menuStyle(.borderlessButton)
        .menuIndicator(.hidden)
        .fixedSize()
        #endif
        .accessibilityLabel(Text("emoji_categories", bundle: FlareAppleUILocalization.bundle))
    }
}

private struct EmojiSearchBarCapsuleModifier: ViewModifier {
    func body(content: Content) -> some View {
        #if os(iOS)
        content
            .backport
            .glassEffect(.regularInteractive, in: .capsule, fallbackBackground: .regularMaterial)
        #else
        content
            .background(Color.secondary.opacity(0.12), in: Capsule())
        #endif
    }
}

private struct EmojiDockCapsuleModifier: ViewModifier {
    func body(content: Content) -> some View {
        #if os(iOS)
        content
            .backport
            .glassEffect(.regularInteractive, in: .capsule, fallbackBackground: .regularMaterial)
        #else
        content
            .background(.regularMaterial, in: Capsule())
            .overlay {
                Capsule()
                    .strokeBorder(Color.secondary.opacity(0.22), lineWidth: 0.5)
            }
            .shadow(color: .black.opacity(0.12), radius: 8, y: 2)
        #endif
    }
}

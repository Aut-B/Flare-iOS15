import FlareAppleCore
import Foundation
import KotlinSharedUI
import SwiftUI

public enum TranslationBarFormatting {
    public nonisolated struct DisplayParts: Equatable, Sendable {
        public let prefix: String
        public let actionCue: String?
        public let accessibilityLabel: String
    }

    public static var showOriginalLabel: String {
        FlareAppleUILocalization.string(
            "translation_bar_show_original",
            fallback: "Show original"
        )
    }

    public static func label(for state: TranslationBarState) -> String {
        switch state.status {
        case .idle:
            FlareAppleUILocalization.string(
                "translation_bar_show",
                fallback: "Show translation"
            )
        case .translating:
            FlareAppleUILocalization.string(
                "translation_bar_translating",
                fallback: "Translating…"
            )
        case .translated:
            if let name = state.sourceLanguageDisplayName?.trimmingCharacters(in: .whitespacesAndNewlines),
               !name.isEmpty {
                FlareAppleUILocalization.string(
                    "translation_bar_translated_from",
                    fallback: "Translated from %@",
                    arguments: [name]
                )
            } else {
                FlareAppleUILocalization.string(
                    "translation_bar_translated_fallback",
                    fallback: "Translated"
                )
            }
        case .failed:
            FlareAppleUILocalization.string(
                "translation_bar_failed_retry",
                fallback: "Translation failed, tap to retry"
            )
        }
    }

    public static func displayParts(for state: TranslationBarState) -> DisplayParts {
        let prefix = label(for: state)
        if state.status == .translated {
            let cue = showOriginalLabel
            return DisplayParts(
                prefix: prefix,
                actionCue: cue,
                accessibilityLabel: "\(prefix) · \(cue)"
            )
        }
        return DisplayParts(
            prefix: prefix,
            actionCue: nil,
            accessibilityLabel: prefix
        )
    }

    public static func accessibilityLabel(for state: TranslationBarState) -> String {
        displayParts(for: state).accessibilityLabel
    }
}

private struct TranslationBarPressStyle: ButtonStyle {
    let isHovered: Bool

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .padding(.vertical, 2)
            #if os(macOS)
            .background {
                RoundedRectangle(cornerRadius: 6, style: .continuous)
                    .fill(
                        configuration.isPressed
                            ? Color.primary.opacity(0.09)
                            : (isHovered ? Color.primary.opacity(0.06) : .clear)
                    )
                    .padding(.horizontal, -6)
            }
            .animation(.easeOut(duration: 0.14), value: isHovered)
            #else
            .opacity(configuration.isPressed ? 0.55 : 1.0)
            .animation(.easeOut(duration: 0.12), value: configuration.isPressed)
            #endif
    }
}

private struct TranslationBarInteractiveButton<Label: View>: View {
    let action: () -> Void
    let accessibilityLabel: String
    @ViewBuilder let label: (_ isHovered: Bool) -> Label
    @State private var isHovered = false

    var body: some View {
        let button = Button(action: action) {
            label(isHovered)
                .font(.caption)
                .lineLimit(1)
                .contentShape(Rectangle())
        }
        .buttonStyle(TranslationBarPressStyle(isHovered: isHovered))
        .accessibilityLabel(Text(verbatim: accessibilityLabel))

        #if os(macOS)
        if #available(macOS 15.0, *) {
            button
                .onHover { hovering in
                    isHovered = hovering
                }
                .pointerStyle(.link)
        } else {
            button
                .onHover { hovering in
                    isHovered = hovering
                }
        }
        #else
        button
        #endif
    }
}

public struct TranslationBarView: View {
    @Environment(\.openURL) private var openURL
    @ScaledMetric(relativeTo: .caption) private var iconSize: CGFloat = 13
    private let state: TranslationBarState
    private let onTap: (() -> Void)?

    public init(state: TranslationBarState, onTap: (() -> Void)? = nil) {
        self.state = state
        self.onTap = onTap
    }

    public var body: some View {
        let parts = TranslationBarFormatting.displayParts(for: state)

        Group {
            switch state.status {
            case .idle:
                TranslationBarInteractiveButton(
                    action: performTap,
                    accessibilityLabel: parts.accessibilityLabel
                ) { isHovered in
                    HStack(spacing: 5) {
                        TranslationBarIcon(.translate, size: iconSize)
                        Text(verbatim: parts.prefix)
                    }
                    .foregroundStyle(isHovered ? Color.accentColor : Color.accentColor.opacity(0.85))
                }

            case .translated:
                TranslationBarInteractiveButton(
                    action: performTap,
                    accessibilityLabel: parts.accessibilityLabel
                ) { isHovered in
                    let cueColor = isHovered ? Color.accentColor : Color.accentColor.opacity(0.85)
                    HStack(spacing: 5) {
                        TranslationBarIcon(.translate, size: iconSize)
                            .foregroundStyle(.secondary)
                        if let cue = parts.actionCue {
                            (
                                Text(verbatim: parts.prefix)
                                    .foregroundStyle(.secondary)
                                + Text(verbatim: " · ")
                                    .foregroundStyle(.secondary.opacity(0.5))
                                + Text(verbatim: cue)
                                    .foregroundStyle(cueColor)
                            )
                        } else {
                            Text(verbatim: parts.prefix)
                                .foregroundStyle(.secondary)
                        }
                    }
                }

            case .translating:
                HStack(spacing: 5) {
                    ProgressView()
                        .controlSize(.mini)
                        .frame(width: iconSize, height: iconSize)
                        .accessibilityHidden(true)
                    Text(verbatim: parts.prefix)
                }
                .font(.caption)
                .lineLimit(1)
                .foregroundStyle(.secondary)
                .padding(.vertical, 2)
                .accessibilityElement(children: .combine)
                .accessibilityAddTraits(.isStaticText)
                .accessibilityRemoveTraits(.isButton)
                .disabled(true)
                .overlay {
                    Color.clear
                        .contentShape(Rectangle())
                        .onTapGesture {}
                        .accessibilityHidden(true)
                }

            case .failed:
                TranslationBarInteractiveButton(
                    action: performTap,
                    accessibilityLabel: parts.accessibilityLabel
                ) { isHovered in
                    HStack(spacing: 5) {
                        TranslationBarIcon(.warning, size: iconSize)
                        Text(verbatim: parts.prefix)
                    }
                    .foregroundStyle(isHovered ? Color.red : Color.red.opacity(0.9))
                }
            }
        }
        .animation(.easeInOut(duration: 0.16), value: state.status)
    }

    private func performTap() {
        if let onTap {
            onTap()
        } else {
            ClickContextKt.onClicked(state.clickEvent)(
                ClickContext(launcher: AppleUriLauncher(openUrl: openURL))
            )
        }
    }
}

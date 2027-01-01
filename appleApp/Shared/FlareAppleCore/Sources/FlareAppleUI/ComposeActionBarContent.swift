import FlareAppleCore
@preconcurrency import KotlinSharedUI
import SwiftUI
import NavigationBackport
import SwiftUIBackports

public enum ComposeActionBarStyle {
    case inline
    case floatingGlass
}

public struct ComposeActionBarContent<MediaControl: View>: View {
    private let isPollEnabled: Bool
    private let isContentWarningEnabled: Bool
    private let showMediaControl: Bool
    private let isMediaEnabled: Bool
    private let showPollControl: Bool
    private let isPollActionEnabled: Bool
    private let canUseContentWarning: Bool
    private let visibility: UiTimelineV2.PostVisibility?
    private let allVisibilities: [UiTimelineV2.PostVisibility]
    private let replyRestriction: ComposeReplyRestriction?
    private let emojiState: UiState<EmojiData>
    private let isEmojiPresented: Binding<Bool>
    private let languageCodes: [String]
    private let selectedLanguages: Binding<[String]>
    private let maxLanguageSelectionCount: Int
    private let remainingTextLength: Int?
    private let maxTextLength: Int?
    private let style: ComposeActionBarStyle
    private let onTogglePoll: () -> Void
    private let onToggleContentWarning: () -> Void
    private let onSelectVisibility: (UiTimelineV2.PostVisibility) -> Void
    private let onSelectReplyRestriction: (ComposeReplyRestriction) -> Void
    private let onSelectEmoji: (UiEmoji) -> Void
    private let mediaControl: () -> MediaControl

    public init(
        isPollEnabled: Bool,
        isContentWarningEnabled: Bool = false,
        showMediaControl: Bool = true,
        isMediaEnabled: Bool = true,
        showPollControl: Bool,
        isPollActionEnabled: Bool,
        canUseContentWarning: Bool,
        visibility: UiTimelineV2.PostVisibility?,
        allVisibilities: [UiTimelineV2.PostVisibility],
        replyRestriction: ComposeReplyRestriction?,
        emojiState: UiState<EmojiData>,
        isEmojiPresented: Binding<Bool>,
        languageCodes: [String],
        selectedLanguages: Binding<[String]>,
        maxLanguageSelectionCount: Int,
        remainingTextLength: Int?,
        maxTextLength: Int? = nil,
        style: ComposeActionBarStyle = .inline,
        onTogglePoll: @escaping () -> Void,
        onToggleContentWarning: @escaping () -> Void,
        onSelectVisibility: @escaping (UiTimelineV2.PostVisibility) -> Void,
        onSelectReplyRestriction: @escaping (ComposeReplyRestriction) -> Void,
        onSelectEmoji: @escaping (UiEmoji) -> Void,
        @ViewBuilder mediaControl: @escaping () -> MediaControl
    ) {
        self.isPollEnabled = isPollEnabled
        self.isContentWarningEnabled = isContentWarningEnabled
        self.showMediaControl = showMediaControl
        self.isMediaEnabled = isMediaEnabled
        self.showPollControl = showPollControl
        self.isPollActionEnabled = isPollActionEnabled
        self.canUseContentWarning = canUseContentWarning
        self.visibility = visibility
        self.allVisibilities = allVisibilities
        self.replyRestriction = replyRestriction
        self.emojiState = emojiState
        self.isEmojiPresented = isEmojiPresented
        self.languageCodes = languageCodes
        self.selectedLanguages = selectedLanguages
        self.maxLanguageSelectionCount = maxLanguageSelectionCount
        self.remainingTextLength = remainingTextLength
        self.maxTextLength = maxTextLength
        self.style = style
        self.onTogglePoll = onTogglePoll
        self.onToggleContentWarning = onToggleContentWarning
        self.onSelectVisibility = onSelectVisibility
        self.onSelectReplyRestriction = onSelectReplyRestriction
        self.onSelectEmoji = onSelectEmoji
        self.mediaControl = mediaControl
    }

    public var body: some View {
        switch style {
        case .inline:
            inlineBody
        case .floatingGlass:
            floatingGlassBody
        }
    }

    private var inlineBody: some View {
        HStack(spacing: 12) {
            ScrollView(.horizontal, showsIndicators: false) {
                toolsRow
            }

            Spacer(minLength: 4)

            if let remainingTextLength {
                ComposeCharacterCounter(
                    remaining: remainingTextLength,
                    maxLength: maxTextLength
                )
            }
        }
    }

    private var floatingGlassBody: some View {
        HStack(spacing: 8) {
            floatingTools
                .padding(.horizontal, 6)
                .padding(.vertical, 4)
                .fixedSize(horizontal: false, vertical: true)
                .modifier(ComposeFloatingGlassCapsuleModifier(interactive: true))

            Spacer(minLength: 4)

            if let remainingTextLength {
                ComposeCharacterCounter(
                    remaining: remainingTextLength,
                    maxLength: maxTextLength
                )
                .padding(.horizontal, 12)
                .frame(minWidth: 46, minHeight: 46)
                .fixedSize(horizontal: true, vertical: true)
                .modifier(ComposeFloatingGlassCapsuleModifier(interactive: false))
            }
        }
        .backport
        .glassEffectContainer()
    }

    @ViewBuilder
    private var floatingTools: some View {
        if #available(iOS 16.0, macOS 13.0, *) {
            ViewThatFits(in: .horizontal) {
                toolsRow
                    .frame(height: 38)
                    .fixedSize(horizontal: true, vertical: false)

                ScrollView(.horizontal, showsIndicators: false) {
                    toolsRow
                        .frame(height: 38)
                }
                .frame(height: 38)
                .clipShape(Capsule())
            }
        } else {
            ScrollView(.horizontal, showsIndicators: false) {
                toolsRow
                    .frame(height: 38)
            }
            .frame(height: 38)
            .clipShape(Capsule())
        }
    }

    private var iconTargetSize: CGFloat {
        style == .floatingGlass ? 36 : 30
    }

    private var iconFont: Font {
        style == .floatingGlass
            ? .system(size: 17, weight: .medium)
            : .system(size: 16, weight: .medium)
    }

    private var toolsRow: some View {
        HStack(spacing: style == .floatingGlass ? 2 : 8) {
            if showMediaControl {
                mediaControl()
                    .disabled(!isMediaEnabled)
                    .frame(minWidth: iconTargetSize, minHeight: iconTargetSize)
                    .contentShape(Circle())
                    .transaction { $0.animation = nil }
            }

            if showPollControl {
                Button(action: onTogglePoll) {
                    Label {
                        Text("compose_poll_type", bundle: FlareAppleUILocalization.bundle)
                    } icon: {
                        Image(systemName: isPollEnabled ? "chart.bar.fill" : "chart.bar")
                            .foregroundStyle(
                                isPollEnabled
                                    ? Color.accentColor
                                    : (isPollActionEnabled ? Color.primary : Color.primary.opacity(0.35))
                            )
                    }
                    .frame(width: iconTargetSize, height: iconTargetSize)
                    .contentShape(Circle())
                }
                .disabled(!isPollActionEnabled)
                .transaction { $0.animation = nil }
                .accessibilityAddTraits(isPollEnabled ? .isSelected : [])
                .accessibilityLabel(
                    Text(
                        isPollEnabled ? "compose_disable_poll" : "compose_enable_poll",
                        bundle: FlareAppleUILocalization.bundle
                    )
                )
            }

            if let visibility, !allVisibilities.isEmpty {
                ComposeVisibilityMenu(
                    visibility: visibility,
                    allVisibilities: allVisibilities,
                    targetSize: iconTargetSize,
                    onSelect: onSelectVisibility
                )
                .transaction { $0.animation = nil }
            }

            if let replyRestriction {
                replyRestrictionMenu(replyRestriction)
                    .transaction { $0.animation = nil }
            }

            if canUseContentWarning {
                Button(action: onToggleContentWarning) {
                    Label {
                        Text("compose_cw_placeholder", bundle: FlareAppleUILocalization.bundle)
                    } icon: {
                        Image(systemName: isContentWarningEnabled ? "exclamationmark.triangle.fill" : "exclamationmark.triangle")
                            .foregroundStyle(isContentWarningEnabled ? Color.orange : Color.primary)
                    }
                    .frame(width: iconTargetSize, height: iconTargetSize)
                    .contentShape(Circle())
                }
                .transaction { $0.animation = nil }
                .accessibilityAddTraits(isContentWarningEnabled ? .isSelected : [])
            }

            ComposeEmojiButton(
                emojiState: emojiState,
                isPresented: isEmojiPresented,
                targetSize: iconTargetSize,
                onSelect: onSelectEmoji
            )

            ComposeLanguageMenu(
                languageCodes: languageCodes,
                selectedLanguages: selectedLanguages,
                maxLanguageSelectionCount: maxLanguageSelectionCount,
                targetHeight: iconTargetSize
            )
            .transaction { $0.animation = nil }
        }
        .font(iconFont)
        .foregroundStyle(.primary)
        .buttonStyle(.plain)
        .labelStyle(.iconOnly)
    }

    private func replyRestrictionMenu(_ restriction: ComposeReplyRestriction) -> some View {
        let title = Text("compose_x_reply_restriction", bundle: FlareAppleUILocalization.bundle)
        let selection = Binding(get: { restriction }, set: { onSelectReplyRestriction($0) })

        return Menu {
            Button {} label: {
                title
            }
            .disabled(true)

            Divider()

            Picker(selection: selection) {
                ForEach([ComposeReplyRestriction.everyone, .following, .mentioned, .verified], id: \.self) { option in
                    Label {
                        Text(verbatim: option.localizedLabel)
                    } icon: {
                        Image(systemName: option.sfSymbolName)
                    }
                    .tag(option)
                }
            } label: {
                title
            }
            .labelsHidden()
            .pickerStyle(.inline)
        } label: {
            Image(systemName: restriction.sfSymbolName)
                .frame(width: iconTargetSize, height: iconTargetSize)
                .contentShape(Circle())
        }
        .flareComposeMenuOrderFixed()
        .accessibilityLabel(title)
        .accessibilityValue(Text(verbatim: restriction.localizedLabel))
    }
}

public struct ComposeCharacterCounter: View {
    private let remaining: Int
    private let maxLength: Int?

    public init(remaining: Int, maxLength: Int? = nil) {
        self.remaining = remaining
        self.maxLength = maxLength
    }

    private var progress: CGFloat {
        guard let maxLength, maxLength > 0 else { return 0 }
        let used = maxLength - remaining
        return min(max(CGFloat(used) / CGFloat(maxLength), 0), 1)
    }

    private enum CounterState {
        case normal
        case warning
        case exceeded

        var ringColor: Color {
            switch self {
            case .normal: .accentColor
            case .warning: .orange
            case .exceeded: .red
            }
        }

        var textColor: Color {
            switch self {
            case .normal: .secondary
            case .warning: .orange
            case .exceeded: .red
            }
        }

        var fontWeight: Font.Weight {
            self == .normal ? .medium : .semibold
        }
    }

    private var counterState: CounterState {
        if remaining < 0 {
            return .exceeded
        } else if remaining <= 20 {
            return .warning
        }
        return .normal
    }

    public var body: some View {
        HStack(spacing: 6) {
            if let maxLength, maxLength > 0 {
                ZStack {
                    Circle()
                        .stroke(Color.primary.opacity(0.14), lineWidth: 2)
                    Circle()
                        .trim(from: 0, to: progress)
                        .stroke(
                            counterState.ringColor,
                            style: StrokeStyle(lineWidth: 2, lineCap: .round)
                        )
                        .rotationEffect(.degrees(-90))
                }
                .frame(width: 17, height: 17)
                .animation(.easeOut(duration: 0.15), value: progress)
                .accessibilityHidden(true)
            }

            Text("\(remaining)")
                .font(.caption.weight(counterState.fontWeight))
                .foregroundStyle(counterState.textColor)
                .monospacedDigit()
        }
        .accessibilityElement(children: .combine)
        .accessibilityLabel(Text(verbatim: "\(remaining)"))
    }
}

public struct ComposeVisibilityMenu: View {
    private let visibility: UiTimelineV2.PostVisibility
    private let allVisibilities: [UiTimelineV2.PostVisibility]
    private let targetSize: CGFloat
    private let onSelect: (UiTimelineV2.PostVisibility) -> Void

    public init(
        visibility: UiTimelineV2.PostVisibility,
        allVisibilities: [UiTimelineV2.PostVisibility],
        targetSize: CGFloat = 34,
        onSelect: @escaping (UiTimelineV2.PostVisibility) -> Void
    ) {
        self.visibility = visibility
        self.allVisibilities = allVisibilities
        self.targetSize = targetSize
        self.onSelect = onSelect
    }

    public var body: some View {
        Menu {
            ForEach(allVisibilities, id: \.self) { option in
                Button {
                    onSelect(option)
                } label: {
                    Label {
                        Text(
                            LocalizedStringKey(option.composeTitleKey),
                            bundle: FlareAppleUILocalization.bundle
                        )
                    } icon: {
                        Image(systemName: option.composeSymbolName)
                    }
                    Text(
                        LocalizedStringKey(option.composeDescriptionKey),
                        bundle: FlareAppleUILocalization.bundle
                    )
                }
            }
        } label: {
            Image(systemName: visibility.composeSymbolName)
                .frame(width: targetSize, height: targetSize)
                .contentShape(Circle())
        }
        .flareComposeMenuOrderFixed()
        .accessibilityLabel(
            Text(
                LocalizedStringKey(visibility.composeAccessibilityTitleKey),
                bundle: FlareAppleUILocalization.bundle
            )
        )
    }
}

public struct ComposeEmojiButton: View {
    private let emojiState: UiState<EmojiData>
    private let isPresented: Binding<Bool>
    private let targetSize: CGFloat
    private let onSelect: (UiEmoji) -> Void

    public init(
        emojiState: UiState<EmojiData>,
        isPresented: Binding<Bool>,
        targetSize: CGFloat = 34,
        onSelect: @escaping (UiEmoji) -> Void
    ) {
        self.emojiState = emojiState
        self.isPresented = isPresented
        self.targetSize = targetSize
        self.onSelect = onSelect
    }

    public var body: some View {
        StateView(state: emojiState) { emojis in
            Button {
                isPresented.wrappedValue = true
            } label: {
                Label {
                    Text(verbatim: "Emoji")
                } icon: {
                    Image(systemName: "face.smiling")
                        .foregroundStyle(isPresented.wrappedValue ? Color.accentColor : Color.primary)
                        .transaction { $0.animation = nil }
                }
                .frame(width: targetSize, height: targetSize)
                .contentShape(Circle())
            }
            .popover(isPresented: isPresented, arrowEdge: .bottom) {
                EmojiPopup(
                    data: emojis,
                    dismissAction: .done {
                        isPresented.wrappedValue = false
                    },
                    onItemClicked: onSelect
                )
                #if os(iOS)
                .frame(idealWidth: 360, idealHeight: 440)
                .flareComposeEmojiPresentationDetents()
                .flarePresentationDragIndicatorVisible()
                .flarePresentationContentInteractionResizes()
                #elseif os(macOS)
                .frame(width: 380, height: 380)
                #endif
            }
        }
    }
}

private struct ComposeLanguageMenu: View {
    let languageCodes: [String]
    let selectedLanguages: Binding<[String]>
    let maxLanguageSelectionCount: Int
    let targetHeight: CGFloat

    var body: some View {
        if !languageCodes.isEmpty {
            Menu {
                ForEach(languageCodes, id: \.self) { code in
                    Button {
                        toggle(code)
                    } label: {
                        HStack {
                            Text(Locale.current.localizedString(forLanguageCode: code) ?? code)
                            if selectedLanguages.wrappedValue.contains(code) {
                                Image(systemName: "checkmark")
                            }
                        }
                    }
                }
            } label: {
                Group {
                    if let first = selectedLanguages.wrappedValue.first,
                       selectedLanguages.wrappedValue.count == 1 {
                        Text(first.uppercased())
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(.secondary)
                            .padding(.horizontal, 8)
                            .padding(.vertical, 4)
                            .background(Color.primary.opacity(0.08), in: Capsule())
                    } else {
                        Image(systemName: "globe")
                            .foregroundStyle(.secondary)
                            .frame(width: targetHeight, height: targetHeight)
                    }
                }
                .frame(minHeight: targetHeight)
                .padding(.horizontal, 2)
                .contentShape(Capsule())
            }
            .flareComposeMenuOrderFixed()
            .accessibilityLabel(Text("compose_language", bundle: FlareAppleUILocalization.bundle))
            .accessibilityValue(
                Text(
                    selectedLanguages.wrappedValue
                        .compactMap { Locale.current.localizedString(forLanguageCode: $0) }
                        .joined(separator: ", ")
                )
            )
        }
    }

    private func toggle(_ code: String) {
        if maxLanguageSelectionCount > 1 {
            if selectedLanguages.wrappedValue.contains(code) {
                if selectedLanguages.wrappedValue.count > 1 {
                    selectedLanguages.wrappedValue.removeAll { $0 == code }
                }
            } else if selectedLanguages.wrappedValue.count < maxLanguageSelectionCount {
                selectedLanguages.wrappedValue.append(code)
            }
        } else {
            selectedLanguages.wrappedValue = [code]
        }
    }
}

private extension View {
    @ViewBuilder
    func flareComposeMenuOrderFixed() -> some View {
        if #available(iOS 16.0, macOS 13.0, *) {
            self.menuOrder(.fixed)
        } else {
            self
        }
    }

    #if os(iOS)
    @ViewBuilder
    func flareComposeEmojiPresentationDetents() -> some View {
        if #available(iOS 16.0, *) {
            self.presentationDetents([.medium, .large])
        } else {
            self
        }
    }
    #endif
}

private struct ComposeFloatingGlassCapsuleModifier: ViewModifier {
    let interactive: Bool

    func body(content: Content) -> some View {
        #if os(iOS)
        content
            .backport
            .glassEffect(
                interactive ? .regularInteractive : .regular,
                in: .capsule,
                fallbackBackground: .regularMaterial
            )
        #else
        content
            .background(.regularMaterial, in: Capsule())
            .overlay {
                Capsule()
                    .strokeBorder(Color.secondary.opacity(0.22), lineWidth: 0.5)
            }
        #endif
    }
}

private extension ComposeReplyRestriction {
    var sfSymbolName: String {
        switch self {
        case .everyone: "globe"
        case .following: "person.2"
        case .mentioned: "at"
        case .verified: "checkmark.seal"
        }
    }

    var localizedLabel: String {
        switch self {
        case .everyone:
            String(localized: "compose_x_reply_everyone", defaultValue: "Everyone", bundle: FlareAppleUILocalization.bundle)
        case .following:
            String(localized: "compose_x_reply_following", defaultValue: "Accounts you follow", bundle: FlareAppleUILocalization.bundle)
        case .mentioned:
            String(localized: "compose_x_reply_mentioned", defaultValue: "Only mentioned accounts", bundle: FlareAppleUILocalization.bundle)
        case .verified:
            String(localized: "compose_x_reply_verified", defaultValue: "Verified accounts", bundle: FlareAppleUILocalization.bundle)
        }
    }
}

private extension UiTimelineV2.PostVisibility {
    var composeSymbolName: String {
        switch self {
        case .public:
            "globe"
        case .home:
            "lock.open"
        case .followers:
            "lock"
        case .specified:
            "at"
        case .channel:
            "tv"
        case .friends:
            "heart"
        case .selfOnly:
            "lock.fill"
        }
    }

    var composeTitleKey: String {
        switch self {
        case .public:
            "status_visibility_public"
        case .home:
            "home_tab_home_title"
        case .followers:
            "status_visibility_fans"
        case .specified:
            "status_visibility_specified"
        case .friends:
            "visibility_friends"
        case .selfOnly:
            "visibility_self"
        case .channel:
            "status_visibility_public"
        }
    }

    var composeAccessibilityTitleKey: String {
        switch self {
        case .home:
            "status_visibility_unlisted"
        case .channel:
            "channel_title"
        default:
            composeTitleKey
        }
    }

    var composeDescriptionKey: String {
        switch self {
        case .public:
            "status_visibility_public_description"
        case .home:
            "status_visibility_home_description"
        case .followers:
            "status_visibility_fans_description"
        case .specified:
            "status_visibility_specified_description"
        case .friends:
            "visibility_friends_description"
        case .selfOnly:
            "visibility_self_description"
        case .channel:
            "status_visibility_public_description"
        }
    }
}

import Combine
import FlareAppleCore
@preconcurrency import KotlinSharedUI
import SwiftUI
#if os(iOS)
import UIKit
#endif

// iOS 15 回退：同 ComposeContentViewModel，读取点在惰性闭包里，改用 ObservableObject。
public final class ComposePollViewModel: ObservableObject {
    public static let minimumChoiceCount = 2
    public static let defaultMaxChoiceCount = 4

    @Published public var enabled = false
    @Published public var pollType = ComposePollType.single
    @Published public var choices: [ComposePollChoice] = [ComposePollChoice(), ComposePollChoice()]
    @Published public var expired = ComposePollExpiration.minutes5
    public let allExpirations = ComposePollExpiration.allCases

    public init() {}

    public func toggleEnabled() {
        if enabled {
            reset()
        } else {
            enabled = true
        }
    }

    public func reset() {
        enabled = false
        pollType = .single
        choices = [ComposePollChoice(), ComposePollChoice()]
        expired = .minutes5
    }

    public func add(maxChoices: Int = ComposePollViewModel.defaultMaxChoiceCount) {
        if canAdd(maxChoices: maxChoices) {
            choices.append(ComposePollChoice())
        }
    }

    public func canAdd(maxChoices: Int = ComposePollViewModel.defaultMaxChoiceCount) -> Bool {
        choices.count < Self.sanitizedMaxChoices(maxChoices)
    }

    public func remove(choice: ComposePollChoice) {
        if choices.count > Self.minimumChoiceCount {
            choices.removeAll { value in
                value.id == choice.id
            }
        }
    }

    public func apply(poll: ComposeData.Poll?) {
        guard let poll else {
            reset()
            return
        }

        enabled = true
        pollType = poll.multiple ? .multiple : .single
        expired = ComposePollExpiration(milliseconds: poll.expiredAfter) ?? .minutes5
        choices = poll.options.map(ComposePollChoice.init)
        while choices.count < Self.minimumChoiceCount {
            choices.append(ComposePollChoice())
        }
    }

    public func canSend(config: ComposeConfig.Poll?, hasMedia: Bool) -> Bool {
        guard enabled else { return true }
        guard let config, !hasMedia || config.allowsMedia else { return false }
        return config.canPublishOptions(options: choices.map(\.text))
    }

    public func makeComposePoll(allowsMultiple: Bool) -> ComposeData.Poll? {
        guard enabled else { return nil }
        return ComposeData.Poll(
            options: choices.map(\.text),
            expiredAfter: expired.inWholeMilliseconds,
            multiple: allowsMultiple && pollType == .multiple
        )
    }

    private static func sanitizedMaxChoices(_ maxChoices: Int) -> Int {
        max(Self.minimumChoiceCount, maxChoices)
    }
}

public final class ComposePollChoice: Identifiable, ObservableObject {
    public let id = UUID()
    @Published public var text = ""

    public init(text: String = "") {
        self.text = text
    }
}

public enum ComposePollType: Hashable {
    case single
    case multiple
}

public enum ComposePollExpiration: String, CaseIterable, Hashable, Identifiable {
    case minutes5
    case minutes30
    case hours1
    case hours6
    case hours12
    case days1
    case days3
    case days7

    public init?(milliseconds: Int64) {
        switch milliseconds {
        case 5 * 60 * 1000:
            self = .minutes5
        case 30 * 60 * 1000:
            self = .minutes30
        case 1 * 60 * 60 * 1000:
            self = .hours1
        case 6 * 60 * 60 * 1000:
            self = .hours6
        case 12 * 60 * 60 * 1000:
            self = .hours12
        case 24 * 60 * 60 * 1000:
            self = .days1
        case 3 * 24 * 60 * 60 * 1000:
            self = .days3
        case 7 * 24 * 60 * 60 * 1000:
            self = .days7
        default:
            return nil
        }
    }

    public var id: String { rawValue }

    public var titleKey: LocalizedStringKey {
        switch self {
        case .minutes5:
            "compose_poll_expiration_5_minutes"
        case .minutes30:
            "compose_poll_expiration_30_minutes"
        case .hours1:
            "compose_poll_expiration_1_hour"
        case .hours6:
            "compose_poll_expiration_6_hours"
        case .hours12:
            "compose_poll_expiration_12_hours"
        case .days1:
            "compose_poll_expiration_1_day"
        case .days3:
            "compose_poll_expiration_3_days"
        case .days7:
            "compose_poll_expiration_7_days"
        }
    }

    public var inWholeMilliseconds: Int64 {
        switch self {
        case .minutes5:
            5 * 60 * 1000
        case .minutes30:
            30 * 60 * 1000
        case .hours1:
            1 * 60 * 60 * 1000
        case .hours6:
            6 * 60 * 60 * 1000
        case .hours12:
            12 * 60 * 60 * 1000
        case .days1:
            24 * 60 * 60 * 1000
        case .days3:
            3 * 24 * 60 * 60 * 1000
        case .days7:
            7 * 24 * 60 * 60 * 1000
        }
    }
}

public struct ComposePollSection: View {
    @ObservedObject private var viewModel: ComposePollViewModel
    private let config: ComposeConfig.Poll?
    private let maxChoices: Int
    private let autoFocusFirstChoice: Bool
    private let onDidAutoFocusFirstChoice: (() -> Void)?
    private let onReturnToContent: (() -> Void)?
    #if os(iOS)
    @State private var focusRegistry = PollChoiceFocusRegistry()
    #else
    @FocusState private var focusedChoiceID: UUID?
    @State private var pendingFocusChoiceID: UUID?
    #endif

    public init(
        viewModel: ComposePollViewModel,
        config: ComposeConfig.Poll?,
        autoFocusFirstChoice: Bool = false,
        onDidAutoFocusFirstChoice: (() -> Void)? = nil,
        onReturnToContent: (() -> Void)? = nil
    ) {
        self.viewModel = viewModel
        self.config = config
        self.maxChoices = config.map { Int($0.maxOptions) } ?? ComposePollViewModel.defaultMaxChoiceCount
        self.autoFocusFirstChoice = autoFocusFirstChoice
        self.onDidAutoFocusFirstChoice = onDidAutoFocusFirstChoice
        self.onReturnToContent = onReturnToContent
    }

    public var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            if config?.allowsMultiple == true {
                Picker(selection: $viewModel.pollType) {
                    Text("compose_poll_type_single", bundle: FlareAppleUILocalization.bundle)
                        .tag(ComposePollType.single)
                    Text("compose_poll_type_multiple", bundle: FlareAppleUILocalization.bundle)
                        .tag(ComposePollType.multiple)
                } label: {
                    Text("compose_poll_type", bundle: FlareAppleUILocalization.bundle)
                }
                .pickerStyle(.segmented)
            }

            if config == nil {
                Text("compose_poll_unsupported_accounts", bundle: FlareAppleUILocalization.bundle)
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }

            VStack(spacing: 0) {
                ForEach(Array(viewModel.choices.enumerated()), id: \.element.id) { index, choice in
                    pollChoiceRow(index: index, choice: choice)

                    if index < viewModel.choices.count - 1 {
                        Divider()
                            .padding(.leading, 12)
                    }
                }
            }
            .background(
                Color.flareSystemBackground,
                in: RoundedRectangle(cornerRadius: 12, style: .continuous)
            )
            .overlay {
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .strokeBorder(Color.flareSeparator.opacity(0.28), lineWidth: 0.5)
            }

            HStack(spacing: 8) {
                if viewModel.canAdd(maxChoices: maxChoices) {
                    Button {
                        addChoiceAndFocus()
                    } label: {
                        Label {
                            Text("compose_add_poll_option", bundle: FlareAppleUILocalization.bundle)
                        } icon: {
                            Image(systemName: "plus.circle.fill")
                        }
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(Color.accentColor)
                    }
                    .buttonStyle(.plain)
                }

                Spacer(minLength: 8)

                Menu {
                    ForEach(viewModel.allExpirations) { expiration in
                        Button {
                            viewModel.expired = expiration
                        } label: {
                            HStack {
                                Text(expiration.titleKey, bundle: FlareAppleUILocalization.bundle)
                                if viewModel.expired == expiration {
                                    Image(systemName: "checkmark")
                                }
                            }
                        }
                    }
                } label: {
                    HStack(spacing: 5) {
                        Image(systemName: "clock")
                            .font(.caption.weight(.medium))
                            .foregroundStyle(.secondary)
                        Text(viewModel.expired.titleKey, bundle: FlareAppleUILocalization.bundle)
                            .font(.caption.weight(.medium))
                            .foregroundStyle(.primary)
                        Image(systemName: "chevron.up.chevron.down")
                            .font(.system(size: 9, weight: .semibold))
                            .foregroundStyle(.tertiary)
                    }
                    .padding(.horizontal, 10)
                    .padding(.vertical, 6)
                    .background(Color.flareSystemBackground, in: Capsule())
                    .overlay {
                        Capsule()
                            .strokeBorder(Color.flareSeparator.opacity(0.35), lineWidth: 0.5)
                    }
                }
                .modifier(ComposePollMenuOrderModifier())
                .accessibilityLabel(Text("compose_poll_expiration", bundle: FlareAppleUILocalization.bundle))
                .accessibilityValue(Text(viewModel.expired.titleKey, bundle: FlareAppleUILocalization.bundle))
            }
        }
        .padding(12)
        .background(
            Color.flareSecondarySystemBackground,
            in: RoundedRectangle(cornerRadius: 16, style: .continuous)
        )
        .overlay {
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .strokeBorder(Color.flareSeparator.opacity(0.3), lineWidth: 0.5)
        }
        .backportOnChange(of: autoFocusFirstChoice, initial: true) { _, shouldFocus in
            guard shouldFocus, let firstID = viewModel.choices.first?.id else { return }
            #if os(iOS)
            focusRegistry.focusOrQueue(firstID)
            onDidAutoFocusFirstChoice?()
            #else
            DispatchQueue.main.async {
                guard viewModel.enabled else { return }
                focusedChoiceID = firstID
                onDidAutoFocusFirstChoice?()
            }
            #endif
        }
    }

    private func pollChoiceRow(index: Int, choice: ComposePollChoice) -> some View {
        let textBinding = Binding(
            get: { choice.text },
            set: { newValue in
                choice.text = newValue
                viewModel.objectWillChange.send()
            }
        )
        let maxOptionLength = config?.maxOptionLength.map { Int(truncating: $0) }
        let trimmedScalarCount = choice.text.trimmingCharacters(in: .whitespacesAndNewlines).unicodeScalars.count
        let remainingOptionChars = maxOptionLength.map { $0 - trimmedScalarCount }
        let isLastChoice = index == viewModel.choices.count - 1
        let canAdvanceInPoll = !isLastChoice || viewModel.canAdd(maxChoices: maxChoices)

        return HStack(spacing: 8) {
            #if os(iOS)
            ComposeSingleLineTextField(
                text: textBinding,
                placeholder: String(
                    localized: "compose_poll_choice_placeholder",
                    bundle: FlareAppleUILocalization.bundle
                ),
                textStyle: .body,
                returnKeyType: canAdvanceInPoll ? .next : .default,
                onBind: { field in
                    focusRegistry.register(id: choice.id, field: field)
                },
                onUnbind: { field in
                    focusRegistry.unregister(id: choice.id, field: field)
                },
                onSubmit: {
                    handleChoiceSubmit(for: choice.id)
                }
            )
            #else
            TextField(text: textBinding) {
                Text("compose_poll_choice_placeholder", bundle: FlareAppleUILocalization.bundle)
            }
            .textFieldStyle(.plain)
            .font(.body)
            .focused($focusedChoiceID, equals: choice.id)
            .submitLabel(canAdvanceInPoll ? .next : .return)
            .onSubmit {
                handleChoiceSubmit(for: choice.id)
            }
            .onAppear {
                if pendingFocusChoiceID == choice.id {
                    pendingFocusChoiceID = nil
                    DispatchQueue.main.async {
                        guard viewModel.enabled else { return }
                        focusedChoiceID = choice.id
                    }
                }
            }
            #endif

            if let remainingOptionChars, remainingOptionChars <= 10 {
                Text("\(remainingOptionChars)")
                    .font(.caption2.weight(.medium))
                    .monospacedDigit()
                    .foregroundStyle(remainingOptionChars < 0 ? .red : .orange)
            }

            if index >= ComposePollViewModel.minimumChoiceCount {
                Button {
                    if let currentIndex = viewModel.choices.firstIndex(where: { $0.id == choice.id }),
                       currentIndex > 0 {
                        let previousID = viewModel.choices[currentIndex - 1].id
                        #if os(iOS)
                        if focusRegistry.isFirstResponder(choice.id) {
                            focusRegistry.focusOrQueue(previousID)
                        }
                        #else
                        if focusedChoiceID == choice.id {
                            focusedChoiceID = previousID
                        }
                        #endif
                    }
                    withAnimation(.interactiveSpring(response: 0.25, dampingFraction: 0.85)) {
                        viewModel.remove(choice: choice)
                    }
                } label: {
                    Image(systemName: "minus.circle.fill")
                        .font(.body)
                        .foregroundStyle(.secondary)
                        .frame(width: 28, height: 28)
                        .contentShape(Circle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(Text("compose_remove_poll_option", bundle: FlareAppleUILocalization.bundle))
            }
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 10)
    }

    private func handleChoiceSubmit(for choiceID: UUID) {
        guard let index = viewModel.choices.firstIndex(where: { $0.id == choiceID }) else { return }
        if index + 1 < viewModel.choices.count {
            let nextID = viewModel.choices[index + 1].id
            #if os(iOS)
            focusRegistry.focusOrQueue(nextID)
            #else
            focusedChoiceID = nextID
            #endif
        } else if viewModel.canAdd(maxChoices: maxChoices) {
            addChoiceAndFocus()
        } else {
            #if os(iOS)
            focusRegistry.clearPending()
            onReturnToContent?()
            #else
            onReturnToContent?()
            focusedChoiceID = nil
            #endif
        }
    }

    private func addChoiceAndFocus() {
        let previousCount = viewModel.choices.count
        withAnimation(.interactiveSpring(response: 0.25, dampingFraction: 0.85)) {
            viewModel.add(maxChoices: maxChoices)
        }
        if viewModel.choices.count > previousCount, let newChoice = viewModel.choices.last {
            #if os(iOS)
            focusRegistry.focusOrQueue(newChoice.id)
            #else
            pendingFocusChoiceID = newChoice.id
            focusedChoiceID = newChoice.id
            #endif
        }
    }
}

private struct ComposePollMenuOrderModifier: ViewModifier {
    @ViewBuilder
    func body(content: Content) -> some View {
        if #available(iOS 16.0, macOS 13.0, *) {
            content.menuOrder(.fixed)
        } else {
            content
        }
    }
}

#if os(iOS)
@MainActor
private final class PollChoiceFocusRegistry {
    private final class WeakField {
        weak var value: ComposeFocusableTextField?
        init(_ value: ComposeFocusableTextField) { self.value = value }
    }

    private var fields: [UUID: WeakField] = [:]
    private var pendingFocusID: UUID?

    func register(id: UUID, field: ComposeFocusableTextField) {
        fields[id] = WeakField(field)
        applyPendingFocusIfPossible(for: id, field: field)
    }

    func unregister(id: UUID, field: ComposeFocusableTextField) {
        if fields[id]?.value === field {
            fields.removeValue(forKey: id)
        }
    }

    func focusOrQueue(_ id: UUID) {
        if let field = fields[id]?.value, field.window != nil {
            pendingFocusID = nil
            field.becomeFirstResponder()
        } else {
            pendingFocusID = id
        }
    }

    func applyPendingFocusIfPossible(for id: UUID, field: ComposeFocusableTextField) {
        guard pendingFocusID == id, field.window != nil else { return }
        pendingFocusID = nil
        field.becomeFirstResponder()
    }

    func isFirstResponder(_ id: UUID) -> Bool {
        fields[id]?.value?.isFirstResponder == true
    }

    func clearPending() {
        pendingFocusID = nil
    }
}

@MainActor
public final class ComposeFocusableTextField: UITextField {
    public var onDidMoveToWindow: ((ComposeFocusableTextField) -> Void)?

    public override func didMoveToWindow() {
        super.didMoveToWindow()
        if window != nil {
            onDidMoveToWindow?(self)
        }
    }
}

public struct ComposeSingleLineTextField: UIViewRepresentable {
    @Binding private var text: String
    private let placeholder: String
    private let textStyle: UIFont.TextStyle
    private let returnKeyType: UIReturnKeyType
    private let onBind: (ComposeFocusableTextField) -> Void
    private let onUnbind: (ComposeFocusableTextField) -> Void
    private let onSubmit: () -> Void

    public init(
        text: Binding<String>,
        placeholder: String,
        textStyle: UIFont.TextStyle = .body,
        returnKeyType: UIReturnKeyType = .next,
        onBind: @escaping (ComposeFocusableTextField) -> Void = { _ in },
        onUnbind: @escaping (ComposeFocusableTextField) -> Void = { _ in },
        onSubmit: @escaping () -> Void = {}
    ) {
        _text = text
        self.placeholder = placeholder
        self.textStyle = textStyle
        self.returnKeyType = returnKeyType
        self.onBind = onBind
        self.onUnbind = onUnbind
        self.onSubmit = onSubmit
    }

    public func makeCoordinator() -> Coordinator {
        Coordinator(text: $text, textStyle: textStyle, onBind: onBind, onUnbind: onUnbind, onSubmit: onSubmit)
    }

    public func makeUIView(context: Context) -> ComposeFocusableTextField {
        let textField = ComposeFocusableTextField(frame: .zero)
        textField.borderStyle = .none
        textField.font = UIFont.preferredFont(forTextStyle: textStyle)
        textField.adjustsFontForContentSizeCategory = true
        textField.textColor = .flareLabel
        textField.keyboardType = .twitter
        textField.autocapitalizationType = .sentences
        textField.returnKeyType = returnKeyType
        textField.placeholder = placeholder
        textField.text = text
        textField.setContentCompressionResistancePriority(.defaultLow, for: .horizontal)
        textField.setContentHuggingPriority(.defaultHigh, for: .vertical)
        textField.delegate = context.coordinator
        textField.addTarget(
            context.coordinator,
            action: #selector(Coordinator.textDidChange(_:)),
            for: .editingChanged
        )
        let coordinator = context.coordinator
        textField.onDidMoveToWindow = { [weak coordinator] field in
            coordinator?.onBind(field)
        }
        onBind(textField)
        return textField
    }

    public func updateUIView(_ uiView: ComposeFocusableTextField, context: Context) {
        context.coordinator.text = $text
        context.coordinator.onBind = onBind
        context.coordinator.onUnbind = onUnbind
        context.coordinator.onSubmit = onSubmit

        if context.coordinator.textStyle != textStyle {
            context.coordinator.textStyle = textStyle
            uiView.font = UIFont.preferredFont(forTextStyle: textStyle)
        }
        if uiView.markedTextRange == nil, uiView.text != text {
            uiView.text = text
        }
        if uiView.placeholder != placeholder {
            uiView.placeholder = placeholder
        }
        if uiView.returnKeyType != returnKeyType {
            uiView.returnKeyType = returnKeyType
            if uiView.isFirstResponder {
                uiView.reloadInputViews()
            }
        }
        onBind(uiView)
    }

    public static func dismantleUIView(_ uiView: ComposeFocusableTextField, coordinator: Coordinator) {
        coordinator.onUnbind(uiView)
        uiView.onDidMoveToWindow = nil
        uiView.delegate = nil
    }

    public func sizeThatFits(_ proposal: ProposedViewSize, uiView: ComposeFocusableTextField, context: Context) -> CGSize? {
        let finiteWidth = proposal.width.flatMap { $0.isFinite ? $0 : nil }
        let fitting = uiView.sizeThatFits(
            CGSize(
                width: finiteWidth ?? UIView.layoutFittingCompressedSize.width,
                height: UIView.layoutFittingCompressedSize.height
            )
        )
        return CGSize(width: finiteWidth ?? fitting.width, height: max(fitting.height, 22))
    }

    @MainActor
    public final class Coordinator: NSObject, UITextFieldDelegate {
        var text: Binding<String>
        var textStyle: UIFont.TextStyle
        var onBind: (ComposeFocusableTextField) -> Void
        var onUnbind: (ComposeFocusableTextField) -> Void
        var onSubmit: () -> Void

        init(
            text: Binding<String>,
            textStyle: UIFont.TextStyle,
            onBind: @escaping (ComposeFocusableTextField) -> Void,
            onUnbind: @escaping (ComposeFocusableTextField) -> Void,
            onSubmit: @escaping () -> Void
        ) {
            self.text = text
            self.textStyle = textStyle
            self.onBind = onBind
            self.onUnbind = onUnbind
            self.onSubmit = onSubmit
        }

        @objc func textDidChange(_ sender: UITextField) {
            let value = sender.text ?? ""
            if text.wrappedValue != value {
                text.wrappedValue = value
            }
        }

        public func textFieldShouldReturn(_ textField: UITextField) -> Bool {
            if textField.markedTextRange != nil {
                return true
            }
            onSubmit()
            return false
        }
    }
}
#endif

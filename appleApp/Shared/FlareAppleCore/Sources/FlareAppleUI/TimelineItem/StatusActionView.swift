import SwiftUI
import KotlinSharedUI
import FlareAppleCore

#if canImport(UIKit)
import UIKit
#endif

#if os(macOS)
import AppKit
#endif

// MARK: - Top-level container
// Hoists @ScaledMetric, @Environment reads to a single place
// instead of duplicating them in every child view instance.

public nonisolated enum StatusActionsRowStyle: Equatable, Sendable {
    case timeline
    case centeredPill(spacing: CGFloat = 20)
}

public struct StatusActionsView: View {
    @Environment(\.timelineAppearance.postActionStyle) private var postActionStyle
    @Environment(\.timelineAppearance.showNumbers) private var showNumbers
    @Environment(\.timelineAppearance.postActionLayout) private var postActionLayout
    @Environment(\.timelineAppearance.postActionFixedWidth) private var postActionFixedWidth
    @Environment(\.openURL) private var openURL
    #if os(macOS)
    @ScaledMetric(relativeTo: .body) private var bodyFontSize = NSFont.preferredFont(forTextStyle: .body).pointSize
    #else
    @ScaledMetric(relativeTo: .body) private var bodyFontSize = 17
    #endif
    private let data: [ActionMenu]
    private let useText: Bool
    private let allowSpacer: Bool
    private let applyPostActionLayout: Bool
    private let topPadding: CGFloat
    private let postKey: String?
    private let rowStyle: StatusActionsRowStyle
    @Environment(\.displayScale) private var displayScale

    public static func visibleNonDividerActions(from actions: [ActionMenu]) -> [ActionMenu] {
        actions.filter { action in
            if case .divider = onEnum(of: action) { return false }
            return true
        }
    }

    public init(
        data: [ActionMenu],
        useText: Bool,
        allowSpacer: Bool = true,
        applyPostActionLayout: Bool = true,
        topPadding: CGFloat = 0,
        isDetail: Bool = false,
        postKey: String? = nil,
        rowStyle: StatusActionsRowStyle = .timeline
    ) {
        self.data = data
        self.useText = useText
        self.allowSpacer = allowSpacer
        self.applyPostActionLayout = applyPostActionLayout
        self.topPadding = topPadding
        self.postKey = postKey
        self.rowStyle = rowStyle
    }

    public var body: some View {
        Group {
            let metrics = StatusActionLayoutMetrics(fontSize: bodyFontSize, scale: displayScale, isPostAction: !useText)
            let actions = useText ? resolvedData : Self.visibleNonDividerActions(from: resolvedData)
            if useText {
                ForEach(0..<actions.count, id: \.self) { index in
                    StatusActionView(data: actions[index], useText: true, isFixedWidth: false,
                                     metrics: metrics, showNumbers: showNumbers, openURL: openURL)
                }
            } else if !actions.isEmpty {
                Group {
                    if #available(iOS 16.0, macOS 13.0, *) {
                        switch rowStyle {
                        case .timeline:
                            let isStretched = postActionStyle == .stretch && allowSpacer
                            StatusActionRowLayout(metrics: metrics, style: postActionStyle, allowSpacer: allowSpacer,
                                                  lastHasNumber: hasTrailingCount(actions)) {
                                ForEach(0..<actions.count, id: \.self) { index in
                                    StatusActionView(data: actions[index], useText: false,
                                                     isFixedWidth: !isStretched && postActionFixedWidth && index != actions.count - 1,
                                                     metrics: metrics, showNumbers: showNumbers, openURL: openURL,
                                                     animationIdentity: animationIdentity(for: actions[index], position: index))
                                }
                            }
                        case .centeredPill(let spacing):
                            StatusActionCenteredPillLayout(spacing: spacing) {
                                ForEach(0..<actions.count, id: \.self) { index in
                                    StatusActionView(data: actions[index], useText: false,
                                                     isFixedWidth: false,
                                                     metrics: metrics, showNumbers: showNumbers, openURL: openURL,
                                                     animationIdentity: animationIdentity(for: actions[index], position: index))
                                }
                            }
                        }
                    } else {
                        fallbackRow(actions: actions, metrics: metrics)
                    }
                }
                .font(.system(size: metrics.fontSize))
                .environment(\.flareTextRole, .secondary)
                .padding(.top, topPadding)
            }
        }
        #if os(iOS)
        .environment(\.flareTextRole, useText ? .primary : .secondary)
        #endif
    }

    @ViewBuilder
    private func fallbackRow(actions: [ActionMenu], metrics: StatusActionLayoutMetrics) -> some View {
        switch rowStyle {
        case .centeredPill(let spacing):
            HStack(spacing: spacing) {
                ForEach(0..<actions.count, id: \.self) { index in
                    StatusActionView(data: actions[index], useText: false,
                                     isFixedWidth: false,
                                     metrics: metrics, showNumbers: showNumbers, openURL: openURL,
                                     animationIdentity: animationIdentity(for: actions[index], position: index))
                }
            }
        case .timeline:
            let isStretched = postActionStyle == .stretch && allowSpacer
            HStack(spacing: postActionStyle == .stretch ? nil : StatusActionLayoutMetrics.actionSpacing) {
                ForEach(0..<actions.count, id: \.self) { index in
                    let item = actions[index]
                    if (index == actions.count - 1 && postActionStyle == .leftAligned) ||
                        (postActionStyle == .rightAligned && index == 0) {
                        if allowSpacer {
                            Spacer()
                        }
                    }
                    StatusActionView(data: item, useText: false,
                                     isFixedWidth: !isStretched && postActionFixedWidth && index != actions.count - 1,
                                     metrics: metrics, showNumbers: showNumbers, openURL: openURL,
                                     animationIdentity: animationIdentity(for: item, position: index),
                                     isStretched: isStretched)
                }
            }
        }
    }

    private func hasTrailingCount(_ actions: [ActionMenu]) -> Bool {
        guard let last = actions.last else { return false }
        switch onEnum(of: last) {
        case .item(let item): return item.count != nil
        case .group(let group): return group.displayItem.count != nil
        case .divider: return false
        }
    }

    private func animationIdentity(for action: ActionMenu, position: Int) -> StatusActionAnimationState.Identity? {
        switch onEnum(of: action) {
        case .item(let item): return .init(postKey: postKey, item: item, position: position)
        case .group(let group): return .init(postKey: postKey, item: group.displayItem, position: position)
        case .divider: return nil
        }
    }

    private var resolvedData: [ActionMenu] {
        guard applyPostActionLayout else { return data }
        return castActionMenus(PostActionLayoutHelpers.shared.apply(actions: data, config: postActionLayout))
    }
}

// MARK: - Single action (sealed class switch)
// No @Environment or @ScaledMetric — values passed from parent.

public struct StatusActionView: View {
    private let data: ActionMenu
    private let useText: Bool
    private let isFixedWidth: Bool
    private let metrics: StatusActionLayoutMetrics
    private let showNumbers: Bool
    private let openURL: OpenURLAction
    private let animationIdentity: StatusActionAnimationState.Identity?
    private let isStretched: Bool

    public init(
        data: ActionMenu,
        useText: Bool,
        isFixedWidth: Bool,
        metrics: StatusActionLayoutMetrics,
        showNumbers: Bool,
        openURL: OpenURLAction,
        animationIdentity: StatusActionAnimationState.Identity? = nil,
        isStretched: Bool = false
    ) {
        self.data = data
        self.useText = useText
        self.isFixedWidth = isFixedWidth
        self.metrics = metrics
        self.showNumbers = showNumbers
        self.openURL = openURL
        self.animationIdentity = animationIdentity
        self.isStretched = isStretched
    }

    public var body: some View {
        switch onEnum(of: data) {
        case .item(let item):
            StatusActionItemView(
                data: item,
                useText: useText,
                isFixedWidth: isFixedWidth,
                metrics: metrics,
                showNumbers: showNumbers,
                openURL: openURL,
                animationIdentity: animationIdentity,
                isStretched: isStretched
            )
        case .group(let group):
            if useText {
                Divider()
                ForEach(0..<group.actions.count, id: \.self) { index in
                    StatusActionView(
                        data: group.actions[index],
                        useText: true,
                        isFixedWidth: false,
                        metrics: metrics,
                        showNumbers: showNumbers,
                        openURL: openURL
                    )
                }
                Divider()
            } else {
                Menu {
                    ForEach(0..<group.actions.count, id: \.self) { index in
                        StatusActionView(
                            data: group.actions[index],
                            useText: true,
                            isFixedWidth: false,
                            metrics: metrics,
                            showNumbers: showNumbers,
                            openURL: openURL
                        )
                    }
                } label: {
                    Group {
                        if isStretched {
                            StatusActionStretchedLabel(
                                icon: group.displayItem.icon,
                                text: showNumbers ? group.displayItem.count.map { Text($0.humanized) } : nil,
                                fontSize: metrics.fontSize
                            )
                            .actionBarForeground(group.displayItem.color?.swiftColor)
                            .padding(StatusActionLayoutMetrics.padding)
                            .contentShape(Rectangle())
                        } else {
                            StatusActionBarLabel(
                                state: StatusActionAnimationState(identity: animationIdentity, item: group.displayItem, showNumbers: showNumbers),
                                metrics: metrics,
                                reservesNumberWidth: isFixedWidth && group.displayItem.count != nil
                            )
                        }
                    }
                }
                .buttonStyle(StatusActionButtonStyle())
                .accessibilityLabel(
                    Text(
                        verbatim: group.displayItem.text?.resolvedString
                            ?? FlareAppleUILocalization.string("more", fallback: "More")
                    )
                )
                .accessibilityValue(
                    Text(verbatim: showNumbers ? (group.displayItem.count?.humanized ?? "") : "")
                )
                .disabled(!group.displayItem.enabled)
                .macOSStatusActionHoverStyle(isEnabled: group.displayItem.enabled)

            }
        case .divider:
            Divider()
        }
    }
}

// MARK: - Leaf action item (Button)
// Computes display text once to avoid nested _ConditionalContent branches.

public struct StatusActionItemView: View {
    private let data: ActionMenu.Item
    private let useText: Bool
    private let isFixedWidth: Bool
    private let metrics: StatusActionLayoutMetrics
    private let showNumbers: Bool
    private let openURL: OpenURLAction
    private let animationIdentity: StatusActionAnimationState.Identity?
    private let isStretched: Bool

    public init(
        data: ActionMenu.Item,
        useText: Bool,
        isFixedWidth: Bool,
        metrics: StatusActionLayoutMetrics,
        showNumbers: Bool,
        openURL: OpenURLAction,
        animationIdentity: StatusActionAnimationState.Identity? = nil,
        isStretched: Bool = false
    ) {
        self.data = data
        self.useText = useText
        self.isFixedWidth = isFixedWidth
        self.metrics = metrics
        self.showNumbers = showNumbers
        self.openURL = openURL
        self.animationIdentity = animationIdentity
        self.isStretched = isStretched
    }

    private var resolvedTitle: String? {
        if useText, let text = data.text?.resolvedString {
            return data.menuTitle(label: text, showNumbers: showNumbers)
        } else if showNumbers, let count = data.count?.humanized, !count.isEmpty {
            return count
        }
        return nil
    }

    private func triggerHapticFeedback() {
        #if os(iOS)
        let generator = UIImpactFeedbackGenerator(style: .medium)
        generator.prepare()
        generator.impactOccurred()
        #endif
    }

    public var body: some View {
        actionControl
            .buttonStyle(StatusActionButtonStyle())
            .accessibilityLabel(
                Text(
                    verbatim: data.text?.resolvedString
                        ?? FlareAppleUILocalization.string("more", fallback: "More")
                )
            )
            .accessibilityValue(
                Text(verbatim: showNumbers ? (data.count?.humanized ?? "") : "")
            )
            .disabled(!data.enabled)
            .macOSStatusActionHoverStyle(isEnabled: !useText && data.enabled)

    }

    @ViewBuilder
    private var actionControl: some View {
        #if os(macOS)
        if let shareData = macStatusShareData {
            MacStatusShareMenu(
                data: shareData,
                onShareScreenshot: {
                    data.onClicked(ClickContext(launcher: AppleUriLauncher(openUrl: openURL)))
                }
            ) {
                actionLabel
            }
        } else {
            actionButton
        }
        #else
        actionButton
        #endif
    }

    private var actionButton: some View {
        Button(role: data.color?.role) {
            triggerHapticFeedback()
            data.onClicked(ClickContext(launcher: AppleUriLauncher(openUrl: openURL)))
        } label: {
            actionLabel
        }
    }

    @ViewBuilder
    private var actionLabel: some View {
        if useText {
            Group {
                if let title = resolvedTitle {
                    Label { Text(title).actionForeground(data.color?.swiftColor) } icon: { StatusActionIcon(icon: data.icon) }
                } else {
                    StatusActionIcon(icon: data.icon)
                }
            }
            .optionalForegroundStyle(data.color?.swiftColor)
        } else if isStretched {
            StatusActionStretchedLabel(
                icon: data.icon,
                text: resolvedTitle.map { Text($0) },
                fontSize: metrics.fontSize
            )
            .actionBarForeground(data.color?.swiftColor)
            .padding(StatusActionLayoutMetrics.padding)
            .contentShape(Rectangle())
        } else {
            StatusActionBarLabel(
                state: StatusActionAnimationState(identity: animationIdentity, item: data, showNumbers: showNumbers),
                metrics: metrics,
                reservesNumberWidth: isFixedWidth && data.count != nil
            )
        }
    }

    #if os(macOS)
    private var macStatusShareData: MacStatusShareData? {
        guard let actionFamily = data.actionFamily,
              actionFamily == .share || actionFamily == .fxShare
        else {
            return nil
        }
        guard case .deeplink(let clickEvent) = onEnum(of: data.clickEvent),
              let route = DeeplinkRoute.companion.parse(uri: clickEvent.url),
              case .status(let status) = onEnum(of: route),
              case .shareSheet(let shareSheet) = onEnum(of: status)
        else {
            return nil
        }
        return MacStatusShareData(
            statusKey: shareSheet.statusKey,
            accountType: shareSheet.accountType,
            shareUrl: shareSheet.shareUrl,
            fxShareUrl: shareSheet.fxShareUrl,
            fixvxShareUrl: shareSheet.fixvxShareUrl
        )
    }
    #endif
}

// MARK: - Helpers

private nonisolated enum StatusActionHitArea {
    static let horizontalInset: CGFloat = 4
    static let verticalInset: CGFloat = 4

    static func iconWidth(fontSize: CGFloat) -> CGFloat {
        max(20, labelContentHeight(fontSize: fontSize))
    }

    static func labelContentHeight(fontSize: CGFloat) -> CGFloat {
        fontSize + 2
    }
}

private struct StatusActionStretchedLabel: View {
    let icon: UiIcon?
    let text: Text?
    let fontSize: CGFloat

    var body: some View {
        HStack(spacing: 2) {
            StatusActionIcon(icon: icon)
                .frame(width: StatusActionHitArea.iconWidth(fontSize: fontSize))
            if let text {
                text
                    .lineLimit(1)
                    .truncationMode(.tail)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

private struct StatusActionButtonStyle: ButtonStyle {
    @Environment(\.isEnabled) private var isEnabled

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .opacity(isEnabled ? (configuration.isPressed ? 0.55 : 1) : 0.4)
    }
}

private struct StatusActionBarLabel: View {
    let state: StatusActionAnimationState
    let metrics: StatusActionLayoutMetrics
    let reservesNumberWidth: Bool
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var isVisible = false
    @State private var motion: StatusActionMotion?

    var body: some View {
        Group {
            if #available(iOS 17.0, macOS 14.0, *) {
                animatedContent
            } else if #available(iOS 16.0, macOS 13.0, *) {
                staticContent
            } else {
                legacyContent
            }
        }
        .padding(StatusActionLayoutMetrics.padding)
        .contentShape(Rectangle())
        .onAppear {
            resetAnimations()
            isVisible = true
        }
        .onDisappear {
            isVisible = false
            resetAnimations()
        }
        .backportOnChange(of: reduceMotion) { _, reduced in
            if reduced { resetAnimations() }
        }
        .backportOnChange(of: state) { previous, newState in
            let effects = newState.effects(from: previous, isVisible: isVisible, reduceMotion: reduceMotion)
            if effects.icon == .none && effects.number == .none {
                resetAnimations()
            } else {
                // Only real state changes create animation layers; static rows keep their identity.
                motion = StatusActionMotion(previous: previous, target: newState, effects: effects)
            }
        }
    }

    @available(iOS 17.0, macOS 14.0, *)
    @ViewBuilder
    private var animatedContent: some View {
        let activeMotion = motion?.target == state ? motion : nil
        let animateIcon = activeMotion.map { $0.effects.icon != .none } ?? false
        let animateNumber = activeMotion.map { $0.effects.number != .none } ?? false
        StatusActionContentLayout(metrics: metrics,
                                  preferredSize: metrics.size(titleWidth: state.text.map(metrics.textWidth), reservesNumberWidth: reservesNumberWidth, expanded: false)) {
            Group {
                #if os(iOS)
                if let image = metrics.iconImage(state.icon ?? .more) {
                    StatusActionIcon(icon: state.icon ?? .more)
                        .scaleEffect(metrics.iconScale(imageWidth: image.size.width))
                }
                #else
                StatusActionIcon(icon: state.icon ?? .more)
                #endif
            }
            .actionBarForeground(state.color?.swiftColor)
            .opacity(animateIcon ? 0 : 1)
            .transaction { $0.animation = nil; $0.disablesAnimations = true }
            .overlay {
                if let activeMotion, animateIcon {
                    StatusActionIconMotion(motion: activeMotion)
                        #if os(iOS)
                        .scaleEffect(metrics.iconScale(imageWidth: metrics.iconImage(state.icon ?? .more)?.size.width ?? 0))
                        #endif
                        .transition(.identity)
                        .accessibilityHidden(true)
                        .allowsHitTesting(false)
                }
            }
            .font(.system(size: metrics.iconSize))
            .frame(width: StatusActionLayoutMetrics.iconWidth, height: metrics.iconHeight)
            if let text = state.text {
                Text(text)
                    .actionBarForeground(state.color?.swiftColor)
                    .lineLimit(1)
                    .truncationMode(.tail)
                    .opacity(animateNumber ? 0 : 1)
                    .transaction { $0.animation = nil; $0.disablesAnimations = true }
                    .overlay(alignment: .leading) {
                        if let activeMotion, animateNumber {
                            StatusActionNumberMotion(motion: activeMotion)
                                .transition(.identity)
                                .accessibilityHidden(true)
                                .allowsHitTesting(false)
                        }
                    }
            } else if reservesNumberWidth {
                Color.clear.accessibilityHidden(true)
            }
        }
    }

    @available(iOS 16.0, macOS 13.0, *)
    @ViewBuilder
    private var staticContent: some View {
        StatusActionContentLayout(metrics: metrics,
                                  preferredSize: metrics.size(titleWidth: state.text.map(metrics.textWidth), reservesNumberWidth: reservesNumberWidth, expanded: false)) {
            Group {
                #if os(iOS)
                if let image = metrics.iconImage(state.icon ?? .more) {
                    StatusActionIcon(icon: state.icon ?? .more)
                        .scaleEffect(metrics.iconScale(imageWidth: image.size.width))
                }
                #else
                StatusActionIcon(icon: state.icon ?? .more)
                #endif
            }
            .actionBarForeground(state.color?.swiftColor)
            .font(.system(size: metrics.iconSize))
            .frame(width: StatusActionLayoutMetrics.iconWidth, height: metrics.iconHeight)
            if let text = state.text {
                Text(text)
                    .actionBarForeground(state.color?.swiftColor)
                    .lineLimit(1)
                    .truncationMode(.tail)
            } else if reservesNumberWidth {
                Color.clear.accessibilityHidden(true)
            }
        }
    }

    private var legacyContent: some View {
        HStack(spacing: StatusActionLayoutMetrics.labelSpacing) {
            StatusActionIcon(icon: state.icon ?? .more)
                .actionBarForeground(state.color?.swiftColor)
                .font(.system(size: metrics.iconSize))
                .frame(width: StatusActionLayoutMetrics.iconWidth, height: metrics.iconHeight)
            if let text = state.text {
                Text(text)
                    .actionBarForeground(state.color?.swiftColor)
                    .lineLimit(1)
                    .truncationMode(.tail)
            } else if reservesNumberWidth {
                Color.clear.accessibilityHidden(true)
            }
        }
    }

    private func resetAnimations() {
        if motion != nil { motion = nil }
    }
}

private struct StatusActionMotion {
    let eventID = UUID()
    let previous: StatusActionAnimationState
    let target: StatusActionAnimationState
    let effects: StatusActionAnimationState.Effects
}

@available(iOS 17.0, macOS 14.0, *)
private extension FlareSpring {
    var swiftUISpring: Spring {
        Spring(mass: mass, stiffness: stiffness, damping: damping)
    }
}

@available(iOS 17.0, macOS 14.0, *)
private struct StatusActionIconMotion: View {
    let motion: StatusActionMotion
    @State private var trigger = 0

    var body: some View {
        let enteringScale = motion.effects.icon == .pop ? StatusActionAnimationTiming.iconStartScale : 1
        ZStack {
            StatusActionIcon(icon: motion.previous.icon)
                .actionBarForeground(motion.previous.color?.swiftColor)
                .keyframeAnimator(initialValue: StatusActionMotionValues(progress: 1, opacity: 1), trigger: trigger) { content, value in
                    content.scaleEffect(value.progress).opacity(value.opacity)
                } keyframes: { _ in
                    KeyframeTrack(\.progress) {
                        MoveKeyframe(1)
                        SpringKeyframe(motion.effects.icon == .pop ? 0 : 1, spring: StatusActionAnimationTiming.fadeSpring.swiftUISpring)
                    }
                    KeyframeTrack(\.opacity) {
                        MoveKeyframe(1)
                        SpringKeyframe(0, spring: StatusActionAnimationTiming.fadeSpring.swiftUISpring)
                    }
                }
            StatusActionIcon(icon: motion.target.icon)
                .actionBarForeground(motion.target.color?.swiftColor)
                .keyframeAnimator(initialValue: StatusActionMotionValues(progress: enteringScale, opacity: 0), trigger: trigger) { content, value in
                    content.scaleEffect(value.progress).opacity(value.opacity)
                } keyframes: { _ in
                    KeyframeTrack(\.progress) {
                        MoveKeyframe(enteringScale)
                        SpringKeyframe(1, spring: StatusActionAnimationTiming.iconSpring.swiftUISpring)
                    }
                    KeyframeTrack(\.opacity) {
                        MoveKeyframe(0)
                        SpringKeyframe(1, spring: StatusActionAnimationTiming.fadeSpring.swiftUISpring)
                    }
                }
        }
        .onAppear { trigger += 1 }
        .backportOnChange(of: motion.eventID) { _, _ in trigger += 1 }
    }
}

private struct StatusActionMotionValues {
    var progress: Double
    var opacity: Double
}

@available(iOS 17.0, macOS 14.0, *)
private struct StatusActionNumberMotion: View {
    let motion: StatusActionMotion
    @State private var trigger = 0

    var body: some View {
        let direction: CGFloat = motion.effects.number == .up ? -1 : 1
        ZStack(alignment: .leading) {
            if let previous = motion.previous.text {
                Text(previous)
                    .actionBarForeground(motion.previous.color?.swiftColor)
                    .lineLimit(1)
                    .keyframeAnimator(initialValue: StatusActionMotionValues(progress: 0, opacity: 1), trigger: trigger) { content, value in
                        content.visualEffect { effect, geometry in
                            effect.offset(y: geometry.size.height * direction * CGFloat(value.progress))
                        }
                        .opacity(value.opacity)
                    } keyframes: { _ in
                        KeyframeTrack(\.progress) {
                            MoveKeyframe(0)
                            SpringKeyframe(1, spring: StatusActionAnimationTiming.numberSpring.swiftUISpring)
                        }
                        KeyframeTrack(\.opacity) {
                            MoveKeyframe(1)
                            SpringKeyframe(0, spring: StatusActionAnimationTiming.fadeSpring.swiftUISpring)
                        }
                    }
            }
            if let target = motion.target.text {
                Text(target)
                    .actionBarForeground(motion.target.color?.swiftColor)
                    .lineLimit(1)
                    .keyframeAnimator(initialValue: StatusActionMotionValues(progress: 0, opacity: 0), trigger: trigger) { content, value in
                        content.visualEffect { effect, geometry in
                            effect.offset(y: -geometry.size.height * direction * CGFloat(1 - value.progress))
                        }
                        .opacity(value.opacity)
                    } keyframes: { _ in
                        KeyframeTrack(\.progress) {
                            MoveKeyframe(0)
                            SpringKeyframe(1, spring: StatusActionAnimationTiming.numberSpring.swiftUISpring)
                        }
                        KeyframeTrack(\.opacity) {
                            MoveKeyframe(0)
                            SpringKeyframe(1, spring: StatusActionAnimationTiming.fadeSpring.swiftUISpring)
                        }
                    }
            }
        }
        .onAppear { trigger += 1 }
        .backportOnChange(of: motion.eventID) { _, _ in trigger += 1 }
    }
}

@available(iOS 16.0, macOS 13.0, *)
private struct StatusActionContentLayout: Layout {
    let metrics: StatusActionLayoutMetrics
    let preferredSize: CGSize

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let width = proposal.width ?? preferredSize.width
        return CGSize(width: width.isFinite ? width : preferredSize.width, height: preferredSize.height)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let iconWidth = StatusActionLayoutMetrics.iconWidth
        subviews[0].place(at: CGPoint(x: bounds.minX, y: bounds.midY), anchor: .leading,
                          proposal: ProposedViewSize(width: iconWidth, height: metrics.iconHeight))
        if subviews.count > 1 {
            let titleWidth = max(0, bounds.width - iconWidth - StatusActionLayoutMetrics.labelSpacing)
            let titleX = bounds.minX + iconWidth + StatusActionLayoutMetrics.labelSpacing
            subviews[1].place(at: CGPoint(x: titleX, y: bounds.midY), anchor: .leading,
                              proposal: ProposedViewSize(width: titleWidth, height: metrics.lineHeight))
        }
    }
}

@available(iOS 16.0, macOS 13.0, *)
private struct StatusActionRowLayout: Layout {
    let metrics: StatusActionLayoutMetrics
    let style: PostActionStyle
    let allowSpacer: Bool
    let lastHasNumber: Bool

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let sizes = subviews.map { $0.sizeThatFits(.unspecified) }
        let naturalWidth = sizes.reduce(CGFloat.zero) { $0 + $1.width } +
            CGFloat(max(sizes.count - 1, 0)) * StatusActionLayoutMetrics.actionSpacing
        return CGSize(width: allowSpacer ? (proposal.width ?? naturalWidth) : min(naturalWidth, proposal.width ?? naturalWidth),
                      height: sizes.map(\.height).max() ?? 0)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let sizes = subviews.map { $0.sizeThatFits(.unspecified) }
        let frames = metrics.frames(width: bounds.width, sizes: sizes, style: style, allowSpacer: allowSpacer,
                                    lastHasNumber: lastHasNumber)
        for (index, subview) in subviews.enumerated() {
            let frame = frames[index]
            subview.place(at: CGPoint(x: bounds.minX + frame.minX, y: bounds.minY + frame.minY), anchor: .topLeading,
                          proposal: ProposedViewSize(frame.size))
        }
    }
}

struct StatusActionCenteredPillLayout {
    let spacing: CGFloat

    static func resolvedFrames(
        in bounds: CGRect,
        naturalSizes: [CGSize],
        spacing: CGFloat
    ) -> [CGRect] {
        guard !naturalSizes.isEmpty else { return [] }
        let gapCount = CGFloat(max(naturalSizes.count - 1, 0))
        let minIconSlot = StatusActionLayoutMetrics.iconWidth + StatusActionLayoutMetrics.padding * 2
        let naturalWidths = naturalSizes.map(\.width)
        let minimumWidths = naturalWidths.map { min($0, minIconSlot) }
        let naturalSum = naturalWidths.reduce(0, +)
        let minimumSum = minimumWidths.reduce(0, +)
        let preferredTotal = naturalSum + gapCount * spacing

        let effectiveSpacing: CGFloat
        let widths: [CGFloat]

        if preferredTotal <= bounds.width {
            effectiveSpacing = spacing
            widths = naturalWidths
        } else {
            let minGap: CGFloat = 4
            if gapCount > 0, naturalSum + minGap * gapCount <= bounds.width {
                effectiveSpacing = max(minGap, (bounds.width - naturalSum) / gapCount)
                widths = naturalWidths
            } else {
                let candidateGap: CGFloat
                if gapCount > 0 {
                    candidateGap = minimumSum + minGap * gapCount <= bounds.width
                        ? minGap
                        : max(0, (bounds.width - minimumSum) / gapCount)
                } else {
                    candidateGap = 0
                }
                effectiveSpacing = candidateGap
                let available = max(bounds.width - effectiveSpacing * gapCount, 0)
                if available >= minimumSum {
                    let flexible = max(naturalSum - minimumSum, 0)
                    let factor = flexible > 0 ? max(0, min(1, (available - minimumSum) / flexible)) : 0
                    widths = zip(naturalWidths, minimumWidths).map { $0.1 + ($0.0 - $0.1) * factor }
                } else {
                    let scale = minimumSum > 0 ? available / minimumSum : 0
                    widths = minimumWidths.map { $0 * scale }
                }
            }
        }

        let placedTotal = widths.reduce(0, +) + effectiveSpacing * gapCount
        var currentX = bounds.minX + max((bounds.width - placedTotal) / 2, 0)
        return widths.enumerated().map { index, width in
            let height = naturalSizes[index].height
            let y = bounds.minY + (bounds.height - height) / 2
            let frame = CGRect(x: currentX, y: y, width: width, height: height)
            currentX += width + effectiveSpacing
            return frame
        }
    }

}

@available(iOS 16.0, macOS 13.0, *)
extension StatusActionCenteredPillLayout: Layout {
    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        guard !subviews.isEmpty else { return .zero }
        let sizes = subviews.map { $0.sizeThatFits(.unspecified) }
        let gaps = CGFloat(max(sizes.count - 1, 0)) * spacing
        let naturalWidth = sizes.reduce(CGFloat.zero) { $0 + $1.width } + gaps
        let height = sizes.map(\.height).max() ?? 0
        if let proposedWidth = proposal.width, proposedWidth.isFinite {
            return CGSize(width: min(naturalWidth, proposedWidth), height: height)
        }
        return CGSize(width: naturalWidth, height: height)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        guard !subviews.isEmpty else { return }
        let sizes = subviews.map { $0.sizeThatFits(.unspecified) }
        let frames = Self.resolvedFrames(in: bounds, naturalSizes: sizes, spacing: spacing)
        for (index, subview) in subviews.enumerated() {
            let frame = frames[index]
            subview.place(at: frame.origin, anchor: .topLeading, proposal: ProposedViewSize(frame.size))
        }
    }
}

#if os(macOS)
private struct StatusActionHoverModifier: ViewModifier {
    let isEnabled: Bool
    @State private var isHovered = false

    func body(content: Content) -> some View {
        if isEnabled {
            content
                .background {
                    RoundedRectangle(cornerRadius: 6, style: .continuous)
                        .fill(Color.primary.opacity(isHovered ? 0.08 : 0))
                }
                .animation(.easeOut(duration: 0.12), value: isHovered)
                .onHover { hovering in
                    isHovered = hovering
                }
        } else {
            content
        }
    }
}
#endif

private extension Text {
    func actionForeground(_ color: Color?) -> Text {
        if let color { return foregroundColor(color) }
        return flarePrimaryText()
    }
}

private extension View {
    @ViewBuilder
    func actionBarForeground(_ color: Color?) -> some View {
        if let color {
            foregroundColor(color)
        } else if #available(iOS 17.0, macOS 14.0, *) {
            foregroundStyle(FlarePrimaryTextStyle())
        } else {
            #if os(iOS)
            foregroundStyle(Color(uiColor: .flareLabel))
            #else
            foregroundStyle(.primary)
            #endif
        }
    }

    @ViewBuilder
    func optionalForegroundStyle(_ color: Color?) -> some View {
        // Apply only to leaf content so animation state stays above this color branch.
        if let color {
            foregroundColor(color)
        } else {
            self
        }
    }

    @ViewBuilder
    func macOSStatusActionHoverStyle(isEnabled: Bool) -> some View {
        #if os(macOS)
        modifier(StatusActionHoverModifier(isEnabled: isEnabled))
        #else
        self
        #endif
    }
}

public extension ActionMenu.ItemColor {
    var role: ButtonRole? {
        switch self {
        case .red:
                .destructive
        case .primaryColor:
            #if os(iOS)
            if #available(iOS 26.0, *) {
                    .confirm
            } else {
                nil
            }
            #else
            nil
            #endif
        default:
            nil
        }
    }
}

public struct StatusActionIcon: View {
    private let icon: UiIcon?

    public init(icon: UiIcon?) {
        self.icon = icon
    }

    public var body: some View {
        if let icon = icon {
            icon.image
        }
    }
}

private func castActionMenus(_ value: Any) -> [ActionMenu] {
    if let actions = value as? [ActionMenu] {
        return actions
    }
    if let actions = value as? NSArray {
        return actions.cast(ActionMenu.self)
    }
    return []
}

#if os(macOS)
public struct MacStatusShareData {
    public let statusKey: MicroBlogKey
    public let accountType: AccountType
    public let shareUrl: String
    public let fxShareUrl: String?
    public let fixvxShareUrl: String?

    public init(
        statusKey: MicroBlogKey,
        accountType: AccountType,
        shareUrl: String,
        fxShareUrl: String? = nil,
        fixvxShareUrl: String? = nil
    ) {
        self.statusKey = statusKey
        self.accountType = accountType
        self.shareUrl = shareUrl
        self.fxShareUrl = fxShareUrl
        self.fixvxShareUrl = fixvxShareUrl
    }
}

public typealias MacCrossPostAction = (MacStatusShareData) -> Void

private struct MacCrossPostActionKey: EnvironmentKey {
    static let defaultValue: MacCrossPostAction? = nil
}

public extension EnvironmentValues {
    var macCrossPostAction: MacCrossPostAction? {
        get { self[MacCrossPostActionKey.self] }
        set { self[MacCrossPostActionKey.self] = newValue }
    }
}

public struct MacStatusShareMenu<LabelContent: View>: View {
    let data: MacStatusShareData
    let onShareScreenshot: () -> Void
    @ViewBuilder let label: () -> LabelContent
    @Environment(\.openURL) private var openURL
    @Environment(\.macCrossPostAction) private var crossPost

    public init(
        data: MacStatusShareData,
        onShareScreenshot: @escaping () -> Void,
        @ViewBuilder label: @escaping () -> LabelContent
    ) {
        self.data = data
        self.onShareScreenshot = onShareScreenshot
        self.label = label
    }

    public var body: some View {
        Menu {
            Button {
                crossPost?(data)
            } label: {
                Label {
                    Text("share_crosspost")
                } icon: {
                    Image(fontAwesome: .retweet)
                }
            }
            .disabled(crossPost == nil)

            if let shareURL = URL(string: data.shareUrl) {
                ShareLink(item: shareURL) {
                    Label("share_link", systemImage: "link")
                }
            }

            Button {
                onShareScreenshot()
            } label: {
                Label("share_screenshot", systemImage: "photo")
            }

            if let fxShareUrl = data.fxShareUrl,
               let fxShareURL = URL(string: fxShareUrl) {
                ShareLink(item: fxShareURL) {
                    Label("share_via_fxembed", systemImage: "link")
                }
            }

            if let fixvxShareUrl = data.fixvxShareUrl,
               let fixvxShareURL = URL(string: fixvxShareUrl) {
                ShareLink(item: fixvxShareURL) {
                    Label("share_via_fixvx", systemImage: "link")
                }
            }

            Divider()

            Button {
                copyLink()
            } label: {
                Label("share_copy_link", systemImage: "doc.on.doc")
            }

            if let shareURL = URL(string: DeeplinkRoute.OpenLinkDirectly(url: data.shareUrl).toUri()) {
                Button {
                    openURL(shareURL)
                } label: {
                    Label("deep_link_account_picker_open_in_browser", systemImage: "safari")
                }
            }
        } label: {
            label()
        }
    }

    private func copyLink() {
        NSPasteboard.general.clearContents()
        NSPasteboard.general.setString(data.shareUrl, forType: .string)
    }
}

public typealias MacStatusSharePurpose = MacSharePurpose

public struct MacStatusShareSheet: View {
    private let statusKey: MicroBlogKey
    private let purpose: MacStatusSharePurpose
    private let onCrossPost: ((Data, String) -> Void)?

    @Environment(\.timelineAppearance) private var timelineAppearance
    @Environment(\.translateConfig) private var translateConfig
    @StateObject private var presenter: KotlinPresenter<StatusSharePresenterState>

    private var previewRevisionKey: String {
        let statusHash: Int32
        if case .success(let data) = onEnum(of: presenter.state.status) {
            statusHash = data.data.renderHash
        } else {
            statusHash = 0
        }
        return "\(statusHash)-\(Array(presenter.state.selectedReplies).map { $0.renderHash })"
    }

    public init(
        statusKey: MicroBlogKey,
        accountType: AccountType,
        purpose: MacStatusSharePurpose = .shareScreenshot,
        onCrossPost: ((Data, String) -> Void)? = nil
    ) {
        self.statusKey = statusKey
        self.purpose = purpose
        self.onCrossPost = onCrossPost
        _presenter = StateObject(
            wrappedValue: KotlinPresenter(
                presenter: StatusSharePresenter(
                    accountType: accountType,
                    statusKey: statusKey
                )
            )
        )
    }

    public var body: some View {
        MacShareSheetScaffold(
            state: presenter.state.status,
            purpose: purpose,
            previewRevisionKey: previewRevisionKey,
            fileName: "flare-status-\(statusKey.description()).png",
            directoryPrefix: "flare-status-share",
            fallbackFileName: "flare-status.png",
            appliesContentPadding: true,
            onCrossPost: onCrossPost
        ) { data in
            StatusShareContent(
                data: data,
                statusKey: statusKey,
                replies: Array(presenter.state.selectedReplies)
            )
        } extraOptions: {
            Divider()
            HStack {
                Text("share_replies_title", bundle: FlareAppleUILocalization.bundle)
                Spacer()
                Button { presenter.state.selectReplies() } label: {
                    Text(String(format: String(localized: "share_replies_count", bundle: FlareAppleUILocalization.bundle), Int(presenter.state.selectedCount)))
                }
            }
        } loadingContent: {
            TimelinePlaceholderView()
        }
        .sheet(isPresented: Binding(
            get: { presenter.state.selecting },
            set: { if !$0 { presenter.state.cancelSelection() } }
        )) {
            StatusShareReplyPicker(state: presenter.state)
                .environment(\.timelineAppearance, timelineAppearance)
                .environment(\.translateConfig, translateConfig)
        }
    }
}

#endif

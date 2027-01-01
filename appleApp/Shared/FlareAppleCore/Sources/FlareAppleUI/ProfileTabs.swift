import KotlinSharedUI
import SwiftUI
import FlareAppleCore

public struct ProfileTabPicker: View {
    private let tabs: [ProfileState.Tab]
    @Binding private var selectedTab: Int

    public init(tabs: [ProfileState.Tab], selectedTab: Binding<Int>) {
        self.tabs = tabs
        self._selectedTab = selectedTab
    }

    public var body: some View {
        Picker(selection: $selectedTab) {
            ForEach(Array(tabs.enumerated()), id: \.element.id) { index, tab in
                Text(profileTabTitle(for: tab))
                    .tag(index)
            }
        } label: {
            EmptyView()
        }
    }
}

public struct ProfileTabBar: View {
    @Environment(\.timelineAppearance.timelineDisplayMode) private var timelineDisplayMode
    @Environment(\.isMultipleColumn) private var isMultipleColumn
    @Environment(\.profileUsesPlainStyle) private var profileUsesPlainStyle
    private let tabs: [ProfileState.Tab]
    @Binding private var selectedTab: Int
    private let selectionProgress: CGFloat?

    public init(
        tabs: [ProfileState.Tab],
        selectedTab: Binding<Int>,
        selectionProgress: CGFloat? = nil
    ) {
        self.tabs = tabs
        self._selectedTab = selectedTab
        self.selectionProgress = selectionProgress
    }

    public var body: some View {
        let style = FlareTabBarStyle(timelineDisplayMode: timelineDisplayMode)
        ZStack(alignment: .bottom) {
            if style.showsDivider && (profileUsesPlainStyle || !isMultipleColumn) {
                Divider()
            }

            ScrollView(.horizontal) {
                HStack(spacing: style == .pill ? FlarePillTabMetrics.spacing : nil) {
                    ForEach(Array(tabs.enumerated()), id: \.element.id) { index, tab in
                        Button {
                            if selectionProgress == nil {
                                withAnimation(.interactiveSpring(response: 0.25, dampingFraction: 0.85)) {
                                    selectedTab = index
                                }
                            } else {
                                selectedTab = index
                            }
                        } label: {
                            let title = profileTabTitle(for: tab)
                            let label = Text(title)
                                .foregroundStyle(Color.secondary)
                                .overlay {
                                    Text(title)
                                        #if os(iOS)
                                        .flarePrimaryText()
                                        #else
                                        .foregroundStyle(Color.primary)
                                        #endif
                                        .opacity(tabEmphasis(at: index))
                                        .accessibilityHidden(true)
                                }
                                .modifier(ProfileTabLabelPadding(style: style))
                                .anchorPreference(
                                    key: ProfileTabFramePreferenceKey.self,
                                    value: .bounds
                                ) { anchor in
                                    [index: anchor]
                                }
                            if style == .pill {
                                label.flarePillTabRowItem()
                            } else {
                                label.padding(.horizontal, 8)
                            }
                        }
                        .buttonStyle(.plain)
                        .accessibilityAddTraits(selectedTab == index ? [.isSelected] : [])
                    }
                }
                .padding(.horizontal, style == .pill ? FlarePillTabMetrics.edgeInset : 8)
            }
        }
        .frame(maxWidth: .infinity)
        .backgroundPreferenceValue(ProfileTabFramePreferenceKey.self) { anchors in
            if style == .pill {
                GeometryReader { proxy in
                    if let frame = indicatorFrame(anchors: anchors, proxy: proxy) {
                        FlarePillTabIndicator()
                            .frame(width: frame.width, height: frame.height)
                            .position(x: frame.midX, y: frame.midY)
                    }
                }
                .allowsHitTesting(false)
            }
        }
        .overlayPreferenceValue(ProfileTabFramePreferenceKey.self) { anchors in
            if style == .underline {
                GeometryReader { proxy in
                    if let frame = indicatorFrame(anchors: anchors, proxy: proxy) {
                        Capsule()
                            .fill(Color.accentColor)
                            .frame(width: frame.width, height: 3)
                            .position(x: frame.midX, y: proxy.size.height - 1.5)
                    }
                }
                .allowsHitTesting(false)
            }
        }
        .clipped()
    }

    private var resolvedSelectionProgress: CGFloat {
        guard !tabs.isEmpty else { return 0 }
        return min(
            max(selectionProgress ?? CGFloat(selectedTab), 0),
            CGFloat(tabs.count - 1)
        )
    }

    private func tabEmphasis(at index: Int) -> CGFloat {
        max(1 - abs(resolvedSelectionProgress - CGFloat(index)), 0)
    }

    private func indicatorFrame(
        anchors: [Int: Anchor<CGRect>],
        proxy: GeometryProxy
    ) -> CGRect? {
        let progress = resolvedSelectionProgress
        let fromIndex = Int(floor(progress))
        let toIndex = Int(ceil(progress))
        guard let fromAnchor = anchors[fromIndex] else { return nil }
        let fromFrame = proxy[fromAnchor]
        guard toIndex != fromIndex, let toAnchor = anchors[toIndex] else {
            return fromFrame
        }

        let toFrame = proxy[toAnchor]
        let fraction = progress - CGFloat(fromIndex)
        return CGRect(
            x: fromFrame.minX + (toFrame.minX - fromFrame.minX) * fraction,
            y: fromFrame.minY + (toFrame.minY - fromFrame.minY) * fraction,
            width: fromFrame.width + (toFrame.width - fromFrame.width) * fraction,
            height: fromFrame.height + (toFrame.height - fromFrame.height) * fraction
        )
    }
}

private struct ProfileTabLabelPadding: ViewModifier {
    let style: FlareTabBarStyle

    func body(content: Content) -> some View {
        switch style {
        case .underline:
            content.padding(.vertical, 12)
        case .pill:
            content.flarePillTabLabel()
        }
    }
}

private struct ProfileTabFramePreferenceKey: PreferenceKey {
    static let defaultValue: [Int: Anchor<CGRect>] = [:]

    static func reduce(
        value: inout [Int: Anchor<CGRect>],
        nextValue: () -> [Int: Anchor<CGRect>]
    ) {
        value.merge(nextValue(), uniquingKeysWith: { _, next in next })
    }
}

public struct ProfileTabsLoadingPlaceholder: View {
    @Environment(\.timelineAppearance.timelineDisplayMode) private var timelineDisplayMode
    @Environment(\.isMultipleColumn) private var isMultipleColumn
    @Environment(\.profileUsesPlainStyle) private var profileUsesPlainStyle

    private let placeholderTitles = [
        "Posts",
        "Posts and replies",
        "Reposts",
        "Highlights",
        "Media",
    ]

    public init() {}

    public var body: some View {
        let style = FlareTabBarStyle(timelineDisplayMode: timelineDisplayMode)
        ZStack(alignment: .bottom) {
            if style.showsDivider && (profileUsesPlainStyle || !isMultipleColumn) {
                Divider()
            }

            ScrollView(.horizontal) {
                HStack(spacing: style == .pill ? FlarePillTabMetrics.spacing : nil) {
                    ForEach(placeholderTitles.indices, id: \.self) { index in
                        switch style {
                        case .underline:
                            Text(verbatim: placeholderTitles[index])
                                .flareSecondaryText()
                                .padding(.vertical, 12)
                                .overlay(alignment: .bottom) {
                                    if index == 0 {
                                        Capsule()
                                            .fill(.flarePlaceholder)
                                            .frame(height: 3)
                                    }
                                }
                                .padding(.horizontal, 8)
                        case .pill:
                            Text(verbatim: placeholderTitles[index])
                                .flareSecondaryText()
                                .flarePillTabLabel()
                                .background {
                                    if index == 0 {
                                        FlarePillTabIndicator(isPlaceholder: true)
                                    }
                                }
                                .flarePillTabRowItem()
                        }
                    }
                }
                .padding(.horizontal, style == .pill ? FlarePillTabMetrics.edgeInset : 8)
            }
        }
        .frame(maxWidth: .infinity)
        .redacted(reason: .placeholder)
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }
}

public struct ProfileTimelineLoadingPlaceholder: View {
    private let count = 5

    public init() {}

    public var body: some View {
        LazyVStack(spacing: 2) {
            ForEach(0..<count, id: \.self) { index in
                AdaptiveTimelineCard(index: index, totalCount: count) {
                    TimelinePlaceholderView()
                        .padding(.horizontal, TimelineHorizontalInsets.content)
                        .padding(.vertical, 8)
                }
            }
        }
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }
}

public func profileTabTitle(for tab: ProfileState.Tab) -> String {
    tab.name.text
}

public func profileTimelineID(for tab: ProfileState.Tab) -> String {
    tab.id
}

public func profileTimelinePresenter(for tab: ProfileState.Tab) -> TimelinePresenter {
    switch onEnum(of: tab) {
    case .timeline(let tab):
        tab.presenter
    case .media(let tab):
        tab.presenter.getMediaTimelinePresenter()
    }
}

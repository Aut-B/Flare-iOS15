import SwiftUI
import KotlinSharedUI
import AVFoundation
import Combine
import FlareAppleCore
import Perception

#if os(iOS)
import UIKit
#endif

@Perceptible
@MainActor
public final class VideoPlaybackTimeStore {
    private var times: [String: CMTime] = [:]

    public init() {}

    public func time(for url: String) -> CMTime {
        times[url] ?? CMTime(seconds: MediaPlaybackMemory.shared.position(for: url), preferredTimescale: 600)
    }

    public func setTime(_ time: CMTime, for url: String) {
        if times[url] != time {
            times[url] = time
        }
        VideoPlaybackSession.setPosition(for: url, seconds: time.seconds)
    }
}

struct VideoTimeSource: DynamicProperty {
    @Binding private var binding: CMTime
    private let store: VideoPlaybackTimeStore?
    private let url: String?

    init(binding: Binding<CMTime>) {
        self._binding = binding
        self.store = nil
        self.url = nil
    }

    init(store: VideoPlaybackTimeStore, url: String) {
        self._binding = .constant(.zero)
        self.store = store
        self.url = url
    }

    @MainActor
    var currentTime: CMTime {
        if let store, let url {
            return store.time(for: url)
        }
        return binding
    }

    @MainActor
    func setTime(_ time: CMTime) {
        if let store, let url {
            store.setTime(time, for: url)
        } else {
            binding = time
        }
    }
}

public struct VideoControlView: View {
    @Binding private var isPlaying: Bool
    private let timeSource: VideoTimeSource
    private let videoState: VideoState
    private let playbackRate: Float
    private let selectedSpeed: VideoPlaybackSpeed
    private let isFastPlayback: Bool
    private let onSpeedSelected: ((VideoPlaybackSpeed) -> Void)?
    @State private var speedSelectionHandler = VideoSpeedSelectionHandler()
    #if os(iOS)
    @State private var speedMenuCapsuleSize: CGSize = .zero
    @State private var displayState = VideoScrubberDisplayState()
    @Namespace private var speedSlotNamespace
    #endif

    private init(
        isPlaying: Binding<Bool>,
        timeSource: VideoTimeSource,
        videoState: VideoState,
        playbackRate: Float,
        selectedSpeed: VideoPlaybackSpeed,
        isFastPlayback: Bool,
        onSpeedSelected: ((VideoPlaybackSpeed) -> Void)?
    ) {
        self._isPlaying = isPlaying
        self.timeSource = timeSource
        self.videoState = videoState
        self.playbackRate = playbackRate
        self.selectedSpeed = selectedSpeed
        self.isFastPlayback = isFastPlayback
        self.onSpeedSelected = onSpeedSelected
    }

    public init(
        isPlaying: Binding<Bool>,
        currentTime: Binding<CMTime>,
        videoState: VideoState,
        playbackRate: Float,
        selectedSpeed: VideoPlaybackSpeed,
        isFastPlayback: Bool = false,
        onSpeedSelected: ((VideoPlaybackSpeed) -> Void)?
    ) {
        self.init(
            isPlaying: isPlaying,
            timeSource: VideoTimeSource(binding: currentTime),
            videoState: videoState,
            playbackRate: playbackRate,
            selectedSpeed: selectedSpeed,
            isFastPlayback: isFastPlayback,
            onSpeedSelected: onSpeedSelected
        )
    }

    public init(
        isPlaying: Binding<Bool>,
        timeStore: VideoPlaybackTimeStore,
        mediaURL: String,
        videoState: VideoState,
        playbackRate: Float,
        selectedSpeed: VideoPlaybackSpeed,
        isFastPlayback: Bool = false,
        onSpeedSelected: ((VideoPlaybackSpeed) -> Void)?
    ) {
        self.init(
            isPlaying: isPlaying,
            timeSource: VideoTimeSource(store: timeStore, url: mediaURL),
            videoState: videoState,
            playbackRate: playbackRate,
            selectedSpeed: selectedSpeed,
            isFastPlayback: isFastPlayback,
            onSpeedSelected: onSpeedSelected
        )
    }

    public var body: some View {
        #if os(iOS)
        controlContent
        #else
        EmptyView()
        #endif
    }

    #if os(iOS)
    @ViewBuilder
    private var controlContent: some View {
        if #available(iOS 16.0, *) {
            VideoControlResponsiveLayout {
                playControl
                    .layoutValue(key: VideoControlSlotRoleKey.self, value: .play)
                trackControl
                    .layoutValue(key: VideoControlSlotRoleKey.self, value: .track)
                elapsedTimeControl
                    .layoutValue(key: VideoControlSlotRoleKey.self, value: .elapsedTime)
                timeSeparatorControl
                    .layoutValue(key: VideoControlSlotRoleKey.self, value: .timeSeparator)
                durationTimeControl
                    .layoutValue(key: VideoControlSlotRoleKey.self, value: .durationTime)
                speedSlotControl
                    .layoutValue(key: VideoControlSlotRoleKey.self, value: .speedSlot)
                speedReserveProbe
                    .layoutValue(key: VideoControlSlotRoleKey.self, value: .speedReserve)
            }
        } else {
            // iOS 15 回退：Layout 协议为 iOS 16+，改用 VStack/HStack 组合保持控件顺序。
            VStack(spacing: 0) {
                trackControl
                    .frame(height: 28)
                HStack(spacing: 8) {
                    playControl
                    elapsedTimeControl
                    timeSeparatorControl
                    durationTimeControl
                    Spacer(minLength: 0)
                    speedSlotControl
                }
                .frame(minHeight: 44)
            }
        }
    }

    private var playControl: some View {
        Button {
            isPlaying.toggle()
        } label: {
            Image(fontAwesome: isPlaying ? .pause : .play)
                .font(.title2)
                .frame(height: 24)
        }
        .contentShape(Rectangle())
        .accessibilityLabel(
            Text(
                isPlaying ? "media_pause" : "media_play",
                bundle: FlareAppleUILocalization.bundle
            )
        )
        .buttonStyle(.plain)
        .modifier(LegacyMinHeightModifier())
        .contentShape(Rectangle())
    }

    private var trackControl: some View {
        VideoProgressTrack(
            isPlaying: $isPlaying,
            timeSource: timeSource,
            videoState: videoState,
            playbackRate: playbackRate,
            displayState: displayState
        )
    }

    private var elapsedTimeControl: some View {
        VideoPlaybackElapsedTimeLabel(displayState: displayState)
    }

    private var timeSeparatorControl: some View {
        VideoPlaybackTimeSeparator()
    }

    private var durationTimeControl: some View {
        VideoPlaybackDurationLabel(displayState: displayState)
    }

    @ViewBuilder
    private var speedSlotControl: some View {
        if let onSpeedSelected {
            trailingSpeedMorphSlot(onSpeedSelected: onSpeedSelected)
        } else if isFastPlayback {
            VideoFastPlaybackBadge(
                label: VideoPlaybackSpeed.companion.fromRate(rate: playbackRate).label,
                matchedSize: .zero
            )
            .equatable()
            .transition(.opacity.combined(with: .scale(scale: 0.9)))
        }
    }

    private var speedReserveProbe: some View {
        ZStack {
            Button {} label: {
                Text(verbatim: VideoPlaybackSpeed.threeQuarters.label)
                    .font(.caption.weight(.semibold))
                    .monospacedDigit()
                    .lineLimit(1)
                    .fixedSize(horizontal: true, vertical: false)
                    .frame(minWidth: VideoPlaybackSpeedMenu.labelMinWidth)
                    .frame(height: 24)
                    .accessibilityHidden(true)
            }
            .disabled(true)
            .buttonStyle(.plain)
            .accessibilityLabel("")
            .accessibilityRemoveTraits(.isButton)
            .accessibilityElement(children: .ignore)
            .accessibilityHidden(true)
            .frame(minHeight: 44)

            VideoFastPlaybackBadgeContent(label: "2×", matchedSize: .zero)
                .frame(minHeight: 44)
                .accessibilityElement(children: .ignore)
                .accessibilityHidden(true)
        }
        .opacity(0)
        .allowsHitTesting(false)
        .accessibilityElement(children: .ignore)
        .accessibilityHidden(true)
    }

    @ViewBuilder
    private func trailingSpeedMorphSlot(onSpeedSelected: @escaping (VideoPlaybackSpeed) -> Void) -> some View {
        if #available(iOS 26.0, *) {
            GlassEffectContainer {
                trailingSpeedSlotContent(onSpeedSelected: onSpeedSelected)
            }
        } else {
            trailingSpeedSlotContent(onSpeedSelected: onSpeedSelected)
        }
    }

    @ViewBuilder
    private func trailingSpeedSlotContent(onSpeedSelected: @escaping (VideoPlaybackSpeed) -> Void) -> some View {
        if isFastPlayback {
            VideoFastPlaybackBadge(
                label: VideoPlaybackSpeed.companion.fromRate(rate: playbackRate).label,
                matchedSize: speedMenuCapsuleSize
            )
            .equatable()
            .modifier(SpeedSlotGlassEffectID(id: "video-speed-control", namespace: speedSlotNamespace))
            .transition(.opacity.combined(with: .scale(scale: 0.9)))
        } else {
            speedMenu(onSpeedSelected: onSpeedSelected)
                .modifier(SpeedSlotGlassEffectID(id: "video-speed-control", namespace: speedSlotNamespace))
                .transition(.opacity.combined(with: .scale(scale: 0.9)))
        }
    }

    private func speedMenu(onSpeedSelected: @escaping (VideoPlaybackSpeed) -> Void) -> some View {
        speedSelectionHandler.action = onSpeedSelected
        speedSelectionHandler.onCapsuleSizeChange = { size in
            if size.width > 0, size.height > 0, size != speedMenuCapsuleSize {
                speedMenuCapsuleSize = size
            }
        }
        return VideoPlaybackSpeedMenu(
            selectedSpeed: selectedSpeed,
            selectionHandler: speedSelectionHandler
        )
        .equatable()
    }
    #endif
}

#if os(iOS)
@available(iOS 16.0, *)
nonisolated private enum VideoControlSlotRole: Equatable {
    case play
    case track
    case elapsedTime
    case timeSeparator
    case durationTime
    case speedSlot
    case speedReserve
}

@available(iOS 16.0, *)
nonisolated private struct VideoControlSlotRoleKey: LayoutValueKey {
    static let defaultValue: VideoControlSlotRole = .track
}

@available(iOS 16.0, *)
private struct VideoControlResponsiveLayout: Layout {
    private static let singleRowSpacing: CGFloat = 8
    private static let twoRowVerticalSpacing: CGFloat = 0
    private static let twoRowTrackHeight: CGFloat = 28
    private static let singleRowTrackHeight: CGFloat = 44
    private static let timeSeparatorSpacing: CGFloat = 3
    private static let row2MinHeight: CGFloat = 44

    private struct Slots {
        var play: LayoutSubview?
        var track: LayoutSubview?
        var elapsedTime: LayoutSubview?
        var timeSeparator: LayoutSubview?
        var durationTime: LayoutSubview?
        var speedSlot: LayoutSubview?
        var speedReserve: LayoutSubview?
    }

    private struct Sizes {
        let play: CGSize
        let elapsed: CGSize
        let separator: CGSize
        let duration: CGSize
        let speed: CGSize?
        let speedReserve: CGSize
    }

    func sizeThatFits(
        proposal: ProposedViewSize,
        subviews: Subviews,
        cache: inout ()
    ) -> CGSize {
        let slots = resolveSlots(from: subviews)
        let sizes = measure(slots: slots)
        let timeHeight = max(sizes.elapsed.height, sizes.duration.height, sizes.separator.height)
        let row2Height = max(Self.row2MinHeight, sizes.play.height, sizes.speed?.height ?? 0, timeHeight)

        guard let proposalWidth = proposal.width, proposalWidth.isFinite else {
            let row2TimeWidth =
                sizes.elapsed.width
                + sizes.duration.width
                + sizes.separator.width
                + Self.timeSeparatorSpacing * 2
            let row2SpeedPart = sizes.speed.map { Self.singleRowSpacing + $0.width } ?? 0
            let compactWidth = sizes.play.width + Self.singleRowSpacing + row2TimeWidth + row2SpeedPart
            return CGSize(
                width: compactWidth,
                height: Self.twoRowTrackHeight + Self.twoRowVerticalSpacing + row2Height
            )
        }

        if computeUseSingleRow(availableWidth: proposalWidth, sizes: sizes) {
            return CGSize(
                width: proposalWidth,
                height: max(Self.singleRowTrackHeight, sizes.play.height, sizes.speed?.height ?? 0)
            )
        }

        return CGSize(
            width: proposalWidth,
            height: Self.twoRowTrackHeight + Self.twoRowVerticalSpacing + row2Height
        )
    }

    func placeSubviews(
        in bounds: CGRect,
        proposal: ProposedViewSize,
        subviews: Subviews,
        cache: inout ()
    ) {
        let slots = resolveSlots(from: subviews)
        let sizes = measure(slots: slots)

        slots.speedReserve?.place(
            at: CGPoint(x: bounds.minX, y: bounds.minY),
            anchor: .topLeading,
            proposal: .zero
        )

        if computeUseSingleRow(availableWidth: bounds.width, sizes: sizes) {
            slots.timeSeparator?.place(
                at: CGPoint(x: bounds.minX, y: bounds.minY),
                anchor: .topLeading,
                proposal: .zero
            )

            let midY = bounds.midY
            slots.play?.place(
                at: CGPoint(x: bounds.minX, y: midY),
                anchor: .leading,
                proposal: ProposedViewSize(sizes.play)
            )

            let elapsedX = bounds.minX + sizes.play.width + Self.singleRowSpacing
            slots.elapsedTime?.place(
                at: CGPoint(x: elapsedX, y: midY),
                anchor: .leading,
                proposal: ProposedViewSize(sizes.elapsed)
            )

            let durationTrailingX: CGFloat
            if let speed = slots.speedSlot, let speedSize = sizes.speed {
                speed.place(
                    at: CGPoint(x: bounds.maxX, y: midY),
                    anchor: .trailing,
                    proposal: ProposedViewSize(speedSize)
                )
                durationTrailingX = bounds.maxX - speedSize.width - Self.singleRowSpacing
            } else {
                durationTrailingX = bounds.maxX
            }

            slots.durationTime?.place(
                at: CGPoint(x: durationTrailingX, y: midY),
                anchor: .trailing,
                proposal: ProposedViewSize(sizes.duration)
            )

            let trackStartX = elapsedX + sizes.elapsed.width + Self.singleRowSpacing
            let trackEndX = durationTrailingX - sizes.duration.width - Self.singleRowSpacing
            let trackWidth = max(0, trackEndX - trackStartX)
            slots.track?.place(
                at: CGPoint(x: trackStartX, y: midY),
                anchor: .leading,
                proposal: ProposedViewSize(width: trackWidth, height: Self.singleRowTrackHeight)
            )
            return
        }

        // Two-row layout: Row 1 is full-width track; Row 2 has Play, elapsed / duration, and trailing speed slot.
        slots.track?.place(
            at: CGPoint(x: bounds.minX, y: bounds.minY),
            anchor: .topLeading,
            proposal: ProposedViewSize(width: bounds.width, height: Self.twoRowTrackHeight)
        )

        let row2Top = bounds.minY + Self.twoRowTrackHeight + Self.twoRowVerticalSpacing
        let timeHeight = max(sizes.elapsed.height, sizes.duration.height, sizes.separator.height)
        let row2Height = max(Self.row2MinHeight, sizes.play.height, sizes.speed?.height ?? 0, timeHeight)
        let row2MidY = row2Top + row2Height / 2

        slots.play?.place(
            at: CGPoint(x: bounds.minX, y: row2MidY),
            anchor: .leading,
            proposal: ProposedViewSize(sizes.play)
        )

        let trailingLimit: CGFloat
        if let speed = slots.speedSlot, let speedSize = sizes.speed {
            let maxSpeedWidth = max(0, bounds.width - sizes.play.width - Self.singleRowSpacing)
            let placedSpeedWidth = min(speedSize.width, maxSpeedWidth)
            speed.place(
                at: CGPoint(x: bounds.maxX, y: row2MidY),
                anchor: .trailing,
                proposal: ProposedViewSize(width: placedSpeedWidth, height: speedSize.height)
            )
            trailingLimit = bounds.maxX - placedSpeedWidth - Self.singleRowSpacing
        } else {
            trailingLimit = bounds.maxX
        }

        let timeStartX = bounds.minX + sizes.play.width + Self.singleRowSpacing
        let timeBudget = max(0, trailingLimit - timeStartX)
        let idealTimeWidth =
            sizes.elapsed.width
            + sizes.separator.width
            + sizes.duration.width
            + Self.timeSeparatorSpacing * 2

        let elapsedWidth: CGFloat
        let separatorWidth: CGFloat
        let durationWidth: CGFloat
        let gap: CGFloat
        if idealTimeWidth <= timeBudget {
            elapsedWidth = sizes.elapsed.width
            separatorWidth = sizes.separator.width
            durationWidth = sizes.duration.width
            gap = Self.timeSeparatorSpacing
        } else {
            let separatorTotal = min(timeBudget, sizes.separator.width + Self.timeSeparatorSpacing * 2)
            gap = separatorTotal >= sizes.separator.width + Self.timeSeparatorSpacing * 2
                ? Self.timeSeparatorSpacing
                : max(0, (separatorTotal - sizes.separator.width) / 2)
            separatorWidth = min(sizes.separator.width, max(0, separatorTotal - gap * 2))
            let remaining = max(0, timeBudget - separatorWidth - gap * 2)
            let labelIdeal = sizes.elapsed.width + sizes.duration.width
            elapsedWidth = labelIdeal > 0 ? remaining * (sizes.elapsed.width / labelIdeal) : remaining / 2
            durationWidth = max(0, remaining - elapsedWidth)
        }

        slots.elapsedTime?.place(
            at: CGPoint(x: timeStartX, y: row2MidY),
            anchor: .leading,
            proposal: ProposedViewSize(width: elapsedWidth, height: row2Height)
        )
        slots.timeSeparator?.place(
            at: CGPoint(x: timeStartX + elapsedWidth + gap, y: row2MidY),
            anchor: .leading,
            proposal: ProposedViewSize(width: separatorWidth, height: row2Height)
        )
        slots.durationTime?.place(
            at: CGPoint(x: timeStartX + elapsedWidth + gap + separatorWidth + gap, y: row2MidY),
            anchor: .leading,
            proposal: ProposedViewSize(width: durationWidth, height: row2Height)
        )
    }

    private func resolveSlots(from subviews: Subviews) -> Slots {
        var slots = Slots()
        for subview in subviews {
            switch subview[VideoControlSlotRoleKey.self] {
            case .play: slots.play = subview
            case .track: slots.track = subview
            case .elapsedTime: slots.elapsedTime = subview
            case .timeSeparator: slots.timeSeparator = subview
            case .durationTime: slots.durationTime = subview
            case .speedSlot: slots.speedSlot = subview
            case .speedReserve: slots.speedReserve = subview
            }
        }
        return slots
    }

    private func measure(slots: Slots) -> Sizes {
        Sizes(
            play: slots.play?.sizeThatFits(.unspecified) ?? .zero,
            elapsed: slots.elapsedTime?.sizeThatFits(.unspecified) ?? .zero,
            separator: slots.timeSeparator?.sizeThatFits(.unspecified) ?? .zero,
            duration: slots.durationTime?.sizeThatFits(.unspecified) ?? .zero,
            speed: slots.speedSlot?.sizeThatFits(.unspecified),
            speedReserve: slots.speedReserve?.sizeThatFits(.unspecified) ?? .zero
        )
    }

    private func computeUseSingleRow(availableWidth: CGFloat, sizes: Sizes) -> Bool {
        // Reserve worst-case speed-slot width strictly for the 1-row vs 2-row decision so
        // borderline widths never flip modes during GIF/Live Photo long-press 2× or speed changes.
        let reservedSpeedWidth = max(sizes.speed?.width ?? 0, sizes.speedReserve.width)
        let reservedNonTrackWidth =
            sizes.play.width
            + sizes.elapsed.width
            + sizes.duration.width
            + reservedSpeedWidth
            + Self.singleRowSpacing * 4
        return VideoControlLayoutMetrics.shouldUseSingleRow(
            availableWidth: availableWidth,
            reservedNonTrackWidth: reservedNonTrackWidth
        )
    }
}

/// Omits `.frame(minHeight: 44)` directly on the Play `Button` on iOS 26+ so its native
/// `.glassButtonStyle` capsule frame matches `VideoPlaybackSpeedMenu`'s 38pt capsule in XCUITest,
/// while `row2MinHeight = 44` preserves Row 2 height and pre-iOS 26 `.plain` keeps explicit 44pt.
private struct LegacyMinHeightModifier: ViewModifier {
    func body(content: Content) -> some View {
        if #available(iOS 26.0, *) {
            content
        } else {
            content.frame(minHeight: 44)
        }
    }
}

private struct SpeedSlotGlassEffectID: ViewModifier {
    let id: String
    let namespace: Namespace.ID

    func body(content: Content) -> some View {
        if #available(iOS 26.0, *) {
            content.glassEffectID(id, in: namespace)
        } else {
            content
        }
    }
}
#endif

private struct VideoFastPlaybackBadgeContent: View {
    let label: String
    let matchedSize: CGSize

    var body: some View {
        HStack(spacing: 4) {
            Image(systemName: "forward.fill")
            Text(verbatim: label)
                .lineLimit(1)
        }
        .font(.caption.weight(.semibold))
        .monospacedDigit()
        .foregroundStyle(.white)
        .fixedSize(horizontal: true, vertical: false)
        .padding(.horizontal, 10)
        .frame(
            minWidth: max(44, matchedSize.width),
            minHeight: max(36, matchedSize.height)
        )
    }
}

private struct VideoFastPlaybackBadge: View, Equatable {
    let label: String
    let matchedSize: CGSize

    var body: some View {
        VideoFastPlaybackBadgeContent(label: label, matchedSize: matchedSize)
            .background(Color.accentColor, in: Capsule())
            .frame(minHeight: 44)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(Text("media_playback_speed", bundle: FlareAppleUILocalization.bundle))
            .accessibilityValue(Text(verbatim: label))
            .accessibilityIdentifier("video-fast-playback-speed")
    }
}

@MainActor
private final class VideoSpeedSelectionHandler {
    var action: (VideoPlaybackSpeed) -> Void = { _ in }
    var onCapsuleSizeChange: (CGSize) -> Void = { _ in }
}

private struct VideoPlaybackSpeedMenu: View, Equatable {
    let selectedSpeed: VideoPlaybackSpeed
    let selectionHandler: VideoSpeedSelectionHandler

    nonisolated static func == (lhs: Self, rhs: Self) -> Bool {
        lhs.selectedSpeed == rhs.selectedSpeed && lhs.selectionHandler === rhs.selectionHandler
    }

    fileprivate static var labelMinWidth: CGFloat {
        if #available(iOS 26.0, macOS 26.0, *) {
            return 44
        }
        return 60
    }

    var body: some View {
        Menu {
            Picker(
                selection: Binding(
                    get: { selectedSpeed },
                    set: { selectionHandler.action($0) }
                )
            ) {
                ForEach(VideoPlaybackSpeed.allCases, id: \.self) { speed in
                    Text(verbatim: speed.label).tag(speed)
                }
            } label: {
                Text("media_playback_speed", bundle: FlareAppleUILocalization.bundle)
            }
        } label: {
            Text(verbatim: selectedSpeed.label)
                .font(.caption.weight(.semibold))
                .monospacedDigit()
                .lineLimit(1)
                .fixedSize(horizontal: true, vertical: false)
                .frame(minWidth: Self.labelMinWidth)
                .frame(height: 24)
                .contentShape(Rectangle())
        }
        .accessibilityLabel(Text("media_playback_speed", bundle: FlareAppleUILocalization.bundle))
        .accessibilityValue(Text(verbatim: selectedSpeed.label))
        .accessibilityIdentifier("video-playback-speed")
        .buttonStyle(.plain)
        .flareOnGeometry({ proxy in
            proxy.size
        }, action: { size in
            selectionHandler.onCapsuleSizeChange(size)
        })
        .frame(minHeight: 44)
        .contentShape(Rectangle())
    }
}

public struct StatusMediaVideoView: View {
    @Environment(\.scenePhase) private var scenePhase
    @Environment(\.videoPlaybackPresentation) private var presentation
    @State private var fallbackPresentation = VideoPlaybackPresentation()
    @Binding private var play: Bool
    @Binding private var videoState: VideoState
    private let timeSource: VideoTimeSource
    @Binding private var playbackRate: Float
    @State private var playbackResumeTask: Task<Void, Never>?
    @State private var fastPlaybackWasPlaying = false
    @State private var isFastPlaybackActive = false
    @State private var seekFeedback: SeekFeedback?
    @State private var seekFeedbackOpacity: Double = 0
    @State private var seekFeedbackTask: Task<Void, Never>?
    @State private var session = VideoPlaybackSession()
    private let data: UiMediaVideo
    private let seekInterval: Double = 5
    private let normalPlaybackRate: Float
    private let fastPlaybackRate: Float = 2
    private let onFastPlaybackChanged: ((Bool) -> Void)?

    private init(
        data: UiMediaVideo,
        play: Binding<Bool>,
        videoState: Binding<VideoState>,
        timeSource: VideoTimeSource,
        playbackRate: Binding<Float>,
        normalPlaybackRate: Float,
        onFastPlaybackChanged: ((Bool) -> Void)?
    ) {
        self.data = data
        self._play = play
        self._videoState = videoState
        self.timeSource = timeSource
        self._playbackRate = playbackRate
        self.normalPlaybackRate = normalPlaybackRate
        self.onFastPlaybackChanged = onFastPlaybackChanged
    }

    public init(
        data: UiMediaVideo,
        play: Binding<Bool>,
        videoState: Binding<VideoState>,
        time: Binding<CMTime>,
        playbackRate: Binding<Float>,
        normalPlaybackRate: Float = 1,
        onFastPlaybackChanged: ((Bool) -> Void)? = nil
    ) {
        self.init(
            data: data,
            play: play,
            videoState: videoState,
            timeSource: VideoTimeSource(binding: time),
            playbackRate: playbackRate,
            normalPlaybackRate: normalPlaybackRate,
            onFastPlaybackChanged: onFastPlaybackChanged
        )
    }

    public init(
        data: UiMediaVideo,
        play: Binding<Bool>,
        videoState: Binding<VideoState>,
        timeStore: VideoPlaybackTimeStore,
        playbackRate: Binding<Float>,
        normalPlaybackRate: Float = 1,
        onFastPlaybackChanged: ((Bool) -> Void)? = nil
    ) {
        self.init(
            data: data,
            play: play,
            videoState: videoState,
            timeSource: VideoTimeSource(store: timeStore, url: data.url),
            playbackRate: playbackRate,
            normalPlaybackRate: normalPlaybackRate,
            onFastPlaybackChanged: onFastPlaybackChanged
        )
    }

    public var body: some View {
        // iOS 15 回退：@Perceptible 属性必须在 withPerceptionTracking 作用域内读取才会被登记。
        WithPerceptionTracking {
            Group {
                #if os(iOS)
                content
                #else
                Color.clear
                    .overlay {
                        NetworkImage(data: data.preview)
                            .scaledToFit()
                            .allowsHitTesting(false)
                    }
                    .clipped()
                    .overlay { player }
                #endif
            }
            .overlay {
                if case .error(let error) = session.state {
                    Text(error.localizedDescription)
                        .font(.callout)
                        .foregroundStyle(.white)
                        .padding(12)
                        .background(.black.opacity(0.75), in: RoundedRectangle(cornerRadius: 8))
                        .padding()
                        .allowsHitTesting(false)
                }
            }
            .onAppear {
                playbackRate = normalPlaybackRate
                if presentation == nil {
                    fallbackPresentation.setSuspended(scenePhase != .active)
                    fallbackPresentation.begin()
                }
                updatePlayback()
            }
            .backportOnChange(of: play) { _, _ in updatePlayback() }
            .backportOnChange(of: scenePhase) { _, phase in
                if phase != .active { endFastPlayback() }
                if presentation == nil { fallbackPresentation.setSuspended(phase != .active) }
            }
            .backportOnChange(of: playbackRate) { _, _ in updatePlayback() }
            .backportOnChange(of: normalPlaybackRate) { _, rate in
                if !isFastPlaybackActive { playbackRate = rate }
            }
            .backportOnChange(of: data.url) { _, _ in
                session.detach()
                updatePlayback()
            }
            .backportOnChange(of: timeSource.currentTime) { _, target in
                if target == timeSource.currentTime, session.mediaURL == data.url,
                   target.seconds.isFinite, abs(session.position - target.seconds) > 0.5 {
                    session.seek(to: target.seconds)
                }
            }
            .onReceive(session.updates) { _ in
                if videoState != session.state {
                    videoState = session.state
                }
                #if os(macOS)
                if session.player != nil {
                    switch session.state {
                    case .playing: if !play { play = true }
                    case .paused: if play { play = false }
                    default: break
                    }
                }
                #endif
                let currentSeconds = timeSource.currentTime.seconds
                if abs((currentSeconds.isFinite ? currentSeconds : 0) - session.position) > 0.05 {
                    timeSource.setTime(CMTime(seconds: session.position, preferredTimescale: 600))
                }
            }
            .onDisappear {
                endFastPlayback()
                let currentTime = timeSource.currentTime
                if session.mediaURL == data.url, currentTime.seconds.isFinite,
                   abs(session.position - currentTime.seconds) > 0.5 {
                    session.seek(to: currentTime.seconds)
                }
                (presentation ?? fallbackPresentation).release(session)
                if presentation == nil { fallbackPresentation.end() }
            }
        }
    }

    private func updatePlayback() {
        (presentation ?? fallbackPresentation).update(
            session, media: data,
            playing: play, rate: playbackRate
        )
    }

    #if os(iOS)
    @ViewBuilder
    private var content: some View {
        Color.black
            .overlay {
                if !session.hasDisplayedFrame {
                    NetworkImage(data: data.preview)
                        .scaledToFit()
                        .allowsHitTesting(false)
                }
            }
            .clipped()
            .overlay {
                player
            }
            .overlay {
                VideoGestureOverlay(
                    onDoubleTap: { x, width in
                        if x < width / 2 {
                            seek(by: -seekInterval)
                            showSeekFeedback(.backward)
                        } else {
                            seek(by: seekInterval)
                            showSeekFeedback(.forward)
                        }
                    },
                    onLongPressChanged: { pressing in
                        if pressing {
                            beginFastPlayback()
                        } else {
                            endFastPlayback()
                        }
                    }
                )
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .accessibilityHidden(true)
            }
            .overlay {
                if let seekFeedback {
                    HStack {
                        if seekFeedback == .forward {
                            Spacer()
                        }
                        Image(systemName: seekFeedback.iconName)
                            .font(.system(size: 44, weight: .semibold))
                            .foregroundStyle(.white)
                            .padding(20)
                            .background(.black.opacity(0.55), in: Circle())
                        if seekFeedback == .backward {
                            Spacer()
                        }
                    }
                    .padding(.horizontal, 56)
                    .opacity(seekFeedbackOpacity)
                    .allowsHitTesting(false)
                }
            }
            .onDisappear {
                endFastPlayback()
                seekFeedbackTask?.cancel()
            }
    }
    #endif

    @ViewBuilder
    private var player: some View {
        if let player = session.player {
            #if os(iOS)
            InlineAVPlayerView(player: player, videoGravity: .resizeAspect,
                               canDisplayFrame: session.hasRestoredPosition, onReady: session.surfaceReady)
                .id(data.url)
                .allowsHitTesting(false)
            #elseif os(macOS)
            MacAVPlayerView(player: player, videoGravity: .resizeAspect, showsControls: true,
                            canDisplayFrame: session.hasRestoredPosition, onReady: session.surfaceReady)
                .id(data.url)
            #endif
        }
    }

    private func seek(by offset: Double) {
        let current = timeSource.currentTime.seconds
        let currentSeconds = current.isFinite ? current : 0
        let target: Double
        if let duration {
            target = min(max(currentSeconds + offset, 0), duration)
        } else {
            target = max(currentSeconds + offset, 0)
        }
        timeSource.setTime(CMTime(seconds: target, preferredTimescale: 600))
    }

    private func showSeekFeedback(_ feedback: SeekFeedback) {
        seekFeedbackTask?.cancel()
        seekFeedback = feedback
        seekFeedbackOpacity = 0
        withAnimation(.easeOut(duration: 0.12)) {
            seekFeedbackOpacity = 1
        }
        seekFeedbackTask = Task { @MainActor in
            try? await Task.sleep(nanoseconds: 260_000_000)
            guard !Task.isCancelled else { return }
            withAnimation(.easeIn(duration: 0.22)) {
                seekFeedbackOpacity = 0
            }
            try? await Task.sleep(nanoseconds: 240_000_000)
            guard !Task.isCancelled else { return }
            seekFeedback = nil
        }
    }

    private var duration: Double? {
        switch videoState {
        case .playing(let duration), .paused(let duration):
            return duration > 0 ? duration : nil
        default:
            return nil
        }
    }

    private func beginFastPlayback() {
        guard !isFastPlaybackActive else { return }
        fastPlaybackWasPlaying = play
        playbackResumeTask?.cancel()
        play = false
        playbackRate = fastPlaybackRate
        isFastPlaybackActive = true
        onFastPlaybackChanged?(true)
        playbackResumeTask = Task { @MainActor in
            try? await Task.sleep(nanoseconds: 16_000_000)
            guard !Task.isCancelled else { return }
            play = true
        }
    }

    private func endFastPlayback() {
        playbackResumeTask?.cancel()
        playbackResumeTask = nil
        guard isFastPlaybackActive else { return }
        let shouldResume = fastPlaybackWasPlaying
        play = false
        playbackRate = normalPlaybackRate
        if shouldResume {
            playbackResumeTask = Task { @MainActor in
                try? await Task.sleep(nanoseconds: 16_000_000)
                guard !Task.isCancelled else { return }
                play = true
            }
        }
        isFastPlaybackActive = false
        onFastPlaybackChanged?(false)
    }
}

private enum SeekFeedback {
    case backward
    case forward

    var iconName: String {
        switch self {
        case .backward:
            return "gobackward.5"
        case .forward:
            return "goforward.5"
        }
    }
}

#if os(iOS)
private struct VideoGestureOverlay: UIViewRepresentable {
    let onDoubleTap: (CGFloat, CGFloat) -> Void
    let onLongPressChanged: (Bool) -> Void

    func makeUIView(context: Context) -> UIView {
        let view = UIView()
        view.backgroundColor = .clear
        context.coordinator.installGestures(from: view)
        return view
    }

    func updateUIView(_ uiView: UIView, context: Context) {
        context.coordinator.onDoubleTap = onDoubleTap
        context.coordinator.onLongPressChanged = onLongPressChanged
    }

    static func dismantleUIView(_ uiView: UIView, coordinator: Coordinator) {
        coordinator.uninstallGestures()
    }

    func makeCoordinator() -> Coordinator {
        Coordinator(onDoubleTap: onDoubleTap, onLongPressChanged: onLongPressChanged)
    }

    final class Coordinator: NSObject, UIGestureRecognizerDelegate {
        var onDoubleTap: (CGFloat, CGFloat) -> Void
        var onLongPressChanged: (Bool) -> Void
        private weak var sourceView: UIView?
        private var doubleTapRecognizer: UITapGestureRecognizer?
        private var longPressRecognizer: UILongPressGestureRecognizer?
        private var longPressBeganInside = false

        init(
            onDoubleTap: @escaping (CGFloat, CGFloat) -> Void,
            onLongPressChanged: @escaping (Bool) -> Void
        ) {
            self.onDoubleTap = onDoubleTap
            self.onLongPressChanged = onLongPressChanged
        }

        func installGestures(from view: UIView) {
            guard sourceView !== view else { return }
            uninstallGestures()
            sourceView = view

            let doubleTap = UITapGestureRecognizer(target: self, action: #selector(handleDoubleTap(_:)))
            doubleTap.numberOfTapsRequired = 2
            doubleTap.cancelsTouchesInView = false
            doubleTap.delegate = self

            let longPress = UILongPressGestureRecognizer(target: self, action: #selector(handleLongPress(_:)))
            longPress.minimumPressDuration = 0.35
            longPress.allowableMovement = 80
            longPress.cancelsTouchesInView = false
            longPress.delegate = self

            // Let UIKit hit testing exclude controls and panels above the video.
            view.addGestureRecognizer(doubleTap)
            view.addGestureRecognizer(longPress)
            doubleTapRecognizer = doubleTap
            longPressRecognizer = longPress
        }

        func uninstallGestures() {
            if let doubleTapRecognizer {
                sourceView?.removeGestureRecognizer(doubleTapRecognizer)
            }
            if let longPressRecognizer {
                sourceView?.removeGestureRecognizer(longPressRecognizer)
            }
            sourceView = nil
            doubleTapRecognizer = nil
            longPressRecognizer = nil
            longPressBeganInside = false
        }

        @objc func handleDoubleTap(_ recognizer: UITapGestureRecognizer) {
            guard recognizer.state == .ended,
                  let sourceView,
                  let location = localLocation(from: recognizer, in: sourceView) else { return }
            onDoubleTap(location.x, sourceView.bounds.width)
        }

        @objc func handleLongPress(_ recognizer: UILongPressGestureRecognizer) {
            guard let sourceView else { return }

            switch recognizer.state {
            case .began:
                longPressBeganInside = localLocation(from: recognizer, in: sourceView) != nil
                if longPressBeganInside {
                    onLongPressChanged(true)
                }
            case .ended, .cancelled, .failed:
                if longPressBeganInside {
                    onLongPressChanged(false)
                }
                longPressBeganInside = false
            default:
                break
            }
        }

        func gestureRecognizer(
            _ gestureRecognizer: UIGestureRecognizer,
            shouldRecognizeSimultaneouslyWith otherGestureRecognizer: UIGestureRecognizer
        ) -> Bool {
            // A held press must not also toggle the viewer controls when released.
            !((gestureRecognizer is UILongPressGestureRecognizer && otherGestureRecognizer is UITapGestureRecognizer)
                || (gestureRecognizer is UITapGestureRecognizer && otherGestureRecognizer is UILongPressGestureRecognizer))
        }

        private func localLocation(
            from recognizer: UIGestureRecognizer,
            in sourceView: UIView
        ) -> CGPoint? {
            let point = recognizer.location(in: sourceView)
            return sourceView.bounds.contains(point) ? point : nil
        }
    }
}
#endif

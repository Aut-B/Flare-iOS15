import CoreGraphics
import Foundation

nonisolated public enum VideoScrubberPhase: Equatable, Sendable {
    case idle
    case pendingTap
    case scrubbing
}

nonisolated public struct VideoScrubberUpdate: Equatable, Sendable {
    public let progress: Double
    public let overscrollOffset: CGFloat
    public let heightCompression: CGFloat
    public let hapticTriggered: Bool

    public init(
        progress: Double,
        overscrollOffset: CGFloat,
        heightCompression: CGFloat,
        hapticTriggered: Bool
    ) {
        self.progress = progress
        self.overscrollOffset = overscrollOffset
        self.heightCompression = heightCompression
        self.hapticTriggered = hapticTriggered
    }
}

nonisolated public struct VideoScrubberEndResult: Equatable, Sendable {
    public let progress: Double
    public let didCommit: Bool

    public init(progress: Double, didCommit: Bool) {
        self.progress = progress
        self.didCommit = didCommit
    }
}

nonisolated public struct VideoScrubberEngine: Equatable, Sendable {
    public static let tapThresholdPoints: CGFloat = 8
    public static let halfSpeedVerticalDistance: CGFloat = 44
    public static let fineSpeedVerticalDistance: CGFloat = 96
    public static let edgeRearmThreshold: Double = 0.03
    public static let maxOverscrollStretch: CGFloat = 7
    public static let overscrollResistance: CGFloat = 60
    public static let maxHeightCompression: CGFloat = 1.5

    public private(set) var phase: VideoScrubberPhase = .idle
    public private(set) var progress: Double = 0
    public private(set) var startProgress: Double = 0
    public private(set) var overscrollOffset: CGFloat = 0
    public private(set) var heightCompression: CGFloat = 0

    private var startPoint: CGPoint = .zero
    private var lastPoint: CGPoint = .zero
    private var overscrollExcess: CGFloat = 0
    private var startEdgeArmed = false
    private var endEdgeArmed = false

    public init() {}

    public static func speedMultiplier(verticalDistance: CGFloat) -> Double {
        guard verticalDistance.isFinite else { return 1.0 }
        let distance = abs(verticalDistance)
        if distance >= fineSpeedVerticalDistance {
            return 0.25
        }
        if distance >= halfSpeedVerticalDistance {
            return 0.5
        }
        return 1.0
    }

    public static func dampedStretch(excess: CGFloat) -> CGFloat {
        guard excess.isFinite else { return 0 }
        let magnitude = abs(excess)
        guard magnitude > 0 else { return 0 }
        return maxOverscrollStretch * (1 - exp(-magnitude / overscrollResistance))
    }

    public static func accessibleStep(duration: Double) -> Double {
        guard duration.isFinite, duration > 0 else { return 0 }
        return max(5, duration * 0.05)
    }

    public mutating func begin(at point: CGPoint, currentProgress: Double) {
        let clamped = Self.clampProgress(currentProgress)
        phase = .pendingTap
        startPoint = Self.sanitizedPoint(point)
        lastPoint = startPoint
        startProgress = clamped
        progress = clamped
        overscrollExcess = 0
        overscrollOffset = 0
        heightCompression = 0
        startEdgeArmed = clamped > Self.edgeRearmThreshold
        endEdgeArmed = clamped < (1 - Self.edgeRearmThreshold)
    }

    public mutating func update(
        to point: CGPoint,
        trackMidY: CGFloat,
        trackWidth: CGFloat
    ) -> VideoScrubberUpdate {
        guard phase != .idle,
              trackWidth.isFinite, trackWidth > 0,
              point.x.isFinite, point.y.isFinite,
              trackMidY.isFinite else {
            return VideoScrubberUpdate(
                progress: progress,
                overscrollOffset: overscrollOffset,
                heightCompression: heightCompression,
                hapticTriggered: false
            )
        }

        let dx: CGFloat
        if phase == .pendingTap {
            let travel = hypot(point.x - startPoint.x, point.y - startPoint.y)
            guard travel >= Self.tapThresholdPoints else {
                return VideoScrubberUpdate(
                    progress: progress,
                    overscrollOffset: 0,
                    heightCompression: 0,
                    hapticTriggered: false
                )
            }
            phase = .scrubbing
            dx = point.x - startPoint.x
        } else {
            dx = point.x - lastPoint.x
        }
        lastPoint = point

        let multiplier = Self.speedMultiplier(verticalDistance: abs(point.y - trackMidY))
        let candidate = progress + (Double(dx / trackWidth) * multiplier)

        if candidate <= 0 {
            progress = 0
            if candidate < 0 {
                overscrollExcess = min(overscrollExcess, 0) + CGFloat(candidate) * trackWidth
            } else if dx > 0 {
                overscrollExcess = 0
            }
        } else if candidate >= 1 {
            progress = 1
            if candidate > 1 {
                overscrollExcess = max(overscrollExcess, 0) + CGFloat(candidate - 1) * trackWidth
            } else if dx < 0 {
                overscrollExcess = 0
            }
        } else {
            progress = candidate
            overscrollExcess = 0
        }

        let stretch = Self.dampedStretch(excess: overscrollExcess)
        if overscrollExcess < 0 {
            overscrollOffset = -stretch
        } else if overscrollExcess > 0 {
            overscrollOffset = stretch
        } else {
            overscrollOffset = 0
        }
        heightCompression = Self.maxOverscrollStretch > 0
            ? (stretch / Self.maxOverscrollStretch) * Self.maxHeightCompression
            : 0

        if progress >= Self.edgeRearmThreshold {
            startEdgeArmed = true
        }
        if progress <= 1 - Self.edgeRearmThreshold {
            endEdgeArmed = true
        }

        var hapticTriggered = false
        if progress == 0, startEdgeArmed {
            hapticTriggered = true
            startEdgeArmed = false
        } else if progress == 1, endEdgeArmed {
            hapticTriggered = true
            endEdgeArmed = false
        }

        return VideoScrubberUpdate(
            progress: progress,
            overscrollOffset: overscrollOffset,
            heightCompression: heightCompression,
            hapticTriggered: hapticTriggered
        )
    }

    public mutating func end(at point: CGPoint, trackWidth: CGFloat) -> VideoScrubberEndResult {
        guard phase != .idle else {
            return VideoScrubberEndResult(progress: progress, didCommit: false)
        }
        if phase == .pendingTap,
           trackWidth.isFinite, trackWidth > 0,
           point.x.isFinite {
            progress = Self.clampProgress(Double(point.x / trackWidth))
        }
        phase = .idle
        overscrollExcess = 0
        overscrollOffset = 0
        heightCompression = 0
        return VideoScrubberEndResult(progress: progress, didCommit: true)
    }

    public mutating func cancel() -> Double {
        progress = startProgress
        phase = .idle
        overscrollExcess = 0
        overscrollOffset = 0
        heightCompression = 0
        return startProgress
    }

    private static func clampProgress(_ value: Double) -> Double {
        guard value.isFinite else { return 0 }
        return min(max(value, 0), 1)
    }

    private static func sanitizedPoint(_ point: CGPoint) -> CGPoint {
        CGPoint(
            x: point.x.isFinite ? point.x : 0,
            y: point.y.isFinite ? point.y : 0
        )
    }
}

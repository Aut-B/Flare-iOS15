import CoreGraphics
import XCTest

final class VideoScrubberEngineTests: XCTestCase {
    func testTapWithinThresholdJumpsDirectlyToTappedFractionWithoutHaptic() {
        var engine = VideoScrubberEngine()
        engine.begin(at: CGPoint(x: 150, y: 22), currentProgress: 0.2)
        let move = engine.update(to: CGPoint(x: 154, y: 22), trackMidY: 22, trackWidth: 200)
        XCTAssertEqual(engine.phase, .pendingTap)
        XCTAssertEqual(move.progress, 0.2, accuracy: 0.0001)
        XCTAssertFalse(move.hapticTriggered)

        let end = engine.end(at: CGPoint(x: 154, y: 22), trackWidth: 200)
        XCTAssertTrue(end.didCommit)
        XCTAssertEqual(end.progress, 0.77, accuracy: 0.0001)
        XCTAssertEqual(engine.phase, .idle)
        XCTAssertEqual(engine.overscrollOffset, 0)
    }

    func testHorizontalDragUsesRelativeDeltaFromStartingProgress() {
        var engine = VideoScrubberEngine()
        engine.begin(at: CGPoint(x: 20, y: 22), currentProgress: 0.5)
        let update = engine.update(to: CGPoint(x: 70, y: 22), trackMidY: 22, trackWidth: 200)
        XCTAssertEqual(engine.phase, .scrubbing)
        // +50pt over 200pt at 1x = +0.25 from 0.5 -> 0.75
        XCTAssertEqual(update.progress, 0.75, accuracy: 0.0001)
        XCTAssertFalse(update.hapticTriggered)
    }

    func testVerticalDistanceAppliesFineScrubbingSpeedTiers() {
        XCTAssertEqual(VideoScrubberEngine.speedMultiplier(verticalDistance: 0), 1.0)
        XCTAssertEqual(VideoScrubberEngine.speedMultiplier(verticalDistance: 43.9), 1.0)
        XCTAssertEqual(VideoScrubberEngine.speedMultiplier(verticalDistance: 44), 0.5)
        XCTAssertEqual(VideoScrubberEngine.speedMultiplier(verticalDistance: 95.9), 0.5)
        XCTAssertEqual(VideoScrubberEngine.speedMultiplier(verticalDistance: 96), 0.25)

        var engine = VideoScrubberEngine()
        engine.begin(at: CGPoint(x: 100, y: 22), currentProgress: 0.5)
        // Move vertically to fine tier (y = 130, dist = 108 >= 96 -> 0.25x) and +40pt horizontally
        let update = engine.update(to: CGPoint(x: 140, y: 130), trackMidY: 22, trackWidth: 200)
        // +40 / 200 * 0.25 = +0.05 -> 0.55
        XCTAssertEqual(update.progress, 0.55, accuracy: 0.0001)
    }

    func testEdgeHapticFiresOncePerCrossingAndRearmsOnlyAfterMovingThreePercentAway() {
        var engine = VideoScrubberEngine()
        engine.begin(at: CGPoint(x: 100, y: 22), currentProgress: 0.9)

        let hitEnd = engine.update(to: CGPoint(x: 140, y: 22), trackMidY: 22, trackWidth: 200)
        XCTAssertEqual(hitEnd.progress, 1.0)
        XCTAssertTrue(hitEnd.hapticTriggered)
        XCTAssertGreaterThan(hitEnd.overscrollOffset, 0)
        XCTAssertLessThanOrEqual(hitEnd.overscrollOffset, VideoScrubberEngine.maxOverscrollStretch)

        // Continuing outward must not re-trigger haptic
        let moreOutward = engine.update(to: CGPoint(x: 200, y: 22), trackMidY: 22, trackWidth: 200)
        XCTAssertEqual(moreOutward.progress, 1.0)
        XCTAssertFalse(moreOutward.hapticTriggered)

        // Reversing inward must immediately leave 1.0 (zero dead-zone) and clear overscroll
        let backSmall = engine.update(to: CGPoint(x: 196, y: 22), trackMidY: 22, trackWidth: 200)
        XCTAssertEqual(backSmall.progress, 0.98, accuracy: 0.0001)
        XCTAssertEqual(backSmall.overscrollOffset, 0)

        // Returning to 1.0 from 0.98 (< 3% away) must NOT re-trigger haptic
        let rehitTooSoon = engine.update(to: CGPoint(x: 204, y: 22), trackMidY: 22, trackWidth: 200)
        XCTAssertEqual(rehitTooSoon.progress, 1.0)
        XCTAssertFalse(rehitTooSoon.hapticTriggered)

        // Moving >= 3% away (to <= 0.97) re-arms the edge
        let backEnough = engine.update(to: CGPoint(x: 194, y: 22), trackMidY: 22, trackWidth: 200)
        XCTAssertEqual(backEnough.progress, 0.95, accuracy: 0.0001)

        let rehitArmed = engine.update(to: CGPoint(x: 210, y: 22), trackMidY: 22, trackWidth: 200)
        XCTAssertEqual(rehitArmed.progress, 1.0)
        XCTAssertTrue(rehitArmed.hapticTriggered)
    }

    func testStartingAlreadyAtEdgeDoesNotFireSpuriousHapticOnOutwardDrag() {
        var engine = VideoScrubberEngine()
        engine.begin(at: CGPoint(x: 200, y: 22), currentProgress: 1.0)
        let outward = engine.update(to: CGPoint(x: 240, y: 22), trackMidY: 22, trackWidth: 200)
        XCTAssertEqual(outward.progress, 1.0)
        XCTAssertFalse(outward.hapticTriggered)
        XCTAssertGreaterThan(outward.overscrollOffset, 0)

        var leftEngine = VideoScrubberEngine()
        leftEngine.begin(at: CGPoint(x: 0, y: 22), currentProgress: 0.0)
        let leftOutward = leftEngine.update(to: CGPoint(x: -40, y: 22), trackMidY: 22, trackWidth: 200)
        XCTAssertEqual(leftOutward.progress, 0.0)
        XCTAssertFalse(leftOutward.hapticTriggered)
        XCTAssertLessThan(leftOutward.overscrollOffset, 0)
    }

    func testCancelRevertsToStartProgressAndClearsVisualState() {
        var engine = VideoScrubberEngine()
        engine.begin(at: CGPoint(x: 50, y: 22), currentProgress: 0.3)
        _ = engine.update(to: CGPoint(x: 250, y: 22), trackMidY: 22, trackWidth: 200)
        XCTAssertEqual(engine.progress, 1.0)
        XCTAssertGreaterThan(engine.overscrollOffset, 0)

        let reverted = engine.cancel()
        XCTAssertEqual(reverted, 0.3, accuracy: 0.0001)
        XCTAssertEqual(engine.phase, .idle)
        XCTAssertEqual(engine.progress, 0.3, accuracy: 0.0001)
        XCTAssertEqual(engine.overscrollOffset, 0)
        XCTAssertEqual(engine.heightCompression, 0)
    }

    func testZeroOrNonFiniteTrackWidthAndProgressNeverProduceNaN() {
        var engine = VideoScrubberEngine()
        engine.begin(at: CGPoint(x: 10, y: 22), currentProgress: .nan)
        XCTAssertEqual(engine.progress, 0)

        let update = engine.update(to: CGPoint(x: 50, y: 22), trackMidY: 22, trackWidth: 0)
        XCTAssertTrue(update.progress.isFinite)
        XCTAssertEqual(update.progress, 0)
        XCTAssertEqual(update.overscrollOffset, 0)

        let end = engine.end(at: CGPoint(x: 50, y: 22), trackWidth: 0)
        XCTAssertTrue(end.progress.isFinite)
        XCTAssertEqual(end.progress, 0)
    }

    func testAccessibleStepUsesAtLeastFiveSecondsOrFivePercentOfDuration() {
        XCTAssertEqual(VideoScrubberEngine.accessibleStep(duration: 0), 0)
        XCTAssertEqual(VideoScrubberEngine.accessibleStep(duration: 30), 5)
        XCTAssertEqual(VideoScrubberEngine.accessibleStep(duration: 600), 30)
    }
}

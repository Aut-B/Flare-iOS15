import AVFoundation
import Combine
import FlareAppleUI
import ObjectiveC
import SwiftUI
import UIKit
import XCTest
import KotlinSharedUI

@MainActor
final class VideoControlViewTests: XCTestCase {
    func testLoadingAfterSeekPreservesProgressAndDuration() async throws {
        let fixture = try await Fixture()
        defer { fixture.close() }
        fixture.state.time = CMTime(seconds: 45, preferredTimescale: 600)
        try await fixture.settle()
        // Normalized midpoint for 45 of 90 seconds.
        XCTAssertEqual(try fixture.scrubber().progress, 0.5, accuracy: 0.001)

        fixture.state.isPlaying = true
        fixture.state.videoState = .loading
        try await fixture.settle()
        XCTAssertEqual(try fixture.scrubber().progress, 0.5, accuracy: 0.001)

        fixture.state.videoState = .playing(90)
        try await fixture.settle()
        XCTAssertGreaterThanOrEqual(try fixture.scrubber().progress, 0.5)
    }

    func testActualDurationChangesStillClampProgress() async throws {
        let fixture = try await Fixture()
        defer { fixture.close() }
        fixture.state.time = CMTime(seconds: 45, preferredTimescale: 600)
        try await fixture.settle()

        fixture.state.videoState = .paused(30)
        try await fixture.settle()
        XCTAssertEqual(try fixture.scrubber().progress, 1, accuracy: 0.001)
        fixture.state.videoState = .loading
        try await fixture.settle()
        XCTAssertEqual(try fixture.scrubber().progress, 1, accuracy: 0.001)

        fixture.state.videoState = .paused(60)
        try await fixture.settle()
        XCTAssertEqual(try fixture.scrubber().progress, 0.5, accuracy: 0.001)
    }

    func testNewMediaStartsWithoutThePreviousDurationAndLearnsItsOwn() async throws {
        let fixture = try await Fixture(videoState: .loading)
        defer { fixture.close() }
        let initialLoadingProgress = try fixture.scrubber().progress

        fixture.state.videoState = .paused(90)
        try await fixture.settle()
        fixture.state.videoState = .loading
        try await fixture.settle()
        XCTAssertEqual(try fixture.scrubber().progress, 0.111_111, accuracy: 0.001)

        fixture.state.mediaID += 1
        try await fixture.settle()
        XCTAssertEqual(try fixture.scrubber().progress, initialLoadingProgress, accuracy: 0.001)
        fixture.state.videoState = .paused(20)
        try await fixture.settle()
        XCTAssertEqual(try fixture.scrubber().progress, 0.5, accuracy: 0.001)
    }

    func testPlaybackProgressUpdatesDoNotRebuildOpenSpeedMenu() async throws {
        let fixture = try await Fixture(videoState: .playing(90))
        defer { fixture.close() }
        fixture.state.isPlaying = true
        try await fixture.settle()

        let speedButton = try fixture.speedButton()
        let interaction = try XCTUnwrap(speedButton.contextMenuInteraction)
        fixture.presentMenu(interaction, from: speedButton)
        defer { interaction.dismissMenu() }
        // Wait for the initial open animation to settle to the steady 10 menu rows.
        for _ in 0..<20 {
            try await Task.sleep(for: .milliseconds(50))
            if fixture.menuCellPointers().count == VideoPlaybackSpeed.allCases.count { break }
        }

        let initialProgress = try fixture.scrubber().progress
        let baseSeconds = max(fixture.state.time.seconds, initialProgress * 90)
        let observer = VisibleMenuUpdateObserver()
        observer.start()
        defer { observer.stop() }

        let initialCells = fixture.menuCellPointers()
        XCTAssertEqual(initialCells.count, VideoPlaybackSpeed.allCases.count)

        var cellSnapshots: [Set<UInt>] = [initialCells]
        for tick in 1...4 {
            try await Task.sleep(for: .milliseconds(250))
            fixture.state.videoState = .playing(90)
            fixture.state.time = CMTime(seconds: baseSeconds + Double(tick) * 0.5, preferredTimescale: 600)
            try await fixture.settle()
            cellSnapshots.append(fixture.menuCellPointers())
        }

        XCTAssertEqual(observer.updateCount, 0, "Playing progress ticks must not rebuild an open speed menu")
        for snapshot in cellSnapshots {
            XCTAssertEqual(snapshot, initialCells, "Menu cells must not be torn down and recreated while playing")
        }
        XCTAssertGreaterThan(try fixture.scrubber().progress, initialProgress, "Playback scrubber must keep advancing")
    }

    func testSpeedMenuUpdatesWhenSelectedSpeedChangesAndUsesLatestHandler() async throws {
        let fixture = try await Fixture(videoState: .playing(90))
        defer { fixture.close() }
        fixture.state.isPlaying = true
        try await fixture.settle()

        let speedButton = try fixture.speedButton()
        let interaction = try XCTUnwrap(speedButton.contextMenuInteraction)

        var handledGenerations: [Int] = []
        fixture.state.selectionGeneration = 1
        fixture.state.onSelection = { generation, speed in
            handledGenerations.append(generation)
            fixture.state.selectedSpeed = speed
        }
        fixture.state.time = CMTime(seconds: 12, preferredTimescale: 600)
        try await fixture.settle()

        // Re-render with a newer handler closure while selectedSpeed stays .normal.
        fixture.state.selectionGeneration = 2
        fixture.state.time = CMTime(seconds: 13, preferredTimescale: 600)
        try await fixture.settle()

        fixture.presentMenu(interaction, from: speedButton)
        defer { interaction.dismissMenu() }
        for _ in 0..<20 {
            try await Task.sleep(for: .milliseconds(50))
            if fixture.menuCellPointers().count == VideoPlaybackSpeed.allCases.count { break }
        }

        let liveMenu = try XCTUnwrap(fixture.livePresentedMenu(from: interaction))
        XCTAssertEqual(fixture.menuAction(titled: "1×", in: liveMenu)?.state, .on)
        XCTAssertEqual(fixture.menuAction(titled: "2×", in: liveMenu)?.state, .off)

        let doubleAction = try XCTUnwrap(fixture.menuAction(titled: "2×", in: liveMenu))
        doubleAction.performWithSender(nil, target: nil)
        try await fixture.settle()

        XCTAssertEqual(handledGenerations, [2], "Speed menu must invoke the latest selection closure without rebuilding on playback ticks")
        XCTAssertEqual(fixture.state.selectedSpeed, .double)

        let updatedMenu = try XCTUnwrap(fixture.livePresentedMenu(from: interaction))
        XCTAssertEqual(fixture.menuAction(titled: "2×", in: updatedMenu)?.state, .on)
        XCTAssertEqual(fixture.menuAction(titled: "1×", in: updatedMenu)?.state, .off)
    }

    func testPlaybackTimeStoreUpdatesScrubberWithoutReevaluatingParentView() async throws {
        let store = VideoPlaybackTimeStore()
        let url = "https://example.invalid/playback-store-test-\(UUID()).mp4"
        store.setTime(CMTime(seconds: 10, preferredTimescale: 600), for: url)
        let counter = BodyEvaluationCounter()
        let hosted = try await HostedWindow(rootView: PlaybackStoreParentPage(store: store, url: url, counter: counter))
        defer { hosted.close() }

        let baselineBodyCount = counter.count
        store.setTime(CMTime(seconds: 45, preferredTimescale: 600), for: url)
        try await hosted.settle()
        store.setTime(CMTime(seconds: 60, preferredTimescale: 600), for: url)
        try await hosted.settle()

        XCTAssertEqual(counter.count, baselineBodyCount, "Updating VideoPlaybackTimeStore must not re-evaluate the parent viewer body")
        let scrubber = try XCTUnwrap(Self.findScrubber(in: hosted.host.view))
        XCTAssertEqual(scrubber.progress, 60.0 / 90.0, accuracy: 0.02)
    }

    func testFastPlaybackIndicatorReplacesSpeedMenuInlineWithoutChangingControlHeight() async throws {
        // Wide width (640pt): 1-row mode.
        do {
            let fixture = try await Fixture(videoState: .playing(90), width: 640)
            defer { fixture.close() }
            fixture.state.isPlaying = true
            fixture.state.selectedSpeed = .double
            try await fixture.settle()

            let scrubberBefore = try fixture.scrubber()
            let speedButtonBefore = try fixture.speedButton()
            let width = fixture.window.bounds.width
            let normalHeight = fixture.host.sizeThatFits(in: CGSize(width: width, height: 400)).height
            let speedFrameBefore = speedButtonBefore.convert(speedButtonBefore.bounds, to: fixture.window)
            let scrubberFrameBefore = scrubberBefore.convert(scrubberBefore.bounds, to: fixture.window)
            XCTAssertGreaterThanOrEqual(speedFrameBefore.minX, scrubberFrameBefore.maxX)

            // Baseline scrubber right edge when nothing occupies the trailing speed slot (animated video, not long-pressing).
            fixture.state.allowsSpeedSelection = false
            try await fixture.settle()
            XCTAssertNil(fixture.optionalSpeedButton())
            let animatedNormalHeight = fixture.host.sizeThatFits(in: CGSize(width: width, height: 400)).height
            let noTrailingControlScrubberMaxX = try fixture.scrubber().convert(try fixture.scrubber().bounds, to: fixture.window).maxX
            XCTAssertGreaterThan(noTrailingControlScrubberMaxX, scrubberFrameBefore.maxX + 40)

            // Animated video long-press: inline 2× badge occupies the trailing slot without growing height.
            fixture.state.isFastPlayback = true
            fixture.state.playbackRateOverride = 2
            try await fixture.settle()
            let animatedFastHeight = fixture.host.sizeThatFits(in: CGSize(width: width, height: 400)).height
            let animatedFastScrubberMaxX = try fixture.scrubber().convert(try fixture.scrubber().bounds, to: fixture.window).maxX
            XCTAssertEqual(animatedFastHeight, animatedNormalHeight, accuracy: 2)
            XCTAssertNil(fixture.optionalSpeedButton())
            XCTAssertLessThan(
                animatedFastScrubberMaxX,
                noTrailingControlScrubberMaxX - 40,
                "Animated videos must reserve the trailing slot for the inline fast playback badge during long press"
            )

            // Normal video (even when 2× is already selected): speed menu button is replaced inline by the fast playback badge.
            fixture.state.allowsSpeedSelection = true
            try await fixture.settle()
            let fastHeight = fixture.host.sizeThatFits(in: CGSize(width: width, height: 400)).height
            let fastScrubberMaxX = try fixture.scrubber().convert(try fixture.scrubber().bounds, to: fixture.window).maxX
            XCTAssertEqual(fastHeight, normalHeight, accuracy: 2, "Fast playback indicator must stay inline without growing control bar height")
            XCTAssertNil(fixture.optionalSpeedButton(), "Speed menu button should be replaced by the inline fast playback badge during long press")
            XCTAssertLessThan(
                fastScrubberMaxX,
                noTrailingControlScrubberMaxX - 40,
                "Inline fast playback badge must occupy the trailing speed slot during long press"
            )

            fixture.state.isFastPlayback = false
            fixture.state.playbackRateOverride = nil
            try await fixture.settle()

            XCTAssertNotNil(fixture.optionalSpeedButton(), "Speed menu button must return when long press ends")
        }

        // Compact portrait width (375pt): 2-row mode.
        do {
            let fixture = try await Fixture(videoState: .playing(90), width: 375)
            defer { fixture.close() }
            fixture.state.isPlaying = true
            fixture.state.selectedSpeed = .double
            try await fixture.settle()

            let width = fixture.window.bounds.width
            let normalHeight = fixture.host.sizeThatFits(in: CGSize(width: width, height: 400)).height
            let speedFrameBefore = try fixture.speedButton().convert(try fixture.speedButton().bounds, to: fixture.window)
            let scrubberFrameBefore = try fixture.scrubber().convert(try fixture.scrubber().bounds, to: fixture.window)
            XCTAssertGreaterThanOrEqual(speedFrameBefore.minY, scrubberFrameBefore.maxY - 1, "Row 2 speed button must sit below Row 1 scrubber in compact portrait mode")
            XCTAssertGreaterThanOrEqual(scrubberFrameBefore.width, 300, "Scrubber must keep full width in compact portrait mode")

            fixture.state.allowsSpeedSelection = false
            try await fixture.settle()
            XCTAssertNil(fixture.optionalSpeedButton())
            let animatedNormalHeight = fixture.host.sizeThatFits(in: CGSize(width: width, height: 400)).height
            let animatedScrubberWidth = try fixture.scrubber().convert(try fixture.scrubber().bounds, to: fixture.window).width
            XCTAssertGreaterThanOrEqual(animatedScrubberWidth, 300)

            fixture.state.isFastPlayback = true
            fixture.state.playbackRateOverride = 2
            try await fixture.settle()
            let animatedFastHeight = fixture.host.sizeThatFits(in: CGSize(width: width, height: 400)).height
            let animatedFastScrubberWidth = try fixture.scrubber().convert(try fixture.scrubber().bounds, to: fixture.window).width
            XCTAssertEqual(animatedFastHeight, animatedNormalHeight, accuracy: 1)
            XCTAssertGreaterThanOrEqual(animatedFastScrubberWidth, 300)
            XCTAssertNil(fixture.optionalSpeedButton())

            fixture.state.allowsSpeedSelection = true
            try await fixture.settle()
            let fastHeight = fixture.host.sizeThatFits(in: CGSize(width: width, height: 400)).height
            let fastScrubberWidth = try fixture.scrubber().convert(try fixture.scrubber().bounds, to: fixture.window).width
            XCTAssertEqual(fastHeight, normalHeight, accuracy: 1)
            XCTAssertGreaterThanOrEqual(fastScrubberWidth, 300)
            XCTAssertNil(fixture.optionalSpeedButton())
        }
    }

    func testCompactPortraitLayoutNeverCollapsesScrubberOnNarrowWidthLargeFontAndLongDuration() async throws {
        let fixture = try await Fixture(
            videoState: .paused(5025),
            width: 320,
            dynamicTypeSize: .accessibility3
        )
        defer { fixture.close() }
        fixture.state.selectedSpeed = .threeQuarters
        try await fixture.settle()

        let scrubberFrame = try fixture.scrubber().convert(try fixture.scrubber().bounds, to: fixture.window)
        let speedFrame = try fixture.speedButton().convert(try fixture.speedButton().bounds, to: fixture.window)
        let playButtonFrame = try fixture.playButtonFrame(below: scrubberFrame)
        let windowWidth = fixture.window.bounds.width

        XCTAssertLessThanOrEqual(
            fixture.host.sizeThatFits(in: CGSize(width: windowWidth, height: 400)).width,
            windowWidth + 0.5,
            "Control view must not overflow the 320pt container"
        )
        XCTAssertGreaterThanOrEqual(scrubberFrame.width, 260, "Scrubber must keep full width on 320pt with AX3 and 83:45 duration")
        XCTAssertGreaterThanOrEqual(speedFrame.minY, scrubberFrame.maxY - 1, "Speed button must sit on Row 2 below the scrubber")
        XCTAssertGreaterThanOrEqual(playButtonFrame.minX, 16 - 0.5, "Play button must stay within leading edge")
        XCTAssertLessThanOrEqual(speedFrame.maxX, windowWidth - 16 + 0.5, "Speed button must stay within trailing edge")
        XCTAssertGreaterThanOrEqual(speedFrame.minX, playButtonFrame.maxX + 16 - 0.5, "Row 2 must keep space for clipped timestamps without colliding with Play or Speed")
        XCTAssertEqual(speedFrame.height, playButtonFrame.height, accuracy: 1, "Speed button and play button must share matching height")
        XCTAssertEqual(speedFrame.midY, playButtonFrame.midY, accuracy: 1, "Speed button and play button must be vertically aligned on Row 2")
    }

    func testProMaxPortraitWidthStaysInTwoRowMode() async throws {
        let fixture = try await Fixture(videoState: .paused(15), width: 408)
        defer { fixture.close() }
        try await fixture.settle()

        let scrubberFrame = try fixture.scrubber().convert(try fixture.scrubber().bounds, to: fixture.window)
        let speedFrame = try fixture.speedButton().convert(try fixture.speedButton().bounds, to: fixture.window)

        XCTAssertGreaterThanOrEqual(speedFrame.minY, scrubberFrame.maxY - 1, "408pt Pro Max portrait content width must stay in 2-row mode even for short videos")
    }

    func testBorderlineWideGifLongPressDoesNotFlipModeOrChangeHeight() async throws {
        let fixture = try await Fixture(
            videoState: .playing(90),
            width: 470,
            dynamicTypeSize: .large
        )
        defer { fixture.close() }
        fixture.state.isPlaying = true
        fixture.state.allowsSpeedSelection = false
        try await fixture.settle()

        let width = fixture.window.bounds.width
        let heightBefore = fixture.host.sizeThatFits(in: CGSize(width: width, height: 400)).height
        let scrubberFrameBefore = try fixture.scrubber().convert(try fixture.scrubber().bounds, to: fixture.window)
        XCTAssertGreaterThanOrEqual(scrubberFrameBefore.height, 40, "Borderline 470pt test must start in 1-row mode")

        fixture.state.isFastPlayback = true
        fixture.state.playbackRateOverride = 2
        try await fixture.settle()

        let heightAfter = fixture.host.sizeThatFits(in: CGSize(width: width, height: 400)).height
        let scrubberFrameAfter = try fixture.scrubber().convert(try fixture.scrubber().bounds, to: fixture.window)

        XCTAssertEqual(heightAfter, heightBefore, accuracy: 1.0, "Borderline GIF long-press must not change control height")
        XCTAssertEqual(scrubberFrameAfter.minY, scrubberFrameBefore.minY, accuracy: 1.0, "Borderline GIF long-press must not flip between 1-row and 2-row modes")
    }

    func testBorderlineSpeedSelectionChangesDoNotFlipMode() async throws {
        let cases: [(DynamicTypeSize, CGFloat)] = [
            (.large, 470),
            (.accessibility3, 600),
        ]
        for (dynamicTypeSize, width) in cases {
            let fixture = try await Fixture(
                videoState: .playing(90),
                width: width,
                dynamicTypeSize: dynamicTypeSize
            )
            defer { fixture.close() }
            fixture.state.isPlaying = true
            fixture.state.selectedSpeed = .normal
            try await fixture.settle()

            let windowWidth = fixture.window.bounds.width
            let baselineHeight = fixture.host.sizeThatFits(in: CGSize(width: windowWidth, height: 400)).height
            let baselineScrubber = try fixture.scrubber().convert(try fixture.scrubber().bounds, to: fixture.window)
            let baselineSpeed = try fixture.speedButton().convert(try fixture.speedButton().bounds, to: fixture.window)
            XCTAssertGreaterThanOrEqual(
                baselineSpeed.minX,
                baselineScrubber.maxX,
                "Expected 1-row mode at \(dynamicTypeSize) width \(width)"
            )

            for speed in [VideoPlaybackSpeed.threeQuarters, .oneAndThreeQuarters, .sixteenTimes, .normal] {
                fixture.state.selectedSpeed = speed
                try await fixture.settle()
                let currentHeight = fixture.host.sizeThatFits(in: CGSize(width: windowWidth, height: 400)).height
                let currentScrubber = try fixture.scrubber().convert(try fixture.scrubber().bounds, to: fixture.window)
                XCTAssertEqual(
                    currentHeight,
                    baselineHeight,
                    accuracy: 1.0,
                    "Changing speed to \(speed.label) at \(dynamicTypeSize) width \(width) must not change height"
                )
                XCTAssertEqual(
                    currentScrubber.minY,
                    baselineScrubber.minY,
                    accuracy: 1.0,
                    "Changing speed to \(speed.label) at \(dynamicTypeSize) width \(width) must not flip layout mode"
                )
            }
        }
    }

    func testWideLandscapeLayoutUsesSingleRowWithMinimumTrackWidth() async throws {
        let fixture = try await Fixture(videoState: .playing(90), width: 600)
        defer { fixture.close() }
        fixture.state.isPlaying = true
        try await fixture.settle()

        let scrubberFrame = try fixture.scrubber().convert(try fixture.scrubber().bounds, to: fixture.window)
        let speedFrame = try fixture.speedButton().convert(try fixture.speedButton().bounds, to: fixture.window)

        XCTAssertGreaterThanOrEqual(speedFrame.minX, scrubberFrame.maxX)
        XCTAssertGreaterThanOrEqual(scrubberFrame.width, 180)
        XCTAssertEqual(scrubberFrame.midY, speedFrame.midY, accuracy: 4)
    }

    func testFastPlaybackBadgeMatchesSpeedMenuWidthWithoutShiftingScrubber() async throws {
        let fixture = try await Fixture(videoState: .playing(90), width: 640)
        defer { fixture.close() }
        fixture.state.isPlaying = true
        fixture.state.allowsSpeedSelection = true
        fixture.state.selectedSpeed = .normal
        try await fixture.settle()

        let scrubberFrameBefore = try fixture.scrubber().convert(try fixture.scrubber().bounds, to: fixture.window)
        let speedFrameBefore = try fixture.speedButton().convert(try fixture.speedButton().bounds, to: fixture.window)
        XCTAssertGreaterThanOrEqual(speedFrameBefore.minX, scrubberFrameBefore.maxX, "Test must run in 1-row mode")

        fixture.state.isFastPlayback = true
        fixture.state.playbackRateOverride = 2
        try await fixture.settle()

        let scrubberFrameDuringFast = try fixture.scrubber().convert(try fixture.scrubber().bounds, to: fixture.window)
        XCTAssertEqual(
            scrubberFrameDuringFast.width,
            scrubberFrameBefore.width,
            accuracy: 1.0,
            "Switching from the speed menu button to the fast-playback badge must not jump scrubber width"
        )
        XCTAssertEqual(
            scrubberFrameDuringFast.maxX,
            scrubberFrameBefore.maxX,
            accuracy: 1.0,
            "Trailing speed slot width must stay stable when entering fast playback"
        )

        fixture.state.isFastPlayback = false
        fixture.state.playbackRateOverride = nil
        try await fixture.settle()

        let scrubberFrameAfter = try fixture.scrubber().convert(try fixture.scrubber().bounds, to: fixture.window)
        XCTAssertEqual(scrubberFrameAfter.width, scrubberFrameBefore.width, accuracy: 1.0)

        // Verify stability for a wider speed label (0.75×) as well.
        fixture.state.selectedSpeed = .threeQuarters
        try await fixture.settle()
        let widerBefore = try fixture.scrubber().convert(try fixture.scrubber().bounds, to: fixture.window)
        fixture.state.isFastPlayback = true
        fixture.state.playbackRateOverride = 2
        try await fixture.settle()
        let widerDuringFast = try fixture.scrubber().convert(try fixture.scrubber().bounds, to: fixture.window)
        XCTAssertEqual(widerDuringFast.width, widerBefore.width, accuracy: 1.0)
    }

    func testLeadingTimeLabelWidthRemainsStableAcrossTenMinuteBoundary() async throws {
        let fixture = try await Fixture(videoState: .paused(600), width: 640)
        defer { fixture.close() }
        fixture.state.time = CMTime(seconds: 0, preferredTimescale: 600)
        try await fixture.settle()
        let scrubberAtZero = try fixture.scrubber()
        let frameAtZero = scrubberAtZero.convert(scrubberAtZero.bounds, to: fixture.window)
        let speedFrame = try fixture.speedButton().convert(try fixture.speedButton().bounds, to: fixture.window)
        XCTAssertGreaterThanOrEqual(speedFrame.minX, frameAtZero.maxX, "Test must run in 1-row mode")

        fixture.state.time = CMTime(seconds: 600, preferredTimescale: 600)
        try await fixture.settle()
        let scrubberAtTenMinutes = try fixture.scrubber()
        let frameAtTenMinutes = scrubberAtTenMinutes.convert(scrubberAtTenMinutes.bounds, to: fixture.window)

        XCTAssertEqual(frameAtZero.width, frameAtTenMinutes.width, accuracy: 0.5)
        XCTAssertEqual(frameAtZero.minX, frameAtTenMinutes.minX, accuracy: 0.5)
    }

    func testDraggingPastEndAndLoopingBackTriggersSingleHapticWithoutBouncing() async throws {
        let fixture = try await Fixture(videoState: .playing(15))
        defer { fixture.close() }
        fixture.state.isPlaying = true
        fixture.state.time = CMTime(seconds: 7.5, preferredTimescale: 600)
        try await fixture.settle()

        let scrubber = try fixture.scrubber()
        let midY = scrubber.bounds.midY
        let width = scrubber.bounds.width
        XCTAssertGreaterThan(width, 40)

        scrubber.handleTouchBegan(at: CGPoint(x: width * 0.5, y: midY))
        XCTAssertTrue(scrubber.isScrubbing)
        XCTAssertFalse(fixture.state.isPlaying)

        scrubber.handleTouchMoved(to: CGPoint(x: width * 0.5 + width + 120, y: midY))
        scrubber.handleTouchMoved(to: CGPoint(x: width * 0.5 + width + 300, y: midY))
        XCTAssertEqual(scrubber.progress, 1.0, accuracy: 0.001)
        XCTAssertEqual(scrubber.hapticFeedbackCount, 1)

        scrubber.handleTouchEnded(at: CGPoint(x: width * 0.5 + width + 300, y: midY))
        try await fixture.settle()
        XCTAssertFalse(scrubber.isScrubbing)
        XCTAssertTrue(fixture.state.isPlaying)
        XCTAssertEqual(fixture.state.time.seconds, 15.0, accuracy: 0.05)
        XCTAssertEqual(scrubber.hapticFeedbackCount, 1)

        // Simulate AVQueuePlayer looping immediately back to ~0.002 s.
        fixture.state.time = CMTime(seconds: 0.002, preferredTimescale: 600)
        try await Task.sleep(for: .milliseconds(200))
        try await fixture.settle()

        XCTAssertLessThan(scrubber.progress, 0.05)
        XCTAssertEqual(scrubber.hapticFeedbackCount, 1)
        XCTAssertFalse(scrubber.isScrubbing)
    }

    func testCancellingScrubRestoresOriginalProgressAndPlaybackState() async throws {
        let fixture = try await Fixture(videoState: .playing(30))
        defer { fixture.close() }
        fixture.state.isPlaying = true
        fixture.state.time = CMTime(seconds: 10, preferredTimescale: 600)
        try await fixture.settle()

        let scrubber = try fixture.scrubber()
        let midY = scrubber.bounds.midY
        let width = scrubber.bounds.width

        scrubber.handleTouchBegan(at: CGPoint(x: width * 0.3, y: midY))
        scrubber.handleTouchMoved(to: CGPoint(x: width * 0.3 + width, y: midY))
        XCTAssertEqual(scrubber.progress, 1.0, accuracy: 0.01)

        scrubber.handleTouchCancelled()
        try await fixture.settle()

        XCTAssertFalse(scrubber.isScrubbing)
        XCTAssertTrue(fixture.state.isPlaying)
        XCTAssertEqual(fixture.state.time.seconds, 10.0, accuracy: 0.1)
        XCTAssertEqual(scrubber.progress, 10.0 / 30.0, accuracy: 0.02)
    }

    func testTappingTrackJumpsToTappedPositionWithoutHaptic() async throws {
        let fixture = try await Fixture(videoState: .paused(100))
        defer { fixture.close() }
        fixture.state.time = CMTime(seconds: 10, preferredTimescale: 600)
        try await fixture.settle()

        let scrubber = try fixture.scrubber()
        let targetX = scrubber.bounds.width * 0.75
        let midY = scrubber.bounds.midY

        scrubber.handleTouchBegan(at: CGPoint(x: targetX, y: midY))
        scrubber.handleTouchMoved(to: CGPoint(x: targetX + 2, y: midY))
        scrubber.handleTouchEnded(at: CGPoint(x: targetX + 2, y: midY))
        try await fixture.settle()

        XCTAssertEqual(fixture.state.time.seconds, 75.0, accuracy: 2.0)
        XCTAssertEqual(scrubber.progress, 0.75, accuracy: 0.03)
        XCTAssertEqual(scrubber.hapticFeedbackCount, 0)
    }

    func testRTLLayoutMirrorsTapAndDragDirection() async throws {
        let fixture = try await Fixture(videoState: .paused(100), layoutDirection: .rightToLeft)
        defer { fixture.close() }
        fixture.state.time = CMTime(seconds: 20, preferredTimescale: 600)
        try await fixture.settle()

        let scrubber = try fixture.scrubber()
        let width = scrubber.bounds.width
        let midY = scrubber.bounds.midY
        XCTAssertGreaterThan(width, 40)

        // In RTL, 90% from the physical left is 10% from the leading (right) edge.
        let tapX = width * 0.90
        scrubber.handleTouchBegan(at: CGPoint(x: tapX, y: midY))
        scrubber.handleTouchEnded(at: CGPoint(x: tapX, y: midY))
        try await fixture.settle()
        XCTAssertEqual(fixture.state.time.seconds, 10.0, accuracy: 2.0)
        XCTAssertEqual(scrubber.progress, 0.10, accuracy: 0.03)

        // Dragging physically leftward (-30% width) scrubs forward (+30%) in RTL -> 40s.
        scrubber.handleTouchBegan(at: CGPoint(x: width * 0.80, y: midY))
        scrubber.handleTouchMoved(to: CGPoint(x: width * 0.50, y: midY))
        scrubber.handleTouchEnded(at: CGPoint(x: width * 0.50, y: midY))
        try await fixture.settle()
        XCTAssertEqual(fixture.state.time.seconds, 40.0, accuracy: 2.0)
        XCTAssertEqual(scrubber.progress, 0.40, accuracy: 0.03)
    }

    func testNonFiniteDurationDoesNotCorruptTimeOrProgress() async throws {
        let fixture = try await Fixture(videoState: .playing(.infinity))
        defer { fixture.close() }
        fixture.state.isPlaying = true
        fixture.state.time = CMTime(seconds: 10, preferredTimescale: 600)
        try await fixture.settle()

        let scrubber = try fixture.scrubber()
        let width = scrubber.bounds.width
        let midY = scrubber.bounds.midY

        scrubber.handleTouchBegan(at: CGPoint(x: width * 0.2, y: midY))
        scrubber.handleTouchMoved(to: CGPoint(x: width * 0.8, y: midY))
        scrubber.handleTouchEnded(at: CGPoint(x: width * 0.8, y: midY))
        try await fixture.settle()

        XCTAssertTrue(scrubber.progress.isFinite)
        XCTAssertEqual(scrubber.progress, 0, accuracy: 0.001)
        XCTAssertTrue(fixture.state.time.seconds.isFinite)
        XCTAssertEqual(fixture.state.time.seconds, 10.0, accuracy: 0.01)
        XCTAssertEqual(scrubber.hapticFeedbackCount, 0)
    }

    func testLoadingWithZeroDurationIgnoresScrubTouchPauseAndHaptics() async throws {
        let fixture = try await Fixture(videoState: .loading)
        defer { fixture.close() }
        fixture.state.isPlaying = true
        fixture.state.time = CMTime(seconds: 0, preferredTimescale: 600)
        try await fixture.settle()

        let scrubber = try fixture.scrubber()
        let width = scrubber.bounds.width
        let midY = scrubber.bounds.midY

        scrubber.handleTouchBegan(at: CGPoint(x: width * 0.2, y: midY))
        XCTAssertFalse(scrubber.isScrubbing)
        XCTAssertTrue(fixture.state.isPlaying)

        scrubber.handleTouchMoved(to: CGPoint(x: width + 300, y: midY))
        scrubber.handleTouchEnded(at: CGPoint(x: width + 300, y: midY))
        try await fixture.settle()

        XCTAssertFalse(scrubber.isScrubbing)
        XCTAssertTrue(fixture.state.isPlaying)
        XCTAssertEqual(scrubber.hapticFeedbackCount, 0)
        XCTAssertTrue(scrubber.isUserInteractionEnabled)
    }

    @MainActor
    private final class HostedWindow<Content: View> {
        let host: UIHostingController<Content>
        let window: UIWindow
        private let previousKeyWindow: UIWindow?

        init(rootView: Content, windowWidth: CGFloat? = nil) async throws {
            host = UIHostingController(rootView: rootView)
            let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
            previousKeyWindow = scene.windows.first(where: \.isKeyWindow)
            window = UIWindow(windowScene: scene)
            if let windowWidth {
                window.frame = CGRect(
                    origin: .zero,
                    size: CGSize(width: windowWidth, height: max(window.bounds.height, 400))
                )
            }
            window.rootViewController = host
            window.makeKeyAndVisible()
            try await settle()
        }

        func close() {
            window.isHidden = true
            window.rootViewController = nil
            previousKeyWindow?.makeKey()
        }

        func settle() async throws {
            window.layoutIfNeeded()
            try await Task.sleep(for: .milliseconds(50))
            window.layoutIfNeeded()
        }
    }

    @MainActor
    private final class Fixture {
        let state: ControlState
        private let hosted: HostedWindow<ControlPage>
        var host: UIHostingController<ControlPage> { hosted.host }
        var window: UIWindow { hosted.window }

        init(
            videoState: VideoState = .paused(90),
            layoutDirection: LayoutDirection = .leftToRight,
            width: CGFloat? = nil,
            dynamicTypeSize: DynamicTypeSize? = nil
        ) async throws {
            state = ControlState(videoState: videoState)
            hosted = try await HostedWindow(
                rootView: ControlPage(
                    state: state,
                    layoutDirection: layoutDirection,
                    width: width,
                    dynamicTypeSize: dynamicTypeSize
                ),
                windowWidth: width.map { $0 + 32 }
            )
        }

        func close() {
            hosted.close()
        }

        func settle() async throws {
            try await hosted.settle()
        }

        func scrubber() throws -> VideoScrubberTouchControl {
            try XCTUnwrap(VideoControlViewTests.findScrubber(in: host.view))
        }

        func speedButton() throws -> UIButton {
            try XCTUnwrap(optionalSpeedButton())
        }

        func optionalSpeedButton() -> UIButton? {
            func find(in view: UIView) -> UIButton? {
                if let button = view as? UIButton,
                   button.accessibilityIdentifier == "video-playback-speed" || button.contextMenuInteraction != nil {
                    return button
                }
                return view.subviews.lazy.compactMap { find(in: $0) }.first
            }
            return find(in: host.view)
        }

        func playButtonFrame(below scrubberFrame: CGRect? = nil) throws -> CGRect {
            var candidates: [(UIView, CGRect)] = []
            func collect(in view: UIView) {
                let frame = view.convert(view.bounds, to: window)
                if String(describing: type(of: view)).contains("GlassInteractionView"),
                   frame.width > 1,
                   frame.height > 1,
                   !view.isHidden,
                   view.alpha > 0,
                   !containsSpeedButton(view),
                   (scrubberFrame.map { frame.minY >= $0.maxY - 1 } ?? true) {
                    candidates.append((view, frame))
                }
                for subview in view.subviews {
                    collect(in: subview)
                }
            }
            func containsSpeedButton(_ view: UIView) -> Bool {
                if let button = view as? UIButton,
                   button.accessibilityIdentifier == "video-playback-speed" || button.contextMenuInteraction != nil {
                    return true
                }
                return view.subviews.contains { containsSpeedButton($0) }
            }
            collect(in: host.view)
            let match = try XCTUnwrap(
                candidates.min { $0.1.minX < $1.1.minX },
                "Could not locate play/pause button glass capsule"
            )
            return match.1
        }

        func presentMenu(_ interaction: UIContextMenuInteraction, from button: UIButton) {
            let selector = NSSelectorFromString("_presentMenuAtLocation:")
            XCTAssertTrue(interaction.responds(to: selector))
            typealias PresentFn = @convention(c) (AnyObject, Selector, CGPoint) -> Void
            let imp = interaction.method(for: selector)
            unsafeBitCast(imp, to: PresentFn.self)(interaction, selector, CGPoint(x: button.bounds.midX, y: button.bounds.midY))
        }

        func menuCellPointers() -> Set<UInt> {
            var pointers: Set<UInt> = []
            func walk(_ view: UIView) {
                if let cell = view as? UICollectionViewCell,
                   String(describing: type(of: cell)).contains("Menu") {
                    pointers.insert(UInt(bitPattern: ObjectIdentifier(cell)))
                }
                for subview in view.subviews {
                    walk(subview)
                }
            }
            if let scene = window.windowScene {
                for candidate in scene.windows where !candidate.isHidden {
                    walk(candidate)
                }
            }
            return pointers
        }

        func livePresentedMenu(from interaction: UIContextMenuInteraction) -> UIMenu? {
            var captured: UIMenu?
            interaction.updateVisibleMenu { menu in
                captured = menu
                return menu
            }
            return captured
        }

        func menuAction(titled title: String, in menu: UIMenu) -> UIAction? {
            for element in menu.children {
                if let action = element as? UIAction, action.title == title {
                    return action
                }
                if let submenu = element as? UIMenu, let found = menuAction(titled: title, in: submenu) {
                    return found
                }
            }
            return nil
        }
    }

    private static func findScrubber(in view: UIView) -> VideoScrubberTouchControl? {
        if let scrubber = view as? VideoScrubberTouchControl { return scrubber }
        return view.subviews.lazy.compactMap { findScrubber(in: $0) }.first
    }

    @MainActor
    private final class BodyEvaluationCounter {
        var count = 0
    }

    private struct PlaybackStoreParentPage: View {
        let store: VideoPlaybackTimeStore
        let url: String
        let counter: BodyEvaluationCounter

        var body: some View {
            counter.count += 1
            return VideoControlView(
                isPlaying: .constant(false),
                timeStore: store,
                mediaURL: url,
                videoState: .paused(90),
                playbackRate: 1,
                selectedSpeed: .normal,
                onSpeedSelected: { _ in }
            )
            .padding()
        }
    }

    @MainActor
    private final class ControlState: ObservableObject {
        @Published var isPlaying = false
        @Published var time = CMTime(seconds: 10, preferredTimescale: 600)
        @Published var videoState: VideoState
        @Published var selectedSpeed: VideoPlaybackSpeed = .normal
        @Published var isFastPlayback = false
        @Published var playbackRateOverride: Float?
        @Published var allowsSpeedSelection = true
        @Published var mediaID = 0
        var selectionGeneration = 0
        var onSelection: ((Int, VideoPlaybackSpeed) -> Void)?

        init(videoState: VideoState) { self.videoState = videoState }
    }

    private struct ControlPage: View {
        @ObservedObject var state: ControlState
        var layoutDirection: LayoutDirection = .leftToRight
        var width: CGFloat?
        var dynamicTypeSize: DynamicTypeSize?

        var body: some View {
            let generation = state.selectionGeneration
            let base = VideoControlView(isPlaying: $state.isPlaying, currentTime: $state.time,
                                        videoState: state.videoState,
                                        playbackRate: state.playbackRateOverride ?? state.selectedSpeed.rate,
                                        selectedSpeed: state.selectedSpeed,
                                        isFastPlayback: state.isFastPlayback,
                                        onSpeedSelected: state.allowsSpeedSelection ? { speed in
                                            if let onSelection = state.onSelection {
                                                onSelection(generation, speed)
                                            } else {
                                                state.selectedSpeed = speed
                                            }
                                        } : nil)
                .id(state.mediaID)
                .frame(width: width)
                .padding()
                .environment(\.layoutDirection, layoutDirection)
            if let dynamicTypeSize {
                base.environment(\.dynamicTypeSize, dynamicTypeSize)
            } else {
                base
            }
        }
    }
}

@MainActor
private final class VisibleMenuUpdateObserver {
    static var active: VisibleMenuUpdateObserver?
    private static var swizzled = false
    private(set) var updateCount = 0

    func start() {
        Self.installIfNeeded()
        updateCount = 0
        Self.active = self
    }

    func stop() {
        if Self.active === self {
            Self.active = nil
        }
    }

    fileprivate func recordUpdate() {
        updateCount += 1
    }

    private static func installIfNeeded() {
        guard !swizzled,
              let original = class_getInstanceMethod(
                  UIContextMenuInteraction.self,
                  #selector(UIContextMenuInteraction.updateVisibleMenu(_:))
              ),
              let replacement = class_getInstanceMethod(
                  UIContextMenuInteraction.self,
                  #selector(UIContextMenuInteraction.flareTest_updateVisibleMenu(_:))
              ) else { return }
        method_exchangeImplementations(original, replacement)
        swizzled = true
    }
}

private extension UIContextMenuInteraction {
    @objc func flareTest_updateVisibleMenu(_ block: (UIMenu) -> UIMenu) {
        MainActor.assumeIsolated {
            VisibleMenuUpdateObserver.active?.recordUpdate()
        }
        flareTest_updateVisibleMenu(block)
    }
}

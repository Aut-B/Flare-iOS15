import XCTest

final class MediaViewerLandscapeTransitionStateTests: XCTestCase {
    func testEnteringLandscapeWithActiveSheetDefersRotationUntilDismissalCompletes() {
        var state = MediaViewerLandscapeTransitionState()
        state.postSheetWillPresent()

        XCTAssertEqual(state.requestLandscape(true, isCurrentlyLandscape: false), .none)
        XCTAssertTrue(state.isDismissingPostSheet)
        XCTAssertTrue(state.blocksPostSheetPresentation)

        // Calling beginPostSheetDismissal afterwards is idempotent.
        state.beginPostSheetDismissal()
        XCTAssertTrue(state.isDismissingPostSheet)

        XCTAssertEqual(state.postSheetDidDismiss(), .setLandscape(true))
        XCTAssertFalse(state.isDismissingPostSheet)
        XCTAssertFalse(state.blocksPostSheetPresentation)
    }

    func testDismissalStartingBeforeLandscapeRequestStillDefersRotation() {
        var state = MediaViewerLandscapeTransitionState()
        state.postSheetWillPresent()

        // Covers the case where onChange(shouldShowPostSheet) runs before onChange(isLandscapeViewing).
        state.beginPostSheetDismissal()
        XCTAssertTrue(state.isDismissingPostSheet)

        XCTAssertEqual(state.requestLandscape(true, isCurrentlyLandscape: false), .none)
        XCTAssertEqual(state.postSheetDidDismiss(), .setLandscape(true))
    }

    func testDismissalWithoutActiveSheetDoesNotBlockPresentation() {
        var state = MediaViewerLandscapeTransitionState()

        state.beginPostSheetDismissal()
        XCTAssertFalse(state.isDismissingPostSheet)
        XCTAssertFalse(state.blocksPostSheetPresentation)
        XCTAssertEqual(state.requestLandscape(true, isCurrentlyLandscape: false), .setLandscape(true))
    }

    func testLateSheetAppearWhileNotPresentedDoesNotBlockFutureLandscape() {
        var state = MediaViewerLandscapeTransitionState()

        state.postSheetDidAppear(isPresented: false)
        XCTAssertEqual(state.requestLandscape(true, isCurrentlyLandscape: false), .setLandscape(true))
        XCTAssertFalse(state.blocksPostSheetPresentation)
    }

    func testCancellingLandscapeDuringSheetDismissalSkipsRotationAndBlocksRePresentationUntilDismissed() {
        var state = MediaViewerLandscapeTransitionState()
        state.postSheetWillPresent()

        XCTAssertEqual(state.requestLandscape(true, isCurrentlyLandscape: false), .none)
        XCTAssertEqual(state.requestLandscape(false, isCurrentlyLandscape: false), .none)
        XCTAssertTrue(state.blocksPostSheetPresentation)
        XCTAssertNil(state.portraitWaitGeneration)

        XCTAssertEqual(state.postSheetDidDismiss(), .none)
        XCTAssertFalse(state.blocksPostSheetPresentation)
    }

    func testReEnteringLandscapeWhilePreviousDismissalIsInFlightStillWaitsForDismissal() {
        var state = MediaViewerLandscapeTransitionState()
        state.postSheetWillPresent()

        XCTAssertEqual(state.requestLandscape(true, isCurrentlyLandscape: false), .none)
        XCTAssertEqual(state.requestLandscape(false, isCurrentlyLandscape: false), .none)
        XCTAssertEqual(state.requestLandscape(true, isCurrentlyLandscape: false), .none)

        XCTAssertEqual(state.postSheetDidDismiss(), .setLandscape(true))
    }

    func testViewerDismissalCancelsDeferredLandscapeBeforeSheetDismissFinishes() {
        var state = MediaViewerLandscapeTransitionState()
        state.postSheetWillPresent()

        XCTAssertEqual(state.requestLandscape(true, isCurrentlyLandscape: false), .none)
        state.beginViewerDismissal()

        XCTAssertEqual(state.postSheetDidDismiss(), .none)
        XCTAssertFalse(state.blocksPostSheetPresentation)
    }

    func testExitingLandscapeRequestsPortraitAndDelaysPostSheetUntilMatchingGenerationSettles() throws {
        var state = MediaViewerLandscapeTransitionState()

        XCTAssertEqual(state.requestLandscape(false, isCurrentlyLandscape: true), .setLandscape(false))
        let firstGeneration = try XCTUnwrap(state.portraitWaitGeneration)
        XCTAssertTrue(state.blocksPostSheetPresentation)

        // Superseded or mismatched generation must not clear the active wait.
        state.portraitRotationDidSettle(generation: firstGeneration + 1)
        XCTAssertTrue(state.blocksPostSheetPresentation)

        state.portraitRotationDidSettle(generation: firstGeneration)
        XCTAssertNil(state.portraitWaitGeneration)
        XCTAssertFalse(state.blocksPostSheetPresentation)
    }

    func testStalePortraitErrorDoesNotClearNewerPortraitWait() throws {
        var state = MediaViewerLandscapeTransitionState()

        XCTAssertEqual(state.requestLandscape(false, isCurrentlyLandscape: true), .setLandscape(false))
        let staleGeneration = try XCTUnwrap(state.portraitWaitGeneration)

        XCTAssertEqual(state.requestLandscape(true, isCurrentlyLandscape: true), .setLandscape(true))
        XCTAssertEqual(state.requestLandscape(false, isCurrentlyLandscape: true), .setLandscape(false))
        let currentGeneration = try XCTUnwrap(state.portraitWaitGeneration)
        XCTAssertNotEqual(staleGeneration, currentGeneration)

        state.portraitRotationDidSettle(generation: staleGeneration)
        XCTAssertTrue(state.blocksPostSheetPresentation)

        state.portraitRotationDidSettle(generation: currentGeneration)
        XCTAssertFalse(state.blocksPostSheetPresentation)
    }

    func testExitingLandscapeWhenAlreadyPortraitDoesNotBlockPostSheet() {
        var state = MediaViewerLandscapeTransitionState()

        XCTAssertEqual(state.requestLandscape(false, isCurrentlyLandscape: false), .setLandscape(false))
        XCTAssertNil(state.portraitWaitGeneration)
        XCTAssertFalse(state.blocksPostSheetPresentation)
    }

    func testReEnteringLandscapeBeforePortraitSettlesCancelsPortraitWait() {
        var state = MediaViewerLandscapeTransitionState()

        XCTAssertEqual(state.requestLandscape(false, isCurrentlyLandscape: true), .setLandscape(false))
        XCTAssertNotNil(state.portraitWaitGeneration)

        XCTAssertEqual(state.requestLandscape(true, isCurrentlyLandscape: true), .setLandscape(true))
        XCTAssertNil(state.portraitWaitGeneration)
        XCTAssertFalse(state.blocksPostSheetPresentation)
    }

    func testDisappearSkipsPortraitRestoreWhenLandscapeWasStillDeferred() {
        var state = MediaViewerLandscapeTransitionState()
        state.postSheetWillPresent()

        XCTAssertEqual(state.requestLandscape(true, isCurrentlyLandscape: false), .none)
        XCTAssertEqual(state.disappear(isLandscapeViewing: true), .none)
        XCTAssertEqual(state.postSheetDidDismiss(), .none)
    }

    func testDisappearRestoresPortraitWhenLandscapeWasAlreadyApplied() {
        var state = MediaViewerLandscapeTransitionState()

        XCTAssertEqual(state.requestLandscape(true, isCurrentlyLandscape: false), .setLandscape(true))
        XCTAssertEqual(state.disappear(isLandscapeViewing: true), .setLandscape(false))
    }
}

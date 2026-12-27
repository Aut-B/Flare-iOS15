import CoreGraphics
import SwiftUI
import XCTest
#if canImport(FlareAppleUI)
import FlareAppleUI
#endif

final class AdaptiveSplitLayoutPolicyTests: XCTestCase {
    func testZeroNegativeAndNonFiniteSizesReturnCompact() {
        for size in [
            CGSize.zero,
            CGSize(width: -100, height: 800),
            CGSize(width: 900, height: 0),
            CGSize(width: CGFloat.nan, height: 800),
            CGSize(width: CGFloat.infinity, height: 800),
            CGSize(width: 900, height: CGFloat.nan),
        ] {
            let policy = AdaptiveSplitLayoutPolicy(
                size: size,
                division: CGRect(x: 400, y: 0, width: 32, height: 800),
                isUnfoldedSplitEligible: true,
                primaryWidthStrategy: .postDetailDefault
            )
            XCTAssertEqual(policy.mode, .compact)
            XCTAssertFalse(policy.mode.isSplit)
        }
    }

    func testUnfoldedPostDetailBalancesNarrowPanesBeforeRestoringPreferredWidth() {
        let cases: [(width: CGFloat, primary: CGFloat)] = [
            (648, 320), (660, 326), (669, 330), (720, 356),
            (768, 380), (800, 396), (820, 412), (828, 420),
        ]
        for (width, primary) in cases {
            let layout = AdaptiveSplitLayoutPolicy(
                size: CGSize(width: width, height: 951),
                isUnfoldedSplitEligible: true,
                primaryWidthStrategy: .postDetailDefault
            )
            XCTAssertEqual(layout.mode, .horizontalSplit(primaryWidth: primary, spacing: 8, isFoldDriven: false), "width \(width)")
        }
    }

    func testWidePostDetailProportionalWidthClampsBetween420And580() {
        let at840 = AdaptiveSplitLayoutPolicy(
            size: CGSize(width: 840, height: 800),
            isUnfoldedSplitEligible: true,
            primaryWidthStrategy: .postDetailDefault,
            unfoldedSpacing: 8
        )
        XCTAssertEqual(at840.mode, .horizontalSplit(primaryWidth: 420, spacing: 8, isFoldDriven: false))
        XCTAssertTrue(at840.mode.isSplit)

        let at1000 = AdaptiveSplitLayoutPolicy(
            size: CGSize(width: 1_000, height: 800),
            isUnfoldedSplitEligible: true,
            primaryWidthStrategy: .postDetailDefault,
            unfoldedSpacing: 8
        )
        XCTAssertEqual(at1000.mode, .horizontalSplit(primaryWidth: 460, spacing: 8, isFoldDriven: false))

        let at1400 = AdaptiveSplitLayoutPolicy(
            size: CGSize(width: 1_400, height: 800),
            isUnfoldedSplitEligible: true,
            primaryWidthStrategy: .postDetailDefault,
            unfoldedSpacing: 8
        )
        XCTAssertEqual(at1400.mode, .horizontalSplit(primaryWidth: 580, spacing: 8, isFoldDriven: false))
    }

    func testUnfoldedPostDetailReservesSpacingBeforeFittingTwoPanes() {
        let size = CGSize(width: 647, height: 800)
        let tooNarrow = AdaptiveSplitLayoutPolicy(
            size: size,
            isUnfoldedSplitEligible: true,
            primaryWidthStrategy: .postDetailDefault,
            unfoldedSpacing: 8
        )
        XCTAssertEqual(tooNarrow.mode, .compact)
        let fitsWithThinnerDivider = AdaptiveSplitLayoutPolicy(
            size: size,
            isUnfoldedSplitEligible: true,
            primaryWidthStrategy: .postDetailDefault,
            unfoldedSpacing: 1
        )
        XCTAssertEqual(fitsWithThinnerDivider.mode, .horizontalSplit(primaryWidth: 323, spacing: 1, isFoldDriven: false))
    }

    func testNarrowStrategiesReserveBothPaneMinimumsIndependentlyOfFoldLimits() {
        let tooNarrow = AdaptiveSplitLayoutPolicy(
            size: CGSize(width: 647, height: 951),
            isUnfoldedSplitEligible: true,
            primaryWidthStrategy: .postDetailDefault,
            minPaneWidth: 0
        )
        XCTAssertEqual(tooNarrow.mode, .compact)
        XCTAssertEqual(AdaptivePrimaryWidthStrategy.fixed(400, narrowFraction: 0.6).width(for: 669), 341)
        XCTAssertEqual(AdaptivePrimaryWidthStrategy.fixed(300, narrowFraction: 0.4).width(for: 669), 320)
        XCTAssertEqual(AdaptivePrimaryWidthStrategy.fixed(300).width(for: 669), 300)
    }

    func testAutomaticSplitRequiresRegularWidthAndNonAccessibilityText() {
        var environment = EnvironmentValues()
        environment.dynamicTypeSize = .xxxLarge
        XCTAssertTrue(environment.splitColumnPolicy.allowsUnfoldedSplit(isRegularWidth: true))
        XCTAssertFalse(environment.splitColumnPolicy.allowsUnfoldedSplit(isRegularWidth: false))

        environment.dynamicTypeSize = .accessibility1
        XCTAssertFalse(environment.splitColumnPolicy.allowsUnfoldedSplit(isRegularWidth: true))
        XCTAssertEqual(environment.splitColumnPolicy.columnCount(for: 1_000), 1)
    }

    @MainActor
    func testSystemAccessibilitySizeDisablesSplittingDespiteFlareBaselineOffset() {
        let systemSize = DynamicTypeSize.accessibility1
        var environment = EnvironmentValues()
        environment.systemUsesAccessibilityText = systemSize.isAccessibilitySize
        environment.dynamicTypeSize = FlareDynamicType.adjusted(systemSize, fontSizeDiff: 0)

        let policy = environment.splitColumnPolicy
        XCTAssertFalse(policy.allowsUnfoldedSplit(isRegularWidth: true))
        XCTAssertEqual(ProfileLayoutPolicy(size: CGSize(width: 669, height: 951), columnPolicy: policy).mode, .compact)
    }

    func testBookFoldTakesPriorityEvenWhenAutomaticPanesWouldNotFit() {
        let layout = AdaptiveSplitLayoutPolicy(
            size: CGSize(width: 620, height: 800),
            division: CGRect(x: 280, y: 0, width: 20, height: 800),
            isUnfoldedSplitEligible: true,
            primaryWidthStrategy: .postDetailDefault
        )
        XCTAssertEqual(layout.mode, .horizontalSplit(primaryWidth: 280, spacing: 20, isFoldDriven: true))
    }

    func testVerticalBookFoldAlignsInLeftToRightAndRightToLeft() {
        let ltr = AdaptiveSplitLayoutPolicy(
            size: CGSize(width: 944, height: 600),
            division: CGRect(x: 456, y: 0, width: 32, height: 600),
            isUnfoldedSplitEligible: false,
            primaryWidthStrategy: .postDetailDefault,
            layoutDirection: .leftToRight
        )
        XCTAssertEqual(ltr.mode, .horizontalSplit(primaryWidth: 456, spacing: 32, isFoldDriven: true))

        let rtl = AdaptiveSplitLayoutPolicy(
            size: CGSize(width: 880, height: 600),
            division: CGRect(x: 456, y: 0, width: 32, height: 600),
            isUnfoldedSplitEligible: false,
            primaryWidthStrategy: .postDetailDefault,
            layoutDirection: .rightToLeft
        )
        XCTAssertEqual(rtl.mode, .horizontalSplit(primaryWidth: 392, spacing: 32, isFoldDriven: true))
    }

    func testHorizontalTabletopFoldSplitsVerticallyEvenOnCompactOrWideScreen() {
        let compactTabletop = AdaptiveSplitLayoutPolicy(
            size: CGSize(width: 390, height: 844),
            division: CGRect(x: 0, y: 406, width: 390, height: 32),
            isUnfoldedSplitEligible: false,
            primaryWidthStrategy: .postDetailDefault
        )
        XCTAssertEqual(compactTabletop.mode, .verticalSplit(primaryHeight: 406, spacing: 32))

        let wideTabletop = AdaptiveSplitLayoutPolicy(
            size: CGSize(width: 1_200, height: 800),
            division: CGRect(x: 0, y: 384, width: 1_200, height: 32),
            isUnfoldedSplitEligible: true,
            primaryWidthStrategy: .postDetailDefault
        )
        XCTAssertEqual(wideTabletop.mode, .verticalSplit(primaryHeight: 384, spacing: 32))
    }

    func testEdgeSliverDivisionsFallBackToUnfoldedMode() {
        let verticalNearEdge = AdaptiveSplitLayoutPolicy(
            size: CGSize(width: 900, height: 700),
            division: CGRect(x: 180, y: 0, width: 32, height: 700),
            isUnfoldedSplitEligible: true,
            primaryWidthStrategy: .postDetailDefault,
            unfoldedSpacing: 8
        )
        XCTAssertEqual(verticalNearEdge.mode, .horizontalSplit(primaryWidth: 420, spacing: 8, isFoldDriven: false))

        let horizontalNearEdge = AdaptiveSplitLayoutPolicy(
            size: CGSize(width: 900, height: 700),
            division: CGRect(x: 0, y: 120, width: 900, height: 32),
            isUnfoldedSplitEligible: false,
            primaryWidthStrategy: .postDetailDefault
        )
        XCTAssertEqual(horizontalNearEdge.mode, .compact)
    }

    func testLineDivisionsSplitWithoutAGap() {
        let size = CGSize(width: 800, height: 600)
        let book = AdaptiveSplitLayoutPolicy(
            size: size,
            division: CGRect(x: 350, y: 0, width: 0, height: 600),
            isUnfoldedSplitEligible: false,
            primaryWidthStrategy: .postDetailDefault,
            layoutDirection: .rightToLeft
        )
        XCTAssertEqual(book.mode, .horizontalSplit(primaryWidth: 450, spacing: 0, isFoldDriven: true))

        let tabletop = AdaptiveSplitLayoutPolicy(
            size: size,
            division: CGRect(x: 0, y: 260, width: 800, height: 0),
            isUnfoldedSplitEligible: false,
            primaryWidthStrategy: .postDetailDefault
        )
        XCTAssertEqual(tabletop.mode, .verticalSplit(primaryHeight: 260, spacing: 0))
    }

    func testStatusDetailPanePolicyAvoidsDuplicateHeaderAndMirroredErrors() {
        let initialError = StatusDetailPanePolicy(
            hasHeader: false,
            isListEmpty: false,
            tabsEmpty: false,
            isFilteredEmpty: false,
            isCurrentError: true
        )
        XCTAssertFalse(initialError.compactUsesHeaderState)
        XCTAssertFalse(initialError.hidesCompactList)
        XCTAssertTrue(initialError.hidesSplitSecondaryList)

        let initialLoadingWithCatalogError = StatusDetailPanePolicy(
            hasHeader: false,
            isListEmpty: false,
            tabsEmpty: true,
            isFilteredEmpty: false,
            isCurrentError: false
        )
        XCTAssertFalse(initialLoadingWithCatalogError.compactUsesHeaderState)
        XCTAssertFalse(initialLoadingWithCatalogError.hidesSplitSecondaryList)

        let untabbedPostWithoutReplies = StatusDetailPanePolicy(
            hasHeader: true,
            isListEmpty: true,
            tabsEmpty: true,
            isFilteredEmpty: false,
            isCurrentError: false
        )
        XCTAssertTrue(untabbedPostWithoutReplies.hidesCompactList)
        XCTAssertTrue(untabbedPostWithoutReplies.hidesSplitSecondaryList)
    }
}

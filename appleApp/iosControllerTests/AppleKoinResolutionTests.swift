import XCTest
import KotlinSharedUI

@MainActor
final class AppleKoinResolutionTests: XCTestCase {
    func testNonExportedSocialModulesResolveThroughKoin() {
        let registeredIds = AppleSharedHelper.shared.registeredPlatformIds()

        for platformId in ["Fanbox", "Pixiv", "VVo"] {
            XCTAssertTrue(
                registeredIds.contains(platformId),
                "Expected non-exported platform '\(platformId)' to be registered in AppleKoinApplication; found: \(registeredIds.sorted())"
            )
            XCTAssertGreaterThan(
                AppleSharedHelper.shared.registeredLoginMethodCount(platformId: platformId),
                0,
                "Expected non-exported platform '\(platformId)' to register at least one login method provider"
            )
        }
    }
}

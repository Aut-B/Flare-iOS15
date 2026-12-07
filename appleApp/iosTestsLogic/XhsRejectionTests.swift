import XCTest

/// 服务端拒绝分类的回归测试。
///
/// 两类错误要分开处理：业务/风控拒绝要退避、别再 fan-out 加压；瞬时错误
/// 等一下就好的可以短退避重试。这里把判据钉死，不联网、不需要真机。
final class XhsRejectionTests: XCTestCase {
    func testNoteUnavailableIsRateOrUnavailable() {
        // XhsService.check 的包装文案
        XCTAssertTrue(XhsRejection.isRateOrUnavailable(
            "小红书说这条笔记现在打不开（当前笔记暂时无法浏览）。多半是 xsec_token 过期或被限流"
        ))
        // 详情接口 items 为空时抛的
        XCTAssertTrue(XhsRejection.isRateOrUnavailable("笔记已删除或不可见"))
        // code -1 风控
        XCTAssertTrue(XhsRejection.isRateOrUnavailable("小红书拒绝了这次请求（code -1），多半是风控"))
        // 461 人机验证
        XCTAssertTrue(XhsRejection.isRateOrUnavailable("小红书服务端风控/人机验证（HTTP 461），客户端无法绕过"))
    }

    func testTransientErrorsAreNotRateOrUnavailable() {
        XCTAssertFalse(XhsRejection.isRateOrUnavailable("签名没拿到，网页可能还没加载完。再点一次"))
        XCTAssertFalse(XhsRejection.isRateOrUnavailable("网页签名脚本没加载出来，可能是小红书改了页面结构"))
        XCTAssertFalse(XhsRejection.isRateOrUnavailable("The request timed out."))
    }
}

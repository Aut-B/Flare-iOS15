import XCTest

/// 小红书指纹字段（`a1` / `webId`）本地处理的回归测试。
///
/// build131 真机诊断请求头是 `a1=无, webId=无`：`X-S-Common` 的 `s5`/`s14`
/// 就从这段 cookie 串取，缺了会让请求指纹和真实会话对不上。`XhsStore` 会在
/// 冷启动时用真实网页 cookie 仓库回填它们。这里把「怎么判缺、怎么只补不覆盖」
/// 的纯逻辑钉死，不联网、不需要真机。被测的 `XhsFingerprint` 只用 Foundation，
/// 会被 `LogicTests` 目标直接编译进来。
final class XhsFingerprintTests: XCTestCase {
    // MARK: - 取值

    func testValueParsesNamedCookie() {
        let header = "web_session=abc; a1=xyz789; webId=deadbeef"
        XCTAssertEqual(XhsFingerprint.value(inHeader: header, named: "a1"), "xyz789")
        XCTAssertEqual(XhsFingerprint.value(inHeader: header, named: "webId"), "deadbeef")
        XCTAssertEqual(XhsFingerprint.value(inHeader: header, named: "web_session"), "abc")
    }

    func testValueReturnsNilWhenAbsent() {
        XCTAssertNil(XhsFingerprint.value(inHeader: "web_session=abc", named: "a1"))
    }

    // MARK: - 判定缺哪些指纹

    func testMissingKeysWhenComplete() {
        let header = "web_session=abc; a1=xyz; webId=dead"
        XCTAssertEqual(XhsFingerprint.missingFingerprintKeys(in: header), [])
        XCTAssertTrue(XhsFingerprint.isSessionComplete(header))
    }

    func testMissingKeysWhenWebIdAbsent() {
        let header = "web_session=abc; a1=xyz"
        XCTAssertEqual(XhsFingerprint.missingFingerprintKeys(in: header), ["webId"])
        XCTAssertFalse(XhsFingerprint.isSessionComplete(header))
    }

    /// build131 的形态：只有 web_session，两个指纹都缺。
    func testMissingBothFingerprintKeys() {
        let header = "web_session=abc"
        XCTAssertEqual(XhsFingerprint.missingFingerprintKeys(in: header), ["a1", "webId"])
        XCTAssertFalse(XhsFingerprint.isSessionComplete(header))
    }

    /// 空值算缺（`a1=`）。
    func testEmptyValueCountsAsMissing() {
        XCTAssertEqual(XhsFingerprint.missingFingerprintKeys(in: "web_session=abc; a1="), ["a1", "webId"])
    }

    /// 没有 web_session 就不是完整登录态，即使指纹都在。
    func testSessionIncompleteWithoutWebSession() {
        XCTAssertFalse(XhsFingerprint.isSessionComplete("a1=xyz; webId=dead"))
    }

    // MARK: - 回填（只补不覆盖）

    func testMergeAddsMissingKeys() {
        let current = "web_session=abc"
        let merged = XhsFingerprint.merge(["a1": "xyz", "webId": "dead"], into: current)
        XCTAssertTrue(merged.changed)
        XCTAssertEqual(XhsFingerprint.value(inHeader: merged.header, named: "a1"), "xyz")
        XCTAssertEqual(XhsFingerprint.value(inHeader: merged.header, named: "webId"), "dead")
        // 原字段必须还在。
        XCTAssertEqual(XhsFingerprint.value(inHeader: merged.header, named: "web_session"), "abc")
    }

    /// 已有的非空值绝不覆盖：网页仓库里的值不能盖掉用户登录拿到的值。
    func testMergeDoesNotOverwriteExistingValues() {
        let current = "a1=keep; web_session=abc"
        let merged = XhsFingerprint.merge(["a1": "other"], into: current)
        XCTAssertFalse(merged.changed)
        XCTAssertEqual(merged.header, current)
        XCTAssertEqual(XhsFingerprint.value(inHeader: merged.header, named: "a1"), "keep")
    }

    /// 空值位置被真实值替换掉，不留 `a1=; a1=xyz` 这种重复。
    func testMergeReplacesEmptyPlaceholder() {
        let current = "web_session=abc; a1="
        let merged = XhsFingerprint.merge(["a1": "xyz"], into: current)
        XCTAssertTrue(merged.changed)
        XCTAssertEqual(XhsFingerprint.value(inHeader: merged.header, named: "a1"), "xyz")
        let count = merged.header.split(separator: ";")
            .filter { $0.trimmingCharacters(in: .whitespaces).hasPrefix("a1=") }
            .count
        XCTAssertEqual(count, 1, "不应出现重复的 a1 字段: \(merged.header)")
    }

    func testMergeSkipsEmptyAddition() {
        let merged = XhsFingerprint.merge(["a1": ""], into: "web_session=abc")
        XCTAssertFalse(merged.changed)
        XCTAssertEqual(merged.header, "web_session=abc")
    }

    /// 已经完整时回填是 no-op，避免无意义地改写已保存的会话。
    func testMergeNoOpWhenAlreadyComplete() {
        let current = "web_session=abc; a1=xyz; webId=dead"
        let merged = XhsFingerprint.merge(["a1": "xyz", "webId": "dead"], into: current)
        XCTAssertFalse(merged.changed)
        XCTAssertEqual(merged.header, current)
    }
}

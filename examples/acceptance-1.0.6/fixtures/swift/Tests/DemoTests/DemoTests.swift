import XCTest
@testable import Demo
final class DemoTests: XCTestCase {
    func testJoinedNames() {
        XCTAssertEqual(Demo().joinedNames(), "Coding, Gaming")
    }
}
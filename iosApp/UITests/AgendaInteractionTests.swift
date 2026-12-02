import XCTest

final class AgendaInteractionTests: XCTestCase {
    override func setUpWithError() throws {
        continueAfterFailure = false
    }

    func testAgendaNavigationAndAnimatedEditor() {
        let app = XCUIApplication()
        app.launchArguments = ["-AppleLanguages", "(zh-Hans)", "-AppleLocale", "zh_CN"]
        app.launch()

        let add = element("添加新待办事项", in: app)
        element("课表", "课程表", "Courses", in: app).tap()
        XCTAssertTrue(add.waitForNonExistence(timeout: 5))
        element("日程", "Agenda", in: app).tap()
        XCTAssertTrue(add.waitForExistence(timeout: 10))
        recordScreenshot("agenda", app)

        add.tap()
        let heading = element("新建待办事项", in: app)
        XCTAssertTrue(heading.waitForExistence(timeout: 10))
        let titleField = app.textFields.firstMatch
        XCTAssertTrue(titleField.waitForExistence(timeout: 10))
        recordScreenshot("todo-editor", app)

        element("高级选项", in: app).tap()
        let collapse = element("收起高级选项", in: app)
        let dateField = element("日期（YYYY-MM-DD）", in: app)
        XCTAssertTrue(dateField.waitForExistence(timeout: 10))
        recordScreenshot("advanced-options", app)

        collapse.tap()
        XCTAssertTrue(dateField.waitForNonExistence(timeout: 10))
        element("今天", in: app).tap()
        titleField.tap()
        let title = "CI task " + String(UUID().uuidString.prefix(8))
        titleField.typeText(title)
        element("完成", in: app).tap()
        XCTAssertTrue(heading.waitForNonExistence(timeout: 10))
        XCTAssertTrue(element(title, in: app).waitForExistence(timeout: 10))
        recordScreenshot("saved-todo", app)
    }

    private func element(_ labels: String..., in app: XCUIApplication) -> XCUIElement {
        let matchingLabel = NSPredicate(format: "label IN %@ OR identifier IN %@", labels, labels)
        let button = app.buttons.matching(matchingLabel).firstMatch
        return button.exists ? button : app.descendants(matching: .any).matching(matchingLabel).firstMatch
    }

    private func recordScreenshot(_ name: String, _ app: XCUIApplication) {
        let attachment = XCTAttachment(screenshot: app.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }
}

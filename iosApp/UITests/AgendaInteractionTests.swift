import XCTest

final class AgendaInteractionTests: XCTestCase {
    override func setUpWithError() throws {
        continueAfterFailure = false
    }

    func testEnglishAgendaLabels() {
        let app = XCUIApplication()
        app.launchArguments = ["-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()

        let add = element("Add a new to-do", in: app)
        XCTAssertTrue(add.waitForExistence(timeout: 10))
        add.tap()
        XCTAssertTrue(element("New to-do", in: app).waitForExistence(timeout: 10))
        element("Advanced options", in: app).tap()
        XCTAssertTrue(button(startingWith: "Start time", in: app).waitForExistence(timeout: 10))
        recordScreenshot("english-todo-editor", app)
        element("Cancel", in: app).tap()
        element("Settings", in: app).tap()
        XCTAssertTrue(element("Agenda settings", in: app).waitForExistence(timeout: 10))
        XCTAssertTrue(element("To-do data", in: app).exists)
        recordScreenshot("english-settings", app)
    }

    @available(iOS 16.4, *)
    func testWidgetAddLinkOpensEditorFromOtherTabAndColdStart() throws {
        let app = XCUIApplication()
        app.launchArguments = ["-AppleLanguages", "(zh-Hans)", "-AppleLocale", "zh_CN"]
        let url = try XCTUnwrap(URL(string: "chickenday://agenda?action=add"))
        app.launch()
        element("课表", "课程表", "Courses", in: app).tap()
        XCTAssertTrue(element("添加新待办事项", "Add a new to-do", in: app).waitForNonExistence(timeout: 10))
        app.open(url)
        let editor = element("新建待办事项", "New to-do", in: app)
        XCTAssertTrue(editor.waitForExistence(timeout: 15))
        recordScreenshot("widget-add-link", app)
        app.terminate()
        app.open(url)
        XCTAssertTrue(editor.waitForExistence(timeout: 15))
        recordScreenshot("widget-add-link-cold", app)
    }

    func testAgendaNavigationAndAnimatedEditor() throws {
        let app = XCUIApplication()
        app.launchArguments = ["-AppleLanguages", "(zh-Hans)", "-AppleLocale", "zh_CN"]
        app.launch()

        let add = element("添加新待办事项", in: app)
        element("课表", "课程表", "Courses", in: app).tap()
        XCTAssertTrue(add.waitForNonExistence(timeout: 5))
        recordScreenshot("courses", app)
        element("设置", "Settings", in: app).tap()
        XCTAssertTrue(element("日程设置", "Agenda settings", in: app).waitForExistence(timeout: 10))
        recordScreenshot("settings", app)
        element("日程", "Agenda", in: app).tap()
        XCTAssertTrue(add.waitForExistence(timeout: 10))
        recordScreenshot("agenda", app)

        add.tap()
        let heading = element("新建待办事项", in: app)
        XCTAssertTrue(heading.waitForExistence(timeout: 10))
        recordScreenshot("todo-editor", app)
        let titleField = app.textViews["标题"]
        XCTAssertTrue(titleField.waitForExistence(timeout: 10))

        element("高级选项", in: app).tap()
        let collapse = element("收起高级选项", in: app)
        let startTime = button(startingWith: "开始时间", in: app)
        XCTAssertTrue(startTime.waitForExistence(timeout: 10))
        recordScreenshot("advanced-options", app)
        let date = button(startingWith: "日期", in: app)
        XCTAssertTrue(date.waitForExistence(timeout: 8))
        date.tap()
        let confirmDate = element("确定", "Confirm", in: app)
        XCTAssertTrue(confirmDate.waitForExistence(timeout: 8))
        recordScreenshot("date-picker", app)
        confirmDate.tap()
        XCTAssertTrue(confirmDate.waitForNonExistence(timeout: 10))
        startTime.tap()
        let confirmTime = element("确定", "Confirm", in: app)
        XCTAssertTrue(confirmTime.waitForExistence(timeout: 8))
        recordScreenshot("time-picker", app)
        confirmTime.tap()

        collapse.tap()
        XCTAssertTrue(collapse.waitForNonExistence(timeout: 10))
        let quickDate = element("agenda-quick-date", "日期", in: app)
        XCTAssertTrue(quickDate.waitForExistence(timeout: 10))
        quickDate.tap()
        let today = element("今天", in: app)
        XCTAssertTrue(today.waitForExistence(timeout: 10))
        today.tap()
        titleField.tap()
        dismissKeyboardIntroduction(in: app)
        let title = "CI task " + String(UUID().uuidString.prefix(8))
        app.typeText(title)
        dismissKeyboardIntroduction(in: app)
        element("完成", in: app).tap()
        XCTAssertTrue(heading.waitForNonExistence(timeout: 10))
        XCTAssertTrue(element(title, in: app).waitForExistence(timeout: 10))
        recordScreenshot("saved-todo", app)
        element("总览", "總覽", "Overview", in: app).tap()
        let resetCalendar = button(startingWith: "返回今天", in: app)
        XCTAssertTrue(resetCalendar.waitForExistence(timeout: 10))
        XCTAssertTrue(element(title, in: app).waitForExistence(timeout: 10))
        recordScreenshot("overview", app)
        let now = Date()
        let calendar = Calendar(identifier: .gregorian)
        let offset = calendar.component(.weekday, from: now) == 1 ? -1 : 1
        let alternateDate = try XCTUnwrap(calendar.date(byAdding: .day, value: offset, to: now))
        let formatter = DateFormatter()
        formatter.calendar = calendar
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = "yyyy-MM-dd"
        let otherDay = button(startingWith: formatter.string(from: alternateDate), in: app)
        let visibleDate = XCTNSPredicateExpectation(predicate: NSPredicate(format: "hittable == true"), object: otherDay)
        XCTAssertEqual(XCTWaiter.wait(for: [visibleDate], timeout: 10), .completed)
        otherDay.tap()
        XCTAssertTrue(element(title, in: app).waitForNonExistence(timeout: 8))
        resetCalendar.tap()
        XCTAssertTrue(element(title, in: app).waitForExistence(timeout: 10))
        element(title, in: app).tap()
        XCTAssertTrue(element("待办详情", "To-do details", in: app).waitForExistence(timeout: 10))
        recordScreenshot("overview-todo-details", app)
        element("取消", "Cancel", in: app).tap()
        XCTAssertTrue(element(title, in: app).waitForExistence(timeout: 10))
        if #available(iOS 16.4, *) {
            let taggedTitle = app.descendants(matching: .any).matching(NSPredicate(
                format: "label == %@ AND identifier BEGINSWITH %@", title, "agenda-todo-"
            )).firstMatch
            XCTAssertTrue(taggedTitle.waitForExistence(timeout: 10))
            let id = try XCTUnwrap(Int64(taggedTitle.identifier.dropFirst("agenda-todo-".count)))
            let url = try XCTUnwrap(URL(string: "chickenday://agenda?todo=\(id)"))
            let details = element("待办详情", "To-do details", in: app)
            let detailTitle = app.textViews.matching(NSPredicate(format: "value == %@", title)).firstMatch
            element("课表", "课程表", "Courses", in: app).tap()
            app.open(url)
            XCTAssertTrue(details.waitForExistence(timeout: 15))
            XCTAssertTrue(detailTitle.waitForExistence(timeout: 10))
            app.terminate()
            app.open(url)
            XCTAssertTrue(details.waitForExistence(timeout: 15))
            XCTAssertTrue(detailTitle.waitForExistence(timeout: 10))
            recordScreenshot("todo-details-cold-link", app)
            app.open(try XCTUnwrap(URL(string: "chickenday://agenda?todo=9223372036854775807")))
            XCTAssertTrue(details.waitForNonExistence(timeout: 10))
            XCTAssertTrue(add.waitForExistence(timeout: 10))
        }
    }

    private func dismissKeyboardIntroduction(in app: XCUIApplication) {
        let button = app.buttons.matching(NSPredicate(format: "label IN %@", ["Continue", "继续", "繼續"])).firstMatch
        if button.waitForExistence(timeout: 3) {
            button.tap()
            XCTAssertTrue(button.waitForNonExistence(timeout: 5))
        }
    }

    private func element(_ labels: String..., in app: XCUIApplication) -> XCUIElement {
        let matchingLabel = NSPredicate(format: "label IN %@ OR identifier IN %@", labels, labels)
        let button = app.buttons.matching(matchingLabel).firstMatch
        return button.exists ? button : app.descendants(matching: .any).matching(matchingLabel).firstMatch
    }

    private func button(startingWith label: String, in app: XCUIApplication) -> XCUIElement {
        app.buttons.matching(NSPredicate(format: "label BEGINSWITH %@", label)).firstMatch
    }

    private func recordScreenshot(_ name: String, _ app: XCUIApplication) {
        let attachment = XCTAttachment(screenshot: app.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }
}

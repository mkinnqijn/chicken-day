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
        let startTime = element("agenda-editor-start-time", in: app)
        tryShow(startTime, inEditor: app)
        XCTAssertTrue(startTime.label.contains("Start time") || element("Start time", in: app).exists)
        startTime.tap()
        let confirm = element("Confirm", in: app)
        XCTAssertTrue(confirm.waitForExistence(timeout: 8))
        confirm.tap()
        XCTAssertTrue(confirm.waitForNonExistence(timeout: 8))
        recordScreenshot("english-todo-editor", app)
        element("Hide advanced options", in: app).tap()
        XCTAssertTrue(element("New to-do", in: app).waitForExistence(timeout: 8))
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
        let titleField = editorTitle(in: app)
        XCTAssertTrue(titleField.waitForExistence(timeout: 10))

        element("高级", in: app).tap()
        let collapse = element("收起高级选项", in: app)
        XCTAssertTrue(collapse.waitForExistence(timeout: 8))
        let keyboard = app.keyboards.firstMatch
        XCTAssertTrue(keyboard.waitForNonExistence(timeout: 8), "Advanced options should release the quick-add title's keyboard")
        recordScreenshot("advanced-options", app)
        let date = element("agenda-editor-date", in: app)
        tryShow(date, inEditor: app)
        date.tap()
        let confirmDate = element("确定", "Confirm", in: app)
        XCTAssertTrue(confirmDate.waitForExistence(timeout: 8))
        recordScreenshot("date-picker", app)
        confirmDate.tap()
        XCTAssertTrue(confirmDate.waitForNonExistence(timeout: 10))
        XCTAssertTrue(keyboard.waitForNonExistence(timeout: 8), "Closing the date picker must not restore the title keyboard")
        let startTime = element("agenda-editor-start-time", in: app)
        tryShow(startTime, inEditor: app)
        startTime.tap()
        let confirmTime = element("确定", "Confirm", in: app)
        XCTAssertTrue(confirmTime.waitForExistence(timeout: 8))
        recordScreenshot("time-picker", app)
        confirmTime.tap()

        tryShow(collapse, inEditor: app, scrollingDown: false)
        collapse.tap()
        XCTAssertTrue(collapse.waitForNonExistence(timeout: 10))
        let quickDate = element("agenda-quick-date", "日期", in: app)
        XCTAssertTrue(quickDate.waitForExistence(timeout: 10))
        quickDate.tap()
        let today = element("今天", in: app)
        XCTAssertTrue(today.waitForExistence(timeout: 10))
        recordScreenshot("quick-dates", app)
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
            let detailTitle = editorTitle(in: app)
            func assertDetailTitle() {
                XCTAssertTrue(detailTitle.waitForExistence(timeout: 10))
                XCTAssertEqual(detailTitle.value as? String, title)
            }
            element("课表", "课程表", "Courses", in: app).tap()
            app.open(url)
            XCTAssertTrue(details.waitForExistence(timeout: 15))
            assertDetailTitle()
            app.terminate()
            app.open(url)
            XCTAssertTrue(details.waitForExistence(timeout: 15))
            assertDetailTitle()
            recordScreenshot("todo-details-cold-link", app)
            app.open(try XCTUnwrap(URL(string: "chickenday://agenda?todo=9223372036854775807")))
            XCTAssertTrue(details.waitForNonExistence(timeout: 10))
            XCTAssertTrue(add.waitForExistence(timeout: 10))
        }
    }

    #if targetEnvironment(simulator)
    private func chineseApp(_ screen: String) -> XCUIApplication {
        let app = XCUIApplication()
        app.launchArguments = ["-AppleLanguages", "(zh-Hans)", "-AppleLocale", "zh_CN"]
        app.launchEnvironment["CHICKENDAY_XCTEST_SCREEN"] = screen
        app.launch()
        return app
    }

    func testChineseScreenGallery() {
        let sample = chineseApp("SampleAgenda")
        XCTAssertTrue(element("归还图书", in: sample).waitForExistence(timeout: 25))
        recordScreenshot("sample-agenda", sample)
        let completed = element("整理课堂笔记", in: sample)
        XCTAssertTrue(completed.waitForExistence(timeout: 8))
        completed.tap()
        XCTAssertTrue(element("待办详情", in: sample).waitForExistence(timeout: 8))
        recordScreenshot("completed-detail", sample)
        sample.terminate()
        let screens = [
            "CourseSchedule", "DayPlan", "Settings", "TimeScheduleManagement",
            "ManageCourseTables", "CourseTableConversion", "NotificationSettings", "HolidayDateSettings",
            "MoreOptions", "OpenSourceLicenses", "QuickActions", "TweakSchedule",
            "QuickDelete", "CourseManagementList", "StyleSettings", "ThemeSettings",
            "BackupAndRestore", "LanguageSettings", "AddEditCourse", "CourseManagementDetail",
            "SingleScheduleEdit", "ComboScheduleEdit",
        ]
        for screen in screens {
            let app = chineseApp(screen)
            // Allow the navigation animation and the first database observation to finish.
            Thread.sleep(forTimeInterval: 1.5)
            if screen == "CourseSchedule" {
                XCTAssertFalse(element("请设置开学日期", in: app).exists)
            }
            if screen == "CourseManagementList" {
                let course = app.descendants(matching: .any).matching(NSPredicate(format: "label CONTAINS %@", "线性代数"))
                XCTAssertTrue(course.firstMatch.waitForExistence(timeout: 8))
            }
            XCTAssertEqual(app.state, .runningForeground, screen)
            recordScreenshot("screen-" + screen, app)
            app.terminate()
        }
    }

    func testChineseAgendaTools() {
        let app = chineseApp("SampleAgenda")
        XCTAssertTrue(element("归还图书", in: app).waitForExistence(timeout: 25))
        element("排序", in: app).tap()
        XCTAssertTrue(element("降序", in: app).waitForExistence(timeout: 8))
        recordScreenshot("sort", app)
        element("降序", in: app).tap()
        element("分组", in: app).tap()
        XCTAssertTrue(element("新建组", in: app).waitForExistence(timeout: 8))
        recordScreenshot("groups", app)
        element("关闭分组", in: app).tap()
        element("设置", in: app).tap()
        let recognition = element("文字与图片识别", in: app)
        XCTAssertTrue(recognition.waitForExistence(timeout: 8))
        recognition.tap()
        XCTAssertTrue(element("AI", in: app).waitForExistence(timeout: 8))
        recordScreenshot("recognition", app)
        element("返回", in: app).tap()
        element("待办备份与恢复", in: app).tap()
        XCTAssertTrue(element("导出备份文件", in: app).waitForExistence(timeout: 8))
        recordScreenshot("backup", app)
    }
    #endif

    private func editorTitle(in app: XCUIApplication) -> XCUIElement {
        let tagged = element("agenda-editor-title", in: app)
        if tagged.waitForExistence(timeout: 3) { return tagged }
        return element("标题", "Title", "標題", in: app)
    }

    // Compose exports only the visible part of the animated scroll view to iOS accessibility.
    // Use the editor's own viewport instead of depending on XCUIElement's UIKit class or asking
    // XCTest to locate a control by a merged localized label below the current viewport.
    private func tryShow(_ target: XCUIElement, inEditor app: XCUIApplication, scrollingDown: Bool = true,
                         file: StaticString = #filePath, line: UInt = #line) {
        let editor = element("agenda-editor-scroll", in: app)
        if !target.isHittable {
            let heading = element("高级", "Advanced options", "新建待办事项", "New to-do", in: app)
            XCTAssertTrue(heading.waitForExistence(timeout: 8), "Missing agenda editor", file: file, line: line)
            for _ in 0..<5 {
                if target.isHittable { break }
                let viewport = editor.exists ? editor.frame : CGRect(
                    x: app.frame.minX, y: heading.frame.maxY,
                    width: app.frame.width, height: max(1, app.frame.maxY - heading.frame.maxY)
                )
                let origin = app.coordinate(withNormalizedOffset: .zero)
                func scrollPoint(_ fraction: CGFloat) -> XCUICoordinate {
                    origin.withOffset(CGVector(
                        dx: viewport.midX - app.frame.minX,
                        dy: viewport.minY - app.frame.minY + viewport.height * fraction
                    ))
                }
                let lower = scrollPoint(0.79)
                let upper = scrollPoint(0.27)
                if scrollingDown {
                    lower.press(forDuration: 0.05, thenDragTo: upper)
                } else {
                    upper.press(forDuration: 0.05, thenDragTo: lower)
                }
            }
        }
        XCTAssertTrue(target.isHittable, "Editor control is not visible after scrolling: \(target)", file: file, line: line)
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

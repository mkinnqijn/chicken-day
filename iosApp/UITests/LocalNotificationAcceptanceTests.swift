import XCTest

final class LocalNotificationAcceptanceTests: XCTestCase {
    private let app = XCUIApplication()
    private let springboard = XCUIApplication(bundleIdentifier: "com.apple.springboard")

    @MainActor
    func testLocalNotificationBodiesAndActions() throws {
        continueAfterFailure = true
        launch()
        let warmRow = row("Warm")
        guard warmRow.waitForExistence(timeout: 15) else {
            capture("fixtures-not-visible", app)
            XCTFail("Seeded rows missing after the test runner installed and launched the app")
            return
        }

        // Saving an existing reminder invokes the app's production permission request and scheduler.
        warmRow.tap()
        guard item("To-do details", in: app).waitForExistence(timeout: 10) else {
            capture("fixture-details-not-visible", app)
            XCTFail("Could not open the warm fixture to request notification permission")
            return
        }
        item("Done", in: app).tap()
        let allow = springboard.alerts.buttons["Allow"].firstMatch
        if allow.waitForExistence(timeout: 12) {
            capture("system-notification-permission", springboard)
            allow.tap()
        } else {
            capture("notification-permission-dialog-unavailable", springboard)
        }

        XCTContext.runActivity(named: "Warm process: tap the actual local notification body") { _ in
            showCourses()
            XCUIDevice.shared.press(.home)
            guard let body = waitForBody("Warm", seconds: 140) else {
                XCTFail("SpringBoard did not expose the warm notification body")
                return
            }
            capture("warm-notification-before-tap", springboard)
            XCTAssertTrue([.runningBackground, .runningBackgroundSuspended].contains(app.state),
                          "Expected an already-running app in the background. State: \(app.state.rawValue)")
            body.tap()
            verifyDetail("Warm")
        }

        XCTContext.runActivity(named: "Cold process: tap the actual local notification body") { _ in
            app.terminate()
            XCUIDevice.shared.press(.home)
            guard let body = waitForBody("Cold", seconds: 100) else {
                XCTFail("SpringBoard did not expose the cold notification body")
                return
            }
            capture("cold-notification-before-tap", springboard)
            XCTAssertEqual(app.state, .notRunning)
            body.tap()
            verifyDetail("Cold")
        }

        XCTContext.runActivity(named: "Delivered notification for a deleted to-do falls back to Agenda") { _ in
            launch()
            XCUIDevice.shared.press(.home)
            guard waitForBody("Stale", seconds: 105) != nil else {
                XCTFail("SpringBoard did not expose the stale fixture before deletion")
                return
            }
            capture("stale-notification-before-deletion", springboard)
            app.activate()
            let stale = row("Stale")
            guard stale.waitForExistence(timeout: 12) else {
                capture("stale-row-unavailable-for-deletion", app)
                XCTFail("Could not find the stale fixture in Agenda")
                return
            }
            stale.press(forDuration: 1.0)
            let delete = item("Delete", in: app)
            guard delete.waitForExistence(timeout: 8) else {
                capture("stale-delete-control-unavailable", app)
                XCTFail("Could not select Delete for the stale fixture")
                return
            }
            delete.tap()
            guard item("Delete to-dos", in: app).waitForExistence(timeout: 8) else {
                capture("stale-confirm-unavailable", app)
                XCTFail("Could not confirm deletion of the stale fixture")
                return
            }
            item("Delete", in: app).tap()
            XCTAssertTrue(stale.waitForNonExistence(timeout: 10))
            showCourses()
            XCUIDevice.shared.press(.home)
            openNotificationCenter()
            guard let body = waitForBody("Stale", seconds: 12, recoverFromHistory: false) else {
                XCTFail("Delivered notification was unavailable in Notification Center after deleting its to-do")
                return
            }
            capture("stale-notification-after-deletion-before-tap", springboard)
            body.tap()
            XCTAssertTrue(app.wait(for: .runningForeground, timeout: 15))
            XCTAssertTrue(item("Add a new to-do", in: app).waitForExistence(timeout: 15))
            XCTAssertTrue(item("To-do details", in: app).waitForNonExistence(timeout: 5))
            XCTAssertFalse(stale.exists)
            capture("stale-notification-after-tap", app)
        }

        checkAction("Complete", labels: ["Complete", "完成"])
        checkAction("Snooze", labels: ["Snooze", "Remind me later", "稍后提醒"])
    }

    @MainActor private func launch() {
        app.launchArguments = ["-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()
        if !item("Add a new to-do", in: app).exists {
            let agenda = item("Agenda", in: app)
            if agenda.waitForExistence(timeout: 8) { agenda.tap() }
        }
    }

    @MainActor private func showCourses() {
        let courses = item("Courses", in: app)
        if courses.waitForExistence(timeout: 6) { courses.tap() }
    }

    @MainActor private func openNotificationCenter() {
        let top = springboard.coordinate(withNormalizedOffset: CGVector(dx: 0.25, dy: 0.005))
        let lower = springboard.coordinate(withNormalizedOffset: CGVector(dx: 0.25, dy: 0.82))
        top.press(forDuration: 0.05, thenDragTo: lower)
    }

    @MainActor private func visibleBody(_ scenario: String) -> XCUIElement? {
        let expected = "CI \(scenario) notification body"
        let text = springboard.staticTexts[expected].firstMatch
        if text.exists && text.isHittable { return text }
        let matching = NSPredicate(format: "label CONTAINS %@", expected)
        // Some system versions expose the text through the entire notification card.
        let cardTypes: [XCUIElement.ElementType] = [.button, .cell, .other]
        for type in cardTypes {
            let elements = springboard.descendants(matching: type).matching(matching)
            for element in elements.allElementsBoundByIndex where element.isHittable {
                let frame = element.frame
                if frame.height > 20 && frame.height < 220 { return element }
            }
        }
        return nil
    }

    @MainActor private func waitForBody(_ scenario: String, seconds: TimeInterval,
                                        recoverFromHistory: Bool = true) -> XCUIElement? {
        let deadline = Date().addingTimeInterval(seconds)
        repeat {
            if let body = visibleBody(scenario) { return body }
            Thread.sleep(forTimeInterval: 0.4)
        } while Date() < deadline
        if recoverFromHistory {
            openNotificationCenter()
            let recoveryDeadline = Date().addingTimeInterval(8)
            repeat {
                if let body = visibleBody(scenario) { return body }
                Thread.sleep(forTimeInterval: 0.4)
            } while Date() < recoveryDeadline
        }
        capture("\(scenario.lowercased())-notification-body-unavailable", springboard)
        let hierarchy = XCTAttachment(string: springboard.debugDescription)
        hierarchy.name = "\(scenario.lowercased())-springboard-accessibility"
        hierarchy.lifetime = .keepAlways
        add(hierarchy)
        return nil
    }

    @MainActor private func verifyDetail(_ scenario: String) {
        let suffix = scenario.lowercased()
        let foreground = app.wait(for: .runningForeground, timeout: 15)
        if foreground {
            let title = "CI \(scenario) local reminder"
            let titleField = app.textViews.matching(NSPredicate(format: "value == %@", title)).firstMatch
            XCTAssertTrue(item("To-do details", in: app).waitForExistence(timeout: 15))
            XCTAssertTrue(titleField.waitForExistence(timeout: 10), "Expected exact title: \(title)")
            capture("\(suffix)-app-after-notification-tap", app)
        } else {
            capture("\(suffix)-springboard-after-notification-tap", springboard)
            XCTFail("The body tap did not bring Chicken Day to the foreground")
        }
    }

    @MainActor private func checkAction(_ scenario: String, labels: [String]) {
        XCTContext.runActivity(named: "Optional SpringBoard notification action: \(scenario)") { _ in
            XCUIDevice.shared.press(.home)
            guard let body = waitForBody(scenario, seconds: 95) else { return }
            body.press(forDuration: 0.9)
            capture("\(scenario.lowercased())-expanded-notification", springboard)
            let buttons = springboard.buttons.matching(NSPredicate(format: "label IN[c] %@", labels))
            guard buttons.firstMatch.waitForExistence(timeout: 6) else { return }
            buttons.firstMatch.tap()
            capture("\(scenario.lowercased())-after-action-tap", springboard)
        }
    }

    @MainActor private func row(_ scenario: String) -> XCUIElement {
        item("CI \(scenario) local reminder", in: app)
    }

    @MainActor private func item(_ label: String, in application: XCUIApplication) -> XCUIElement {
        let predicate = NSPredicate(format: "label == %@ OR identifier == %@", label, label)
        let button = application.buttons.matching(predicate).firstMatch
        return button.exists ? button : application.descendants(matching: .any).matching(predicate).firstMatch
    }

    @MainActor private func capture(_ label: String, _ application: XCUIApplication) {
        let attachment = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        attachment.name = label
        attachment.lifetime = .keepAlways
        add(attachment)
        print("Acceptance evidence: \(label), application state \(application.state.rawValue)")
    }
}

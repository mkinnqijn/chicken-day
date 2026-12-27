import AppIntents
import Foundation
import WidgetKit
#if !WIDGET_EXTENSION
import Shared
#endif

@available(iOS 17.0, *)
struct AgendaWidgetCompletionIntent: AppIntent {
    static var title: LocalizedStringResource = "更新待办完成状态"
    static var isDiscoverable: Bool = false

    @Parameter(title: "待办编号")
    var todoID: String

    @Parameter(title: "完成")
    var completed: Bool

    @Parameter(title: "完成记录")
    var completionToken: String

    init() {}

    init(todoID: Int64, completed: Bool, completionToken: String = "") {
        self.todoID = String(todoID)
        self.completed = completed
        self.completionToken = completionToken
    }

    @MainActor
    func perform() async throws -> some IntentResult {
        let result: String
        #if WIDGET_EXTENSION
        // If the app process cannot run the intent, the extension cannot write its database.
        result = "failed"
        #else
        guard let id = Int64(todoID), id > 0 else { throw AgendaWidgetCompletionIssue.staleRequest }
        result = try await MainViewControllerKt.changeWidgetTodoCompletion(id: id, completed: completed, token: completionToken)
        #endif
        if result == "updated" {
            if AgendaWidgetCompletionIssue.record(nil) {
                WidgetCenter.shared.reloadTimelines(ofKind: AgendaWidgetCompletionIssue.kind)
            }
            return .result()
        }
        let issue = AgendaWidgetCompletionIssue(rawValue: result) ?? .failed
        AgendaWidgetCompletionIssue.record(issue)
        WidgetCenter.shared.reloadTimelines(ofKind: AgendaWidgetCompletionIssue.kind)
        throw issue
    }
}

#if !WIDGET_EXTENSION
// Run with the app's existing database and recurrence transaction in the background.
@available(iOS 17.0, *)
@available(*, deprecated)
extension AgendaWidgetCompletionIntent: ForegroundContinuableIntent {}
#endif

// Shared only as a short-lived status. Do not replace the last readable snapshot
// or persist the task's ID or title when an output fails.
enum AgendaWidgetCompletionIssue: String, LocalizedError {
    case savedWidgetStale, staleRequest, failed

    static let kind = "TodayTodoWidget"
    private static let key = "agenda-widget-completion-issue"
    private static let duration: TimeInterval = 300

    var messageKey: String {
        switch self {
        case .savedWidgetStale: return "已保存，组件未更新"
        case .staleRequest: return "操作已过期"
        case .failed: return "未能更新待办"
        }
    }

    var errorDescription: String? { NSLocalizedString(messageKey, comment: "Agenda widget completion") }

    private static var defaults: UserDefaults? {
        guard let group = Bundle.main.object(forInfoDictionaryKey: "ScheduleAppGroup") as? String,
              !group.isEmpty,
              FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group) != nil
        else { return nil }
        return UserDefaults(suiteName: group)
    }

    @discardableResult
    static func record(_ issue: Self?, at now: Date = Date()) -> Bool {
        guard let defaults else { return false }
        if let issue {
            defaults.set(["issue": issue.rawValue, "timestamp": now.timeIntervalSince1970], forKey: key)
            return true
        }
        guard defaults.object(forKey: key) != nil else { return false }
        defaults.removeObject(forKey: key)
        return true
    }

    static func load(at now: Date) -> (issue: Self, expiresAt: Date)? {
        guard let payload = defaults?.dictionary(forKey: key),
              let value = payload["issue"] as? String, let issue = Self(rawValue: value),
              let timestamp = payload["timestamp"] as? TimeInterval else { return nil }
        let age = now.timeIntervalSince1970 - timestamp
        guard age >= 0, age < duration else { return nil }
        return (issue, Date(timeIntervalSince1970: timestamp + duration))
    }
}

// This source belongs to both targets. Only the app owns the Koin graph,
// account, sync checkpoint and databases. Share a short-lived receipt, not
// credentials or an additional writable copy of the user's library.
enum CourseWidgetRefreshStore {
    static var file: URL? {
        guard let group = Bundle.main.object(forInfoDictionaryKey: "ScheduleAppGroup") as? String,
              !group.isEmpty,
              let directory = FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group)
        else { return nil }
        return directory.appendingPathComponent("course-widget-refresh.json")
    }

    static func publish(_ phase: String) throws {
        guard let file else { throw CocoaError(.fileNoSuchFile) }
        let data = try JSONSerialization.data(withJSONObject: [
            "phase": phase, "timestamp": Date().timeIntervalSince1970
        ])
        try data.write(to: file, options: .atomic)
    }
}

@MainActor
enum CourseWidgetRefreshAction {
    private static var running = false

    static func run() async {
        guard !running else { return }
        running = true
        defer {
            running = false
            WidgetCenter.shared.reloadAllTimelines()
        }
        do {
            #if WIDGET_EXTENSION
            // Never start another database owner in the extension if the OS
            // cannot dispatch the intent to the host.
            try CourseWidgetRefreshStore.publish("failed")
            #else
            try CourseWidgetRefreshStore.publish("working")
            WidgetCenter.shared.reloadAllTimelines()
            let phase = try await MainViewControllerKt.refreshCourseWidget()
            try CourseWidgetRefreshStore.publish(phase)
            #endif
        } catch {
            try? CourseWidgetRefreshStore.publish("failed")
        }
    }
}

@available(iOS 17.0, *)
struct CourseWidgetRefreshIntent: AppIntent {
    static var title: LocalizedStringResource = "刷新课程表"
    static var isDiscoverable: Bool = false
    static var openAppWhenRun: Bool = false

    @MainActor
    func perform() async throws -> some IntentResult {
        await CourseWidgetRefreshAction.run()
        return .result()
    }
}

#if !WIDGET_EXTENSION
// As with agenda completion, execute in the app process without asking to
// continue in the foreground. This also supports the iOS 17 and 18 SDK path.
@available(iOS 17.0, *)
@available(*, deprecated)
extension CourseWidgetRefreshIntent: ForegroundContinuableIntent {}
#endif

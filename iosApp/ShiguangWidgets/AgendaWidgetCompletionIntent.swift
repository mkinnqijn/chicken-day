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
        #if WIDGET_EXTENSION
        if Int64(todoID) != nil { throw CocoaError(.featureUnsupported) }
        #else
        guard let id = Int64(todoID), id > 0 else { return .result() }
        try await MainViewControllerKt.changeWidgetTodoCompletion(id: id, completed: completed, token: completionToken)
        #endif
        return .result()
    }
}

#if !WIDGET_EXTENSION
// Run with the app's existing database and recurrence transaction in the background.
@available(iOS 17.0, *)
@available(*, deprecated)
extension AgendaWidgetCompletionIntent: ForegroundContinuableIntent {}
#endif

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

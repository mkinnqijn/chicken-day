import AppIntents
import Foundation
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

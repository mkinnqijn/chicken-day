import AudioToolbox
import BackgroundTasks
import Network
import Shared
import SwiftUI
import UIKit
import UserNotifications
import WidgetKit

final class ScheduleAppDelegate: NSObject, UIApplicationDelegate, UNUserNotificationCenterDelegate {
    private let refreshIdentifier = "com.mkinnqijn.chickenday.cloud-refresh"
    private let networkMonitor = NWPathMonitor()
    private var reachable = false
    private var widgetObserver: NSObjectProtocol?
    private var completionObserver: NSObjectProtocol?
    private var completionSound: SystemSoundID = 0

    func application(
        _ application: UIApplication,
        didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil
    ) -> Bool {
        let center = UNUserNotificationCenter.current()
        center.delegate = self
        center.setNotificationCategories([UNNotificationCategory(identifier: "chicken-agenda-reminder", actions: [
            UNNotificationAction(identifier: "agenda-complete", title: String(localized: "完成"), options: [.authenticationRequired]),
            UNNotificationAction(identifier: "agenda-snooze", title: String(localized: "稍后提醒"), options: [.authenticationRequired])
        ], intentIdentifiers: [], options: []),
        UNNotificationCategory(identifier: "chicken-course-reminder", actions: [], intentIdentifiers: [], options: [])])
        if let url = Bundle.main.url(forResource: "agenda-complete", withExtension: "wav"),
           AudioServicesCreateSystemSoundID(url as CFURL, &completionSound) == kAudioServicesNoError {
            completionObserver = NotificationCenter.default.addObserver(
                forName: Notification.Name("ChickenDayAgendaCompletionSound"), object: nil, queue: .main
            ) { [weak self] _ in
                guard let self else { return }
                AudioServicesPlaySystemSound(self.completionSound)
            }
        }

        if Bundle.main.object(forInfoDictionaryKey: "ScheduleAppGroup") is String {
            widgetObserver = NotificationCenter.default.addObserver(
                forName: Notification.Name("IosWidgetSnapshotUpdated"),
                object: nil,
                queue: .main
            ) { notification in
                if let kind = notification.object as? String {
                    WidgetCenter.shared.reloadTimelines(ofKind: kind)
                } else {
                    WidgetCenter.shared.reloadAllTimelines()
                }
            }
            WidgetCenter.shared.reloadAllTimelines()
        }
        BGTaskScheduler.shared.register(forTaskWithIdentifier: refreshIdentifier, using: .main) { [weak self] task in
            guard let self, let refresh = task as? BGAppRefreshTask else {
                task.setTaskCompleted(success: false)
                return
            }
            self.scheduleCloudRefresh()
            refresh.expirationHandler = {
                DispatchQueue.main.async { MainViewControllerKt.endBackgroundCloudSync() }
            }
            MainViewControllerKt.runBackgroundCloudSync { result, error in
                refresh.setTaskCompleted(success: error == nil && (result?.boolValue ?? false))
            }
        }
        scheduleCloudRefresh()

        networkMonitor.pathUpdateHandler = { [weak self] path in
            let connected = path.status == .satisfied
            DispatchQueue.main.async {
                guard let self else { return }
                if connected && !self.reachable {
                    MainViewControllerKt.requestCloudSync()
                }
                self.reachable = connected
            }
        }
        networkMonitor.start(queue: DispatchQueue(label: "ChickenDay.Network"))
        return true
    }

    func applicationDidEnterBackground(_ application: UIApplication) {
        scheduleCloudRefresh()
    }

    func scheduleCloudRefresh() {
        let key = Bundle.main.object(forInfoDictionaryKey: "ChickenSupabasePublishableKey") as? String
        guard key?.hasPrefix("sb_publishable_") == true else { return }
        let request = BGAppRefreshTaskRequest(identifier: refreshIdentifier)
        request.earliestBeginDate = Date(timeIntervalSinceNow: 10 * 60)
        do {
            try BGTaskScheduler.shared.submit(request)
        } catch {
            NSLog("ChickenDay background refresh scheduling failed: %@", String(describing: error))
        }
    }

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification,
        withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void
    ) {
        completionHandler([.banner, .list, .sound])
    }

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        didReceive response: UNNotificationResponse,
        withCompletionHandler completionHandler: @escaping () -> Void
    ) {
        let content = response.notification.request.content
        if content.categoryIdentifier == "chicken-course-reminder" ||
            response.notification.request.identifier.hasPrefix("course-reminder-") {
            let id = content.userInfo["courseId"] as? String ?? ""
            let shouldOpen = response.actionIdentifier == UNNotificationDefaultActionIdentifier
            Task { @MainActor in
                defer { completionHandler() }
                if shouldOpen { MainViewControllerKt.openCourseReminder(id: id) }
            }
            return
        }
        guard content.categoryIdentifier == "chicken-agenda-reminder",
              let value = content.userInfo["todoId"] as? String, let id = Int64(value), id > 0 else {
            completionHandler()
            return
        }
        Task { @MainActor in
            defer { completionHandler() }
            switch response.actionIdentifier {
            case "agenda-complete":
                _ = try? await MainViewControllerKt.changeWidgetTodoCompletion(id: id, completed: true, token: "")
            case "agenda-snooze":
                try? await MainViewControllerKt.snoozeAgendaReminder(id: id)
            case UNNotificationDefaultActionIdentifier:
                MainViewControllerKt.openTodayTodoItem(id: id)
            default:
                break
            }
        }
    }

    deinit {
        networkMonitor.cancel()
        if let widgetObserver { NotificationCenter.default.removeObserver(widgetObserver) }
        if let completionObserver { NotificationCenter.default.removeObserver(completionObserver) }
        if completionSound != 0 { AudioServicesDisposeSystemSoundID(completionSound) }
    }
}

@main
struct iOSApp: App {
    @UIApplicationDelegateAdaptor(ScheduleAppDelegate.self) private var appDelegate
    @Environment(\.scenePhase) private var scenePhase

    var body: some Scene {
        WindowGroup {
            ContentView()
                .onOpenURL { url in openWidgetURL(url) }
        }
        .onChange(of: scenePhase) { phase in
            if phase == .background {
                appDelegate.scheduleCloudRefresh()
            }
        }
    }

    private func openWidgetURL(_ url: URL) {
        guard url.scheme?.lowercased() == "chickenday" else { return }
        switch url.host?.lowercased() {
        case "sync":
            if url.path == "/schedule" {
                // Legacy widgets can only navigate. Use the same awaited
                // action so their explicit refresh link gets a real result.
                MainViewControllerKt.openCourseSchedulePage()
                Task { @MainActor in await CourseWidgetRefreshAction.run() }
            } else {
                MainViewControllerKt.requestCloudSync()
                if url.path == "/agenda" { MainViewControllerKt.openTodayTodoPage() }
            }
        case "schedule":
            MainViewControllerKt.openCourseSchedulePage()
        case "agenda":
            let query = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems ?? []
            if query.contains(where: { $0.name == "action" && $0.value == "add" }) {
                MainViewControllerKt.openTodayTodoAdd()
            } else if let value = query.first(where: { $0.name == "todo" })?.value,
                      let id = Int64(value), id > 0 {
                MainViewControllerKt.openTodayTodoItem(id: id)
            } else {
                MainViewControllerKt.openTodayTodoPage()
            }
        default:
            break
        }
    }
}

import SwiftUI
import UIKit
import UserNotifications
import WidgetKit

final class ScheduleAppDelegate: NSObject, UIApplicationDelegate, UNUserNotificationCenterDelegate {
    private var widgetObserver: NSObjectProtocol?

    func application(
        _ application: UIApplication,
        didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil
    ) -> Bool {
        UNUserNotificationCenter.current().delegate = self

        if Bundle.main.object(forInfoDictionaryKey: "ScheduleAppGroup") is String {
            widgetObserver = NotificationCenter.default.addObserver(
                forName: Notification.Name("IosWidgetSnapshotUpdated"),
                object: nil,
                queue: .main
            ) { _ in
                WidgetCenter.shared.reloadAllTimelines()
            }
        }
        return true
    }

    func userNotificationCenter(
        _ center: UNUserNotificationCenter,
        willPresent notification: UNNotification,
        withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void
    ) {
        completionHandler([.banner, .list, .sound])
    }

    deinit {
        if let widgetObserver {
            NotificationCenter.default.removeObserver(widgetObserver)
        }
    }
}

@main
struct iOSApp: App {
    @UIApplicationDelegateAdaptor(ScheduleAppDelegate.self) private var appDelegate

    var body: some Scene {
        WindowGroup {
            ContentView()
        }
    }
}

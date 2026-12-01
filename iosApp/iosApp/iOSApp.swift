import AudioToolbox
import SwiftUI
import UIKit
import UserNotifications
import WidgetKit

final class ScheduleAppDelegate: NSObject, UIApplicationDelegate, UNUserNotificationCenterDelegate {
    private var widgetObserver: NSObjectProtocol?
    private var completionObserver: NSObjectProtocol?
    private var completionSound: SystemSoundID = 0

    func application(
        _ application: UIApplication,
        didFinishLaunchingWithOptions launchOptions: [UIApplication.LaunchOptionsKey: Any]? = nil
    ) -> Bool {
        UNUserNotificationCenter.current().delegate = self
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
        if let widgetObserver { NotificationCenter.default.removeObserver(widgetObserver) }
        if let completionObserver { NotificationCenter.default.removeObserver(completionObserver) }
        if completionSound != 0 { AudioServicesDisposeSystemSoundID(completionSound) }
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

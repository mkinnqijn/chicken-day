import UIKit
import SwiftUI
import Shared

struct ComposeView: UIViewControllerRepresentable {
    func makeUIViewController(context: Self.Context) -> UIViewController {
        MainViewControllerKt.MainViewController()
    }

    func updateUIViewController(_ uiViewController: UIViewController, context: Self.Context) {}
}

struct ContentView: View {
    var body: some View {
        ComposeView()
            .ignoresSafeArea()
            .onOpenURL { url in
                guard url.scheme == "chickenday" else { return }
                if url.host == "sync" {
                    MainViewControllerKt.requestCloudSync()
                    if url.path == "/schedule" { MainViewControllerKt.openCourseSchedulePage() }
                    if url.path == "/agenda" { MainViewControllerKt.openTodayTodoPage() }
                    return
                }
                if url.host == "schedule" {
                    MainViewControllerKt.openCourseSchedulePage()
                    return
                }
                guard url.host == "agenda" else { return }
                let query = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems ?? []
                if query.contains(where: { $0.name == "action" && $0.value == "add" }) {
                    MainViewControllerKt.openTodayTodoAdd()
                } else if let value = query.first(where: { $0.name == "todo" })?.value,
                          let id = Int64(value), id > 0 {
                    MainViewControllerKt.openTodayTodoItem(id: id)
                } else {
                    MainViewControllerKt.openTodayTodoPage()
                }
            }
    }
}

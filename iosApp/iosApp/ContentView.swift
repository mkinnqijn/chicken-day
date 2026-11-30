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
                guard url.scheme == "chickenday", url.host == "agenda" else { return }
                let value = URLComponents(url: url, resolvingAgainstBaseURL: false)?
                    .queryItems?.first(where: { $0.name == "todo" })?.value
                if let value, let id = Int64(value), id > 0 { MainViewControllerKt.openTodayTodoItem(id: id) }
                else { MainViewControllerKt.openTodayTodoPage() }
            }
    }
}

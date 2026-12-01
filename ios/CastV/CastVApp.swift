import SwiftUI

@main
struct CastVApp: App {
    @StateObject private var model = AppModel()

    var body: some Scene {
        WindowGroup {
            ContentView()
                .environmentObject(model)
                .environment(\.layoutDirection, .rightToLeft)
                // castv://pair?... – the TV's QR code scanned with the system Camera app.
                .onOpenURL { model.pairWithTV($0.absoluteString) }
        }
    }
}

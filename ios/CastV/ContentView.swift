import SwiftUI

struct ContentView: View {
    @EnvironmentObject var model: AppModel
    @State private var tab = 0

    private var pending: Receiver? { model.receivers.first { !$0.approved } }

    var body: some View {
        TabView(selection: $tab) {
            DevicesView().tabItem { Label("מכשירים", systemImage: "tv") }.tag(0)
            MirrorView().tabItem { Label("שיקוף", systemImage: "rectangle.on.rectangle") }.tag(1)
            MediaView(openRemote: { tab = 3 }).tabItem { Label("מדיה", systemImage: "photo.on.rectangle") }.tag(2)
            RemoteView().tabItem { Label("שלט", systemImage: "av.remote") }.tag(3)
        }
        .alert(
            "בקשת חיבור חדשה",
            isPresented: Binding(get: { pending != nil }, set: { _ in }),
            presenting: pending
        ) { r in
            Button("אפשר") { model.approve(r.id) }
            Button("דחה", role: .cancel) { model.deny(r.id) }
        } message: { r in
            Text("המכשיר \"\(r.name)\" (\(r.address)) מבקש הרשאה לקבל שידור.\n\nקוד: \(r.code)\n\nאשר רק אם אותו קוד מוצג על מסך המכשיר.")
        }
        .overlay(alignment: .bottom) {
            if let t = model.toast {
                Text(t)
                    .padding(.horizontal, 20).padding(.vertical, 12)
                    .background(.thinMaterial, in: Capsule())
                    .padding(.bottom, 70)
                    .transition(.opacity)
                    .task {
                        try? await Task.sleep(nanoseconds: 2_500_000_000)
                        withAnimation { model.toast = nil }
                    }
            }
        }
    }
}

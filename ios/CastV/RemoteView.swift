import SwiftUI

struct RemoteView: View {
    @EnvironmentObject var model: AppModel
    @State private var seeking: Double?
    @State private var volume: Double?

    var body: some View {
        let p = model.playback
        NavigationStack {
            ScrollView {
                VStack(spacing: 24) {
                    VStack(spacing: 6) {
                        Text(model.target?.name ?? "לא נבחר מכשיר").font(.subheadline).foregroundStyle(.secondary)
                        Text(title(p)).font(.title2.bold()).lineLimit(2).multilineTextAlignment(.center)
                    }
                    .frame(maxWidth: .infinity)
                    .padding()
                    .background(Color(.secondarySystemBackground), in: RoundedRectangle(cornerRadius: 16))

                    // Transport controls keep left-to-right order like every remote.
                    VStack(spacing: 8) {
                        if p.kind == "video", p.durationMs > 0 {
                            Slider(
                                value: Binding(get: { seeking ?? p.positionMs }, set: { seeking = $0 }),
                                in: 0...p.durationMs,
                                onEditingChanged: { editing in
                                    if !editing, let s = seeking {
                                        model.control("seekTo", s)
                                        seeking = nil
                                    }
                                }
                            )
                            HStack {
                                Text(format(seeking ?? p.positionMs))
                                Spacer()
                                Text(format(p.durationMs))
                            }.font(.caption.monospacedDigit())
                        }
                        HStack(spacing: 18) {
                            remoteButton("backward.end.fill") { model.previous() }
                            remoteButton("gobackward.10") { model.control("seekBy", -10_000) }
                            Button { model.control("toggle") } label: {
                                Image(systemName: p.playing ? "pause.fill" : "play.fill")
                                    .font(.system(size: 34))
                                    .frame(width: 80, height: 80)
                                    .background(Color.accentColor, in: Circle())
                                    .foregroundStyle(.white)
                            }
                            remoteButton("goforward.10") { model.control("seekBy", 10_000) }
                            remoteButton("forward.end.fill") { model.next() }
                        }
                    }
                    .environment(\.layoutDirection, .leftToRight)

                    HStack {
                        Button { model.control("mute") } label: {
                            Image(systemName: p.muted ? "speaker.slash.fill" : "speaker.wave.2.fill").font(.title3)
                        }
                        Slider(
                            value: Binding(get: { volume ?? p.volume }, set: {
                                volume = $0
                                model.control("volume", $0)
                            }),
                            in: 0...1,
                            onEditingChanged: { if !$0 { volume = nil } }
                        )
                    }
                    .padding()
                    .background(Color(.secondarySystemBackground), in: RoundedRectangle(cornerRadius: 16))

                    HStack(spacing: 18) {
                        remoteButton("rotate.right") { model.control("rotate") }
                        remoteButton("plus.magnifyingglass") { model.control("zoomIn") }
                        remoteButton("minus.magnifyingglass") { model.control("zoomOut") }
                    }

                    Button(role: .destructive) { model.stopAll() } label: {
                        Label("עצור הכל", systemImage: "stop.fill").frame(maxWidth: .infinity, minHeight: 44)
                    }
                    .buttonStyle(.bordered)
                }
                .padding()
            }
            .navigationTitle("שלט")
        }
    }

    private func title(_ p: Playback) -> String {
        switch p.kind {
        case "video": return "🎬 " + (p.title ?? "סרטון")
        case "image": return "🖼️ " + (p.title ?? "תמונה")
        case "mirror": return "📱 שיקוף מסך"
        default: return "לא מוצג כלום"
        }
    }

    private func format(_ ms: Double) -> String {
        let t = Int(ms / 1000)
        return t >= 3600 ? String(format: "%d:%02d:%02d", t / 3600, t / 60 % 60, t % 60) : String(format: "%d:%02d", t / 60, t % 60)
    }

    private func remoteButton(_ symbol: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Image(systemName: symbol)
                .font(.title2)
                .frame(width: 56, height: 56)
                .background(Color(.tertiarySystemFill), in: Circle())
        }
        .buttonStyle(.plain)
    }
}

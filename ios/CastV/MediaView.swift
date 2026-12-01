import AVKit
import PhotosUI
import SwiftUI
import UniformTypeIdentifiers

struct MediaView: View {
    @EnvironmentObject var model: AppModel
    var openRemote: () -> Void
    @State private var selection: [PhotosPickerItem] = []
    @State private var importing = 0
    @State private var link = ""
    @State private var airPlayItem: MediaItem?

    private let columns = [GridItem(.adaptive(minimum: 105), spacing: 8)]

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 12) {
                    HStack {
                        // System photo picker: the app only sees what the user selects.
                        PhotosPicker(selection: $selection, maxSelectionCount: 50, matching: .any(of: [.images, .videos])) {
                            Label("הוסף מהגלריה", systemImage: "photo.badge.plus").frame(maxWidth: .infinity)
                        }
                        .buttonStyle(.borderedProminent)
                        if model.slideshowSeconds == nil {
                            Button { model.startSlideshow(seconds: 5) } label: { Label("מצגת", systemImage: "play.rectangle.on.rectangle") }
                                .buttonStyle(.bordered)
                        } else {
                            Button { model.stopSlideshow() } label: { Label("עצור", systemImage: "stop.fill") }
                                .buttonStyle(.bordered)
                        }
                    }
                    HStack {
                        TextField("קישור לסרטון/תמונה מהאינטרנט", text: $link)
                            .textFieldStyle(.roundedBorder)
                            .keyboardType(.URL)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                        Button { model.playLink(link) } label: { Image(systemName: "airplayvideo") }
                            .disabled(link.isEmpty)
                    }
                    if importing > 0 {
                        ProgressView("מייבא \(importing)…")
                    }
                    if model.items.isEmpty && importing == 0 {
                        Text("בחר תמונות וסרטונים מהגלריה, ואז הקש על פריט כדי להציג אותו על המכשיר הנבחר. לחיצה ארוכה על סרטון – ניגון ב-AirPlay.")
                            .font(.callout).foregroundStyle(.secondary).padding(.top, 24)
                    }
                    LazyVGrid(columns: columns, spacing: 8) {
                        ForEach(model.items) { item in
                            Thumbnail(item: item)
                                .aspectRatio(1, contentMode: .fit)
                                .overlay {
                                    RoundedRectangle(cornerRadius: 10)
                                        .stroke(Color.accentColor, lineWidth: model.currentItemId == item.id ? 3 : 0)
                                }
                                .onTapGesture {
                                    model.play(item)
                                    if item.isVideo { openRemote() }
                                }
                                .contextMenu {
                                    if item.isVideo {
                                        Button { airPlayItem = item } label: { Label("נגן ב-AirPlay", systemImage: "airplayvideo") }
                                    }
                                }
                        }
                    }
                }
                .padding()
            }
            .navigationTitle("מדיה")
            .toolbar {
                if !model.items.isEmpty {
                    Button("נקה") { model.clearMedia() }
                }
            }
            .onChange(of: selection) { items in
                guard !items.isEmpty else { return }
                selection = []
                importItems(items)
            }
            .sheet(item: $airPlayItem) { item in AirPlayPlayer(url: item.url) }
        }
    }

    private func importItems(_ items: [PhotosPickerItem]) {
        for item in items {
            importing += 1
            let isVideo = item.supportedContentTypes.contains { $0.conforms(to: .movie) }
            Task {
                defer { Task { @MainActor in importing -= 1 } }
                if isVideo {
                    if let movie = try? await item.loadTransferable(type: MovieFile.self) {
                        await MainActor.run { model.addMedia(url: movie.url, isVideo: true, name: movie.url.lastPathComponent) }
                    }
                } else if let data = try? await item.loadTransferable(type: Data.self) {
                    // Convert to JPEG – most TV/PC browsers can't show HEIC.
                    let jpeg = UIImage(data: data)?.jpegData(compressionQuality: 0.9) ?? data
                    let url = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString + ".jpg")
                    if (try? jpeg.write(to: url)) != nil {
                        await MainActor.run { model.addMedia(url: url, isVideo: false, name: "תמונה") }
                    }
                }
            }
        }
    }
}

/// Copies a picked video into the app's tmp folder so the server can stream it.
struct MovieFile: Transferable {
    let url: URL

    static var transferRepresentation: some TransferRepresentation {
        FileRepresentation(contentType: .movie) { SentTransferredFile($0.url) } importing: { received in
            let ext = received.file.pathExtension.isEmpty ? "mov" : received.file.pathExtension
            let dst = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString + "." + ext)
            try FileManager.default.copyItem(at: received.file, to: dst)
            return MovieFile(url: dst)
        }
    }
}

struct Thumbnail: View {
    let item: MediaItem
    @State private var image: UIImage?

    var body: some View {
        ZStack {
            Rectangle().fill(Color(.secondarySystemBackground))
            if let image {
                Image(uiImage: image).resizable().scaledToFill()
            }
            if item.isVideo {
                Image(systemName: "play.circle.fill").font(.system(size: 34)).foregroundStyle(.white).shadow(radius: 3)
            }
        }
        .clipShape(RoundedRectangle(cornerRadius: 10))
        .task(id: item.id) { image = await Self.load(item) }
    }

    static func load(_ item: MediaItem) async -> UIImage? {
        if item.isVideo {
            let gen = AVAssetImageGenerator(asset: AVURLAsset(url: item.url))
            gen.appliesPreferredTrackTransform = true
            gen.maximumSize = CGSize(width: 300, height: 300)
            guard let cg = try? gen.copyCGImage(at: .zero, actualTime: nil) else { return nil }
            return UIImage(cgImage: cg)
        }
        guard let src = CGImageSourceCreateWithURL(item.url as CFURL, nil),
              let cg = CGImageSourceCreateThumbnailAtIndex(src, 0, [
                  kCGImageSourceCreateThumbnailFromImageAlways: true,
                  kCGImageSourceThumbnailMaxPixelSize: 300,
                  kCGImageSourceCreateThumbnailWithTransform: true,
              ] as CFDictionary) else { return nil }
        return UIImage(cgImage: cg)
    }
}

/// Plays a video in-app; the AirPlay button in the player sends it to an Apple TV / AirPlay TV.
struct AirPlayPlayer: View {
    let url: URL
    @State private var player: AVPlayer?

    var body: some View {
        VStack {
            HStack {
                Text("בחר את מכשיר ה-AirPlay מהכפתור").font(.callout)
                Spacer()
                AirPlayButton().frame(width: 44, height: 44)
            }.padding()
            VideoPlayer(player: player)
        }
        .onAppear {
            let p = AVPlayer(url: url)
            p.allowsExternalPlayback = true
            player = p
            p.play()
        }
        .onDisappear { player?.pause() }
    }
}

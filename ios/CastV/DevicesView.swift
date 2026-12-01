import AVKit
import CoreImage.CIFilterBuiltins
import SwiftUI

struct DevicesView: View {
    @EnvironmentObject var model: AppModel
    @State private var scanning = false

    var body: some View {
        NavigationStack {
            List {
                Section {
                    Text("פתח את CastV TV בטלוויזיה וסרוק את הקוד שמופיע עליה. הסריקה מאשרת את הטלוויזיה ומחברת אותה מיד.")
                        .font(.callout)
                    Button { scanning = true } label: {
                        Label("סרוק קוד מהטלוויזיה", systemImage: "qrcode.viewfinder")
                            .frame(maxWidth: .infinity, minHeight: 44)
                    }
                    .buttonStyle(.borderedProminent)
                } header: { Text("טלוויזיה עם אפליקציית CastV TV") }

                Section {
                    if let url = model.baseURL {
                        Text("1. חבר את הטלוויזיה / המחשב לאותה רשת Wi-Fi.\n2. פתח בדפדפן שלו את הכתובת או סרוק את הקוד.\n3. אשר את החיבור כאן.")
                            .font(.callout)
                        HStack {
                            Text(url)
                                .font(.title3.bold().monospaced())
                                .foregroundStyle(.tint)
                                .environment(\.layoutDirection, .leftToRight)
                            Spacer()
                            Button { UIPasteboard.general.string = url } label: { Image(systemName: "doc.on.doc") }
                        }
                        if let qr = QRCode.image(for: url) {
                            Image(uiImage: qr)
                                .interpolation(.none)
                                .resizable()
                                .frame(width: 170, height: 170)
                                .frame(maxWidth: .infinity)
                        }
                    } else {
                        Label("התחבר לרשת Wi-Fi (או הפעל נקודה חמה) כדי לשדר לדפדפן.", systemImage: "wifi.exclamationmark")
                    }
                } header: { Text("טלוויזיה חכמה / מחשב / טאבלט") }

                Section {
                    if model.receivers.isEmpty {
                        Text("אין מכשירים מחוברים כרגע.").foregroundStyle(.secondary)
                    }
                    ForEach(model.receivers) { r in
                        HStack {
                            Image(systemName: "tv")
                            VStack(alignment: .leading) {
                                Text(r.name).bold()
                                Text(r.address).font(.caption).foregroundStyle(.secondary)
                            }
                            Spacer()
                            if !r.approved {
                                Button("אשר") { model.approve(r.id) }.buttonStyle(.borderedProminent)
                            } else if model.targetId == r.id {
                                Label("נבחר", systemImage: "checkmark.circle.fill").foregroundStyle(.green)
                            } else {
                                Button("בחר") { model.targetId = r.id }.buttonStyle(.bordered)
                            }
                        }
                    }
                } header: { Text("מכשירים מחוברים") }

                Section {
                    HStack {
                        AirPlayButton().frame(width: 44, height: 44)
                        Text("Apple TV וטלוויזיות עם AirPlay: לשיקוף מלא השתמש ב'שיקוף מסך' במרכז הבקרה. סרטונים מהלשונית 'מדיה' אפשר לנגן ישירות ב-AirPlay.")
                            .font(.callout)
                    }
                } header: { Text("AirPlay") }

                Section {
                    if model.trusted.isEmpty {
                        Text("עדיין לא אישרת אף מכשיר.").foregroundStyle(.secondary)
                    }
                    ForEach(model.trusted) { d in
                        Text(d.name)
                            .swipeActions { Button("בטל הרשאה", role: .destructive) { model.revoke(d.id) } }
                    }
                } header: { Text("מכשירים מורשים") } footer: {
                    Text("החלק שמאלה כדי לבטל הרשאה. המכשיר יתנתק ויצטרך אישור מחדש.")
                }
            }
            .navigationTitle("CastV")
            .sheet(isPresented: $scanning) {
                ZStack(alignment: .top) {
                    QRScannerView { code in
                        scanning = false
                        model.pairWithTV(code)
                    }
                    .ignoresSafeArea()
                    Text("כוון את המצלמה לקוד שעל מסך הטלוויזיה")
                        .padding(12)
                        .background(.thinMaterial, in: Capsule())
                        .padding(.top, 24)
                }
            }
        }
    }
}

struct AirPlayButton: UIViewRepresentable {
    func makeUIView(context: Context) -> AVRoutePickerView {
        let v = AVRoutePickerView()
        v.prioritizesVideoDevices = true
        return v
    }
    func updateUIView(_ uiView: AVRoutePickerView, context: Context) {}
}

enum QRCode {
    static func image(for text: String) -> UIImage? {
        let filter = CIFilter.qrCodeGenerator()
        filter.message = Data(text.utf8)
        guard let output = filter.outputImage?.transformed(by: CGAffineTransform(scaleX: 8, y: 8)),
              let cg = CIContext().createCGImage(output, from: output.extent) else { return nil }
        return UIImage(cgImage: cg)
    }
}

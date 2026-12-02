import ReplayKit
import SwiftUI

struct MirrorView: View {
    @EnvironmentObject var model: AppModel
    @StateObject private var picker = BroadcastPicker()

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    Text(statusText).font(.callout)
                    Button {
                        picker.show()
                    } label: {
                        Label(model.isBroadcasting ? "עצור שיקוף" : "התחל שיקוף",
                              systemImage: model.isBroadcasting ? "stop.circle.fill" : "record.circle")
                            .frame(maxWidth: .infinity, minHeight: 44)
                    }
                    .buttonStyle(.borderedProminent)
                    .tint(model.isBroadcasting ? Color.red : Color.accentColor)
                    .disabled(model.target == nil && !model.isBroadcasting)
                    // The real system picker – hidden, triggered by the button above.
                    BroadcastPickerView(picker: picker).frame(width: 1, height: 1).opacity(0.01)
                } header: { Text("שיקוף מסך") } footer: {
                    Text("אפשר גם: מרכז הבקרה ← לחיצה ארוכה על 'הקלטת מסך' ← CastV ← 'התחל שידור'. אפשר לעבור לכל אפליקציה – המסך והקול ימשיכו להשתקף.")
                }

                if !AppGroup.isAvailable {
                    Section {
                        Label("ההגדרות לא משותפות עם רכיב השיקוף (App Group). השיקוף יעבוד, אבל התחל אותו מהכפתור כאן כשהאפליקציה פתוחה, והגדרות האיכות לא יחולו.",
                              systemImage: "exclamationmark.triangle.fill")
                            .font(.callout)
                            .foregroundStyle(.orange)
                    }
                }

                Section {
                    Toggle("שדר גם קול", isOn: $model.settings.audio)
                    Picker("רזולוציה", selection: $model.settings.maxSize) {
                        Text("480p").tag(854)
                        Text("720p").tag(1280)
                        Text("1080p").tag(1920)
                    }
                    Picker("פריימים לשנייה", selection: $model.settings.fps) {
                        Text("10").tag(10)
                        Text("15").tag(15)
                        Text("20").tag(20)
                        Text("30").tag(30)
                    }
                    VStack(alignment: .leading) {
                        Text("איכות תמונה: \(Int(model.settings.quality * 100))%")
                        Slider(value: $model.settings.quality, in: 0.3...0.9)
                    }
                } header: { Text("איכות") } footer: {
                    Text("השינויים יחולו בשיקוף הבא. הקול של אפליקציות ומשחקים משודר; אפליקציות מוגנות (למשל נטפליקס) מוצגות בשחור. ברשת איטית הורד רזולוציה.")
                }
            }
            .navigationTitle("שיקוף")
        }
    }

    private var statusText: String {
        if model.isBroadcasting { return "המסך משתקף אל \(model.target?.name ?? "המכשיר הנבחר")" }
        if let t = model.target { return "יעד: \(t.name). iOS יבקש אישור להתחלת השידור." }
        return "בחר מכשיר יעד בלשונית 'מכשירים'."
    }
}

/// Holds a reference to the system broadcast picker so a SwiftUI button can open it.
final class BroadcastPicker: ObservableObject {
    weak var view: RPSystemBroadcastPickerView?

    func show() {
        guard let button = view?.subviews.compactMap({ $0 as? UIButton }).first else { return }
        button.sendActions(for: .touchUpInside)
    }
}

struct BroadcastPickerView: UIViewRepresentable {
    let picker: BroadcastPicker

    func makeUIView(context: Context) -> RPSystemBroadcastPickerView {
        let v = RPSystemBroadcastPickerView(frame: CGRect(x: 0, y: 0, width: 44, height: 44))
        // Show only our extension in the system sheet.
        v.preferredExtension = (Bundle.main.bundleIdentifier ?? "com.castv.app") + ".broadcast"
        v.showsMicrophoneButton = false
        picker.view = v
        return v
    }

    func updateUIView(_ uiView: RPSystemBroadcastPickerView, context: Context) {}
}

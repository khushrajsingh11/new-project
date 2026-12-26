import SwiftUI
import ReplayKit
import AVFoundation
import UniformTypeIdentifiers

struct ContentView: View {
    @State private var pairingCode = ""
    @State private var paired = false
    @State private var cameraGranted = false
    @State private var selectedFileName: String?

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 22) {
                    VStack(alignment: .leading, spacing: 6) {
                        Text("relayview")
                            .font(.largeTitle.bold())
                        Text("Connect this iPhone to your private laptop dashboard.")
                            .foregroundStyle(.secondary)
                    }

                    VStack(alignment: .leading, spacing: 12) {
                        Label("PAIR DEVICE", systemImage: "link")
                            .font(.caption.bold())
                            .foregroundStyle(.cyan)
                        TextField("ABCD-1234", text: $pairingCode)
                            .textInputAutocapitalization(.characters)
                            .autocorrectionDisabled()
                            .padding(14)
                            .background(Color.white.opacity(0.06), in: RoundedRectangle(cornerRadius: 12))
                        Button("Continue pairing") {
                            paired = pairingCode.range(of: "^[A-Z0-9]{4}-[A-Z0-9]{4}$", options: .regularExpression) != nil
                        }
                        .buttonStyle(.borderedProminent)
                        .disabled(pairingCode.count != 9)
                        if paired {
                            Text("Code accepted locally. Network pairing and laptop approval are the next integration step.")
                                .font(.footnote)
                                .foregroundStyle(.green)
                        }
                    }
                    .padding(18)
                    .background(Color.white.opacity(0.045), in: RoundedRectangle(cornerRadius: 16))

                    VStack(alignment: .leading, spacing: 12) {
                        Label("SCREEN BROADCAST", systemImage: "rectangle.on.rectangle")
                            .font(.caption.bold())
                            .foregroundStyle(.cyan)
                        Text("Start a broadcast using Apple's system picker. iOS shows the broadcast status and lets you stop it.")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                        ReplayKitBroadcastButton()
                            .frame(height: 52)
                    }
                    .padding(18)
                    .background(Color.white.opacity(0.045), in: RoundedRectangle(cornerRadius: 16))

                    VStack(alignment: .leading, spacing: 12) {
                        Label("CAMERA PERMISSION", systemImage: "camera")
                            .font(.caption.bold())
                            .foregroundStyle(.cyan)
                        Button("Request camera access") {
                            AVCaptureDevice.requestAccess(for: .video) { allowed in
                                DispatchQueue.main.async { cameraGranted = allowed }
                            }
                        }
                        .buttonStyle(.bordered)
                        Text(cameraGranted ? "Camera permission granted. A visible camera preview/stream is not yet enabled." : "Camera access is requested only after you tap the button.")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                    .padding(18)
                    .background(Color.white.opacity(0.045), in: RoundedRectangle(cornerRadius: 16))

                    VStack(alignment: .leading, spacing: 12) {
                        Label("SHARE A FILE", systemImage: "doc")
                            .font(.caption.bold())
                            .foregroundStyle(.cyan)
                        FileImporterButton { url in selectedFileName = url.lastPathComponent }
                        if let selectedFileName {
                            Text("Selected: \(selectedFileName)")
                                .font(.footnote)
                                .foregroundStyle(.green)
                        }
                    }
                    .padding(18)
                    .background(Color.white.opacity(0.045), in: RoundedRectangle(cornerRadius: 16))

                    Text("Nothing is shared in the background. You approve each action and can stop it at any time.")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
                .padding(20)
            }
            .background(Color(red: 0.035, green: 0.05, blue: 0.08))
            .toolbar(.hidden, for: .navigationBar)
        }
    }
}

struct ReplayKitBroadcastButton: UIViewRepresentable {
    func makeUIView(context: Context) -> RPSystemBroadcastPickerView {
        let picker = RPSystemBroadcastPickerView(frame: .zero)
        picker.preferredExtension = "com.relayview.mobile.BroadcastUpload"
        picker.showsMicrophoneButton = false
        return picker
    }

    func updateUIView(_ uiView: RPSystemBroadcastPickerView, context: Context) {}
}

struct FileImporterButton: View {
    let onSelect: (URL) -> Void
    @State private var showingImporter = false

    var body: some View {
        Button("Choose a file") { showingImporter = true }
            .buttonStyle(.bordered)
            .fileImporter(isPresented: $showingImporter, allowedContentTypes: [.item], allowsMultipleSelection: false) { result in
                if case .success(let urls) = result, let url = urls.first {
                    let access = url.startAccessingSecurityScopedResource()
                    onSelect(url)
                    if access { url.stopAccessingSecurityScopedResource() }
                }
            }
    }
}

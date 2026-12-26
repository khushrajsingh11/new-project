import Foundation
import SwiftUI
import UIKit
import ReplayKit
import AVFoundation
import UniformTypeIdentifiers

struct ContentView: View {
    @Environment(\.scenePhase) private var scenePhase
    @State private var pairingCode = ""
    @State private var paired = false
    @State private var cameraGranted = false
    @State private var selectedFileName: String?
    @State private var serverURL = "https://relayview-core-production.up.railway.app"
    @State private var pairingStatus = "Enter the deployed backend address and pairing code."
    @State private var deviceToken: String?
    @State private var socket: URLSessionWebSocketTask?
    @State private var phoneApproved = false
    @State private var socketAuthenticated = false
    @State private var phoneApprovalSent = false
    @State private var mediaSession: RelayViewMediaSession?
    @State private var broadcastPrepared = false

    private func requestPairing() async {
        guard let base = URL(string: serverURL.trimmingCharacters(in: CharacterSet(charactersIn: "/"))),
              base.scheme == "https", base.host != nil else {
            pairingStatus = "Enter a valid HTTPS backend address."
            return
        }
        do {
            var request = URLRequest(url: base.appendingPathComponent("api/pairings/\(pairingCode)/join"))
            request.httpMethod = "POST"
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            request.httpBody = try JSONSerialization.data(withJSONObject: ["name": UIDevice.current.name, "platform": "iOS"])
            let (data, response) = try await URLSession.shared.data(for: request)
            guard let http = response as? HTTPURLResponse else { throw URLError(.badServerResponse) }
            let result = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] ?? [:]
            guard (200..<300).contains(http.statusCode), let token = result["deviceToken"] as? String else {
                throw NSError(domain: "RelayView", code: http.statusCode, userInfo: [NSLocalizedDescriptionKey: result["error"] as? String ?? "Pairing failed."])
            }
            deviceToken = token
            let defaults = UserDefaults(suiteName: "group.com.relayview.mobile")
            defaults?.set(token, forKey: "deviceToken")
            defaults?.set(serverURL, forKey: "backendHTTPS")
            mediaSession = RelayViewMediaSession(socketProvider: { socket }) { message in
                DispatchQueue.main.async { pairingStatus = message }
            }
            let wsString = serverURL.replacingOccurrences(of: "https://", with: "wss://").trimmingCharacters(in: CharacterSet(charactersIn: "/"))
            guard let wsURL = URL(string: wsString) else { throw URLError(.badURL) }
            let task = URLSession.shared.webSocketTask(with: wsURL)
            socket = task
            task.resume()
            let auth = try JSONSerialization.data(withJSONObject: ["type": "authenticate", "token": token])
            try await task.send(.data(auth))
            paired = true
            pairingStatus = "Pairing request sent. Confirm it on the dashboard, then approve on this iPhone."
            Task { await receiveMessages(task) }
        } catch {
            pairingStatus = error.localizedDescription
        }
    }

    private func receiveMessages(_ task: URLSessionWebSocketTask) async {
        while task.state == .running {
            do {
                let message = try await task.receive()
                let data: Data
                switch message {
                case .data(let value): data = value
                case .string(let value): data = Data(value.utf8)
                @unknown default: continue
                }
                let payload = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any] ?? [:]
                await MainActor.run {
                    switch payload["type"] as? String {
                    case "authenticated":
                        socketAuthenticated = true
                        pairingStatus = "Connected securely. Approve this iPhone to complete pairing."
                    case "device-confirmed":
                        phoneApprovalSent = true
                        if !phoneApproved { pairingStatus = "Phone approval received. Waiting for dashboard approval." }
                    case "pairing-approved":
                        phoneApproved = true
                        phoneApprovalSent = true
                        pairingStatus = "Device paired. Choose screen or camera sharing on this iPhone."
                    case "offer", "ice-candidate":
                        mediaSession?.handleSignal(payload)
                    case "stop-media":
                        mediaSession?.stop()
                        pairingStatus = "The dashboard stopped camera sharing on this iPhone."
                    case "session-revoked", "session-expired", "session-ended":
                        phoneApproved = false
                        phoneApprovalSent = false
                        socketAuthenticated = false
                        paired = false
                        broadcastPrepared = false
                        mediaSession?.stop()
                        mediaSession = nil
                        UserDefaults(suiteName: "group.com.relayview.mobile")?.removeObject(forKey: "deviceToken")
                        pairingStatus = "Session ended. Pair again to reconnect."
                    case "error": pairingStatus = payload["message"] as? String ?? "Signalling error."
                    default: break
                    }
                }
            } catch {
                await MainActor.run { pairingStatus = "Signalling connection closed: \(error.localizedDescription)" }
                break
            }
        }
    }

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
                        TextField("Backend HTTPS address", text: $serverURL)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .padding(14)
                            .background(Color.white.opacity(0.06), in: RoundedRectangle(cornerRadius: 12))
                        TextField("ABCD-1234", text: $pairingCode)
                            .textInputAutocapitalization(.characters)
                            .autocorrectionDisabled()
                            .padding(14)
                            .background(Color.white.opacity(0.06), in: RoundedRectangle(cornerRadius: 12))
                        Button("Request pairing") {
                            Task { await requestPairing() }
                        }
                        .buttonStyle(.borderedProminent)
                        .disabled(paired || pairingCode.count != 9 || !serverURL.hasPrefix("https://"))
                        if paired && !phoneApproved {
                            Button("Approve this iPhone") {
                                Task {
                                    do {
                                        let payload = try JSONSerialization.data(withJSONObject: ["type": "confirm-device"])
                                        try await socket?.send(.data(payload))
                                        phoneApprovalSent = true
                                        pairingStatus = "Phone approval sent. Waiting for dashboard approval."
                                    } catch {
                                        pairingStatus = "Could not send phone approval: " + error.localizedDescription
                                    }
                                }
                            }
                            .buttonStyle(.bordered)
                            .disabled(!socketAuthenticated || phoneApprovalSent)
                        }
                        Text(pairingStatus).font(.footnote).foregroundStyle(.secondary)
                    }
                    .padding(18)
                    .background(Color.white.opacity(0.045), in: RoundedRectangle(cornerRadius: 16))

                    VStack(alignment: .leading, spacing: 12) {
                        Label("SCREEN SHARING", systemImage: "rectangle.on.rectangle")
                            .font(.caption.bold())
                            .foregroundStyle(.cyan)
                        Text("Prepare the secure connection, then start the broadcast with Apple's system picker. iOS keeps its system broadcast indicator visible while sharing.")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                        Button("Prepare screen broadcast") {
                            guard phoneApproved, let token = deviceToken else { return }
                            let defaults = UserDefaults(suiteName: "group.com.relayview.mobile")
                            defaults?.set(token, forKey: "deviceToken")
                            defaults?.set(serverURL, forKey: "backendHTTPS")
                            defaults?.set(false, forKey: "broadcastActive")
                            mediaSession?.stop()
                            socket?.cancel(with: .goingAway, reason: "Screen sharing is moving to ReplayKit extension".data(using: .utf8))
                            socket = nil
                            socketAuthenticated = false
                            broadcastPrepared = true
                            pairingStatus = "Ready. Tap the system broadcast control below and choose RelayView."
                        }
                        .buttonStyle(.borderedProminent)
                        .disabled(!phoneApproved || broadcastPrepared)
                        if broadcastPrepared {
                            ReplayKitBroadcastButton()
                                .frame(height: 52)
                            Text("After stopping the broadcast, return to RelayView to reconnect signalling.")
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                        }
                    }
                    .padding(18)
                    .background(Color.white.opacity(0.045), in: RoundedRectangle(cornerRadius: 16))

                    VStack(alignment: .leading, spacing: 12) {
                        Label("CAMERA STREAMING", systemImage: "camera")
                            .font(.caption.bold())
                            .foregroundStyle(.cyan)
                        Button("Start camera sharing") {
                            AVCaptureDevice.requestAccess(for: .video) { allowed in
                                DispatchQueue.main.async {
                                    cameraGranted = allowed
                                    guard allowed else {
                                        pairingStatus = "Camera permission was not granted."
                                        return
                                    }
                                    do {
                                        try mediaSession?.startCameraCapture()
                                        pairingStatus = "Camera is ready. Click Request screen / camera on your laptop."
                                    } catch {
                                        pairingStatus = error.localizedDescription
                                    }
                                }
                            }
                        }
                        .buttonStyle(.bordered)
                        .disabled(!phoneApproved || broadcastPrepared)
                        Text(cameraGranted ? "Camera permission granted. Streaming begins when requested from the laptop." : "Camera access is requested only after you tap Start camera sharing.")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                    .padding(18)
                    .background(Color.white.opacity(0.045), in: RoundedRectangle(cornerRadius: 16))

                    VStack(alignment: .leading, spacing: 12) {
                        Label("SHARE A FILE", systemImage: "doc")
                            .font(.caption.bold())
                            .foregroundStyle(.cyan)
                        FileImporterButton { url in
                            selectedFileName = url.lastPathComponent
                            Task {
                                do {
                                    try await mediaSession?.sendFile(from: url)
                                    pairingStatus = "File sent to your laptop: " + url.lastPathComponent
                                } catch {
                                    pairingStatus = error.localizedDescription
                                }
                            }
                        }
                        .disabled(!phoneApproved || broadcastPrepared)
                        if broadcastPrepared {
                            Text("Stop the ReplayKit broadcast and return here before sending files.")
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                        }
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
            .onChange(of: scenePhase) { phase in
                guard phase == .active else { return }
                Task {
                    try? await Task.sleep(nanoseconds: 1_000_000_000)
                    let defaults = UserDefaults(suiteName: "group.com.relayview.mobile")
                    guard defaults?.bool(forKey: "broadcastActive") != true,
                          paired,
                          let token = deviceToken,
                          socket?.state != .running,
                          let base = URL(string: serverURL),
                          let wsURL = URL(string: base.absoluteString.replacingOccurrences(of: "https://", with: "wss://")) else { return }
                    let task = URLSession.shared.webSocketTask(with: wsURL)
                    socket = task
                    task.resume()
                    do {
                        let auth = try JSONSerialization.data(withJSONObject: ["type": "authenticate", "token": token])
                        try await task.send(.data(auth))
                        socketAuthenticated = true
                        Task { await receiveMessages(task) }
                        broadcastPrepared = false
                        pairingStatus = "Reconnected to RelayView signalling."
                    } catch {
                        pairingStatus = "Could not reconnect after screen sharing: " + error.localizedDescription
                    }
                }
            }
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
                    onSelect(url)
                }
            }
    }
}

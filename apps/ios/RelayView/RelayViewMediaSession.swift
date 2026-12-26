import AVFoundation
import Foundation
import WebRTC
import UniformTypeIdentifiers

/// Camera capture and phone-to-dashboard file delivery for the iOS app target.
/// Screen capture runs in the ReplayKit extension because it owns the broadcast frames.
final class RelayViewMediaSession: NSObject {
    private let socketProvider: () -> URLSessionWebSocketTask?
    private let onStatus: (String) -> Void
    private let factory: RTCPeerConnectionFactory
    private var peer: RTCPeerConnection?
    private var cameraCapturer: RTCCameraVideoCapturer?
    private var cameraSource: RTCVideoSource?
    private var cameraTrack: RTCVideoTrack?
    private var fileChannel: RTCDataChannel?
    private var pendingRemoteCandidates: [RTCIceCandidate] = []

    init(socketProvider: @escaping () -> URLSessionWebSocketTask?, onStatus: @escaping (String) -> Void) {
        self.socketProvider = socketProvider
        self.onStatus = onStatus
        RTCInitializeSSL()
        factory = RTCPeerConnectionFactory()
        super.init()
    }

    func startCameraCapture() throws {
        guard AVCaptureDevice.authorizationStatus(for: .video) == .authorized else {
            throw NSError(domain: "RelayView", code: 1, userInfo: [NSLocalizedDescriptionKey: "Camera permission is required."])
        }
        let devices = RTCCameraVideoCapturer.captureDevices()
        guard let device = devices.first(where: { $0.position == .front }) ?? devices.first else {
            throw NSError(domain: "RelayView", code: 2, userInfo: [NSLocalizedDescriptionKey: "No supported camera was found."])
        }
        guard let format = RTCCameraVideoCapturer.supportedFormats(for: device)
            .sorted(by: { CMVideoFormatDescriptionGetDimensions($0.formatDescription).width > CMVideoFormatDescriptionGetDimensions($1.formatDescription).width })
            .first else {
            throw NSError(domain: "RelayView", code: 3, userInfo: [NSLocalizedDescriptionKey: "No camera capture format is available."])
        }

        stopCameraCapture()
        // A previous file-only peer has no video m-line. Reset it so the
        // dashboard can negotiate a fresh camera track when requested.
        resetPeer()
        let source = factory.videoSource()
        let capturer = RTCCameraVideoCapturer(delegate: source)
        let fps = min(24, format.videoSupportedFrameRateRanges.map { Int($0.maxFrameRate) }.max() ?? 24)
        capturer.startCapture(with: device, format: format, fps: max(15, fps))
        cameraSource = source
        cameraCapturer = capturer
        cameraTrack = factory.videoTrack(with: source, trackId: "relayview-camera")
        onStatus("Camera source is ready. Click Request screen / camera on your laptop.")
    }

    func handleSignal(_ message: [String: Any]) {
        switch message["type"] as? String {
        case "offer":
            guard let offer = message["offer"] as? [String: Any],
                  let sdp = offer["sdp"] as? String else { return }
            handleOffer(sdp)
        case "ice-candidate":
            guard let candidate = message["candidate"] as? [String: Any],
                  let sdp = candidate["candidate"] as? String else { return }
            let mid = candidate["sdpMid"] as? String
            let line = Int32((candidate["sdpMLineIndex"] as? NSNumber)?.intValue ?? 0)
            let ice = RTCIceCandidate(sdp: sdp, sdpMLineIndex: line, sdpMid: mid)
            if let peer, peer.remoteDescription != nil {
                peer.add(ice)
            } else {
                pendingRemoteCandidates.append(ice)
            }
        default:
            break
        }
    }

    private func makePeer() -> RTCPeerConnection? {
        let configuration = RTCConfiguration()
        configuration.iceServers = [
            RTCIceServer(urlStrings: ["stun:stun.l.google.com:19302"])
        ]
        configuration.sdpSemantics = .unifiedPlan
        let constraints = RTCMediaConstraints(mandatoryConstraints: nil, optionalConstraints: nil)
        let connection = factory.peerConnection(with: configuration, constraints: constraints, delegate: self)
        if let cameraTrack {
            connection?.add(cameraTrack, streamIds: ["relayview-camera-stream"])
        }
        return connection
    }

    private func handleOffer(_ sdp: String) {
        // A data-channel-only offer is valid for file transfer when no camera
        // source is running. makePeer attaches a video track only when present.
        if peer == nil { peer = makePeer() }
        guard let peer else {
            onStatus("Could not create a WebRTC connection.")
            return
        }
        let offer = RTCSessionDescription(type: .offer, sdp: sdp)
        peer.setRemoteDescription(offer) { [weak self, weak peer] error in
            guard let self, let peer else { return }
            if let error {
                self.onStatus("Could not accept the laptop media offer: \(error.localizedDescription)")
                return
            }
            self.pendingRemoteCandidates.forEach { peer.add($0) }
            self.pendingRemoteCandidates.removeAll()
            let constraints = RTCMediaConstraints(mandatoryConstraints: nil, optionalConstraints: nil)
            peer.answer(for: constraints) { answer, answerError in
                guard let answer, answerError == nil else {
                    self.onStatus("Could not create the camera answer: \(answerError?.localizedDescription ?? "unknown error")")
                    return
                }
                peer.setLocalDescription(answer) { localError in
                    guard localError == nil else {
                        self.onStatus("Could not set the local camera description: \(localError!.localizedDescription)")
                        return
                    }
                    self.sendSignal([
                        "type": "answer",
                        "answer": ["type": "answer", "sdp": answer.sdp]
                    ])
                    self.onStatus("Camera stream connected to your laptop.")
                }
            }
        }
    }

    private func sendSignal(_ value: [String: Any]) {
        guard let data = try? JSONSerialization.data(withJSONObject: value),
              let socket = socketProvider() else {
            onStatus("Signalling is disconnected. Reconnect RelayView.")
            return
        }
        socket.send(.data(data)) { [weak self] error in
            if let error { self?.onStatus("Could not send WebRTC signalling: \(error.localizedDescription)") }
        }
    }

    func sendFile(from url: URL) async throws {
        guard let channel = fileChannel, channel.readyState == .open else {
            throw NSError(domain: "RelayView", code: 10, userInfo: [NSLocalizedDescriptionKey: "First start a media connection from the laptop dashboard."])
        }
        let access = url.startAccessingSecurityScopedResource()
        defer { if access { url.stopAccessingSecurityScopedResource() } }
        let attributes = try FileManager.default.attributesOfItem(atPath: url.path)
        let size = (attributes[.size] as? NSNumber)?.int64Value ?? 0
        guard size > 0 && size <= 100 * 1024 * 1024 else {
            throw NSError(domain: "RelayView", code: 11, userInfo: [NSLocalizedDescriptionKey: "Choose a file smaller than 100 MB."])
        }

        let fileId = UUID().uuidString
        let mimeType = UTType(filenameExtension: url.pathExtension)?.preferredMIMEType ?? "application/octet-stream"
        try sendText(channel, object: [
            "type": "file-start",
            "id": fileId,
            "name": url.lastPathComponent,
            "mimeType": mimeType,
            "size": size
        ])

        let handle = try FileHandle(forReadingFrom: url)
        defer { try? handle.close() }
        var sent: Int64 = 0
        while let chunk = try handle.read(upToCount: 16 * 1024), !chunk.isEmpty {
            sent += Int64(chunk.count)
            guard sent <= size else {
                throw NSError(domain: "RelayView", code: 12, userInfo: [NSLocalizedDescriptionKey: "The selected file changed while it was being sent."])
            }
            while channel.bufferedAmount > 512 * 1024 {
                try await Task.sleep(nanoseconds: 30_000_000)
            }
            guard channel.sendData(RTCDataBuffer(data: chunk, isBinary: true)) else {
                throw NSError(domain: "RelayView", code: 13, userInfo: [NSLocalizedDescriptionKey: "The secure file channel closed during transfer."])
            }
        }
        guard sent == size else {
            throw NSError(domain: "RelayView", code: 14, userInfo: [NSLocalizedDescriptionKey: "File transfer was incomplete."])
        }
        try sendText(channel, object: ["type": "file-end", "id": fileId])
        onStatus("File sent to your laptop: \(url.lastPathComponent)")
    }

    private func sendText(_ channel: RTCDataChannel, object: [String: Any]) throws {
        let data = try JSONSerialization.data(withJSONObject: object)
        guard channel.sendData(RTCDataBuffer(data: data, isBinary: false)) else {
            throw NSError(domain: "RelayView", code: 15, userInfo: [NSLocalizedDescriptionKey: "Could not send file metadata."])
        }
    }

    private func resetPeer() {
        fileChannel?.delegate = nil
        fileChannel?.close()
        fileChannel = nil
        peer?.close()
        peer = nil
        pendingRemoteCandidates.removeAll()
    }

    private func stopCameraCapture() {
        cameraCapturer?.stopCapture(completionHandler: nil)
        cameraCapturer = nil
        cameraTrack?.isEnabled = false
        cameraTrack = nil
        cameraSource = nil
    }

    func stop() {
        stopCameraCapture()
        fileChannel?.delegate = nil
        fileChannel?.close()
        fileChannel = nil
        peer?.close()
        peer = nil
        pendingRemoteCandidates.removeAll()
    }
}

extension RelayViewMediaSession: RTCPeerConnectionDelegate {
    func peerConnection(_ peerConnection: RTCPeerConnection, didChange stateChanged: RTCSignalingState) {}

    func peerConnection(_ peerConnection: RTCPeerConnection, didAdd stream: RTCMediaStream) {}

    func peerConnection(_ peerConnection: RTCPeerConnection, didRemove stream: RTCMediaStream) {}

    func peerConnectionShouldNegotiate(_ peerConnection: RTCPeerConnection) {}

    func peerConnection(_ peerConnection: RTCPeerConnection, didChange newState: RTCIceConnectionState) {
        if newState == .failed { onStatus("Camera media connection failed. Check that both devices are online.") }
    }

    func peerConnection(_ peerConnection: RTCPeerConnection, didChange newState: RTCIceGatheringState) {}

    func peerConnection(_ peerConnection: RTCPeerConnection, didGenerate candidate: RTCIceCandidate) {
        sendSignal([
            "type": "ice-candidate",
            "candidate": [
                "candidate": candidate.sdp,
                "sdpMid": candidate.sdpMid as Any,
                "sdpMLineIndex": candidate.sdpMLineIndex
            ]
        ])
    }

    func peerConnection(_ peerConnection: RTCPeerConnection, didRemove candidates: [RTCIceCandidate]) {}

    func peerConnection(_ peerConnection: RTCPeerConnection, didOpen dataChannel: RTCDataChannel) {
        fileChannel?.delegate = nil
        fileChannel = dataChannel
        dataChannel.delegate = self
    }

    func peerConnection(_ peerConnection: RTCPeerConnection, didChange newState: RTCPeerConnectionState) {
        if newState == .connected { onStatus("iPhone and laptop are connected.") }
        if newState == .failed || newState == .disconnected { onStatus("Camera media connection was interrupted.") }
    }

    func peerConnection(_ peerConnection: RTCPeerConnection, didStartReceivingOn transceiver: RTCRtpTransceiver) {}
}

extension RelayViewMediaSession: RTCDataChannelDelegate {
    func dataChannelDidChangeState(_ dataChannel: RTCDataChannel) {}

    func dataChannel(_ dataChannel: RTCDataChannel, didReceiveMessageWith buffer: RTCDataBuffer) {
        // Current scope is phone-to-laptop file delivery. The iOS app does not
        // accept remote file writes from the dashboard.
    }
}
